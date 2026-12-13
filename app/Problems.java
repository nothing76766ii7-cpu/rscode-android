package dev.rscode.mobile;
import android.app.*;
import android.widget.*;
import android.view.*;
import java.util.*;

final class Problems {
  final Main host;
  final ArrayList<Diagnostic> items = new ArrayList<>();
  private Dialog panel;
  private ListView list;

  Problems(Main h) { host = h; }

  void show() {
    if (host.busy || !host.ready || items.isEmpty()) return;
    if (panel != null) { panel.show(); return; }
    LinearLayout root = new LinearLayout(host);
    root.setOrientation(LinearLayout.VERTICAL);
    TextView title = new TextView(host);
    title.setText("Problems (" + items.size() + ")");
    title.setTextSize(16);
    title.setPadding(24, 16, 24, 16);
    title.setTextColor(0xffcbd7e5);
    root.addView(title);
    list = new ListView(host);
    list.setDivider(null);
    root.addView(list, -1, -1);
    ArrayAdapter<Diagnostic> adapter = new ArrayAdapter<Diagnostic>(host, android.R.layout.simple_list_item_2, android.R.id.text1, items) {
      public android.view.View getView(int pos, android.view.View v, android.view.ViewGroup g) {
        android.view.View r = super.getView(pos, v, g);
        android.widget.TextView t1 = r.findViewById(android.R.id.text1);
        android.widget.TextView t2 = r.findViewById(android.R.id.text2);
        Diagnostic d = getItem(pos);
        t1.setText(d.message);
        t2.setText((d.line + 1) + ":" + (d.col + 1) + "  " + d.severity);
        t1.setTextColor(0xffcbd7e5);
        t2.setTextColor(d.severity.equals("Error") ? 0xfff14c4c : 0xffccaa77);
        return r;
      }
    };
    list.setAdapter(adapter);
    list.setOnItemClickListener((v, p, pos, id) -> {
      Diagnostic d = items.get(pos);
      host.code.requestFocus();
      host.code.setSelection(host.code.getLayout().getLineStart(d.line) + d.col);
      panel.dismiss();
    });
    panel = new AlertDialog.Builder(host).setView(root).setNegativeButton("Close", (d, w) -> {}).create();
    panel.show();
  }

  void add(String file, int line, int col, String message, String severity) {
    items.add(new Diagnostic(file, line, col, message, severity));
    if (panel != null && panel.isShowing()) {
      ((ArrayAdapter) list.getAdapter()).notifyDataSetChanged();
      ((TextView) ((LinearLayout) panel.findViewById(android.R.id.custom)).getChildAt(0)).setText("Problems (" + items.size() + ")");
    }
  }

  void clear(String file) {
    items.removeIf(d -> d.file.equals(file));
    if (panel != null && panel.isShowing()) ((ArrayAdapter) list.getAdapter()).notifyDataSetChanged();
  }

  void clearAll() {
    items.clear();
    if (panel != null) panel.dismiss();
  }

  static class Diagnostic {
    final String file;
    final int line, col;
    final String message, severity;
    Diagnostic(String f, int l, int c, String m, String s) { file = f; line = l; col = c; message = m; severity = s; }
  }
}
