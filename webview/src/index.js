// remote-webview —— 用 Playwright 渲染网页并返回结果的 HTTP 服务
//
// 供阅读器处理「需要真实浏览器执行 JavaScript 才能取到正文」的书源。
//
// 与 reader 服务端的契约见 docs/ANALYSIS.md：POST /render.html（JSON），GET /health。
// 十个请求字段与原实现保持一致：url / html / headers / js_source / proxy /
// http_method / body / encode / tag / sourceRegex。

const http = require('http');
const https = require('https');
const { URL } = require('url');
const { webkit, devices } = require('playwright');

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
};

// ---------------------------------------------------------------------------
// 计数器
// ---------------------------------------------------------------------------

let renderingCount = 0; // 正在渲染
let renderedCount = 0; // 累计完成
let queuedCount = 0; // 排队中
let rejectedCount = 0; // 因过载被拒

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

function requestBody(uri, headers, body, encode, timeoutMs) {
  return new Promise((resolve, reject) => {
    let target;
    try {
      target = new URL(uri);
    } catch (e) {
      reject(new Error(`invalid url: ${uri}`));
      return;
    }
    const mod = target.protocol === 'https:' ? https : http;
    const isJson = detectJson(body);
    const payload = Buffer.from(body || '', 'utf-8');

    const req = mod.request(
      {
        protocol: target.protocol,
        hostname: target.hostname,
        port: target.port || (target.protocol === 'https:' ? 443 : 80),
        path: target.pathname + target.search,
        method: 'POST',
        headers: {
          ...(headers || {}),
          // 原实现把 isJson 用 const 后又赋值，赋值失败被 catch 吞掉，
          // 于是这里永远是 form-urlencoded，JSON body 会被目标站拒收。
          'Content-Type': isJson
            ? 'application/json; charset=UTF-8'
            : 'application/x-www-form-urlencoded; charset=UTF-8',
          'Content-Length': payload.length,
        },
        timeout: timeoutMs,
      },
      (res) => {
        const chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('end', () => {
          resolve({
            body: Buffer.concat(chunks).toString(encode || 'utf-8'),
            setCookie: res.headers['set-cookie'] || [],
          });
        });
      }
    );
    req.on('timeout', () => req.destroy(new Error('request timeout')));
    req.on('error', reject);
    req.write(payload);
    req.end();
  });
}

// ---------------------------------------------------------------------------
// 渲染
// ---------------------------------------------------------------------------

const BLOCKED_RESOURCE = /\.(png|jpe?g|gif|webp|ico|bmp|svg|mp4|m4v|webm|mov|mp3|m4a|aac|ogg|wav)(\?|$)/i;

// 真正的渲染主体（render 去掉 finally 里的 cookie 收集，改由外部传入数组）
async function renderInto(payload, setCookies) {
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
  } = payload || {};

  if (!url && !rawHtml) throw new Error('either url or html is required');

  let html = rawHtml;

  if (httpMethod === 'POST') {
    if (!url) throw new Error('http_method=POST requires url');
    const r = await requestBody(url, headers, body, encode, config.loadTimeoutMs);
    html = r.body;
    if (r.setCookie.length) setCookies.push(...r.setCookie);
  }

  const browser = await getBrowser();

  const contextOptions = {
    ...devices['Desktop Safari'],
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

  const context = await browser.newContext(contextOptions);
  try {
    const page = await context.newPage();
    page.setDefaultTimeout(config.loadTimeoutMs);

    await page.route('**/*', (route) => {
      if (BLOCKED_RESOURCE.test(route.request().url())) return route.abort();
      return route.continue();
    });

    const loadOptions = { timeout: config.loadTimeoutMs, waitUntil: 'load' };

    const navigate = async () => {
      if (html) await page.setContent(html, loadOptions);
      else await page.goto(url, loadOptions);
    };

    if (sourceRegex) {
      const re = new RegExp(sourceRegex);
      const matched = new Promise((resolve) => {
        page.on('response', async (response) => {
          try {
            if (re.test(response.request().url())) resolve(await response.text());
          } catch (e) {
            /* skip */
          }
        });
      });
      await navigate();
      if (jsSource) page.evaluate(jsSource).catch(() => {});
      return await Promise.race([
        matched,
        new Promise((_, reject) =>
          setTimeout(() => reject(new Error('sourceRegex not matched within timeout')), config.loadTimeoutMs)
        ),
      ]);
    }

    if (jsSource) {
      await navigate();
      for (let i = 0; i < config.jsSourceMaxTries; i++) {
        let result;
        try {
          result = await page.evaluate(jsSource);
        } catch (e) {
          result = null;
        }
        if (result !== null && result !== undefined && result !== '' && result !== 'null') {
          return typeof result === 'string' ? result : JSON.stringify(result);
        }
        await new Promise((r) => setTimeout(r, config.jsSourceIntervalMs));
      }
      throw new Error('js_source returned nothing before timeout');
    }

    await navigate();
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
    await context.close().catch(() => {});
  }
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
    });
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

module.exports = { server, renderInto };
