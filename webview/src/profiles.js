// 浏览器指纹池
//
// 目的：让同一个 (用户, 书源域名) 组合始终拿到同一个指纹，
// 翻页、连续抓取时不会中途变脸；不同用户或不同站点之间互不相干。
//
// 权重来自 StatCounter 2026-10 全球数据：
//   浏览器  Chrome 68.79% / Safari 16.59% / Edge 5.36%
//   桌面 OS Windows 76.65% / macOS 15.67% / Linux 5.63% / ChromeOS 2.04%
// 归一化到 1000，并按「小说站实际访问者偏移动端」做了微调：
//   Windows+Chrome 350 / Android+Chrome 300 / iOS+Safari 150
//   macOS+Safari 120 / Windows+Edge 50 / Linux+Chrome 30
//
// 每个 profile 只描述「这台机器长什么样」，不含 cookie、不含时区。
// 时区由调用方的 proxy 决定，这里不硬编。

// FNV-1a 32 位，用来把 (userNS, host) 稳定映射到池中某一项
function fnv1a(str) {
  let h = 0x811c9dc5
  for (let i = 0; i < str.length; i++) {
    h ^= str.charCodeAt(i)
    h = Math.imul(h, 0x01000193) >>> 0
  }
  return h >>> 0
}

// 同一 base 上的确定性派生：同 seed 永远取到同一个变体
function pick(seed, arr) {
  return arr[seed % arr.length]
}

const CHROME_VERSIONS = ['130.0.0.0', '131.0.0.0', '132.0.0.0']
const EDGE_VERSIONS = ['130.0.0.0', '131.0.0.0']

// 桌面显卡：按真实出货量排序，GTX 系列与 Intel 核显最多
const WIN_GPUS = [
  ['Google Inc. (NVIDIA)', 'ANGLE (NVIDIA, NVIDIA GeForce GTX 1650 Direct3D11 vs_5_0 ps_5_0, D3D11)'],
  ['Google Inc. (NVIDIA)', 'ANGLE (NVIDIA, NVIDIA GeForce GTX 1660 SUPER Direct3D11 vs_5_0 ps_5_0, D3D11)'],
  ['Google Inc. (Intel)', 'ANGLE (Intel, Intel(R) UHD Graphics 630 Direct3D11 vs_5_0 ps_5_0, D3D11)'],
  ['Google Inc. (Intel)', 'ANGLE (Intel, Intel(R) Iris(R) Xe Graphics Direct3D11 vs_5_0 ps_5_0, D3D11)'],
  ['Google Inc. (AMD)', 'ANGLE (AMD, AMD Radeon RX 6600 Direct3D11 vs_5_0 ps_5_0, D3D11)'],
  ['Google Inc. (NVIDIA)', 'ANGLE (NVIDIA, NVIDIA GeForce RTX 3060 Direct3D11 vs_5_0 ps_5_0, D3D11)'],
]

const MAC_GPUS = [
  ['Google Inc. (Apple)', 'ANGLE (Apple, Apple M1, OpenGL 4.1)'],
  ['Google Inc. (Apple)', 'ANGLE (Apple, Apple M2, OpenGL 4.1)'],
  ['Google Inc. (Apple)', 'ANGLE (Apple, Apple M1 Pro, OpenGL 4.1)'],
  ['Google Inc. (Intel Inc.)', 'ANGLE (Intel Inc., Intel(R) Iris(TM) Plus Graphics, OpenGL 4.1)'],
]

const ANDROID_GPUS = [
  ['Google Inc. (Qualcomm)', 'ANGLE (Qualcomm, Adreno (TM) 650, OpenGL ES 3.2)'],
  ['Google Inc. (Qualcomm)', 'ANGLE (Qualcomm, Adreno (TM) 730, OpenGL ES 3.2)'],
  ['Google Inc. (ARM)', 'ANGLE (ARM, Mali-G78, OpenGL ES 3.2)'],
  ['Google Inc. (ARM)', 'ANGLE (ARM, Mali-G710, OpenGL ES 3.2)'],
]

