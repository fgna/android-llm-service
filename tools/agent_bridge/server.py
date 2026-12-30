"""Authenticated private HTTPS adapter for the existing /v1 agent contract."""
import argparse
import ipaddress
import json
import os
import select
import ssl
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from tools.opencode_bridge.bridge import authorized, secure
from .adapters import ADAPTER_VERSION, Adapter, Failure, SYNTHETIC_PROMPT, validate_request

MAX_BODY = 65536


def private_json(path):
    path = Path(path)
    if path.stat().st_mode & 0o077:
        raise Failure("ISOLATION_REQUIRED")
    return json.loads(path.read_text())


def listen_address(config):
    # Only an owner-edited numeric private interface may broaden the default loopback bind.
    try:
        address = ipaddress.IPv4Address(config.get("listen", "127.0.0.1"))
    except ipaddress.AddressValueError:
        raise Failure("ISOLATION_REQUIRED") from None
    if not any(address in ipaddress.IPv4Network(network) for network in
               ("127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")):
        raise Failure("ISOLATION_REQUIRED")
    return str(address)


class Host:
    def __init__(self, config):
        if config.get("adapter_version") != ADAPTER_VERSION:
            raise Failure("VERSION_UNSUPPORTED")
        self.config = config
        self.lock = threading.Lock()
        self.adapters = {}
        for profile in config["profiles"]:
            engine, model = profile["engine"], profile["model"]
            adapter = Adapter(engine, model, profile["version"], profile["executable"])
            if (engine, model) in self.adapters:
                raise Failure("INVALID_REQUEST")
            self.adapters[engine, model] = adapter

    def isolated(self):
        # The installed unit supplies the network policy and unprivileged identity; never run outside it.
        return (os.getuid() != 0 and os.environ.get("AGENT_BRIDGE_UNIT") == "1"
                and "/llm-agent-bridge.service" in Path("/proc/self/cgroup").read_text()
                and self.config.get("isolation_verified") is True)

    def models(self):
        result = []
        for (engine, model), adapter in self.adapters.items():
            status = "ready"
            auth_status = "not_checked"
            try:
                if not self.isolated():
                    raise Failure("ISOLATION_REQUIRED")
                auth = private_json(self.config["credentials"])
                known = {"codex": ("OPENAI_API_KEY", "codex_auth"), "claude": ("ANTHROPIC_API_KEY", "CLAUDE_CODE_OAUTH_TOKEN"),
                         "opencode": ("OPENAI_API_KEY", "ANTHROPIC_API_KEY", "opencode_auth")}[engine]
                auth_status = "configured_unverified" if any(auth.get(k) for k in known) else "login_required"
                adapter.run("", self.config["credentials"], version_only=True)
                if auth_status == "login_required":
                    raise Failure("AUTH_REQUIRED")
                try:
                    adapter.run("", self.config["credentials"], auth_only=True, provider_hosts=self.config["provider_hosts"])
                except Failure as failure:
                    if failure.code in {"RUNTIME_FAILURE", "AUTH_REQUIRED"}:
                        raise Failure("AUTH_REQUIRED") from None
                    raise
            except Failure as failure:
                status = failure.code
            except (OSError, ValueError):
                status = "ENGINE_UNAVAILABLE"
            result.append({"id": model, "engine": engine, "model": model, "cli_version": adapter.version,
                           "adapter_version": ADAPTER_VERSION, "status": status, "authentication": auth_status,
                           "entitlement": "not_checked", "synthetic_only": self.config.get("synthetic_only", True),
                           "capabilities": [], "max_enabled_capabilities": 0, "streaming": False})
        return {"data": result}

    def generate(self, data, cancelled):
        engine, model, prompt, stream = validate_request(data)
        adapter = self.adapters.get((engine, model))
        if adapter is None:
            raise Failure("ENGINE_UNAVAILABLE")
        if stream:
            raise Failure("STREAMING_UNSUPPORTED")  # Refuse before invoking a CLI; Android retries buffered mode.
        if not self.isolated():
            raise Failure("ISOLATION_REQUIRED")
        if self.config.get("synthetic_only", True) and prompt != SYNTHETIC_PROMPT:
            raise Failure("SYNTHETIC_ONLY")
        if not self.lock.acquire(blocking=False):
            raise Failure("BUSY")
        try:
            adapter.run("", self.config["credentials"], cancelled, version_only=True)
            text = adapter.run(prompt, self.config["credentials"], cancelled, provider_hosts=self.config["provider_hosts"])
            return {"engine": engine, "model": adapter.model, "cli_version": adapter.version,
                    "choices": [{"message": {"role": "assistant", "content": text}}]}
        finally:
            self.lock.release()


