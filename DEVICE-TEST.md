# RSCode Mobile Test · physical device checklist

Test-only package: `dev.rscode.mobile.test` for Android 10+ ARM64. No root or ADB required. Download the artifact from a successful Android test APK run, unzip, compare SHA256SUMS, and open the APK. Test signer SHA-256: `b424ccd877b57bfcba56f79ed70946405688c088d17f6d53722d34c1903ca814`. Use a disposable folder. Uninstalling erases app-private files.

1. Launch. Type `😀 hello` in a new tab, add a second tab and enter `{"name": true}`. Use Save as to create `sample.json`. Modify it without saving and move the cursor. Check the dirty dot and Changes. Confirm keyboard, scrolling, selection, undo/redo and tab switches.
2. Turn on **Map** in the activity bar. Rotate twice. Background the app and return. Tap **Checks** in the top bar (scroll sideways if needed). Copy the report. Expect layout and Rust checks PASS. Record whether it says WGPU frame submitted or Canvas fallback, and whether Map actually shows text.
3. In **Checks**, select **Recreate** and confirm. This ends running terminal sessions and disconnects language servers. Wait for the automatic report. Copy it. Verify the draft and cursor visually. This is an activity recreation, not a process death test.
4. Wait two seconds after editing. Go Home, force stop RSCode Mobile Test from Android Settings (do not clear storage), reopen from launcher. Verify both tabs, cursor, draft, dirty flag, saved-file access. Verify the external file still contains only saved changes.
5. Open **Files**, grant a test folder, create a file, edit, save, reopen and search for its text. In **Git** create a private project, create/save a file, Stage all → Commit → Log. In **>_**, run `pwd` and `echo mobile-ok`. Start another shell; switch back.
6. In `sample.json`, enter `{"name": }`, use **LSP** and choose the bundled server. Reopen LSP after connecting. Check diagnostics; correct the document and check again. Repeat in `demo.css` with `p { color: red;` and then `p { color: red; }`.
7. Import `hello-mobile.vsix` via **Ext**, run **Say hello**, confirm the one-shot execution. Expect `Hello from RSCode Mobile`. Test only known example code. This is not the full desktop extension host.

Return the two Checks reports, phone model / Android version, and any failed step numbers with what appeared instead. Do not share private filenames or contents. Passing these checks does not establish desktop feature parity.
