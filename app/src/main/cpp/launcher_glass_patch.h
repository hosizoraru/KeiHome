// SPDX-License-Identifier: Apache-2.0
#pragma once
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>

bool LauncherGlassBranch(uintptr_t from, uintptr_t to, uint32_t* word);
size_t FindLauncherGlassNearGaps(FILE* maps, const uintptr_t* sites, size_t count,
                                 size_t bytes, size_t page,
                                 uintptr_t* out_candidates, size_t max_candidates);
void* AllocateLauncherGlassCode(const uintptr_t* sites, size_t count, size_t bytes);
bool SealLauncherGlassCode(void* code, size_t bytes);
