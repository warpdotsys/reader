import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const source = fs.readFileSync(path.resolve(here, "../js/reader.js"), "utf8");
const first = source.indexOf("  function normalizeSourceText");
const last = source.indexOf("  function stopSourceSearch");
assert.ok(first >= 0 && last > first, "reader change-source helpers not found");

function loadCandidateMerger(book, initialSources = []) {
  const context = vm.createContext({
    rd: { book, sources: initialSources.slice() },
    R: {},
  });
  vm.runInContext(source.slice(first, last), context);
  return context;
}

test("source normalization removes whitespace without deleting the letter s", () => {
  const ctx = loadCandidateMerger({});
  assert.equal(ctx.normalizeSourceText(" Sword\u3000Art 2 "), "SwordArt2");
  assert.equal(ctx.normalizeSourceText("小s说"), "小s说");
});

test("change-source candidates are deduplicated by source identity and URL", () => {
  const book = {
    name: "Sword Art",
    author: "A S",
    origin: "https://source-a.example",
    bookUrl: "https://mirror.example/book/1",
  };
  const ctx = loadCandidateMerger(book, []);
  const list = [
    { name: "Sword Art", author: "A S", origin: "https://source-a.example", bookUrl: book.bookUrl },
    { name: "Sword Art", author: "A S", origin: "https://source-b.example", bookUrl: book.bookUrl },
    { name: "Sword Art", author: "A S", origin: "https://source-b.example", bookUrl: book.bookUrl },
    { name: "Sword Art", author: "A S", origin: "https://source-c.example", bookUrl: "https://source-c.example/book/1" },
    { name: "Sword Art", author: "Wrong Author", origin: "https://source-d.example", bookUrl: "https://source-d.example/book/1" },
  ];
  assert.equal(ctx.mergeSourceCandidates(list), 2);
  assert.deepEqual(ctx.rd.sources.map(item => item.origin), [
    "https://source-b.example",
    "https://source-c.example",
  ]);
});

test("same-URL candidate without an origin is treated as the current source", () => {
  const book = { name: "皇明", author: "月关", origin: "https://source-a.example", bookUrl: "https://mirror.example/book/1" };
  const ctx = loadCandidateMerger(book, []);
  assert.equal(ctx.mergeSourceCandidates([{ name: "皇明", author: "月关", bookUrl: book.bookUrl }]), 0);
});
