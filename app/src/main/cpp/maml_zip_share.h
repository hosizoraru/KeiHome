// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <stddef.h>
#include <stdint.h>

// Rust MAML opens one ZipArchive<BufReader<File>> per MamlView, and each parses the whole
// central directory of the active theme archive into its own Arc<Shared>. This shares one
// Arc<Shared> between readers of the same unchanged file. zip-0.6.6 already shares Shared
// between clones of an archive; every reader keeps its own file descriptor and buffer.

// Layout authenticated by ResolveMamlZipShare.
inline constexpr size_t kZipReaderBytes = 0x30;
inline constexpr size_t kZipReaderFd = 0x28;
inline constexpr size_t kZipArchiveShared = 0x30;
inline constexpr size_t kZipArchiveBytes = 0x38;
inline constexpr size_t kMamlZipShareCapacity = 4;

// new(result, reader) with result = Result<ZipArchive<BufReader<File>>, ZipError>.
using ZipArchiveOpen = void (*)(void* result, void* reader);
// Arc<zip_archive::Shared>::drop_slow with the final-owned ArcInner pointer in x0.
using ZipSharedRelease = void (*)(void* arc_inner);

struct MamlZipKey {
    uint64_t device, inode, size;
    int64_t modified_sec, modified_nsec, changed_sec, changed_nsec;
    uint64_t path_hash;
};
// Returns false for a descriptor whose archive must not be shared.
using ZipFileIdentity = bool (*)(int fd, MamlZipKey* key);

struct MamlZipShareStats {
    uint64_t hits, misses, bypassed, inserted, evicted, raced;
};

extern "C" {
// Private diagnostic gate, like kh_maml_zip_release_enabled; defaults to enabled.
extern uint32_t kh_maml_zip_share_enabled;
}

// Configure before the constructor hook can run. `open` may be published later through
// PublishMamlZipShareOpen once the hook backend returns the original entry.
void ConfigureMamlZipShare(ZipSharedRelease release, ZipFileIdentity identity);
void PublishMamlZipShareOpen(ZipArchiveOpen open);
// Replacement for the constructor.
void MamlZipShareOpen(void* result, void* reader);
MamlZipShareStats ReadMamlZipShareStats();
// Theme archives under the HyperOS theme roots, identified by fstat and path. An unlinked
// (replaced) file is never shared.
bool MamlThemeArchiveIdentity(int fd, MamlZipKey* key);

#ifndef __ANDROID__
void ResetMamlZipShareForTest();
#endif
