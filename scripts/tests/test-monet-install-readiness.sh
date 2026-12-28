#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Delegates to the unified host C++ runner (ASan + UBSan); no device or fixtures needed.
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
exec python3 "${script_dir}/run_host_cpp_tests.py" --filter monet_install_readiness "$@"
