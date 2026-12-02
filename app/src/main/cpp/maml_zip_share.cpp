// SPDX-License-Identifier: Apache-2.0
#include "maml_zip_share.h"

#include <pthread.h>
#include <sched.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>
#ifdef __ANDROID__
#include <android/log.h>
#endif

#ifndef __ANDROID__
extern "C" {
uint32_t kh_maml_zip_share_enabled = 1;
}
#endif

namespace {
struct Entry {
    MamlZipKey key;
    void* shared; // ArcInner<Shared>*, holding one strong reference for the cache
    uint64_t used;
};

pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
Entry entries[kMamlZipShareCapacity]{};
size_t count = 0;
uint64_t generation = 0;
uint64_t use_clock = 0;
ZipArchiveOpen open_fn = nullptr;
ZipSharedRelease release_fn = nullptr;
ZipFileIdentity identity_fn = nullptr;
ZipFileIdentity fast_stat_fn = nullptr;
uint8_t archive_layout = static_cast<uint8_t>(MamlZipLayout::kReaderFirst);
uint32_t fork_handlers = 0;
MamlZipShareStats stats{};

void Count(uint64_t MamlZipShareStats::*field) {
    __atomic_fetch_add(&(stats.*field), 1, __ATOMIC_RELAXED);
}
bool Same(const MamlZipKey& a, const MamlZipKey& b) {
    return !memcmp(&a, &b, sizeof(a));
}
bool SameStat(const MamlZipKey& a, const MamlZipKey& b) {
    return a.device == b.device && a.inode == b.inode && a.size == b.size &&
            a.modified_sec == b.modified_sec && a.modified_nsec == b.modified_nsec &&
            a.changed_sec == b.changed_sec && a.changed_nsec == b.changed_nsec;
}
uint64_t* Strong(void* shared) { return static_cast<uint64_t*>(shared); }

// Mirrors Arc::drop: Release decrement, Acquire fence before the final destructor.
void Drop(void* shared) {
    if (__atomic_fetch_sub(Strong(shared), 1, __ATOMIC_RELEASE) != 1) return;
    __atomic_thread_fence(__ATOMIC_ACQUIRE);
    __atomic_load_n(&release_fn, __ATOMIC_ACQUIRE)(shared);
}
ZipArchiveOpen Original() {
    // The hook can be live a moment before the backend reports its original entry.
    ZipArchiveOpen open;
    while (!(open = __atomic_load_n(&open_fn, __ATOMIC_ACQUIRE))) sched_yield();
    return open;
}
void Log(const char* event) {
#ifdef __ANDROID__
    const auto s = ReadMamlZipShareStats();
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeMamlShare",
        "%s: hits=%llu misses=%llu bypassed=%llu inserted=%llu evicted=%llu raced=%llu", event,
        (unsigned long long)s.hits, (unsigned long long)s.misses, (unsigned long long)s.bypassed,
        (unsigned long long)s.inserted, (unsigned long long)s.evicted, (unsigned long long)s.raced);
#else
    (void)event;
#endif
}
// A forked child inherits a consistent table and an unlocked mutex.
void BeforeFork() { pthread_mutex_lock(&lock); }
void AfterFork() { pthread_mutex_unlock(&lock); }
}

void ConfigureMamlZipShare(ZipSharedRelease release, ZipFileIdentity identity,
                           MamlZipLayout layout, ZipFileIdentity fast_stat) {
    __atomic_store_n(&archive_layout, static_cast<uint8_t>(layout), __ATOMIC_RELEASE);
    __atomic_store_n(&release_fn, release, __ATOMIC_RELEASE);
    __atomic_store_n(&identity_fn, identity, __ATOMIC_RELEASE);
    __atomic_store_n(&fast_stat_fn, fast_stat, __ATOMIC_RELEASE);
    uint32_t expected = 0;
    if (__atomic_compare_exchange_n(&fork_handlers, &expected, uint32_t{1}, false,
            __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE))
        pthread_atfork(BeforeFork, AfterFork, AfterFork);
}

void PublishMamlZipShareOpen(ZipArchiveOpen open) {
    __atomic_store_n(&open_fn, open, __ATOMIC_RELEASE);
}

void ClearMamlZipShareCache() {
    void* detached[kMamlZipShareCapacity];
    pthread_mutex_lock(&lock);
    ++generation;
    const size_t detached_count = count;
    for (size_t i = 0; i < count; ++i) {
        detached[i] = entries[i].shared;
        entries[i] = {};
    }
    count = 0;
    use_clock = 0;
    pthread_mutex_unlock(&lock);
    for (size_t i = 0; i < detached_count; ++i) Drop(detached[i]);
}

