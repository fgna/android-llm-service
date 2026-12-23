import json
import shutil
import socket
import ssl
import subprocess
import tempfile
import unittest
from unittest.mock import Mock, patch
from bridge import MAX_BODY, MAX_PROMPT_ARG_BYTES, validate, parse_output, generate, authorized, handler, secure
from http.client import HTTPConnection
from http.server import ThreadingHTTPServer
from urllib.request import urlopen, Request
from urllib.error import HTTPError
from threading import Thread

MODEL = "local/qwen"
def event(text):
    return json.dumps({"type":"text","part":{"type":"text","text":text}})

class BridgeTest(unittest.TestCase):
    def test_authentication(self):
        token = "a" * 64
        self.assertTrue(authorized("Bearer " + token, token))
        self.assertFalse(authorized(None, token))
        self.assertFalse(authorized("Bearer wrong", token))
        self.assertFalse(authorized("Basic " + token, token))
    def test_http_authentication(self):
        token = "a" * 64
        with ThreadingHTTPServer(("127.0.0.1", 0), handler(MODEL, "/tmp", 1, token)) as server:
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                base = "http://127.0.0.1:" + str(server.server_port)
                for path, data in (("/v1/models", None), ("/v1/chat/completions", b"{}")):
                    with self.assertRaises(HTTPError) as error:
                        urlopen(Request(base + path, data=data), timeout=3)
                    self.assertEqual(error.exception.code, 401)
                    error.exception.close()
                with urlopen(Request(base + "/v1/models", headers={"Authorization": "Bearer " + token}), timeout=3) as response:
                    self.assertEqual(json.load(response)["data"][0]["id"], MODEL)
            finally:
                server.shutdown()
                thread.join()
    @unittest.skipUnless(shutil.which("openssl"), "openssl required")
    def test_idle_tls_connection_does_not_block_others(self):
        with tempfile.TemporaryDirectory() as folder:
            cert, key = folder + "/c.pem", folder + "/k.pem"
            subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", key, "-out", cert, "-days", "1",
                            "-subj", "/CN=localhost", "-addext", "subjectAltName=DNS:localhost"], check=True, capture_output=True)
            with ThreadingHTTPServer(("127.0.0.1", 0), handler(MODEL, "/tmp", 1)) as server:
                secure(server, cert, key)
                thread = Thread(target=server.serve_forever, daemon=True)
                thread.start()
                address = ("127.0.0.1", server.server_port)
                try:
                    with socket.create_connection(address), socket.create_connection(address, timeout=3) as raw:
                        with ssl.create_default_context(cafile=cert).wrap_socket(raw, server_hostname="localhost") as client:
                            client.sendall(b"GET /v1/models HTTP/1.0\r\n\r\n")
                            self.assertIn(b"200", client.recv(100))
                finally:
                    server.shutdown()
                    thread.join()
    def test_web_pages_are_refused(self):
        with ThreadingHTTPServer(("127.0.0.1", 0), handler(MODEL, "/tmp", 1)) as server:
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            body = json.dumps({"model": MODEL, "messages": [{"role": "user", "content": "hello"}]})
            try:
                with patch("bridge.generate", return_value="ok") as run:
                    for headers, status in (({"Origin": "https://example.com"}, 403), ({"Origin": "null"}, 403), ({}, 200)):
                        client = HTTPConnection("127.0.0.1", server.server_port, timeout=3)
                        client.request("POST", "/v1/chat/completions", body, headers)
                        self.assertEqual(client.getresponse().status, status)
                        client.close()
                    self.assertEqual(run.call_count, 1)
            finally:
                server.shutdown()
                thread.join()
    def test_request(self):
        self.assertEqual(validate({"model":MODEL,"stream":False,"messages":[{"role":"user","content":"hello"}]}, MODEL), "hello")
    def test_invalid_requests(self):
        for data in ({}, {"model":"external/model"}, {"model":MODEL,"stream":True}, {"model":MODEL,"tools":[]}):
            with self.assertRaises(ValueError):
                validate(data, MODEL)
    def test_prompt_argument_limit(self):
        def request(prompt):
            return {"model":MODEL,"messages":[{"role":"user","content":prompt}]}
        self.assertEqual(len(validate(request("a" * MAX_PROMPT_ARG_BYTES), MODEL)), MAX_PROMPT_ARG_BYTES)
        oversized = request("a" * 140000)
        self.assertLessEqual(len(json.dumps(oversized).encode()), MAX_BODY)
        with self.assertRaises(ValueError):
            validate(oversized, MODEL)
        with self.assertRaises(ValueError):
            validate(request("\u00e4" * (MAX_PROMPT_ARG_BYTES // 2 + 1)), MODEL)
    def test_output(self):
        self.assertEqual(parse_output(event("hello")+ "\n"+event(" world")), "hello world")
        for output in ("", '{"type":"error"}', '{"type":"tool_use"}'):
            with self.assertRaises(RuntimeError):
                parse_output(output)
    def test_command(self):
        runner = Mock(return_value=subprocess.CompletedProcess([],0,event("ok"),""))
        prompt = "--auto; $(touch bad)"
        self.assertEqual(generate(prompt, MODEL, "/tmp", 12, runner), "ok")
        args, kwargs = runner.call_args
        self.assertEqual(args[0][-2:], ["--",prompt])
        self.assertEqual(args[0][3], MODEL)
        self.assertEqual(kwargs["stdin"], subprocess.DEVNULL)
        self.assertEqual(kwargs["timeout"],12)
        self.assertTrue(kwargs["check"])
        self.assertFalse(kwargs.get("shell",False))
    def test_timeout(self):
        runner = Mock(side_effect=subprocess.TimeoutExpired("opencode",1))
        with self.assertRaises(subprocess.TimeoutExpired):
            generate("hello", MODEL, "/tmp", 1, runner)
if __name__ == "__main__":
    unittest.main()
