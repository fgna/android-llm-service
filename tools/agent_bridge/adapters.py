"""Versioned, bounded CLI adapters. No provider SDK, shell, workspace or session API."""
import json
import os
import re
import selectors
import signal
import subprocess
import tempfile
import time
from pathlib import Path
from .proxy import provider_proxy

ADAPTER_VERSION = 1
# Verified locally with --version and --help; genuine provider runs are a separate evidence gate.
VERSIONS = {"codex": "0.162.1", "claude": "2.1.358", "opencode": "1.19.6"}
MAX_OUTPUT = 262144
SYNTHETIC_PROMPT = "Reply with OK."


class Failure(Exception):
    def __init__(self, code):
        self.code = code
        super().__init__(code)


def classify(text):
    text = text.lower()
    if any(s in text for s in ("insufficient_quota", "rate_limit", "quota", "429")):
        return "QUOTA_EXCEEDED"
    if any(s in text for s in ("subscription", "entitlement", "billing", "credit balance", "payment")):
        return "ENTITLEMENT_REQUIRED"
    if "bwrap:" in text or "operation not permitted" in text:
        return "ISOLATION_REQUIRED"
    if "no such file or directory" in text:
        return "ENGINE_UNAVAILABLE"
    if any(s in text for s in ("invalid_api_key", "authentication", "unauthorized", "login", "401")):
        return "AUTH_REQUIRED"
    return "RUNTIME_FAILURE"


def validate_request(data):
    if not isinstance(data, dict) or set(data) - {"model", "engine", "messages", "stream", "capabilities"}:
        raise Failure("INVALID_REQUEST")
    if data.get("engine") not in VERSIONS or not isinstance(data.get("model"), str):
        raise Failure("ENGINE_UNAVAILABLE")
    if data.get("capabilities", []) != [] or type(data.get("stream", False)) is not bool:
        raise Failure("INVALID_REQUEST")
    messages = data.get("messages")
    if not isinstance(messages, list) or len(messages) != 1 or not isinstance(messages[0], dict) or set(messages[0]) != {"role", "content"} or messages[0]["role"] != "user":
        raise Failure("INVALID_REQUEST")
    prompt = messages[0]["content"]
    if not isinstance(prompt, str) or not prompt.strip() or "\0" in prompt or len(prompt.encode()) > 32768:
        raise Failure("INVALID_REQUEST")
    return data["engine"], data["model"], prompt, data.get("stream", False)


def parse_output(engine, output):
    parts = []
    completed = False
    try:
        for line in output.splitlines():
            event = json.loads(line)
            kind = event.get("type")
            if kind in {"error", "turn.failed", "tool_use", "tool_call"}:
                raise Failure(classify(json.dumps(event)))
            if engine == "codex":
                item = event.get("item", {})
                if item and item.get("type") not in {"agent_message", "reasoning", "plan_update"}:
                    raise Failure("RUNTIME_FAILURE")
                if kind == "item.completed" and item.get("type") == "agent_message":
                    parts.append(item["text"])
                completed |= kind == "turn.completed"
            elif engine == "claude":
                if event.get("is_error") or kind == "result" and event.get("subtype") != "success":
                    raise Failure(classify(json.dumps(event)))
                if kind == "result":
                    parts.append(event["result"])
                    completed = True
            elif kind not in {"text", "step_start", "step_finish", "reasoning"}:
                raise Failure("RUNTIME_FAILURE")
            elif kind == "text":
                part = event["part"]
                if part.get("type") != "text":
                    raise Failure("RUNTIME_FAILURE")
                parts.append(part["text"])
                completed = True
        text = "".join(parts).strip()
        if not completed or not text:
            raise Failure("RUNTIME_FAILURE")
        return text
    except (ValueError, KeyError, TypeError, AttributeError):
        raise Failure("RUNTIME_FAILURE") from None


def bounded_run(command, prompt, env, timeout, cancelled=lambda: False):
    """Drain both pipes with a shared cap; kill the entire process group on every exit path."""
    with subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                          env=env, start_new_session=True) as process:
        output, errors = bytearray(), bytearray()
        deadline = time.monotonic() + timeout
        try:
            # Requests are capped at 32KiB. Use nonblocking IO for stdin too (a stalled CLI cannot block cancellation).
            with selectors.DefaultSelector() as selector:
                for pipe, target in ((process.stdout, output), (process.stderr, errors)):
                    os.set_blocking(pipe.fileno(), False)
                    selector.register(pipe, selectors.EVENT_READ, target)
                os.set_blocking(process.stdin.fileno(), False)
                pending = memoryview(prompt.encode())
                selector.register(process.stdin, selectors.EVENT_WRITE, None)
                while selector.get_map():
                    if cancelled():
                        raise Failure("CANCELLED")
                    if time.monotonic() > deadline:
                        raise Failure("TIMEOUT")
                    for key, _ in selector.select(0.05):
                        if key.data is None:
                            try:
                                count = os.write(key.fd, pending) if pending else 0
                                pending = pending[count:]
                            except BrokenPipeError:
                                pending = pending[:0]
                            if not pending:
                                selector.unregister(key.fileobj)
                                key.fileobj.close()
                        else:
                            chunk = os.read(key.fd, 8192)
                            if not chunk:
                                selector.unregister(key.fileobj)
                            else:
                                key.data.extend(chunk)
                                if len(output) + len(errors) > MAX_OUTPUT:
                                    raise Failure("OUTPUT_LIMIT")
            while process.poll() is None:
                if cancelled():
                    raise Failure("CANCELLED")
                if time.monotonic() > deadline:
                    raise Failure("TIMEOUT")
                time.sleep(0.02)
            if process.returncode:
                raise Failure(classify(errors.decode(errors="replace") + output.decode(errors="replace")))
            return output.decode("utf-8")
        finally:
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            process.wait()


