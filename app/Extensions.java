package dev.rscode.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.util.AtomicFile;
import android.widget.Toast;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.zip.*;
import org.json.*;

/** Declarative contributions plus explicitly approved, message-only JS commands. */
public final class Extensions {
  private static final int REQUEST = 441,
      MIB = 1024 * 1024,
      LEGACY = 0x52534501,
      MAGIC = 0x52534502,
      MAX_JS = 256 * 1024;
  // Serialize disk updates across activity recreation.
  private static final ExecutorService IO = Executors.newSingleThreadExecutor();
  private final Activity activity;
  private final Consumer<String> insert;
  private final BiConsumer<Integer, Integer> colors;
  private final AtomicFile file;
  private volatile boolean disposed;
  private int pending;
  private AlertDialog dialog;
  private VsixHost host;
  private Catalog catalog = new Catalog();

  public Extensions(
      Activity activity, Consumer<String> insert, BiConsumer<Integer, Integer> setColors) {
    this.activity = activity;
    this.insert = insert;
    colors = setColors;
    file = new AtomicFile(new File(activity.getFilesDir(), "extensions.bin"));
    run(
        () -> {
          try (FileInputStream input = file.openRead()) {
            return Catalog.read(input);
          } catch (FileNotFoundException missing) {
            return new Catalog();
          }
        },
        false);
  }

  private void note(String message) {
    Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
  }

  private void run(Callable<Catalog> task, boolean update) {
    pending++;
    IO.execute(
        () -> {
          try {
            Catalog next = task.call();
            if (update) {
              ByteArrayOutputStream bytes = new ByteArrayOutputStream();
              next.write(bytes);
              FileOutputStream out = file.startWrite();
              try {
                bytes.writeTo(out);
                file.finishWrite(out);
              } catch (Exception e) {
                file.failWrite(out);
                throw e;
              }
            }
            activity.runOnUiThread(
                () -> {
                  if (disposed) return;
                  pending--;
                  catalog = next;
                  if (update || !next.active.isEmpty()) apply();
                  if (update) note("Extensions saved");
                });
          } catch (Exception e) {
            activity.runOnUiThread(
                () -> {
                  if (disposed) return;
                  pending--;
                  String reason = e instanceof JSONException ? "Invalid JSON" : e.getMessage();
                  note(
                      "Extensions: "
                          + (reason == null
                              ? "Unable to read data"
                              : reason.substring(0, Math.min(140, reason.length()))));
                });
          }
        });
  }

  private void apply() {
    Pack p = catalog.packs.get(catalog.active);
    if (p == null) colors.accept(0xff10151d, 0xffdae3ee);
    else {
      Theme t = p.themes.get(catalog.index);
      colors.accept(t.bg, t.fg);
    }
  }

  private void menu(String title, List<String> labels, IntConsumer action) {
    if (dialog != null) dialog.dismiss();
    dialog =
        new AlertDialog.Builder(activity)
            .setTitle(title)
            .setItems(
                labels.toArray(new String[0]),
                (d, i) -> {
                  if (!disposed && pending == 0) action.accept(i);
                })
            .setNegativeButton("Cancel", null)
            .show();
  }

  public void show() {
    if (disposed) return;
    if (host != null) {
      note("Extension command running…");
      return;
    }
    if (pending > 0) {
      note("Loading extensions…");
      return;
    }
    List<String> items = new ArrayList<>();
    items.add("Import VSIX · themes, snippets and JS commands");
    items.add("Restore default colors");
    items.addAll(catalog.packs.keySet());
    menu(
        "Local extensions",
        items,
        i -> {
          if (i == 0) {
            try {
              activity.startActivityForResult(
                  new Intent(Intent.ACTION_OPEN_DOCUMENT)
                      .addCategory(Intent.CATEGORY_OPENABLE)
                      .setType("*/*"),
                  REQUEST);
            } catch (android.content.ActivityNotFoundException e) {
              note("No document picker");
            }
          } else if (i == 1) select("", 0);
          else details(catalog.packs.get(items.get(i)));
        });
  }

  private void select(String id, int index) {
    Catalog next = new Catalog(catalog);
    next.active = id;
    next.index = index;
    run(() -> next, true);
  }

