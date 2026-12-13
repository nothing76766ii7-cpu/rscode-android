package dev.rscode.mobile;

import java.util.*;
import org.json.*;

/** Structural checks, not a complete CSS grammar. Unknown properties are allowed. */
final class BundledCss extends BundledAnalysis {
  private static final Map<String, String> PROPERTIES = new LinkedHashMap<>();

  static {
    PROPERTIES.put("color", "Foreground text color");
    PROPERTIES.put("background", "Background layers and color shorthand");
    PROPERTIES.put("background-color", "Color behind the background images");
    PROPERTIES.put("display", "Element box and child layout mode");
    PROPERTIES.put("position", "Positioning scheme for the box");
    PROPERTIES.put("width", "Preferred box width");
    PROPERTIES.put("height", "Preferred box height");
    PROPERTIES.put("max-width", "Upper bound on box width");
    PROPERTIES.put("margin", "Outer spacing shorthand");
    PROPERTIES.put("padding", "Inner spacing shorthand");
    PROPERTIES.put("border", "Border width, style and color");
    PROPERTIES.put("border-radius", "Corner rounding");
    PROPERTIES.put("font-size", "Size of the font");
    PROPERTIES.put("font-weight", "Weight of the typeface");
    PROPERTIES.put("font-family", "Preferred and fallback typefaces");
    PROPERTIES.put("text-align", "Alignment of inline content");
    PROPERTIES.put("line-height", "Height used for line boxes");
    PROPERTIES.put("align-items", "Default alignment of items on the cross axis or block axis");
    PROPERTIES.put("justify-content", "Distribution of space along the main or inline axis");
    PROPERTIES.put("gap", "Spacing between rows and columns");
    PROPERTIES.put("overflow", "Handling of content outside the padding box");
    PROPERTIES.put("opacity", "Opacity of the element and its contents");
    PROPERTIES.put("transform", "Coordinate transformations applied to the element");
  }

  private final char[] stack = new char[512];
  private int depth;
  private int name = -1, colon = -1;
  private boolean value, completing;

  BundledCss(String text, int cursor) {
    super(text, cursor);
  }

  private static boolean ident(char c) {
    return c == '-' || c == '_' || Character.isLetterOrDigit(c) || c >= 128;
  }

  private String word(int at) {
    int end = at;
    while (end < text.length() && ident(text.charAt(end))) end++;
    return end - at > 64 ? "" : text.substring(at, end).toLowerCase(Locale.ROOT);
  }

  private void fail(String message) {
    errorAt = i;
    error = message;
  }

  private boolean block() {
    return depth > 0 && stack[depth - 1] == '}';
  }

  private void reset() {
    name = colon = -1;
    value = false;
  }

  private void declaration() {
    if (name < 0 || !ident(text.charAt(name)) || text.startsWith("--", name)) return;
    if (colon < 0) fail("Expected ':' after CSS property");
    else if (!value) fail("Expected a CSS property value");
  }

  private void quoted(char quote) {
    i++;
    while (i < text.length()) {
      char c = text.charAt(i);
      if (c == quote) return;
      if (c == '\n' || c == '\r' || c == '\f') {
        fail("Unescaped line break in CSS string");
        return;
      }
      if (c == '\\' && ++i < text.length() && text.startsWith("\r\n", i)) i++;
      i++;
    }
    i = text.length();
    fail("Unterminated CSS string");
  }

  @Override
  void scan() {
    int limit = completing ? cursor : text.length();
    for (; i < limit && error == null; i++) {
      char c = text.charAt(i);
      if (Character.isWhitespace(c)) continue;
      if (c == '/' && text.startsWith("/*", i)) {
        int end = text.indexOf("*/", i + 2);
        if (end == -1) {
          fail("Unterminated CSS comment");
          return;
        }
        i = end + 1;
        continue;
      }
      if (block() && (c == ';' || c == '}')) {
        declaration();
        if (error != null) return;
        reset();
      } else if (block()) {
        if (name == -1) name = i;
        if (colon != -1) value = true;
        else if (c == ':') colon = i;
      }
      if (c == '"' || c == '\'') quoted(c);
      else if (c == '\\') {
        if (i + 1 == text.length()) fail("Unfinished CSS escape");
        else i++;
      } else if (c == '{' || c == '(' || c == '[') {
        if (depth == stack.length) {
          fail("CSS nesting exceeds analysis limit");
          return;
        }
        if (c == '{') reset();
        stack[depth++] = c == '{' ? '}' : c == '(' ? ')' : ']';
      } else if (c == '}' || c == ')' || c == ']') {
        if (depth == 0 || stack[depth - 1] != c) {
          fail(
              "Unexpected '"
                  + c
                  + "'"
                  + (depth == 0 ? "" : "; expected '" + stack[depth - 1] + "'"));
          return;
        }
        depth--;
        if (c == '}') reset();
      } else if (name == i && ident(c) && cursor >= i && cursor - i <= 64) {
        String property = word(i);
        if (cursor <= i + property.length() && PROPERTIES.containsKey(property))
          help = property + " — " + PROPERTIES.get(property);
      }
    }
    if (!completing && error == null && depth > 0) fail("Expected '" + stack[depth - 1] + "'");
  }

  @Override
  JSONArray completions() throws JSONException {
    completing = true;
    scan();
    if (error != null || i != cursor || !block()) return new JSONArray();
    int start = cursor, end = cursor;
    while (start > 0 && ident(text.charAt(start - 1))) start--;
    while (end < text.length() && ident(text.charAt(end))) end++;
    if (colon < 0) {
      if (name >= 0 && name != start) return new JSONArray();
      return suggest(start, end, "CSS property", PROPERTIES.keySet().toArray(new String[0]));
    }
    String property = word(name);
    switch (property) {
      case "display":
        return suggest(
            start,
            end,
            property,
            "block",
            "inline",
            "inline-block",
            "flex",
            "grid",
            "none",
            "contents");
      case "position":
        return suggest(start, end, property, "static", "relative", "absolute", "fixed", "sticky");
      case "color":
      case "background-color":
        return suggest(
            start,
            end,
            property,
            "black",
            "white",
            "red",
            "blue",
            "green",
            "transparent",
            "currentColor");
      default:
        return suggest(start, end, "CSS-wide", "inherit", "initial", "unset", "revert");
    }
  }
}
