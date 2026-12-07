"""Closed Android-emulator SOCKS/HTTP/TLS/WebSocket traffic fixture (Python stdlib)."""
import argparse
import base64
import contextlib
import hashlib
import json
from pathlib import Path
import secrets
import select
import socket
import socketserver
import ssl
import struct
import subprocess
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler
from urllib.parse import urlsplit


def read_bytes(sock, count):
    data = bytearray()
    while len(data) < count:
        part = sock.recv(count - len(data))
        if not part:
            raise EOFError()
        data.extend(part)
    return bytes(data)


class Listener(socketserver.ThreadingTCPServer):
    daemon_threads = True
    allow_reuse_address = True


class Fixture:
    def __init__(self, output, public=False, run=None, node_port=0, public_hosts=None):
        self.output = Path(output)
        self.output.mkdir(parents=True, exist_ok=True)
        self.run = run or secrets.token_hex(6)
        if not self.run.isalnum():
            raise ValueError("Use a run name containing ASCII letters and digits")
        self.host = self.run + ".aibrowser.invalid"
        self.localhost = self.run + ".localhost"
        self.blockhost = "blocked." + self.host
        self.public_hosts = frozenset(public_hosts) if public_hosts is not None else {"chatgpt.com", "gemini.google.com"}
        self.public = public
        self.lock = threading.Lock()
        self.events = []
        self.listeners = []
        self.by_name = {}
        self.active = {"A":set(), "B":set(), "direct":set()}
        self.keys = tempfile.TemporaryDirectory()
        cert, key = (Path(self.keys.name) / n for n in ("cert.pem", "key.pem"))
        subprocess.run(["openssl","req","-x509","-newkey","rsa:2048","-nodes","-days","1",
                        "-subj","/CN="+self.host,"-addext","subjectAltName=DNS:"+self.host,
                        "-out",str(cert),"-keyout",str(key)], check=True, capture_output=True)
        self.tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        self.tls.load_cert_chain(cert, key)
        self.host_trust = ssl.create_default_context(cafile=str(cert))
        self.logfile = (self.output / "traffic.jsonl").open("w", buffering=1)
        self.http = self.listen("direct", False)
        self.nodes = {name:self.listen(name, True, node_port if name == "A" else 0) for name in ("A", "B")}
        self.udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.udp.bind(("127.0.0.1", 0))
        self.udp.settimeout(0.5)
        self.closed = False
        threading.Thread(target=self.receive_udp, daemon=True).start()
        self.record("start", run=self.run, host=self.host, nodes=self.nodes,
                    http=self.http, udp=self.udp.getsockname()[1])

    def record(self, event, **fields):
        item = dict(time_ns=time.time_ns(), event=event, **fields)
        with self.lock:
            if self.logfile.closed: return
            self.events.append(item)
            self.logfile.write(json.dumps(item, ensure_ascii=True) + "\n")

    def receive_udp(self):
        while not self.closed:
            try:
                data, _ = self.udp.recvfrom(4096)
                if data == self.run.encode():
                    self.record("udp-control")
                elif len(data) >= 20 and data[4:8] == b"\x21\x12\xa4\x42":
                    self.record("stun-binding")
            except socket.timeout:
                continue
            except OSError:
                break

    def listen(self, ingress, socks, port=0):
        fixture = self

        class Connection(socketserver.BaseRequestHandler):
            def handle(self):
                with fixture.lock: fixture.active[ingress].add(self.request)
                self.request.settimeout(12)
                try:
                    if socks:
                        fixture.socks(self.request, ingress)
                    else:
                        fixture.respond(self.request, ingress)
                except (OSError, EOFError, ValueError, IndexError):
                    return
                finally:
                    with fixture.lock: fixture.active[ingress].discard(self.request)

        listener = Listener(("127.0.0.1", port), Connection)
        self.listeners.append(listener)
        self.by_name[ingress] = listener
        threading.Thread(target=listener.serve_forever, kwargs={"poll_interval":0.15}, daemon=True).start()
        return listener.server_address[1]

    def cut_node(self, name):
        listener = self.by_name.pop(name)
        listener.shutdown()
        listener.server_close()
        self.listeners.remove(listener)
        with self.lock: clients = list(self.active[name])
        for sock in clients:
            with contextlib.suppress(OSError): sock.shutdown(socket.SHUT_RDWR)
        self.record("node-cut", ingress=name)

    def resume_node(self, name):
        self.listen(name, True, self.nodes[name])
        self.record("node-resumed", ingress=name)

    def socks(self, conn, ingress):
        greeting = read_bytes(conn, 2)
        if greeting[0] != 5 or 0 not in read_bytes(conn, greeting[1]):
            return
        conn.sendall(b"\x05\x00")
        version, command, _, kind = read_bytes(conn, 4)
        if (version, command) != (5, 1):
            return
        if kind == 3:
            host = read_bytes(conn, read_bytes(conn, 1)[0]).decode("ascii")
        elif kind in (1,4):
            host = socket.inet_ntop(socket.AF_INET if kind == 1 else socket.AF_INET6,
                                    read_bytes(conn, 4 if kind == 1 else 16))
        else:
            return
        port = struct.unpack(">H", read_bytes(conn, 2))[0]
        allowed = (host in (self.host, self.localhost, self.blockhost) and port in (80,443)) or (
            host == "10.0.2.2" and port == self.http)
        public = self.public and host in self.public_hosts and port == 443
        if not (allowed or public):
            # Background destinations can be unrelated to this fixture. Discard their names.
            self.record("socks-rejected", ingress=ingress, atyp=kind)
            conn.sendall(b"\x05\x02\x00\x01" + bytes(6))
            return
        self.record("socks-connect", ingress=ingress, host=host, port=port, atyp=kind)
        if public:
            try:
                upstream = socket.create_connection((host, port), timeout=8)
            except OSError:
                conn.sendall(b"\x05\x04\x00\x01" + bytes(6))
                self.record("public-connect-failed", ingress=ingress, host=host)
                return
            with upstream:
                conn.sendall(b"\x05\x00\x00\x01" + bytes(6))
                total = [0,0]
                try:
                    while True:
                        ready, _, _ = select.select([conn, upstream], [], [], 15)
                        if not ready:
                            break
                        for src in ready:
                            data = src.recv(16384)
                            if not data:
                                return
                            dst, index = (upstream,0) if src is conn else (conn,1)
                            dst.sendall(data)
                            total[index] += len(data)
                finally:
                    self.record("public-stream-closed", ingress=ingress, host=host,
                                client_bytes=total[0], server_bytes=total[1])
            return
        conn.sendall(b"\x05\x00\x00\x01" + bytes(6))
        if port == 443:
            try:
                with self.tls.wrap_socket(conn, server_side=True) as tls:
                    self.record("tls-established", ingress=ingress)
                    self.respond(tls, ingress)
            except ssl.SSLError as error:
                self.record("tls-rejected", ingress=ingress, reason=error.reason)
        else:
            self.respond(conn, ingress)

    def respond(self, conn, ingress):
        fixture = self

        class HTTP(BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"
            def log_message(self, *_):
                pass

            def do_GET(self):
                path = urlsplit(self.path).path.split("/")
                if len(path) != 4 or path[1] != fixture.run:
                    self.send_error(404)
                    return
                mode, name = path[2:]
                if mode not in ("full","rules","local","control","repeat","nodeb") or not name.isascii():
                    self.send_error(404)
                    return
                resources = {"page","sw.js","fetch","frame","sse","media","ws","direct","secure","pulse","blocked","block-arrived","block-failed",
                             "rtc-hidden","rtc-exposed","sw-active","sw-blocked","ws-open","ws-fail",
                             "secure-ok","secure-fail","wss-open","wss-fail","sse-message"}
                if name not in resources:
                    self.send_error(404)
                    return
                sequence = urlsplit(self.path).query.removeprefix("n=")
                fixture.record("http", ingress=ingress, mode=mode, resource=name,
                               sequence=int(sequence) if name=="pulse" and sequence.isdigit() and len(sequence)<4 else None,
                               range=bool(self.headers.get("Range")))
                if name == "ws":
                    key = self.headers.get("Sec-WebSocket-Key")
                    if not key: 
                        self.send_error(400)
                        return
                    accept = base64.b64encode(hashlib.sha1((key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()).decode()
                    self.send_response(101)
                    self.send_header("Upgrade","websocket")
                    self.send_header("Connection","Upgrade")
                    self.send_header("Sec-WebSocket-Accept",accept)
                    self.end_headers()
                    self.close_connection = True
                    self.wfile.write(b"\x81\x02ok")
                    self.wfile.flush()
                    self.connection.settimeout(35)
                    try:
                        while self.connection.recv(256):
                            pass
                    except (OSError, TimeoutError):
                        pass
                    fixture.record("websocket-ended", ingress=ingress, mode=mode)
                    return
                if name == "page":
                    html = (Path(__file__).with_name("page.html").read_text()
                            .replace("__RUN__",fixture.run).replace("__MODE__",mode)
                            .replace("__HOST__",fixture.host).replace("__HTTP__",str(fixture.http))
                            .replace("__UDP__",str(fixture.udp.getsockname()[1])))
                    data, mime = html.encode(), "text/html; charset=UTF-8"
                elif name == "sw.js":
                    data = b"self.addEventListener('install',e=>self.skipWaiting());self.addEventListener('activate',e=>e.waitUntil(clients.claim()));self.addEventListener('message',e=>e.waitUntil(fetch('sw-active')));"
                    mime = "application/javascript"
                elif name == "sse":
                    data, mime = b"data: ok\n\n", "text/event-stream"
                else:
                    data, mime = b"fixture", "application/octet-stream" if name=="media" else "text/plain"
                self.send_response(200)
                self.send_header("Access-Control-Allow-Origin","*")
                self.send_header("Content-Type", mime)
                self.send_header("Connection","close")
                self.close_connection = True
                self.send_header("Cache-Control","no-store")
                self.send_header("Content-Length",str(len(data)))
                self.end_headers()
                self.wfile.write(data)

        HTTP(conn, ("127.0.0.1",0), None)

    def control(self):
        def connect(port):
            client = socket.create_connection(("127.0.0.1", self.nodes["B"]),timeout=5)
            client.sendall(b"\x05\x01\x00")
            assert read_bytes(client,2) == b"\x05\x00"
            addr = self.host.encode()
            client.sendall(b"\x05\x01\x00\x03"+bytes([len(addr)])+addr+struct.pack(">H",port))
            assert read_bytes(client,10)[:2] == b"\x05\x00"
            return client
        for websocket in (False,True):
            path = "ws" if websocket else "secure"
            with connect(443) as raw, self.host_trust.wrap_socket(raw,server_hostname=self.host) as tls:
                key = "Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n" if websocket else ""
                tls.sendall(f"GET /{self.run}/control/{path} HTTP/1.1\r\nHost: {self.host}\r\n{key}\r\n".encode())
                reply = tls.makefile("rb")
                status = reply.readline()
                assert (b"101" if websocket else b"200") in status
                while reply.readline().strip(): pass
                if websocket: assert reply.read(4) == b"\x81\x02ok"
        self.record("host-tls-wss-controls-passed")

    def close(self):
        self.closed = True
        self.udp.close()
        for listener in self.listeners:
            listener.shutdown()
            listener.server_close()
        self.keys.cleanup()
        with self.lock: self.logfile.close()

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.close()


if __name__ == "__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("--output",required=True)
    parser.add_argument("--public-sites",action="store_true")
    parser.add_argument("--control-only",action="store_true")
    opt=parser.parse_args()
    with Fixture(opt.output,opt.public_sites) as lab:
        lab.control()
        print(json.dumps({"run":lab.run,"nodes":lab.nodes,"host":lab.host,"sentinel":lab.http}),flush=True)
        if not opt.control_only:
            try: threading.Event().wait()
            except KeyboardInterrupt: pass