class Adapter:
    def __init__(self, engine, model, version, executable):
        if engine not in VERSIONS:
            raise Failure("ENGINE_UNAVAILABLE")
        if version != VERSIONS[engine]:
            raise Failure("VERSION_UNSUPPORTED")
        if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._:/-]{0,199}", model):
            raise Failure("INVALID_REQUEST")
        if not executable.startswith("/opt/agent-cli/") or ".." in Path(executable).parts:
            raise Failure("ISOLATION_REQUIRED")
        self.engine, self.model, self.version, self.executable = engine, model, version, executable

    def command(self):
        if self.engine == "codex":
            return [self.executable, "-a", "never", "exec", "--model", self.model, "--json", "--ephemeral",
                    "--ignore-user-config", "--ignore-rules", "--skip-git-repo-check", "--sandbox", "read-only",
                    "-c", "features.shell_tool=false", "-c", "features.unified_exec=false", "-c", "features.multi_agent=false",
                    "-c", "features.skill_search=false", "-c", "features.tool_suggest=false", "-c", 'web_search="disabled"', "-"]
        if self.engine == "claude":
            return [self.executable, "--print", "--model", self.model, "--output-format", "json", "--tools", "",
                    "--strict-mcp-config", "--mcp-config", '{"mcpServers":{}}', "--setting-sources", "",
                    "--safe-mode", "--disable-slash-commands", "--no-session-persistence", "--permission-mode", "dontAsk"]
        # stdin is consumed by `run`; no prompt appears in argv or process listings.
        return [self.executable, "run", "--pure", "--model", self.model, "--agent", "chat-only", "--format", "json"]

    def sandbox_command(self, state, auth):
        cmd = ["/usr/bin/bwrap", "--die-with-parent", "--new-session", "--unshare-user", "--unshare-pid",
               "--unshare-ipc", "--unshare-uts", "--unshare-net", "--cap-drop", "ALL", "--clearenv",
               "--ro-bind", "/usr", "/usr", "--ro-bind", "/opt/agent-cli", "/opt/agent-cli"]
        for folder in ("/lib", "/lib64", "/bin", "/etc/ssl/certs", "/etc/resolv.conf", "/etc/hosts", "/etc/nsswitch.conf"):
            if Path(folder).exists():
                cmd += ["--ro-bind", folder, folder]
        cmd += ["--proc", "/proc", "--dev", "/dev", "--tmpfs", "/tmp", "--bind", state, "/state",
                "--dir", "/work", "--chdir", "/work", "--setenv", "PATH", "/usr/bin:/bin",
                "--setenv", "HOME", "/state", "--setenv", "XDG_CONFIG_HOME", "/state/config",
                "--setenv", "XDG_DATA_HOME", "/state/data", "--setenv", "XDG_CACHE_HOME", "/state/cache"]
        # These are dedicated service credentials, provisioned by the owner; never developer config.
        # Credential env is injected via a tiny launcher inside the sandbox, not passed on the command line.
        cmd += ["--ro-bind", auth, "/auth.json",
                "--ro-bind", str(Path(state) / "proxy.sock"), "/proxy.sock", "--ro-bind", str(Path(__file__).with_name("launch.py")), "/launch.py",
                "/usr/bin/python3", "/launch.py", self.engine, *self.command()]
        return cmd

    def run(self, prompt, credentials, cancelled=lambda: False, version_only=False, provider_hosts=(), auth_only=False):
        if Path(credentials).stat().st_mode & 0o077:
            raise Failure("ISOLATION_REQUIRED")
        auth = json.loads(Path(credentials).read_text())
        allowed = {"codex": {"OPENAI_API_KEY", "codex_auth"}, "claude": {"ANTHROPIC_API_KEY", "CLAUDE_CODE_OAUTH_TOKEN"},
                   "opencode": {"OPENAI_API_KEY", "ANTHROPIC_API_KEY", "opencode_auth"}}[self.engine]
        with tempfile.TemporaryDirectory(prefix="agent-request-") as state:
            Path(state, "config").mkdir()
            if self.engine == "opencode":
                Path(state, "config", "opencode").mkdir()
                Path(state, "config", "opencode", "opencode.json").write_text(json.dumps({
                    "permission": {"*": "deny"}, "plugin": [], "mcp": {},
                    "agent": {"chat-only": {"mode": "primary", "model": self.model, "permission": {"*": "deny"}}}
                }))
            credential_file = Path(state, "credentials.json")
            credential_file.write_text(json.dumps({key: value for key, value in auth.items() if key in allowed}))
            credential_file.chmod(0o600)
            command = self.sandbox_command(state, str(credential_file))
            if auth_only:
                probe = {"codex": ["login", "status"], "claude": ["auth", "status"], "opencode": ["auth", "list"]}[self.engine]
                command = command[:-len(self.command())] + [self.executable, *probe]
            elif version_only:
                command = command[:-len(self.command())] + [self.executable, "--version"]
            with provider_proxy(str(Path(state, "proxy.sock")), set(provider_hosts)):
                result = bounded_run(command, "" if version_only or auth_only else prompt, {"PATH": "/usr/bin:/bin"}, 5 if version_only or auth_only else 90, cancelled)
            if auth_only:
                return "configured_unverified"
            if version_only:
                if re.search(r"(?<![\d.])" + re.escape(self.version) + r"(?![\d.])", result) is None:
                    raise Failure("VERSION_UNSUPPORTED")
                return self.version
            return parse_output(self.engine, result)
