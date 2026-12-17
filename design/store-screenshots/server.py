"""Serves the demo pages under their own names, over real https.

The apps reach https://rumlune.com and the others through this server, so the
address bar shows a normal address although the pages live only on this Mac:

- iOS uses it as a proxy (CONNECT). The certificate comes from a throwaway
  authority that only the temporary simulator trusts; its key is never kept.
- Android answers the pages' requests itself and fetches the files from
  http://127.0.0.1:8765/<name>/<file>.
"""

import http.server
import mimetypes
import pathlib
import ssl
import subprocess
import tempfile
import threading

PORT = 8765
PAGES = pathlib.Path(__file__).resolve().parent / "pages"
HOSTS = sorted(p.name for p in PAGES.iterdir() if p.is_dir())


def make_certificate(work: pathlib.Path) -> tuple[pathlib.Path, pathlib.Path]:
    """A certificate for the demo names. Returns (authority, certificate with key)."""
    authority, bundle = work / "authority.pem", work / "server.pem"
    with tempfile.TemporaryDirectory() as temp:
        t = pathlib.Path(temp)
        (t / "ca.cnf").write_text(
            "[req]\ndistinguished_name=dn\nx509_extensions=ext\nprompt=no\n"
            "[dn]\nCN=Tara screenshots (throwaway)\n"
            "[ext]\nbasicConstraints=critical,CA:TRUE\nkeyUsage=critical,keyCertSign\nsubjectKeyIdentifier=hash\n"
        )
        (t / "leaf.cnf").write_text(
            "basicConstraints=CA:FALSE\nextendedKeyUsage=serverAuth\n"
            "subjectAltName=" + ",".join(f"DNS:{h}" for h in HOSTS) + "\n"
        )

        def openssl(*args: str) -> None:
            subprocess.run(["openssl", *args], cwd=t, check=True, capture_output=True)

        openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "30", "-sha256",
                "-config", "ca.cnf", "-keyout", "ca.key", "-out", str(authority))
        openssl("req", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=Tara screenshots",
                "-keyout", "leaf.key", "-out", "leaf.csr")
        openssl("x509", "-req", "-in", "leaf.csr", "-CA", str(authority), "-CAkey", "ca.key",
                "-CAcreateserial", "-days", "30", "-sha256", "-extfile", "leaf.cnf", "-out", "leaf.pem")
        bundle.write_text((t / "leaf.pem").read_text() + (t / "leaf.key").read_text())
        bundle.chmod(0o600)
    return authority, bundle


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    tls: ssl.SSLContext
    host: str | None = None

    def do_CONNECT(self) -> None:
        host = self.path.rsplit(":", 1)[0]
        if host not in HOSTS:
            self.send_error(502)
            return
        self.wfile.write(b"HTTP/1.1 200 OK\r\n\r\n")
        self.connection = self.tls.wrap_socket(self.connection, server_side=True)
        self.rfile = self.connection.makefile("rb", self.rbufsize)
        self.wfile = self.connection.makefile("wb", 0)
        self.host = host
        self.close_connection = False

    def do_GET(self) -> None:
        path = self.path.split("?")[0].split("#")[0].lstrip("/")
        target = PAGES / (f"{self.host}/{path}" if self.host else path)
        if target.is_dir():
            target /= "index.html"
        if not target.resolve().is_relative_to(PAGES) or not target.is_file():
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        body = target.read_bytes()
        self.send_response(200)
        self.send_header("Content-Type", mimetypes.guess_type(target.name)[0] or "application/octet-stream")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args) -> None:
        pass


class Server(http.server.ThreadingHTTPServer):
    daemon_threads = True

    def handle_error(self, request, client_address) -> None:
        pass  # A web view that closes its connection is not worth a trace.

    def shutdown_request(self, request) -> None:
        try:
            super().shutdown_request(request)
        except OSError:
            pass


def start(work: pathlib.Path) -> tuple[Server, pathlib.Path]:
    """Starts the server in the background. Returns it and the authority to trust."""
    authority, bundle = make_certificate(work)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(bundle)
    Handler.tls = context
    server = Server(("127.0.0.1", PORT), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server, authority


if __name__ == "__main__":
    work = pathlib.Path(__file__).resolve().parent / ".work"
    work.mkdir(exist_ok=True)
    start(work)
    print("Demo pages:", *(f"http://127.0.0.1:{PORT}/{h}/" for h in HOSTS), sep="\n  ")
    threading.Event().wait()
