#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
: "${VSCODE_SRC:?Set VSCODE_SRC to VS Code 1.150.0 source tree}"
export CARGO_BUILD_JOBS=${CARGO_BUILD_JOBS:-1}
cargo test --workspace --locked
cargo build --lib --locked
if [ "${GPU_TEST:-0}" = 1 ]; then
 cargo test --locked --lib gpu::offscreen_readback -- --ignored --nocapture
fi
