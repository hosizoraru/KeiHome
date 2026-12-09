# 深浅色壁纸搭配

在「桌面 → 深色模式设置 → 壁纸 → 深浅色壁纸搭配」（设置搜索也可直达）中，可以为浅色和深色两个系统外观模式分别选择一套「系统个性化」搭配。每一项显示系统保存的锁屏和桌面预览，并标明当前模式与另一模式的绑定状态；选择「保持当前壁纸搭配」后，进入该模式时继续保留当时的搭配。搭配调度使用系统权威深浅色状态，与 KeiHome 自身的配色和壁纸调暗设置分别生效。

## HyperOS 应用链路

主题管理器 `11.5.6.0` / `11.6.2.2` 的 `TemplateApplyController` 通过 `com.miui.aod` 的 `miui.keyguard.editor.templatefileprovider` 读写历史搭配。KeiHome 的 `system_server` 作用域通过同一提供方调用 `callGetHistoryTemplates`、`callGetFileDescriptor` 与 `callApplyHistoryTemplate`，锁屏样式、景深以及桌面壁纸继续由 HyperOS 原生应用。UI 面板只接收轻量搭配摘要、同步状态与按 `previewToken` 缓存的缩略图，避免冗余重拉。

### 搭配标识与三层匹配

HyperOS 每次在 `current/` 与 `history/<ts>/` 之间归档和应用搭配时，都会改写大量运行时生成字段：例如累加 `matrixArr` 平移量、`offset` 浮点符号与偏移、自动推算时钟色值与位置比例（`clockTopRatio`、`timeWidth`、`primaryColor`、`blendColor` 等）、`randomColorType`、`home.magicType`、`extraInfo.loopType`、`cropSubject`/`depthVideo` 搬迁路径以及嵌套的 `lastUpdate`。旧版黑名单规范化在这些变动下会导致深色切回浅色时哈希漂移失配。

新版 `WallpaperPresetIdentity` 采用 **v2 白名单指纹（`v2:<sha256>`）+ `m2:<sha256>` 媒体摘要 + 三层解析**：

1. **核心媒体 + 作者意图白名单**：仅对锁屏/桌面底层图像与可选视频的内容摘要，以及作者显式配置的时钟样式（字体、字重、景深、镂空、手动锁定色值等）、签名、涂鸦、智能画框、壁纸模糊/类型和取整后的 `positionInfo` 裁剪框计算 v2 指纹；当主路径缺失时回退至安全校验后的模板资产或系统只读壁纸目录（排除 `live_picker`、`super_wallpaper`、`linkage_video` 与第三方壁纸）。
2. **三层解析 (`resolveWallpaperPreset`)**：优先 **Tier 1 `EXACT`**（v2 精确键）→ **Tier 2 `LEGACY_V1`**（无感升级 1.21.0 旧版首选键，UI 打开时同步写回规范 v2 + `mediaKey`）→ **Tier 3 `UNIQUE_MEDIA`**（当且仅当历史与当前目录中唯一一套搭配使用相同底层媒体摘要时自动恢复；存在多套同底图搭配时返回 `Ambiguous` 并提示用户重新指定，不猜测误套）。

### 冷启动重试与双线程状态机

`com.miui.aod:keyguardeditor` 的 `ProcessManager` 在息屏或解锁空闲时会主动自杀进程；冷启动期间首次跨进程调用可能直接返回 `null` 或瞬态 Binder 异常，且 `callApplyHistoryTemplate` 会同步阻塞至多 `5–20s`。为此：

