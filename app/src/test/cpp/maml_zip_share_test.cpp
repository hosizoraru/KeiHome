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
        memset(out, 0, kZipArchiveBytes);
        return;
    }
    memcpy(out, in, kZipReaderBytes);
    Arc* arc = new Arc{1, 1, fd};
    memcpy(out + kZipArchiveShared, &arc, sizeof(arc));
}
struct View {
    uint8_t result[kZipArchiveBytes];
    Arc* arc() const { Arc* a; memcpy(&a, result + kZipArchiveShared, sizeof(a)); return a; }
};
View Make(int fd) {
    uint8_t reader[kZipReaderBytes];
    memset(reader, 0xa5, sizeof(reader));
    reader[0] = 1; // non-null buffer pointer
    memcpy(reader + kZipReaderFd, &fd, sizeof(fd));
    View view{};
    MamlZipShareOpen(view.result, reader);
    if (fd != -1) assert(!memcmp(view.result, reader, kZipReaderBytes));
    return view;
}
// Rust's Arc::drop for a view's archive.
void Drop(const View& view) {
    Arc* arc = view.arc();
    if (__atomic_fetch_sub(&arc->strong, 1, __ATOMIC_RELEASE) != 1) return;
    __atomic_thread_fence(__ATOMIC_ACQUIRE);
    Release(arc);
}
void Setup() {
    ResetMamlZipShareForTest();
    parses = 0; released = 0; change_during_parse = -1;
    files.clear();
    ConfigureMamlZipShare(Release, Identity);
    PublishMamlZipShareOpen(Open);
}
uint64_t Strong(const View& view) { return __atomic_load_n(&view.arc()->strong, __ATOMIC_ACQUIRE); }
}

int main() {
    size_t checks = 0;
    // Same unchanged file: one parse, one shared directory, counts include the cache.
    Setup();
    files[10] = Key(1, 100); files[11] = Key(1, 100);
    View a = Make(10), b = Make(11), c = Make(10);
    assert(parses == 1 && a.arc() == b.arc() && b.arc() == c.arc() && Strong(a) == 4);
    Drop(a); Drop(b); Drop(c);
    assert(released == 0 && ReadMamlZipShareStats().hits == 2 && ReadMamlZipShareStats().inserted == 1);
    checks += 2;

    // Non-theme descriptors and the disabled gate keep per-view directories.
    Setup();
    View x = Make(30), y = Make(30);
    assert(parses == 2 && x.arc() != y.arc() && ReadMamlZipShareStats().bypassed == 2);
    Drop(x); Drop(y);
    assert(released == 2);
    files[10] = Key(1, 100);
    kh_maml_zip_share_enabled = 0;
    View d1 = Make(10), d2 = Make(10);
    assert(d1.arc() != d2.arc());
    Drop(d1); Drop(d2);
    kh_maml_zip_share_enabled = 1;
    checks += 2;

    // Err results pass through and are never cached.
    Setup();
    files[-1] = Key(9, 900);
    View err = Make(-1);
    uint64_t word; memcpy(&word, err.result, sizeof(word));
    assert(!word && parses == 1 && ReadMamlZipShareStats().inserted == 0);
    Make(-1);
    assert(parses == 2);
    checks += 1;

    // A replaced theme file (same path, new inode) is parsed again; the old cache
    // reference is released and the old directory lives on only with its views.
    Setup();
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

    // Capacity: least recently used entry goes first.
    Setup();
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
    Setup();
    files[10] = Key(1, 100);
    change_during_parse = 10;
    View changed = Make(10);
    change_during_parse = -1;
    View later = Make(10);
    assert(parses == 2 && changed.arc() != later.arc() && Strong(changed) == 1);
    Drop(changed); Drop(later);
    checks += 1;

    // Concurrent opens and drops: exactly-once release, one shared survivor.
    Setup();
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

    printf("maml-zip-share ownership: %zu checks, %d concurrent parses\n", checks, parses.load());
    return 0;
}
