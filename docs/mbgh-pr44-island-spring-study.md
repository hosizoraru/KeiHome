# MBGH PR #44（`57be66c`）工程学习与 KeiHome 共存研究

- **研究日期**：2026-12-29
- **简称约定**：`MiuiBackGestureHook` 简称 **MBGH**（与已有共存文档保持一致）
- **MBGH 基线**：`440cae5..57be66c`（PR #44：`fix: carry the Android 17 Home preview into dynamic island animations`，11 文件变更，`+1015 / -31`）
- **KeiHome 基线**：`main`（`47339b7d`）
- **验证方法**：全量源码精读 + Codex（GPT-6.3 Astra）独立只读深审 + 本机 32 版桌面 `libapp.so` 实测矩阵 + 6 版（`1029`/`1032`/`1036`/`1052`/`1383`/`0344`）双向跨补丁离线回归

---

## 1. PR #44 解决什么问题？

在 Android 17（HyperOS 4.1）上，预测性返回桌面（Return-to-Home）启用实验预览后，关闭应用时系统桌面存在两条不同的动画消费路径：

1. **普通返回桌面图标（`CLOSE_TO_HOME`）**：由 Rust/Native 层的 `SfAnim::start_animation` 驱动，MBGH 原有 `HookSfAnimStartAnimation` 直接改写 `w_start/h_start/cx_start/cy_start`。
2. **收缩至灵动岛（`CLOSE_TO_ELEMENT`）**：不走 `SfAnim`，而是走 MiuiHome 的 **Dart AOT 本地 Folme 弹簧动画**（`startPop` → `startToTargetRect` → 本地 spring builder）。此前该路径拿不到 SystemUI 冻结的预览几何，导致返回灵动岛瞬间画面跳回全屏再收缩。

PR #44 在**不新增任何 SystemUI Java hook** 的前提下，打通了「SystemUI 两阶段 handoff → Native 四态机协调 → Dart AOT 两阶段汇编桥接」的完整链路，同时保证普通 `SfAnim` 路径与未匹配动画完全不受干扰。

---

## 2. 端到端架构与数据流

```text
[SystemUI · SystemUiHookRuntime.java]
  ① 提交预览瞬间 (wrapper == null)
     sendReturnHomeHandoff(..., null)
     extra: EXTRA_RETURN_HOME_HANDOFF=true, layer_id=0, task_id, sequence, rect(x100), startTaskRect(w/h)
       │ (提前发出，确保赶在 SfAnim CLOSE_TO_HOME 启动之前到达)
       ▼
  ② Shell 创建 CLOSE wrapper leash 并放置卡片后 (wrapper != null)
     sendReturnHomeHandoff(..., wrapper)
     extra: EXTRA_RETURN_HOME_HANDOFF=false, layer_id=wrapper.getLayerId() (>0)
       │
       ▼
[MiuiHome Native · miui_home_native_hook.cpp & return_home_handoff.h]
  • 受 g_return_home_handoff_lock (pthread_mutex_t) 串行保护：
    - 阶段①: return_home::accept() -> revoke 旧 IslandPose，写入 Record (layer=0, deadline=cntvct+1500ms)
    - 阶段②: 严格核对 (valid, task_id, sequence, generation, rect) 全等 + tryLock(g_island_pose)
             -> 归一化 (cx, cy, width, height) 写入 IslandPose，phase 置为 Bound(1)
  • 两条消费分支互斥（一次性消费）：
    - 分支 A（普通返回图标）: HookSfAnimStartAnimation -> return_home::takeForSfAnim()
        * layer == 0 时完全绕过 pose.lock（不与 Dart island reader 互相阻塞）
        * layer != 0 时 tryLock 校验 phase ∈ {Bound, Staged}，抢占成功后 revoke 并放锁；若竞争失败则保留 record 不清空
    - 分支 B（收缩至灵动岛）: libapp.so 两个 ARM64 inline hook (island_spring_hook.S)
        * Hook 1: MiuiHomeHyosIslandStartHook   @ startToTargetRect 公共汇合点 (common join)
        * Hook 2: MiuiHomeHyosIslandSpringHook  @ 本地 Folme spring builder 私有列表构建尾段
```

