package dev.rscode.mobile;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.ArrayBlockingQueue;

/** Activity-owned UI. Dismissing the dialog hides sessions; Close and dispose terminate them. */
public final class Terminal {
  private static native int runShell(Pump pump, byte[] home) throws IOException;

  // No Activity references on the worker. Rust calls exchange even when the PTY is idle.
  private static final class Pump implements Runnable {
    final byte[] home;
    final String title;
    final TerminalBuffer buffer = new TerminalBuffer();
    final ArrayBlockingQueue<byte[]> input = new ArrayBlockingQueue<>(32);
    volatile boolean stop, done;
    String draft = "";
    int scroll = -1;

    Pump(String home, int index) {
      this.home = home.getBytes(StandardCharsets.UTF_8);
      title = "sh " + index;
    }

    @SuppressWarnings("unused") // JNI callback, shared array belongs to the worker
    int exchange(byte[] shared, int count, boolean ready) {
      if (stop) return -1;
      if (count > 0) buffer.accept(shared, count);
      byte[] next = ready ? input.poll() : null;
      if (next == null) return 0;
      System.arraycopy(next, 0, shared, 0, next.length);
      return next.length;
    }

    public void run() {
      try {
        int status = runShell(this, home);
        buffer.finish(status < 0 ? "shell ended" : "exit " + status);
      } catch (IOException | UnsatisfiedLinkError e) {
        buffer.finish("PTY: " + e.getMessage());
      } finally {
        done = true;
        input.clear();
      }
    }
  }

  private final Activity activity;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final ArrayList<Pump> sessions = new ArrayList<>();
  private Pump active;
  private Dialog panel;
  private LinearLayout root, tabs;
  private TextView output;
  private ScrollView viewport;
  private EditText input;
  private boolean disposed;
  private int serial;

  public Terminal(Activity activity) {
    this.activity = activity;
  }

  private int dp(int n) {
    return Math.round(n * activity.getResources().getDisplayMetrics().density);
  }

  private LinearLayout bar() {
    HorizontalScrollView strip = new HorizontalScrollView(activity);
    LinearLayout row = new LinearLayout(activity);
    strip.addView(row);
    root.addView(strip, -1, dp(44));
    return row;
  }

  private TextView key(LinearLayout row, String name, Runnable click) {
    TextView v = new TextView(activity);
    v.setText(name);
    v.setTextSize(14);
    v.setTextColor(0xffcbd7e5);
    v.setGravity(Gravity.CENTER);
    v.setPadding(dp(12), 0, dp(12), 0);
    v.setOnClickListener(ignored -> click.run());
    row.addView(v, -2, -1);
    return v;
  }

  private void build() {
    panel = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
    panel.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    root = new LinearLayout(activity);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(0xff19212d);
    root.setFitsSystemWindows(true);
    panel.setContentView(root);
    panel.setOnDismissListener(
        d -> {
          if (!panel.isShowing()) ui.removeCallbacks(refresh);
        });
    LinearLayout menu = bar();
    key(menu, "Editor", panel::dismiss).setTextColor(0xff70d9c9);
    key(menu, "+ Shell", this::create);
    key(menu, "Close", this::close);
    key(
        menu,
        "Clear",
        () -> {
          if (active != null) active.buffer.clear();
        });
    key(menu, "End ↓", () -> viewport.fullScroll(ScrollView.FOCUS_DOWN));
    tabs = bar();
    viewport = new ScrollView(activity);
    viewport.setBackgroundColor(0xff10161e);
    output = new TextView(activity);
    output.setTypeface(Typeface.MONOSPACE);
    output.setTextSize(13);
    output.setTextColor(0xffdce9ef);
    output.setTextIsSelectable(true);
    output.setPadding(dp(10), dp(6), dp(10), dp(6));
    viewport.addView(output, -1, -2);
    root.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout controls = bar();
    key(
        controls,
        "Ctrl+C",
        () -> {
          if (send("\003")) input.setText("");
        });
    key(controls, "Ctrl+D", () -> submit("\004"));
    key(controls, "Tab", () -> submit("\t"));
    key(controls, "Esc", () -> send("\033"));
    key(controls, "⌫", () -> send("\177"));
    key(controls, "↑", () -> send("\033[A"));
    key(controls, "↓", () -> send("\033[B"));
    key(controls, "←", () -> send("\033[D"));
    key(controls, "→", () -> send("\033[C"));
    key(controls, "Raw", () -> submit(""));
    LinearLayout entry = new LinearLayout(activity);
    input = new EditText(activity);
    input.setTypeface(Typeface.MONOSPACE);
    input.setHint("/system/bin/sh · app sandbox");
    input.setTextSize(14);
    input.setSingleLine(true);
    input.setInputType(
        InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
    input.setImeOptions(
        EditorInfo.IME_ACTION_SEND
            | EditorInfo.IME_FLAG_NO_EXTRACT_UI
            | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    input.setOnEditorActionListener(
        (v, action, event) -> {
          if (event != null && event.getKeyCode() != KeyEvent.KEYCODE_ENTER) return false;
          if (event == null
              || (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0))
            submit("\r");
          return true;
        });
    entry.addView(input, new LinearLayout.LayoutParams(0, -1, 1));
    key(entry, "Enter", () -> submit("\r")).setTextColor(0xff70d9c9);
    root.addView(entry, -1, dp(48));
  }

  private void submit(String suffix) {
    if (send(input.getText().toString() + suffix)) input.setText("");
  }

  private boolean send(String text) {
    if (active == null || active.done) return false;
    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
    if (bytes.length > 8192 || !active.input.offer(bytes)) {
      Toast.makeText(
              activity,
              bytes.length > 8192 ? "Input exceeds 8192 bytes" : "Shell input queue full",
              Toast.LENGTH_SHORT)
          .show();
      return false;
    }
    return true;
  }

  private void create() {
    if (sessions.size() >= 8) {
      Toast.makeText(activity, "Close a shell first (8 tabs maximum)", Toast.LENGTH_SHORT).show();
      return;
    }
    Pump p = new Pump(activity.getFilesDir().getAbsolutePath(), ++serial);
    sessions.add(p);
    select(p);
    new Thread(p, "rscode-pty-" + serial).start();
  }

  private void select(Pump p) {
    if (active == p) return;
    if (active != null) {
      active.draft = input.getText().toString();
      active.scroll = viewport.canScrollVertically(1) ? viewport.getScrollY() : -1;
    }
    active = p;
    tabs.removeAllViews();
    for (Pump tab : sessions) {
      TextView label = key(tabs, tab.title, () -> select(tab));
      if (tab == p) {
        label.setBackgroundColor(0xff144f56);
        label.post(
            () ->
                label.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, label.getWidth(), label.getHeight())));
      }
    }
    input.setText(p.draft);
    input.setSelection(input.length());
    render(true);
  }

