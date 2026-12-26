import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const readerSource = fs.readFileSync(path.resolve(here, "../js/reader.js"), "utf8");

function loadCatalogResolver() {
  const firstMarker = "function epubDecodePath(";
  const lastMarker = "function onEpubShadowClick(";
  const source = readerSource.slice(
    readerSource.indexOf(firstMarker),
    readerSource.indexOf(lastMarker)
  );
  const origin = "http://127.0.0.1:4396";
  const epubUrl = {
    value: origin + "/book-assets/user/book.epub/index/OEBPS/shared.xhtml?__reader_sandbox=1"
  };
  const rd = {
    index: 0,
    catalog: [
      { url: "shared.xhtml#sec-a", startFragmentId: "sec-a" },
      { url: "shared.xhtml#sec-b", startFragmentId: "sec-b" },
      { url: "nested/next.xhtml#sec-c", startFragmentId: "sec-c" },
      { url: "appendix.xhtml", startFragmentId: null }
    ]
  };
  const context = {
    epubUrl,
    rd,
    URL,
    encodeURIComponent,
    decodeURIComponent,
    ebookBaseHref: () => epubUrl.value
  };
  vm.runInNewContext(
    source + "\nthis.__epubCatalogIndexForUrl = epubCatalogIndexForUrl;",
    context,
    { filename: "reader-epub-catalog.js" }
  );
  return { origin, resolve: context.__epubCatalogIndexForUrl };
}

test("epub catalog resolver distinguishes chapters sharing one xhtml resource", () => {
  const { origin, resolve } = loadCatalogResolver();
  const base = origin + "/book-assets/user/book.epub/index/OEBPS/";

  assert.equal(resolve(base + "shared.xhtml#sec-a"), 0);
  assert.equal(resolve(base + "shared.xhtml#sec-b"), 1);
  assert.equal(resolve(base + "nested/next.xhtml#sec-c"), 2);
  assert.equal(resolve(base + "appendix.xhtml"), 3);
  assert.equal(resolve(base + "shared.xhtml#missing"), 0);
  assert.equal(resolve(base + "missing.xhtml#sec-a"), -1);
});
