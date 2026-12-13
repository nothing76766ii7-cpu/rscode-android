package dev.rscode.mobile;

import java.io.*;

public class SessionTest {
  public static void main(String[] args) throws Exception {
    Session s = new Session();
    s.add(new Session.Tab());
    s.active().value = "😀".repeat(40000);
    s.active().caret = 80000;
    s.add(new Session.Tab());
    s.index = 0;
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    s.save(bytes);
    Session t = Session.load(new ByteArrayInputStream(bytes.toByteArray()));
    if (!t.active().dirty()
        || t.active().caret != 80000
        || !t.active().value.equals(s.active().value)
        || t.tabs.size() != 2) throw new AssertionError();
    t.close();
    t.close();
    if (t.tabs.size() != 1 || t.active().dirty()) throw new AssertionError();
    byte[] bad = bytes.toByteArray();
    bad[12] = (byte) 255;
    try {
      Session.load(new ByteArrayInputStream(bad));
      throw new AssertionError();
    } catch (IOException expected) {
    }
    System.out.println("Session: large Unicode draft, tab close, corruption checks passed");
  }
}
