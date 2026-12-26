// 浏览器直通
//
// 用途：把远端浏览器的画面推给用户，把用户的鼠标键盘转发回来，
// 让用户自己在里面登录（含验证码、短信验证、第三方登录）。
//
// 为什么要有这个：Cloudflare 的 Turnstile、起点的腾讯 VM 混淆这类检测，
// 自动化方案要么过不了、要么随时会被跟上。而用户亲手操作是真人行为，
// 没有任何「自动化特征」可言。登录一次之后把 storageState 存下来，
// 后续抓取直接复用，不用再走直通。
//
// 技术选择：
//   Playwright 的 WebKit 不支持 CDP 的 Page.startScreencast（CDP 是 Chromium 的协议），
//   所以用跨浏览器的 page.screenshot 轮询推帧 + page.mouse / page.keyboard 接输入。
//   代价是帧率只有 6-10 fps、延迟 100-300ms，登录够用。

const { WebSocketServer } = require('ws');
const state = require('./state');

// 单个会话的空闲上限：超过这个时间没有输入就自动关，避免浏览器实例堆积
const IDLE_TIMEOUT_MS = Number(process.env.LIVE_IDLE_MS || 5 * 60 * 1000);
// 帧间隔：130ms ≈ 7.7fps
const FRAME_INTERVAL_MS = Number(process.env.LIVE_FRAME_MS || 130);
const JPEG_QUALITY = Number(process.env.LIVE_JPEG_QUALITY || 60);
const MAX_FRAME_WIDTH = Number(process.env.LIVE_MAX_WIDTH || 1280);

/**
 * 把一个 WebSocket 挂到某个页面上
 *
 * @param {import('ws').WebSocket} ws
 * @param {object} opts
 * @param {string} opts.userNS  用户空间
 * @param {string} opts.url     要打开的地址
 * @param {string} opts.startUrl  起始地址（登录页），与 url 相同则直接用 url
 * @param {Function} opts.getBrowser  返回 Promise<Browser>
 * @param {Function} opts.buildContextOptions  由调用方提供的指纹/proxy 配置
 * @param {Function} opts.profileFor  指纹函数，签名 (userNS, egress)
 */