void MamlZipShareOpen(void* result, void* reader) {
    const ZipArchiveOpen open = Original();
    const ZipFileIdentity identity = __atomic_load_n(&identity_fn, __ATOMIC_ACQUIRE);
    const ZipFileIdentity fast_stat = __atomic_load_n(&fast_stat_fn, __ATOMIC_ACQUIRE);
    const auto layout = static_cast<MamlZipLayout>(
            __atomic_load_n(&archive_layout, __ATOMIC_ACQUIRE));
    auto* in = static_cast<uint8_t*>(reader);
    auto* out = static_cast<uint8_t*>(result);
    int fd;
    memcpy(&fd, in + kZipReaderFd, sizeof(fd));
    const bool invalid_niche = layout == MamlZipLayout::kSharedFirst &&
            in[kZipSharedFirstReaderBool] > 1;
    if (!__atomic_load_n(&kh_maml_zip_share_enabled, __ATOMIC_RELAXED) || !identity ||
            !__atomic_load_n(&release_fn, __ATOMIC_ACQUIRE) || invalid_niche) {
        Count(&MamlZipShareStats::bypassed);
        open(result, reader);
        return;
    }

    void* shared = nullptr;
    if (fast_stat) {
        MamlZipKey stat_key{};
        if (fast_stat(fd, &stat_key)) {
            pthread_mutex_lock(&lock);
            for (size_t i = 0; i < count; ++i) {
                if (!SameStat(entries[i].key, stat_key)) continue;
                shared = entries[i].shared;
                __atomic_fetch_add(Strong(shared), 1, __ATOMIC_RELAXED);
                entries[i].used = ++use_clock;
                break;
            }
            pthread_mutex_unlock(&lock);
        }
    }

    uint64_t parse_generation = 0;
    MamlZipKey key{};
    if (!shared) {
        if (!identity(fd, &key)) {
            Count(&MamlZipShareStats::bypassed);
            open(result, reader);
            return;
        }
        pthread_mutex_lock(&lock);
        if (!__atomic_load_n(&kh_maml_zip_share_enabled, __ATOMIC_ACQUIRE)) {
            pthread_mutex_unlock(&lock);
            Count(&MamlZipShareStats::bypassed);
            open(result, reader);
            return;
        }
        parse_generation = generation;
        for (size_t i = 0; i < count; ++i) {
            if (!Same(entries[i].key, key)) continue;
            shared = entries[i].shared;
            // The cache's own reference keeps the count above zero while the lock is held.
            __atomic_fetch_add(Strong(shared), 1, __ATOMIC_RELAXED);
            entries[i].used = ++use_clock;
            break;
        }
        pthread_mutex_unlock(&lock);
    }
    if (shared) {
        // Ok(ZipArchive): the reader moves in, untouched and unread.
        if (layout == MamlZipLayout::kSharedFirst) {
            memcpy(out + kZipSharedFirstShared, &shared, sizeof(shared));
            memcpy(out + kZipSharedFirstReader, in, kZipReaderBytes);
        } else {
            memcpy(out, in, kZipReaderBytes);
            memcpy(out + kZipArchiveShared, &shared, sizeof(shared));
        }
        if (__atomic_add_fetch(&stats.hits, 1, __ATOMIC_RELAXED) % 256 == 1) Log("shared");
        return;
    }

    Count(&MamlZipShareStats::misses);
    open(result, reader);
    int parsed_fd;
    if (layout == MamlZipLayout::kSharedFirst) {
        if (out[kZipSharedFirstErrTagOffset] == kZipSharedFirstErrTag) return; // Err(ZipError)
        memcpy(&parsed_fd, out + kZipSharedFirstReader + kZipReaderFd, sizeof(parsed_fd));
        memcpy(&shared, out + kZipSharedFirstShared, sizeof(shared));
    } else {
        uint64_t ok;
        memcpy(&ok, out, sizeof(ok));
        if (!ok) return; // Err(ZipError)
        memcpy(&parsed_fd, out + kZipReaderFd, sizeof(parsed_fd));
        memcpy(&shared, out + kZipArchiveShared, sizeof(shared));
    }
    // The file must not have changed while its directory was parsed.
    MamlZipKey after{};
    if (parsed_fd != fd || !identity(fd, &after) || !Same(after, key)) return;
    if (!shared) return;

    void* dropped[kMamlZipShareCapacity + 1];
    size_t drops = 0;
    bool raced = false;
    pthread_mutex_lock(&lock);
    if (parse_generation != generation ||
            !__atomic_load_n(&kh_maml_zip_share_enabled, __ATOMIC_ACQUIRE)) {
        pthread_mutex_unlock(&lock);
        return;
    }
    __atomic_fetch_add(Strong(shared), 1, __ATOMIC_RELAXED);
    for (size_t i = 0; i < count; ++i) raced = raced || Same(entries[i].key, key);
    if (raced) {
        dropped[drops++] = shared;
    } else {
        // A replaced theme file keeps its path; its old directory is no longer shared.
        for (size_t i = 0; i < count;) {
            if (entries[i].key.path_hash != key.path_hash) { ++i; continue; }
            dropped[drops++] = entries[i].shared;
            entries[i] = entries[--count];
        }
        if (count == kMamlZipShareCapacity) {
            size_t oldest = 0;
            for (size_t i = 1; i < count; ++i)
                if (entries[i].used < entries[oldest].used) oldest = i;
            dropped[drops++] = entries[oldest].shared;
            entries[oldest] = entries[--count];
        }
        entries[count++] = {key, shared, ++use_clock};
    }
    pthread_mutex_unlock(&lock);
    if (raced) Count(&MamlZipShareStats::raced);
    else {
        Count(&MamlZipShareStats::inserted);
        __atomic_fetch_add(&stats.evicted, drops, __ATOMIC_RELAXED);
        Log("inserted");
    }
    for (size_t i = 0; i < drops; ++i) Drop(dropped[i]);
}

