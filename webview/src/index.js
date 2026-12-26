// remote-webview —— 用 Playwright 渲染网页并返回结果的 HTTP 服务
//
// 供阅读器处理「需要真实浏览器执行 JavaScript 才能取到正文」的书源。
//
// 与 reader 服务端的契约见 docs/ANALYSIS.md：POST /render.html（JSON），GET /health。
// 兼容原有十个字段，并增加 cacheFirst / overrideUrlRegex / delayTime / resultMode。

const http = require('http');
const { URL } = require('url');
const { webkit, devices } = require('playwright');
const { applyStealth } = require('./stealth');
const state = require('./state');
const { profileFor } = require('./profiles');
const live = require('./live');
const { RenderCache } = require('./render-cache');

// ---------------------------------------------------------------------------
// 配置
// ---------------------------------------------------------------------------

const config = {
  port: Number(process.env.PORT || 8050),
  // 同时渲染的上限。原实现不限并发，每个请求起一个浏览器实例，内存会直接打满。
  maxConcurrent: Number(process.env.MAX_CONCURRENT || 4),
  // 单个渲染任务的总超时（含浏览器启动）
  renderTimeoutMs: Number(process.env.RENDER_TIMEOUT_MS || 30000),
  // 页面加载超时
  loadTimeoutMs: Number(process.env.LOAD_TIMEOUT_MS || 15000),
  // js_source 模式下最多轮询几次
  jsSourceMaxTries: Number(process.env.JS_SOURCE_MAX_TRIES || 30),
  // js_source 两次轮询之间的等待
  jsSourceIntervalMs: Number(process.env.JS_SOURCE_INTERVAL_MS || 100),
  // 请求体上限
  maxBodyBytes: Number(process.env.MAX_BODY_BYTES || 2 * 1024 * 1024),
  // 排队上限，超过直接拒绝，避免请求堆着把内存吃光
  maxQueue: Number(process.env.MAX_QUEUE || 64),
  // cacheFirst 结果缓存
  cacheFirstTtlMs: Number(process.env.CACHE_FIRST_TTL_MS || 5 * 60 * 1000),
  cacheFirstMaxEntries: Number(process.env.CACHE_FIRST_MAX_ENTRIES || 128),
  cacheFirstMaxBytes: Number(process.env.CACHE_FIRST_MAX_BYTES || 1024 * 1024),
  // 无显式 delayTime 时的兼容等待：纯页面 900ms，带 JS 100ms
  defaultSettleDelayMs: Number(process.env.DEFAULT_SETTLE_DELAY_MS || 900),
  jsSettleDelayMs: Number(process.env.JS_SETTLE_DELAY_MS || 100),
};

// ---------------------------------------------------------------------------
// 计数器
// ---------------------------------------------------------------------------

let renderingCount = 0; // 正在渲染
let renderedCount = 0; // 累计完成
let queuedCount = 0; // 排队中
let rejectedCount = 0; // 因过载被拒

const renderCache = new RenderCache({
  ttlMs: config.cacheFirstTtlMs,
  maxEntries: config.cacheFirstMaxEntries,
  maxBytes: config.cacheFirstMaxBytes,
});

// ---------------------------------------------------------------------------
// 并发闸门
// ---------------------------------------------------------------------------

class Gate {
  constructor(limit, maxQueue) {
    this.limit = limit;
    this.maxQueue = maxQueue;
    this.active = 0;
    this.queue = [];
  }

  acquire() {
    if (this.active < this.limit) {
      this.active++;
      queuedCount = this.queue.length;
      return Promise.resolve();
    }
    if (this.queue.length >= this.maxQueue) {
      rejectedCount++;
      queuedCount = this.queue.length;
      return Promise.reject(new Error('busy: too many queued renders'));
    }
    return new Promise((resolve) => {
      this.queue.push(resolve);
      queuedCount = this.queue.length;
    });
  }

  release() {
    this.active--;
    const next = this.queue.shift();
    queuedCount = this.queue.length;
    if (next) {
      this.active++;
      next();
    }
  }
}

const gate = new Gate(config.maxConcurrent, config.maxQueue);

// ---------------------------------------------------------------------------
// 浏览器实例复用
//
// 原实现每个请求都 browser.close()。启动 WebKit 大约 300-800ms，
// 复用实例后每次只新建 context（页面之间仍然互不共享 cookie / storage）。
// ---------------------------------------------------------------------------

let browserPromise = null;
let browserRef = null;

