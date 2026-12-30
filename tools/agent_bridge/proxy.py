"""Per-request CONNECT relay: the network-isolated CLI can reach only owner-selected TLS hosts."""
import select
import socket
import socketserver
import threading
from contextlib import contextmanager


def relay(left, right):
    while True:
        ready, _, _ = select.select([left, right], [], [], 1)
        for source in ready:
            data = source.recv(16384)
            if not data:
                return
            (right if source is left else left).sendall(data)


def proxy_handler(allowed):
    class Handler(socketserver.StreamRequestHandler):
        def handle(self):
            self.connection.settimeout(95)
            try:
                line = self.rfile.readline(4097)
                if len(line) > 4096:
                    return
                method, target, protocol = line.decode("ascii").strip().split(" ")
                size = len(line)
                while True:
                    header = self.rfile.readline(4097)
                    size += len(header)
                    if size > 8192 or not header:
                        return
                    if header == b"\r\n":
                        break
                if method != "CONNECT" or protocol not in {"HTTP/1.0", "HTTP/1.1"} or target not in allowed:
                    self.wfile.write(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n")
                    return
                host, port = target.rsplit(":", 1)
                with socket.create_connection((host.strip("[]"), int(port)), timeout=10) as remote:
                    self.wfile.write(b"HTTP/1.1 200 Connection Established\r\n\r\n")
                    self.wfile.flush()
                    relay(self.connection, remote)
            except (OSError, ValueError):
                return
    return Handler


@contextmanager
def provider_proxy(path, allowed):
    class Server(socketserver.ThreadingUnixStreamServer):
        daemon_threads = True
        block_on_close = False
    with Server(path, proxy_handler(allowed)) as server:
        thread = threading.Thread(target=server.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True)
        thread.start()
        try:
            yield
        finally:
            server.shutdown()
            thread.join()
