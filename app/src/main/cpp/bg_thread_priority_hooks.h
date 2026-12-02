// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <stdbool.h>

// Scans loaded target launcher libraries (librust_maml_sdk.so, libapp_launcher.so,
// libresources_frb.so) and installs scoped PLT hooks on setpriority@LIBC.
// Safe to invoke repeatedly across BackfillLoadedLibraries and OnLsposedLibraryLoaded.
void InstallBgThreadPriority();

// Called only from the authenticated com.miui.home policy worker so inherited
// hyos_spawner hooks in unrelated children remain pure pass-throughs.
void PrepareBgThreadPriorityOwner();

// Transitions background thread priority governance on or off in-process.
// Enabling demotes currently running allowlisted background threads to nice 0;
// disabling (or lease expiry) restores them to their recorded original nice.
void SetBgThreadPriorityEnabled(bool enabled);