async function getBrowser() {
  if (browserRef && browserRef.isConnected()) return browserRef;
  if (!browserPromise) {
    browserPromise = webkit
      .launch({ headless: true })
      .then((b) => {
        browserRef = b;
        b.on('disconnected', () => {
          browserRef = null;
          browserPromise = null;
        });
        return b;
      })
      .catch((err) => {
        browserPromise = null;
        throw err;
      });
  }
  return browserPromise;
}

async function closeBrowser() {
  if (browserRef) {
    try {
      await browserRef.close();
    } catch (e) {
      /* ignore */
    }
    browserRef = null;
    browserPromise = null;
  }
}

// ---------------------------------------------------------------------------
// 代理串解析
//
// 格式：scheme://host:port@用户名@密码
// 例：socks5://127.0.0.1:1080@user@pass
// ---------------------------------------------------------------------------

function parseProxy(proxy) {
  if (!proxy || typeof proxy !== 'string') return null;
  const m = proxy.match(/^(https?|socks4|socks5):\/\/([^:@/]+):(\d{2,5})(?:@(.+))?$/);
  if (!m) return null;
  const server = `${m[1]}://${m[2]}:${m[3]}`;
  const out = { server };
  if (m[4]) {
    const parts = m[4].split('@');
    if (parts.length >= 2) {
      out.username = parts[0];
      out.password = parts.slice(1).join('@');
    } else {
      out.username = parts[0];
    }
  }
  return out;
}

// ---------------------------------------------------------------------------
// 发一个 POST 请求（用于 http_method: "POST"，先自己取回 html 再塞给页面）
// ---------------------------------------------------------------------------

function detectJson(body) {
  if (typeof body !== 'string' || body.length === 0) return false;
  try {
    JSON.parse(body);
    return true;
  } catch (e) {
    return false;
  }
}



// ---------------------------------------------------------------------------
// 渲染
// ---------------------------------------------------------------------------

const BLOCKED_RESOURCE = /\.(png|jpe?g|gif|webp|ico|bmp|svg|mp4|m4v|webm|mov|mp3|m4a|aac|ogg|wav)(\?|$)/i;

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function normalizeRenderPayload(payload) {
  const value = payload && typeof payload === 'object' ? payload : {};
  const url = typeof value.url === 'string' ? value.url.trim() : '';
  const html = typeof value.html === 'string' ? value.html : '';
  if (!url && !html) throw new Error('either url or html is required');

  const rawDelay = Number(value.delayTime);
  const delayTime = Number.isFinite(rawDelay) && rawDelay > 0
    ? Math.min(Math.floor(rawDelay), config.renderTimeoutMs)
    : 0;
  const sourceRegex = typeof value.sourceRegex === 'string' && value.sourceRegex
    ? value.sourceRegex
    : null;
  const overrideUrlRegex = typeof value.overrideUrlRegex === 'string' && value.overrideUrlRegex
    ? value.overrideUrlRegex
    : null;
  const ruleResult = typeof value.result === 'string'
    ? value.result
    : value.result == null ? '' : JSON.stringify(value.result);

  // 提前编译，非法正则在启动浏览器前以明确错误返回。
  const sourceRe = sourceRegex ? new RegExp(sourceRegex) : null;
  const overrideRe = overrideUrlRegex ? new RegExp(overrideUrlRegex) : null;

  return {
    ...value,
    url,
    html,
    sourceRegex,
    overrideUrlRegex,
    sourceRe,
    overrideRe,
    cacheFirst: value.cacheFirst === true || value.cacheFirst === 'true',
    delayTime,
    resultMode: value.resultMode === 'url' ? 'url' : 'body',
    ruleResult,
    isRule: value.isRule === true || value.isRule === 'true',
    userNS: value.userNS || 'default',
    sourceHost: value.sourceHost || state.hostOf(url) || '',
  };
}

function buildJsEvaluator(jsSource, isRule, ruleResult) {
  if (!isRule) {
    return {
      fn: new Function(jsSource),
      arg: undefined,
    };
  }
  let parsed;
  if (typeof ruleResult === 'string' && ruleResult.length) {
    try {
      parsed = JSON.parse(ruleResult);
    } catch (e) {
      parsed = ruleResult;
    }
  }
  return { fn: new Function('result', jsSource), arg: parsed };
}

function settleDelayFor(options, hasJs) {
  if (options.delayTime > 0) return options.delayTime;
  if (hasJs) return Math.max(0, config.jsSettleDelayMs);
  if (options.sourceRegex || options.overrideUrlRegex) return 0;
  return Math.max(0, config.defaultSettleDelayMs);
}

