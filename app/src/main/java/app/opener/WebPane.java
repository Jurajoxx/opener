package app.opener;

import android.content.Context;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** Renders HTML, or SVG that needs a full browser engine. No scripts, no network, no file access. */
final class WebPane extends Pane {
    private final WebView web;

    WebPane(Context c, String text, boolean svg) {
        web = new WebView(c);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(false);
        s.setBlockNetworkLoads(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return true; // links go nowhere
            }
        });
        web.loadDataWithBaseURL(null, text, svg ? "image/svg+xml" : "text/html", "utf-8", null);
        view = web;
        info = "Browser engine, offline";
    }

    @Override void close() {
        web.clearCache(true);
        web.destroy();
    }
}