### 四态机与单向不可逆演进（`return_home_handoff.h`）

```text
         首条广播 accept()
  ┌─────────────────────────────┐
  ▼                             │
Retired(0) ──(wrapper 绑定)──► Bound(1) ──(cold local join)──► Staged(2) ──(校验+CAS)──► Applied(3)
  ▲                             │                                │
  └──── 任意时刻新广播/换代 ────┴────────── revoke() ────────────┘
        (无锁 stlr Retired，从不等待 Dart mutator 放锁)
```

---

## 3. 核心底层工程技术拆解

### 3.1 Common-Join 无条件解除旧调用（`island_spring_hook.S:49-65`）

`MiuiHomeHyosIslandStartHook` 挂在 `startToTargetRect` 冷/热路径必经的公共汇合点（common join），**进入后的第一件事是在不抢锁的情况下直接执行**：

```asm
stlr xzr, [g_island_pose + 56]   // pose.frame = 0
```

- **设计精妙之处**：即使发生热启动（warm start，绕过冷缓存同步）、动画被打断后同一栈帧地址复用，甚至当前处于 `pose.lock` 竞争状态（`busy_restart`），旧的 `frame` 指针也会被**立即无条件清零**，确保后续残留的 builder 调用绝无可能误认领同一栈地址上的旧姿态。
- 仅当当前是冷启动（`multiSpring == false`）、枚举匹配 `CLOSE_TO_ELEMENT`、`ignoreStart == null`、`RemoteSurfaceController.isElement == true`、单应用列表（growable list `cid=92, Smi len=2` → backing array `cid=90`）且 `holder.target` 的 `(task, layer)` 完全命中后，才经 `advance 1 -> 2`（`Bound -> Staged`）写入当前 `x29` 作为 `pose.frame`。

### 3.2 Dart Mutator 事务化几何提交与 GC / Safepoint 安全（`island_spring_hook.S:124-267`）

进入第二阶段 `MiuiHomeHyosIslandSpringHook`（本地 Folme 正在构建 40 槽私密 `(key, (end, start))` 数组，尚未发布给动画器）后：

1. **绝不跨 Safepoint 缓存 Dart 对象指针**：每次都在第二阶段通过 `[x26 + #0x78]`（Isolate 静态字段表）+ `cache_slot` 重新取回活的 `SurfaceParamsCache`。
2. **全量只读校验前置**：在修改任何 Dart 堆字节前，逐项验证 `phase == Staged`、调用者返回地址 `*(x29 + 8) == builder_return`、调用者帧指针 `*(x29) == pose.frame`（校验后立即 `stlr xzr` 清空，保证单次尝试语义）、`CLOSE_TO_ELEMENT`、单应用 `(task, layer)`、40 槽数组 `cid=90`、4 个新分配 `record(cid=67) -> double(cid=62)` 盒子以及几何不变量（`2*cx == w && 2*cy == h && w > 0 && h > 0 && cache == (w, h, 0, 0)`）。
3. **单次非阻塞 `tryLock` + `CNTVCT_EL0` 硬件时钟截止检查**：
   - Mutator 线程使用单次 `ldaxr/stxr` 尝试拿 `pose.lock`，竞争失败直接 `.Lbusy` 旁路，**绝不在渲染/动画线程自旋**。
   - `advance 2, 3` 先执行 `isb; mrs x12, cntvct_el0` 对比 `pose.deadline`（无需调用 `clock_gettime`，零外部调用、零 safepoint 风险），再用 `ldaxr/stlxr` 原子将 `Staged -> Applied`。
   - **ABA 防护**：因为外部新发布 `Bound` 必须持有 `pose.lock`，在旧 builder 持锁期间不可能完成 `Staged -> Retired -> Bound -> Staged` 循环；若外部无锁 `revoke()` 将 `phase` 改写为 `Retired`，`advance` 的 `cmp` 会直接失败并安全退出。
