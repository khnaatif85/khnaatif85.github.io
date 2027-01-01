package com.inower.lfp;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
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
    private static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT;

    /** The logo stays at least this long, so it does not just flash by, and never longer than LONGEST. */
    private static final long SHORTEST = 900, LONGEST = 15000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final long born = SystemClock.uptimeMillis();
    private FrameLayout frame;
    private View cover;
    private Runnable barsLater;
    private WebView web;
    private Bt bt;
    private Site site;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // The same logo is already drawn underneath, so Android's opening screen can go without its fading.
        if (Build.VERSION.SDK_INT >= 31) getSplashScreen().setOnExitAnimationListener(android.window.SplashScreenView::remove);
        FrameLayout all = new FrameLayout(this);
        frame = new FrameLayout(this);
        all.addView(frame, FILL, FILL);
        cover = logo();
        all.addView(cover, FILL, FILL);
        setContentView(all);
        keepClearOfSystemBars();
        try {
            web = new WebView(this);
        } catch (RuntimeException e) { // Google Play is replacing Android's web view at this very moment
            sorry();
            return;
        }
        web.setBackgroundColor(Color.TRANSPARENT);
        frame.addView(web, FILL, FILL);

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
        main.postDelayed(this::uncover, LONGEST);
        main.postDelayed(site::lookForNewer, 5000);
    }

    // ------------------------------------------------------------------ opening

    /** The company logo, in the same place as on Android's own opening screen, and a red line that moves while the app starts. */
    private View logo() {
        FrameLayout c = new FrameLayout(this);
        c.setBackgroundColor(getColor(R.color.opening));
        c.setClickable(true);
        ImageView picture = new ImageView(this);
        picture.setImageResource(R.drawable.opening_logo);
        View line = new View(this);
        line.setBackgroundColor(getColor(R.color.inower_red));
        FrameLayout middle = new FrameLayout(this);
        middle.addView(picture, new FrameLayout.LayoutParams(dp(288), dp(288), Gravity.CENTER));
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(dp(110), dp(3), Gravity.CENTER);
        l.topMargin = dp(112);
        middle.addView(line, l);
        c.addView(middle, new FrameLayout.LayoutParams(dp(288), dp(288), Gravity.CENTER));
        ObjectAnimator a = ObjectAnimator.ofFloat(line, "scaleX", .2f, 1f);
        a.setDuration(550);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.setRepeatMode(ValueAnimator.REVERSE);
        a.start();
        // Android centres its opening screen on the whole display, so do the same whatever room the bars take.
        c.getViewTreeObserver().addOnPreDrawListener(() -> {
            View whole = getWindow().getDecorView();
            int[] at = new int[2];
            c.getLocationInWindow(at);
            middle.setTranslationY(whole.getHeight() / 2f - (at[1] + c.getHeight() / 2f));
            return true;
        });
        return c;
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    /** The screens are drawn: take the logo away. */
    private void uncover() {
        if (cover == null || isDestroyed()) return;
        long wait = SHORTEST - (SystemClock.uptimeMillis() - born);
        if (wait > 0) { main.postDelayed(this::uncover, wait); return; }
        View c = cover;
        cover = null;
        getWindow().setBackgroundDrawable(new ColorDrawable(getColor(R.color.opening)));
        if (barsLater != null) barsLater.run();
        c.animate().alpha(0).setDuration(220).withEndAction(() -> ((ViewGroup) c.getParent()).removeView(c));
    }

    private void sorry() {
        TextView t = new TextView(this);
        t.setText("Your phone is updating a part of Android that Inower needs (Android System WebView). Close Inower and open it again in a minute.");
        t.setTextSize(18);
        t.setPadding(dp(24), dp(24), dp(24), dp(24));
        t.setGravity(Gravity.CENTER);
        frame.addView(t, FILL, FILL);
        uncover();
    }

    // ------------------------------------------------------------------ the bars around the screens

    /** From Android 15 an app draws behind the status and navigation bars; keep the screens clear of them. */
    private void keepClearOfSystemBars() {
        if (Build.VERSION.SDK_INT < 35) return;
        frame.setOnApplyWindowInsetsListener((v, all) -> {
            Insets i = all.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
    }

    /** The screens say which colours they use at the top and at the bottom, so the bars next to them match. */
    void bars(String top, boolean topDark, String bottom, boolean bottomDark) {
        int t, b;
        try {
            t = Color.parseColor(top);
            b = Color.parseColor(bottom);
        } catch (IllegalArgumentException | StringIndexOutOfBoundsException e) {
            return;
        }
        if (cover != null) { barsLater = () -> bars(top, topDark, bottom, bottomDark); return; }
        frame.setBackground(new TwoColours(t, b));
        Window w = getWindow();
        if (Build.VERSION.SDK_INT < 35) {
            w.setStatusBarColor(t);
            if (Build.VERSION.SDK_INT >= 26) w.setNavigationBarColor(b);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            int s = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS, n = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            WindowInsetsController c = w.getInsetsController();
            if (c != null) c.setSystemBarsAppearance((topDark ? 0 : s) | (bottomDark ? 0 : n), s | n);
        } else {
            int s = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR, n = Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0;
            int f = w.getDecorView().getSystemUiVisibility() & ~(s | n);
            w.getDecorView().setSystemUiVisibility(f | (topDark ? 0 : s) | (bottomDark ? 0 : n));
        }
    }

    /**
     * The switches stand near the right edge, where Android also looks for its back gesture. Inside this strip (in screen
     * units, from the top of the screens) Android leaves the finger to the app, so a pulled switch never closes the app.
     */
    void strip(double top, double bottom) {
        if (Build.VERSION.SDK_INT < 29 || web == null || !(bottom > top) || top < 0) return;
        float d = getResources().getDisplayMetrics().density;
        int w = web.getWidth(), h = web.getHeight();
        web.setSystemGestureExclusionRects(java.util.Collections.singletonList(
                new Rect(w / 2, (int) Math.min(h, top * d), w, (int) Math.min(h, bottom * d))));
    }

    private static final class TwoColours extends Drawable {
        private final Paint top = new Paint(), bottom = new Paint();

        TwoColours(int t, int b) {
            top.setColor(t);
            bottom.setColor(b);
        }

        @Override
        public void draw(Canvas c) {
            Rect r = getBounds();
            c.drawRect(r.left, r.top, r.right, r.centerY(), top);
            c.drawRect(r.left, r.centerY(), r.right, r.bottom, bottom);
        }

        @Override
        public void setAlpha(int a) {
        }

        @Override
        public void setColorFilter(ColorFilter f) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }

    /** Dark or light mode was switched while the app is open: tell the screens, without losing the connection. */
    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        boolean dark = (c.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (web != null) web.evaluateJavascript("document.documentElement.setAttribute('data-theme','" + (dark ? "dark" : "light") + "')", null);
    }

    /** Back first closes an open list or name field; otherwise it leaves the app. */
    private void back() {
        if (web == null || cover != null) { finish(); return; }
        web.evaluateJavascript("!!(window.inowerBack&&inowerBack())", r -> { if (!"true".equals(r)) finish(); });
    }

    @SuppressLint("GestureBackNavigation")
    @Override
    public void onBackPressed() {
        back();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] answers) {
        if (bt != null) bt.answered(code, answers);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (bt != null) bt.returned(code, result);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (bt != null) bt.resumed();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (bt != null) bt.end();
        frame.removeAllViews();
        if (web != null) web.destroy();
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
        public void onPageFinished(WebView v, String url) {
            v.postVisualStateCallback(1, new WebView.VisualStateCallback() {
                @Override
                public void onComplete(long id) {
                    uncover();
                }
            });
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
