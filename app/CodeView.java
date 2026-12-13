package dev.rscode.mobile;

import android.content.Context;
import android.graphics.*;
import android.text.*;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.widget.EditText;
import java.util.concurrent.*;

final class CodeView extends EditText {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final int gutter;
  Runnable moved;
  private int background = 0xff10151d;

  void colors(int bg, int fg) {
    background = bg;
    setBackgroundColor(bg);
    setTextColor(fg);
    if (getText().length() > 0) highlight();
    invalidate();
  }

  private final ExecutorService tokenizer = Executors.newSingleThreadExecutor();
  private volatile int revision;
  private String filename = "";
  private final Runnable repaint = this::highlight;
  private final int[] dark = {0, 0xff87a087, 0xffeaba86, 0xff91baff, 0xffcbb2ff, 0xff73d8cd};
  private final int[] light = {0, 0xff367644, 0xff9d420c, 0xff164db1, 0xff6936a0, 0xff00645f};

  void document(String name) {
    filename = name;
    invalidateTokens();
  }

  void invalidateTokens() {
    revision++;
    removeCallbacks(repaint);
  }

  void dispose() {
    invalidateTokens();
    tokenizer.shutdownNow();
  }

  @Override
  protected void onScrollChanged(int x, int y, int ox, int oy) {
    super.onScrollChanged(x, y, ox, oy);
    if (repaint != null && getText() != null && getText().length() > 12000 && y != oy) {
      removeCallbacks(repaint);
      postDelayed(repaint, 100);
    }
  }

  CodeView(Context c) {
    super(c);
    gutter = (int) (54 * getResources().getDisplayMetrics().density);
    setBackgroundColor(0xff10151d);
    setTextColor(0xffdae3ee);
    setHighlightColor(0x665194de);
    setGravity(Gravity.TOP | Gravity.START);
    setTypeface(Typeface.MONOSPACE);
    setTextSize(15);
    setHorizontallyScrolling(true);
    setPadding(gutter, 20, 32, 24);
    setInputType(
        InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    setTypeface(Typeface.MONOSPACE);
    setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
    setSaveEnabled(false);
    setFilters(new InputFilter[] {new InputFilter.LengthFilter(Document.LIMIT)});
    paint.setTypeface(Typeface.MONOSPACE);
    paint.setTextAlign(Paint.Align.RIGHT);
  }

  protected void onSelectionChanged(int a, int b) {
    super.onSelectionChanged(a, b);
    if (moved != null) moved.run();
  }

  protected void onDraw(Canvas c) {
    super.onDraw(c);
    Layout l = getLayout();
    if (l == null) return;
    paint.setColor(background);
    c.drawRect(
        getScrollX(), getScrollY(), getScrollX() + gutter - 5, getScrollY() + getHeight(), paint);
    int active = l.getLineForOffset(Math.max(0, getSelectionEnd()));
    paint.setTextSize(getTextSize() * 0.72f);
    int first = l.getLineForVertical(Math.max(0, getScrollY() - getTotalPaddingTop()));
    int last = l.getLineForVertical(getScrollY() + getHeight());
    for (int i = first; i <= last; i++) {
      paint.setColor(i == active ? 0xff70d9c9 : 0xff69788c);
      c.drawText(
          Integer.toString(i + 1),
          getScrollX() + gutter - 18,
          getTotalPaddingTop() + l.getLineBaseline(i),
          paint);
    }
  }

  void highlight() {
    if (tokenizer.isShutdown()) return;
    Editable e = getText();
    int serial = ++revision;
    Layout l = getLayout();
    int top = 0;
    if (e.length() > 12000 && l != null) {
      int row = l.getLineForVertical(Math.max(0, getScrollY()));
      top = l.getLineStart(Math.max(0, row - 18));
    }
    final int base = Math.min(e.length(), top);
    int end = Math.min(e.length(), base + 16000);
    if (end > base && Character.isHighSurrogate(e.charAt(end - 1))) end--;
    String value = TextUtils.substring(e, base, end), name = filename;
    tokenizer.execute(
        () -> {
          if (serial != revision) return;
          int[] spans =
              Main.analyze(5, value.getBytes(Document.UTF8), name.getBytes(Document.UTF8));
          post(
              () -> {
                if (spans == null || serial != revision || getText() != e) return;
                int[] colors = Color.luminance(background) > 0.4 ? light : dark;
                for (ForegroundColorSpan span :
                    e.getSpans(0, e.length(), ForegroundColorSpan.class)) e.removeSpan(span);
                for (int i = 0; i + 2 < spans.length; i += 3) {
                  int from = base + spans[i], to = base + spans[i + 1];
                  if (from >= 0 && from < to && to <= e.length())
                    e.setSpan(
                        new ForegroundColorSpan(colors[spans[i + 2]]),
                        from,
                        to,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
              });
        });
  }
}