/**
 * 真正的渲染主体。
 *
 * 原实现只有 sourceRegex 一种监听模式；这里把 sourceRegex 响应截获与
 * overrideUrlRegex 跳转截获合并成一个可中止的 capture Promise，并让
 * delayTime 在页面加载完成且执行 js_source 前生效。
 */
async function renderWithBrowser(options, setCookies) {
  const {
    url,
    html: rawHtml,
    headers,
    js_source: jsSource,
    proxy,
    http_method: httpMethod,
    body,
    encode,
    sourceRegex,
    overrideUrlRegex,
    sourceRe,
    overrideRe,
    resultMode,
    ruleResult,
    isRule,
  } = options;
  const jsEvaluator = jsSource ? buildJsEvaluator(jsSource, isRule, ruleResult) : null;

  let html = rawHtml;

  // http_method=POST 的预请求不能在这里做——那时还没有 page，
  // 只能用 Node 的 https 模块，而 Node 的 TLS 指纹（JA3）与任何浏览器都不同，
  // 目标站或 Cloudflare 在握手阶段就能识别。
  // 挪到 page 建好之后，用页面内的 fetch 发，TLS 指纹就跟着浏览器走。

  const browser = await getBrowser();
  const ns = options.userNS;
  const host = options.sourceHost;
  const stealthProfile = profileFor(ns, proxy || 'direct');
  const explicitUserAgent = headers && typeof headers['User-Agent'] === 'string'
    ? headers['User-Agent']
    : '';
  const effectiveProfile = explicitUserAgent
    ? {
        ...stealthProfile,
        userAgent: explicitUserAgent,
        appVersion: explicitUserAgent.replace(/^Mozilla\//, ''),
      }
    : stealthProfile;

  const contextOptions = {
    ...devices['Desktop Safari'],
    userAgent: effectiveProfile.userAgent,
    screen: {
      width: effectiveProfile.screen[0],
      height: effectiveProfile.screen[1],
    },
    acceptDownloads: false,
    bypassCSP: true,
    ignoreHTTPSErrors: true,
    ...(headers && typeof headers === 'object' ? { extraHTTPHeaders: headers } : {}),
    ...(headers && headers['User-Agent'] ? { userAgent: headers['User-Agent'] } : {}),
  };

  if (proxy) {
    const p = parseProxy(proxy);
    if (!p) throw new Error(`invalid proxy: ${proxy}`);
    contextOptions.proxy = p;
  }

  // ---- 会话状态 ----
  // 同一用户 + 同一站点复用 cookie / localStorage，登录一次后续免登。
  // 不同用户、不同站点互相隔离（存储按 /<用户>/<域名哈希>.json 分）。
  const savedState = state.load(ns, host);
  if (savedState) {
    contextOptions.storageState = savedState;
  }

  const context = await browser.newContext(contextOptions);
  try {
    // 反自动化检测。显式 User-Agent 头只覆盖 UA，其余平台/语言/GPU 仍跟随稳定 profile。
    if (process.env.STEALTH !== '0') {
      await applyStealth(context, effectiveProfile);
    }

    const page = await context.newPage();
    page.setDefaultTimeout(config.loadTimeoutMs);

    let captureSettled = false;
    let captureResolve = null;
    let captureReject = null;
    let captureTimer = null;
    let overrideArmed = httpMethod !== 'POST';
    const capturePromise = sourceRegex || overrideUrlRegex
      ? new Promise((resolve, reject) => {
          captureResolve = resolve;
          captureReject = reject;
          captureTimer = setTimeout(() => {
            if (captureSettled) return;
            captureSettled = true;
            reject(new Error('sourceRegex/overrideUrlRegex not matched within timeout'));
          }, config.loadTimeoutMs);
        })
      : null;

    const finishCapture = (value) => {
      if (captureSettled) return false;
      captureSettled = true;
      if (captureTimer) clearTimeout(captureTimer);
      if (captureResolve) captureResolve(value);
      return true;
    };

    const matchOverride = (candidate) => {
      if (!overrideRe || !overrideArmed || captureSettled) return false;
      if (!overrideRe.test(candidate)) return false;
      finishCapture(candidate);
      return true;
    };

    await page.route('**/*', (route) => {
      const request = route.request();
      if (request.isNavigationRequest() && matchOverride(request.url())) {
        return route.abort();
      }
      if (BLOCKED_RESOURCE.test(request.url())) return route.abort();
      return route.continue();
    });

    page.on('framenavigated', (frame) => {
      if (frame === page.mainFrame()) matchOverride(frame.url());
    });

    const loadOptions = { timeout: config.loadTimeoutMs, waitUntil: 'load' };

    // http_method=POST：用页面内 fetch 预取 HTML。
    // 这样 TLS 指纹、HTTP/2 指纹、UA 全都由浏览器内核负责，与后续导航一致，
    // 不会出现「先 Node 后浏览器」两套指纹的破绽。
    if (httpMethod === 'POST') {
      if (!url) throw new Error('http_method=POST requires url');
      // 先给页面一个同源基准，fetch 才能带对 Origin / Referer
      await page.goto(new URL('/', url).href, { timeout: config.loadTimeoutMs, waitUntil: 'domcontentloaded' }).catch(() => {});
      const fetched = await page.evaluate(
        async ({ u, h, b, enc }) => {
          try {
            const r = await fetch(u, {
              method: 'POST',
              headers: h || {},
              body: b || '',
              credentials: 'include',
            });
            const buf = await r.arrayBuffer();
            const dec = new TextDecoder(enc || 'utf-8');
            return { ok: true, text: dec.decode(buf), setCookie: [] };
          } catch (e) {
            return { ok: false, err: String(e) };
          }
        },
        { u: url, h: headers, b: body, enc: encode }
      );
      if (!fetched.ok) throw new Error(`预请求失败: ${fetched.err}`);
      html = fetched.text;
      overrideArmed = true;
      if (fetched.setCookie && fetched.setCookie.length) setCookies.push(...fetched.setCookie);
    }

    if (sourceRe) {
      page.on('response', (response) => {
        try {
          const responseUrl = response.request().url();
          if (!sourceRe.test(responseUrl)) return;
          if (resultMode === 'url') {
            finishCapture(responseUrl);
            return;
          }
          response.text()
            .then((text) => finishCapture(text))
            .catch(() => {});
        } catch (e) {
          /* skip a broken response and keep waiting */
        }
      });
    }

    const navigate = async () => {
      if (html) await page.setContent(html, loadOptions);
      else await page.goto(url, loadOptions);
    };

    if (capturePromise) {
      const navigation = navigate().then(
        () => ({ ok: true }),
        (err) => ({ ok: false, err })
      );
      const captureSettledSignal = capturePromise.then(() => null, () => null);
      const first = await Promise.race([navigation, captureSettledSignal]);

      if (!captureSettled) {
        if (first && first.ok === false) throw first.err;
        const delay = settleDelayFor(options, Boolean(jsSource));
        if (delay > 0) await sleep(delay);
        if (jsSource && !captureSettled) {
          page.evaluate(jsEvaluator.fn, jsEvaluator.arg).catch(() => {});
        }
      }
      return await capturePromise;
    }

    await navigate();
    const delay = settleDelayFor(options, Boolean(jsSource));
    if (delay > 0) await sleep(delay);

    if (jsSource) {
      for (let i = 0; i < config.jsSourceMaxTries; i++) {
        let result;
        try {
          result = await page.evaluate(jsEvaluator.fn, jsEvaluator.arg);
        } catch (e) {
          result = null;
        }
        if (result !== null && result !== undefined && result !== '' && result !== 'null') {
          if (typeof result === 'string') return result;
          try {
            return JSON.stringify(result);
          } catch (e) {
            return String(result);
          }
        }
        if (i + 1 < config.jsSourceMaxTries) {
          await sleep(config.jsSourceIntervalMs);
        }
      }
      throw new Error('js_source returned nothing before timeout');
    }

    return await page.content();
  } finally {
    try {
      const cookies = await context.cookies();
      for (const c of cookies) {
        setCookies.push(`${c.name}=${c.value}; Path=${c.path || '/'}; Domain=${c.domain}`);
      }
    } catch (e) {
      /* ignore */
    }

    // 回写会话状态。只在有 cookie 或 localStorage 时才写，避免给空站点建文件。
    // 失败只打日志，不影响本次响应。
    try {
      if (host) {
        const st = await context.storageState();
        if ((st.cookies && st.cookies.length) || (st.origins && st.origins.length)) {
          await state.save(ns, host, st);
        }
      }
    } catch (e) {
      console.warn(`[state] 保存 ${ns}/${host} 失败: ${e.message}`);
    }

    await context.close().catch(() => {});
  }
}

async function renderInto(payload, setCookies) {
  const cookieSink = Array.isArray(setCookies) ? setCookies : [];
  const options = normalizeRenderPayload(payload);

  let cacheKey = null;
  if (options.cacheFirst) {
    cacheKey = renderCache.keyFor(options);
    const hit = renderCache.get(cacheKey, state.generation(options.userNS, options.sourceHost));
    if (hit) {
      cookieSink.push(...hit.cookies);
      return hit.value;
    }
  }

  const result = await renderWithBrowser(options, cookieSink);
  if (cacheKey) {
    renderCache.put(
      cacheKey,
      state.generation(options.userNS, options.sourceHost),
      result,
      cookieSink
    );
  }
  return result;
}

// ---------------------------------------------------------------------------
// HTTP 服务
// ---------------------------------------------------------------------------

function sendJson(res, code, obj) {
  const buf = Buffer.from(JSON.stringify(obj), 'utf-8');
  res.writeHead(code, {
    'Content-Type': 'application/json; charset=UTF-8',
    'Content-Length': buf.length,
    'Access-Control-Allow-Origin': '*',
  });
  res.end(buf);
}

function sendText(res, code, text, setCookies) {
  const buf = Buffer.from(typeof text === 'string' ? text : String(text ?? ''), 'utf-8');
  const headers = {
    'Content-Type': 'text/plain; charset=UTF-8',
    'Content-Length': buf.length,
    'Access-Control-Allow-Origin': '*',
  };
  if (setCookies && setCookies.length) {
    // 服务端 RemoteWebview.kt 会读 Set-Cookie 写 CookieStore，
    // 不转发会让依赖会话的书源失效。
    headers['Set-Cookie'] = setCookies;
  }
  res.writeHead(code, headers);
  res.end(buf);
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (c) => {
      total += c.length;
      if (total > config.maxBodyBytes) {
        reject(new Error(`body exceeds ${config.maxBodyBytes} bytes`));
        req.destroy();
        return;
      }
      chunks.push(c);
    });
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf-8')));
    req.on('error', reject);
  });
}

