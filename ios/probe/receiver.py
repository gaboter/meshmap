"""Вместо сервера при проверке в симуляторе: принимает журнал и сохраняет его как пришёл."""
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

FOLDER = Path(sys.argv[1])


class Receiver(BaseHTTPRequestHandler):
    count = 0

    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
        (FOLDER / f"journal-{Receiver.count}.bin").write_bytes(body)
        Receiver.count += 1
        self.send_response(204)
        self.end_headers()


HTTPServer(("127.0.0.1", 47800), Receiver).serve_forever()
