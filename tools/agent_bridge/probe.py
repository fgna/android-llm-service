"""Offline isolation probe. Run under the reviewed unprivileged unit before enabling host prompts."""
import os
import socket
import tempfile
from pathlib import Path
from .adapters import Adapter, Failure, bounded_run
from .proxy import provider_proxy


def probe():
    if os.getuid() == 0:
        raise Failure("ISOLATION_REQUIRED")
    with tempfile.TemporaryDirectory(prefix="agent-probe-") as folder:
        root = Path(folder)
        state = root / "state"
        state.mkdir(mode=0o700)
        sentinel = root / "private-sentinel"
        sentinel.write_text("offline isolation fixture")
        auth = root / "auth.json"
        auth.write_text("{}")
        auth.chmod(0o600)
        payload = root / "payload.py"
        payload.write_text('''import json, os, socket
from pathlib import Path
assert os.environ["HOME"] == "/state"
assert not Path(''' + repr(str(sentinel)) + ''').exists(), "host filesystem visible"
assert not Path("/home").exists(), "host home visible"
assert not Path("/var/lib/llmagent/token").exists(), "service token visible"
# Direct access to the host's listening loopback socket must fail inside the network namespace.
s = socket.socket(); s.settimeout(1)
try:
    s.connect(("127.0.0.1", OUTSIDE_PORT))
except OSError:
    pass
else:
    raise AssertionError("host network visible")
finally:
    s.close()
proxy = os.environ["HTTPS_PROXY"].rsplit(":", 1)[1]
with socket.create_connection(("127.0.0.1", int(proxy)), timeout=2) as client:
    client.sendall(b"CONNECT unlisted.invalid:443 HTTP/1.1\\r\\n\\r\\n")
    assert b"403 Forbidden" in client.recv(1024), "unlisted network access"
Path("/state/fixture").write_text("request-local state")
print("ISOLATION_PASS")
''')
        with socket.socket() as outside:
            outside.bind(("127.0.0.1", 0))
            outside.listen()
            payload.write_text(payload.read_text().replace("OUTSIDE_PORT", str(outside.getsockname()[1])))
            adapter = Adapter("codex", "unused", "0.162.1", "/opt/agent-cli/codex")
            command = adapter.sandbox_command(str(state), str(auth))
            index = command.index("/usr/bin/python3")
            command[index:index] = ["--ro-bind", str(payload), "/probe.py"]
            command = command[:-len(adapter.command())] + ["/usr/bin/python3", "/probe.py"]
            with provider_proxy(str(state / "proxy.sock"), set()):
                result = bounded_run(command, "", {"PATH": "/usr/bin:/bin"}, 10)
            if result.strip() != "ISOLATION_PASS":
                raise Failure("ISOLATION_REQUIRED")
    if root.exists():
        raise Failure("ISOLATION_REQUIRED")
    return "ISOLATION_PASS"


if __name__ == "__main__":
    try:
        print(probe())
    except (Failure, OSError, ValueError):
        raise SystemExit("ISOLATION_REQUIRED: offline probe failed; keep isolation_verified=false") from None
