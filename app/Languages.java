package dev.rscode.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.Toast;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** One explicitly authorized Editable per connection. Public methods run on the UI thread. */
public final class Languages {
  private final Activity activity;
  private final EditText editor;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private volatile Client client;
  private AlertDialog dialog;

  public Languages(Activity activity, EditText editor) {
    this.activity = activity;
    this.editor = editor;
  }

  private void note(String text) {
    if (!activity.isDestroyed() && !activity.isFinishing())
      Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
  }

  private void display(AlertDialog.Builder builder) {
    if (dialog != null) dialog.dismiss();
    dialog = builder.show();
  }

  public void show(String filename) {
    String name = new File(filename == null ? "" : filename).getName();
    if (name.isEmpty() || name.equals(".") || name.equals("..")) name = "untitled.txt";
    Client c = client;
    if (c != null && (!c.name.equals(name) || c.buffer != editor.getText())) dispose();
    if (client != null) {
      client.menu();
      return;
    }
    String file = name;
    Editable buffer = editor.getText();
    String lang = language(file);
    if ("json".equals(lang) || "css".equals(lang)) {
      display(
          new AlertDialog.Builder(activity)
              .setTitle("Language server • " + file)
              .setMessage(
                  "Bundled analysis stays inside this app. "
                      + ("json".equals(lang)
                          ? "JSON syntax checks (up to 256 levels), token hover and literal"
                                + " completions."
                          : "CSS delimiter and basic declaration checks, common property hover and"
                                + " completions. Not a full CSS validator."))
              .setPositiveButton("Use bundled", (d, w) -> connect(file, 0, buffer))
              .setNeutralButton("External TCP", (d, w) -> external(file, buffer))
              .setNegativeButton("Cancel", null));
      return;
    }
    external(file, buffer);
  }

  private void connect(String file, int port, Editable buffer) {
    if (buffer != editor.getText() || client != null) return;
    client = new Client(file, port, buffer);
    editor.addTextChangedListener(client);
    client.start();
  }

  private void external(String file, Editable buffer) {
    SharedPreferences prefs = activity.getSharedPreferences("lsp", Activity.MODE_PRIVATE);
    EditText port = new EditText(activity);
    port.setInputType(InputType.TYPE_CLASS_NUMBER);
    port.setHint("TCP port (1–65535)");
    if (prefs.contains("port")) port.setText(String.valueOf(prefs.getInt("port", 0)));
    display(
        new AlertDialog.Builder(activity)
            .setTitle("Local language server")
            .setMessage(
                "Connect to 127.0.0.1 only. Start a trusted LSP TCP server first. "
                    + "It will receive the name, full text and subsequent edits of "
                    + file
                    + " until disconnect or tab switch. Other apps can listen locally. "
                    + "Only the port is remembered.")
            .setView(port)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(
                "Connect & share",
                (d, w) -> {
                  int number;
                  try {
                    number = Integer.parseInt(port.getText().toString());
                    if (number < 1 || number > 65535) throw new NumberFormatException();
                  } catch (NumberFormatException e) {
                    note("Enter a port from 1 to 65535");
                    return;
                  }
                  if (buffer != editor.getText() || client != null) return;
                  prefs.edit().putInt("port", number).apply();
                  connect(file, number, buffer);
                }));
  }

  /** Also safe to call before changing tabs, reloading or renaming a file. */
  public void dispose() {
    Client old = client;
    client = null;
    if (dialog != null) dialog.dismiss();
    dialog = null;
    if (old == null) return;
    editor.removeTextChangedListener(old);
    ui.removeCallbacks(old.change);
    ui.removeCallbacks(old.startTimeout);
    ui.removeCallbacks(old.requestTimeout);
    old.stop();
  }

  private static String language(String name) {
    String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    switch (ext) {
      case "rs":
        return "rust";
      case "py":
        return "python";
      case "js":
      case "mjs":
      case "cjs":
        return "javascript";
      case "jsx":
        return "javascriptreact";
      case "ts":
        return "typescript";
      case "tsx":
        return "typescriptreact";
      case "kt":
      case "kts":
        return "kotlin";
      case "cc":
      case "hpp":
      case "cxx":
        return "cpp";
      case "h":
        return "c";
      case "md":
        return "markdown";
      case "yml":
        return "yaml";
      case "sh":
        return "shellscript";
      case "cs":
        return "csharp";
      case "rb":
        return "ruby";
      case "txt":
        return "plaintext";
      default:
        return name.contains(".") ? ext : "plaintext";
    }
  }