  private void details(Pack p) {
    List<String> items = new ArrayList<>();
    for (Theme t : p.themes) items.add("Theme · " + t.name);
    for (Snippet s : p.snippets) items.add("Insert · " + s.name);
    for (Command cmd : p.commands) items.add("Run JS · " + cmd.title);
    items.add("Remove extension");
    menu(
        p.id,
        items,
        i -> {
          if (i < p.themes.size()) select(p.id, i);
          else if (i < p.themes.size() + p.snippets.size())
            insert.accept(p.snippets.get(i - p.themes.size()).text);
          else if (i < items.size() - 1)
            consent(p, p.commands.get(i - p.themes.size() - p.snippets.size()));
          else {
            Catalog next = new Catalog(catalog);
            next.remove(p.id);
            run(() -> next, true);
          }
        });
  }

  private void consent(Pack pack, Command command) {
    dialog =
        new AlertDialog.Builder(activity)
            .setTitle("Run untrusted JavaScript once?")
            .setMessage(
                "This runs the extension's startup code and selected command. Malicious code can"
                    + " consume resources, crash the app or display misleading messages. Only run"
                    + " code you trust. No editor data is supplied.\n\n"
                    + "Extension: "
                    + pack.id
                    + "\nTitle: "
                    + command.title
                    + "\nCommand: "
                    + command.id)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(
                "Run once",
                (d, which) -> {
                  if (disposed
                      || pending != 0
                      || host != null
                      || catalog.packs.get(pack.id) != pack) return;
                  host = new VsixHost();
                  host.run(
                      activity,
                      pack.script,
                      command.id,
                      message -> {
                        host = null;
                        if (!disposed) note(message);
                      });
                })
            .show();
  }

  public boolean onResult(int request, int result, Intent data) {
    if (request != REQUEST) return false;
    if (disposed || result != Activity.RESULT_OK || data == null || data.getData() == null)
      return true;
    // A picker result can arrive while the constructor's load is still queued.
    android.net.Uri uri = data.getData();
    if (!"content".equals(uri.getScheme())) {
      note("Expected a document URI");
      return true;
    }
    run(
        () -> {
          File temp = File.createTempFile("vsix-", ".zip", activity.getCacheDir());
          try {
            try (InputStream input = activity.getContentResolver().openInputStream(uri);
                OutputStream out = new FileOutputStream(temp)) {
              check(input != null, "Provider returned no data");
              copy(input, out, 16 * MIB);
            }
            Pack pack = parse(temp);
            Catalog next;
            try (FileInputStream in = file.openRead()) {
              next = Catalog.read(in);
            } catch (FileNotFoundException missing) {
              next = new Catalog();
            }
            next.remove(pack.id);
            next.packs.put(pack.id, pack);
            return next;
          } finally {
            temp.delete();
          }
        },
        true);
    return true;
  }

  public void dispose() {
    disposed = true;
    if (host != null) host.dispose();
    host = null;
    if (dialog != null) dialog.dismiss();
    dialog = null;
  }

  private static void check(boolean ok, String error) throws IOException {
    if (!ok) throw new IOException(error);
  }

  private static void copy(InputStream in, OutputStream out, int limit) throws IOException {
    byte[] buf = new byte[8192];
    for (int n; (n = in.read(buf)) != -1; ) {
      check(n > 0 && n <= limit, "VSIX or resource too large");
      out.write(buf, 0, n);
      limit -= n;
    }
  }

  static final class Theme {
    final String name;
    final int bg, fg;

    Theme(String name, int bg, int fg) {
      this.name = name;
      this.bg = bg;
      this.fg = fg;
    }
  }

  static final class Snippet {
    final String name, text;

    Snippet(String name, String text) {
      this.name = name;
      this.text = text;
    }
  }

  static final class Command {
    final String id, title;

    Command(String id, String title) throws IOException {
      check(id.matches("[A-Za-z0-9_.:-]{1,128}"), "Unsupported command ID");
      this.id = id;
      this.title = label(title);
    }
  }

  static final class Pack {
    final List<Command> commands = new ArrayList<>();
    String script = "";
    final String id;
    final List<Theme> themes = new ArrayList<>();
    final List<Snippet> snippets = new ArrayList<>();

    Pack(String id) {
      this.id = id;
    }
  }

  // Store source as inert length-prefixed UTF-8; never extract files.
  static final class Catalog {
    final Map<String, Pack> packs = new LinkedHashMap<>();
    String active = "";
    int index;

    Catalog() {}

    Catalog(Catalog old) {
      packs.putAll(old.packs);
      active = old.active;
      index = old.index;
    }

    void remove(String id) {
      packs.remove(id);
      if (active.equals(id)) {
        active = "";
        index = 0;
      }
    }

