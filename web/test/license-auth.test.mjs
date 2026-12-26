import assert from "node:assert/strict";
import fs from "node:fs";
import test from "node:test";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const apiSource = fs.readFileSync(
  fileURLToPath(new URL("../js/api.js", import.meta.url)),
  "utf8"
);

function setup({ store, responses, promptResult }) {
  const calls = [];
  const window = { R: {} };
  const R = window.R;
  Object.assign(R, {
    apiUrl(path) { return "http://reader.test/reader3" + path; },
    store: Object.assign({
      token: "transwarp:test-token",
      api: "http://reader.test/reader3",
      isManagerMode: false,
      secureKey: "",
      userNS: "default"
    }, store || {}),
    prompt: async () => {
      if (typeof promptResult === "function") return promptResult(calls);
      return promptResult;
    },
    toast() {},
    errText(e) { return String((e && e.message) || e || ""); },
    javaErrText(s) { return String(s || ""); }
  });

  class AbortController {
    constructor() { this.signal = {}; }
    abort() {}
  }

  async function fetchMock(url, init) {
    calls.push({ url: String(url), init });
    const next = responses.shift();
    if (!next) throw new Error("unexpected fetch");
    return { ok: true, status: 200, json: async () => next };
  }

  vm.runInNewContext(apiSource, {
    window,
    location: { origin: "http://reader.test" },
    fetch: fetchMock,
    AbortController,
    setTimeout,
    clearTimeout,
    encodeURIComponent,
    URLSearchParams,
    Error,
    Promise,
    console
  });
  return { R, calls };
}

function query(call) {
  return new URL(call.url).searchParams;
}

test("freshAdmin with cached manager credentials requires a fresh password", async () => {
  const { R, calls } = setup({
    store: { isManagerMode: true, secureKey: "cached-key", userNS: "team-a" },
    responses: [
      { isSuccess: false, errorMsg: "请输入管理密码", data: "NEED_SECURE_KEY" },
      { isSuccess: true, errorMsg: "", data: { status: "valid" } }
    ],
    promptResult: "fresh-key"
  });

  const result = await R.http.post(
    "/license/import",
    { content: "RL2.test" },
    {},
    { silent: true, freshAdmin: true }
  );

  assert.equal(result.isSuccess, true);
  assert.equal(calls.length, 2);
  assert.equal(query(calls[0]).has("secureKey"), false);
  assert.equal(query(calls[0]).has("userNS"), false);
  assert.equal(query(calls[1]).get("secureKey"), "fresh-key");
  assert.equal(query(calls[1]).get("userNS"), "team-a");
  assert.equal(R.store.isManagerMode, true);
  assert.equal(R.store.secureKey, "cached-key");
  assert.equal(R.store.userNS, "team-a");
});

test("freshAdmin from normal mode does not leave manager mode enabled", async () => {
  const { R, calls } = setup({
    responses: [
      { isSuccess: false, errorMsg: "请输入管理密码", data: "NEED_SECURE_KEY" },
      { isSuccess: false, errorMsg: "许可证 payload 编码错误", data: null }
    ],
    promptResult: "fresh-key"
  });

  await assert.rejects(
    R.http.post(
      "/license/import",
      { content: "RL2.bad" },
      {},
      { silent: true, freshAdmin: true }
    ),
    /许可证 payload 编码错误/
  );

  assert.equal(calls.length, 2);
  assert.equal(query(calls[0]).has("secureKey"), false);
  assert.equal(query(calls[1]).get("secureKey"), "fresh-key");
  assert.equal(R.store.isManagerMode, false);
  assert.equal(R.store.secureKey, "");
  assert.equal(R.store.userNS, "default");
});

test("cancelling freshAdmin sends no retry and preserves state", async () => {
  const { R, calls } = setup({
    store: { isManagerMode: true, secureKey: "cached-key", userNS: "team-a" },
    responses: [
      { isSuccess: false, errorMsg: "请输入管理密码", data: "NEED_SECURE_KEY" }
    ],
    promptResult: false
  });

  await assert.rejects(
    R.http.post(
      "/license/remove",
      {},
      {},
      { silent: true, freshAdmin: true }
    ),
    /已取消输入管理密码/
  );

  assert.equal(calls.length, 1);
  assert.equal(query(calls[0]).has("secureKey"), false);
  assert.equal(R.store.isManagerMode, true);
  assert.equal(R.store.secureKey, "cached-key");
  assert.equal(R.store.userNS, "team-a");
});

test("wrong freshAdmin password is rejected and restores prior state", async () => {
  const { R, calls } = setup({
    responses: [
      { isSuccess: false, errorMsg: "请输入管理密码", data: "NEED_SECURE_KEY" },
      { isSuccess: false, errorMsg: "请输入管理密码", data: "NEED_SECURE_KEY" }
    ],
    promptResult: "wrong-key"
  });

  await assert.rejects(
    R.http.post(
      "/license/remove",
      {},
      {},
      { silent: true, freshAdmin: true }
    ),
    /管理密码错误/
  );

  assert.equal(calls.length, 2);
  assert.equal(query(calls[1]).get("secureKey"), "wrong-key");
  assert.equal(R.store.isManagerMode, false);
  assert.equal(R.store.secureKey, "");
});