- **`HyperOsWallpaperPresets`**：统一通过 `Binder.clearCallingIdentity()` 执行系统提供方与 `Settings.Secure` 读写，复用 `LoadedApk` 类加载器（保持 API 102 零 ClassLoader 泄漏）；对 `callGetHistoryTemplates` 提供 `400ms`、`1000ms` 两轮冷启动退避重试，对 `callGetFileDescriptor` 提供 `250ms` 重试；支持 Phone (`small_*`) 与 Pad/Fold (`large_portrait_*` / `large_landscape_*`) 预览图读取，并暴露快速 `readCurrent()` 验证与 `currentArchivable`/`currentUnsupported` 提示。
- **`WallpaperPresetMonitor` + `WallpaperPresetSyncPolicy`**：拆分为控制线程（`KeiHomeWallpaperPresets`，处理配置钩子、广播、偏好监听与毫秒级状态查询 IPC）与应用工作线程（`KeiHomeWallpaperPresetApply`，并通过 `RestartableMonitor.auxiliaryThreads` 纳入 API 102 热重载退出等待）：
  - 直接挂钩 `LauncherActivityConfigHook` 的真实 `CONFIG_UI_MODE` 回调并优先读取 `Resources.getSystem().configuration`，不再与壁纸调暗表面刷新混用；
  - 对并发连切采用 **latest-wins** 队列收敛；
  - 应用返回后执行最多 3 轮（`0ms` / `300ms` / `700ms`）`readCurrent()` 实证校验，失败时以 `800ms` / `2000ms` / `4000ms` 退避重试，并在近期应用或壁纸变化 4 秒窗口内为暂态 `Missing` 保留 `800ms` / `1500ms` 重试；
  - 仅在当前模式尚未收敛时响应 `ACTION_WALLPAPER_CHANGED`（不干预用户手动更换的壁纸）与 `ACTION_USER_PRESENT`（解锁后自动恢复先前失败项），同时支持 UI 点击未生效或失败项通过 `APPLY_NOW` 立即重试与 `500ms` 状态轮询。

## 实机验证

- **验证设备与版本**：Xiaomi 17 Pro `pandora`（`192.168.31.48:5325`，`OS4.0.8.0.XBLCNXM`，Android 17 / API 37，桌面 `Home 330`，AOD 编辑器 `DEV-2461.1.0.1-11041541`）。
- **构建与覆盖安装 / API 102 热重载**：`1.22.0+g74b741b.b1111.dirty`（`versionCode = 122001111`）Release APK 覆盖安装后，无需重启即完成 `system_server`（`PID 3920`）、`com.android.systemui`（`6355`）、`com.android.thememanager`（`4231`）、`com.android.settings`（`32396`）、`com.miui.securitycenter*` 及活跃桌面（`4454`）的 API 102 Java 热重载。
- **6 项实机验收**：
  1. **UI、视觉 QA 与旧配置无感升级**：闭卡展示已配置摘要，面板打开默认匹配系统当前模式（浅色），双缩略图无闪烁加载，实机触发 1 次 `callGetHistoryTemplates` 400ms 冷启动重试并在 UI 内自动将 1.21.0 旧键迁移至 `v2` + `mediaKey`。
  2. **静态图片 4 轮深浅色往返**：`Light ↔ Dark ↔ Light ↔ Dark ↔ Light` 全部命中 `Tier=EXACT` 与 `verified=true`（单次 `1156–2200ms`），`current/wallpaper` 与 `current/wallpaper_home` SHA-256 逐轮严格对齐 Preset A（`4493d36b...`）与 Preset B（`c32d2f08...`）。
  3. **动态景深视频往返**：`Light`（静态 Preset A）↔ `Dark`（动态景深视频 `6690fd75...` + `videoWallpaper` `0628dfb6...`）往返核对双文件 SHA-256 与 `verified=true` 全部通过。
  4. **快速连切收敛**：后台 `~1s` 内连切 `yes → no → yes → no`，控制线程即时 `DeferWhileApplying` 合并三次中间事件，待首轮应用结束后一次性收敛到最终浅色 Preset A（`4493d36b...`）。
  5. **AOD 编辑器冷启动恢复**：确认 `com.miui.aod:keyguardeditor` 未驻留后切换深色，系统线程触发 `400ms` 重试并在 `1027ms` 内成功应用 Preset B（`verified=true`）。
  6. **息屏（Dozing）切换**：息屏状态下从深色切回浅色直接在 `2025ms` 内完成应用与校验（`4493d36b...`）。
- **基线恢复与本地检查**：测试后已清除两档测试绑定（恢复「保持当前壁纸搭配」），恢复 `Night mode: yes`（`ui_night_mode = 2`）与原壁纸 Preset A（`4493d36b...`）。本地通过 `scripts/checks.py i18n --run`（2497 条资源、3 语种 0 错误）、`wallpaper-dimming --run`、`hook-lifecycle --run` 及 `:app:testDebugUnitTest :app:compileDebugAndroidTestKotlin`；`:app:assembleRelease` 成功，`:app:lintRelease` 在壁纸搭配改动文件 0 错误（仅余上游无关 `Navigation.kt:382` 既有一处 `LocalContextGetResourceValueCall` 报错）。
