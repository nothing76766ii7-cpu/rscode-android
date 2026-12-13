package dev.rscode.mobile;

import static dev.rscode.mobile.Languages.obj;

import java.util.Arrays;
import java.util.concurrent.*;
import org.json.*;

public final class BundledServerTest {
  private static void send(BundledServer server, String method, JSONObject params, int id)
      throws Exception {
    JSONObject rpc = obj("jsonrpc", "2.0", "method", method, "params", params);
    if (id != 0) rpc.put("id", id);
    Languages.frame(server.output, rpc.toString());
  }

  private static JSONObject read(BundledServer server) throws Exception {
    JSONObject rpc = new JSONObject(Languages.readFrame(server.input));
    assert rpc.getString("jsonrpc").equals("2.0");
    return rpc;
  }

  private static void session(String language, String partial, String replacement, String hover)
      throws Exception {
    int cursor = partial.indexOf('|');
    partial = partial.replace("|", "");
    ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    try (BundledServer server = new BundledServer(language)) {
      timer.schedule(server::close, 10, TimeUnit.SECONDS);
      send(server, "initialize", obj(), 1);
      JSONObject caps = read(server).getJSONObject("result").getJSONObject("capabilities");
      assert caps.getString("positionEncoding").equals("utf-16");
      assert caps.getJSONObject("textDocumentSync").getInt("change") == 1;
      assert !caps.has("definitionProvider");
      send(server, "initialized", obj(), 0);
      String uri = "file:///test." + language;
      send(
          server,
          "textDocument/didOpen",
          obj(
              "textDocument",
              obj("uri", uri, "version", 1, "languageId", language, "text", partial)),
          0);
      JSONObject publish = read(server);
      assert publish.getString("method").equals("textDocument/publishDiagnostics");
      JSONObject p = publish.getJSONObject("params");
      assert p.getString("uri").equals(uri) && p.getInt("version") == 1;
      assert p.getJSONArray("diagnostics").length() == 1;
      JSONObject doc = obj("uri", uri);
      JSONObject query = obj("textDocument", doc, "position", Languages.position(partial, cursor));
      send(server, "textDocument/completion", query, 2);
      JSONObject response = read(server);
      assert response.getInt("id") == 2;
      JSONObject item = response.getJSONArray("result").getJSONObject(0);
      assert item.getString("label").equals(replacement);
      int[] range = Languages.completionRange(partial, cursor, item);
      assert Arrays.equals(range, new int[] {cursor - (language.equals("json") ? 2 : 7), cursor});
      String fixed =
          partial.substring(0, range[0])
              + item.getJSONObject("textEdit").getString("newText")
              + (language.equals("css") ? ": 4px" : "")
              + partial.substring(cursor);
      send(
          server,
          "textDocument/didChange",
          obj(
              "textDocument",
              obj("uri", uri, "version", 3),
              "contentChanges",
              new JSONArray().put(obj("text", fixed))),
          0);
      p = read(server).getJSONObject("params");
      assert p.getInt("version") == 3 && p.getJSONArray("diagnostics").length() == 0 : p;
      send(server, "textDocument/hover", query, 3);
      assert read(server)
          .getJSONObject("result")
          .getJSONObject("contents")
          .getString("value")
          .contains(hover);
      send(server, "textDocument/definition", query, 4);
      assert read(server).getJSONObject("error").getInt("code") == -32601;
      send(server, "textDocument/didClose", obj("textDocument", doc), 0);
      send(server, "shutdown", obj(), -1);
      assert read(server).getInt("id") == -1;
      send(server, "exit", obj(), 0);
      assert server.input.read() == -1;
    } finally {
      timer.shutdownNow();
    }
  }

  public static void main(String[] args) throws Exception {
    assert new BundledJson("[  ]", 2).completions().length() == 3;
    assert new BundledJson("[true]", 5).hover().toString().contains("boolean");
    for (String bad :
        new String[] {
          "",
          "01",
          "-.5",
          "1.",
          "1e-",
          "[1,]",
          "{a:3}",
          "{\"a\" 0}",
          "\"\\x\"",
          "\"a\nb\"",
          "\"\\u1\"",
          "true false",
          "//x\n1",
          "[ ".repeat(5000)
        }) assert new BundledJson(bad, -1).diagnostics().length() == 1 : bad;
    for (String good :
        new String[] {
          "null",
          "false",
          "1e+5",
          "-0.123E-10",
          "\"\\uAb09\"",
          "{\"a\": [null, true, {}, [], \"\\\"\\\\\"]}",
          "\"" + "z".repeat(70000) + "\""
        }) assert new BundledJson(good, -1).diagnostics().length() == 0 : good;
    JSONObject start =
        new BundledJson("[\r\n\"😀\",?]", -1)
            .diagnostics()
            .getJSONObject(0)
            .getJSONObject("range")
            .getJSONObject("start");
    assert start.getInt("line") == 1 && start.getInt("character") == 5;
    assert new BundledJson("{\"tr\":1}", 4).completions().length() == 0;
    for (String bad :
        new String[] {
          "a{color red}", "a{color:;}", "a{", "a{width:calc(3px;}", "/*", "a{content:'x}"
        }) assert new BundledCss(bad, -1).diagnostics().length() == 1 : bad;
    assert new BundledCss(
                "@media print { a:hover {content:'}'; /* ] */ width: calc(2px + 1%); --x: ;} }", -1)
            .diagnostics()
            .length()
        == 0;
    assert new BundledCss("a{display: fl", 13)
        .completions()
        .getJSONObject(0)
        .getString("label")
        .equals("flex");
    assert new BundledCss("a{/* col */}", 8).completions().length() == 0;
    session("json", "{\r\n\"😀\": tr|}", "true", "boolean");
    session("css", "a {\r\n/*😀*/ border-|; }", "border-radius", "rounding");
    System.out.println(
        "Bundled JSON and CSS: private LSP sessions, diagnostics, hover and edits passed");
  }
}
