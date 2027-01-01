"""Agent server. PC par chalaiye (Python 3.9+ aur Docker chahiye).
   export ANTHROPIC_API_KEY=...   phir   python3 agent.py
Agent apni instructions (prompt.txt) sudharta hai; naya version tabhi
rakha jata hai jab tests ka score badhe."""
import json, os, pathlib, secrets, subprocess, threading, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = pathlib.Path(__file__).parent
PROMPT = HERE / "prompt.txt"
DEFAULT = "You are a Python coding agent. Reply with only Python code, no markdown."
MODEL = os.environ.get("MODEL", "claude-sonnet-5-6")
LOCK = threading.Lock()

# (task, test). HIDDEN tasks improver ko kabhi nahi dikhte.
TRAIN = [
    ("Write roman(n) converting 1..3999 to a Roman numeral.",
     "assert roman(1994)=='MCMXCIV'; assert roman(4)=='IV'"),
    ("Write merge(intervals) merging overlapping or touching [start,end] lists.",
     "assert merge([[5,6],[1,3],[3,4]])==[[1,4],[5,6]]; assert merge([])==[]"),
    ("Write calc(s) evaluating + - * / and parentheses without eval.",
     "assert calc('2*(3+4)-6/2')==11; assert calc('-3+5')==2"),
]
HIDDEN = [
    ("Write is_balanced(s) for the brackets ()[]{} ignoring other characters.",
     "assert is_balanced('a[(b)]{}'); assert not is_balanced('(]')"),
    ("Write rle(s) returning run-length encoding like 'a3b1'.",
     "assert rle('aaab')=='a3b1'; assert rle('')==''"),
]

def ask(system, user):
    req = urllib.request.Request(
        "https://api.anthropic.com/v1/messages",
        json.dumps({"model": MODEL, "max_tokens": 4000, "system": system,
                    "messages": [{"role": "user", "content": user}]}).encode(),
        {"x-api-key": os.environ["ANTHROPIC_API_KEY"],
         "anthropic-version": "2023-06-01", "content-type": "application/json"})
    with urllib.request.urlopen(req, timeout=300) as r:
        data = json.load(r)
    text = "".join(b.get("text", "") for b in data["content"]).strip()
    if text.startswith("```"):
        text = text.split("\n", 1)[1].rsplit("```", 1)[0]
    return text

def sandbox(code):
    """Model ka code sirf bina network wale Docker container mein chalta hai."""
    name = "agent-" + secrets.token_hex(4)
    cmd = ["docker", "run", "--rm", "-i", "--name", name, "--network", "none",
           "--memory", "256m", "--cpus", "1", "--pids-limit", "64", "--read-only",
           "python:3.12-slim", "timeout", "20", "python", "-"]
    try:
        p = subprocess.run(cmd, input=code, text=True, capture_output=True, timeout=60)
        return p.returncode, (p.stdout + p.stderr)[-3000:]
    except subprocess.TimeoutExpired:
        subprocess.run(["docker", "rm", "-f", name], capture_output=True)
        return 1, "timeout"

def score(prompt, tasks):
    passed, failures = 0, []
    for task, test in tasks:
        code = ask(prompt, task)
        mark = secrets.token_hex(8)
        rc, log = sandbox(f"{code}\n{test}\nprint('{mark}')\n")
        if rc == 0 and mark in log:
            passed += 1
        else:
            failures.append(f"Task: {task}\nCode:\n{code}\nError:\n{log}")
    return passed, failures

def current():
    return PROMPT.read_text() if PROMPT.exists() else DEFAULT

def improve():
    old = current()
    train, failures = score(old, TRAIN)
    if not failures:
        return f"Sab train tasks pass ({train}/{len(TRAIN)}). Aur mushkil tasks jodiye."
    new = ask("You improve the system prompt of a coding agent. Reply with only the new prompt.",
              f"Current prompt:\n{old}\n\nFailures:\n" + "\n\n".join(failures))
    new_train, _ = score(new, TRAIN)
    if new_train > train and score(new, HIDDEN)[0] >= score(old, HIDDEN)[0]:
        (HERE / f"prompt.{secrets.token_hex(3)}.bak").write_text(old)
        PROMPT.write_text(new)
        return f"Improve hua: {train} se {new_train}\n\n{new}"
    return f"Naya version reject hua (purana {train}, naya {new_train})."

TOKEN = secrets.token_hex(8)

class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        if not secrets.compare_digest(self.headers.get("X-Token", "").encode(), TOKEN.encode()):
            return self.reply(403, "Galat token")
        body = self.rfile.read(min(int(self.headers.get("Content-Length", 0)), 20000)).decode()
        if not LOCK.acquire(blocking=False):
            return self.reply(429, "Agent abhi busy hai")
        try:
            if self.path == "/improve":
                out = improve()
            elif self.path == "/run" and body.strip():
                code = ask(current(), body)
                out = f"{code}\n\n--- output ---\n{sandbox(code)[1]}"
            else:
                return self.reply(400, "Task likhiye")
            self.reply(200, out)
        except Exception as e:
            self.reply(500, f"Error: {e}")
        finally:
            LOCK.release()

    def reply(self, status, text):
        data = text.encode()
        self.send_response(status)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

if __name__ == "__main__":
    print("Token:", TOKEN, " Port: 8000")
    ThreadingHTTPServer(("0.0.0.0", 8000), Handler).serve_forever()