const server = http.createServer(async (req, res) => {
  const pathname = (() => {
    try {
      return new URL(req.url, 'http://localhost').pathname;
    } catch (e) {
      return '';
    }
  })();

  // 预检
  if (req.method === 'OPTIONS') {
    res.writeHead(204, {
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Methods': 'POST, GET, OPTIONS',
      'Access-Control-Allow-Headers': 'Content-Type',
    });
    res.end();
    return;
  }

  if (pathname === '/health') {
    sendJson(res, 200, {
      renderingCount,
      renderedCount,
      queuedCount,
      rejectedCount,
      maxConcurrent: config.maxConcurrent,
      cacheEntries: renderCache.entries.size,
      cacheHits: renderCache.hits,
      cacheMisses: renderCache.misses,
    });
    return;
  }

  // ---- 导入 cookie ----
  //
  //   POST /import-cookies
  //   { userNS, sourceUrl, format: 'storageState'|'netscape'|'simple', data }
  //
  // 校验 cookie 的 domain 必须与 sourceUrl 的 host 匹配（允许父域），
  // 不匹配的丢弃并在响应里列出，避免把 A 站的 cookie 塞给 B 站。
  if (pathname === '/import-cookies') {
    if (req.method !== 'POST') {
      sendJson(res, 405, { ok: false, error: 'method not allowed' });
      return;
    }
    let raw;
    try {
      raw = await readBody(req);
    } catch (e) {
      sendJson(res, 413, { ok: false, error: e.message });
      return;
    }
    let body;
    try {
      body = JSON.parse(raw);
    } catch (e) {
      sendJson(res, 400, { ok: false, error: 'body must be JSON' });
      return;
    }
    const { userNS: iNs, sourceUrl, format = 'storageState', data } = body || {};
    const iHost = state.hostOf(sourceUrl);
    if (!iHost) {
      sendJson(res, 400, { ok: false, error: 'sourceUrl 无效或缺少域名' });
      return;
    }
    try {
      const { state: st, rejected } = state.normalizeImport(iHost, format, data);
      if (!st.cookies.length) {
        sendJson(res, 400, { ok: false, host: iHost, error: '没有域名匹配的 cookie', rejected });
        return;
      }
      const ok = await state.save(iNs || 'default', iHost, st);
      state.invalidate(iNs || 'default', iHost);
      console.log(`[import] ${iNs || 'default'} / ${iHost}: 接收 ${st.cookies.length} 条，丢弃 ${rejected.length} 条`);
      sendJson(res, 200, { ok, host: iHost, kept: st.cookies.length, rejected });
    } catch (e) {
      sendJson(res, 400, { ok: false, host: iHost, error: e.message });
    }
    return;
  }

  // ---- 列出已保存登录态的站点 ----
  if (pathname === '/sites') {
    const ns = (() => {
      try { return new URL(req.url, 'http://localhost').searchParams.get('userNS') || 'default'; }
      catch (e) { return 'default'; }
    })();
    sendJson(res, 200, { ok: true, userNS: ns, sites: state.listSites(ns) });
    return;
  }

  if (pathname !== '/render.html') {
    sendJson(res, 404, { error: 'not found' });
    return;
  }

  if (req.method !== 'POST') {
    sendJson(res, 405, { error: 'method not allowed, use POST' });
    return;
  }

  let raw;
  try {
    raw = await readBody(req);
  } catch (e) {
    sendJson(res, 413, { error: e.message });
    return;
  }

  let payload;
  try {
    payload = JSON.parse(raw);
  } catch (e) {
    sendJson(res, 400, { error: 'body must be JSON' });
    return;
  }

  // 排队
  try {
    await gate.acquire();
  } catch (e) {
    sendJson(res, 503, { error: e.message });
    return;
  }

  renderingCount++;
  const setCookies = [];
  const started = Date.now();

  try {
    const result = await Promise.race([
      renderInto(payload, setCookies),
      new Promise((_, reject) =>
        setTimeout(() => reject(new Error(`render timeout after ${config.renderTimeoutMs}ms`)), config.renderTimeoutMs)
      ),
    ]);
    renderedCount++;
    console.log(
      `[render] ok ${Date.now() - started}ms tag=${payload.tag || '-'} url=${String(payload.url || '').slice(0, 80)}`
    );
    sendText(res, 200, result, setCookies);
  } catch (err) {
    renderedCount++;
    console.log(
      `[render] fail ${Date.now() - started}ms tag=${payload.tag || '-'} ${String(err && err.message).slice(0, 160)}`
    );
    sendText(res, 500, String((err && err.message) || err), setCookies);
  } finally {
    renderingCount--;
    gate.release();
  }
});

