package com.shubham.agent001;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

/** Sirf network call. Request banana aur jawab padhna index.html mein hai. */
final class Gemini {
    static final String BASE = "https://generativelanguage.googleapis.com/v1beta/models/";

    static final class Result {
        final int status;
        final String body;
        Result(int status, String body) { this.status = status; this.body = body; }
    }

    static Result post(String base, String model, String key, String json) {
        if (!model.matches("[a-zA-Z0-9._-]+")) return new Result(0, "Model ka naam galat hai");
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(base + model + ":generateContent").openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(20000);
            c.setReadTimeout(180000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("x-goog-api-key", key);
            try (OutputStream o = c.getOutputStream()) {
                o.write(json.getBytes(StandardCharsets.UTF_8));
            }
            int status = c.getResponseCode();
            return new Result(status, read(status < 400 ? c.getInputStream() : c.getErrorStream()));
        } catch (IOException | IllegalArgumentException e) {
            return new Result(0, "Network error: " + e.getClass().getSimpleName());
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static String read(InputStream in) {
        if (in == null) return "";
        try (Scanner s = new Scanner(in, "UTF-8").useDelimiter("\\A")) {
            return s.hasNext() ? s.next() : "";
        }
    }
}
