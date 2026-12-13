package dev.rscode.mobile;

import java.io.*;
import java.util.Arrays;

public class DocumentTest {
  static void reject(byte[] data) throws Exception {
    try {
      Document.read(new ByteArrayInputStream(data));
      throw new AssertionError();
    } catch (IOException expected) {
    }
  }

  public static void main(String[] args) throws Exception {
    for (String s : new String[] {"", "😀\nβ", "\ufefffn main() {}\r\n", "a\rb", "\n\n"}) {
      byte[] data = s.getBytes(Document.UTF8);
      Document d = Document.read(new ByteArrayInputStream(data));
      if (!Arrays.equals(data, d.encode(d.text))) throw new AssertionError();
    }
    reject(new byte[] {0});
    reject(new byte[] {(byte) 255});
    reject(new byte[Document.LIMIT + 1]);
    reject("a\r\nb\n".getBytes());
    System.out.println("Document: 5 round trips, 4 rejection cases passed");
  }
}
