import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const storeSource = fs.readFileSync(path.resolve(here, "../js/store.js"), "utf8");

function loadStore() {
  const navigatorState = { onLine: true };
  const R = {
    components: {},
    getCache() { return null; },
    setCache() {},
    removeCache() {},
    toast() {}
  };
  const context = {
    window: {
      R,
      Vue: { reactive(value) { return value; } },
      addEventListener() {},
      removeEventListener() {},
      speechSynthesis: null
    },
    navigator: navigatorState,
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
  return { R, navigatorState };
}

test("browser offline and backend failure stay distinct until a real recovery succeeds", () => {
  const { R } = loadStore();
  assert.equal(R.store.browserOnline, true);
  assert.equal(R.store.networkError, false);

  R.markNetworkFailure();
  assert.equal(R.store.networkError, true);
  assert.equal(R.store.connected, false);

  R.setBrowserOnline(false);
  assert.equal(R.store.browserOnline, false);
  assert.equal(R.store.networkError, true);

  R.setBrowserOnline(true);
  assert.equal(R.store.browserOnline, true);
  assert.equal(R.store.networkError, true);

  R.markNetworkSuccess();
  assert.equal(R.store.networkError, false);
  assert.equal(R.store.connected, true);
});

test("checkConnection skips offline probes and keeps only one probe in flight", async () => {
  const { R, navigatorState } = loadStore();
  let probes = 0;
  let release;
  R.fetchUserInfo = () => {
    probes++;
    return new Promise(resolve => { release = resolve; });
  };

  navigatorState.onLine = false;
  R.setBrowserOnline(false);
  assert.equal(await R.checkConnection(), false);
  assert.equal(probes, 0);

  navigatorState.onLine = true;
  R.setBrowserOnline(true);
  const first = R.checkConnection();
  const duplicate = R.checkConnection();
  assert.equal(await duplicate, false);
  release({ isSuccess: true, data: { secure: false } });
  assert.equal(await first, true);
  assert.equal(probes, 1);
  assert.equal(R.store.networkRetrying, false);
  assert.equal(R.store.networkError, false);
  assert.equal(R.store.connected, true);
});

test("a reachable auth failure does not become a backend-unreachable banner", async () => {
  const { R } = loadStore();
  R.setBrowserOnline(true);
  R.markNetworkSuccess();
  R.fetchUserInfo = async () => null;

  assert.equal(await R.checkConnection(), false);
  assert.equal(R.store.networkError, false);
  assert.equal(R.store.connected, true);
});
