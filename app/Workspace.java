package dev.rscode.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.MimeTypeMap;
import android.widget.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

public final class Workspace {
  private static final int REQUEST = 440;
  private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
  private static final int WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
  private static final int LIMIT = 1024 * 1024, MAX_RESULTS = 250, MAX_ENTRIES = 25000;
  private static final String[] COLUMNS = {
    Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
    Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE
  };

  private final Activity activity;
  private final ContentResolver resolver;
  private final Consumer<Uri> openFile;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private Future<?> pending;
  private int generation;
  private boolean disposed, searching;
  private AlertDialog dialog, prompt;
  private TextView path, status;
  private ListView list;
  private Button up, refresh, file, folder, find, change;
  private Entry root, current;

  public Workspace(Activity activity, Consumer<Uri> openFile) {
    this.activity = activity;
    this.openFile = openFile;
    resolver = activity.getContentResolver();
  }

  private static final class Entry {
    final Uri uri;
    final Entry parent;
    final String name;
    final boolean directory;
    final long size;

    Entry(Uri uri, Entry parent, String name, boolean directory, long size) {
      this.uri = uri;
      this.parent = parent;
      this.name = name;
      this.directory = directory;
      this.size = size;
    }

    String path(boolean includeRoot) {
      Deque<String> names = new ArrayDeque<>();
      for (Entry e = this; e != null && (includeRoot || e.parent != null); e = e.parent)
        names.addFirst(e.name);
      return String.join("/", names);
    }
  }

  private Button action(LinearLayout bar, String label, Runnable run) {
    Button button = new Button(activity);
    button.setText(label);
    button.setAllCaps(false);
    button.setOnClickListener(v -> run.run());
    bar.addView(button);
    return button;
  }

  private void panel() {
    LinearLayout body = new LinearLayout(activity);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(12 * activity.getResources().getDisplayMetrics().density);
    body.setPadding(pad, pad, pad, 0);
    path = new TextView(activity);
    path.setSingleLine();
    path.setEllipsize(TextUtils.TruncateAt.START);
    path.setTextColor(0xff70d9c9);
    path.setTextSize(17);
    body.addView(path);
    HorizontalScrollView scroll = new HorizontalScrollView(activity);
    LinearLayout bar = new LinearLayout(activity);
    scroll.addView(bar);
    body.addView(scroll, -1, -2);
    up = action(bar, "Up", () -> browse(searching ? current : current.parent));
    find = action(bar, "Search", () -> ask(true, false));
    file = action(bar, "+ File", () -> ask(false, false));
    folder = action(bar, "+ Folder", () -> ask(false, true));
    refresh = action(bar, "Refresh", () -> browse(current));
    change = action(bar, "Choose root", this::pick);
    status = new TextView(activity);
    body.addView(status);
    list = new ListView(activity);
    body.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
    dialog = new AlertDialog.Builder(activity).setView(body)
        .setNegativeButton("Close", null).create();
    dialog.setOnDismissListener(d -> {
      if (dialog == d) cancel();
    });
    dialog.show();
    dialog.getWindow().setLayout(-1, -1);
  }

  private void controls(boolean busy) {
    boolean browsing = current != null && !busy && !searching;
    up.setText(searching ? "Back" : "Up");
    up.setEnabled(searching || (browsing && current.parent != null));
    file.setEnabled(browsing);
    folder.setEnabled(browsing);
    refresh.setEnabled(current != null && !busy);
    find.setEnabled(current != null && !busy);
    change.setEnabled(!busy);
  }

  public void show() {
    if (disposed || (dialog != null && dialog.isShowing())) return;
    panel();
    if (current != null) {
      browse(current);
      return;
    }
    task("Opening workspace…", () -> {
      String saved = activity.getSharedPreferences("workspace", 0).getString("tree", null);
      return saved == null ? null : readRoot(Uri.parse(saved));
    }, entry -> {
      if (entry == null) pick();
      else browse(root = entry);
    });
  }

