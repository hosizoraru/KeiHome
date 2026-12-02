// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <stddef.h>
#include <stdint.h>

// Rust MAML opens one ZipArchive<BufReader<File>> per MamlView, and each parses the whole
// central directory of the active theme archive into its own Arc<Shared>. This shares one
// Arc<Shared> between readers of the same unchanged file. zip-0.6.6 already shares Shared
// between clones of an archive; every reader keeps its own file descriptor and buffer.

// Layout authenticated by ResolveMamlZipShare.
enum class MamlZipLayout : uint8_t {
    // ZipArchive { reader: BufReader<File> (+0x00), shared: Arc<Shared> (+0x30) };
    // Result::Err / Option::None uses null-pointer niche at +0x00.
    kReaderFirst = 0,
    // ZipArchive { shared: Arc<Shared> (+0x00), reader: BufReader<File> (+0x08) };
    // Result::Err / Option::None uses bool niche value 2 at +0x28 (reader + 0x20).
    kSharedFirst = 1,
};

inline constexpr size_t kZipReaderBytes = 0x30;
inline constexpr size_t kZipReaderFd = 0x28;
inline constexpr size_t kZipArchiveShared = 0x30;
inline constexpr size_t kZipSharedFirstShared = 0x00;
inline constexpr size_t kZipSharedFirstReader = 0x08;
inline constexpr size_t kZipSharedFirstReaderBool = 0x20;
inline constexpr size_t kZipSharedFirstErrTagOffset = kZipSharedFirstReader + kZipSharedFirstReaderBool;
inline constexpr uint8_t kZipSharedFirstErrTag = 2;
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
// Optional `fast_stat` skips readlink on already-authenticated cache hits via fstat.
void ConfigureMamlZipShare(ZipSharedRelease release, ZipFileIdentity identity,
                           MamlZipLayout layout = MamlZipLayout::kReaderFirst,
                           ZipFileIdentity fast_stat = nullptr);
void PublishMamlZipShareOpen(ZipArchiveOpen open);
void ClearMamlZipShareCache();
// Replacement for the constructor.
void MamlZipShareOpen(void* result, void* reader);
MamlZipShareStats ReadMamlZipShareStats();
// Theme archives under the HyperOS theme roots, identified by fstat and path. An unlinked
// (replaced) file is never shared.
bool MamlThemeArchiveIdentity(int fd, MamlZipKey* key);
// Populates only the fstat fields (path_hash = 0) for hit-only lookup against entries
// already authenticated by MamlThemeArchiveIdentity.
bool MamlThemeArchiveStatKey(int fd, MamlZipKey* key);

#ifndef __ANDROID__
void ResetMamlZipShareForTest();
#endif
