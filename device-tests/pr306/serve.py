"""Test add-on for PR 306: source A is a one-frame file that ends at once, source B plays 3 minutes.
Run: python3 serve.py <LAN IP of this Mac>   then add http://<IP>:8306/manifest.json"""
import http.server, json, os, sys, time, re
IP = sys.argv[1]; BASE = f"http://{IP}:8306"; WWW = os.path.join(os.path.dirname(os.path.abspath(__file__)), "www")
def stream(name, f): return {"name": name, "title": f"{name} 1080p", "url": f"{BASE}/{f}", "behaviorHints": {"filename": f"{name.replace(' ', '.')}.1080p.mp4"}}
class H(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def do_HEAD(self): self.do_GET(False)
    def do_GET(self, body=True):
        p = self.path.split("?")[0]
        print(time.strftime("%H:%M:%S"), self.command, p, self.headers.get("Range", ""), flush=True)
        if p == "/manifest.json":
            return self.js({"id": "test.pr306", "version": "1.0.0", "name": "PR306 test", "description": "temporary", "resources": ["stream"], "types": ["movie", "series"], "idPrefixes": ["tt"], "catalogs": []})
        if p.startswith("/stream/"):
            return self.js({"streams": [stream("PR306 A broken", "broken.mp4"), stream("PR306 B good", "good.mp4")]})
        f = os.path.join(WWW, os.path.basename(p))
        if not p.endswith(".mp4") or not os.path.isfile(f): self.send_response(404); self.send_header("Content-Length", "0"); self.end_headers(); return
        size = os.path.getsize(f); m = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        a = int(m[1]) if m else 0; b = min(int(m[2]) if m and m[2] else size - 1, size - 1)
        if a >= size: self.send_response(416); self.send_header("Content-Range", f"bytes */{size}"); self.send_header("Content-Length", "0"); self.end_headers(); return
        self.send_response(206 if m else 200)
        for k, v in {"Content-Type": "video/mp4", "Accept-Ranges": "bytes", "Content-Length": b - a + 1}.items(): self.send_header(k, str(v))
        if m: self.send_header("Content-Range", f"bytes {a}-{b}/{size}")
        self.end_headers()
        if body:
            with open(f, "rb") as h: h.seek(a); self.wfile.write(h.read(b - a + 1))
    def js(self, o):
        d = json.dumps(o).encode(); self.send_response(200)
        for k, v in {"Content-Type": "application/json", "Access-Control-Allow-Origin": "*", "Content-Length": len(d)}.items(): self.send_header(k, str(v))
        self.end_headers(); self.wfile.write(d)
    def log_message(self, *a): pass
http.server.ThreadingHTTPServer(("0.0.0.0", 8306), H).serve_forever()
