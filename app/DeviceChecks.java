package dev.rscode.mobile;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Layout;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

/** User-run checks only. No document text, filenames, or network identifiers in the report. */
final class DeviceChecks {
  private static final String KEY = "rscode.lifecycle.test";
  private static final AtomicLong next = new AtomicLong();
  private static Pending pending;
  private final Main host;
  private final long started = SystemClock.elapsedRealtime();
  private long restoreId;
  private int resumeCount, pauses, rotations;
  private String restore = "not run";

  private static final class Pending {
    final long id = next.incrementAndGet();
    final Session expected;

    Pending(Session s) {
      expected = s;
    }
  }

  DeviceChecks(Main h, Bundle state) {
    host = h;
    if (state != null) restoreId = state.getLong(KEY, 0);
  }

  void save(Bundle out) {
    if (restoreId != 0) out.putLong(KEY, restoreId);
  }

  void resumed() {
    resumeCount++;
  }

  void paused() {
    pauses++;
  }

  void rotated() {
    rotations++;
  }

  void restored(boolean failed) {
    if (restoreId == 0) return;
    Pending p = pending;
    pending = null;
    boolean match = !failed && p != null && p.id == restoreId && same(p.expected, host.session);
    restore = (match ? "PASS" : "FAIL or process changed");
    restoreId = 0;
    host.code.post(
        () -> {
          if (!host.isDestroyed() && !host.isFinishing()) show();
        });
  }

  static boolean same(Session a, Session b) {
    if (a.index != b.index || a.tabs.size() != b.tabs.size()) return false;
    for (int n = 0; n < a.tabs.size(); n++) {
      Session.Tab x = a.tabs.get(n), y = b.tabs.get(n);
      if (!x.name.equals(y.name)
          || !x.value.equals(y.value)
          || !x.uri.equals(y.uri)
          || !x.base.text.equals(y.base.text)
          || !x.base.eol.equals(y.base.eol)
          || x.base.bom != y.base.bom
          || x.caret != y.caret
          || x.indent != y.indent
          || x.scroll != y.scroll) return false;
    }
    return true;
  }

  private void recreate() {
    if (host.busy || !host.ready) return;
    new AlertDialog.Builder(host)
        .setTitle("Recreate editor activity?")
        .setMessage(
            "Use disposable test files. This closes terminal sessions and disconnects language"
                + " servers. The check compares all tab drafts, cursors and saved metadata after"
                + " the activity restarts.")
        .setNegativeButton("Cancel", null)
        .setPositiveButton(
            "Recreate",
            (d, i) -> {
              host.capture();
              Session expected = host.snapshot();
              host.persist();
              // Read the actual AtomicFile after pending writes, not just the in-memory model.
              host.task(
                  () -> {
                    try (java.io.InputStream input = host.draft.openRead()) {
                      return same(expected, Session.load(input));
                    }
                  },
                  ok -> {
                    if (!ok) {
                      host.note("Draft verification failed. Activity kept open.");
                      return;
                    }
                    pending = new Pending(expected);
                    restoreId = pending.id;
                    host.recreate();
                  });
            })
        .show();
  }

  void show() {
    if (host.isDestroyed() || !host.ready || host.busy) return;
    Layout layout = host.code.getLayout();
    boolean visible =
        host.code.isShown()
            && host.code.getWidth() > 0
            && host.code.getHeight() > 0
            && layout != null;
    String status =
        "RSCode Mobile Test • Android API "
            + Build.VERSION.SDK_INT
            + "\nABI: "
            + Build.SUPPORTED_ABIS[0]
            + "\nEditor layout: "
            + (visible ? "PASS" : "not visible")
            + "\nMinimap: "
            + host.workbench.overview.backend()
            + "\nResume / pause / configuration changes: "
            + resumeCount
            + " / "
            + pauses
            + " / "
            + rotations
            + "\nActivity recreation: "
            + restore
            + "\nActivity uptime: "
            + (SystemClock.elapsedRealtime() - started) / 1000
            + " s";
    host.task(
        () -> {
          boolean search =
              Arrays.equals(Main.analysis(2, "😀ab\nab", "ab"), new int[] {2, 4, 5, 7});
          boolean syntax = Main.analysis(5, "fn main() {}", "main.rs").length > 0;
          boolean diff = Main.analysis(3, "a", "b").length == 5;
          return status
              + "\nRust search / syntax / diff: "
              + (search ? "PASS" : "FAIL")
              + " / "
              + (syntax ? "PASS" : "FAIL")
              + " / "
              + (diff ? "PASS" : "FAIL");
        },
        report ->
            new AlertDialog.Builder(host)
                .setTitle("Device checks")
                .setMessage(report)
                .setPositiveButton("Close", null)
                .setNeutralButton("Recreate", (d, i) -> recreate())
                .setNegativeButton(
                    "Copy report",
                    (d, i) -> {
                      ClipboardManager cm =
                          (ClipboardManager) host.getSystemService(Context.CLIPBOARD_SERVICE);
                      cm.setPrimaryClip(ClipData.newPlainText("RSCode checks", report));
                    })
                .show());
  }
}
