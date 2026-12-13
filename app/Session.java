package dev.rscode.mobile;

import static dev.rscode.mobile.Document.UTF8;

import java.io.*;
import java.util.*;

final class Session {
  static final int MAX = 8;
  final ArrayList<Tab> tabs = new ArrayList<>();
  int index;

  static final class Tab {
    String uri = "", name = "Untitled", value = "";
    Document base = new Document("", false, "\n");
    int caret, scroll, indent = 4;

    boolean dirty() {
      return !value.equals(base.text);
    }
  }

  Tab active() {
    return tabs.get(index);
  }

  void add(Tab t) {
    if (tabs.size() >= MAX) throw new IllegalStateException("Close a tab first");
    index = tabs.size();
    tabs.add(t);
  }

  void close() {
    tabs.remove(index);
    if (tabs.isEmpty()) add(new Tab());
    index = Math.min(index, tabs.size() - 1);
  }

  private static void put(DataOutputStream out, String s) throws IOException {
    byte[] b = s.getBytes(UTF8);
    if (b.length > Document.LIMIT * 3) throw new IOException("Draft too large");
    out.writeInt(b.length);
    out.write(b);
  }

  private static String get(DataInputStream in) throws IOException {
    int n = in.readInt();
    if (n < 0 || n > Document.LIMIT * 3) throw new IOException("Bad draft length");
    byte[] b = new byte[n];
    in.readFully(b);
    return new String(b, UTF8);
  }

  void save(OutputStream stream) throws IOException {
    DataOutputStream out = new DataOutputStream(new BufferedOutputStream(stream));
    out.writeInt(0x52534301);
    out.writeInt(tabs.size());
    out.writeInt(index);
    for (Tab t : tabs) {
      put(out, t.uri);
      put(out, t.name);
      put(out, t.base.text);
      put(out, t.value);
      put(out, t.base.eol);
      out.writeBoolean(t.base.bom);
      out.writeInt(t.caret);
      out.writeInt(t.scroll);
      out.writeInt(t.indent);
    }
    out.flush();
  }

  static Session load(InputStream stream) throws IOException {
    DataInputStream in = new DataInputStream(new BufferedInputStream(stream));
    if (in.readInt() != 0x52534301) throw new IOException("Invalid draft format");
    Session s = new Session();
    int size = in.readInt(), idx = in.readInt();
    if (size < 1 || size > MAX || idx < 0 || idx >= size)
      throw new IOException("Invalid tab index");
    for (int i = 0; i < size; i++) {
      Tab t = new Tab();
      t.uri = get(in);
      t.name = get(in);
      String base = get(in);
      t.value = get(in);
      String eol = get(in);
      if (!Arrays.asList("\n", "\r", "\r\n").contains(eol)) throw new IOException("Bad EOL");
      t.base = new Document(base, in.readBoolean(), eol);
      t.caret = in.readInt();
      t.scroll = in.readInt();
      t.indent = in.readInt();
      if (t.caret < 0 || t.caret > t.value.length() || t.indent < -1 || t.indent > 8)
        throw new IOException("Bad cursor");
      s.add(t);
    }
    s.index = idx;
    return s;
  }
}