server.on('clientError', (err, socket) => {
  if (socket.writable) socket.end('HTTP/1.1 400 Bad Request\r\n\r\n');
});

// ---------------------------------------------------------------------------
// 浏览器直通
//
// 复用 /render.html 的那套指纹与浏览器实例，只是把页面「交给用户操作」。
// 前端连 ws://.../live?userNS=xx&url=https://... 即可看到画面并操作。
// ---------------------------------------------------------------------------
live.mount(server, {
  // 惰性取浏览器，避免启动时就把实例拉起来
  getBrowser,
  buildContextOptions: ({ userNS, host, saved, egress, proxy }) => {
    const profile = profileFor(userNS, egress || 'direct');
    const opts = {
      acceptDownloads: false,
      bypassCSP: true,
      ignoreHTTPSErrors: true,
      viewport: { width: 1280, height: 800 },
      screen: { width: profile.screen[0], height: profile.screen[1] },
      userAgent: profile.userAgent,
      locale: 'zh-CN',
      timezoneId: 'Asia/Shanghai',
    };
    if (saved) opts.storageState = saved;
    const p = parseProxy(proxy);
    if (p) opts.proxy = p;
    return opts;
  },
  profileFor,
  applyStealth,
});

if (require.main === module) {
  server.on('error', (err) => {
    console.error('[server] error', err && err.message);
    process.exitCode = 1;
    closeBrowser().finally(() => process.exit(1));
  });

  server.listen(config.port, '0.0.0.0', () => {
    console.log(
      `Server listening on http://0.0.0.0:${config.port} ` +
        `(concurrency=${config.maxConcurrent}, loadTimeout=${config.loadTimeoutMs}ms)`
    );
  });

  // 优雅退出
  for (const sig of ['SIGINT', 'SIGTERM']) {
    process.on(sig, async () => {
      console.log(`[server] ${sig} received, shutting down`);
      server.close();
      await closeBrowser();
      process.exit(0);
    });
  }

  process.on('uncaughtException', (err) => {
    console.error('[fatal] uncaughtException', err);
  });

  process.on('unhandledRejection', (err) => {
    console.error('[fatal] unhandledRejection', err);
  });
}

module.exports = {
  server,
  closeBrowser,
  renderInto,
  renderWithBrowser,
  normalizeRenderPayload,
  buildJsEvaluator,
  renderCache,
  config,
};
