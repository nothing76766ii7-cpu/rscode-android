package dev.rscode.mobile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class LanguagesTest {
  private static void check(boolean ok) {
    if (!ok) throw new AssertionError();
  }

  private static void invalid(String frame) throws Exception {
    try {
      Languages.readFrame(new ByteArrayInputStream(frame.getBytes(StandardCharsets.UTF_8)));
      throw new AssertionError("Accepted malformed frame");
    } catch (IOException expected) {
    }
  }

  public static void main(String[] args) throws Exception {
    String text = "a😀\r\nβ\nx\ry";
    check(Arrays.equals(Languages.coordinates(text, 3), new int[] {0, 3}));
    check(Arrays.equals(Languages.coordinates(text, 4), new int[] {0, 3}));
    check(Arrays.equals(Languages.coordinates(text, 6), new int[] {1, 1}));
    check(Arrays.equals(Languages.coordinates(text, text.length()), new int[] {3, 1}));
    for (int i : new int[] {0, 1, 3, 5, 6, 7, 8, 9, 10}) {
      int[] p = Languages.coordinates(text, i);
      check(Languages.offset(text, p[0], p[1]) == i);
    }
    check(Languages.offset(text, 0, 2) == 1);
    check(Languages.offset(text, 1, 100) == 6);
    check(Languages.offset(text, 4, 0) == -1);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    Languages.frame(out, "\"😀\"");
    Languages.frame(out, "{}");
    check(out.toString("UTF-8").startsWith("Content-Length: 6\r\n\r\n"));
    InputStream in =
        new ByteArrayInputStream(out.toByteArray()) {
          public synchronized int read(byte[] b, int start, int count) {
            return super.read(b, start, Math.min(1, count));
          }
        };
    check(Languages.readFrame(in).equals("\"😀\""));
    check(Languages.readFrame(in).equals("{}"));
    check(in.read() == -1);
    invalid("Content-Length: 4\r\n\r\n{}");
    invalid("Content-Length: 2\r\ncontent-length: 2\r\n\r\n{}");
    invalid("Content-Length: 8388609\r\n\r\n");
    invalid("Content-Length: -1\r\n\r\n");
    invalid("X: " + "a".repeat(8192) + "\r\n\r\n");
    invalid("\r\n{}");
    System.out.println("Languages: UTF-16 and framing passed");
  }
}
