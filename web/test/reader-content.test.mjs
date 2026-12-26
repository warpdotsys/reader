import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const source = fs.readFileSync(path.resolve(here, "../js/reader.js"), "utf8");
const first = source.indexOf("  function looksLikeHtmlContent");
const sanitize = source.indexOf("  function sanitizeHtml", first);
const render = source.indexOf("  function renderHtml", sanitize);
const last = source.indexOf("  function reRender");
assert.ok(first >= 0 && last > first, "reader content renderer markers not found");

function loadRenderer(initialContent = "") {
  const context = vm.createContext({
    R: {
      esc(value) {
        return String(value == null ? "" : value).replace(/[&<>"']/g, ch => ({
          "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
        })[ch]);
      },
      apiRoot() { return "http://127.0.0.1:4396/reader3"; },
    },
    rd: { content: initialContent, book: { kind: "都市" } },
  });
  vm.runInContext(source.slice(first, sanitize), context);
  context.sanitizeHtml = value => `<sanitized>${value}</sanitized>`;
  vm.runInContext(source.slice(render, last), context);
  return context;
}

test("formatted web content keeps paragraph blocks and strips duplicate full-width indentation", () => {
  const ctx = loadRenderer();
  const html = ctx.renderStructuredContentHtml(
    "　　　　\u3000\u3000第一段正文\n　　第二段正文\n　　第三段正文",
    1
  );
  assert.equal((html.match(/<p class="rd-p/g) || []).length, 3);
  assert.ok(html.includes('data-pi="0">第一段正文</p>'));
  assert.ok(html.includes('class="rd-p speaking" data-pi="1">第二段正文</p>'));
  assert.ok(html.includes('data-pi="2">第三段正文</p>'));
  assert.ok(!html.includes("\u3000"), "leading U+3000 indentation must not be duplicated");
});

test("mixed formatted text and safe image stays in paragraph mode and preserves only the image tag", () => {
  const ctx = loadRenderer();
  const html = ctx.renderStructuredContentHtml(
    "　　第一段正文<img src=\"https://img.example/a.png?x=1&amp;y=2\" alt=\"插图\" onerror=\"evil()\">\n　　第二段 <script>alert(1)</script>",
    0
  );
  assert.equal((html.match(/<p class="rd-p/g) || []).length, 2);
  assert.ok(html.includes('<img src="https://img.example/a.png?x=1&amp;y=2" alt="插图">'));
  assert.ok(!html.includes("onerror"));
  assert.ok(html.includes("&lt;script&gt;alert(1)&lt;/script&gt;"));
  assert.ok(html.includes('class="rd-p speaking"'));
});

test("unsafe image URLs are dropped and API-root images are resolved", () => {
  const ctx = loadRenderer();
  assert.equal(ctx.sanitizeInlineImageTag('<img src="javascript:alert(1)" alt="bad">'), "");
  assert.equal(
    ctx.sanitizeInlineImageTag('<img src="__API_ROOT__/book-assets/default/a.png" alt="好图">'),
    '<img src="http://127.0.0.1:4396/reader3/book-assets/default/a.png" alt="好图">'
  );
  const html = ctx.renderStructuredContentHtml('<img src="javascript:alert(1)">', -1);
  assert.equal(html, '<p class="rd-p muted">（本章没有内容）</p>');
});

test("renderHtml distinguishes real HTML documents from formatted text containing an image", () => {
  const htmlCtx = loadRenderer();
  assert.equal(htmlCtx.renderHtml("<div><p>HTML</p></div>", -1), "<sanitized><div><p>HTML</p></div></sanitized>");
  const mixedCtx = loadRenderer();
  const mixed = mixedCtx.renderHtml("　　第一段\n　　第二段<img src=\"/book-assets/a.png\">", -1);
  assert.ok(mixed.includes('<p class="rd-p" data-pi="0">第一段</p>'));
  assert.ok(mixed.includes('<p class="rd-p" data-pi="1">第二段<img src="/book-assets/a.png"></p>'));
});

test("TTS paragraph extraction ignores safe image tags but keeps each text line", () => {
  const ctx = loadRenderer("　　第一段<img src=\"https://img.example/a.png\">\n　　第二段\n　　<img src=\"/b.png\">\n　　第三段");
  assert.deepEqual(Array.from(ctx.paragraphs()), ["第一段", "第二段", "第三段"]);
});

test("isUnsafeHtmlUrl blocks obfuscated javascript, vbscript and active data URIs", () => {
  const ctx = loadRenderer();
  assert.equal(ctx.isUnsafeHtmlUrl("java\tscript:alert(1)"), true);
  assert.equal(ctx.isUnsafeHtmlUrl("  VbScript:msgbox(1)"), true);
  assert.equal(ctx.isUnsafeHtmlUrl("data:text/html,<script>alert(1)</script>"), true);
  assert.equal(ctx.isUnsafeHtmlUrl("data:application/xhtml+xml,<x/>"), true);
  assert.equal(ctx.isUnsafeHtmlUrl("data:image/png;base64,iVBORw0KGgo="), false);
  assert.equal(ctx.isUnsafeHtmlUrl("https://example.com/a.png"), false);
});

test("HTML TTS paragraph extraction uses DOMParser without live innerHTML", () => {
  let domParserCalled = 0;
  const ctx = vm.createContext({
    R: { esc: v => String(v), apiRoot: () => "http://127.0.0.1:4396/reader3" },
    rd: { content: "<p>甲段</p><script>evil()</script><p>乙段<br>丙段</p>", book: { kind: "epub" } },
    document: { createElement() { throw new Error("must not use live DOM createElement/innerHTML"); } },
    DOMParser: class {
      parseFromString() {
        domParserCalled++;
        return {
          querySelectorAll() { return []; },
          body: { textContent: "甲段\n乙段\n丙段\n" },
        };
      }
    },
  });
  vm.runInContext(source.slice(first, sanitize), ctx);
  assert.deepEqual(Array.from(ctx.paragraphs()), ["甲段", "乙段", "丙段"]);
  assert.equal(domParserCalled, 1);
});