4. **原子级热区写入**：`advance 2, 3` 成功后，到最后一条存储 `ignoreStart = false`（`[x0 + #0x17]`）之间**零分支、零函数调用、零 safepoint**，一次性把归一化比例乘以当前 `(w, h)` 回写进 4 个新 boxed `double` 和 `SurfaceParamsCache` 的 `(width, height, top, left)`。
5. **寄存器与浮点标志位完整保护**：176 字节（`0xb0`）16 字节对齐栈帧保存恢复 `x5..x13`、`x17`、`nzcv`、`fpsr` 与 SIMD `q0..q3`，严格维持 Dart AOT 约定寄存器 `x15`/`x22`/`x26`/`x27`/`x28`/`x29`/`x30` 不被污染。

### 3.3 结构化解析器与 32 版桌面全量实测（`dart_runtime_resolver.cpp:920-1155`）

`ResolveIslandSpringSite` 从 `startPop` 的 `RemoteSurfaceController.isElement` 选择器出发，顺着调用链追踪两级转发、`startToTargetRect`（验证冷/热汇合点 4 条 displaced 指令与 `SurfaceParamsCache` 4 个双精度存储）以及 `MatchSpringBuilder`（验证 4 通道 `centerX/centerY/width/height` 的 TLAB 分配、双 `double` 盒与记录构造器），最后再用 `SfAppOnlyGate` 独立交叉校验 `manager_slot` → `surfaceHolderParams` → `observable.value` → `(task, layer)` 偏移，要求全局候选数严格等于 `1`。

在 KeiHome 本机留档的全部 **32 个** 桌面 `libapp.so` 样本上直接编译运行 MBGH 生产 `ResolveIslandSpringSite` 的实测结果：

| 版本族 | 样本数量 | 命中结果 | 说明 |
| --- | ---: | --- | --- |
| **Android 17 / HyperOS 4.1 新通道**（`1029`, `1032`, `1036`, `1052`, `1383`） | 5 | **5 / 5 全部命中 (`ok=1`)** | 跨 `1029` 到 `1383`、`1052` 均精确解析 6 项字段（`start`/`spring`/`builder_return`/`element_pool`/`manager_slot`/`cache_slot`） |
| 旧通道 Phone（`7722`–`9263`, `0308`–`0344`） | 20 | **0 / 20（全部 fail-closed）** | 严格拒绝，零误命中 |
| POCO（`poco-0330`–`poco-0346`）与旧 Pad（`pad-5490`） | 7 | **0 / 7（全部 fail-closed）** | 严格拒绝，零误命中 |

具体命中地址实测表：

| Home 版本 | `start_offset` (common join) | `offset` (spring builder) | `builder_return` | `element_pool` | `manager_slot` | `cache_slot` |
| --- | --- | --- | --- | --- | --- | --- |
| `1029` | `0x18c90f8` | `0x18ca47c` | `0x18c9a70` | `0x2a438` | `0x2e00` | `0x4568` |
| `1032` | `0x18c760c` | `0x18c8990` | `0x18c7f84` | `0x2a628` | `0x2e00` | `0x4568` |
| `1036` | `0x18c71d8` | `0x18c855c` | `0x18c7b50` | `0x2a628` | `0x2e00` | `0x4568` |
| `1052` | `0x19adfec` | `0x19af370` | `0x19ae964` | `0x2b2d0` | `0x30f8` | `0x4870` |
| `1383` | `0x195e9e8` | `0x195fd6c` | `0x195f360` | `0x2b3a8` | `0x30f8` | `0x4678` |

### 3.4 三套极轻量的宿主机测试工程

