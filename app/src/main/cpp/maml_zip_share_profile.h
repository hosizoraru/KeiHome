// SPDX-License-Identifier: Apache-2.0
#pragma once
#include "icon_highlight_profile.h"

struct MamlZipShareTargets {
    // zip::read::ZipArchive<BufReader<File>>::new(result*, reader*) in the Rust MAML image.
    uintptr_t open = 0;
    // Arc<zip::read::zip_archive::Shared>::drop_slow named by the drop glue.
    uintptr_t release = 0;
    size_t call_sites = 0;
};

// Resolves the ZIP archive constructor through its ZipResourceLoader call contract,
// never through the constructor body:
// - BufReader::with_capacity(0x10000) builds the 0x30-byte reader with its fd at +0x28;
// - new(x0 = result, x1 = that reader) is followed by an Err test of result word 0;
// - the Ok path drops Option<ZipArchive>, whose glue releases Arc<Shared> at +0x30
//   by tail-calling Arc<Shared>::drop_slow.
// A nonzero release_root (the release resolver's drop_slow) must be that tail call;
// sites naming another one are ignored. With release_root 0 the drop glue names it, and
// every site must agree. Every matching site must name the same constructor. Unknown
// shapes fail closed.
bool ResolveMamlZipShare(const IconHighlightImage& image, uintptr_t release_root,
                         MamlZipShareTargets* out, const char** rejection = nullptr);
