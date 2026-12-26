import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const storeSource = fs.readFileSync(path.resolve(here, "../js/store.js"), "utf8");

function loadStoreWithShelf(initialBooks) {
  const cache = new Map();
  const R = {
    components: {},
    cacheStore: { async get() { return null; }, async set() {}, async remove() {}, async keys() { return []; } },
    getCache(key, fallback) { return cache.has(key) ? cache.get(key) : (fallback === undefined ? null : fallback); },
    setCache(key, value) { cache.set(key, value); },
    removeCache(key) { cache.delete(key); },
    toast() {}
  };
  const context = {
    window: { R, Vue: { reactive(v) { return v; } }, addEventListener() {}, removeEventListener() {} },
    Vue: { reactive(v) { return v; } },
    location: { origin: "http://127.0.0.1", pathname: "/", hash: "" },
    document: { documentElement: { classList: { toggle() {} }, style: {} }, body: { classList: { toggle() {} } }, querySelector() { return null; } },
    localStorage: { getItem() { return null; }, setItem() {}, removeItem() {} },
    setTimeout, clearTimeout, console
  };
  vm.runInNewContext(storeSource, context, { filename: "store.js" });
  initialBooks.forEach(b => R.store.shelfBooks.push({ ...b }));
  return R;
}

test("saveBookToShelfCache partial progress update preserves known metadata and totalChapterNum", () => {
  const R = loadStoreWithShelf([{
    bookUrl: "https://example.com/book/1", name: "皇明", author: "月关",
    totalChapterNum: 8, latestChapterTitle: "第8章 终章", intro: "简介",
    canUpdate: true, group: 2, durChapterIndex: 0, durChapterTitle: "第1章 风起"
  }]);
  R.saveBookToShelfCache({
    bookUrl: "https://example.com/book/1", name: "皇明", author: "月关",
    durChapterIndex: 3, durChapterTitle: "第4章 行路", durChapterTime: Date.now(),
    totalChapterNum: 0
  });
  const b = R.store.shelfBooks[0];
  assert.equal(b.durChapterIndex, 3);
  assert.equal(b.durChapterTitle, "第4章 行路");
  assert.equal(b.totalChapterNum, 8, "known positive totalChapterNum must not be wiped by transient 0");
  assert.equal(b.latestChapterTitle, "第8章 终章");
  assert.equal(b.intro, "简介");
  assert.equal(b.canUpdate, true);
  assert.equal(b.group, 2);
});

test("bookProgressPct derives percentage only when progress and total are known", () => {
  const R = loadStoreWithShelf([]);
  assert.equal(R.bookProgressPct({ durChapterIndex: 3, durChapterTitle: "第4章", totalChapterNum: 8 }), 50);
  assert.equal(R.bookProgressPct({ durChapterIndex: 0, durChapterTitle: "第1章", totalChapterNum: 8 }), 13);
  assert.equal(R.bookProgressPct({ durChapterIndex: 3, durChapterTitle: "第4章", totalChapterNum: 0 }), null);
  assert.equal(R.bookProgressPct({ durChapterIndex: 0, durChapterTitle: "", totalChapterNum: 8 }), null);
});
