package dev.rscode.mobile;

import static dev.rscode.mobile.Languages.obj;
import static dev.rscode.mobile.Languages.position;

import org.json.*;

abstract class BundledAnalysis {
  final String text;
  final int cursor;
  int i;
  String help;
  int errorAt;
  String error;

  BundledAnalysis(String text, int cursor) {
    this.text = text;
    this.cursor = cursor;
  }

  abstract void scan();

  abstract JSONArray completions() throws JSONException;

  final JSONObject range(int start, int end) throws JSONException {
    return obj("start", position(text, start), "end", position(text, end));
  }

  final JSONArray diagnostics() throws JSONException {
    scan();
    JSONArray items = new JSONArray();
    if (error != null) {
      int end = errorAt == text.length() ? errorAt : text.offsetByCodePoints(errorAt, 1);
      items.put(
          obj("range", range(errorAt, end), "severity", 1, "source", "RSCode", "message", error));
    }
    return items;
  }

  final Object hover() throws JSONException {
    scan();
    return help == null
        ? JSONObject.NULL
        : obj("contents", obj("kind", "plaintext", "value", help));
  }

  final JSONArray suggest(int start, int end, String detail, String... words) throws JSONException {
    JSONArray items = new JSONArray();
    JSONObject editRange = range(start, end);
    for (String word : words) {
      if (word.regionMatches(this instanceof BundledCss, 0, text, start, cursor - start))
        items.put(
            obj(
                "label",
                word,
                "detail",
                detail,
                "textEdit",
                obj("range", editRange, "newText", word)));
    }
    return items;
  }
}
