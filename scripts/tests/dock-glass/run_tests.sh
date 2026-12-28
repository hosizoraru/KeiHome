#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Delegates to the unified host C++ runner (ASan + UBSan).
set -euo pipefail

test_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec python3 "${test_dir}/../run_host_cpp_tests.py" --filter dock_glass_geometry "$@"