    void write(OutputStream stream) throws IOException {
      check(packs.size() <= 32, "Remove an extension first (32 maximum)");
      DataOutputStream out = new DataOutputStream(stream);
      out.writeInt(MAGIC);
      out.writeUTF(active);
      out.writeInt(index);
      out.writeInt(packs.size());
      for (Pack p : packs.values()) {
        out.writeUTF(p.id);
        out.writeInt(p.themes.size());
        for (Theme t : p.themes) {
          out.writeUTF(t.name);
          out.writeInt(t.bg);
          out.writeInt(t.fg);
        }
        out.writeInt(p.snippets.size());
        for (Snippet s : p.snippets) {
          out.writeUTF(s.name);
          out.writeUTF(s.text);
          check(out.size() <= 4 * MIB, "Extensions storage full");
        }
        out.writeInt(p.commands.size());
        if (!p.commands.isEmpty()) {
          for (Command cmd : p.commands) {
            out.writeUTF(cmd.id);
            out.writeUTF(cmd.title);
          }
          byte[] js = p.script.getBytes(StandardCharsets.UTF_8);
          check(js.length > 0 && js.length <= MAX_JS, "Invalid JS size");
          out.writeInt(js.length);
          out.write(js);
        }
        check(out.size() <= 4 * MIB, "Extensions storage full");
      }
      check(out.size() <= 4 * MIB, "Extensions storage full");
      out.flush();
    }

