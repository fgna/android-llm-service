"""Offline contract tests. These fixtures never call a provider or load user credentials."""
import json
import configparser
import os
import subprocess
import sys
import shlex
import tempfile
import threading
import time
import unittest
from pathlib import Path
from tools.agent_bridge.adapters import Adapter, Failure, bounded_run, parse_output, validate_request


class AgentAdapterTest(unittest.TestCase):
    def test_exact_engine_model_and_noninteractive_commands(self):
        for engine, version in (("codex", "0.162.1"), ("claude", "2.1.358"), ("opencode", "1.19.6")):
            adapter = Adapter(engine, "provider/model", version, "/opt/agent-cli/" + engine)
            command = adapter.command()
            self.assertEqual(command[0], "/opt/agent-cli/" + engine)
            self.assertIn("provider/model", command)
            self.assertFalse(any(flag in command for flag in ("--continue", "--resume", "--yolo", "--auto")))
            with self.assertRaises(Failure):
                Adapter(engine, "model", "999.0", command[0])

    def test_request_has_no_client_execution_or_context_controls(self):
        request = {"engine": "codex", "model": "model", "stream": False,
                   "capabilities": [], "messages": [{"role": "user", "content": "$(touch /tmp/no); --resume"}]}
        self.assertEqual(validate_request(request), ("codex", "model", "$(touch /tmp/no); --resume", False))
        for key in ("workspace", "command", "tools", "files", "session", "public_query"):
            with self.subTest(key=key), self.assertRaises(Failure):
                validate_request(dict(request, **{key: "secret"}))
        with self.assertRaises(Failure):
            validate_request(dict(request, capabilities=["web"]))
        with self.assertRaises(Failure):
            validate_request(dict(request, messages=[{"role": "user", "content": "x" * 32769}]))

    def test_output_is_genuine_identified_text_and_tools_are_rejected(self):
        self.assertEqual(parse_output("codex", '\n'.join(map(json.dumps, [
            {"type": "item.completed", "item": {"type": "agent_message", "text": "OK"}}, {"type": "turn.completed"}]))), "OK")
        self.assertEqual(parse_output("claude", json.dumps({"type": "result", "subtype": "success", "result": "OK", "is_error": False})), "OK")
        self.assertEqual(parse_output("opencode", json.dumps({"type": "text", "part": {"type": "text", "text": "OK"}})), "OK")
        for engine, output in (("codex", {"type": "item.started", "item": {"type": "command_execution"}}),
                               ("opencode", {"type": "tool_use"}), ("claude", {"type": "result", "is_error": True})):
            with self.subTest(engine=engine), self.assertRaises(Failure):
                parse_output(engine, json.dumps(output))

    def test_output_timeout_and_cancellation_are_bounded(self):
        env = {"PATH": "/usr/bin:/bin"}
        self.assertEqual(bounded_run([sys.executable, "-c", "import sys; print(sys.stdin.read())"], "fixture", env, 2).strip(), "fixture")
        for program, limit, code in (("import time; time.sleep(10)", 0.1, "TIMEOUT"),
                                     ("print('x'*300000)", 2, "OUTPUT_LIMIT")):
            with self.assertRaises(Failure) as failure:
                bounded_run([sys.executable, "-c", program], "", env, limit)
            self.assertEqual(failure.exception.code, code)
        cancelled = threading.Event()
        cancelled.set()
        with self.assertRaises(Failure) as failure:
            bounded_run([sys.executable, "-c", "import time; time.sleep(10)"], "", env, 5, cancelled.is_set)
        self.assertEqual(failure.exception.code, "CANCELLED")

    def test_provider_errors_are_redacted_and_classified(self):
        for message, code in (("invalid_api_key secret", "AUTH_REQUIRED"), ("insufficient_quota secret", "QUOTA_EXCEEDED"),
                              ("subscription required secret", "ENTITLEMENT_REQUIRED"), ("other secret", "RUNTIME_FAILURE")):
            with self.assertRaises(Failure) as failure:
                bounded_run([sys.executable, "-c", "import sys; sys.stderr.write(sys.argv[1]); sys.exit(1)", message], "", {}, 2)
            self.assertEqual(failure.exception.code, code)
            self.assertNotIn("secret", str(failure.exception))

    def test_sandbox_has_fresh_home_no_host_home_and_no_inherited_credentials(self):
        adapter = Adapter("codex", "model", "0.162.1", "/opt/agent-cli/codex")
        command = adapter.sandbox_command("/tmp/request", "/tmp/auth")
        self.assertIn("--unshare-pid", command)
        self.assertIn("--new-session", command)
        self.assertNotIn(str(Path.home()), command)
        self.assertNotIn("/", command[command.index("--ro-bind") + 1:command.index("--ro-bind") + 3])
        self.assertEqual(command[-1], "-")