const LINUX_GPUS = [
  ['Google Inc. (Mesa)', 'ANGLE (Mesa, llvmpipe (LLVM 15.0.7, 256 bits), OpenGL 4.5)'],
  ['Google Inc. (Intel)', 'ANGLE (Intel, Mesa Intel(R) UHD Graphics 620 (KBL GT2), OpenGL 4.6)'],
]

// 桌面屏幕：1920x1080 与 2560x1440 是主流
const DESK_SCREENS = [
  [1920, 1080],
  [1920, 1080],
  [1920, 1080],
  [2560, 1440],
  [1366, 768],
  [1536, 864],
]

// 移动屏幕
const MOBILE_SCREENS = [
  [393, 873],
  [390, 844],
  [412, 915],
  [360, 800],
  [430, 932],
]

const ANDROID_VERSIONS = ['13', '14', '15']
const IOS_VERSIONS = ['17_6', '17_7', '18_0', '18_1']

/**
 * 池：每项 1000 分权重里占多少
 * make(seed) 返回一个完整 profile
 */
const POOL = [
  // Windows + Chrome 350
  {
    weight: 350,
    make: (seed) => {
      const v = pick(seed >>> 3, CHROME_VERSIONS)
      const gpu = pick(seed >>> 7, WIN_GPUS)
      const scr = pick(seed >>> 11, DESK_SCREENS)
      return {
        kind: 'win-chrome',
        userAgent:
          `Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) ` +
          `Chrome/${v} Safari/537.36`,
        platform: 'Win32',
        vendor: gpu[0],
        renderer: gpu[1],
        screen: scr,
        hardwareConcurrency: pick(seed >>> 13, [4, 8, 8, 12, 16]),
        deviceMemory: pick(seed >>> 17, [4, 8, 8, 16]),
        mobile: false,
        languages: ['zh-CN', 'zh', 'en-US', 'en'],
      }
    },
  },

  // Android + Chrome 300
  {
    weight: 300,
    make: (seed) => {
      const v = pick(seed >>> 3, CHROME_VERSIONS)
      const av = pick(seed >>> 5, ANDROID_VERSIONS)
      const gpu = pick(seed >>> 7, ANDROID_GPUS)
      const scr = pick(seed >>> 11, MOBILE_SCREENS)
      const model = pick(seed >>> 19, [
        'SM-G991B', 'SM-S918B', 'Pixel 7', 'Pixel 8', '2201117TG', 'V2118A', 'M2101K7AG',
      ])
      return {
        kind: 'android-chrome',
        userAgent:
          `Mozilla/5.0 (Linux; Android ${av}; ${model}) AppleWebKit/537.36 (KHTML, like Gecko) ` +
          `Chrome/${v} Mobile Safari/537.36`,
        platform: 'Linux armv8l',
        vendor: gpu[0],
        renderer: gpu[1],
        screen: scr,
        hardwareConcurrency: pick(seed >>> 13, [4, 6, 8]),
        deviceMemory: pick(seed >>> 17, [2, 3, 4, 6, 8]),
        mobile: true,
        languages: ['zh-CN', 'zh', 'en-US', 'en'],
      }
    },
  },

  // iOS + Safari 150
  {
    weight: 150,
    make: (seed) => {
      const iv = pick(seed >>> 3, IOS_VERSIONS)
      const scr = pick(seed >>> 11, [
        [393, 852], [390, 844], [430, 932], [375, 812], [414, 896],
      ])
      return {
        kind: 'ios-safari',
        userAgent:
          `Mozilla/5.0 (iPhone; CPU iPhone OS ${iv} like Mac OS X) AppleWebKit/605.1.15 ` +
          `(KHTML, like Gecko) Version/${iv.replace('_', '.')} Mobile/15E148 Safari/604.1`,
        platform: 'iPhone',
        vendor: 'Apple Inc.',
        renderer: 'Apple GPU',
        screen: scr,
        hardwareConcurrency: pick(seed >>> 13, [4, 6]),
        deviceMemory: 4,
        mobile: true,
        languages: ['zh-CN', 'zh', 'en-US', 'en'],
      }
    },
  },

  // macOS + Safari 120
  {
    weight: 120,
    make: (seed) => {
      const gpu = pick(seed >>> 7, MAC_GPUS)
      const scr = pick(seed >>> 11, [[1920, 1080], [2560, 1440], [1680, 1050], [1440, 900]])
      const ver = pick(seed >>> 3, ['17.6', '18.0', '18.1'])
      return {
        kind: 'mac-safari',
        userAgent:
          `Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 ` +
          `(KHTML, like Gecko) Version/${ver} Safari/605.1.15`,
        platform: 'MacIntel',
        vendor: gpu[0],
        renderer: gpu[1],
        screen: scr,
        hardwareConcurrency: pick(seed >>> 13, [8, 10, 12]),
        deviceMemory: pick(seed >>> 17, [8, 16]),
        mobile: false,
        languages: ['zh-CN', 'zh', 'en-US', 'en'],
      }
    },
  },

  // Windows + Edge 50
  {
    weight: 50,
    make: (seed) => {
      const v = pick(seed >>> 3, EDGE_VERSIONS)
      const gpu = pick(seed >>> 7, WIN_GPUS)
      const scr = pick(seed >>> 11, DESK_SCREENS)
      return {
        kind: 'win-edge',
        userAgent:
          `Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) ` +
          `Chrome/${v} Safari/537.36 Edg/${v}`,
        platform: 'Win32',
        vendor: gpu[0],
        renderer: gpu[1],
        screen: scr,
        hardwareConcurrency: pick(seed >>> 13, [8, 12, 16]),
        deviceMemory: pick(seed >>> 17, [8, 16]),
        mobile: false,
        languages: ['zh-CN', 'zh', 'en-US', 'en'],
      }
    },
  },

  // Linux + Chrome 30
  {
    weight: 30,
    make: (seed) => {
      const v = pick(seed >>> 3, CHROME_VERSIONS)
      const gpu = pick(seed >>> 7, LINUX_GPUS)
      const scr = pick(seed >>> 11, DESK_SCREENS)
      return {
        kind: 'linux-chrome',
        userAgent:
          `Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) ` +
          `Chrome/${v} Safari/537.36`,
        platform: 'Linux x86_64',
        vendor: gpu[0],
        renderer: gpu[1],
        screen: scr,
        hardwareConcurrency: pick(seed >>> 13, [4, 8, 16]),
        deviceMemory: pick(seed >>> 17, [4, 8, 16]),
        mobile: false,
        languages: ['zh-CN', 'zh', 'en-US', 'en'],
      }
    },
  },
]

