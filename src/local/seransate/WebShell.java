package local.seransate;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Build;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** Loads the bundled Serans interface. */
final class WebShell {

    static final String MAIN_PAGE = "file:///android_asset/web/index.html";

    private WebShell() {
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @SuppressWarnings("deprecation")
    static WebView create(Context context, Object bridge, boolean night, int textZoom, Runnable onFirstFrame) {
        WebView view = new WebView(context);
        view.setBackgroundColor(night ? 0xff221c17 : 0xffeee8df);
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        // Android 仍允许从 android_asset 加载 APK 内的页面和动图。
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setBlockNetworkLoads(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setTextZoom(textZoom);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            settings.setAlgorithmicDarkeningAllowed(false);
        }
        view.setWebViewClient(new WebViewClient() {
            private Runnable firstFrame = onFirstFrame;

            @Override
            public boolean shouldOverrideUrlLoading(WebView webView, WebResourceRequest request) {
                return !request.isForMainFrame() || !MAIN_PAGE.equals(request.getUrl().toString());
            }

            @Override
            public void onPageCommitVisible(WebView webView, String url) {
                if (firstFrame != null && MAIN_PAGE.equals(url)) {
                    Runnable callback = firstFrame;
                    firstFrame = null;
                    callback.run();
                }
            }

        });
        view.addJavascriptInterface(bridge, "SeransBridge");
        view.clearCache(true);
        view.loadUrl(MAIN_PAGE);
        return view;
    }
}
