import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const apiSource = fs.readFileSync(path.resolve(here, "../js/api.js"), "utf8");

function loadReader() {
  const window = {
    R: {
      store: {
        api: "http://127.0.0.1:5403/reader3",
        shelfConfig: { imageProxy: "serverProxy" }
      }
    }
  };
  const context = {
    window,
    location: { origin: "http://127.0.0.1:5403" },
    encodeURIComponent,
    URLSearchParams,
    AbortController,
    setTimeout,
    clearTimeout,
    console
  };
  vm.runInNewContext(apiSource, context, { filename: "api.js" });
  return window.R;
}

test("coverImageUrl carries book source and book identity through the proxy", () => {
  const R = loadReader();
  const cover = "https://img.example/cover.jpg?sign=abc";
  const book = {
    origin: "https://source.example/",
    bookUrl: "https://source.example/book/42"
  };
  const url = new URL(R.coverImageUrl(cover, false, book));

  assert.equal(url.pathname, "/reader3/cover");
  assert.equal(url.searchParams.get("path"), cover);
  assert.equal(url.searchParams.get("origin"), book.origin);
  assert.equal(url.searchParams.get("bookUrl"), book.bookUrl);
});

test("coverImageUrl remains backward compatible without book context", () => {
  const R = loadReader();
  const cover = "https://img.example/cover.jpg";
  const url = new URL(R.coverImageUrl(cover));

  assert.equal(url.pathname, "/reader3/cover");
  assert.equal(url.searchParams.get("path"), cover);
  assert.equal(url.searchParams.has("origin"), false);
  assert.equal(url.searchParams.has("bookUrl"), false);
});

test("dispatchSourceEvent sends exact book, chapter and result bindings", async () => {
  const R = loadReader();
  let captured = null;
  R.http.post = async (requestPath, data, params, opts) => {
    captured = { requestPath, data, params, opts };
    return { isSuccess: true, data: { ran: true } };
  };

  const out = await R.dispatchSourceEvent(
    { bookUrl: "https://source.example/book", origin: "https://source.example/" },
    "saveRead",
    { index: 7 },
    Date.UTC(2026, 11, 21)
  );

  assert.deepEqual(out, { ran: true });
  assert.equal(captured.requestPath, "/callBack");
  assert.deepEqual(JSON.parse(JSON.stringify(captured.data)), {
    event: "saveRead",
    url: "https://source.example/book",
    bookSourceUrl: "https://source.example/",
    index: 7,
    result: String(Date.UTC(2026, 11, 21))
  });
  assert.equal(captured.opts.silent, true);
  assert.equal(captured.opts.retry, false);
});

test("dispatchSourceEvent supports source-scoped refresh and suppresses failures", async () => {
  const R = loadReader();
  let calls = 0;
  R.http.post = async () => {
    calls++;
    throw new Error("offline");
  };

  const refresh = await R.dispatchSourceEvent(
    { bookSourceUrl: "https://source.example/" },
    "startShelfRefresh"
  );
  const missing = await R.dispatchSourceEvent({}, "startRead");

  assert.equal(refresh, null);
  assert.equal(missing, null);
  assert.equal(calls, 1);
});

test("dispatchSourceEvent skips local books that have no book source", async () => {
  const R = loadReader();
  let calls = 0;
  R.http.post = async () => {
    calls++;
    return { isSuccess: true, data: { ran: true } };
  };

  const byOrigin = await R.dispatchSourceEvent(
    { bookUrl: "legacy-local-id", origin: "loc_book" },
    "startRead",
    { index: 0 }
  );
  const byStoragePath = await R.dispatchSourceEvent(
    { bookUrl: "storage/data/default/Local/book.epub", origin: "" },
    "saveRead",
    { index: 0 }
  );

  assert.equal(byOrigin, null);
  assert.equal(byStoragePath, null);
  assert.equal(calls, 0);
});
