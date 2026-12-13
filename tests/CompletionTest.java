package dev.rscode.mobile;

import java.util.Arrays;
import org.json.*;

public final class CompletionTest {
  public static void main(String[] args) throws Exception {
    String text = "😀\nfoo.pr";
    if (!Arrays.equals(Languages.completionRange(text, 9, new JSONObject()), new int[] {7, 9}))
      throw new AssertionError();
    JSONObject row =
        new JSONObject(
            "{\"textEdit\":{\"range\":{\"start\":{\"line\":1,\"character\":4},\"end\":{\"line\":1,\"character\":6}}}}");
    if (!Arrays.equals(Languages.completionRange(text, 9, row), new int[] {7, 9}))
      throw new AssertionError();
    if (Languages.completionRange(text, 0, row) != null
        || Languages.completionRange(text, 9, row.put("command", "run")) != null)
      throw new AssertionError();
    System.out.println("LSP: completion range, prefix, cross-line and command rejection passed");
  }
}
