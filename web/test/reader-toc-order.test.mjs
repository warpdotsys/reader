import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const readerSource = fs.readFileSync(path.resolve(here, "../js/reader.js"), "utf8");

function loadHelpers() {
  const first = readerSource.indexOf("  function chapterTocFingerprintKey(");
  const last = readerSource.indexOf("  async function invalidateChapterCachesForBook(");
  assert.ok(first >= 0 && last > first, "reader cache identity helpers not found");
  const context = { R: { currentUserName: () => "reader-user" } };
  vm.runInNewContext(
    readerSource.slice(first, last) +
      "\nthis.helpers = { chapterTocFingerprintKey, chapterIdentityKey, chapterCacheFingerprint };",
    context,
    { filename: "reader-toc-order.js" }
  );
  return context.helpers;
}

test("chapter identity distinguishes fragments sharing one resource", () => {
  const { chapterIdentityKey } = loadHelpers();
  const first = chapterIdentityKey({
    url: "shared.xhtml#part-1",
    startFragmentId: "part-1",
    endFragmentId: "part-2",
  });
  const second = chapterIdentityKey({
    url: "shared.xhtml#part-2",
    startFragmentId: "part-2",
    endFragmentId: "",
  });
  assert.notEqual(first, second);
  assert.equal(first, chapterIdentityKey({
    url: "shared.xhtml#part-1",
    startFragmentId: "part-1",
    endFragmentId: "part-2",
  }));
});

test("chapter cache fingerprint changes when TOC direction or content cleaning changes", () => {
  const { chapterCacheFingerprint } = loadHelpers();
  const base = {
    tocUrl: "https://source.example/toc",
    readConfig: { reverseToc: false, delTag: 0, splitLongChapter: true },
  };
  const normal = chapterCacheFingerprint(base);
  assert.notEqual(normal, chapterCacheFingerprint({
    ...base,
    readConfig: { ...base.readConfig, reverseToc: true },
  }));
  assert.notEqual(normal, chapterCacheFingerprint({
    ...base,
    readConfig: { ...base.readConfig, delTag: 6 },
  }));
  assert.notEqual(normal, chapterCacheFingerprint({
    ...base,
    readConfig: { ...base.readConfig, splitLongChapter: false },
  }));
  assert.notEqual(normal, chapterCacheFingerprint({
    ...base,
    tocUrl: "https://source.example/toc-v2",
  }));
});

test("chapter cache fingerprint key is scoped to user and book URL", () => {
  const { chapterTocFingerprintKey } = loadHelpers();
  assert.equal(
    chapterTocFingerprintKey({ bookUrl: "https://example.test/book/1" }),
    "chapterTocFp@reader-user@https://example.test/book/1"
  );
  assert.notEqual(
    chapterTocFingerprintKey({ bookUrl: "https://example.test/book/1" }),
    chapterTocFingerprintKey({ bookUrl: "https://example.test/book/2" })
  );
});