  // Java indices and LSP's default character positions count UTF-16 code units.
  static int[] coordinates(CharSequence text, int offset) {
    int line = 0, start = 0;
    offset = Math.max(0, Math.min(text.length(), offset));
    for (int i = 0; i < offset; i++) {
      char c = text.charAt(i);
      if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
        if (++i == offset) {
          offset--;
          break;
        }
      } else if (c != '\r' && c != '\n') continue;
      line++;
      start = i + 1;
    }
    return new int[] {line, offset - start};
  }

  static int offset(CharSequence text, int line, int column) {
    if (line < 0 || column < 0) return -1;
    int i = 0;
    while (line > 0 && i < text.length()) {
      char c = text.charAt(i++);
      if (c == '\r' && i < text.length() && text.charAt(i) == '\n') i++;
      if (c == '\n' || c == '\r') line--;
    }
    if (line != 0) return -1;
    while (column-- > 0 && i < text.length() && text.charAt(i) != '\n' && text.charAt(i) != '\r')
      i++;
    if (i > 0 && i < text.length() && Character.isSurrogatePair(text.charAt(i - 1), text.charAt(i)))
      i--;
    return i;
  }

  static JSONObject obj(Object... pairs) throws JSONException {
    JSONObject result = new JSONObject();
    for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
    return result;
  }

  static JSONObject position(String text, int cursor) throws JSONException {
    int[] p = coordinates(text, cursor);
    return obj("line", p[0], "character", p[1]);
  }

  static void frame(OutputStream out, String json) throws IOException {
    byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
    out.write(("Content-Length: " + bytes.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
    out.write(bytes);
    out.flush();
  }

  static String readFrame(InputStream in) throws IOException {
    int length = -1;
    StringBuilder line = new StringBuilder();
    for (int count = 0; ; count++) {
      if (count >= 8192) throw new IOException("Oversized LSP header");
      int ch = in.read();
      if (ch < 0) throw new EOFException("Server disconnected");
      if (ch != '\n') {
        line.append((char) ch);
        continue;
      }
      String header = line.toString().trim();
      line.setLength(0);
      if (header.isEmpty()) break;
      int colon = header.indexOf(':');
      if (colon <= 0) throw new IOException("Invalid LSP header");
      if (!header.substring(0, colon).trim().equalsIgnoreCase("Content-Length")) continue;
      String value = header.substring(colon + 1).trim();
      if (length != -1 || !value.matches("[0-9]{1,8}")) throw new IOException("Invalid length");
      length = Integer.parseInt(value);
    }
    if (length <= 0 || length > 8 * 1024 * 1024)
      throw new IOException("Missing or oversized LSP body");
    byte[] body = new byte[length];
    new DataInputStream(in).readFully(body);
    return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString();
  }

  private interface Task {
    void run() throws Exception;
  }

  private final class Client implements TextWatcher {
    final String name;
    final int port;
    final Editable buffer;
    final Socket socket;
    volatile BundledServer bundled;
    InputStream input;
    final ThreadPoolExecutor worker =
        new ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32),
            Executors.defaultThreadFactory());
    volatile boolean closing;
    // UI thread
    boolean ready;
    int queryCursor;
    int revision = 1, nextId = 2, pending;
    JSONArray diagnostics;
    final Runnable change = () -> sync(null);
    final Runnable startTimeout = () -> fail("Initialization timed out");
    final Runnable requestTimeout =
        () -> {
          int id = pending;
          pending = 0;
          submit(() -> send("$/cancelRequest", obj("id", id), 0));
          note("Language request timed out");
        };
    // Worker thread
    String uri, previous;
    int sent, syncKind = 1, queryId, queryVersion;
    String query;
    OutputStream output;

    Client(String name, int port, Editable buffer) {
      this.name = name;
      this.port = port;
      socket = port == 0 ? null : new Socket(Proxy.NO_PROXY);
      this.buffer = buffer;
    }

    void post(Runnable action) {
      ui.post(
          () -> {
            if (client != this) return;
            if (editor.getText() != buffer || activity.isDestroyed() || activity.isFinishing())
              dispose();
            else action.run();
          });
    }

    void close() {
      try {
        if (socket != null) socket.close();
        if (bundled != null) bundled.close();
      } catch (IOException ignored) {
      }
      worker.shutdownNow();
    }

    void fail(String reason) {
      close();
      post(
          () -> {
            dispose();
            note("LSP: " + reason);
          });
    }

    void submit(Task work) {
      if (worker.isShutdown()) return;
      try {
        worker.execute(
            () -> {
              try {
                work.run();
              } catch (Exception | StackOverflowError error) {
                if (closing) close();
                else
                  fail(error.getMessage() == null ? "Invalid server message" : error.getMessage());
              }
            });
      } catch (RejectedExecutionException e) {
        if (!worker.isShutdown()) fail("Server queue full");
      }
    }

    void stop() {
      closing = true;
      if (worker.isShutdown()) return;
      ui.postDelayed(this::close, 1500);
      submit(
          () -> {
            if (previous == null) {
              close();
              return;
            }
            send("textDocument/didClose", obj("textDocument", obj("uri", uri)), 0);
            send("shutdown", JSONObject.NULL, -1);
          });
    }

    void start() {
      ui.postDelayed(startTimeout, 15000);
      submit(
          () -> {
            uri = new URI("file", "", "/rscode-mobile/" + name, null).toASCIIString();
            if (socket == null) {
              bundled = new BundledServer(language(name));
              if (closing || worker.isShutdown()) {
                close();
                return;
              }
              input = bundled.input;
              output = bundled.output;
            } else {
              socket.connect(
                  new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port),
                  4000);
              socket.setTcpNoDelay(true);
              input = socket.getInputStream();
              output = new BufferedOutputStream(socket.getOutputStream());
            }
            new Thread(this::listen, "LSP reader").start();
            JSONObject caps =
                obj(
                    "general",
                    obj("positionEncodings", new JSONArray().put("utf-16")),
                    "textDocument",
                    obj(
                        "publishDiagnostics",
                        obj("versionSupport", true),
                        "hover",
                        obj("contentFormat", new JSONArray().put("plaintext")),
                        "completion",
                        obj("completionItem", obj("snippetSupport", false))));
            send(
                "initialize",
                obj(
                    "processId",
                    JSONObject.NULL,
                    "rootUri",
                    JSONObject.NULL,
                    "capabilities",
                    caps,
                    "clientInfo",
                    obj("name", "RSCode Mobile")),
                1);
          });
    }

    void listen() {
      try {
        BufferedInputStream in = new BufferedInputStream(input);
        while (!worker.isShutdown()) {
          // Idle is legitimate; a partially delivered frame has a deadline.
          in.mark(1);
          if (in.read() < 0) throw new EOFException("Server disconnected");
          in.reset();
          Runnable timeout = () -> fail("Read timed out");
          ui.postDelayed(timeout, 10000);
          String json;
          try {
            json = readFrame(in);
          } finally {
            ui.removeCallbacks(timeout);
          }
          submit(() -> receive(new JSONObject(json)));
        }
      } catch (IOException e) {
        if (!worker.isShutdown() && !closing) fail(e.getMessage());
        else close();
      }
    }

    void write(JSONObject message) throws Exception {
      message.put("jsonrpc", "2.0");
      Runnable timeout = () -> fail("Write timed out");
      ui.postDelayed(timeout, 10000);
      try {
        frame(output, message.toString());
      } finally {
        ui.removeCallbacks(timeout);
      }
    }

    void send(String method, Object params, int id) throws Exception {
      JSONObject msg = obj("method", method);
      if (params != JSONObject.NULL) msg.put("params", params);
      if (id != 0) msg.put("id", id);
      write(msg);
    }

    void receive(JSONObject msg) throws Exception {
      if (!"2.0".equals(msg.optString("jsonrpc"))) throw new IOException("Expected JSON-RPC 2.0");
      int id = msg.optInt("id", 0);
      if (closing) {
        if (!msg.has("method") && id == -1) {
          send("exit", JSONObject.NULL, 0);
          close();
        }
        return;
      }
      if (msg.has("method")) {
        String method = msg.getString("method");
        if (msg.has("id")) {
          // Never execute commands, apply edits, open URIs, or read files for the server.
          write(
              obj(
                  "id",
                  msg.get("id"),
                  "error",
                  obj("code", -32601, "message", "Method not supported")));
        } else if ("textDocument/publishDiagnostics".equals(method)) {
          JSONObject p = msg.getJSONObject("params");
          if (!uri.equals(p.optString("uri"))) return;
          int version = p.optInt("version", sent);
          JSONArray items = p.getJSONArray("diagnostics");
          post(
              () -> {
                if (version == revision) diagnostics = items;
              });
        }
        return;
      }
      JSONObject error = msg.optJSONObject("error");
      Object result = msg.opt("result");
      if (id == 1 && previous == null) {
        if (error != null) throw new IOException(shortText(error.optString("message")));
        JSONObject caps = msg.getJSONObject("result").getJSONObject("capabilities");
        if (!"utf-16".equalsIgnoreCase(caps.optString("positionEncoding", "utf-16")))
          throw new IOException("Server does not support UTF-16");
        JSONObject sync = caps.optJSONObject("textDocumentSync");
        syncKind = sync == null ? caps.optInt("textDocumentSync", 1) : sync.optInt("change", 1);
        if (syncKind != 1 && syncKind != 2)
          throw new IOException("Server does not support document changes");
        send("initialized", new JSONObject(), 0);
        post(
            () -> {
              ui.removeCallbacks(startTimeout);
              ready = true;
              sync(null);
              note("LSP connected. Open Languages for results.");
            });
      } else if (id == queryId && id > 1) {
        String method = query;
        int version = queryVersion;
        post(
            () -> {
              if (id != pending) return;
              pending = 0;
              ui.removeCallbacks(requestTimeout);
              if (version != revision) return;
              if (error != null) note(shortText(error.optString("message", "Request failed")));
              else present(method, result);
            });
      }
    }

    public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

    public void onTextChanged(CharSequence s, int start, int before, int count) {}

    public void afterTextChanged(Editable e) {
      if (e != buffer) {
        dispose();
        return;
      }
      revision++;
      diagnostics = null;
      ui.removeCallbacks(change);
      if (ready) ui.postDelayed(change, 350);
    }

    void sync(String method) {
      if (client != this || editor.getText() != buffer || !ready) return;
      if (method != null && pending != 0) {
        note("Waiting for the previous request");
        return;
      }
      ui.removeCallbacks(change);
      int version = revision, cursor = editor.getSelectionEnd();
      String text = buffer.toString();
      int id = method == null ? 0 : nextId++;
      if (id != 0) {
        queryCursor = cursor;
        pending = id;
        ui.postDelayed(requestTimeout, 10000);
      }
      submit(
          () -> {
            if (closing) return;
            JSONObject doc = obj("uri", uri, "version", version);
            if (previous == null) {
              doc.put("languageId", language(name)).put("text", text);
              send("textDocument/didOpen", obj("textDocument", doc), 0);
            } else if (version != sent) {
              JSONObject edit = obj("text", text);
              // A replacement spanning the old document is also a valid incremental edit.
              if (syncKind == 2)
                edit.put(
                    "range",
                    obj(
                        "start",
                        position(previous, 0),
                        "end",
                        position(previous, previous.length())));
              send(
                  "textDocument/didChange",
                  obj("textDocument", doc, "contentChanges", new JSONArray().put(edit)),
                  0);
            }
            previous = text;
            sent = version;
            if (method != null) {
              query = method;
              queryId = id;
              queryVersion = version;
              send(
                  "textDocument/" + method,
                  obj("textDocument", obj("uri", uri), "position", position(text, cursor)),
                  id);
            }
          });
    }

    void menu() {
      String title =
          (port == 0 ? "Bundled" : "127.0.0.1:" + port) + " • " + (ready ? name : "Connecting…");
      AlertDialog.Builder b =
          new AlertDialog.Builder(activity)
              .setTitle(title)
              .setNegativeButton("Disconnect", (d, w) -> dispose());
      if (ready) {
        JSONArray snapshot = diagnostics;
        String count = snapshot == null ? "pending" : String.valueOf(snapshot.length());
        String diagnosticLabel = "Diagnostics (" + count + ")";
        b.setItems(
            port == 0
                ? new String[] {diagnosticLabel, "Hover", "Completions"}
                : new String[] {diagnosticLabel, "Hover", "Definition", "Completions"},
            (d, i) -> {
              if (i == 0) present("diagnostics", snapshot);
              else sync(i == 1 ? "hover" : port != 0 && i == 2 ? "definition" : "completion");
            });
      }
      display(b);
    }

    void present(String method, Object result) {
      if (result == null || result == JSONObject.NULL) {
        note("No " + method + " results");
        return;
      }
      if ("hover".equals(method) && result instanceof JSONObject) {
        Object contents = ((JSONObject) result).opt("contents");
        JSONArray parts =
            contents instanceof JSONArray ? (JSONArray) contents : new JSONArray().put(contents);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < Math.min(32, parts.length()); i++) {
          JSONObject part = parts.optJSONObject(i);
          text.append(shortText(part == null ? parts.optString(i) : part.optString("value")))
              .append('\n');
        }
        display(
            new AlertDialog.Builder(activity)
                .setTitle("Hover")
                .setMessage(text)
                .setPositiveButton("OK", null));
        return;
      }
      if ("completion".equals(method) && result instanceof JSONObject)
        result = ((JSONObject) result).optJSONArray("items");
      JSONArray rows =
          result instanceof JSONArray ? (JSONArray) result : new JSONArray().put(result);
      List<String> labels = new ArrayList<>();
      List<JSONObject> targets = new ArrayList<>();
      for (int i = 0; i < Math.min(rows.length(), 100); i++) {
        JSONObject row = rows.optJSONObject(i);
        if (row == null) continue;
        if ("completion".equals(method)) {
          labels.add(shortText(row.optString("label") + "  " + row.optString("detail")));
          targets.add(row);
          continue;
        }
        JSONObject range = row.optJSONObject("range");
        if (range == null) range = row.optJSONObject("targetSelectionRange");
        JSONObject p = range == null ? null : range.optJSONObject("start");
        if (p == null) continue;
        String path = row.optString("uri", row.optString("targetUri", uri));
        String label = row.has("message") ? row.optString("message") : path;
        labels.add(
            (p.optInt("line") + 1) + ":" + (p.optInt("character") + 1) + "  " + shortText(label));
        targets.add(path.equals(uri) ? p : null);
      }
      if (labels.isEmpty()) {
        note("No " + method + " results");
        return;
      }
      int version = revision;
      display(
          new AlertDialog.Builder(activity)
              .setTitle(method + (rows.length() > 100 ? " (first 100)" : ""))
              .setItems(
                  labels.toArray(new String[0]),
                  (d, i) -> {
                    JSONObject p = targets.get(i);
                    if (p == null
                        || client != this
                        || version != revision
                        || buffer != editor.getText()) return;
                    if ("completion".equals(method)) {
                      if (editor.getSelectionEnd() != queryCursor
                          || editor.getSelectionStart() != queryCursor) {
                        note("Cursor moved; request completions again");
                        return;
                      }
                      int[] range = completionRange(buffer, queryCursor, p);
                      if (range == null) {
                        note("Only plain single-range completions are supported");
                        return;
                      }
                      JSONObject edit = p.optJSONObject("textEdit");
                      String value =
                          edit == null
                              ? p.optString("insertText", p.optString("label"))
                              : edit.optString("newText");
                      if (value.isEmpty()
                          || value.length() > 8192
                          || buffer.length() + value.length() - (range[1] - range[0])
                              > Document.LIMIT) {
                        note("Invalid completion size");
                        return;
                      }
                      buffer.replace(range[0], range[1], value);
                      editor.setSelection(Math.min(buffer.length(), range[0] + value.length()));
                      return;
                    }
                    int at = offset(buffer, p.optInt("line", -1), p.optInt("character", -1));
                    if (at >= 0) {
                      editor.requestFocus();
                      editor.setSelection(at);
                    }
                  }));
    }
  }

  static int[] completionRange(CharSequence s, int cursor, JSONObject row) {
    if (cursor < 0
        || cursor > s.length()
        || row.optInt("insertTextFormat", 1) != 1
        || row.has("additionalTextEdits")
        || row.has("command")) return null;
    if (!row.has("textEdit")) {
      int start = cursor;
      while (start > 0 && Character.isJavaIdentifierPart(s.charAt(start - 1))) start--;
      return new int[] {start, cursor};
    }
    JSONObject edit = row.optJSONObject("textEdit");
    JSONObject range = edit == null ? null : edit.optJSONObject("range");
    if (range == null) return null;
    int[] loc = coordinates(s, cursor), result = new int[2];
    int i = 0;
    for (String key : new String[] {"start", "end"}) {
      JSONObject p = range.optJSONObject(key);
      if (p == null || p.optInt("line", -1) != loc[0]) return null;
      int column = p.optInt("character", -1), at = offset(s, loc[0], column);
      if (at < 0 || coordinates(s, at)[1] != column) return null;
      result[i++] = at;
    }
    return result[0] <= cursor && cursor <= result[1] ? result : null;
  }

  private static String shortText(String value) {
    return value.length() > 1024 ? value.substring(0, 1024) + "…" : value;
  }
}