  private void close() {
    if (active == null) return;
    active.stop = true;
    int index = sessions.indexOf(active);
    sessions.remove(index);
    active = null;
    if (sessions.isEmpty()) {
      input.setText("");
      output.setText("");
      panel.dismiss();
    } else select(sessions.get(Math.min(index, sessions.size() - 1)));
  }

  private void render(boolean switching) {
    Pump p = active;
    if (p == null) return;
    input.setEnabled(!p.done);
    String text = p.buffer.snapshot(switching);
    if (text == null) return;
    int y = switching ? p.scroll : (viewport.canScrollVertically(1) ? viewport.getScrollY() : -1);
    output.setText(text);
    viewport.post(
        () -> {
          if (p == active && !disposed) viewport.scrollTo(0, y < 0 ? output.getHeight() : y);
        });
  }

  private final Runnable refresh =
      new Runnable() {
        public void run() {
          if (disposed || !panel.isShowing()) return;
          render(false);
          ui.postDelayed(this, 100);
        }
      };

  public void show() {
    if (disposed || activity.isFinishing() || activity.isDestroyed()) return;
    if (panel == null) build();
    panel.show();
    if (sessions.isEmpty()) create();
    ui.removeCallbacks(refresh);
    refresh.run();
  }

  public void dispose() {
    disposed = true;
    ui.removeCallbacks(refresh);
    for (Pump p : sessions) p.stop = true;
    sessions.clear();
    active = null;
    if (panel != null) panel.dismiss();
  }
}

/** Streaming UTF-8 transcript for TERM=dumb; never interpret OSC as application commands. */
final class TerminalBuffer {
  static final int LIMIT = 65536;
  private final CharsetDecoder decoder =
      StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPLACE)
          .onUnmappableCharacter(CodingErrorAction.REPLACE);
  private final ByteBuffer pending = ByteBuffer.allocate(8196);
  private final CharBuffer decoded = CharBuffer.allocate(8196);
  private final StringBuilder text = new StringBuilder();
  private int cursor, line, state, parameter;
  private boolean changed;

  synchronized void accept(byte[] bytes, int count) {
    pending.put(bytes, 0, count);
    decode(false);
  }

  private void decode(boolean end) {
    pending.flip();
    decoded.clear();
    decoder.decode(pending, decoded, end);
    pending.compact();
    decoded.flip();
    while (decoded.hasRemaining()) consume(decoded.get());
    trim();
  }

  private void trim() {
    if (text.length() > LIMIT) {
      int cut = text.length() - LIMIT;
      if (Character.isLowSurrogate(text.charAt(cut))) cut++;
      text.delete(0, cut);
      cursor = Math.max(0, cursor - cut);
      line = Math.max(0, line - cut);
    }
    changed = true;
  }

  synchronized void finish(String message) {
    decode(true);
    state = 0;
    String s = "\n[" + message + "]\n";
    for (int i = 0; i < s.length(); i++) consume(s.charAt(i));
    trim();
  }

  synchronized void clear() {
    text.setLength(0);
    line = cursor = 0;
    changed = true;
  }

  synchronized String snapshot(boolean force) {
    if (!force && !changed) return null;
    changed = false;
    return text.toString();
  }

  private void consume(char ch) {
    if (state == 3 || state == 4) {
      if (ch == 7 || (state == 4 && ch == '\\')) state = 0;
      else state = ch == 27 ? 4 : 3;
      return;
    }
    if (ch == 27) {
      state = 1;
      return;
    }
    if (state == 1) {
      state = ch == '[' ? 2 : ch == ']' || ch == 'P' ? 3 : 0;
      parameter = 0;
      return;
    }
    if (state == 2) {
      if (ch >= '0' && ch <= '9') parameter = Math.min(LIMIT, parameter * 10 + ch - '0');
      if (ch >= '@' && ch <= '~') {
        state = 0;
        if (ch == 'K') {
          if (parameter == 2) cursor = line;
          text.setLength(cursor);
        }
        if (ch == 'J' && parameter == 2) clear();
        if (ch == 'D') cursor = Math.max(line, cursor - Math.max(1, parameter));
        if (ch == 'C') cursor = Math.min(text.length(), cursor + Math.max(1, parameter));
      }
      return;
    }
    if (ch == '\r') cursor = line;
    else if (ch == '\n') {
      text.append('\n');
      cursor = line = text.length();
    } else if (ch == '\b') {
      if (cursor > line) cursor = text.offsetByCodePoints(cursor, -1);
    } else if (ch == '\t' || (ch >= 32 && ch != 127)) {
      if (cursor == text.length()) text.append(ch);
      else text.setCharAt(cursor, ch);
      cursor++;
    }
  }
}
