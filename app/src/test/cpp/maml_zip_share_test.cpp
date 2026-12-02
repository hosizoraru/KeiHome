// SPDX-License-Identifier: Apache-2.0
// Host ownership test for the shared Rust MAML ZIP directory. Run under ASan/UBSan and TSan.
#include "maml_zip_share.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>
#include <atomic>
#include <map>
#include <mutex>
#include <thread>
#include <vector>

namespace {
// ArcInner<Shared>: strong, weak, then data.
struct Arc { uint64_t strong, weak; int file; };
std::atomic<int> parses{0}, released{0};
std::mutex files_lock;
std::map<int, MamlZipKey> files; // fd -> identity; absent = not shareable
std::atomic<int> change_during_parse{-1};
MamlZipLayout active_layout = MamlZipLayout::kReaderFirst;
Arc err_sentinel{1, 1, -1};

MamlZipKey Key(uint64_t inode, uint64_t path, int64_t modified = 1) {
    MamlZipKey key{};
    key.device = 7; key.inode = inode; key.size = 4096; key.modified_sec = modified;
    key.path_hash = path;
    return key;
}
bool Identity(int fd, MamlZipKey* key) {
    std::lock_guard<std::mutex> guard(files_lock);
    auto it = files.find(fd);
    if (it == files.end()) return false;
    *key = it->second;
    return true;
}
void Release(void* shared) {
    auto* arc = static_cast<Arc*>(shared);
    assert(__atomic_load_n(&arc->strong, __ATOMIC_ACQUIRE) == 0);
    released.fetch_add(1);
    delete arc;
}
// Fake constructor: fd -1 fails; otherwise moves the reader and allocates a new Arc.
void Open(void* result, void* reader) {
    auto* in = static_cast<uint8_t*>(reader);
    auto* out = static_cast<uint8_t*>(result);
    int fd;
    memcpy(&fd, in + kZipReaderFd, sizeof(fd));
    parses.fetch_add(1);
    if (fd == change_during_parse.load()) {
        std::lock_guard<std::mutex> guard(files_lock);
        files[fd].modified_sec += 1;
    }
    if (fd == -1) {
        // Seed matching fd and a live sentinel Arc so only the layout's Err
        // discriminant prevents MamlZipShareOpen from caching or touching strong.
        memset(out, 0, kZipArchiveBytes);
        Arc* sentinel = &err_sentinel;
        if (active_layout == MamlZipLayout::kSharedFirst) {
            memcpy(out + kZipSharedFirstShared, &sentinel, sizeof(sentinel));
            memcpy(out + kZipSharedFirstReader + kZipReaderFd, &fd, sizeof(fd));
            out[kZipSharedFirstErrTagOffset] = kZipSharedFirstErrTag;
        } else {
            memcpy(out + kZipReaderFd, &fd, sizeof(fd));
            memcpy(out + kZipArchiveShared, &sentinel, sizeof(sentinel));
        }
        return;
    }
    Arc* arc = new Arc{1, 1, fd};
    if (active_layout == MamlZipLayout::kSharedFirst) {
        memcpy(out + kZipSharedFirstShared, &arc, sizeof(arc));
        memcpy(out + kZipSharedFirstReader, in, kZipReaderBytes);
    } else {
        memcpy(out, in, kZipReaderBytes);
        memcpy(out + kZipArchiveShared, &arc, sizeof(arc));
    }
}
struct View {
    uint8_t result[kZipArchiveBytes];
    Arc* arc() const {
        Arc* a;
        const size_t offset = active_layout == MamlZipLayout::kSharedFirst
            ? kZipSharedFirstShared : kZipArchiveShared;
        memcpy(&a, result + offset, sizeof(a));
        return a;
    }
    bool is_err() const {
        if (active_layout == MamlZipLayout::kSharedFirst)
            return result[kZipSharedFirstErrTagOffset] == kZipSharedFirstErrTag;
        uint64_t word;
        memcpy(&word, result, sizeof(word));
        return word == 0;
    }
};
View Make(int fd, uint8_t bool_byte = 0) {
    uint8_t reader[kZipReaderBytes];
    memset(reader, 0xa5, sizeof(reader));
    reader[0] = 1; // non-null buffer pointer
    reader[kZipSharedFirstReaderBool] = bool_byte;
    memcpy(reader + kZipReaderFd, &fd, sizeof(fd));
    View view{};
    MamlZipShareOpen(view.result, reader);
    if (fd != -1) {
        const size_t reader_offset = active_layout == MamlZipLayout::kSharedFirst
            ? kZipSharedFirstReader : 0;
        assert(!memcmp(view.result + reader_offset, reader, kZipReaderBytes));
    }
    return view;
}
// Rust's Arc::drop for a view's archive.
void Drop(const View& view) {
    Arc* arc = view.arc();
    if (__atomic_fetch_sub(&arc->strong, 1, __ATOMIC_RELEASE) != 1) return;
    __atomic_thread_fence(__ATOMIC_ACQUIRE);
    Release(arc);
}
void Setup(MamlZipLayout layout) {
    ResetMamlZipShareForTest();
    active_layout = layout;
    parses = 0; released = 0; change_during_parse = -1;
    files.clear();
    ConfigureMamlZipShare(Release, Identity, layout);
    PublishMamlZipShareOpen(Open);
}
uint64_t Strong(const View& view) { return __atomic_load_n(&view.arc()->strong, __ATOMIC_ACQUIRE); }

size_t RunSuite(MamlZipLayout layout) {
    size_t checks = 0;
    // Same unchanged file: one parse, one shared directory, counts include the cache.
    Setup(layout);
    files[10] = Key(1, 100); files[11] = Key(1, 100);
    View a = Make(10), b = Make(11), c = Make(10);
    assert(parses == 1 && a.arc() == b.arc() && b.arc() == c.arc() && Strong(a) == 4);
    Drop(a); Drop(b); Drop(c);
    assert(released == 0 && ReadMamlZipShareStats().hits == 2 && ReadMamlZipShareStats().inserted == 1);
    checks += 2;

    // Non-theme descriptors, invalid niche byte, and the disabled gate keep per-view directories.
    Setup(layout);
    View x = Make(30), y = Make(30);
    assert(parses == 2 && x.arc() != y.arc() && ReadMamlZipShareStats().bypassed == 2);
    Drop(x); Drop(y);
    assert(released == 2);
    files[10] = Key(1, 100);
    if (layout == MamlZipLayout::kSharedFirst) {
        View bad1 = Make(10, kZipSharedFirstErrTag), bad2 = Make(10, kZipSharedFirstErrTag);
        assert(bad1.arc() != bad2.arc() && ReadMamlZipShareStats().bypassed == 4);
        Drop(bad1); Drop(bad2);
        checks += 1;
    }
    kh_maml_zip_share_enabled = 0;
    View d1 = Make(10), d2 = Make(10);
    assert(d1.arc() != d2.arc());
    Drop(d1); Drop(d2);
    kh_maml_zip_share_enabled = 1;
    checks += 2;

    // Err results pass through and are never cached (nor is the Err payload's Arc touched).
    Setup(layout);
    __atomic_store_n(&err_sentinel.strong, uint64_t{1}, __ATOMIC_RELEASE);
    files[-1] = Key(9, 900);
    View err = Make(-1);
    assert(err.is_err() && parses == 1 && ReadMamlZipShareStats().inserted == 0);
    assert(__atomic_load_n(&err_sentinel.strong, __ATOMIC_ACQUIRE) == 1);
    Make(-1);
    assert(parses == 2 && __atomic_load_n(&err_sentinel.strong, __ATOMIC_ACQUIRE) == 1);
    checks += 1;

    // A replaced theme file (same path, new inode) is parsed again; the old cache
    // reference is released and the old directory lives on only with its views.
    Setup(layout);
    files[10] = Key(1, 100);
    View old = Make(10);
    files[12] = Key(2, 100);
    View fresh = Make(12);
    assert(parses == 2 && fresh.arc() != old.arc() && Strong(old) == 1 && released == 0);
    Drop(old);
    assert(released == 1);
    View again = Make(12);
    assert(parses == 2 && again.arc() == fresh.arc());
    Drop(fresh); Drop(again);
    checks += 2;

    // The next cache miss crosses a disable and re-enable inside the constructor.
    Setup(layout);
    files[10] = Key(1, 100);
    files[11] = Key(2, 200);
    View retained = Make(10);
    PublishMamlZipShareOpen([](void* result, void* reader) {
        kh_maml_zip_share_enabled = 0;
        ClearMamlZipShareCache();
        kh_maml_zip_share_enabled = 1;
        Open(result, reader);
    });
    View stale = Make(11);
    assert(Strong(retained) == 1 && Strong(stale) == 1 && released == 0);
    PublishMamlZipShareOpen(Open);
    View reopened = Make(11);
    assert(reopened.arc() != stale.arc() && parses == 3);
    Drop(reopened);
    ClearMamlZipShareCache();
    assert(released == 1);
    Drop(stale); Drop(retained);
    assert(released == 3);
    checks += 4;

    // Capacity: least recently used entry goes first.
    Setup(layout);
    std::vector<View> views;
    for (int fd = 40; fd < 40 + int(kMamlZipShareCapacity) + 1; ++fd) {
        files[fd] = Key(uint64_t(fd), uint64_t(fd) * 10);
        views.push_back(Make(fd));
    }
    for (auto& v : views) Drop(v);
    assert(released == 1 && ReadMamlZipShareStats().evicted == 1);
    Drop(Make(40)); // evicted -> parsed again
    assert(parses == int(kMamlZipShareCapacity) + 2);
    checks += 2;

    // A file that changes while its directory is parsed is not shared.
    Setup(layout);
    files[10] = Key(1, 100);
    change_during_parse = 10;
    View changed = Make(10);
    change_during_parse = -1;
    View later = Make(10);
    assert(parses == 2 && changed.arc() != later.arc() && Strong(changed) == 1);
    Drop(changed); Drop(later);
    checks += 1;

    // Concurrent opens and drops: exactly-once release, one shared survivor.
    Setup(layout);
    files[10] = Key(1, 100); files[11] = Key(1, 100);
    std::vector<std::thread> threads;
    std::atomic<int> opened{0};
    for (int t = 0; t < 8; ++t) threads.emplace_back([t, &opened] {
        for (int i = 0; i < 2000; ++i) {
            View v = Make(10 + ((t + i) & 1));
            opened.fetch_add(1);
            Drop(v);
        }
    });
    for (auto& t : threads) t.join();
    const auto s = ReadMamlZipShareStats();
    assert(opened == 16000 && s.hits + s.misses == 16000 && s.inserted == 1);
    assert(released == parses - 1); // every racing parse but the cached one is gone
    ResetMamlZipShareForTest();
    assert(released == parses);
    checks += 3;

    // Fast-stat hit path skips full identity() (readlink) on already-authenticated entries.
    Setup(layout);
    static std::atomic<int> full_identity_calls{0};
    full_identity_calls = 0;
    auto counted_identity = [](int fd, MamlZipKey* out) -> bool {
        full_identity_calls.fetch_add(1);
        return Identity(fd, out);
    };
    auto fast_stat = [](int fd, MamlZipKey* out) -> bool {
        MamlZipKey full{};
        if (!Identity(fd, &full)) return false;
        full.path_hash = 0;
        *out = full;
        return true;
    };
    ConfigureMamlZipShare(Release, counted_identity, layout, fast_stat);
    PublishMamlZipShareOpen(Open);
    files[20] = Key(77, 777);
    View first = Make(20);
    assert(full_identity_calls == 2); // miss + post-parse verify
    for (int i = 0; i < 5; ++i) {
        View hit = Make(20);
        assert(hit.arc() == first.arc());
        Drop(hit);
    }
    assert(full_identity_calls == 2 && ReadMamlZipShareStats().hits == 5);
    Drop(first);
    ResetMamlZipShareForTest();
    checks += 2;
    return checks;
}
}

int main() {
    const size_t reader_first = RunSuite(MamlZipLayout::kReaderFirst);
    const size_t shared_first = RunSuite(MamlZipLayout::kSharedFirst);
    printf("maml-zip-share ownership: %zu checks (reader-first=%zu, shared-first=%zu)\n",
           reader_first + shared_first, reader_first, shared_first);
    return 0;
}
