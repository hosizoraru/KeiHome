// SPDX-License-Identifier: Apache-2.0
#pragma once
#include "icon_highlight_profile.h"

// Resolves only Arc<zip::read::zip_archive::Shared>::drop_slow. In the
// authenticated native ABI x0 is the final-owned ArcInner pointer, not &Arc.
// Metadata contains ZIP entries/strings; MAML views and GPU state are excluded.
// Authenticates the reachable normal destructor graph, including ZipFileData
// elements, RawTable<String, usize>, raw vectors, Weak and imported free PLT/GOT.
// Exception landing pads and the implementation interposed behind libc free
// are outside this proof. Unknown graph shapes fail closed.
bool ResolveMamlZipRelease(const IconHighlightImage& image, uintptr_t* address,
                           const char** rejection = nullptr);

// Verifies deferred-execution safety ONLY for an Arc<zip::read::zip_archive::Shared>::drop_slow
// candidate already authenticated by ResolveMamlZipShare's Option<ZipArchive> drop glue
// (never type identity on its own). Proves the bounded reachable normal ARM64 CFG performs
// only pure register/stack/heap/atomic metadata teardown ending in ret or authenticated
// libc free@plt (no indirect calls, no PC-relative loads/addresses, no syscalls/system ops,
// and safe for a 16-byte inline-hook prologue patch). Unknown shapes fail closed.
bool VerifyMamlZipReleaseCandidate(const IconHighlightImage& image, uintptr_t candidate,
                                   const char** rejection = nullptr);
