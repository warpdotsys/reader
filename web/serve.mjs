#!/usr/bin/env node
/* 开发服务器：静态文件 + 反代后端（含 WebSocket）。默认监听 127.0.0.1:8960，后端 127.0.0.1:4396。*/
import http from "node:http";
import net from "node:net";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = __dirname;
const PORT = Number(process.env.WEB_PORT || process.argv[2] || 8960);
const HOST = process.env.WEB_HOST || "127.0.0.1";
const BACK = process.env.READER_BACK || "127.0.0.1:4396";
const [BACK_HOST, BACK_PORT] = BACK.split(":");

const MIME = {
  ".html": "text/html; charset=utf-8",
  ".js": "application/javascript; charset=utf-8",
  ".mjs": "application/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".png": "image/png",
  ".jpg": "image/jpeg",
  ".jpeg": "image/jpeg",
  ".gif": "image/gif",
  ".svg": "image/svg+xml",
  ".ico": "image/x-icon",
  ".woff": "font/woff",
  ".woff2": "font/woff2",
  ".ttf": "font/ttf",
  ".otf": "font/otf",
  ".txt": "text/plain; charset=utf-8",
  ".map": "application/json"
};

const PROXY_PREFIXES = ["/reader3/", "/api/", "/assets/", "/book-assets/", "/epub/"];
function isProxy(u) {
  return PROXY_PREFIXES.some(p => u.startsWith(p)) || u === "/cover" || u.startsWith("/cover?");
}

function safeStaticPath(urlPath) {
  let p = decodeURIComponent(urlPath.split("?")[0]);
  if (p === "/") p = "/index.html";
  const candidates = [];
  candidates.push(path.join(ROOT, p));
  candidates.push(path.join(ROOT, "public", p.replace(/^\/+/, "")));
  if (p.startsWith("/static/") || p.startsWith("/bookSourceDebug/") || p.startsWith("/vendor/") || p.startsWith("/js/") || p.startsWith("/css/")) {
    candidates.push(path.join(ROOT, p));
  }
  if (p.startsWith("/public/")) candidates.push(path.join(ROOT, p));
  for (const c of candidates) {
    const resolved = path.resolve(c);
    if (!resolved.startsWith(path.resolve(ROOT))) continue;
    if (fs.existsSync(resolved) && fs.statSync(resolved).isFile()) return resolved;
  }
  return null;
}

const server = http.createServer((req, res) => {
  const u = req.url || "/";
  if (isProxy(u)) return proxyHttp(req, res);
  if (req.method !== "GET" && req.method !== "HEAD") { res.writeHead(405); res.end("Method Not Allowed"); return; }
  let fp = safeStaticPath(u);
  if (!fp) {
    // SPA 回退
    const p = u.split("?")[0];
    if (path.extname(p)) { res.writeHead(404, { "Content-Type": "text/plain; charset=utf-8" }); res.end("Not Found"); return; }
    fp = path.join(ROOT, "index.html");
  }
  fs.readFile(fp, (err, buf) => {
    if (err) { res.writeHead(404); res.end("Not Found"); return; }
    const ext = path.extname(fp).toLowerCase();
    res.writeHead(200, { "Content-Type": MIME[ext] || "application/octet-stream", "Cache-Control": "no-cache" });
    res.end(buf);
  });
});

function proxyHttp(req, res) {
  const headers = { ...req.headers, host: BACK };
  const up = http.request({ host: BACK_HOST, port: Number(BACK_PORT), method: req.method, path: req.url, headers }, ur => {
    res.writeHead(ur.statusCode || 502, ur.headers);
    ur.pipe(res);
    ur.on("aborted", () => { try { res.destroy(); } catch (e) {} up.destroy(); });
  });
  /* 客户端关闭 SSE/长连接时同步断开上游，否则后端搜索任务会继续空跑。 */
  res.on("close", () => { if (!res.writableEnded) up.destroy(); });
  req.on("aborted", () => up.destroy());
  up.on("error", e => {
    if (!res.headersSent) res.writeHead(502, { "Content-Type": "text/plain; charset=utf-8" });
    if (!res.writableEnded) res.end("代理后端失败: " + e.message);
  });
  req.pipe(up);
}

server.on("upgrade", (req, socket, head) => {
  const u = req.url || "/";
  if (!isProxy(u)) { socket.destroy(); return; }
  const upstream = net.connect(Number(BACK_PORT), BACK_HOST, () => {
    let raw = `${req.method} ${req.url} HTTP/${req.httpVersion}\r\n`;
    for (let i = 0; i < req.rawHeaders.length; i += 2) {
      const k = req.rawHeaders[i], v = req.rawHeaders[i + 1];
      if (k.toLowerCase() === "host") raw += `Host: ${BACK}\r\n`;
      else raw += `${k}: ${v}\r\n`;
    }
    raw += "\r\n";
    upstream.write(raw);
    if (head && head.length) upstream.write(head);
    upstream.pipe(socket);
    socket.pipe(upstream);
  });
  socket.on("close", () => { try { upstream.destroy(); } catch (e) {} });
  upstream.on("close", () => { try { socket.destroy(); } catch (e) {} });
  upstream.on("error", () => { try { socket.destroy(); } catch (e) {} });
  socket.on("error", () => { try { upstream.destroy(); } catch (e) {} });
});

server.listen(PORT, HOST, () => {
  console.log(`[reader-web] http://${HOST}:${PORT}  -> 反代 ${BACK}`);
});
