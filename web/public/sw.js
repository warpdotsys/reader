/*
 * Reader PWA runtime is self-contained. The previous copy depended on the
 * Workbox global but the generated page never imported it, so registration
 * could install a worker that failed on every fetch.
 */
const READER_ASSET_VERSION = "__READER_ASSET_VERSION__";
const READER_CACHE_PREFIX = "reader-pwa-" + READER_ASSET_VERSION + "-";
const READER_SHELL_CACHE = READER_CACHE_PREFIX + "shell";
const READER_RUNTIME_CACHE = READER_CACHE_PREFIX + "runtime";
const READER_SHELL_FILES = [
  "/", "/favicon.ico", "/manifest.json", "/vendor/vue.global.prod.js",
  "/js/core.js", "/js/api.js", "/js/store.js", "/js/ui.js", "/js/shelf.js",
  "/js/search.js", "/js/sources.js", "/js/library.js", "/js/account.js",
  "/js/settings.js", "/js/media-engine.js", "/js/reader.js", "/js/media.js", "/js/app.js",
  "/css/app.css", "/css/reader.css", "/css/skin-koodo.css", "/css/skin-midnight.css",
  "/css/skin-swiss.css", "/css/skin-vintage.css", "/css/skin-zen.css",
  "/static/fonts/instrument-sans.woff2", "/static/fonts/noto-sans-sc.woff2",
  "/static/fonts/noto-serif-sc.woff2"
];

self.addEventListener("install", event => {
  event.waitUntil((async () => {
    const cache = await caches.open(READER_SHELL_CACHE);
    await Promise.allSettled(READER_SHELL_FILES.map(async url => {
      const response = await fetch(url, { cache: "reload" });
      if (response.ok) await cache.put(url, response);
    }));
    await self.skipWaiting();
  })());
});

self.addEventListener("activate", event => {
  event.waitUntil((async () => {
    const keys = await caches.keys();
    await Promise.all(keys
      .filter(key => key.startsWith("reader-pwa-") && !key.startsWith(READER_CACHE_PREFIX))
      .map(key => caches.delete(key)));
    await self.clients.claim();
  })());
});

self.addEventListener("fetch", event => {
  const request = event.request;
  if (!request || request.method !== "GET") return;
  let url;
  try { url = new URL(request.url); } catch (e) { return; }
  if (url.origin !== self.location.origin || url.pathname.indexOf("/reader3/") === 0) return;

  if (request.mode === "navigate") {
    event.respondWith((async () => {
      try {
        const response = await fetch(request);
        if (response && response.ok) {
          const cache = await caches.open(READER_SHELL_CACHE);
          try { await cache.put("/", response.clone()); } catch (e) {}
        }
        return response;
      } catch (e) {
        const cache = await caches.open(READER_SHELL_CACHE);
        return (await cache.match(request)) || (await cache.match("/")) || Response.error();
      }
    })());
    return;
  }

  const cacheablePrefixes = ["/js/", "/css/", "/vendor/", "/static/", "/img/", "/bg/"];
  if (!cacheablePrefixes.some(prefix => url.pathname.indexOf(prefix) === 0)) return;
  event.respondWith((async () => {
    const cache = await caches.open(READER_RUNTIME_CACHE);
    const cached = await cache.match(request, { ignoreSearch: true });
    const network = fetch(request).then(async response => {
      if (response && response.ok) {
        try { await cache.put(request, response.clone()); } catch (e) {}
      }
      return response;
    }).catch(() => null);
    return cached || (await network) || Response.error();
  })());
});

self.addEventListener("notificationclick", event => {
  event.notification.close();
  event.waitUntil(self.clients.matchAll({ type: "window", includeUncontrolled: true }).then(clients => {
    const client = clients.find(item => item.url.indexOf(self.location.origin) === 0);
    return client ? client.focus() : self.clients.openWindow("/");
  }));
});

self.addEventListener("message", event => {
  const type = event.data && event.data.type;
  if (type === "CLEAR_HOME_CACHE" || type === "CLEAR_READER_CACHE") {
    event.waitUntil(caches.keys().then(keys => Promise.all(
      keys.filter(key => key.startsWith("reader-pwa-") || key === "home").map(key => caches.delete(key))
    )));
  } else if (type === "CLEAR_RUNTIME_CACHE") {
    event.waitUntil(caches.delete(READER_RUNTIME_CACHE));
  } else if (type === "SKIP_WAITING") {
    event.waitUntil(self.skipWaiting());
  }
});
