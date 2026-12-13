package dev.rscode.mobile;

import java.nio.charset.StandardCharsets;

public final class TerminalTest {
  private static void expect(boolean value) {
    if (!value) throw new AssertionError();
  }

  private static void write(TerminalBuffer b, String s) {
    byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
    b.accept(bytes, bytes.length);
  }

  public static void main(String[] args) {
    TerminalBuffer a = new TerminalBuffer();
    TerminalBuffer b = new TerminalBuffer();
    for (byte x : "😀\r\n\033[33mhello\033[0m\033]52;hidden\007".getBytes(StandardCharsets.UTF_8)) {
      a.accept(new byte[] {x}, 1);
    }
    expect("😀\nhello".equals(a.snapshot(false)));
    expect(a.snapshot(false) == null);
    write(a, "\rabc\033[K\bD");
    expect("😀\nabD".equals(a.snapshot(false)));
    for (int i = 0; i < 10; ++i) write(b, "z".repeat(8192));
    expect(b.snapshot(false).length() == TerminalBuffer.LIMIT);
    b.finish("exit 0");
    expect(b.snapshot(false).length() == TerminalBuffer.LIMIT);
    b.clear();
    expect(b.snapshot(false).isEmpty());
    a.accept(new byte[] {(byte) 0xe2}, 1);
    a.finish("exit 7");
    expect(a.snapshot(false).endsWith("\ufffd\n[exit 7]\n"));
    System.out.println(
        "Terminal: UTF-8 chunks, ANSI, cursor editing, tab isolation, scrollback and exit passed");
  }
}
