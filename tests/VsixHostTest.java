package dev.rscode.mobile;

import static dev.rscode.mobile.ExtensionsTest.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

public final class VsixHostTest {
  private static final String MANIFEST =
      "{\"name\":\"hello\",\"publisher\":\"Sample\",\"main\":\"./dist/main.js\",\"contributes\":{\"commands\":[{\"command\":\"sample.hello\",\"title\":\"Say"
          + " hello\"}]}}";
  private static final String SOURCE =
      "'use strict';\n"
          + "const vscode = require('vscode');\n"
          + "exports.activate = async function(context) {\n"
          + "  await Promise.resolve();\n"
          + "  context.subscriptions.push(vscode.commands.registerCommand('other', () => {throw"
          + " Error()}));\n"
          + "  context.subscriptions.push(vscode.commands.registerCommand('sample.hello', async"
          + " function(){\n"
          + "    await Promise.resolve();\n"
          + "    if (arguments.length || vscode.workspace || vscode.window.activeTextEditor) throw"
          + " Error();\n"
          + "    await vscode.window.showInformationMessage('Hello \"world\" </script>!');\n"
          + "  }));\n"
          + "};\n"
          + "// \u2028 // \u2029";

  public static void main(String[] args) throws Exception {
    File f = File.createTempFile("host-", ".vsix");
    String root = "extension/package.json", main = "extension/dist/main.js";
    try {
      zip(f, root, MANIFEST, main, SOURCE + " ".repeat(70000));
      Extensions.Pack p = Extensions.parse(f);
      Extensions.Catalog catalog = new Extensions.Catalog();
      catalog.packs.put(p.id, p);
      ByteArrayOutputStream store = new ByteArrayOutputStream();
      catalog.write(store);
      byte[] bytes = store.toByteArray();
      Extensions.Pack restored =
          Extensions.Catalog.read(new ByteArrayInputStream(bytes)).packs.get("sample.hello");
      require(restored.commands.size() == 1 && restored.commands.get(0).title.equals("Say hello"));
      require(restored.script.equals(SOURCE + " ".repeat(70000)));
      rejects(() -> Extensions.Catalog.read(new ByteArrayInputStream(bytes, 0, bytes.length - 1)));
      zip(f, root, MANIFEST.replace("./dist/main.js", "../dist/main.js"), main, SOURCE);
      rejects(() -> Extensions.parse(f));
      zip(f, root, MANIFEST.replace("sample.hello", "bad\\ncommand"), main, SOURCE);
      rejects(() -> Extensions.parse(f));
      zip(f, root, MANIFEST, main, "x".repeat(262145));
      rejects(() -> Extensions.parse(f));
      zip(
          f,
          root,
          MANIFEST.replace("\"commands\"", "\"themes\":[{\"path\":\"t.json\"}],\"commands\""),
          "extension/t.json",
          "{\"colors\":{\"editor.background\":\"#abc\"}}");
      Extensions.Pack fallback = Extensions.parse(f);
      require(fallback.themes.size() == 1 && fallback.commands.isEmpty());
      Extensions.Catalog old = new Extensions.Catalog();
      old.packs.put(fallback.id, fallback);
      store.reset();
      old.write(store);
      byte[] legacy = store.toByteArray();
      legacy[3] = 1;
      require(
          Extensions.Catalog.read(new ByteArrayInputStream(legacy, 0, legacy.length - 4))
                  .packs
                  .get(fallback.id)
                  .themes
                  .size()
              == 1);
      require(VsixHost.decode(JSONObject.quote("ok:hello\u202e\nworld")).endsWith("hello  world"));
      require(
          VsixHost.decode(JSONObject.quote("ok:" + "z".repeat(1028))).startsWith("Command failed"));
      require(VsixHost.decode("{} ").startsWith("Command failed"));
      System.out.println("VSIX: command import, storage migration, bounds and fallback passed");
      node(restored);
    } finally {
      f.delete();
    }
  }

  // Supply browser Worker plumbing only; run the packaged wrapper and CommonJS loader unchanged.
  private static void node(Extensions.Pack pack) throws Exception {
    String wrapper = Files.readString(Paths.get("res/raw/vsix_host.js"));
    StringBuilder js =
        new StringBuilder(
            "const assert=require('node:assert/strict');global.window=global;\n"
                + "global.Blob=class {constructor(parts){this.src=parts.join('')}};\n"
                + "URL.createObjectURL=b=>b.src;URL.revokeObjectURL=()=>{};\n"
                + "global.Worker=class extends require('node:worker_threads').Worker"
                + " {constructor(src){\n"
                + "super(`const"
                + " {parentPort:p}=require('node:worker_threads');global.self=global;self.postMessage=m=>p.postMessage(m);p.on('message',data=>self.onmessage({data}));`+src,{eval:true});\n"
                + "this.on('message',data=>this.onmessage({data}));this.on('error',e=>this.onerror(e));}};\n"
                + "const check=async expected=>{while(!window.readVsixResult())await new"
                + " Promise(r=>setTimeout(r,10));assert.equal(window.readVsixResult(),expected)};\n"
                + "(async()=>{\n");
    String id = pack.commands.get(0).id;
    String[][] cases = {
      {pack.script, id, "ok:Hello \"world\" </script>!"},
      {SOURCE, "missing", "error"},
      {"require('fs');" + SOURCE, id, "error"},
      {"self.postMessage({action:'open'});", id, "error"},
      {"self.postMessage('ok:'+'x'.repeat(2000));", id, "error"},
      {
        SOURCE.replace("'Hello \"world\" </script>!'", "'x'.repeat(400)"),
        id,
        "ok:" + "x".repeat(256)
      },
      {"while(true){}", id, "timeout"}
    };
    for (String[] test : cases) {
      js.append(VsixHost.invocation(wrapper, test[0], test[1]));
      js.append("\nawait check(").append(JSONObject.quote(test[2])).append(");\n");
    }
    js.append(
        "console.log('VSIX Node: activation, dispatch, isolation API, bounds and timeout"
            + " passed')})().catch(e=>{console.error(e);process.exit(1)});");
    Process process;
    try {
      process =
          new ProcessBuilder("node", "-")
              .redirectOutput(ProcessBuilder.Redirect.INHERIT)
              .redirectError(ProcessBuilder.Redirect.INHERIT)
              .start();
    } catch (IOException unavailable) {
      System.out.println("VSIX Node tests skipped: " + unavailable.getMessage());
      return;
    }
    try {
      try (OutputStream stdin = process.getOutputStream()) {
        stdin.write(js.toString().getBytes(StandardCharsets.UTF_8));
      }
      require(process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0);
    } finally {
      process.destroyForcibly();
    }
  }
}
