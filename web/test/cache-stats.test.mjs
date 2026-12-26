import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const coreSource = fs.readFileSync(path.resolve(here, "../js/core.js"), "utf8");
const firstMarker = "  R.cacheKeyCategory = function (key) {";
const lastMarker = "  R.cachePrefix = \"localCache@\";";

function loadCacheClassifier(keys) {
  const source = coreSource.slice(
    coreSource.indexOf(firstMarker),
    coreSource.indexOf(lastMarker)
  );
  const R = {};
  const context = {
    window: { R },
    cacheStore: {
      async keys() { return keys.slice(); },
      async remove() {}
    }
  };
  vm.runInNewContext("const R = window.R;\n" + source, context, { filename: "core-cache.js" });
  return R;
}

const sampleKeys = [
  "localCache@bookSourceList@default",
  "localCache@rssSources@default",
  "localCache@chapterList@default",
  "localCache@R59 书籍_作者@https://example.test/book@chapterContent-0",
  "localCache@ttsData@R59 书籍@abc123",
  "localCache@customPayload@default"
];

test("cache summary classifies chapter content and unknown entries consistently", () => {
  const R = loadCacheClassifier(sampleKeys);
  const summary = R.summarizeLocalCacheKeys(sampleKeys);

  assert.equal(summary.total, 6);
  assert.deepEqual(JSON.parse(JSON.stringify(summary.counts)), {
    bookSourceList: 1,
    rssSources: 1,
    chapterList: 1,
    chapterContent: 1,
    ttsData: 1,
    other: 1
  });
});

test("cache category filters do not mix chapter content with other cache", async () => {
  const R = loadCacheClassifier(sampleKeys);

  const chapterKeys = await R.cacheKeysForCategory("chapterContent");
  const otherKeys = await R.cacheKeysForCategory("other");

  assert.deepEqual(Array.from(chapterKeys), [
    "localCache@R59 书籍_作者@https://example.test/book@chapterContent-0"
  ]);
  assert.deepEqual(Array.from(otherKeys), ["localCache@customPayload@default"]);
});

test("cache summary accepts an empty or malformed key list", () => {
  const R = loadCacheClassifier([]);
  const summary = R.summarizeLocalCacheKeys(null);

  assert.equal(summary.total, 0);
  assert.equal(summary.counts.chapterContent, 0);
  assert.equal(summary.counts.other, 0);
});
