package dev.rscode.mobile;

import org.json.*;

/** Strict JSON grammar; Android's JSONTokener also accepts comments and unquoted keys. */
final class BundledJson extends BundledAnalysis {
  private int valueStart = -1;

  BundledJson(String text, int cursor) {
    super(text, cursor);
  }

  private char ch() {
    return i == text.length() ? 0 : text.charAt(i);
  }

  private boolean eat(char c) {
    if (ch() != c) return false;
    i++;
    return true;
  }

  private void spaces() {
    while (" \r\n\t".indexOf(ch()) >= 0) i++;
  }

  private boolean fail(String message) {
    error = message;
    errorAt = i;
    return false;
  }

  private void token(int start, String meaning) {
    if (start <= cursor && cursor <= i && help == null) help = meaning;
  }

  private void valueSpaces() {
    int before = i;
    spaces();
    if (before <= cursor) valueStart = Math.min(i, cursor);
  }

  @Override
  void scan() {
    if (!value(0)) return;
    spaces();
    if (i != text.length()) fail("Unexpected text after the JSON value");
  }

  private boolean value(int depth) {
    valueSpaces();
    int start = i;
    char c = ch();
    switch (c) {
      case '[':
      case '{':
        if (depth >= 256) return fail("Analysis limit: more than 256 nested containers");
        return container(depth + 1, c == '{');
      case '"':
        return string(false);
      case 't':
      case 'f':
      case 'n':
        String literal = c == 't' ? "true" : c == 'f' ? "false" : "null";
        for (int j = 0; j < literal.length(); j++)
          if (!eat(literal.charAt(j))) return fail("Expected " + literal);
        token(start, c == 'n' ? "JSON null — absence of a value" : "JSON boolean — " + literal);
        return true;
      default:
        if (!eat('-') && !digit()) return fail("Expected a JSON value");
        if (eat('0')) {
          if (digit()) return fail("Leading zero in JSON number");
        } else if (!digits()) return false;
        if (eat('.') && !digits()) return false;
        if (eat('e') || eat('E')) {
          if (!eat('+')) eat('-');
          if (!digits()) return false;
        }
        token(start, "JSON number — decimal, optionally with fraction and exponent");
        return true;
    }
  }

  private boolean digit() {
    return ch() >= '0' && ch() <= '9';
  }

  private boolean digits() {
    if (!digit()) return fail("Expected a digit");
    while (digit()) i++;
    return true;
  }

  private boolean container(int depth, boolean object) {
    char end = object ? '}' : ']';
    String description = object ? "JSON object — named members" : "JSON array — ordered values";
    if (cursor == i) help = description;
    i++;
    if (object) spaces();
    else valueSpaces();
    if (ch() != end) {
      do {
        if (object) {
          spaces();
          if (!string(true)) return false;
          spaces();
          if (!eat(':')) return fail("Expected ':' after object key");
        }
        if (!value(depth)) return false;
        spaces();
      } while (eat(','));
    }
    if (!eat(end)) return fail("Expected ',' or '" + end + "'");
    token(i - 1, description);
    return true;
  }

  private boolean string(boolean key) {
    int start = i;
    if (!eat('"')) return fail("Expected a double-quoted object key");
    while (i < text.length()) {
      if (eat('"')) {
        token(
            start,
            key
                ? "JSON object key — names the following value"
                : "JSON string — double-quoted text");
        return true;
      }
      if (ch() < 32) return fail("Unescaped control character in string");
      if (!eat('\\')) {
        i++;
      } else if (eat('u')) {
        for (int j = 0; j < 4; j++) {
          if (ch() > 127 || Character.digit(ch(), 16) < 0)
            return fail("Expected four hexadecimal digits after \\u");
          i++;
        }
      } else if ("\"\\/bfnrt".indexOf(ch()) < 0) return fail("Invalid JSON escape");
      else i++;
    }
    return fail("Unterminated JSON string");
  }

  @Override
  JSONArray completions() throws JSONException {
    scan();
    if (valueStart < 0 || cursor - valueStart > 5) return new JSONArray();
    int end = cursor;
    while (end < text.length() && Character.isLetter(text.charAt(end))) end++;
    if (end - valueStart > 5) return new JSONArray();
    return suggest(valueStart, end, "JSON literal", "true", "false", "null");
  }
}
