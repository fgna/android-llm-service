"""Loopback-only experimental OpenCode chat bridge. Synthetic testing only."""
import argparse
import json
import subprocess
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

MAX_BODY = 262144

def validate(data, model):
    if not isinstance(data, dict) or set(data) - {"model", "messages", "stream"}:
        raise ValueError("Unsupported request fields")
    if data.get("model") != model or data.get("stream", False) is not False:
        raise ValueError("Unsupported model or streaming")
    messages = data.get("messages")
    if not isinstance(messages, list) or len(messages) != 1:
        raise ValueError("Expected one assembled prompt")
    msg = messages[0]
    if not isinstance(msg, dict) or set(msg) != {"role", "content"} or msg["role"] != "user":
        raise ValueError("Expected one user message")
    prompt = msg["content"]
    if not isinstance(prompt, str) or not prompt.strip() or "\x00" in prompt:
        raise ValueError("Invalid prompt")
    return prompt

def parse_output(output):
    parts = []
    for line in output.splitlines():
        event = json.loads(line)
        kind = event.get("type")
        if kind in {"error", "tool_use", "tool_call"}:
            raise RuntimeError("OpenCode reported an error or tool event")
        if kind == "text":
            part = event.get("part", {})
            if part.get("type") != "text" or not isinstance(part.get("text"), str):
                raise RuntimeError("Unexpected text event")
            parts.append(part["text"])
    text = "".join(parts).strip()
    if not text:
        raise RuntimeError("No OpenCode text output")
    return text

def generate(prompt, model, workspace, timeout, runner=subprocess.run):
    result = runner(
        ["opencode", "run", "--model", model, "--agent", "chat-only",
         "--format", "json", "--", prompt],
        cwd=workspace, stdin=subprocess.DEVNULL, capture_output=True,
        text=True, timeout=timeout, check=True,
    )
    return parse_output(result.stdout)

def handler(model, workspace, timeout):
    lock = threading.Lock()
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass
        def reply(self, status, payload):
            body = json.dumps(payload).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        def do_GET(self):
            if self.path == "/v1/models":
                self.reply(200, {"data": [{"id": model}]})
            else:
                self.reply(404, {"error": "Not found"})
        def do_POST(self):
            if self.path != "/v1/chat/completions":
                self.reply(404, {"error": "Not found"})
                return
            try:
                size = int(self.headers.get("Content-Length", "0"))
                if not 0 < size <= MAX_BODY:
                    raise ValueError("Invalid body size")
                prompt = validate(json.loads(self.rfile.read(size)), model)
            except (ValueError, UnicodeError):
                self.reply(400, {"error": "Invalid or unsupported request"})
                return
            if not lock.acquire(blocking=False):
                self.reply(503, {"error": "Bridge busy"})
                return
            try:
                text = generate(prompt, model, workspace, timeout)
                self.reply(200, {"model": model, "choices": [{"message": {"role": "assistant", "content": text}}]})
            except subprocess.TimeoutExpired:
                self.reply(504, {"error": "OpenCode timeout"})
            except (OSError, ValueError, RuntimeError, subprocess.SubprocessError):
                self.reply(502, {"error": "OpenCode generation failed"})
            finally:
                lock.release()
    return Handler

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", required=True)
    parser.add_argument("--workspace", required=True, type=Path)
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--timeout", type=int, default=90)
    parser.add_argument("--synthetic-only", action="store_true", required=True)
    args = parser.parse_args()
    if not args.workspace.is_dir() or not 1 <= args.timeout <= 110 or "/" not in args.model or args.model.startswith("-"):
        parser.error("Invalid workspace, timeout or provider/model")
    with ThreadingHTTPServer(("127.0.0.1", args.port), handler(args.model, args.workspace.resolve(), args.timeout)) as server:
        server.serve_forever()

if __name__ == "__main__":
    main()
