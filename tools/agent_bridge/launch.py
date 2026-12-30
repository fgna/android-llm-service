"""Runs inside the mount sandbox. Only explicitly supported dedicated credentials are loaded."""
import json
import os
import sys
import socket
import threading
import select
import subprocess
from pathlib import Path

engine, command = sys.argv[1], sys.argv[2:]
auth = json.loads(Path("/auth.json").read_text())
allowed = {"codex": {"OPENAI_API_KEY"}, "claude": {"ANTHROPIC_API_KEY", "CLAUDE_CODE_OAUTH_TOKEN"},
           "opencode": {"OPENAI_API_KEY", "ANTHROPIC_API_KEY"}}[engine]
for key in allowed:
    if isinstance(auth.get(key), str):
        os.environ[key] = auth[key]
if engine == "codex":
    os.environ["CODEX_HOME"] = "/state/codex"
    Path("/state/codex").mkdir()
    if "OPENAI_API_KEY" in auth and "codex_auth" not in auth:
        auth["codex_auth"] = {"OPENAI_API_KEY": auth["OPENAI_API_KEY"]}
    if "codex_auth" in auth:
        Path("/state/codex/auth.json").write_text(json.dumps(auth["codex_auth"]))
if engine == "opencode" and "opencode_auth" in auth:
    folder = Path("/state/data/opencode")
    folder.mkdir(parents=True)
    (folder / "auth.json").write_text(json.dumps(auth["opencode_auth"]))
# The new network namespace has only its private loopback. A fixed local relay forwards CONNECT
# requests over a mount-visible Unix socket to the outside allowlist proxy, never to the host LAN.
def forward(client):
    with client, socket.socket(socket.AF_UNIX) as upstream:
        try:
            upstream.connect("/proxy.sock")
            while True:
                for source in select.select([client, upstream], [], [], 1)[0]:
                    data = source.recv(16384)
                    if not data:
                        return
                    (upstream if source is client else client).sendall(data)
        except OSError:
            return

listener = socket.socket()
listener.bind(("127.0.0.1", 0))
listener.listen(8)
proxy = "http://127.0.0.1:" + str(listener.getsockname()[1])
for key in ("HTTPS_PROXY", "HTTP_PROXY", "https_proxy", "http_proxy"):
    os.environ[key] = proxy
os.environ["NODE_USE_ENV_PROXY"] = "1"

def accept():
    while True:
        client, _ = listener.accept()
        threading.Thread(target=forward, args=(client,), daemon=True).start()
threading.Thread(target=accept, daemon=True).start()
raise SystemExit(subprocess.call(command))
