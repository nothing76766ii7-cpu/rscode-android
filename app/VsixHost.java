package dev.rscode.mobile;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.webkit.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import org.json.JSONObject;
import org.json.JSONTokener;

/** One detached WebView per consent. No Java interface, origin, editor or filesystem. */
final class VsixHost {
  private static final String PAGE =
      "<!doctype html><meta http-equiv=\"Content-Security-Policy\" content=\""
          + "default-src 'none'; script-src 'unsafe-eval'; worker-src blob:; connect-src 'none'; "
          + "base-uri 'none'; form-action 'none'; object-src 'none'\">";
  private static final String FAILED = "Command failed or uses unsupported APIs";
  private final Handler handler = new Handler(Looper.getMainLooper());
  private WebView view;
  private Consumer<String> callback;
  private boolean started;

  @SuppressWarnings("deprecation")
  void run(Activity activity, String source, String command, Consumer<String> callback) {
    this.callback = callback;
    try {
      int id = activity.getResources().getIdentifier("vsix_host", "raw", activity.getPackageName());
      StringBuilder script = new StringBuilder();
      try (Reader in =
          new InputStreamReader(
              activity.getResources().openRawResource(id), StandardCharsets.UTF_8)) {
        char[] buf = new char[4096];
        int n;
        while ((n = in.read(buf)) != -1) script.append(buf, 0, n);
      }
      String call =
          "if(location.protocol==='data:' && document.head.querySelector("
              + "'meta[http-equiv=\"Content-Security-Policy\"]')) {"
              + invocation(script.toString(), source, command)
              + "}";
      view = new WebView(activity);
      WebSettings settings = view.getSettings();
      settings.setUserAgentString("LocalExtensionHost");
      settings.setAllowFileAccess(false);
      settings.setAllowContentAccess(false);
      settings.setAllowFileAccessFromFileURLs(false);
      settings.setAllowUniversalAccessFromFileURLs(false);
      settings.setBlockNetworkLoads(true);
      settings.setBlockNetworkImage(true);
      settings.setLoadsImagesAutomatically(false);
      settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
      settings.setDomStorageEnabled(false);
      settings.setGeolocationEnabled(false);
      settings.setJavaScriptCanOpenWindowsAutomatically(false);
      // Route window.open to onCreateWindow, whose default always rejects it.
      settings.setSupportMultipleWindows(true);
      view.setDownloadListener((url, ua, disposition, mime, size) -> {});
      view.setWebChromeClient(
          new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
              return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
              request.deny();
            }
          });
      view.setWebViewClient(
          new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
              return true;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
              // Some providers also intercept loadData. Serve only our constant CSP document.
              if (req.isForMainFrame() && "data".equals(req.getUrl().getScheme()))
                return new WebResourceResponse(
                    "text/html",
                    "UTF-8",
                    new ByteArrayInputStream(PAGE.getBytes(StandardCharsets.UTF_8)));
              return new WebResourceResponse(
                  "text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
              finish("Extension renderer stopped");
              return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
              if (view != v || started) return;
              started = true;
              if (v.getWebViewRenderProcess() == null) {
                finish("An isolated WebView renderer is required");
                return;
              }
              v.evaluateJavascript(call, ignored -> poll());
            }
          });
      settings.setJavaScriptEnabled(true);
      handler.postDelayed(() -> finish("Command timed out"), 6000);
      view.loadData(PAGE, "text/html", "UTF-8");
    } catch (RuntimeException | IOException unavailable) {
      finish("Extension host unavailable");
    }
  }

  static String invocation(String wrapper, String source, String command) {
    return wrapper
        + "("
        + JSONObject.quote(source).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
        + ","
        + JSONObject.quote(command)
        + ");void 0;";
  }

  private void poll() {
    if (view == null) return;
    view.evaluateJavascript(
        "window.readVsixResult()",
        raw -> {
          if (view == null) return;
          if ("\"\"".equals(raw)) handler.postDelayed(this::poll, 100);
          else finish(decode(raw));
        });
  }

  static String decode(String raw) {
    if (raw == null || raw.length() > 6200 || !raw.startsWith("\"")) return FAILED;
    try {
      String value = (String) new JSONTokener(raw).nextValue();
      if (value.equals("timeout")) return "Command timed out";
      if (!value.startsWith("ok:") || value.length() > 1030) return FAILED;
      String text = value.substring(3).replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ").trim();
      return text.isEmpty() ? "Command finished" : "Untrusted extension output:\n" + text;
    } catch (Exception invalid) {
      return FAILED;
    }
  }

  private void finish(String message) {
    Consumer<String> done = callback;
    dispose();
    if (done != null) done.accept(message);
  }

  void dispose() {
    callback = null;
    handler.removeCallbacksAndMessages(null);
    WebView old = view;
    view = null;
    if (old != null) old.destroy();
  }
}