async function attach(ws, opts) {
  const { userNS = 'default', url, startUrl, buildContextOptions, egress = 'direct' } = opts;
  const host = state.hostOf(url || startUrl || '');
  const ns = userNS;

  let context = null;
  let page = null;
  let frameTimer = null;
  let idleTimer = null;
  let closed = false;

  const send = (obj) => {
    if (closed) return;
    try {
      if (ws.readyState === ws.OPEN) ws.send(JSON.stringify(obj));
    } catch (e) {
      /* 连接已断，忽略 */
    }
  };

  const touch = () => {
    if (idleTimer) clearTimeout(idleTimer);
    idleTimer = setTimeout(() => {
      send({ t: 'timeout', msg: '长时间无操作，已自动断开' });
      cleanup();
    }, IDLE_TIMEOUT_MS);
  };

  const stopFrames = () => {
    if (frameTimer) {
      clearInterval(frameTimer);
      frameTimer = null;
    }
  };

  const cleanup = async () => {
    if (closed) return;
    closed = true;
    stopFrames();
    if (idleTimer) clearTimeout(idleTimer);
    try {
      if (context) await context.close();
    } catch (e) {
      /* ignore */
    }
    try {
      ws.close();
    } catch (e) {
      /* ignore */
    }
  };

  try {
    // 复用已保存的登录态；没有就是全新会话
    const browser = await opts.getBrowser();

    const saved = state.load(ns, host);
    const contextOptions = buildContextOptions({ userNS: ns, host, saved, egress });
    const profile = opts.profile
      || (typeof opts.profileFor === 'function' ? opts.profileFor(ns, egress) : null);
    context = await browser.newContext(contextOptions);

    // 反检测注入
    if (opts.applyStealth) {
      await opts.applyStealth(context, profile);
    }

    page = await context.newPage();
    page.setDefaultTimeout(30000);

    // 图片不拦（用户要看验证码图），只拦音视频省带宽
    await page.route('**/*', (route) => {
      const u = route.request().url();
      if (/\.(mp4|m4v|webm|mov|mp3|m4a|aac|ogg|wav)(\?|$)/i.test(u)) return route.abort();
      return route.continue();
    });

    const target = startUrl || url;
    await page.goto(target, { timeout: 30000, waitUntil: 'domcontentloaded' }).catch(() => {});

    const vp = page.viewportSize() || { width: MAX_FRAME_WIDTH, height: 800 };
    send({ t: 'ready', url: target, host, w: vp.width, h: vp.height, reused: !!saved });

    // ---- 推帧 ----
    //
    // 去重要用真正的内容摘要。之前拿 buf.length 当 hash —— 静态页面每帧
    // JPEG 大小完全一样，结果只推了第一帧，看起来像「卡住」。
    // 实测 WebKit 截图本身只要 9ms，瓶颈从来不是截图。
    const crypto = require('crypto');
    let lastHash = null;
    let pushing = false;

    const pushFrame = async () => {
      if (closed || pushing) return;
      pushing = true;
      try {
        const buf = await page.screenshot({
          type: 'jpeg',
          quality: JPEG_QUALITY,
          clip: { x: 0, y: 0, width: vp.width, height: vp.height },
        });
        const h = crypto.createHash('md5').update(buf).digest('hex');
        if (h !== lastHash) {
          lastHash = h;
          send({ t: 'frame', d: buf.toString('base64'), w: vp.width, h: vp.height });
        }
      } catch (e) {
        // 页面正在导航时截图会失败，跳过这一帧
      } finally {
        pushing = false;
      }
    };

    // 首帧立刻推，别让用户盯着空白等一个间隔
    pushFrame();
    frameTimer = setInterval(pushFrame, FRAME_INTERVAL_MS);

    touch();

    // ---- 收输入 ----
    // Playwright 的鼠标/键盘调用都是异步的；如果不按到达顺序串行执行，
    // 连续 click/text/click 会因各自 await 完成顺序不同而插入到错误焦点。
    let inputQueue = Promise.resolve();
    ws.on('message', (raw) => {
      touch();
      const text = raw.toString();
      inputQueue = inputQueue.then(async () => {
        if (closed) return;
        let m;
        try {
          m = JSON.parse(text);
        } catch (e) {
          return;
        }
        switch (m.t) {
          case 'move':
            await page.mouse.move(m.x, m.y);
            break;
          case 'down':
            await page.mouse.down({ button: m.button || 'left' });
            break;
          case 'up':
            await page.mouse.up({ button: m.button || 'left' });
            break;
          case 'click':
            await page.mouse.click(m.x, m.y, { button: m.button || 'left' });
            break;
          case 'wheel':
            await page.mouse.wheel(0, m.dy || 0);
            break;
          case 'key':
            // 单个按键，如 Enter / Tab / Backspace / ArrowDown
            if (m.shift) await page.keyboard.press(`Shift+${m.k}`);
            else await page.keyboard.press(m.k);
            break;
          case 'text':
            // 直接插入文本，绕开 IME 组合过程，中文输入用这个
            await page.keyboard.insertText(m.s || '');
            break;
          case 'nav': {
            // 仅允许 http/https 导航，避免 file:// 或 javascript: 等危险协议
            let parsedNav = null;
            try { parsedNav = new URL(String(m.url || '')); } catch (e) {}
            if (!parsedNav || (parsedNav.protocol !== 'http:' && parsedNav.protocol !== 'https:')) {
              send({ t: 'err', msg: '仅允许跳转 http/https 地址' });
              break;
            }
            await page.goto(parsedNav.href, { timeout: 30000, waitUntil: 'domcontentloaded' }).catch(() => {});
            break;
          }
          case 'back':
            await page.goBack({ timeout: 20000 }).catch(() => {});
            break;
          case 'save': {
            // 用户点「保存登录」：写 storageState 后断开
            stopFrames();
            const st = await context.storageState();
            const ok = await state.save(ns, host, st);
            state.invalidate(ns, host);
            const n = (st.cookies || []).length;
            send({ t: 'saved', ok, host, cookies: n });
            setTimeout(cleanup, 300);
            break;
          }
          case 'eval': {
            // 调试求值默认关闭；仅显式设置 LIVE_ALLOW_EVAL=1 的隔离测试/排查环境启用。
            if (process.env.LIVE_ALLOW_EVAL !== '1') {
              send({ t: 'err', msg: '未启用调试求值' });
              break;
            }
            const v = await page.evaluate(m.code).catch((e) => '__ERR__' + e.message);
            if (m.code.includes('getElementById')) {
              send({ t: 'pos', ...(v || {}) });
            } else {
              send({ t: 'evalResult', value: v });
            }
            break;
          }
          case 'close':
            await cleanup();
            break;
          default:
            break;
        }
      }).catch((e) => {
        send({ t: 'err', msg: String(e.message || e).slice(0, 160) });
      });
    });

    ws.on('close', cleanup);
    ws.on('error', cleanup);
  } catch (e) {
    send({ t: 'err', msg: `建立直通会话失败: ${e.message}` });
    await cleanup();
  }
}

/**
 * 在已有的 HTTP server 上挂 WebSocket
 *
 * 路径：/live?userNS=xxx&url=...&startUrl=...
 *
 * 由调用方提供 browser 与上下文构建函数，保持与 /render.html 一致。
 */
function mount(server, deps) {
  const wss = new WebSocketServer({ noServer: true });

  server.on('upgrade', (req, socket, head) => {
    let parsed;
    try {
      parsed = new URL(req.url, 'http://localhost');
    } catch (e) {
      socket.destroy();
      return;
    }
    if (parsed.pathname !== '/live') {
      socket.destroy();
      return;
    }
    wss.handleUpgrade(req, socket, head, (ws) => {
      const q = parsed.searchParams;
      attach(ws, {
        userNS: q.get('userNS') || 'default',
        url: q.get('url') || '',
        startUrl: q.get('startUrl') || '',
        egress: q.get('egress') || 'direct',
        proxy: q.get('proxy') || '',
        ...deps,
      });
    });
  });

  return wss;
}

module.exports = { mount, attach };
