# RSCode Android GPUI surface boundary

The Android minimap uses this native window owner. The optional GPUI scene renderer remains a separate experimental workspace; no GPUI platform is registered.

* `rscode-android-window` owns a reference from `ANativeWindow_fromSurface`
  or retains a borrowed NDK window. Its `Arc` implements the handle and thread
  bounds required by `gpui_wgpu::WgpuRenderer::new`. It never stores a JNI
  local reference. A valid reference alone does not guarantee a live consumer.
* `renderer/` is a separate Cargo workspace to keep the Android handle tests
  independent of GPUI's git dependencies. It pins `gpui` and `gpui_wgpu` to
  `longbridge/gpui-fast` revision `f0a91cf952678e4d205da1ec189b6d134e975bcd`.
  `AndroidSurface` presents a GPUI `Scene` and retains the atlas while replacing
  a destroyed surface using the original GPU instance. It is **not yet
  compile-verified**. The GPU test uses two real Android image readers.

## On-device checks

Run from `gpui-android` with native `aarch64-linux-android` Rust and NDK libraries.

```sh
cargo test --locked
cargo clippy --locked --all-targets -- -D warnings
sh probe-selector.sh
```

On Rust 1.100.0 both native tests passed and Clippy was clean. The native
test uses `AImageReader_getWindow` (API 24+) and verifies raw handle identity,
dimensions, and ownership across a thread handoff. It does not exercise the
Java `Surface` constructor, GPU presentation, or the app. The selector probe
downloads the pinned tarball, checks SHA-256 and compiles the actual body of
`current_platform` with only the external return type removed. A successful
probe means rustc reproduced the expected unsupported-target diagnostic.

For a full dependency checkout and GPU-capable Android device (API 26+):

```sh
cargo check --manifest-path renderer/Cargo.toml --target aarch64-linux-android
cargo test --manifest-path renderer/Cargo.toml --test present -- --nocapture
```

## Feasibility and integration

The upstream `cargo check -p gpui_platform --lib --locked --no-default-features
--target aarch64-linux-android` reached dependency fetching (`wasm_thread`)
within the 45-second probe, not compilation. Independently, rustc rejected
`crates/gpui_platform/src/gpui_platform.rs`'s isolated `current_platform`
selector: **none of the predicates in this `cfg_select` evaluated to true**.
It covers iOS, macOS, Windows, Linux/FreeBSD and wasm, not Android. No feature
selects Android. Both `application()` and `headless()` use that selector.
The renderer-only check bypassed `gpui_platform` but timed out after 80 seconds
fetching `gfx-rs/wgpu`; the GPU test has not run. Upstream locks the git version
30.0.0 at `cddb2f5d80dc0009b2ef6767635140cacf90a007`. RSCode's WGPU 24
objects are not interchangeable with it. Share the NDK boundary, not the device
or surface. Never attach both producers to the same BufferQueue simultaneously.

For integration, use `gpui::Application::with_platform` with an Android
`Platform` implementation, rather than the unsupported selector. A complete
port still needs the dispatcher/event loop, Android `PlatformWindow` and display,
text system and fonts, input/IME/clipboard, lifecycle and frame scheduling.
The Java widget editor is not a GPUI view tree.

1. On the Java callback thread acquire `NativeWindow::from_surface`. Move the
   owner to the GPUI thread. Use one `GpuContext::default()` per GPU group.
   Create `AndroidSurface` after receiving a positive `Extent` in physical pixels.
2. Serialize `resize`, `draw`, `detach` and `attach` on that same thread. Keep
   `GpuContext` and `AndroidSurface` there. Invalidate queued frames from older
   generations. Suspend drawing on zero sizes. On device loss rebuild the GPU
   group and invalidate cached atlas IDs.
3. Wait for `detach` before returning from `SurfaceHolder.surfaceDestroyed`.
   With a `TextureView` like `app/Overview.java`, return `false` on destruction
   and release the retained `SurfaceTexture` on the worker after `detach`.
   Reattach only to a compatible replacement; a different GPU or incompatible
   format requires a fresh renderer and atlas.
