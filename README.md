# RSCode Mobile 0.3-test — Android ARM64

Development builds: [GitHub Actions](../../actions/workflows/test-apk.yml) → successful run → `RSCode-Mobile-test-arm64` artifact. See [manual test steps](DEVICE-TEST.md). No release is published by this workflow. No AI module. This is a mobile workbench built around selected RSCode components, not a complete GPUI platform or desktop-equivalent RSCode.

## Using the workbench

- RS ›_ or Ctrl+P opens the command palette. Ctrl+N/O/S/W, Ctrl+F, Ctrl+G, Ctrl+±, Ctrl+backtick operate on files, find, lines, zoom and terminal. Split pins a read-only reference beside the editable tab. List combines declarations, MARK and region headings. Map toggles a draggable overview.
- Files uses the system folder picker and persists grants. Create documents/folders and search up to 25,000 entries, 250 results. Eight UTF-8 tabs, up to 1 MiB each; BOM and consistent line endings round-trip. Private unencrypted draft recovery. Content-provider saves check for external edits and verify writes but are not transactional.
- Git manages separate private worktrees under files/projects. Initialize, clone public HTTPS, edit, status, stage all, commit with a local identity and inspect log. Saved files only. Project saves use atomic replacement. SAF folders are not automatically Git repositories. No push or credential store.
- Terminal provides up to eight PTY sessions in the Android app sandbox. Starts /system/bin/sh in the app files directory, not a Termux distribution. Sessions last for the Activity, use 80×24 and basic ANSI, not a full-screen VT emulator. The shell has access to private drafts and projects.
- LSP connects to a user-provided trusted 127.0.0.1 TCP server after opt-in. It shares the current document, disconnects on tab change, and supports diagnostics, hover, local definitions and simple completion edits. Bundled JSON and CSS language servers speak private in-process LSP, without requiring a separate binary. They provide diagnostics, hover and simple completions, not definitions. Commands, snippets and multi-file edits are not applied.
- Ext imports local VSIX colors and snippets. The limited JavaScript host runs single-file CommonJS commands on demand with registerCommand and showInformationMessage inside a disposable WebView worker. Use trusted VSIX only. No Node/Bun APIs, workspace access or full VS Code host. Syntax uses RSCode TextMate with three bundled mobile rulesets. Work is capped at 16k UTF-16 units and 1500 spans per viewport; context starting above the window may not carry across. Lines above 8192 bytes are skipped.
- The CPU rasterizes minimap glyphs using RSCode's renderer. WGPU presents through a TextureView/ANativeWindow where supported; otherwise a Canvas bitmap is used. Android EditText still draws the editor. The app uses the Android native window owner in gpui-android; its experimental GPUI scene adapter is separate, not the desktop backend. WGPU readback verifies texture transfer, not screen presentation.

## Verification

See checks/ for captured output. Use Android ARM64 Rust 1.100 + clang; VSCODE_SRC must contain the 1.150.0 src/vs/editor/test/node/diffing/fixtures tree. Java checks use JDK 21, Android API 35 android.jar and Android org.json JVM implementation (Debian libandroid-json-java). Dependencies stay outside source.

```sh
python3 tools/dependencies.py
sh tools/check-android-api.sh
sh tools/test-java.sh
GPU_TEST=1 sh tools/test-native.sh
python3 tools/check-jni.py
cargo test --locked --lib mobile_microbench -- --ignored --nocapture
```

Set ANDROID_JAR, JSON_JAR, VSCODE_SRC to absolute paths before running. The native checks build a debug ELF, not an APK. The microbench uses 11 timed calls after warmup, not frame or startup measurements. Android UI, IME, SAF providers, JGit on ART, process restore, LSP interoperability and on-screen presentation still need installed-device testing. Actions compiles Android ARM64 via the NDK, D8 and aapt2, and signs only the separate test package. No release publishing is configured. Preserve JGit localization resources and JNI method names in a future package.

## Test build

The CI build uses JDK 21, Android API 35, build-tools 35.0.0, NDK r28c, stable Rust and the aarch64-linux-android target. See `.github/workflows/test-apk.yml`. `TEST_APK_KEY` and `TEST_APK_PASS` are test-only Actions secrets; the signing script checks a pinned test certificate. Forks must use their own test key and update the pin. Production signing material is not required. The UI still uses Android widgets, not the desktop GPUI workbench. No physical-device pass is implied by the build.

## Source and license

Based on https://github.com/rokartur/rscode commit 623e146de5002d5ba16e8b206a4f43382ddbd668. See LICENSE.txt, NOTICE.txt and vendor/onig/LICENSE.md. diff disables the desktop fixture locator. textmate adds embedded grammars via its registry. src/editor extracts search, cursor, indent, zoom and section header functions; Android changes include running offsets and UTF-16 conversion. src/minimap.rs replaces the desktop color type and fixes an out-of-range glyph. vendor/onig is RSCode's patched binding. Cargo.lock and git-deps.txt pin dependencies.