const TOTAL_WEIGHT = POOL.reduce((a, b) => a + b.weight, 0) // 1000

/**
 * 取一个稳定 profile
 *
 * 种子由「出口 IP + 用户空间」决定，**不含书源域名**。
 *
 * 原因：真实用户是「一台机器 = 一个出口 IP = 一套指纹」。
 * 如果同一 IP 访问 A 站和 B 站时指纹不同，那比不伪装更假——
 * 目标站与 CF 都拿得到源 IP，一看就知道是同一来源在换脸。
 *
 * 因此：
 *   同一出口 IP + 同一用户 → 访问任何站点指纹都一样（像一台真机）
 *   换代理（出口 IP 变）   → 指纹跟着变（像换了一台机器）
 *   不同用户               → 各自独立，互不影响
 *
 * @param {string} userNS  用户空间名
 * @param {string} egress  出口标识：有代理用代理地址，无代理用本机公网 IP
 */
function profileFor(userNS, egress) {
  const key = `${userNS || 'default'}|${egress || 'direct'}`
  const h = fnv1a(key)

  // 按权重落点
  const slot = h % TOTAL_WEIGHT
  let acc = 0
  for (const item of POOL) {
    acc += item.weight
    if (slot < acc) return item.make(h)
  }
  return POOL[0].make(h)
}

/** 供 /health 或调试用：返回池的构成 */
function describePool() {
  return POOL.map((p) => ({ weight: p.weight, sample: p.make(fnv1a('sample')).kind }))
}

module.exports = { profileFor, describePool, fnv1a }
