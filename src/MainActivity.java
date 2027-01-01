package com.example.agent;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.json.*;

public class MainActivity extends Activity {
    private static final String DEFAULT_PROMPT =
        "You are a JavaScript coding agent. Reply with only plain JavaScript, no markdown. "
        + "The code runs in a Web Worker with no network or DOM. Show results with console.log.";

    // {task, test}. HIDDEN tasks improver ko kabhi nahi dikhaye jaate.
    private static final String[][] TRAIN = {
        {"Write roman(n) converting 1..3999 to a Roman numeral.",
         "eq(roman(1994),'MCMXCIV'); eq(roman(4),'IV')"},
        {"Write merge(list) merging overlapping or touching [start,end] intervals, sorted.",
         "eq(merge([[5,6],[1,3],[3,4]]),[[1,4],[5,6]]); eq(merge([]),[])"},
        {"Write calc(s) evaluating + - * / , unary minus and parentheses without eval or Function.",
         "eq(calc('2*(3+4)-6/2'),11); eq(calc('-3+5'),2); eq(calc('-(2+3)*-2'),10)"},
    };
    private static final String[][] HIDDEN = {
        {"Write isBalanced(s) checking ()[]{} and ignoring other characters.",
         "eq(isBalanced('a[(b)]{}'),true); eq(isBalanced('(]'),false)"},
        {"Write rle(s) returning run-length encoding like 'a3b1'.",
         "eq(rle('aaab'),'a3b1'); eq(rle(''),'')"},
    };

    private EditText key, model, task;
    private TextView out;
    private Button run, improve;
    private WebView sandbox;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getPreferences(MODE_PRIVATE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(32, 32, 32, 32);
        key = field(box, "Gemini API key yahan paste karein");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        model = field(box, "Model");
        task = field(box, "Task likhiye, jaise: 1 se 100 tak prime numbers");
        run = button(box, "Task chalao");
        improve = button(box, "Agent ko behtar karo");
        out = new TextView(this);
        out.setTextIsSelectable(true);
        box.addView(out);

        sandbox = new WebView(this);
        sandbox.getSettings().setJavaScriptEnabled(true);
        sandbox.getSettings().setBlockNetworkLoads(true);
        sandbox.getSettings().setAllowFileAccess(false);
        sandbox.getSettings().setAllowContentAccess(false);
        try (InputStream in = getAssets().open("sandbox.html")) {
            sandbox.loadDataWithBaseURL("https://sandbox.invalid/", read(in), "text/html", "UTF-8", null);
        } catch (IOException e) {
            out.setText("Error: " + e);
        }
        box.addView(sandbox, 1, 1);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);

        key.setText(prefs.getString("key", ""));
        model.setText(prefs.getString("model", "gemini-3.8-flash"));
        run.setOnClickListener(v -> start(false));
        improve.setOnClickListener(v -> start(true));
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

    private void start(boolean improving) {
        String k = key.getText().toString().trim();
        String m = model.getText().toString().trim();
        String t = task.getText().toString().trim();
        if (k.isEmpty() || (!improving && t.isEmpty())) {
            out.setText(k.isEmpty() ? "Pehle API key daaliye." : "Pehle task likhiye.");
            return;
        }
        prefs.edit().putString("key", k).putString("model", m).apply();
        run.setEnabled(false);
        improve.setEnabled(false);
        out.setText("Kaam chal raha hai...");
        new Thread(() -> {
            String result;
            try {
                result = improving ? improve(k, m) : solve(k, m, t);
            } catch (Exception e) {
                result = "Error: " + e.getMessage();
            }
            String shown = result;
            runOnUiThread(() -> {
                out.setText(shown);
                run.setEnabled(true);
                improve.setEnabled(true);
            });
        }).start();
    }

    private void status(String s) {
        runOnUiThread(() -> out.setText(s));
    }

