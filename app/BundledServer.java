package dev.rscode.mobile;

import static dev.rscode.mobile.Languages.obj;

import java.io.*;
import org.json.*;

/** One private, full-sync LSP session. URIs are opaque identifiers, never paths to open. */
final class BundledServer implements Closeable {
  private final PipedInputStream requests = new PipedInputStream(32768);
  final PipedInputStream input = new PipedInputStream(32768);
  final PipedOutputStream output = new PipedOutputStream(requests);
  private final PipedOutputStream replies = new PipedOutputStream(input);
  private final Thread thread;
  private final String language;
  private String uri, text;
  private int version;
  private boolean shutdown;

  BundledServer(String language) throws IOException {
    if (!language.equals("json") && !language.equals("css")) throw new IllegalArgumentException();
    this.language = language;
    thread = new Thread(this::serve, "Bundled " + language + " LSP");
    thread.start();
  }

  @Override
  public void close() {
    thread.interrupt();
    for (Closeable c : new Closeable[] {output, replies, requests, input}) {
      try {
        c.close();
      } catch (IOException ignored) {
      }
    }
  }

  private void send(JSONObject message) throws IOException, JSONException {
    Languages.frame(replies, message.put("jsonrpc", "2.0").toString());
  }

  private void serve() {
    try (InputStream in = new BufferedInputStream(requests);
        OutputStream out = replies) {
      while (!Thread.currentThread().isInterrupted()) {
        JSONObject message = new JSONObject(Languages.readFrame(in));
        String method = message.getString("method");
        if ("exit".equals(method)) return;
        Object id = message.opt("id");
        JSONObject params = message.optJSONObject("params");
        if (id == null) {
          if (!shutdown) notifyDocument(method, params);
        } else {
          JSONObject response = obj("id", id);
          try {
            Object result = request(method, params);
            if (result == null)
              response.put("error", obj("code", -32601, "message", "Unsupported method"));
            else response.put("result", result);
          } catch (JSONException e) {
            response.put("error", obj("code", -32602, "message", "Invalid request parameters"));
          }
          send(response);
        }
      }
    } catch (IOException | JSONException ignored) {
      // Closing the reply pipe also surfaces unexpected termination to the client reader.
    }
  }

  private BundledAnalysis analysis(int cursor) {
    return language.equals("json") ? new BundledJson(text, cursor) : new BundledCss(text, cursor);
  }

  private void notifyDocument(String method, JSONObject params) throws JSONException, IOException {
    if (params == null || !params.has("textDocument")) return;
    JSONObject doc = params.getJSONObject("textDocument");
    String target = doc.getString("uri");
    switch (method) {
      case "textDocument/didOpen":
        if (uri != null || !language.equals(doc.optString("languageId"))) return;
        uri = target;
        text = doc.getString("text");
        break;
      case "textDocument/didChange":
        if (!target.equals(uri) || doc.getInt("version") <= version) return;
        JSONArray edits = params.getJSONArray("contentChanges");
        text = edits.getJSONObject(edits.length() - 1).getString("text");
        break;
      case "textDocument/didClose":
        if (target.equals(uri)) uri = text = null;
        return;
      default:
        return;
    }
    version = doc.getInt("version");
    send(
        obj(
            "method",
            "textDocument/publishDiagnostics",
            "params",
            obj("uri", uri, "version", version, "diagnostics", analysis(-1).diagnostics())));
  }

  private Object request(String method, JSONObject params) throws JSONException {
    if (shutdown) return null;
    switch (method) {
      case "initialize":
        return obj(
            "capabilities",
            obj(
                "positionEncoding",
                "utf-16",
                "textDocumentSync",
                obj("openClose", true, "change", 1),
                "hoverProvider",
                true,
                "completionProvider",
                new JSONObject()));
      case "shutdown":
        shutdown = true;
        uri = text = null;
        return JSONObject.NULL;
      case "textDocument/hover":
      case "textDocument/completion":
        if (uri == null
            || params == null
            || !uri.equals(params.getJSONObject("textDocument").getString("uri")))
          throw new JSONException("Unknown document");
        JSONObject p = params.getJSONObject("position");
        int cursor = Languages.offset(text, p.getInt("line"), p.getInt("character"));
        if (cursor < 0) throw new JSONException("Invalid position");
        BundledAnalysis a = analysis(cursor);
        return method.endsWith("/hover") ? a.hover() : a.completions();
      default:
        return null;
    }
  }
}
