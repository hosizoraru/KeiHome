// SPDX-License-Identifier: Apache-2.0
#pragma once
#include "icon_highlight_profile.h"
#include "maml_zip_share.h"

struct MamlZipShareTargets {
    // zip::read::ZipArchive<BufReader<File>>::new(result*, reader*) in the Rust MAML image.
    uintptr_t open = 0;
    // Arc<zip::read::zip_archive::Shared>::drop_slow named by the drop glue.
    uintptr_t release = 0;
    size_t call_sites = 0;
    MamlZipLayout layout = MamlZipLayout::kReaderFirst;
};

// Resolves the ZIP archive constructor through its ZipResourceLoader call contract,
// never through the constructor body, across both authenticated Rust layouts:
// - kReaderFirst: BufReader::with_capacity(0x10000) zeroes pos/filled/cap as 3 u64s,
//   reader sits at +0x00, Arc<Shared> at +0x30, Err/None uses null-pointer niche at +0x00;
// - kSharedFirst: BufReader::with_capacity(0x10000) zeroes pos/filled + bool byte at +0x20,
//   Arc<Shared> sits at +0x00, reader at +0x08, Err/None uses bool niche tag 2 at +0x28.
// Every site must name the same constructor, drop_slow, and layout. A nonzero release_root
// (the release resolver's drop_slow) must match the drop glue's tail call. Unknown shapes
// fail closed.
bool ResolveMamlZipShare(const IconHighlightImage& image, uintptr_t release_root,
                         MamlZipShareTargets* out, const char** rejection = nullptr);
