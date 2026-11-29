// 反自动化检测
//
// 目标站的常见判定手段与这里对应的处理：
//
//   1. navigator.webdriver === true        → 抹成 false / undefined
//   2. navigator.plugins 为空               → 塞几个占位项
//   3. navigator.languages 只有 en-US       → 与 Accept-Language 保持一致
//   4. window.chrome 缺失                   → 补一个最小骨架
//   5. navigator.permissions.query 异常     → 让 notifications 返回 prompt
//   6. WebGL vendor/renderer 是 SwiftShader → 改成常见显卡串
//   7. Canvas 指纹在无头环境下恒定          → 每个 context 加一点确定性噪点
//   8. 时区与 IP 不符                       → 由调用方的 proxy 决定，这里只对齐 TZ
//
// 只在页面脚本执行前注入（addInitScript），不改目标站代码。
// 噪点用固定种子，保证同一 context 内多次读到的值一致，不会自相矛盾。

/**
 * 注入到每个页面的初始化脚本。
 * @param {object} opts
 * @param {string[]} opts.languages  navigator.languages 要返回的值
 * @param {string}   opts.platform    navigator.platform
 * @param {string}   opts.vendor      WebGL vendor
 * @param {string}   opts.renderer    WebGL renderer
 */
function stealthInit({ languages, platform, vendor, renderer, userAgent, appVersion, hardwareConcurrency, deviceMemory, screen }) {
  // 执行标记：页面里读它即可确认注入是否生效
  try { window.__stealthApplied = true } catch (e) {}
  // ---- userAgent ----
  //
  // Playwright 的 WebKit 会把自己的版本号塞进 UA（Version/27.2 这种），
  // 而真实 Safari 是 17/18。这一条不改，前面所有伪装都白做。
  try {
    if (userAgent) {
      Object.defineProperty(Navigator.prototype, 'userAgent', {
        get: () => userAgent,
        configurable: true,
      })
      Object.defineProperty(Navigator.prototype, 'appVersion', {
        get: () => appVersion || userAgent.replace(/^Mozilla\//, ''),
        configurable: true,
      })
    }
  } catch (e) {}

  // ---- hardwareConcurrency / deviceMemory ----
  try {
    if (hardwareConcurrency) {
      Object.defineProperty(Navigator.prototype, 'hardwareConcurrency', {
        get: () => hardwareConcurrency, configurable: true,
      })
    }
    if (deviceMemory) {
      Object.defineProperty(Navigator.prototype, 'deviceMemory', {
        get: () => deviceMemory, configurable: true,
      })
    }
  } catch (e) {}

  // ---- screen ----
  try {
    if (screen && screen[0] && screen[1]) {
      const [w, h] = screen
      Object.defineProperty(window.screen, 'width', { get: () => w, configurable: true })
      Object.defineProperty(window.screen, 'height', { get: () => h, configurable: true })
      Object.defineProperty(window.screen, 'availWidth', { get: () => w, configurable: true })
      Object.defineProperty(window.screen, 'availHeight', { get: () => h - 40, configurable: true })
    }
  } catch (e) {}

  // ---- navigator.webdriver ----
  try {
    Object.defineProperty(Navigator.prototype, 'webdriver', {
      get: () => undefined,
      configurable: true,
    })
  } catch (e) {
    /* 某些 WebKit 版本不允许改，忽略 */
  }

  // ---- languages ----
  try {
    Object.defineProperty(Navigator.prototype, 'languages', {
      get: () => languages,
      configurable: true,
    })
    Object.defineProperty(Navigator.prototype, 'language', {
      get: () => languages[0],
      configurable: true,
    })
  } catch (e) {}

  // ---- platform ----
  try {
    Object.defineProperty(Navigator.prototype, 'platform', {
      get: () => platform,
      configurable: true,
    })
  } catch (e) {}

  // ---- plugins / mimeTypes ----
  try {
    const mk = (name, filename, desc) => ({ name, filename, description: desc, length: 1 })
    const plugins = [
      mk('PDF Viewer', 'internal-pdf-viewer', 'Portable Document Format'),
      mk('Chrome PDF Viewer', 'internal-pdf-viewer', 'Portable Document Format'),
      mk('Chromium PDF Viewer', 'internal-pdf-viewer', 'Portable Document Format'),
    ]
    Object.defineProperty(Navigator.prototype, 'plugins', {
      get: () => plugins,
      configurable: true,
    })
    Object.defineProperty(Navigator.prototype, 'mimeTypes', {
      get: () => [{ type: 'application/pdf' }],
      configurable: true,
    })
  } catch (e) {}

  // ---- window.chrome ----
  try {
    if (!window.chrome) {
      window.chrome = {
        app: { isInstalled: false },
        runtime: {},
        loadTimes: function () {},
        csi: function () {},
      }
    }
  } catch (e) {}

  // ---- permissions ----
  try {
    const orig = navigator.permissions.query.bind(navigator.permissions)
    navigator.permissions.query = (params) => {
      if (params && params.name === 'notifications') {
        return Promise.resolve({ state: 'prompt', onchange: null })
      }
      return orig(params)
    }
  } catch (e) {}

  // ---- WebGL ----
  try {
    const patch = (proto) => {
      if (!proto) return
      const orig = proto.getParameter
      proto.getParameter = function (p) {
        // 37445 = UNMASKED_VENDOR_WEBGL, 37446 = UNMASKED_RENDERER_WEBGL
        if (p === 37445) return vendor
        if (p === 37446) return renderer
        return orig.call(this, p)
      }
    }
    if (window.WebGLRenderingContext) patch(WebGLRenderingContext.prototype)
    if (window.WebGL2RenderingContext) patch(WebGL2RenderingContext.prototype)
  } catch (e) {}

  // ---- Canvas 指纹：不做伪装 ----
  //
  // 真实浏览器的 canvas 指纹是确定性的：同样的绘制、同样不重画，读多少次都一样。
  // 机器之间的差异来自 GPU 与抗锯齿实现，那是在 WebKit 之下，改不了。
  //
  // 所以这里只有两个选择，都不好：
  //   非确定性（每次读不一样）→ 同一页读两次就露馅，比不伪装更糟
  //   确定性（每次读一样）    → 所有 context 相同，等于没伪装
  //
  // 结论：不做。宁可保持一个「稳定但普通」的指纹，也不留伪造痕迹。
  // 如果将来要处理这条，得换 Chromium（Playwright 的 chromium 可以 patch
  // 到像素级），WebKit 这条路走不通。
}

/**
 * 按目标站在用的 UA 推断应报的 languages / platform
 */
function profileFor(userAgent) {
  const ua = userAgent || ''
  if (/Windows/i.test(ua)) {
    return {
      languages: ['zh-CN', 'zh', 'en-US', 'en'],
      platform: 'Win32',
      vendor: 'Google Inc. (NVIDIA)',
      renderer: 'ANGLE (NVIDIA, NVIDIA GeForce GTX 1660 Direct3D11 vs_5_0 ps_5_0, D3D11)',
    }
  }
  if (/Macintosh|Mac OS X/i.test(ua)) {
    return {
      languages: ['zh-CN', 'zh', 'en-US', 'en'],
      platform: 'MacIntel',
      vendor: 'Google Inc. (Apple)',
      renderer: 'ANGLE (Apple, Apple M1, OpenGL 4.1)',
    }
  }
  if (/Android/i.test(ua)) {
    return {
      languages: ['zh-CN', 'zh', 'en-US', 'en'],
      platform: 'Linux armv8l',
      vendor: 'Google Inc. (Qualcomm)',
      renderer: 'ANGLE (Qualcomm, Adreno (TM) 650, OpenGL ES 3.2)',
    }
  }
  if (/iPhone|iPad/i.test(ua)) {
    return {
      languages: ['zh-CN', 'zh', 'en-US', 'en'],
      platform: 'iPhone',
      vendor: 'Apple Inc.',
      renderer: 'Apple GPU',
    }
  }
  // 兜底：Linux 桌面
  return {
    languages: ['zh-CN', 'zh', 'en-US', 'en'],
    platform: 'Linux x86_64',
    vendor: 'Google Inc. (Mesa)',
    renderer: 'ANGLE (Mesa, llvmpipe (LLVM 15.0.7, 256 bits), OpenGL 4.5)',
  }
}

/**
 * 给 context 装上反检测脚本
 * @param {import('playwright').BrowserContext} context
 * @param {string} userAgent 本次请求实际使用的 UA
 */
async function applyStealth(context, profile) {
  if (!profile) return null
  await context.addInitScript(stealthInit, profile)
  return profile
}

module.exports = { applyStealth, profileFor, stealthInit }
