// Minimal static server for the e2e tests (and local trials): serves a directory on 127.0.0.1:<port>, no
// COOP/COEP headers (Dosis must not need them), no caching. Usage: node serve.mjs <dir> [port=18100]
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';

const root = path.resolve(process.argv[2] || '.');
const port = Number(process.argv[3] || process.env.PORT || 18100);
if (port < 18100 || port > 18199) { console.error('port must be 18100-18199'); process.exit(2); }
const types = {
    '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.mjs': 'text/javascript', '.css': 'text/css',
    '.wasm': 'application/wasm', '.json': 'application/json', '.svg': 'image/svg+xml', '.ttf': 'font/ttf',
    '.txt': 'text/plain; charset=utf-8', '.cvr': 'application/octet-stream',
};
http.createServer((req, res) => {
    const url = new URL(req.url, 'http://x');
    let p = path.normalize(path.join(root, decodeURIComponent(url.pathname)));
    if (!p.startsWith(root)) { res.writeHead(403).end(); return; }
    if (fs.existsSync(p) && fs.statSync(p).isDirectory()) p = path.join(p, 'index.html');
    fs.readFile(p, (err, data) => {
        if (err) { res.writeHead(404).end(); return; }
        res.writeHead(200, {'Content-Type': types[path.extname(p)] || 'application/octet-stream', 'Cache-Control': 'no-store'});
        res.end(data);
    });
}).listen(port, '127.0.0.1', () => console.log(`serving ${root} on http://127.0.0.1:${port}/`));