MamlZipShareStats ReadMamlZipShareStats() {
    MamlZipShareStats s;
    s.hits = __atomic_load_n(&stats.hits, __ATOMIC_RELAXED);
    s.misses = __atomic_load_n(&stats.misses, __ATOMIC_RELAXED);
    s.bypassed = __atomic_load_n(&stats.bypassed, __ATOMIC_RELAXED);
    s.inserted = __atomic_load_n(&stats.inserted, __ATOMIC_RELAXED);
    s.evicted = __atomic_load_n(&stats.evicted, __ATOMIC_RELAXED);
    s.raced = __atomic_load_n(&stats.raced, __ATOMIC_RELAXED);
    return s;
}

bool MamlThemeArchiveStatKey(int fd, MamlZipKey* key) {
    if (fd < 0 || !key) return false;
    struct stat st;
    if (fstat(fd, &st) || !S_ISREG(st.st_mode) || st.st_nlink == 0) return false;
    *key = {};
    key->device = uint64_t(st.st_dev);
    key->inode = uint64_t(st.st_ino);
    key->size = uint64_t(st.st_size);
#ifdef __APPLE__
    key->modified_sec = st.st_mtimespec.tv_sec;
    key->modified_nsec = st.st_mtimespec.tv_nsec;
    key->changed_sec = st.st_ctimespec.tv_sec;
    key->changed_nsec = st.st_ctimespec.tv_nsec;
#else
    key->modified_sec = st.st_mtim.tv_sec;
    key->modified_nsec = st.st_mtim.tv_nsec;
    key->changed_sec = st.st_ctim.tv_sec;
    key->changed_nsec = st.st_ctim.tv_nsec;
#endif
    return true;
}

bool MamlThemeArchiveIdentity(int fd, MamlZipKey* key) {
    if (fd < 0 || !key) return false;
    char link[32];
    snprintf(link, sizeof(link), "/proc/self/fd/%d", fd);
    char path[256];
    const ssize_t length = readlink(link, path, sizeof(path) - 1);
    if (length <= 0 || length >= ssize_t(sizeof(path) - 1)) return false;
    path[length] = 0;
    static const char* const roots[] = {
        "/data/system/theme/", "/product/media/theme/", "/system/media/theme/",
    };
    bool theme = false;
    for (const char* root : roots) theme = theme || !strncmp(path, root, strlen(root));
    // An unlinked file (a theme replaced by rename) reads as "<path> (deleted)": its key
    // would never match the path again, so the same-path eviction could not retire it.
    static const char kDeleted[] = " (deleted)";
    const size_t suffix = sizeof(kDeleted) - 1;
    if (size_t(length) >= suffix && !memcmp(path + length - suffix, kDeleted, suffix)) return false;
    if (!theme || !MamlThemeArchiveStatKey(fd, key)) return false;
    uint64_t hash = 1469598103934665603ull;
    for (ssize_t i = 0; i < length; ++i) hash = (hash ^ uint8_t(path[i])) * 1099511628211ull;
    key->path_hash = hash;
    return true;
}

#ifndef __ANDROID__
void ResetMamlZipShareForTest() {
    ClearMamlZipShareCache();
    __atomic_store_n(&open_fn, nullptr, __ATOMIC_RELEASE);
    __atomic_store_n(&release_fn, nullptr, __ATOMIC_RELEASE);
    __atomic_store_n(&identity_fn, nullptr, __ATOMIC_RELEASE);
    __atomic_store_n(&fast_stat_fn, nullptr, __ATOMIC_RELEASE);
    __atomic_store_n(&archive_layout, static_cast<uint8_t>(MamlZipLayout::kReaderFirst), __ATOMIC_RELEASE);
    __atomic_store_n(&kh_maml_zip_share_enabled, uint32_t{1}, __ATOMIC_RELAXED);
    stats = {};
}
#endif