class HostProtocolTest(unittest.TestCase):
    def setUp(self):
        from tools.agent_bridge.server import Host
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.credentials = Path(self.folder.name, "auth.json")
        self.credentials.write_text(json.dumps({"OPENAI_API_KEY": "secret-fixture"}))
        self.credentials.chmod(0o600)
        self.host = Host({"adapter_version": 1, "credentials": str(self.credentials), "synthetic_only": True,
                          "provider_hosts": ["api.example:443"], "profiles": [{"engine": "codex", "model": "model",
                          "version": "0.162.1", "executable": "/opt/agent-cli/codex"}]})
        self.request = {"engine": "codex", "model": "model", "messages": [{"role": "user", "content": "Reply with OK."}]}

    def test_isolation_and_synthetic_gate_and_stream_refusal_precede_cli_calls(self):
        from unittest.mock import patch
        with patch.object(Adapter, "run") as run:
            with self.assertRaises(Failure) as failure:
                self.host.generate(self.request, lambda: False)
            self.assertEqual(failure.exception.code, "ISOLATION_REQUIRED")
            self.host.isolated = lambda: True
            with self.assertRaises(Failure) as failure:
                self.host.generate(dict(self.request, messages=[{"role": "user", "content": "private"}]), lambda: False)
            self.assertEqual(failure.exception.code, "SYNTHETIC_ONLY")
            with self.assertRaises(Failure) as failure:
                self.host.generate(dict(self.request, stream=True), lambda: False)
            self.assertEqual(failure.exception.code, "STREAMING_UNSUPPORTED")
            run.assert_not_called()
            run.return_value = "OK"
            result = self.host.generate(self.request, lambda: False)
            self.assertEqual((result["engine"], result["model"], result["choices"][0]["message"]["content"]), ("codex", "model", "OK"))
            self.assertEqual(run.call_count, 2)
            self.assertNotIn("secret-fixture", json.dumps(result))
            self.host.lock.acquire()
            try:
                with self.assertRaises(Failure) as failure:
                    self.host.generate(self.request, lambda: False)
                self.assertEqual(failure.exception.code, "BUSY")
            finally:
                self.host.lock.release()

    def test_http_grants_and_no_secret_diagnostics(self):
        from http.server import ThreadingHTTPServer
        from http.client import HTTPConnection
        from tools.agent_bridge.server import handler
        self.host.isolated = lambda: False
        with ThreadingHTTPServer(("127.0.0.1", 0), handler(self.host, "t" * 32)) as server:
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                for headers, status in (({}, 401), ({"Authorization": "Bearer " + "t" * 32, "Origin": "null"}, 403),
                                        ({"Authorization": "Bearer " + "t" * 32}, 200)):
                    client = HTTPConnection("127.0.0.1", server.server_port, timeout=3)
                    client.request("GET", "/v1/models", headers=headers)
                    response = client.getresponse()
                    self.assertEqual(response.status, status)
                    body = response.read().decode()
                    self.assertNotIn("secret", body)
                    if status == 200:
                        self.assertEqual(json.loads(body)["data"][0]["status"], "ISOLATION_REQUIRED")
                    client.close()
            finally:
                server.shutdown()
                thread.join()

    def test_listener_requires_explicit_private_owner_configuration(self):
        from tools.agent_bridge.server import listen_address
        self.assertEqual(listen_address({}), "127.0.0.1")
        for address in ("192.168.1.23", "10.2.3.4", "172.16.1.2"):
            self.assertEqual(listen_address({"listen": address}), address)
        for address in ("0.0.0.0", "8.8.8.8", "::", "::1", "localhost", "169.254.1.1"):
            with self.subTest(address=address), self.assertRaises(Failure):
                listen_address({"listen": address})

    def test_setup_generates_only_private_reviewable_files_for_all_engines(self):
        from tools.agent_bridge.setup import generate
        for engine in ("codex", "claude", "opencode"):
            folder = generate(engine, Path(self.folder.name, engine))
            config = json.loads((folder / "config.json").read_text())
            self.assertTrue(config["synthetic_only"])
            self.assertEqual(config["listen"], "127.0.0.1")
            self.assertFalse(config["isolation_verified"])
            self.assertEqual(config["profiles"][0]["engine"], engine)
            self.assertEqual((folder / "config.json").stat().st_mode & 0o077, 0)
            self.assertNotIn("secret-fixture", "".join(p.read_text() for p in folder.iterdir()))
            with self.assertRaises(FileExistsError):
                generate(engine, folder)

    def test_setup_unit_allows_the_unprivileged_pid_namespace_proc_mount(self):
        from tools.agent_bridge.setup import generate
        for engine in ("codex", "claude", "opencode"):
            with self.subTest(engine=engine):
                folder = generate(engine, Path(self.folder.name, engine))
                unit = configparser.ConfigParser(interpolation=None)
                unit.read(folder / "llm-agent-bridge.service")
                service = unit["Service"]
                # Locked /proc submounts prevent bwrap's fresh procfs mount in a user namespace.
                self.assertFalse(service.getboolean("ProtectKernelTunables", fallback=False))
                self.assertEqual(service["User"], "llmagent")
                self.assertTrue(service.getboolean("NoNewPrivileges"))
                self.assertEqual(service["ProtectSystem"], "strict")
                self.assertTrue(service.getboolean("ProtectHome"))
                profile = json.loads((folder / "config.json").read_text())["profiles"][0]
                adapter = Adapter(engine, "model", profile["version"], profile["executable"])
                command = adapter.sandbox_command("/tmp/request", "/tmp/auth")
                self.assertIn("--unshare-user", command)
                self.assertIn("--unshare-pid", command)
                self.assertIn("--unshare-net", command)
                self.assertEqual(command[command.index("--proc") + 1], "/proc")
                self.assertEqual(command[command.index("--cap-drop") + 1], "ALL")

    def test_setup_npm_install_places_each_engine_at_its_configured_path(self):
        from tools.agent_bridge.setup import generate
        for engine in ("codex", "claude", "opencode"):
            with self.subTest(engine=engine):
                folder = generate(engine, Path(self.folder.name, engine))
                commands = [shlex.split(line) for line in (folder / "README.txt").read_text().splitlines()
                            if line.strip().startswith("sudo npm install ")]
                self.assertEqual(len(commands), 1)
                command = commands[0]
                self.assertIn("-g", command)  # Local installs put bins in node_modules/.bin instead.
                prefix = Path(command[command.index("--prefix") + 1])
                profile = json.loads((folder / "config.json").read_text())["profiles"][0]
                self.assertEqual(prefix / "bin" / engine, Path(profile["executable"]))
                self.assertTrue(command[-1].endswith("@" + profile["version"]))

    def test_proxy_denies_unlisted_network_and_arbitrary_http(self):
        from tools.agent_bridge.proxy import proxy_handler
        from socketserver import ThreadingTCPServer
        import socket
        with ThreadingTCPServer(("127.0.0.1", 0), proxy_handler({"api.example:443"})) as proxy:
            thread = threading.Thread(target=proxy.serve_forever, daemon=True)
            thread.start()

            for request in (b"CONNECT private.example:443 HTTP/1.1\r\n\r\n", b"GET http://api.example/ HTTP/1.1\r\n\r\n"):
                with socket.socket() as client:
                    client.settimeout(2)
                    client.connect(proxy.server_address)
                    client.sendall(request)
                    self.assertIn(b"403 Forbidden", client.recv(1024))
            proxy.shutdown()
            thread.join()


    def test_disconnect_cancels_the_running_process(self):
        from http.client import HTTPConnection
        from tools.agent_bridge.server import Server, handler
        started, finished = threading.Event(), threading.Event()
        outcome = []
        def generate(data, cancelled):
            started.set()
            try:
                bounded_run([sys.executable, "-c", "import time; time.sleep(20)"], "", {}, 5, cancelled)
            except Failure as failure:
                outcome.append(failure.code)
                raise
            finally:
                finished.set()
        self.host.generate = generate
        with Server(("127.0.0.1", 0), handler(self.host, "t" * 32)) as server:
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            client = HTTPConnection("127.0.0.1", server.server_port, timeout=3)
            try:
                client.request("POST", "/v1/chat/completions", json.dumps(self.request), {"Authorization": "Bearer " + "t" * 32})
                self.assertTrue(started.wait(2))
                client.close()
                self.assertTrue(finished.wait(3))
                self.assertEqual(outcome, ["CANCELLED"])
            finally:
                client.close()
                server.shutdown()
                thread.join()

    def test_buffered_fallback_runs_only_once_and_preserves_identity(self):
        from http.client import HTTPConnection
        from tools.agent_bridge.server import Server, handler
        from unittest.mock import patch
        self.host.isolated = lambda: True
        with Server(("127.0.0.1", 0), handler(self.host, "t" * 32)) as server, patch.object(Adapter, "run", return_value="OK") as run:
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                for stream, status in ((True, 422), (False, 200)):
                    client = HTTPConnection("127.0.0.1", server.server_port, timeout=3)
                    client.request("POST", "/v1/chat/completions", json.dumps(dict(self.request, stream=stream)), {"Authorization": "Bearer " + "t" * 32})
                    response = client.getresponse()
                    self.assertEqual(response.status, status)
                    body = json.loads(response.read())
                    if stream:
                        run.assert_not_called()
                    else:
                        self.assertEqual((body["engine"], body["model"]), ("codex", "model"))
                        self.assertEqual(run.call_count, 2)  # Local version probe and exactly one generation.
                    client.close()
            finally:
                server.shutdown()
                thread.join()


if __name__ == "__main__":
    unittest.main()
