package dev.rscode.mobile;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.regex.*;

final class Workbench {
  static native float zoom(int level);

  final Main host;
  final LinearLayout body, rail;
  final Overview overview;
  final TextView side;
  final LinkedHashMap<String, Runnable> actions = new LinkedHashMap<>();
  final SharedPreferences prefs;
  Session.Tab pinned;

  Workbench(Main h) {
    host = h;
    prefs = h.getSharedPreferences("workbench", 0);
    body = new LinearLayout(h);
    rail = new LinearLayout(h);
    rail.setOrientation(LinearLayout.VERTICAL);
    rail.setBackgroundColor(0xff171f2a);
    ScrollView bar = new ScrollView(h);
    bar.addView(rail);
    body.addView(bar, h.dp(49), -1);
    body.addView(h.code, new LinearLayout.LayoutParams(0, -1, 1));
    overview = new Overview(h, h.code);
    body.addView(overview, h.dp(46), -1);
    overview.setVisibility(
        prefs.getBoolean("map", h.getResources().getConfiguration().screenWidthDp >= 600)
            ? View.VISIBLE
            : View.GONE);
    side = new TextView(h);
    side.setTextColor(0xffcad6e3);
    side.setTypeface(Typeface.MONOSPACE);
    side.setTextIsSelectable(true);
    side.setPadding(h.dp(12), h.dp(12), h.dp(12), h.dp(12));
    ScrollView pane = new ScrollView(h);
    pane.setBackgroundColor(0xff151c26);
    pane.addView(side);
    body.addView(pane, new LinearLayout.LayoutParams(0, -1, 1));
    pane.setVisibility(View.GONE);
    h.root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
    add("Explorer: open workspace", "Files", h.workspace::show);
    add("Search: find and replace", "Find", h::find);
    add("Source control: Git", "Git", h.git::show);
    add("Terminal: sessions", ">_", h.terminal::show);
    add("Language server", "LSP", () -> h.languages.show(h.session.active().name));
    add("Extensions: VSIX", "Ext", h.extensions::show);
    add("Outline: jump to symbol", "List", this::outline);
    add("Editor: split reference", "Split", this::split);
    add(
        "View: overview minimap",
        "Map",
        () -> {
          boolean on = overview.getVisibility() != View.VISIBLE;
          prefs.edit().putBoolean("map", on).apply();
          overview.setVisibility(on ? View.VISIBLE : View.GONE);
          overview.refresh(h.session.active().value);
        });
    add("Settings: editor", "Aa", this::settings);
    actions.put("File: new tab", h::fresh);
    actions.put("File: open", () -> h.pick(false));
    actions.put("File: save", h::save);
    actions.put("File: save as", () -> h.pick(true));
    actions.put("File: close", h::closeTab);
    actions.put("Compare: changes since save", h::changes);
    actions.put("Go to line", this::goTo);
    actions.put("Help: shortcuts", ()->dev.rscode.mobile.Shortcuts.show(host));
    actions.put("View: problems panel", h.problems::show);
    actions.put("Help: device checks", h.checks::show);
    actions.put(
        "View: toggle activity bar",
        () -> bar.setVisibility(bar.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
    apply();
  }

  void add(String title, String shortName, Runnable run) {
    actions.put(title, run);
    TextView v = host.action(rail, shortName, run);
    v.setContentDescription(title);
    v.setPadding(0, 0, 0, 0);
    v.setTextSize(13);
    v.setLayoutParams(new LinearLayout.LayoutParams(-1, host.dp(48)));
  }

  void palette() {
    LinearLayout panel = new LinearLayout(host);
    panel.setOrientation(LinearLayout.VERTICAL);
    EditText search = new EditText(host);
    search.setSingleLine();
    search.setHint("Type a command");
    panel.addView(search);
    ListView results = new ListView(host);
    panel.addView(results, -1, host.dp(300));
    ArrayAdapter<String> items =
        new ArrayAdapter<>(
            host, android.R.layout.simple_list_item_1, new ArrayList<>(actions.keySet()));
    results.setAdapter(items);
    AlertDialog d =
        new AlertDialog.Builder(host).setTitle("Command palette").setView(panel).create();
    results.setOnItemClickListener(
        (v, row, i, id) -> {
          d.dismiss();
          actions.get(items.getItem(i)).run();
        });
    search.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence x, int a, int b, int c) {}

          public void onTextChanged(CharSequence x, int a, int b, int c) {
            items.getFilter().filter(x);
          }

          public void afterTextChanged(Editable x) {}
        });
    d.show();
  }

  void split() {
    host.capture();
    if (pinned != null) {
      pinned = null;
      refresh();
      return;
    }
    ArrayList<Session.Tab> tabs = new ArrayList<>(host.session.tabs);
    String[] labels = new String[tabs.size()];
    for (int n = 0; n < labels.length; n++) labels[n] = tabs.get(n).name;
    new AlertDialog.Builder(host)
        .setTitle("Pin read-only reference")
        .setItems(
            labels,
            (d, i) -> {
              pinned = tabs.get(i);
              refresh();
            })
        .show();
  }

  void refresh() {
    if (!host.ready) return;
    overview.refresh(host.session.active().value);
    if (!host.session.tabs.contains(pinned)) pinned = null;
    ((View) side.getParent()).setVisibility(pinned == null ? View.GONE : View.VISIBLE);
    if (pinned != null) side.setText(pinned.name + "  ·  reference\n\n" + pinned.value);
    else side.setText("");
  }

  static final Pattern SYMBOL =
      Pattern.compile(
          "(?m)^[\\t"
              + " ]*(?:(?:public|private|protected|static|async|pub|export|abstract|final)\\s+)*(?:class|interface|def|fn|function|struct|enum|trait|impl|fun|void|type|const|let|var)\\s+([\\p{L}$_][\\p{L}\\d$_]*)");

  void outline() {
    host.capture();
    String s = host.session.active().value;
    host.task(
        () -> {
          Matcher m = SYMBOL.matcher(s);
          TreeMap<Integer, String> symbols = new TreeMap<>();
          for (int at : Main.analysis(4, s, "")) {
            int end = s.indexOf('\n', at);
            symbols.put(at, s.substring(at, Math.min(at + 100, end < 0 ? s.length() : end)).trim());
          }
          while (symbols.size() < 500 && m.find()) symbols.put(m.start(1), m.group(1));
          return symbols;
        },
        map -> {
          if (map.isEmpty()) {
            host.note("No declarations recognized");
            return;
          }
          Integer[] pos = map.keySet().toArray(new Integer[0]);
          new AlertDialog.Builder(host)
              .setTitle("Outline")
              .setItems(map.values().toArray(new String[0]), (d, i) -> jump(pos[i]))
              .show();
        });
  }

  void goTo() {
    EditText q = new EditText(host);
    q.setInputType(InputType.TYPE_CLASS_NUMBER);
    new AlertDialog.Builder(host)
        .setTitle("Go to line")
        .setView(q)
        .setPositiveButton(
            "Go",
            (d, v) -> {
              try {
                int line = Integer.parseInt(q.getText().toString());
                Layout l = host.code.getLayout();
                if (line < 1 || line > l.getLineCount()) throw new NumberFormatException();
                jump(l.getLineStart(line - 1));
              } catch (NumberFormatException e) {
                host.note("Enter a line in the document");
              }
            })
        .show();
  }

  void jump(int p) {
    host.code.requestFocus();
    host.code.setSelection(p);
    host.code.bringPointIntoView(p);
  }

  void apply() {
    float size = 15 * zoom(prefs.getInt("zoom", 0));
    host.code.setTextSize(size);
    side.setTextSize(size);
    host.code.colors(prefs.getInt("bg", 0xff10151d), prefs.getInt("fg", 0xffdae3ee));
  }

  void colors(int bg, int fg) {
    prefs.edit().putInt("bg", bg).putInt("fg", fg).apply();
    apply();
  }

  void adjustZoom(int delta) {
    int v = Math.max(-5, Math.min(20, prefs.getInt("zoom", 0) + delta));
    prefs.edit().putInt("zoom", v).apply();
    apply();
  }

  void settings() {
    String[] labels = {
      "Smaller text",
      "Larger text",
      "Reset colors",
      "OLED black",
      "Use tabs",
      "Use 2 spaces",
      "Use 4 spaces"
    };
    new AlertDialog.Builder(host)
        .setTitle("Editor settings")
        .setItems(
            labels,
            (d, i) -> {
              if (i < 2) {
                adjustZoom(i == 0 ? -1 : 1);
              } else if (i < 4) colors(i == 2 ? 0xff10151d : 0xff000000, 0xffdae3ee);
              else {
                host.session.active().indent = i == 4 ? -1 : i == 5 ? 2 : 4;
                host.position();
                host.persist();
              }
            })
        .show();
  }
}
