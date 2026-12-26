import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const sourceCode = fs.readFileSync(path.resolve(here, "../js/sources.js"), "utf8");

function loadSources() {
  const R = {
    components: {},
    store: { bookSources: [], rssSources: [], failureSources: [], shelfBooks: [] },
    dlg: {},
    cacheStore: { get: async () => null, set: async () => {}, remove: async () => {}, keys: async () => [] },
    toast() {}
  };
  const context = {
    window: { R },
    Vue: { reactive: (value) => value },
    document: { querySelector: () => null },
    location: { origin: "http://127.0.0.1:4396", pathname: "/", hash: "" },
    URL,
    Blob,
    setTimeout,
    clearTimeout,
    setInterval,
    clearInterval,
    console
  };
  vm.runInNewContext(sourceCode, context, { filename: "sources.js" });
  return { R, context };
}

test("parseExploreGroups splits JSON layout blocks and plain newline groups", () => {
  const { R } = loadSources();
  const array = JSON.stringify([
    { title: "A", url: "/a/{{page}}", style: { layout_flexBasisPercent: 0.5 } },
    { title: "B", url: "/b/{{page}}", style: { layout_flexBasisPercent: 0.5 } },
    { title: "C", url: "/c/{{page}}", style: { layout_flexBasisPercent: 0.25 } }
  ]);
  assert.deepEqual(JSON.parse(JSON.stringify(R.parseExploreGroups(array))), [
    [{ name: "A", url: "/a/{{page}}" }, { name: "B", url: "/b/{{page}}" }],
    [{ name: "C", url: "/c/{{page}}" }]
  ]);
  const text = "玄幻::/xuanhuan/{{page}}\n都市::/dushi/{{page}}";
  assert.deepEqual(JSON.parse(JSON.stringify(R.parseExploreGroups(JSON.stringify(text)))), [
    [{ name: "玄幻", url: "/xuanhuan/{{page}}" }, { name: "都市", url: "/dushi/{{page}}" }]
  ]);
});

test("parseExploreGroups never evaluates imported book-source expressions", () => {
  const { R, context } = loadSources();
  context.window.__r82pwned = false;
  const groups = R.parseExploreGroups("(()=>{window.__r82pwned=true;return []})()");
  assert.deepEqual(Array.from(groups), []);
  assert.equal(context.window.__r82pwned, false);
});

test("parseExploreGroups keeps object URLs containing :: intact", () => {
  const { R } = loadSources();
  const text = "入口::https://example.test/list?q=a::b";
  assert.deepEqual(JSON.parse(JSON.stringify(R.parseExploreGroups(text))), [
    [{ name: "入口", url: "https://example.test/list?q=a::b" }]
  ]);
});