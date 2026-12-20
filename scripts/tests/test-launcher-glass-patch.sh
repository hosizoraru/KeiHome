#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Standalone host checks for near-mmap gap probing; no Gradle or device needed.
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd -- "${script_dir}/../.." && pwd)"
build_dir="$(mktemp -d "${TMPDIR:-/tmp}/keihome-glass-patch-host.XXXXXX")"
trap 'rm -rf -- "$build_dir"' EXIT

"${CXX:-clang++}" \
    -std=c++17 -UNDEBUG -fno-exceptions -fno-rtti \
    -Wall -Wextra -Werror -O1 -g -fno-omit-frame-pointer \
    -fsanitize=address,undefined -fno-sanitize-recover=all \
    "${repo_root}/app/src/test/cpp/launcher_glass_patch_test.cpp" \
    "${repo_root}/app/src/main/cpp/launcher_glass_patch.cpp" \
    -o "${build_dir}/launcher-glass-patch-test"

"${build_dir}/launcher-glass-patch-test"
