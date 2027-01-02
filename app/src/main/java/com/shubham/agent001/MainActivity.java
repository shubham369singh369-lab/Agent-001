package com.shubham.agent001;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.WindowManager;
import java.io.InputStream;
import java.util.Scanner;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private WebView web;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return true; // app ke bahar kahin navigate nahi
            }
        });
        web.addJavascriptInterface(new Bridge(), "Android");
        setContentView(web);
        try (InputStream in = getAssets().open("index.html");
             Scanner s = new Scanner(in, "UTF-8").useDelimiter("\\A")) {
            web.loadDataWithBaseURL("https://agent.local/", s.next(), "text/html", "UTF-8", null);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    class Bridge {
        // Key sirf Java mein rehti hai; web page use wapas nahi padh sakta.
        @JavascriptInterface
        public void setKey(String key) {
            getSharedPreferences("p", MODE_PRIVATE).edit().putString("key", key.trim()).apply();
        }

        @JavascriptInterface
        public boolean hasKey() {
            return !key().isEmpty();
        }

        @JavascriptInterface
        public void ask(int id, String model, String json) {
            String k = key();
            new Thread(() -> {
                Gemini.Result r = Gemini.post(Gemini.BASE, model, k, json);
                String js = "onReply(" + id + "," + r.status + "," + JSONObject.quote(r.body) + ")";
                runOnUiThread(() -> {
                    if (!isDestroyed()) web.evaluateJavascript(js, null);
                });
            }).start();
        }

        @JavascriptInterface
        public void busy(boolean on) {
            runOnUiThread(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }

        private String key() {
            return getSharedPreferences("p", MODE_PRIVATE).getString("key", "");
        }

        @JavascriptInterface
        public void copy(String text) {
            ClipboardManager c = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            c.setPrimaryClip(ClipData.newPlainText("agent", text));
        }
    }
}
