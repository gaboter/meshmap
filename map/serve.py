"""Просмотр стиля карты: python map/serve.py, затем http://localhost:8765/preview.html"""
import http.server, os
os.chdir(os.path.dirname(os.path.abspath(__file__)))
class H(http.server.SimpleHTTPRequestHandler):
    def end_headers(self):
        self.send_header("Cache-Control", "no-store"); super().end_headers()
    def do_POST(self):                       # выгрузка видимой карты из preview.html
        if self.path != "/export": return self.send_error(404)
        os.makedirs("export", exist_ok=True)
        with open("export/features.json", "wb") as f: f.write(self.rfile.read(int(self.headers["Content-Length"])))
        self.send_response(204); self.end_headers()
http.server.ThreadingHTTPServer(("127.0.0.1", 8765), H).serve_forever()
