"""Servidor de demonstração local. Expor somente por proxy HTTPS administrado."""
import os, json, sqlite3, time, math, hmac
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import urlsplit

TOKEN = os.environ.get('VIA_TOKEN', '')
if len(TOKEN) < 24:
    raise SystemExit('Defina VIA_TOKEN com pelo menos 24 caracteres.')
DB = os.environ.get('VIA_DB', 'via.db')
TYPES = {'Acidente','Obras','Congestionamento','Via interditada','Perigo na via','Radar fixo','Radar móvel'}
TTL = 3600
with sqlite3.connect(DB) as db:
    db.execute('CREATE TABLE IF NOT EXISTS reports (id INTEGER PRIMARY KEY, type TEXT, lat REAL, lon REAL, time INTEGER)')

class Handler(BaseHTTPRequestHandler):
    def reply(self, code, data):
        body = json.dumps(data, ensure_ascii=False).encode('utf-8')
        self.send_response(code); self.send_header('Content-Type','application/json; charset=utf-8'); self.send_header('Content-Length',str(len(body))); self.end_headers(); self.wfile.write(body)
    def allowed(self):
        if urlsplit(self.path).path != '/reports': self.reply(404, {}); return False
        if not hmac.compare_digest(self.headers.get('Authorization',''), 'Bearer '+TOKEN): self.reply(401, {}); return False
        return True
    def do_GET(self):
        if not self.allowed(): return
        now = int(time.time()*1000)
        with sqlite3.connect(DB) as db:
            db.execute("DELETE FROM reports WHERE type != 'Radar fixo' AND time < ?", (now-TTL*1000,))
            rows = db.execute('SELECT type,lat,lon,time FROM reports ORDER BY time DESC LIMIT 500').fetchall()
        self.reply(200, [dict(zip(('type','lat','lon','time'), row)) for row in rows])
    def do_POST(self):
        if not self.allowed(): return
        try:
            size = int(self.headers.get('Content-Length','0'))
            if not 0 < size <= 1024: raise ValueError()
            o = json.loads(self.rfile.read(size)); typ=o['type']; lat=float(o['lat']); lon=float(o['lon'])
            if typ not in TYPES or not math.isfinite(lat) or not math.isfinite(lon) or not (-90 <= lat <= 90 and -180 <= lon <= 180): raise ValueError()
        except (ValueError, KeyError, TypeError): self.reply(400, {}); return
        now=int(time.time()*1000)
        with sqlite3.connect(DB) as db:
            db.execute('INSERT INTO reports(type,lat,lon,time) VALUES(?,?,?,?)',(typ,lat,lon,now))
        self.reply(201, [{'type':typ,'lat':lat,'lon':lon,'time':now}])
    def log_message(self, format, *args): pass

if __name__ == '__main__':
    HTTPServer(('127.0.0.1',8080), Handler).serve_forever()