def handler(host, token):
    class Handler(BaseHTTPRequestHandler):
        timeout = 5
        def log_message(self, *_):
            pass
        def reply(self, status, payload):
            body = json.dumps(payload).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        def authenticate(self):
            if self.headers.get("Origin") is not None:
                self.reply(403, {"error": {"code": "TRANSPORT_AUTH_REQUIRED"}})
                return False
            if not authorized(self.headers.get("Authorization"), token):
                self.reply(401, {"error": {"code": "TRANSPORT_AUTH_REQUIRED"}})
                return False
            return True
        def disconnected(self):
            if not select.select([self.connection], [], [], 0)[0]:
                return False
            # No request pipelining; EOF, TLS closure or unexpected extra input cancels this invocation.
            self.connection.settimeout(0.01)
            try:
                self.connection.recv(1)
                return True
            except (TimeoutError, ssl.SSLWantReadError):
                return False
            except OSError:
                return True
            finally:
                self.connection.settimeout(self.timeout)
        def do_GET(self):
            if not self.authenticate():
                return
            if self.path == "/v1/models":
                if not host.lock.acquire(blocking=False):
                    self.reply(503, {"error": {"code": "BUSY"}})
                    return
                try:
                    self.reply(200, host.models())
                finally:
                    host.lock.release()
            else:
                self.reply(404, {"error": {"code": "NOT_FOUND"}})
        def do_POST(self):
            if not self.authenticate():
                return
            try:
                if self.path != "/v1/chat/completions":
                    self.reply(404, {"error": {"code": "NOT_FOUND"}})
                    return
                if self.headers.get("Transfer-Encoding") is not None:
                    raise Failure("INVALID_REQUEST")
                size = int(self.headers.get("Content-Length", "0"))
                if not 0 < size <= MAX_BODY:
                    raise Failure("INVALID_REQUEST")
                data = json.loads(self.rfile.read(size))
                result = host.generate(data, self.disconnected)
                self.reply(200, result)
            except Failure as failure:
                status = {"INVALID_REQUEST": 400, "ENGINE_UNAVAILABLE": 404, "STREAMING_UNSUPPORTED": 422,
                          "BUSY": 503, "TIMEOUT": 504, "QUOTA_EXCEEDED": 429}.get(failure.code, 502)
                self.reply(status, {"error": {"code": failure.code}})
            except (ValueError, UnicodeError):
                self.reply(400, {"error": {"code": "INVALID_REQUEST"}})
            except (OSError, RuntimeError):
                # No CLI stderr, prompt, token, endpoint or credential data in diagnostics or logs.
                try:
                    self.reply(502, {"error": {"code": "RUNTIME_FAILURE"}})
                except OSError:
                    pass
    return Handler


class Server(ThreadingHTTPServer):
    daemon_threads = True
    def handle_error(self, request, client_address):
        pass


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", required=True)
    args = parser.parse_args()
    config = private_json(args.config)
    host = Host(config)
    token_path = Path(config["token_file"])
    if token_path.stat().st_mode & 0o077:
        raise Failure("ISOLATION_REQUIRED")
    token = token_path.read_text().strip()
    if len(token) < 32 or not token.isascii() or any(ch.isspace() for ch in token):
        raise Failure("TRANSPORT_AUTH_REQUIRED")
    with Server((listen_address(config), config.get("port", 8765)), handler(host, token)) as server:
        server.daemon_threads = True
        secure(server, config["tls_cert"], config["tls_key"])
        server.serve_forever()


if __name__ == "__main__":
    try:
        main()
    except (Failure, OSError, ValueError, KeyError) as failure:
        raise SystemExit(failure.code if isinstance(failure, Failure) else "Host configuration unavailable") from None