1. **`tests/island_spring_hook_test.py`（149 行）**：现场用 `aarch64-linux-android36-clang` + `ld.lld --defsym=...` + `llvm-objcopy` 编译链接**真实生产 `.S` 汇编**，在 Unicorn 2 中构造最小 Dart 压缩指针内存布局，跑完 **15 个场景**（`ok` + 14 个负向拦截：`interrupted`/`warm`/`busy_restart`/`revoked`/`expired`/`owner`/`task`/`layer`/`busy`/`caller`/`array`/`box`/`geometry`/`cache`），并断言全部 14 个拒收场景下目标堆内存**逐字节未修改**，以及 `NZCV`、`Q0..Q3` 完全无损。
2. **`tests/island_spring_test.cpp`（55 行）**：在真实 `1036` 镜像上对 **21 个关键指令字**逐一置零做单字破坏性负向测试，强验证 resolver 缺任一锚点即归零返回 `false`。
3. **`tests/return_home_handoff_test.cpp`（53 行）**：纯 C++ 宿主机状态机测试，精准覆盖「无锁旁路（`layer=0` 不受 `pose.lock` 影响）」「竞争保留已绑定记录」「重复消费/过期/换代/顺序回退拦截」。

---

## 4. 与 KeiHome 的最新共存核验（对比 `47339b7d`）

> 此前 `docs/miui-back-gesture-hook-coexistence.md` 停留在 `MBGH 840946f` 与 `Home 1029/1036`。本次扩充核对了 KeiHome 后续新增的 Pad Dock、Pad Recents、Drawer Background、Small Folder Scale、MAML HD Scale 与 TopTaskGuard 全部安装位点。

1. **`libapp.so`（6 版离线双向跨补丁实测）**：
   - 在 `1029`/`1032`/`1036`/`1052`/`1383`（MBGH 8 站点）与 `0344`（MBGH 6 站点）上，与 KeiHome 全量扩充候选站点（181–194 条记录）对比：**0 字节重叠、0 同 4 KiB 页、0 同 16 KiB 页、双向交叉解析 0 破坏**。
   - 距离最近的一对为 MBGH `island.start` 与 KeiHome Pad Dock `floating.start_gest`（`pad_dock_hooks.cpp:230`），间距仍高达 **`25,004 B`（`0x61ac`，`1383` 上为 `25,032 B`）**。
2. **`libapp_launcher.so`**：MBGH 4 站点 vs KeiHome 3 站点（Wallpaper Reconnect + TopTaskGuard），最小间距 **`≥ 1.98 MiB`**，0 同页、0 双向解析破坏。
3. **near-mmap 空间**：MBGH 两个新站点直接走 LSPosed `InstallInlineHook`（16-byte detour），未主动申请近跳 gap，不直接争抢 KeiHome 的 ±128 MiB near-mmap 桥接窗口。
4. **SystemUI 与 Super Island**：
   - PR #44 **未新增任何 SystemUI Java hook**，仅复用现有 `createLeash` 回调补发第二条广播。
   - KeiHome 的 `SystemUiAppIconRuntime`（超级岛图片/图标替换）、MBGH BarFollow（状态栏岛角色观察）与 PR #44（MiuiHome Dart AOT 窗口收缩弹簧）分属三层，无同方法竞争；MBGH 保留原生动画终点，因此会自然跟随 KeiHome 调整后的岛外观。
