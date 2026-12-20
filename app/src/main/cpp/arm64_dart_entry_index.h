// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "icon_highlight_profile.h"
#include <stdlib.h>
#include <string.h>

// One validated image, one unmodified discovery phase. Never retain this across code
// patches or reuse it for final publication revalidation.
class IndexedArm64Image : public IconHighlightImage {
public:
    static constexpr size_t kMaxEntries = 81920;  // 640 KiB (offset + w2), transient discovery only.

    struct Entry {
        uint32_t at;
        uint32_t third;  // Instruction at at + 8 when at + 12 <= range.end; 0 otherwise.
    };

    explicit IndexedArm64Image(const IconHighlightImage& image,
                               size_t capacity = kMaxEntries)
        : IconHighlightImage(image) {
        if (!base || size > UINT32_MAX || !ranges || !capacity ||
            capacity > kMaxEntries) return;
        entries_ = static_cast<Entry*>(malloc(capacity * sizeof(Entry)));
        if (!entries_) return;
        for (size_t i = 0; i < range_count; ++i) {
            const auto& range = ranges[i];
            if (range.begin > range.end || range.end > size) {
                Clear();
                return;
            }
            if (!range.executable || range.end - range.begin < 8) continue;
            for (size_t at = range.begin; at <= range.end - 8; at += 4) {
                uint32_t words[2];
                memcpy(words, base + at, sizeof(words));
                if (words[0] != kFrame || words[1] != kFramePointer) continue;
                if (count_ == capacity) {
                    Clear();
                    return;
                }
                uint32_t third = 0;
                if (at + 12 <= range.end) memcpy(&third, base + at + 8, sizeof(third));
                entries_[count_++] = {static_cast<uint32_t>(at), third};
            }
        }
    }

    bool Owns(const IconHighlightImage& image) const {
        return base == image.base && size == image.size &&
               ranges == image.ranges && range_count == image.range_count;
    }

    bool HasEntries() const { return entries_ != nullptr; }

    size_t ExecutableRangeEnd(size_t at) const {
        if (!ranges) return 0u;
        for (size_t i = 0u; i < range_count; ++i) {
            const auto& r = ranges[i];
            if (r.executable && at >= r.begin && at < r.end) return r.end;
        }
        return 0u;
    }

    // Returns the offset of the next standard Dart frame prologue within
    // [fn + 8, fn + max_len - 8], or fn + max_len if none exists.
    // O(log N) over L2-resident entries_ when indexed, avoiding cold .text page reads.
    size_t FunctionEnd(size_t fn, size_t max_len) const {
        if (max_len < 16u || fn > size) return fn + max_len;
        const size_t cap = fn + max_len;
        if (entries_) {
            const size_t min_at = fn + 8u;
            const size_t max_at = cap - 8u;
            size_t lo = 0u, hi = count_;
            while (lo < hi) {
                const size_t mid = lo + ((hi - lo) >> 1u);
                if (entries_[mid].at < min_at) lo = mid + 1u;
                else hi = mid;
            }
            if (lo < count_ && entries_[lo].at <= max_at) return entries_[lo].at;
            return cap;
        }
        const size_t limit = ExecutableRangeEnd(fn + 8u);
        if (limit >= 8u && limit > fn + 8u) {
            const size_t scan_end = cap < limit ? cap : limit;
            for (size_t at = fn + 8u; at + 8u <= scan_end; at += 4u) {
                uint32_t words[2];
                memcpy(words, base + at, sizeof(words));
                if (words[0] == kFrame && words[1] == kFramePointer) return at;
            }
            if (scan_end == cap) return cap;
        }
        for (size_t d = 8u; d + 8u <= max_len; d += 4u) {
            const size_t at = fn + d;
            const size_t end = ExecutableRangeEnd(at);
            if (end == 0u || at + 8u > end) continue;
            uint32_t words[2];
            memcpy(words, base + at, sizeof(words));
            if (words[0] == kFrame && words[1] == kFramePointer) return at;
        }
        return cap;
    }

    ~IndexedArm64Image() { Clear(); }
    IndexedArm64Image(const IndexedArm64Image&) = delete;
    IndexedArm64Image& operator=(const IndexedArm64Image&) = delete;

