// SPDX-License-Identifier: Apache-2.0
// Stateless ARM64 detour for libapp_launcher.so
// TaskStackChangeListenerInner::on_task_changed TopTaskTracker overwrite.
//
// Entry state (at `ldr w8, [x20, #0x3c]`):
//   x20      = &mut old_entry (CachedTaskEntry, 80 bytes)
//   x29-0x60 = &new_entry     (CachedTaskEntry, 80 bytes)
//   w19      = RwLockWriteGuard poison flag (preserved untouched)
//   x16, x17, NZCV = dead/scratch on both allow and skip paths.
//
// CachedTaskEntry layout (verified structurally from ctor + drop_in_place):
//   +0x00: base_pkg: Option<String>           (-1 == None)
//   +0x18: base_intent_action: Option<String> (-1 == None)
//   +0x3c: display_id: i32
//   +0x40: top_activity_type: i32             (0 == UNDEFINED, 1 == STANDARD, 2 == HOME)

.section .rodata.top_task_guard,"a",%progbits
.balign 4
.global kh_top_task_guard_start, kh_top_task_guard_end
.global kh_top_task_guard_entry, kh_top_task_guard_allow, kh_top_task_guard_skip

kh_top_task_guard_start:
kh_top_task_guard_entry:
    // Allow if existing cached entry has no activity_type yet (0 == UNDEFINED).
    ldr w16, [x20, #0x40]
    cbz w16, .Lallow
    // Allow if incoming entry has a populated top_activity_type (!= 0).
    ldur w17, [x29, #-0x20]
    cbnz w17, .Lallow
    // Allow if incoming entry has base_pkg == Some(...) (niche -1 == None).
    ldur x17, [x29, #-0x60]
    cmn x17, #1
    b.ne .Lallow
    // Allow if incoming entry has base_intent_action == Some(...) (niche -1 == None).
    ldur x17, [x29, #-0x48]
    cmn x17, #1
    b.ne .Lallow
    // Allow cross-display migration (display_id at +0x3c -> x29-0x24 in new_entry).
    ldr w16, [x20, #0x3c]
    ldur w17, [x29, #-0x24]
    cmp w16, w17
    b.ne .Lallow
    // Sparse onTaskDescriptionChanged stub trying to clobber a populated entry:
    // jump to on_task_changed's clean unlock + drop_in_place(new_entry) tail.
kh_top_task_guard_skip:
    nop
.Lallow:
    ldr w8, [x20, #0x3c]
kh_top_task_guard_allow:
    nop
kh_top_task_guard_end:
