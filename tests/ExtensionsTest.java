package dev.rscode.mobile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.*;
import org.json.JSONException;

public class ExtensionsTest {
  static void require(boolean value) {
    if (!value) throw new AssertionError();
  }

  static void zip(File f, String... entries) throws IOException {
    try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(f))) {
      for (int i = 0; i < entries.length; i += 2) {
        out.putNextEntry(new ZipEntry(entries[i]));
        out.write(entries[i + 1].getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
      }
    }
  }

  interface Action {
    void run() throws Exception;
  }

  static void rejects(Action action) throws Exception {
    try {
      action.run();
      throw new AssertionError("Accepted invalid input");
    } catch (IOException | JSONException expected) {
    }
  }

  public static void main(String[] args) throws Exception {
    String root = "extension/package.json";
    String manifest =
        "{\"name\":\"demo\",\"publisher\":\"Sample\",\"main\":\"./ignored.js\",\"contributes\":{"
            + "\"themes\":[{\"path\":\"./colors.json\",\"label\":\"Midnight\"}],"
            + "\"snippets\":[{\"language\":\"rust\",\"path\":\"snips.json\"}]}}";
    String colors =
        "\ufeff{ /* colors */"
            + " \"colors\":{\"editor.background\":\"#123456cc\",\"editor.foreground\":\"#abc\",},}";
    String snippets =
        "{ // defaults\n"
            + "\"Function\":{\"body\":[\"fn ${1:foo}() {\",\"  $0\",\"} //"
            + " https://example.org\"],},}";
    File f = File.createTempFile("sample-", ".vsix");
    try {
      zip(
          f,
          root,
          manifest,
          "extension/colors.json",
          colors,
          "extension/snips.json",
          snippets,
          "extension/ignored.js",
          "throw Error()");
      Extensions.Pack p = Extensions.parse(f);
      require(p.id.equals("sample.demo") && p.themes.size() == 1 && p.snippets.size() == 1);
      require(p.themes.get(0).bg == 0xff123456 && p.themes.get(0).fg == 0xffaabbcc);
      require(p.snippets.get(0).text.equals("fn foo() {\n  \n} // https://example.org"));
      require(Extensions.expand("${1|first,last|} \\$2 $3").equals("first $2 "));
      Extensions.Catalog c = new Extensions.Catalog();
      c.packs.put(p.id, p);
      c.active = p.id;
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      c.write(bytes);
      Extensions.Catalog restored =
          Extensions.Catalog.read(new ByteArrayInputStream(bytes.toByteArray()));
      require(
          restored.active.equals(p.id)
              && restored.packs.get(p.id).snippets.get(0).text.equals(p.snippets.get(0).text));
      restored.remove(p.id);
      require(restored.active.isEmpty() && restored.packs.isEmpty());
      rejects(
          () ->
              Extensions.Catalog.read(
                  new ByteArrayInputStream(bytes.toByteArray(), 0, bytes.size() - 1)));
      zip(
          f,
          root,
          manifest,
          "extension/colors.json",
          colors,
          "extension/snips.json",
          snippets,
          "extension/../extra",
          "");
      rejects(() -> Extensions.parse(f));
      zip(
          f,
          root,
          manifest.replace("./colors.json", "../outside"),
          "outside",
          colors,
          "extension/snips.json",
          snippets);
      rejects(() -> Extensions.parse(f));
      zip(
          f,
          root,
          manifest,
          "extension/colors.json",
          colors,
          "extension/snips.json",
          snippets + " ".repeat(1048576));
      rejects(() -> Extensions.parse(f));
      zip(f, root, "{\"name\":\"only-js\",\"main\":\"./main.js\"}");
      rejects(() -> Extensions.parse(f));
      rejects(() -> Extensions.jsonc("{\"k\":" + "[".repeat(50) + "]".repeat(50) + "}"));
      rejects(() -> Extensions.jsonc("{}/*"));
      System.out.println(
          "Extensions: JSONC, theme, snippets, storage, traversal and size limits passed");
    } finally {
      f.delete();
    }
  }
}
