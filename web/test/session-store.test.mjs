import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const storeSource = fs.readFileSync(path.resolve(here, "../js/store.js"), "utf8");

function deferred() {
  let resolve;
  let reject;
  const promise = new Promise((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function loadStore() {
  const cache = new Map();
  const calls = { setCache: 0, toast: [] };
  const R = {
    components: {},
    cacheStore: {
      async get() { return null; },
      async set() {},
      async remove() {},
      async keys() { return []; }
    },
    getCache(key, fallback) { return cache.has(key) ? cache.get(key) : (fallback === undefined ? null : fallback); },
    setCache(key, value) { calls.setCache++; cache.set(key, value); },
    removeCache(key) { cache.delete(key); },
    toast(message, type) { calls.toast.push({ message, type }); }
  };
  const context = {
    window: {
      R,
      Vue: { reactive(value) { return value; } },
      addEventListener() {},
      removeEventListener() {},
      speechSynthesis: null
    },
    Vue: { reactive(value) { return value; } },
    location: { origin: "http://127.0.0.1:4396", pathname: "/", hash: "" },
    document: {
      documentElement: { classList: { toggle() {} }, style: {} },
      body: { classList: { toggle() {} } },
      querySelector() { return null; }
    },
    setTimeout,
    clearTimeout,
    console
  };
  vm.runInNewContext(storeSource, context, { filename: "store.js" });
  return { R, cache, calls };
}

test("restoreUserConfig ignores a late old-session response after account reset", async () => {
  const { R, calls } = loadStore();
  const pending = deferred();
  R.http = { get: () => pending.promise, post: async () => ({ isSuccess: true }) };
  let localLoads = 0;
  R.loadLocalState = () => { localLoads++; };

  const task = R.restoreUserConfig(true);
  R.invalidateUserData();
  const cacheWritesBefore = calls.setCache;
  pending.resolve({
    isSuccess: true,
    data: {
      config: { fontSize: 42 },
      shelfConfig: { viewCate: "column-6" }
    }
  });

  assert.equal(await task, false);
  assert.equal(calls.setCache, cacheWritesBefore);
  assert.equal(localLoads, 0);
});

test("syncUserConfig does not report success into a new session", async () => {
  const { R, calls } = loadStore();
  const pending = deferred();
  R.http = { post: () => pending.promise, get: async () => ({ isSuccess: true, data: {} }) };
  R.setCache("config", { fontSize: 18 });

  const task = R.syncUserConfig(false, true);
  R.invalidateUserData();
  pending.resolve({ isSuccess: true });

  assert.equal(await task, false);
  assert.equal(calls.toast.length, 0);
});

test("loadBookshelf does not mark connected when cache write outlives a session reset", async () => {
  const { R } = loadStore();
  const shelfReply = deferred();
  const cacheWrite = deferred();
  R.http = { get: () => shelfReply.promise };
  R.cacheStore.set = () => cacheWrite.promise;

  const task = R.loadBookshelf(false);
  shelfReply.resolve({
    isSuccess: true,
    data: [{ name: "旧账号书籍", bookUrl: "https://old.example/book" }]
  });
  await Promise.resolve();
  await Promise.resolve();
  R.invalidateUserData();
  cacheWrite.resolve();

  assert.equal(await task, false);
  assert.deepEqual(Array.from(R.store.shelfBooks), []);
  assert.equal(R.store.connected, false);
});

test("session hooks can unsubscribe and every reset advances the generation", () => {
  const { R } = loadStore();
  const calls = [];
  const keep = R.onSessionReset(() => calls.push("keep"));
  const drop = R.onSessionReset(() => calls.push("drop"));
  const before = R.sessionGeneration();

  drop();
  R.invalidateUserData();

  assert.equal(R.isSessionCurrent(before), false);
  assert.equal(R.isSessionCurrent(R.sessionGeneration()), true);
  assert.deepEqual(calls, ["keep"]);
  keep();
});

test("new and active-deleted schemes keep current config and cached list consistent", async () => {
  const { R } = loadStore();
  R.loadLocalState();
  R.newScheme("缓存方案");

  assert.equal(R.store.config.customConfig, "缓存方案");
  assert.equal(R.store.config.configDefaultType, "");
  assert.ok(R.getCache("customConfigList").some(item => item.name === "缓存方案"));

  R.setConfig({ configDefaultType: "白天默认" });
  assert.equal(
    R.store.customConfigList.find(item => item.name === "缓存方案")?.configDefaultType,
    "白天默认"
  );
  assert.equal(
    R.store.customConfigList.find(item => item.name === "内置白天")?.configDefaultType,
    ""
  );

  R.confirm = async () => true;
  await R.deleteScheme("缓存方案");
  assert.equal(R.store.config.customConfig, "内置白天");
  assert.equal(R.getCache("customConfigList").some(item => item.name === "缓存方案"), false);
});
