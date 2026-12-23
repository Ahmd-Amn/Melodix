package app.melodix;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

public final class AccountActivity extends Activity {
    private static final String SIGN_IN =
            "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com%2F";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable timeout = this::showError;
    private final Runnable checkSession = new Runnable() {
        @Override
        public void run() {
            if (!complete(lastSignInPage)) main.postDelayed(this, 500);
        }
    };
    private String initialSession;
    private String lastSignInPage = SIGN_IN;
    private WebView signIn;
    private ProgressBar progress;
    private TextView status;
    private Button retry;
    private boolean failed;
    private boolean connected;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        initialSession = MusicAccount.sessionCredential();
        var root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.canvas));
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            var edges = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            return insets;
        });
        var toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(16), dp(8), dp(8), dp(8));
        toolbar.setBackgroundColor(getColor(R.color.panel));
        var title = new TextView(this);
        title.setText(R.string.connect_account);
        title.setTextColor(getColor(R.color.text_primary));
        title.setTextSize(19);
        title.setTypeface(null, Typeface.BOLD);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        var close = new Button(this, null, android.R.attr.borderlessButtonStyle);
        close.setText(R.string.close);
        close.setTextColor(getColor(R.color.accent_active));
        close.setMinHeight(dp(48));
        close.setOnClickListener(view -> finish());
        toolbar.addView(close);
        root.addView(toolbar);

        var feedback = new LinearLayout(this);
        feedback.setGravity(Gravity.CENTER_VERTICAL);
        feedback.setPadding(dp(16), 0, dp(8), 0);
        status = new TextView(this);
        status.setTextColor(getColor(R.color.text_secondary));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(0, dp(10), 0, dp(10));
        feedback.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        retry = new Button(this, null, android.R.attr.borderlessButtonStyle);
        retry.setText(R.string.retry_connection);
        retry.setTextColor(getColor(R.color.accent_active));
        retry.setMinHeight(dp(48));
        retry.setOnClickListener(view -> loadSignIn());
        feedback.addView(retry);
        root.addView(feedback);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(getColor(R.color.accent_active)));
        progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));

        signIn = new WebView(this);
        signIn.getSettings().setJavaScriptEnabled(true);
        signIn.getSettings().setDomStorageEnabled(true);
        signIn.getSettings().setAllowFileAccess(false);
        signIn.getSettings().setAllowContentAccess(false);
        signIn.getSettings().setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        signIn.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return request.isForMainFrame() && !isSignInHost(request.getUrl());
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                lastSignInPage = url;
                if (!complete(url) && !failed) showLoading();
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                pageReady(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady(url);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) showError();
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                if (request.isForMainFrame()) showError();
            }
        });
        root.addView(signIn, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        loadSignIn();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void loadSignIn() {
        failed = false;
        showLoading();
        signIn.loadUrl(SIGN_IN);
    }

    private void showLoading() {
        status.setText(R.string.opening_google_sign_in);
        progress.setVisibility(View.VISIBLE);
        retry.setVisibility(View.GONE);
        main.removeCallbacks(timeout);
        main.postDelayed(timeout, 15_000);
    }

    private void showError() {
        if (failed || connected || isFinishing()) return;
        failed = true;
        main.removeCallbacks(timeout);
        progress.setVisibility(View.GONE);
        status.setText(R.string.sign_in_load_failed);
        retry.setVisibility(View.VISIBLE);
    }

    private void pageReady(String url) {
        if (signIn == null || complete(url) || failed || !url.equals(signIn.getUrl())) return;
        main.removeCallbacks(timeout);
        progress.setVisibility(View.GONE);
        status.setText(R.string.sign_in_on_google);
    }

    private boolean complete(String url) {
        if (connected || isFinishing()) return true;
        Uri page = Uri.parse(url);
        if (!isSignInHost(page) || !shouldFinishSignIn("music.youtube.com".equals(page.getHost()),
                initialSession, MusicAccount.sessionCredential())) return false;
        connected = true;
        main.removeCallbacks(timeout);
        main.removeCallbacks(checkSession);
        java.util.concurrent.CompletableFuture.runAsync(() -> CookieManager.getInstance().flush());
        setResult(RESULT_OK);
        finish();
        return true;
    }

    static boolean shouldFinishSignIn(boolean musicPage, String initial, String current) {
        return current != null && (musicPage || !current.equals(initial));
    }

    @Override
    protected void onStart() {
        super.onStart();
        main.post(checkSession);
    }

    @Override
    protected void onStop() {
        main.removeCallbacks(checkSession);
        super.onStop();
    }

    private static boolean isSignInHost(Uri uri) {
        String host = uri.getHost();
        return "https".equals(uri.getScheme()) && uri.getUserInfo() == null
                && (uri.getPort() == -1 || uri.getPort() == 443)
                && ("accounts.google.com".equals(host) || "music.youtube.com".equals(host)
                || "accounts.youtube.com".equals(host) || "www.youtube.com".equals(host) || "consent.google.com".equals(host)
                || "consent.youtube.com".equals(host));
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(timeout);
        main.removeCallbacks(checkSession);
        if (signIn != null) {
            signIn.stopLoading();
            ((LinearLayout) signIn.getParent()).removeView(signIn);
            signIn.destroy();
            signIn = null;
        }
        super.onDestroy();
    }
}
