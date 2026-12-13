package dev.rscode.mobile;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.FrameLayout;
import java.util.concurrent.atomic.AtomicInteger;

/** WGPU presentation with a canvas fallback; all GPU lifetimes stay on one worker. */
final class Overview extends FrameLayout implements TextureView.SurfaceTextureListener {
  private static native int attach(Surface surface, int width, int height);

  private static native int[] drawMap(byte[] text, int width, int height);

  private final HandlerThread thread =
      new HandlerThread("RSCode overview", android.os.Process.THREAD_PRIORITY_BACKGROUND);
  private final Handler worker;
  private final TextureView view;
  private final Paint paint = new Paint();
  private final CodeView code;
  private final AtomicInteger revision = new AtomicInteger();
  private Bitmap fallback;
  private String lastBackend = "not drawn";

  String backend() {
    return getVisibility() == VISIBLE ? lastBackend : "off (tap Map)";
  }

  private String source = "";
  private boolean active, disposed;
  private int w, h;

  Overview(Context context, CodeView editor) {
    super(context);
    code = editor;
    thread.start();
    worker = new Handler(thread.getLooper());
    view = new TextureView(context);
    addView(view, -1, -1);
    view.setSurfaceTextureListener(this);
    setBackgroundColor(0xff10151d);
    setContentDescription("Document overview. Drag to scroll.");
    code.setOnScrollChangeListener((v, x, y, ox, oy) -> invalidate());
  }

  public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
    if (disposed) return;
    w = Math.min(512, width);
    h = Math.min(8192, height);
    active = true;
    Surface s = new Surface(texture);
    int a = w, b = h;
    worker.post(
        () -> {
          try {
            attach(s, a, b);
          } finally {
            s.release();
          }
        });
    refresh(source);
  }

  public void onSurfaceTextureSizeChanged(SurfaceTexture t, int width, int height) {
    onSurfaceTextureAvailable(t, width, height);
  }

  public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
    active = false;
    revision.incrementAndGet();
    if (disposed) return true;
    worker.post(
        () -> {
          attach(null, 0, 0);
          t.release();
        });
    return false;
  }

  public void onSurfaceTextureUpdated(SurfaceTexture t) {}

  void refresh(String text) {
    source = text;
    if (!active || disposed || getVisibility() != VISIBLE) return;
    int id = revision.incrementAndGet(), a = w, b = h;
    worker.post(
        () -> {
          if (id != revision.get()) return;
          int[] pixels = drawMap(text.getBytes(Document.UTF8), a, b);
          if (pixels == null || revision.get() != id) return;
          Bitmap image =
              pixels.length == 0
                  ? null
                  : Bitmap.createBitmap(pixels, a, b, Bitmap.Config.ARGB_8888);
          post(
              () -> {
                if (id == revision.get()) {
                  lastBackend = image == null ? "WGPU frame submitted" : "Canvas fallback";
                  fallback = image;
                  invalidate();
                }
              });
        });
  }

  protected void dispatchDraw(Canvas c) {
    super.dispatchDraw(c);
    int width = getWidth(), height = getHeight();
    if (fallback != null) c.drawBitmap(fallback, null, new Rect(0, 0, width, height), null);
    if (code.getLayout() == null) return;
    float scale = mapHeight() / Math.max(1, code.getLayout().getHeight());
    float y = code.getScrollY() * scale;
    paint.setColor(0x447acfe8);
    c.drawRect(0, y, width, y + Math.max(5, code.getHeight() * scale), paint);
  }

  private float mapHeight() {
    int lines = Math.max(1, code.getLineCount());
    return Math.min(getHeight(), lines * Math.max(1, Math.min(5, getHeight() / lines)));
  }

  @Override
  public boolean onTouchEvent(MotionEvent e) {
    if (code.getLayout() == null) return false;
    if (e.getActionMasked() == MotionEvent.ACTION_DOWN
        || e.getActionMasked() == MotionEvent.ACTION_MOVE) {
      int total = code.getLayout().getHeight();
      int dest = (int) (e.getY() / Math.max(1, mapHeight()) * total) - code.getHeight() / 2;
      code.scrollTo(code.getScrollX(), Math.max(0, Math.min(dest, total - code.getHeight())));
    } else if (e.getActionMasked() == MotionEvent.ACTION_UP) performClick();
    return true;
  }

  @Override
  public boolean performClick() {
    super.performClick();
    return true;
  }

  void dispose() {
    disposed = true;
    revision.incrementAndGet();
    worker.post(() -> attach(null, 0, 0));
    thread.quitSafely();
  }
}
