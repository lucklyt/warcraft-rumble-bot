#!/bin/bash
set -euo pipefail
exec "$(dirname "$0")/build_native_macos.sh" "$@"
