#!/bin/sh
# Standalone macro expansion check. No desktop or GPU dependencies needed.
set -eu
cd "$(dirname "$0")"
rev=f0a91cf952678e4d205da1ec189b6d134e975bcd
mkdir -p .probe
cd .probe
if ! test -f upstream.tar.gz; then
    curl -fsSL --max-time 60 "https://codeload.github.com/longbridge/gpui-fast/tar.gz/$rev" -o upstream.tar.gz
fi
echo '826f485d91ccd25248000ed55e7c333c6fd2d27897916effa78d52c4f6070847  upstream.tar.gz' | sha256sum -c -
tar -xOf upstream.tar.gz "gpui-fast-$rev/crates/gpui_platform/src/gpui_platform.rs" > platform.rs
# Strip only the signature's dependency on Rc<dyn Platform>. The cfg_select!
# expression, including every predicate, is the original upstream code.
sed -n '/^pub fn current_platform(/,/^}/p' platform.rs | sed '1c pub fn probe(headless: bool) {' > selector.rs
grep -q 'cfg_select!' selector.rs
if rustc --edition=2024 --target=aarch64-linux-android --crate-type=lib selector.rs 2>diagnostics.txt; then
    echo "Unexpected selector success: recheck upstream" >&2
    exit 1
fi
cat diagnostics.txt
grep -q 'none of the predicates in this `cfg_select` evaluated to true' diagnostics.txt
echo "Confirmed: pinned gpui_platform::current_platform lacks an Android branch."