  private void pick() {
    try {
      activity.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
          .addFlags(READ | WRITE | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
              | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION), REQUEST);
    } catch (RuntimeException ex) {
      status.setText("No folder picker available");
    }
  }

  public boolean onResult(int request, int result, Intent data) {
    if (request != REQUEST) return false;
    if (disposed) return true;
    if (result != Activity.RESULT_OK || data == null || data.getData() == null) {
      if (current == null && dialog != null) dialog.dismiss();
      return true;
    }
    if (dialog == null || !dialog.isShowing()) panel();
    Uri tree = data.getData();
    int flags = data.getFlags() & (READ | WRITE);
    searching = false;
    task("Saving folder access…", () -> {
      if (!DocumentsContract.isTreeUri(tree) || (flags & READ) == 0)
        throw new IOException("Choose a readable folder");
      Entry entry = readRoot(tree);
      resolver.takePersistableUriPermission(tree, flags);
      if (!activity.getSharedPreferences("workspace", 0).edit()
          .putString("tree", tree.toString()).commit())
        throw new IOException("Could not save workspace location");
      return entry;
    }, entry -> browse(root = entry));
    return true;
  }

  private Entry readRoot(Uri tree) throws IOException {
    Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree,
        DocumentsContract.getTreeDocumentId(tree));
    try (Cursor c = resolver.query(uri, COLUMNS, null, null, null)) {
      if (c == null || !c.moveToFirst() || !Document.MIME_TYPE_DIR.equals(c.getString(2)))
        throw new IOException("Folder unavailable. Choose root again.");
      return new Entry(uri, null, c.isNull(1) ? "Workspace" : c.getString(1), true, -1);
    }
  }

  private void cancel() {
    generation++;
    if (pending != null) pending.cancel(true);
    pending = null;
  }

  private <T> void task(String message, Callable<T> work, Consumer<T> done) {
    cancel();
    int token = generation;
    controls(true);
    list.setAdapter(null);
    status.setText(message);
    pending = worker.submit(() -> {
      try {
        T result = work.call();
        ui.post(() -> {
          if (!active(token)) return;
          controls(false);
          done.accept(result);
        });
      } catch (Exception ex) {
        ui.post(() -> {
          if (!active(token)) return;
          controls(false);
          status.setText(ex instanceof SecurityException
              ? "Access denied. Choose root again or select a writable folder."
              : "Workspace: " + ex.getMessage());
        });
      }
    });
  }

  private boolean active(int token) {
    return !disposed && token == generation && !activity.isDestroyed()
        && !activity.isFinishing() && dialog.isShowing();
  }

  private static void check() throws InterruptedIOException {
    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
  }

  private List<Entry> children(Entry dir, int limit) throws IOException {
    Uri query = DocumentsContract.buildChildDocumentsUriUsingTree(dir.uri,
        DocumentsContract.getDocumentId(dir.uri));
    List<Entry> entries = new ArrayList<>();
    try (Cursor c = resolver.query(query, COLUMNS, null, null, null)) {
      if (c == null) throw new IOException("Cannot list folder");
      while (entries.size() < limit && c.moveToNext()) {
        check();
        String id = c.getString(0);
        if (id == null) throw new IOException("Missing document ID");
        entries.add(new Entry(DocumentsContract.buildDocumentUriUsingTree(dir.uri, id),
            dir, c.isNull(1) ? id : c.getString(1),
            Document.MIME_TYPE_DIR.equals(c.getString(2)), c.isNull(3) ? -1 : c.getLong(3)));
      }
      if (c.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING))
        throw new IOException("Provider still loading. Refresh to retry.");
    }
    entries.sort(Comparator.comparing((Entry e) -> !e.directory)
        .thenComparing(e -> e.name, String.CASE_INSENSITIVE_ORDER));
    return entries;
  }

  private void browse(Entry dir) {
    searching = false;
    current = dir;
    path.setText(dir.path(true));
    task("Reading folder…", () -> children(dir, MAX_ENTRIES + 1), entries -> {
      boolean truncated = entries.size() > MAX_ENTRIES;
      if (truncated) entries.remove(MAX_ENTRIES);
      List<String> labels = new ArrayList<>();
      for (Entry e : entries) labels.add(e.directory ? e.name + "/" : e.name);
      status.setText(truncated ? "Showing first " + MAX_ENTRIES + " entries"
          : entries.isEmpty() ? "Empty folder" : entries.size() + " entries");
      rows(labels, entries);
    });
  }

  private void rows(List<String> labels, List<Entry> entries) {
    list.setAdapter(new ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1, labels) {
      @Override
      public View getView(int position, View recycled, ViewGroup parent) {
        TextView row = recycled == null ? new TextView(activity) : (TextView) recycled;
        int pad = Math.round(12 * activity.getResources().getDisplayMetrics().density);
        row.setPadding(0, pad, 0, pad);
        row.setTextSize(16);
        row.setMaxLines(4);
        row.setEllipsize(TextUtils.TruncateAt.END);
        row.setTextColor(entries.get(position).directory ? 0xff70d9c9 : 0xffcbd7e5);
        row.setText(getItem(position));
        return row;
      }
    });
    list.setOnItemClickListener((parent, v, position, id) -> {
      Entry e = entries.get(position);
      if (e.directory) browse(e);
      else open(e.uri);
    });
  }

  private void open(Uri uri) {
    dialog.dismiss();
    openFile.accept(uri);
  }

  static boolean validName(String s) {
    return !s.trim().isEmpty() && !s.equals(".") && !s.equals("..")
        && s.indexOf('/') < 0 && s.indexOf('\\') < 0 && s.indexOf('\0') < 0;
  }

  private void ask(boolean search, boolean directory) {
    EditText input = new EditText(activity);
    input.setSingleLine();
    input.setHint(search ? "Text (case insensitive)" : "Name");
    prompt = new AlertDialog.Builder(activity)
        .setTitle(search ? "Search entire workspace" : directory ? "New folder" : "New file")
        .setView(input).setNegativeButton("Cancel", null)
        .setPositiveButton(search ? "Search" : "Create", null).show();
    prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      String text = input.getText().toString();
      if (search ? text.isEmpty() : !validName(text)) {
        input.setError(search ? "Enter text" : "Enter a single name");
        return;
      }
      prompt.dismiss();
      if (search) search(text);
      else create(current, text, directory);
    });
  }

  private void create(Entry dir, String name, boolean directory) {
    task("Creating " + name + "…", () -> {
      String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
      String mime = name.contains(".")
          ? MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) : null;
      Uri uri = DocumentsContract.createDocument(resolver, dir.uri,
          directory ? Document.MIME_TYPE_DIR : mime == null ? "application/octet-stream" : mime,
          name);
      if (uri == null) throw new IOException("Provider could not create " + name);
      return uri;
    }, uri -> {
      if (directory) browse(dir);
      else open(uri);
    });
  }

  private static final class Results {
    final List<String> labels = new ArrayList<>();
    final List<Entry> entries = new ArrayList<>();
    int skipped;
    boolean limited;
  }

  private void search(String text) {
    searching = true;
    Entry start = root;
    path.setText(start.name + " / Search: " + text);
    task("Searching saved UTF-8 files up to 1 MiB…", () -> scan(start, text), results -> {
      status.setText(results.labels.size() + " matching lines · " + results.skipped
          + " skipped" + (results.limited ? " · limit reached" : ""));
      rows(results.labels, results.entries);
    });
  }

  private Results scan(Entry start, String text) throws IOException {
    Results results = new Results();
    Deque<Entry> queue = new ArrayDeque<>();
    Set<Uri> seen = new HashSet<>();
    queue.add(start);
    seen.add(start.uri);
    int remaining = MAX_ENTRIES;
    while (!queue.isEmpty()) {
      check();
      Entry dir = queue.removeFirst();
      List<Entry> children;
      try {
        children = children(dir, remaining + 1);
      } catch (IOException | RuntimeException ex) {
        check();
        if (dir == start) throw ex;
        results.skipped++;
        continue;
      }
      for (Entry e : children) {
        check();
        if (remaining-- == 0) {
          results.limited = true;
          return results;
        }
        if (!seen.add(e.uri)) continue;
        if (e.directory) {
          queue.add(e);
          continue;
        }
        if (e.size > LIMIT) {
          results.skipped++;
          continue;
        }
        try (InputStream in = resolver.openInputStream(e.uri)) {
          for (String hit : matches(in, text, MAX_RESULTS - results.labels.size())) {
            results.labels.add(e.path(false) + ":" + hit);
            results.entries.add(e);
          }
        } catch (IOException | RuntimeException ex) {
          check();
          results.skipped++;
        }
        if (results.labels.size() == MAX_RESULTS) {
          results.limited = true;
          break;
        }
      }
      if (results.limited) break;
    }
    return results;
  }

  static List<String> matches(InputStream in, String text, int max) throws IOException {
    if (in == null || text.isEmpty()) throw new IOException("Missing input");
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    byte[] block = new byte[8192];
    for (int n; (n = in.read(block)) != -1; ) {
      check();
      if (bytes.size() + n > LIMIT) throw new IOException("File exceeds 1 MiB");
      bytes.write(block, 0, n);
    }
    String data = StandardCharsets.UTF_8.newDecoder()
        .decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
    if (data.indexOf('\0') >= 0) throw new IOException("Binary file");
    List<String> hits = new ArrayList<>();
    try (BufferedReader reader = new BufferedReader(new StringReader(data))) {
      int number = 0;
      for (String line; hits.size() < max && (line = reader.readLine()) != null; ) {
        check();
        number++;
        for (int i = 0; i <= line.length() - text.length(); i++) {
          if ((i & 4095) == 0) check();
          if (!line.regionMatches(true, i, text, 0, text.length())) continue;
          int from = Math.max(0, i - 32), to = Math.min(line.length(), i + 100);
          hits.add(number + "  " + (from > 0 ? "…" : "") + line.substring(from, to)
              + (to < line.length() ? "…" : ""));
          break;
        }
      }
    }
    return hits;
  }

  public void dispose() {
    disposed = true;
    cancel();
    worker.shutdownNow();
    ui.removeCallbacksAndMessages(null);
    if (prompt != null) prompt.dismiss();
    if (dialog != null) dialog.dismiss();
  }
}
