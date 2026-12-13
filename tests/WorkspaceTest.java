package dev.rscode.mobile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

public final class WorkspaceTest {
  private static void match(String input, String query, int limit, String... expected)
      throws IOException {
    List<String> hits = Workspace.matches(
        new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), query, limit);
    if (!hits.equals(Arrays.asList(expected))) throw new AssertionError(hits);
  }

  private static void reject(byte[] input) throws IOException {
    try {
      Workspace.matches(new ByteArrayInputStream(input), "a", 5);
      throw new AssertionError("Accepted invalid data");
    } catch (IOException expected) {
      // Oversize, binary and malformed input must not return partial matches.
    }
  }

  public static void main(String[] args) throws IOException {
    for (String name : new String[] {"", "  ", ".", "..", "a/b", "a\\b", "a\0b"})
      if (Workspace.validName(name)) throw new AssertionError(name);
    for (String name : new String[] {".gitignore", "file.rs", "中文 name"})
      if (!Workspace.validName(name)) throw new AssertionError(name);
    match("one\r\nββ\rβ\nend", "Β", 3, "2  ββ", "3  β");
    match(".*\n.*\n", ".*", 1, "1  .*");
    match("hello\nworld", "missing", 10);
    match("X".repeat(50) + "needle", "Needle", 1, "1  …" + "X".repeat(32) + "needle");
    reject(new byte[] {'a', 0});
    reject(new byte[] {'a', (byte) 0xff});
    reject(new byte[1024 * 1024 + 1]);
    Thread.currentThread().interrupt();
    try {
      match("line", "line", 1);
      throw new AssertionError("Cancellation ignored");
    } catch (InterruptedIOException expected) {
      Thread.interrupted();
    }
    System.out.println("Workspace: names, literal search, limits, invalid files and cancellation passed");
  }
}
