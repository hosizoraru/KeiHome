// SPDX-License-Identifier: Apache-2.0
// Exercise the resolver's internal proof on a synthetic split executable image.
#include "launcher_label_profile.cpp"
#include <cassert>
#include <initializer_list>

int main() {
    uint32_t words[96]{};
    const IconHighlightRange ranges[] = {{0, 192, true}, {192, 256, false}, {256, 384, true}};
    const IconHighlightImage image{reinterpret_cast<const uint8_t*>(words), sizeof(words), ranges, 3};
    const size_t starts[] = {16, 48, 80, 112, 144, 272};
    for (size_t pc : {size_t{0}, size_t{220}, sizeof(words) - 4}) {
        for (size_t start : starts) {
            for (int offset = 0; offset <= 16; offset += 4) {
                int delta = (int(start) + offset - int(pc)) / 4;
                for (uint32_t branch : {0x14000000u | (uint32_t(delta) & 0x3ffffffu),
                                        0x94000000u | (uint32_t(delta) & 0x3ffffffu),
                                        0x54000000u | ((uint32_t(delta) & 0x7ffffu) << 5),
                                        0x35000000u | ((uint32_t(delta) & 0x7ffffu) << 5),
                                        0x37000000u | ((uint32_t(delta) & 0x3fffu) << 5)}) {
                    words[pc / 4] = branch;
                    assert(NoInteriorBranches(image, starts, 6) == (pc == 220 || offset == 0 || offset == 16));
                }
            }
        }
        words[pc / 4] = 0;
    }
}
