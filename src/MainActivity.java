package com.example.agent;

import android.app.Activity;
import android.os.Bundle;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    private EditText url, token, task;
    private TextView out;
    private Button run, improve;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(32, 32, 32, 32);
        url = field(box, "Server URL, jaise http://192.168.1.5:8000");
        token = field(box, "Token");
        task = field(box, "Task likhiye");
        run = button(box, "Run task");
        improve = button(box, "Improve agent");
        out = new TextView(this);
        out.setTextIsSelectable(true);
        box.addView(out);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);

        url.setText(getPreferences(MODE_PRIVATE).getString("url", ""));
        token.setText(getPreferences(MODE_PRIVATE).getString("token", ""));
        run.setOnClickListener(v -> send("/run", task.getText().toString()));
        improve.setOnClickListener(v -> send("/improve", ""));
    }

    private EditText field(LinearLayout box, String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        box.addView(e);
        return e;
    }

    private Button button(LinearLayout box, String label) {
        Button b = new Button(this);
        b.setText(label);
        box.addView(b);
        return b;
    }

    private void send(String path, String body) {
        String base = url.getText().toString().trim();
        String key = token.getText().toString().trim();
        getPreferences(MODE_PRIVATE).edit().putString("url", base).putString("token", key).apply();
        run.setEnabled(false);
        improve.setEnabled(false);
        out.setText("Kaam chal raha hai...");
        new Thread(() -> {
            String result;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
                c.setRequestMethod("POST");
                c.setRequestProperty("X-Token", key);
                c.setConnectTimeout(10000);
                c.setReadTimeout(900000);
                c.setDoOutput(true);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(body.getBytes(StandardCharsets.UTF_8));
                }
                InputStream in = c.getResponseCode() < 400 ? c.getInputStream() : c.getErrorStream();
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                for (int n; (n = in.read(chunk)) > 0; ) buf.write(chunk, 0, n);
                result = buf.toString("UTF-8");
            } catch (Exception e) {
                result = "Error: " + e;
            }
            String shown = result;
            runOnUiThread(() -> {
                out.setText(shown);
                run.setEnabled(true);
                improve.setEnabled(true);
            });
        }).start();
    }
}
