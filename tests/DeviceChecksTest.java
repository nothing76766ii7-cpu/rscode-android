package dev.rscode.mobile;

public final class DeviceChecksTest {
  public static void main(String[] args) {
    Session a = new Session(), b = new Session();
    a.add(new Session.Tab());
    b.add(new Session.Tab());
    if (!DeviceChecks.same(a, b)) throw new AssertionError();
    a.active().value = "😀";
    if (DeviceChecks.same(a, b)) throw new AssertionError();
    b.active().value = "😀";
    a.active().caret = 2;
    if (DeviceChecks.same(a, b)) throw new AssertionError();
    b.active().caret = 2;
    if (!DeviceChecks.same(a, b)) throw new AssertionError();
    b.add(new Session.Tab());
    if (DeviceChecks.same(a, b)) throw new AssertionError();
    System.out.println("Recreation comparator: changed documents, cursor and tab counts passed");
  }
}
