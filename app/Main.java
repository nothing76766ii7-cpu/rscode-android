package dev.rscode.mobile;

import static dev.rscode.mobile.Document.UTF8;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.*;
import android.util.AtomicFile;
import android.view.*;
import android.widget.*;
import dev.rscode.mobile.Session.Tab;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class Main extends Activity {
  static {
    System.loadLibrary("rscode_mobile");
  }

  static native int[] analyze(int mode, byte[] a, byte[] b);

  static final ExecutorService io = Executors.newSingleThreadExecutor();
  final Handler ui = new Handler(Looper.getMainLooper());
  Session session = new Session();
  CodeView code;
  Workbench workbench;
  Problems problems;
  Settings settings;
  DeviceChecks checks;
  Uri pendingOpen;
  boolean pendingCreate;
  Workspace workspace;
  GitPanel git;
  Languages languages;
  Terminal terminal;
  Extensions extensions;
  boolean edited;
  long draftGeneration;
  volatile long latestSnapshot;
  LinearLayout root, tabs;
  TextView status;
  AtomicFile draft;
  boolean loading, busy, ready;
  String query = "", replacement = "";
  boolean sensitive;

  int dp(int v) {
    return Math.round(getResources().getDisplayMetrics().density * v);
  }

  void note(String s) {
    Toast.makeText(this, s, Toast.LENGTH_LONG).show();
  }

  LinearLayout row() {
    HorizontalScrollView scroll = new HorizontalScrollView(this);
    scroll.setHorizontalScrollBarEnabled(false);
    LinearLayout bar = new LinearLayout(this);
    scroll.addView(bar);
    root.addView(scroll, -1, dp(46));
    return bar;
  }

  TextView action(LinearLayout bar, String label, Runnable run) {
    TextView v = new TextView(this);
    v.setGravity(Gravity.CENTER);
    v.setTextColor(0xffcbd7e5);
    v.setTextSize(14);
    v.setPadding(dp(13), 0, dp(13), 0);
    v.setText(label);
    v.setOnClickListener(
        x -> {
          if (!busy && ready) run.run();
        });
    bar.addView(v, -2, -1);
    return v;
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    checks = new DeviceChecks(this, state);
    root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(0xff19212d);
    setContentView(root);
    root.setOnApplyWindowInsetsListener(
        (v, in) -> {
          v.setPadding(
              in.getSystemWindowInsetLeft(),
              in.getSystemWindowInsetTop(),
              in.getSystemWindowInsetRight(),
              in.getSystemWindowInsetBottom());
          return in;
        });
    LinearLayout tools = row();
    action(tools, "RS  ›_", () -> workbench.palette()).setContentDescription("Command palette");
    action(tools, "+", this::fresh).setTextColor(0xff70d9c9);
    action(tools, "Open", () -> pick(false));
    action(tools, "Save", this::save);
    action(tools, "Find", this::find);
    action(tools, "Checks", checks::show);
    action(tools, "Problems", problems::show);
    action(tools, "Changes", this::changes);
    action(tools, "Save as", () -> pick(true));
    action(tools, "Close", this::closeTab);
    tabs = row();
    code = new CodeView(this);
    workspace = new Workspace(this, u -> open(u, false));
    terminal = new Terminal(this);
    languages = new Languages(this, code);
    git = new GitPanel(this, file -> open(Uri.fromFile(file), false));
    workbench = new Workbench(this);
    extensions = new Extensions(this, this::insert, workbench::colors);
    LinearLayout keys = row();
    action(keys, "Undo", () -> code.onTextContextMenuItem(android.R.id.undo));
    action(keys, "Redo", () -> code.onTextContextMenuItem(android.R.id.redo));
    action(keys, "Tab", this::indent);
    for (String ch : new String[] {"{", "}", "(", ")", "[", "]", ";", "=", "/", ":", "_", "→"})
      action(keys, ch, () -> insert(ch));
    status = new TextView(this);
    status.setBackgroundColor(0xff144f56);
    status.setTextColor(Color.WHITE);
    status.setTextSize(12);
    status.setPadding(dp(12), dp(5), 0, dp(5));
    root.addView(status, -1, -2);
    code.moved = this::position;
    code.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

          public void onTextChanged(CharSequence s, int a, int b, int c) {}

          public void afterTextChanged(Editable e) {
            if (loading || !ready) return;
            code.invalidateTokens();
            // Don't allocate a complete 1 MiB document on every IME update.
            if (!edited) {
              edited = true;
              renderTabs();
            }
            schedule();
            position();
          }
        });
    draft = new AtomicFile(new File(getFilesDir(), "tabs.bin"));
    code.setEnabled(false);
    io.execute(
        () -> {
          Session restored = new Session();
          boolean failed = false;
          try (FileInputStream in = draft.openRead()) {
            restored = Session.load(in);
          } catch (FileNotFoundException ignored) {
          } catch (IOException ex) {
            failed = true;
          }
          if (restored.tabs.isEmpty()) restored.add(new Tab());
          Session value = restored;
          boolean bad = failed;
          ui.post(
              () -> {
                if (isDestroyed()) return;
                session = value;
                ready = true;
                code.setEnabled(true);
                showTab();
                if (bad) note("Could not restore previous drafts");
                problems.clearAll();
                checks.restored(bad);
                if (pendingOpen != null) {
                  Uri u = pendingOpen;
                  pendingOpen = null;
                  if (!bad) open(u, pendingCreate);
                }
              });
        });
  }

  final Runnable delayed =
      () -> {
        code.highlight();
        persist();
        problems.clear(session.active().name);
        workbench.refresh();
      };

  void schedule() {
    ui.removeCallbacks(delayed);
    ui.postDelayed(delayed, 500);
  }

  void capture() {
    if (ready) {
      Tab t = session.active();
      if (edited) {
        t.value = code.getText().toString();
        edited = false;
        if (!t.dirty()) renderTabs();
      }
      t.caret = Math.max(0, Math.min(code.getSelectionEnd(), t.value.length()));
      t.scroll = code.getScrollY();
    }
  }

  Session snapshot() {
    Session copy = new Session();
    for (Tab t : session.tabs) {
      Tab x = new Tab();
      x.uri = t.uri;
      x.name = t.name;
      x.base = t.base;
      x.value = t.value;
      x.indent = t.indent;
      x.caret = t.caret;
      x.scroll = t.scroll;
      copy.add(x);
    }
    copy.index = session.index;
    return copy;
  }

  void persist() {
    if (!ready) return;
    capture();
    long version = ++draftGeneration;
    latestSnapshot = version;
    Session copy = snapshot();
    io.execute(
        () -> {
          if (version != latestSnapshot) return;
          FileOutputStream stream = null;
          try {
            stream = draft.startWrite();
            copy.save(stream);
            draft.finishWrite(stream);
          } catch (IOException ex) {
            if (stream != null) draft.failWrite(stream);
            ui.post(() -> note("Draft backup failed"));
          }
        });
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    checks.save(out);
    super.onSaveInstanceState(out);
  }

  @Override
  protected void onResume() {
    super.onResume();
    checks.resumed();
  }

  @Override
  public void onConfigurationChanged(android.content.res.Configuration config) {
    super.onConfigurationChanged(config);
    checks.rotated();
  }

  @Override
  protected void onPause() {
    checks.paused();
    super.onPause();
    persist();
  }

  @Override
  protected void onDestroy() {
    ui.removeCallbacks(delayed);
    workspace.dispose();
    extensions.dispose();
    terminal.dispose();
    git.dispose();
    languages.dispose();
    code.dispose();
    workbench.overview.dispose();
    super.onDestroy();
  }

  void renderTabs() {
    tabs.removeAllViews();
    for (Tab t : session.tabs) {
      TextView v =
          action(
              tabs,
              ((t == session.active() && edited) || t.dirty() ? "●  " : "") + t.name,
              () -> {
                if (t != session.active()) {
                  capture();
                  session.index = session.tabs.indexOf(t);
                  showTab();
                }
              });
      if (t == session.active()) {
        v.setTextColor(0xff70d9c9);
        v.setBackgroundColor(0xff10151d);
      }
    }
  }

  void showTab() {
    languages.dispose();
    edited = false;
    Tab t = session.active();
    loading = true;
    code.document(t.name);
    code.setText(t.value);
    code.setSelection(t.caret);
    loading = false;
    renderTabs();
    code.highlight();
    workbench.refresh();
    code.post(
        () -> {
          if (session.active() == t) {
            code.scrollTo(0, t.scroll);
            position();
          }
        });
    persist();
  }

  void position() {
    if (!ready || loading || code.getLayout() == null) return;
    Layout l = code.getLayout();
    int p = Math.max(0, code.getSelectionEnd()), line = l.getLineForOffset(p);
    Tab t = session.active();
    status.setText(
        "Ln "
            + (line + 1)
            + ", Col "
            + (p - l.getLineStart(line) + 1)
            + "     "
            + (t.indent < 0 ? "Tabs" : "Spaces: " + t.indent)
            + "     UTF-8     "
            + (t.base.eol.equals("\n") ? "LF" : t.base.eol.equals("\r") ? "CR" : "CRLF"));
  }

  void fresh() {
    if (session.tabs.size() == Session.MAX) {
      note("Close a tab first");
      return;
    }
    capture();
    session.add(new Tab());
    showTab();
  }

  void closeTab() {
    capture();
    Runnable close =
        () -> {
          session.close();
          showTab();
        };
    if (!session.active().dirty()) close.run();
    else
      new AlertDialog.Builder(this)
          .setTitle("Discard unsaved changes?")
          .setNegativeButton("Cancel", null)
          .setPositiveButton("Discard", (d, i) -> close.run())
          .show();
  }

  void insert(String text) {
    int a = code.getSelectionStart(), b = code.getSelectionEnd();
    if (a >= 0 && b >= 0) code.getText().replace(Math.min(a, b), Math.max(a, b), text);
  }

  void indent() {
    int n = session.active().indent;
    insert(n < 0 ? "\t" : "        ".substring(0, n));
  }

  void pick(boolean create) {
    if (!create && session.tabs.size() >= Session.MAX) {
      note("Close a tab first");
      return;
    }
    Intent i =
        new Intent(create ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(create ? "text/plain" : "*/*");
    if (create)
      i.putExtra(
          Intent.EXTRA_TITLE,
          session.active().uri.isEmpty() ? "untitled.txt" : session.active().name);
    startActivityForResult(i, create ? 2 : 1);
  }

  String name(Uri u) {
    if ("file".equals(u.getScheme())) return u.getLastPathSegment();
    try (Cursor c =
        getContentResolver()
            .query(u, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
    } catch (RuntimeException ignored) {
    }
    return "Document";
  }

  <T> void task(Callable<T> work, java.util.function.Consumer<T> done) {
    if (busy) return;
    busy = true;
    code.setEnabled(false);
    status.setText("Working…");
    io.execute(
        () -> {
          try {
            T result = work.call();
            ui.post(
                () -> {
                  if (isDestroyed()) return;
                  unlock();
                  done.accept(result);
                });
          } catch (Exception ex) {
            ui.post(
                () -> {
                  if (isDestroyed()) return;
                  unlock();
                  note(ex.toString());
                });
          }
        });
  }

  void unlock() {
    busy = false;
    code.setEnabled(true);
    position();
  }

  File project(Uri uri) throws IOException {
    return ProjectFiles.checked(new File(getFilesDir(), "projects"), new File(uri.getPath()));
  }

  Document read(Uri u) throws IOException {
    if ("file".equals(u.getScheme())) {
      try (InputStream in = new FileInputStream(project(u))) {
        return Document.read(in);
      }
    }
    if (!"content".equals(u.getScheme())) throw new IOException("Unsupported provider");
    try (InputStream in = getContentResolver().openInputStream(u)) {
      return Document.read(in);
    }
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (workspace.onResult(request, result, data) || extensions.onResult(request, result, data))
      return;
    if (request != 1 && request != 2) return;
    if (result != RESULT_OK || data == null || data.getData() == null) return;
    Uri u = data.getData();
    if (!"content".equals(u.getScheme())) {
      note("Invalid provider");
      return;
    }
    try {
      getContentResolver().takePersistableUriPermission(u, data.getFlags() & 3);
    } catch (SecurityException ignored) {
      note("Temporary permission only");
    }
    open(u, request == 2);
  }

  void open(Uri u, boolean create) {
    if (busy) {
      note("Operation in progress");
      return;
    }
    if (!ready) {
      pendingOpen = u;
      pendingCreate = create;
      return;
    }
    for (Tab t : session.tabs)
      if (t.uri.equals(u.toString())) {
        if (create) {
          note("Already open. Choose another file.");
          return;
        }
        capture();
        session.index = session.tabs.indexOf(t);
        showTab();
        return;
      }
    if (create) {
      write(u, true);
      return;
    }
    if (session.tabs.size() >= Session.MAX) {
      note("Close a tab first");
      return;
    }
    capture();
    task(
        () -> {
          Tab t = new Tab();
          t.uri = u.toString();
          t.name = name(u);
          t.base = read(u);
          t.value = t.base.text;
          t.indent = analysis(0, t.value, "")[0];
          return t;
        },
        t -> {
          session.add(t);
          showTab();
        });
  }

  void save() {
    Tab t = session.active();
    if (t.uri.isEmpty()) pick(true);
    else write(Uri.parse(t.uri), false);
  }

  void write(Uri u, boolean create) {
    capture();
    Tab t = session.active();
    String value = t.value;
    persist();
    task(
        () -> {
          byte[] bytes = t.base.encode(value);
          if (!create) {
            Document now = read(u);
            if (!now.text.equals(t.base.text)
                || now.bom != t.base.bom
                || !now.eol.equals(t.base.eol))
              throw new IOException("File changed outside editor. Use Save as.");
          }
          if ("file".equals(u.getScheme()))
            ProjectFiles.replace(new File(getFilesDir(), "projects"), project(u), bytes);
          else
            try (OutputStream out = getContentResolver().openOutputStream(u, "wt")) {
              if (out == null) throw new IOException("Cannot write document");
              out.write(bytes);
            }
          Document check = read(u);
          if (!Arrays.equals(bytes, check.encode(check.text)))
            throw new IOException("Save verification failed. Draft retained.");
          return name(u);
        },
        n -> {
          if (!t.uri.equals(u.toString())) languages.dispose();
          t.uri = u.toString();
          t.name = n;
          code.document(n);
          code.highlight();
          t.base = new Document(value, t.base.bom, t.base.eol);
          problems.clear(t.name);
          renderTabs();
          persist();
          note("Saved " + n);
        });
  }

  static int[] analysis(int mode, String a, String b) throws IOException {
    int[] result = analyze(mode, a.getBytes(UTF8), b.getBytes(UTF8));
    if (result == null) throw new IOException("Rust editor operation failed");
    return result;
  }

  void find() {
    LinearLayout panel = new LinearLayout(this);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setPadding(dp(20), 0, dp(20), 0);
    EditText q = new EditText(this), r = new EditText(this);
    q.setHint("Find");
    q.setText(query);
    r.setHint("Replace with");
    r.setText(replacement);
    CheckBox box = new CheckBox(this);
    box.setText("Match case");
    box.setChecked(sensitive);
    panel.addView(q);
    panel.addView(r);
    panel.addView(box);
    DialogInterface.OnClickListener listener =
        (d, id) -> {
          query = q.getText().toString();
          replacement = r.getText().toString();
          sensitive = box.isChecked();
          if (query.isEmpty()) return;
          capture();
          String text = session.active().value;
          int start = Math.max(code.getSelectionStart(), code.getSelectionEnd());
          int left = Math.min(code.getSelectionStart(), code.getSelectionEnd());
          task(
              () -> analysis(sensitive ? 2 : 1, text, query),
              hits -> {
                if (hits.length == 0) {
                  note("No matches");
                  return;
                }
                int i = 0;
                while (i < hits.length && hits[i] < start) i += 2;
                if (i == hits.length) i = 0;
                if (id == DialogInterface.BUTTON_NEUTRAL) {
                  for (int k = 0; k < hits.length; k += 2)
                    if (hits[k] == left && hits[k + 1] == start) {
                      code.getText().replace(left, start, replacement);
                      return;
                    }
                  note("Select a match first");
                }
                code.requestFocus();
                code.setSelection(hits[i], hits[i + 1]);
                note((i / 2 + 1) + " of " + hits.length / 2 + (hits.length == 1998 ? "+" : ""));
              });
        };
    new AlertDialog.Builder(this)
        .setTitle("Find & replace")
        .setView(panel)
        .setNegativeButton("Close", null)
        .setNeutralButton("Replace", listener)
        .setPositiveButton("Next", listener)
        .show();
  }

  void changes() {
    capture();
    capture();
    Tab t = session.active();
    task(
        () -> analysis(3, t.base.text, t.value),
        ranges -> {
          StringBuilder msg = new StringBuilder();
          if (ranges[0] != 0) msg.append("Time limit reached; approximate changes\n");
          if (ranges.length == 1) msg.append("No changes");
          String[] old = t.base.text.split("\n", -1), next = t.value.split("\n", -1);
          for (int i = 1; i < ranges.length && msg.length() < 20000; i += 4) {
            msg.append("@@ line ").append(ranges[i + 2]).append(" @@\n");
            for (int k = 0; k < 2; k++) {
              String[] source = k == 0 ? old : next;
              if(k==1)problems.add(t.name, i-1, 0, source[i-1], "Change");
              for (int j = ranges[i + 2 * k];
                  j < ranges[i + 2 * k + 1] && msg.length() < 20000;
                  j++) msg.append(k == 0 ? "− " : "+ ").append(source[j - 1]).append('\n');
            }
          }
          if (msg.length() >= 20000) msg.replace(20000, msg.length(), "\nPreview truncated");
          new AlertDialog.Builder(this)
              .setTitle("Changes since save")
              .setMessage(msg)
              .setPositiveButton("Close", null)
              .show();
        });
  }

  @Override
  public boolean onKeyShortcut(int key, KeyEvent event) {
    if (!ready || busy) return false;
    if (event.isCtrlPressed())
      switch (key) {
        case KeyEvent.KEYCODE_EQUALS:
        case KeyEvent.KEYCODE_PLUS:
          workbench.adjustZoom(1);
          return true;
        case KeyEvent.KEYCODE_MINUS:
          workbench.adjustZoom(-1);
          return true;
        case KeyEvent.KEYCODE_P:
          workbench.palette();
          return true;
        case KeyEvent.KEYCODE_G:
          workbench.goTo();
          return true;
        case KeyEvent.KEYCODE_GRAVE:
          terminal.show();
          return true;
        case KeyEvent.KEYCODE_S:
          save();
          return true;
        case KeyEvent.KEYCODE_O:
          pick(false);
          return true;
        case KeyEvent.KEYCODE_F:
          find();
          return true;
        case KeyEvent.KEYCODE_N:
          fresh();
          return true;
        case KeyEvent.KEYCODE_W:
          closeTab();
          return true;
      }
    return super.onKeyShortcut(key, event);
  }
}