    static Catalog read(InputStream stream) throws IOException {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      copy(stream, bytes, 4 * MIB);
      DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
      String bad = "Invalid extension storage";
      int version = in.readInt();
      check(version == MAGIC || version == LEGACY, bad);
      Catalog c = new Catalog();
      c.active = in.readUTF();
      c.index = in.readInt();
      int count = in.readInt();
      check(count >= 0 && count <= 32, bad);
      while (count-- > 0) {
        Pack p = new Pack(in.readUTF());
        check(!p.id.isEmpty() && c.packs.put(p.id, p) == null, bad);
        int n = in.readInt();
        check(n >= 0 && n <= 64, bad);
        while (n-- > 0) p.themes.add(new Theme(in.readUTF(), in.readInt(), in.readInt()));
        n = in.readInt();
        check(n >= 0 && n <= 1024, bad);
        while (n-- > 0) p.snippets.add(new Snippet(in.readUTF(), in.readUTF()));
        if (version == MAGIC) {
          n = in.readInt();
          check(n >= 0 && n <= 64, bad);
          if (n > 0) {
            while (n-- > 0) p.commands.add(new Command(in.readUTF(), in.readUTF()));
            int size = in.readInt();
            check(size > 0 && size <= MAX_JS, bad);
            byte[] js = new byte[size];
            in.readFully(js);
            p.script = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(js)).toString();
          }
        }
      }
      Pack active = c.packs.get(c.active);
      check(
          in.read() == -1
              && (c.active.isEmpty()
                  || (active != null && c.index >= 0 && c.index < active.themes.size())),
          bad);
      return c;
    }
  }

  private static void path(String name) throws IOException {
    check(
        !name.isEmpty()
            && name.length() <= 512
            && !name.startsWith("/")
            && !name.contains("//")
            && name.indexOf('\\') < 0
            && name.indexOf(':') < 0
            && name.indexOf('\0') < 0,
        "Invalid VSIX path");
    for (String s : name.split("/")) check(!s.equals(".") && !s.equals(".."), "Unsafe VSIX path");
  }

  private static final class Resources {
    final ZipFile zip;
    int remaining = 4 * MIB;

    Resources(ZipFile zip) {
      this.zip = zip;
    }

    JSONObject json(String name) throws Exception {
      return jsonc(text(name, MIB));
    }

    String text(String name, int max) throws IOException {
      if (name.startsWith("./")) name = name.substring(2);
      path(name);
      ZipEntry entry = zip.getEntry("extension/" + name);
      check(entry != null && !entry.isDirectory(), "Missing declared VSIX file");
      int limit = Math.min(remaining, max);
      check(entry.getSize() <= limit, "Resource size limit exceeded");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      CRC32 crc = new CRC32();
      try (InputStream in = new CheckedInputStream(zip.getInputStream(entry), crc)) {
        copy(in, out, limit);
      }
      check(
          entry.getSize() == out.size() && crc.getValue() == entry.getCrc(),
          "Corrupt VSIX resource");
      remaining -= out.size();
      return StandardCharsets.UTF_8
          .newDecoder()
          .decode(ByteBuffer.wrap(out.toByteArray()))
          .toString();
    }
  }

  // Bound recursion before Android's recursive JSONTokener and accept JSONC comments/trailing
  // commas.
  static JSONObject jsonc(String text) throws Exception {
    char[] a = text.toCharArray();
    if (a.length > 0 && a[0] == '\ufeff') a[0] = ' ';
    int depth = 0, last = -1, tokens = 0;
    String bad = "Invalid or overly complex JSON";
    for (int i = 0; i < a.length; i++) {
      char ch = a[i];
      if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') continue;
      if (ch == '"') {
        while (++i < a.length && a[i] != '"') {
          check(a[i] >= 32, bad);
          if (a[i] == '\\') i++;
        }
        check(i < a.length, bad);
      } else if (ch == '/') {
        check(i + 1 < a.length, bad);
        char kind = a[i + 1];
        check(kind == '/' || kind == '*', bad);
        a[i] = a[++i] = ' ';
        if (kind == '/') {
          while (i + 1 < a.length && a[i + 1] != '\n' && a[i + 1] != '\r') a[++i] = ' ';
        } else {
          while (++i + 1 < a.length && (a[i] != '*' || a[i + 1] != '/')) a[i] = ' ';
          check(i + 1 < a.length, bad);
          a[i] = a[++i] = ' ';
        }
        continue;
      } else if (ch == '{' || ch == '[') {
        check(++depth <= 48, bad);
        tokens++;
      } else if (ch == '}' || ch == ']') {
        check(--depth >= 0 && last >= 0, bad);
        if (a[last] == ',') a[last] = ' ';
      } else if (ch == ',' || ch == ':') tokens++;
      else check("0123456789.-+eEtruefalsnu".indexOf(ch) >= 0, bad);
      check(tokens <= 60000, bad);
      last = i;
    }
    check(depth == 0, bad);
    JSONTokener tok = new JSONTokener(new String(a));
    Object value = tok.nextValue();
    check(value instanceof JSONObject && tok.nextClean() == 0, bad);
    return (JSONObject) value;
  }

  private static String label(String name) {
    String s =
        name.substring(0, Math.min(100, name.length()))
            .replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ")
            .trim();
    return s.isEmpty() ? "Untitled" : s;
  }

  private static int color(String s, int fallback) {
    if (!s.matches("#(?:[a-fA-F0-9]{3,4}|[a-fA-F0-9]{6}|[a-fA-F0-9]{8})")) return fallback;
    // VS Code uses #RRGGBBAA, not Android #AARRGGBB. Editor colors are opaque.
    if (s.length() <= 5)
      return 0xff000000
          | (Character.digit(s.charAt(1), 16) * 17 << 16)
          | (Character.digit(s.charAt(2), 16) * 17 << 8)
          | Character.digit(s.charAt(3), 16) * 17;
    return 0xff000000 | Integer.parseInt(s.substring(1, 7), 16);
  }

  static Pack parse(File source) throws Exception {
    check(source.length() <= 16 * MIB, "VSIX exceeds 16 MiB");
    try (ZipFile zip = new ZipFile(source)) {
      check(zip.size() <= 4096, "Too many VSIX files");
      Set<String> names = new HashSet<>();
      for (Enumeration<? extends ZipEntry> entries = zip.entries(); entries.hasMoreElements(); ) {
        String name = entries.nextElement().getName();
        path(name);
        check(names.add(name), "Duplicate VSIX entry");
      }
      Resources r = new Resources(zip);
      JSONObject manifest = r.json("package.json");
      String publisher = manifest.optString("publisher", ""), name = manifest.getString("name");
      check(
          publisher.matches("[A-Za-z0-9_-]{0,100}") && name.matches("[A-Za-z0-9_.-]{1,100}"),
          "Invalid extension ID");
      Pack p =
          new Pack(((publisher.isEmpty() ? "" : publisher + ".") + name).toLowerCase(Locale.ROOT));
      JSONObject contributes = manifest.optJSONObject("contributes");
      check(contributes != null, "No supported contributions");
      JSONArray themes = contributes.optJSONArray("themes");
      if (themes != null) {
        check(themes.length() <= 64, "Too many themes");
        for (int i = 0; i < themes.length(); i++) {
          JSONObject spec = themes.getJSONObject(i);
          String resource = spec.getString("path");
          if (resource.toLowerCase(Locale.ROOT).endsWith(".tmtheme")) continue;
          JSONObject theme = r.json(resource), colors = theme.optJSONObject("colors");
          if (colors == null) continue;
          int bg = color(colors.optString("editor.background"), 0),
              fg = color(colors.optString("editor.foreground"), 0);
          if (bg == 0 && fg == 0) continue;
          boolean light =
              spec.optString("uiTheme").equals("vs")
                  || spec.optString("uiTheme").equals("hc-light");
          p.themes.add(
              new Theme(
                  label(spec.optString("label", theme.optString("name", resource))),
                  bg == 0 ? (light ? 0xffffffff : 0xff10151d) : bg,
                  fg == 0 ? (light ? 0xff222222 : 0xffdae3ee) : fg));
        }
      }
      JSONArray snippets = contributes.optJSONArray("snippets");
      if (snippets != null) {
        check(snippets.length() <= 128, "Too many snippet files");
        Set<String> files = new HashSet<>();
        for (int i = 0; i < snippets.length(); i++) {
          JSONObject spec = snippets.getJSONObject(i);
          String resource = spec.getString("path");
          if (!files.add(resource)) continue;
          JSONObject definitions = r.json(resource);
          for (Iterator<String> keys = definitions.keys(); keys.hasNext(); ) {
            String key = keys.next();
            JSONObject definition = definitions.optJSONObject(key);
            if (definition == null) continue;
            Object body = definition.opt("body");
            String text;
            if (body instanceof String) text = (String) body;
            else if (body instanceof JSONArray) {
              JSONArray lines = (JSONArray) body;
              StringBuilder b = new StringBuilder();
              for (int j = 0; j < lines.length(); j++) {
                check(lines.get(j) instanceof String, "Invalid snippet line");
                if (j > 0) b.append('\n');
                b.append(lines.getString(j));
              }
              text = b.toString();
            } else continue;
            check(
                text.length() <= 20000 && p.snippets.size() < 1024,
                "Snippet size or count limit exceeded");
            String language = spec.optString("language", "");
            p.snippets.add(
                new Snippet(
                    (language.isEmpty() ? "" : label(language) + " · ") + label(key),
                    expand(text)));
          }
        }
      }
      boolean declarative = !p.themes.isEmpty() || !p.snippets.isEmpty();
      JSONArray commands = contributes.optJSONArray("commands");
      if (commands != null && commands.length() > 0 && manifest.opt("main") instanceof String) {
        // A large or unsupported script must not break an otherwise usable theme.
        try {
          check(commands.length() <= 64, "Too many commands");
          String main = manifest.getString("main");
          check(main.endsWith(".js") || main.endsWith(".cjs"), "Expected a .js or .cjs main");
          String script = r.text(main, MAX_JS);
          check(!script.isEmpty(), "Empty JS main");
          Set<String> ids = new HashSet<>();
          List<Command> list = new ArrayList<>();
          for (int i = 0; i < commands.length(); i++) {
            JSONObject spec = commands.getJSONObject(i);
            String id = spec.getString("command");
            check(ids.add(id), "Duplicate command");
            list.add(new Command(id, spec.optString("title", id)));
          }
          p.script = script;
          p.commands.addAll(list);
        } catch (IOException | JSONException unsupported) {
          if (!declarative) throw unsupported;
        }
      }
      check(declarative || !p.commands.isEmpty(), "No supported colors, snippets or JS commands");
      return p;
    }
  }

  // Plain insertion: remove numeric tab stops, keep defaults, choose the first option.
  static String expand(String s) {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      if (ch == '\\' && i + 1 < s.length() && "$}\\".indexOf(s.charAt(i + 1)) >= 0) {
        b.append(s.charAt(++i));
        continue;
      }
      if (ch == '$' && i + 1 < s.length()) {
        boolean braced = s.charAt(i + 1) == '{';
        int start = i + (braced ? 2 : 1), j = start;
        while (j < s.length() && s.charAt(j) >= '0' && s.charAt(j) <= '9') j++;
        if (j > start) {
          if (!braced) {
            i = j - 1;
            continue;
          }
          int end = s.indexOf('}', j);
          if (end < 0) {
            b.append(s.substring(i));
            break;
          }
          if (end == j) {
            i = end;
            continue;
          }
          if (s.charAt(j) == ':') {
            b.append(s, j + 1, end);
            i = end;
            continue;
          }
          if (s.charAt(j) == '|' && s.charAt(end - 1) == '|' && end > j + 1) {
            int comma = s.indexOf(',', j + 1);
            b.append(s, j + 1, comma < 0 ? end - 1 : Math.min(comma, end - 1));
            i = end;
            continue;
          }
        }
      }
      b.append(ch);
    }
    return b.toString();
  }
}