    // Task hal karo; error aaye to 2 baar khud theek karne ki koshish.
    private String solve(String k, String m, String t) throws Exception {
        String prompt = prefs.getString("prompt", DEFAULT_PROMPT);
        String code = ask(k, m, prompt, t);
        JSONObject r = execute(code, "");
        for (int i = 0; i < 2 && !r.getBoolean("ok"); i++) {
            status("Error aaya, agent theek kar raha hai...");
            code = ask(k, m, prompt, t + "\n\nYour code:\n" + code + "\nfailed with:\n" + r.getString("log"));
            r = execute(code, "");
        }
        return "--- Output ---\n" + r.getString("log") + "\n\n--- Code ---\n" + code;
    }

    private int score(String k, String m, String prompt, String[][] tasks, StringBuilder failures)
            throws Exception {
        int passed = 0;
        for (String[] t : tasks) {
            status("Test chal raha hai... " + t[0]);
            String code = ask(k, m, prompt, t[0]);
            JSONObject r = execute(code, t[1]);
            if (r.getBoolean("ok")) passed++;
            else if (failures != null)
                failures.append("Task: " + t[0] + "\nCode:\n" + code + "\nError: " + r.getString("log") + "\n\n");
        }
        return passed;
    }

    // Naya prompt tabhi rakho jab train score badhe aur hidden score na ghate.
    private String improve(String k, String m) throws Exception {
        String old = prefs.getString("prompt", DEFAULT_PROMPT);
        StringBuilder failures = new StringBuilder();
        int before = score(k, m, old, TRAIN, failures);
        if (before == TRAIN.length) return "Saare test pass (" + before + "/" + before + "). Abhi sudharne ko kuch nahi.";
        String next = ask(k, m, "You improve the system prompt of a coding agent. Reply with only the new prompt.",
            "Current prompt:\n" + old + "\n\nFailures:\n" + failures);
        int after = score(k, m, next, TRAIN, null);
        if (after > before && score(k, m, next, HIDDEN, null) >= score(k, m, old, HIDDEN, null)) {
            prefs.edit().putString("prompt", next).apply();
            return "Agent behtar hua: " + before + " se " + after + "\n\n" + next;
        }
        return "Naya version reject hua (purana " + before + ", naya " + after + ").";
    }

    private JSONObject execute(String code, String test) throws Exception {
        String js = "run(" + JSONObject.quote(code) + "," + JSONObject.quote(test) + ")";
        runOnUiThread(() -> sandbox.evaluateJavascript(js, null));
        for (int i = 0; i < 50; i++) {
            Thread.sleep(200);
            CompletableFuture<String> f = new CompletableFuture<>();
            runOnUiThread(() -> sandbox.evaluateJavascript("result", f::complete));
            String v = f.get(5, TimeUnit.SECONDS);
            if (v != null && v.startsWith("{")) return new JSONObject(v);
        }
        return new JSONObject().put("ok", false).put("log", "timeout");
    }

    private String ask(String k, String m, String system, String user) throws Exception {
        JSONObject body = new JSONObject()
            .put("system_instruction", parts(system))
            .put("contents", new JSONArray().put(parts(user).put("role", "user")));
        for (int attempt = 0; ; attempt++) {
            HttpURLConnection c = (HttpURLConnection) new URL(
                "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent").openConnection();
            c.setRequestProperty("x-goog-api-key", k);
            c.setRequestProperty("Content-Type", "application/json");
            c.setConnectTimeout(15000);
            c.setReadTimeout(180000);
            c.setDoOutput(true);
            try (OutputStream os = c.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int status = c.getResponseCode();
            if ((status == 429 || status == 503) && attempt < 3) {
                status("Free limit / server busy. 40 second ruk raha hoon...");
                Thread.sleep(40000);
                continue;
            }
            try (InputStream in = status < 400 ? c.getInputStream() : c.getErrorStream()) {
                String reply = read(in);
                if (status >= 400) throw new IOException("API " + status + ": " + reply);
                JSONArray ps = new JSONObject(reply).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts");
                StringBuilder text = new StringBuilder();
                for (int i = 0; i < ps.length(); i++) text.append(ps.getJSONObject(i).optString("text"));
                return text.toString().trim().replaceAll("^```[a-zA-Z]*\\s*|\\s*```$", "");
            }
        }
    }

    private static JSONObject parts(String text) throws JSONException {
        return new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        for (int n; (n = in.read(chunk)) > 0; ) buf.write(chunk, 0, n);
        return buf.toString("UTF-8");
    }
}
