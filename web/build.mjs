#!/usr/bin/env node
/* 构建：把无构建前端复制到 Spring Boot 静态资源目录 src/main/resources/web/ */
import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const WEB = __dirname;
const OUT = path.resolve(WEB, "../src/main/resources/web");

function rmrf(p) {
  if (fs.existsSync(p)) fs.rmSync(p, { recursive: true, force: true });
}
function copyDir(src, dst) {
  if (!fs.existsSync(src)) return;
  fs.mkdirSync(dst, { recursive: true });
  for (const ent of fs.readdirSync(src, { withFileTypes: true })) {
    const s = path.join(src, ent.name), d = path.join(dst, ent.name);
    if (ent.isDirectory()) copyDir(s, d);
    else fs.copyFileSync(s, d);
  }
}
function copyFile(src, dst) {
  if (!fs.existsSync(src)) return;
  fs.mkdirSync(path.dirname(dst), { recursive: true });
  fs.copyFileSync(src, dst);
}

rmrf(OUT);
fs.mkdirSync(OUT, { recursive: true });

copyFile(path.join(WEB, "index.html"), path.join(OUT, "index.html"));
copyDir(path.join(WEB, "vendor"), path.join(OUT, "vendor"));
copyDir(path.join(WEB, "js"), path.join(OUT, "js"));
copyDir(path.join(WEB, "css"), path.join(OUT, "css"));
copyDir(path.join(WEB, "static"), path.join(OUT, "static"));
copyDir(path.join(WEB, "bookSourceDebug"), path.join(OUT, "bookSourceDebug"));

/* public 下的资源放到根路径（favicon / manifest / bg / img / robots ...） */
const pub = path.join(WEB, "public");
if (fs.existsSync(pub)) {
  for (const ent of fs.readdirSync(pub, { withFileTypes: true })) {
    if (ent.name === "index.html") continue; // 旧版前端入口，不能覆盖新 index.html
    if (ent.name === "bookSourceDebug") continue; // 规范源是 web/bookSourceDebug，public 下为旧副本
    const s = path.join(pub, ent.name), d = path.join(OUT, ent.name);
    if (ent.isDirectory()) copyDir(s, d);
    else copyFile(s, d);
  }
}

/* 旧 public 中的 bg 可能仍在 web/public/bg，若 static/bg 存在也复制为根 /bg 兜底 */
if (fs.existsSync(path.join(WEB, "static/bg")) && !fs.existsSync(path.join(OUT, "bg"))) {
  copyDir(path.join(WEB, "static/bg"), path.join(OUT, "bg"));
}

/* 给未带内容哈希的应用入口资源加查询版本号；index.html 本身始终协商缓存。
   这样已把旧 /js/api.js 按 immutable 缓存过的浏览器，升级后也会请求新 URL。 */
function shaFile(file) {
  return crypto.createHash("sha256").update(fs.readFileSync(file)).digest("hex").slice(0, 10);
}
function listFiles(root) {
  const out = [];
  if (!fs.existsSync(root)) return out;
  for (const ent of fs.readdirSync(root, { withFileTypes: true })) {
    const fp = path.join(root, ent.name);
    if (ent.isDirectory()) out.push(...listFiles(fp));
    else out.push(fp);
  }
  return out.sort();
}
const versionHash = crypto.createHash("sha256");
for (const dir of ["js", "css", "vendor", "bookSourceDebug"]) {
  for (const fp of listFiles(path.join(OUT, dir))) {
    versionHash.update(path.relative(OUT, fp).replace(/\\/g, "/"));
    versionHash.update("\0");
    versionHash.update(fs.readFileSync(fp));
    versionHash.update("\0");
  }
}
const assetVersion = versionHash.digest("hex").slice(0, 12);
const builtSw = path.join(OUT, "sw.js");
if (fs.existsSync(builtSw)) {
  const injectedSw = fs.readFileSync(builtSw, "utf8").replaceAll("__READER_ASSET_VERSION__", assetVersion);
  if (injectedSw.includes("__READER_ASSET_VERSION__")) {
    throw new Error("Service Worker asset version placeholder was not fully injected");
  }
  fs.writeFileSync(builtSw, injectedSw);
}
let builtIndex = fs.readFileSync(path.join(OUT, "index.html"), "utf8");
builtIndex = builtIndex.replace(/(src|href)="(\/(?:js|css|vendor)\/[^"?#]+\.(?:js|css))"/g, (all, attr, url) => {
  const file = path.join(OUT, url.replace(/^\/+/, ""));
  if (!fs.existsSync(file)) return all;
  return `${attr}="${url}?v=${shaFile(file)}"`;
});
builtIndex = builtIndex.replace(/<meta charset="UTF-8" \/>/, `<meta charset="UTF-8" />\n  <script>window.__READER_ASSET_VER__="${assetVersion}";</script>`);
fs.writeFileSync(path.join(OUT, "index.html"), builtIndex);

/* 统计 */
let files = 0, bytes = 0;
(function walk(p) {
  for (const ent of fs.readdirSync(p, { withFileTypes: true })) {
    const fp = path.join(p, ent.name);
    if (ent.isDirectory()) walk(fp);
    else { files++; bytes += fs.statSync(fp).size; }
  }
})(OUT);
console.log(`[reader-web] built ${files} files, ${(bytes / 1024 / 1024).toFixed(2)} MB -> ${OUT}`);
if (!fs.existsSync(path.join(OUT, "index.html"))) process.exit(1);