5. **唯一真实共享底层面：`libhyper_os_flutter.so` 的 `madvise` GOT**：
   - 双方在 `dlopen` 线程顺序安装时均支持逐槽链式备份（`KeiHome Guard ↔ MBGH Guard → libc::madvise`），工作正常。
   - 需留意理论边界：KeiHome [lsposed_hook_backend.cpp](file:///Users/voyager/voyager%20space/androidGit/KeiHome/app/src/main/cpp/lsposed_hook_backend.cpp#L326-L352) 先原子读 `previous` 再加模块内 `g_code_patch_mutex` 覆盖写入（非 slot CAS），若未来出现跨模块并发线程同时打 `madvise` GOT 补丁，存在 lost-update 断链风险；后续可升级为 slot CAS 重读重链。

**共存结论**：KeiHome 可与 MBGH `57be66c` 安全共存，无需因 PR #44 关闭 Pad Dock、Pad Recents、手势条玻璃或超级岛图标能力（实际双模块真机加载时序与 GC 压力仍待实机验收）。

---

## 5. KeiHome 值得吸收的模式 vs 不建议复制的权衡

### 值得吸收（按优先级）

1. **P0 · 两阶段「身份暂存 → 重验提交」状态机**：适合跨多 AOT 入口传递短暂上下文的模块（如 Pad Dock 悬浮触发过渡、Pad Recents 进出、Wallpaper Reconnect）；只保存纯标量身份（`owner_epoch`/`sequence`/`deadline`/`caller_pc`/`parent_fp`），**绝不跨 safepoint 持久化 Dart 堆指针**。
2. **P0 · 失效清理放在所有路径必经的 Common Join**：对于一次性过渡状态，把清旧 token 放在冷/热/打断/复用全部经过的公共汇合点（且置于锁前），比堆砌超时阈值更能根治同栈地址复用与中断残留。
3. **P0 · 补齐 KeiHome `native_resolver_fingerprint_test` 的补丁清单与双向共存矩阵**：将 `PadDock`、`PadRecents`、`DrawerBackground`、`SmallFolderScale`、`MamlHdScale`、`TopTaskGuard` 全部纳入 `--dump-patches`，避免未来共存审计漏掉新增功能站点。
4. **P1 · 给 KeiHome 的 `.S` 汇编桥接引入 Unicorn 2 + `ld.lld` 真机码宿主机测试**：效仿 `island_spring_hook_test.py` 直接汇编链接生产 `.S` 文件，进一步加入非零 `x28` heap base、全寄存器/SIMD 随机哨兵及「关闭开关 vs 原始 displaced 指令」差分执行校验，低成本锁死寄存器与 flags 回归。
5. **P1 · 非阻塞单次 `tryLock` + 无锁 `revoke` + 硬件时钟 `CNTVCT_EL0`**：Dart mutator 热路径绝不自旋、绝不调 JNI/外部时间函数；但在 KeiHome 中建议额外维护低开销原子拒绝计数器（区分 `busy`/`expired`/`wrong_caller`/`wrong_layout`），避免像 MBGH 一样所有失败静默跳 `.Lunlock` 难排障。
6. **P1 · SystemUI 扩展坚持不轻易增加新 Hook 点**：优先从既有稳定回调提取 `transition identity`（`taskId`/`generation`/`sequence`）并让旧回调只能清理自己拥有的对象。

### 不建议直接复制的权衡与风险

| MBGH PR #44 做法 | 潜在风险 | KeiHome 建议策略 |
| --- | --- | --- |
| 固定假设 inline detour 覆盖 `+16` 字节 | 依赖底层 hook 后端未公开的固定 trampoline 长度 | 坚持 KeiHome 现有的精确 4 字节近跳 `B`/`BL` 或可验证 exact patch |
| 双站点串联安装无回滚（`InstallInlineHook(spring) && InstallInlineHook(start)`） | 第一个成功、第二个失败时留下孤立 spring hook 持续付出热路径开销 | 保持 KeiHome 批量解析校验 + 事务回滚习惯 |
| 汇编中硬编码 Dart CID（`67`/`62`/`92`/`90`）与大量固定指令偏移 | 跨 Dart runtime 大版本升级时脆弱（虽然本次 `1029`–`1383` 仍同一 snapshot 家族） | 保持结构化窗口扫描 + 多版本正负矩阵回归 |
| 第二条 wrapper 广播 `tryLock` 失败或乱序到达时直接丢弃 | 无重试/无短时 pending 队列，偶发退回无连续过渡 | 若在 KeiHome 引入两阶段广播，增加有界 pending binding 与乱序兜底 |
| `madvise` 补丁安装依赖单进程 `dlopen` 串行 | 跨模块并发补丁存在 GOT lost-update 理论窗口 | 后续在 `lsposed_hook_backend.cpp` 升级为 slot CAS 重读重链 |
| Unicorn 测试中设置 `x28 = 0`（压缩指针高 32 位为 0） | 无法捕获漏加 `x28 << 32` 的压缩指针解码 bug | 宿主机汇编测试务必使用非零 `x28`（如 `0x0000007a_00000000`） |
