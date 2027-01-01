package com.inower.lfp;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.window.OnBackInvokedDispatcher;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Shows the Inower screens, which are files inside the app (see {@link Site}). The Bluetooth work is done by {@link Bt}.
 */
public class MainActivity extends Activity {
    /** Not a real address: every request for it is answered from the files inside the app, never from the network. */
    private static final String HOST = "inower.invalid";
    private static final String START = "https://" + HOST + "/index.html";

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout frame;
    private WebView web;
    private Bt bt;
    private Site site;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        frame = new FrameLayout(this);
        web = new WebView(this);
        web.setBackgroundColor(Color.TRANSPARENT);
        frame.addView(web, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(frame);
        keepClearOfSystemBars();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setTextZoom(100);
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);

        site = new Site(this);
        bt = new Bt(this, web, site.version());
        web.addJavascriptInterface(bt, "InowerBT");
        web.setWebViewClient(new Screens());
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        }
        web.loadUrl(START);
        main.postDelayed(site::lookForNewer, 5000);
    }

    /** From Android 15 an app draws behind the status and navigation bars; keep the screens clear of them. */
    private void keepClearOfSystemBars() {
        if (Build.VERSION.SDK_INT < 35) return;
        frame.setOnApplyWindowInsetsListener((v, all) -> {
            Insets i = all.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
    }

    /** The screens say which colour they use, so the bars around them match. */
    void tint(String css, boolean dark) {
        int c;
        try {
            if (css.matches("#[0-9a-fA-F]{3}")) css = "#" + css.charAt(1) + css.charAt(1) + css.charAt(2) + css.charAt(2) + css.charAt(3) + css.charAt(3);
            c = Color.parseColor(css);
        } catch (IllegalArgumentException | StringIndexOutOfBoundsException e) {
            return;
        }
        frame.setBackgroundColor(c);
        Window w = getWindow();
        if (Build.VERSION.SDK_INT < 35) {
            w.setStatusBarColor(c);
            if (Build.VERSION.SDK_INT >= 26) w.setNavigationBarColor(c);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (w.getInsetsController() != null) w.getInsetsController().setSystemBarsAppearance(dark ? 0 : light, light);
        } else {
            int f = w.getDecorView().getSystemUiVisibility() & ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | 0x10 /* light navigation bar, Android 8 */);
            if (!dark) f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | (Build.VERSION.SDK_INT >= 26 ? 0x10 : 0);
            w.getDecorView().setSystemUiVisibility(f);
        }
    }

    /** Dark or light mode was switched while the app is open: tell the screens, without losing the connection. */
    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        boolean dark = (c.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        web.evaluateJavascript("document.documentElement.setAttribute('data-theme','" + (dark ? "dark" : "light") + "')", null);
    }

    /** Back first closes an open list or name field; otherwise it leaves the app. */
    private void back() {
        web.evaluateJavascript("!!(window.inowerBack&&inowerBack())", r -> { if (!"true".equals(r)) finish(); });
    }

    @SuppressLint("GestureBackNavigation")
    @Override
    public void onBackPressed() {
        back();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] answers) {
        bt.answered(code, answers);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        bt.returned(code, result);
    }

    @Override
    protected void onResume() {
        super.onResume();
        bt.resumed();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        bt.close();
        frame.removeAllViews();
        web.destroy();
        super.onDestroy();
    }

    private static boolean ours(Uri u) {
        return "https".equals(u.getScheme()) && HOST.equals(u.getHost());
    }

    private final class Screens extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            if (ours(r.getUrl())) return false;
            // Anything else never opens inside the app, where it could reach the Bluetooth functions.
            if (r.isForMainFrame() && r.hasGesture()) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl()));
                } catch (ActivityNotFoundException ignored) {
                }
            }
            return true;
        }

        @Override
        public void onPageStarted(WebView v, String url, Bitmap icon) {
            bt.allow(ours(Uri.parse(url)));
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            return ours(r.getUrl()) ? fromApp(r.getUrl().getPath()) : none();
        }

        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            recreate();
            return true;
        }
    }

    private WebResourceResponse fromApp(String path) {
        if (path == null || path.isEmpty() || path.equals("/")) path = "/index.html";
        String type = path.endsWith(".html") ? "text/html" : path.endsWith(".js") ? "text/javascript" : path.endsWith(".png") ? "image/png"
                : path.endsWith(".woff2") ? "font/woff2" : path.endsWith(".json") ? "application/json" : "text/plain";
        try {
            InputStream in = site.open(path.substring(1));
            return new WebResourceResponse(type, type.startsWith("text") ? "utf-8" : null, in);
        } catch (IOException e) {
            return none();
        }
    }

    private static WebResourceResponse none() {
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not in the app", null, new ByteArrayInputStream(new byte[0]));
    }
}
