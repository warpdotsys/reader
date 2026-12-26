// cacheFirst 的轻量结果缓存。
//
// Playwright 的每个 BrowserContext 都相当于独立无痕会话，不能像 Android
// WebView 的 LOAD_CACHE_ELSE_NETWORK 那样直接复用磁盘缓存。这里缓存完整
// 渲染结果，使 cacheFirst=true 在 TTL 内真正跳过浏览器启动与网络请求。
// 登录态 generation 变化（保存 Cookie 或导入 Cookie）时旧条目自动失效。

const crypto = require('crypto');

class RenderCache {
  constructor({ ttlMs, maxEntries, maxBytes, now = () => Date.now() }) {
    this.ttlMs = Math.max(1, Number(ttlMs) || 1);
    this.maxEntries = Math.max(1, Number(maxEntries) || 1);
    this.maxBytes = Math.max(0, Number(maxBytes) || 0);
    this.now = now;
    this.entries = new Map();
    this.hits = 0;
    this.misses = 0;
  }

  keyFor(payload) {
    const headers = payload && payload.headers && typeof payload.headers === 'object'
      ? Object.keys(payload.headers).sort().map((k) => [k, payload.headers[k]])
      : null;
    const material = {
      url: payload && payload.url,
      html: payload && payload.html,
      headers,
      js_source: payload && payload.js_source,
      proxy: payload && payload.proxy,
      http_method: payload && payload.http_method,
      body: payload && payload.body,
      encode: payload && payload.encode,
      tag: payload && payload.tag,
      sourceRegex: payload && payload.sourceRegex,
      overrideUrlRegex: payload && payload.overrideUrlRegex,
      delayTime: payload && payload.delayTime,
      resultMode: payload && payload.resultMode,
      result: payload && payload.result,
      isRule: !!(payload && payload.isRule),
      userNS: payload && payload.userNS,
      sourceHost: payload && payload.sourceHost,
    };
    return crypto.createHash('sha256').update(JSON.stringify(material)).digest('hex');
  }

  get(key, generation) {
    const entry = this.entries.get(key);
    if (!entry) {
      this.misses++;
      return null;
    }
    if (entry.generation !== generation || this.now() - entry.at >= this.ttlMs) {
      this.entries.delete(key);
      this.misses++;
      return null;
    }
    // Map 的插入顺序同时充当 LRU，命中后移到末尾。
    this.entries.delete(key);
    this.entries.set(key, entry);
    this.hits++;
    return { value: entry.value, cookies: entry.cookies.slice() };
  }

  put(key, generation, value, cookies) {
    const text = typeof value === 'string' ? value : String(value ?? '');
    const size = Buffer.byteLength(text, 'utf8');
    if (this.maxBytes > 0 && size > this.maxBytes) return false;
    if (this.entries.has(key)) this.entries.delete(key);
    this.entries.set(key, {
      generation,
      at: this.now(),
      value: text,
      cookies: Array.isArray(cookies) ? cookies.slice() : [],
      size,
    });
    while (this.entries.size > this.maxEntries) {
      const oldest = this.entries.keys().next().value;
      this.entries.delete(oldest);
    }
    return true;
  }

  clear() {
    this.entries.clear();
    this.hits = 0;
    this.misses = 0;
  }
}

module.exports = { RenderCache };