    template <typename Word>
    bool Covers(const Word* pattern, size_t count) const {
        return entries_ && pattern && count >= 2 &&
            pattern[0].mask == UINT32_MAX && pattern[0].word == kFrame &&
            pattern[1].mask == UINT32_MAX && pattern[1].word == kFramePointer;
    }

    template <size_t M>
    bool Covers(const uint32_t* words, const uint8_t* mask_indices,
                const uint32_t (&mask_lut)[M], size_t count) const {
        return entries_ && words && mask_indices && count >= 2 &&
            mask_indices[0] < M && mask_indices[1] < M &&
            mask_lut[mask_indices[0]] == UINT32_MAX && words[0] == kFrame &&
            mask_lut[mask_indices[1]] == UINT32_MAX && words[1] == kFramePointer;
    }

    // Fast L2-resident iteration over standard Dart frame entries, supplying
    // both entry offset and cached 3rd instruction so callers filter 95%+ of
    // functions before touching the backing 30+ MiB image.
    template <typename Visitor>
    void VisitEntries(Visitor visit) const {
        if (entries_) {
            for (size_t i = 0; i < count_; ++i) {
                if (!visit(entries_[i].at, entries_[i].third)) return;
            }
            return;
        }
        if (!base || !ranges || size > UINT32_MAX) return;
        for (size_t i = 0; i < range_count; ++i) {
            const auto& range = ranges[i];
            if (!range.executable || range.begin > range.end ||
                range.end > size || range.end - range.begin < 8) continue;
            for (size_t at = range.begin; at <= range.end - 8; at += 4) {
                uint32_t words[2];
                memcpy(words, base + at, sizeof(words));
                if (words[0] != kFrame || words[1] != kFramePointer) continue;
                uint32_t third = 0;
                if (at + 12 <= range.end) memcpy(&third, base + at + 8, sizeof(third));
                if (!visit(at, third)) return;
            }
        }
    }

    // Each visit supplies a first word read inside a proved executable extent.
    // Consumers still check the full body, but need not repeat range lookup for
    // every rejected word in a fallback scan.
    template <typename Visitor>
    void VisitCandidates(bool indexed, Visitor visit) const {
        if (indexed && entries_) {
            for (size_t i = 0; i < count_; ++i)
                if (!visit(entries_[i].at, kFrame)) return;
            return;
        }
        // Allocation failure, index saturation and nonframed/partially masked
        // patterns retain the original complete scan and acceptance rules.
        if (!base || !ranges || size > UINT32_MAX) return;
        for (size_t i = 0; i < range_count; ++i) {
            const auto& range = ranges[i];
            if (!range.executable || range.begin > range.end ||
                range.end > size || range.end - range.begin < 4) continue;
            for (size_t at = range.begin; at <= range.end - 4; at += 4)
                if (!Visit(at, visit)) return;
        }
    }

private:
    static constexpr uint32_t kFrame = 0xa9bf79fd;
    static constexpr uint32_t kFramePointer = 0xaa0f03fd;
    Entry* entries_ = nullptr;
    size_t count_ = 0;

    template <typename Visitor>
    bool Visit(size_t at, Visitor& visit) const {
        uint32_t first;
        memcpy(&first, base + at, sizeof(first));
        return visit(at, first);
    }

    void Clear() {
        free(entries_);
        entries_ = nullptr;
        count_ = 0;
    }
};

using Arm64DartEntryIndex = IndexedArm64Image;

// A foreign index cannot prove uniqueness in this image. Build a local index
// in that case, and retain the full-scan fallback on saturation or OOM.
class ResolverEntryIndex {
public:
    ResolverEntryIndex(const IconHighlightImage& image, const Arm64DartEntryIndex* shared)
        : shared_(shared && shared->Owns(image)
                      ? shared : nullptr),
          local_(image, shared_ ? 0 : IndexedArm64Image::kMaxEntries) {}
    const IndexedArm64Image& image() const { return shared_ ? *shared_ : local_; }
private:
    const Arm64DartEntryIndex* shared_;
    IndexedArm64Image local_;
};
