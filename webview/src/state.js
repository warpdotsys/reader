// 会话状态持久化
//
// 目的：同一用户访问同一站点时复用 cookie / localStorage，
// 这样登录一次之后，后续抓取不用反复登录；不同用户、不同站点互相隔离。
//
// 存储结构（按域名隔离，符合真实浏览器行为）：
//   {WORKDIR}/.webview/<用户空间>/<域名哈希>.json       Playwright storageState
//   {WORKDIR}/.webview/<用户空间>/<域名哈希>.meta.json  来源信息
//
// 例：
//   /storage/.webview/transwarp/a1b2c3d4.json
//
// 性能：内存里缓存 5 分钟，避免每个请求都读盘；写回是异步的，不阻塞响应。

const fs = require('fs');
const fsp = require('fs/promises');
const path = require('path');
const crypto = require('crypto');

const ROOT = process.env.WEBVIEW_STATE_DIR || path.join(process.env.WORKDIR || '/storage', '.webview');
const CACHE_TTL_MS = Number(process.env.WEBVIEW_STATE_CACHE_MS || 5 * 60 * 1000);

// key = `<userNS>|<host>` → { state, at }
const memCache = new Map();
// 每次保存/导入登录态都会递增，供 cacheFirst 结果缓存判断是否失效。
const generations = new Map();

function safeName(s) {
  // 用户空间名可能带路径分隔符，全部换掉
  return String(s || 'default').replace(/[^A-Za-z0-9._-]/g, '_').slice(0, 64) || 'default';
}

function hostHash(host) {
  return crypto.createHash('sha1').update(String(host || '').toLowerCase()).digest('hex').slice(0, 10);
}

/** 某个 (用户, 站点) 的状态文件路径 */
function statePath(userNS, host) {
  return path.join(ROOT, safeName(userNS), `${hostHash(host)}.json`);
}

/** 从 URL 里取 host；取不到返回空串 */
function hostOf(url) {
  try {
    return new URL(url).hostname.toLowerCase();
  } catch (e) {
    return '';
  }
}

/**
 * 读某个 (用户, 站点) 的状态
 *
 * 返回 storageState 对象，没有则返回 null。
 * 读到坏文件时当作不存在，并打日志，不让一个坏文件拖垮整个请求。
 */
function load(userNS, host) {
  if (!host) return null;
  const key = `${safeName(userNS)}|${host}`;
  const now = Date.now();

  const hit = memCache.get(key);
  if (hit && now - hit.at < CACHE_TTL_MS) return hit.state;

  const p = statePath(userNS, host);
  try {
    const raw = fs.readFileSync(p, 'utf-8');
    const state = JSON.parse(raw);
    // 粗校验：至少要是个对象
    if (!state || typeof state !== 'object') throw new Error('state 不是对象');
    memCache.set(key, { state, at: now });
    return state;
  } catch (e) {
    if (e.code !== 'ENOENT') {
      console.warn(`[state] 读取失败 ${p}: ${e.message}`);
    }
    memCache.set(key, { state: null, at: now });
    return null;
  }
}

/**
 * 写回状态
 *
 * 不阻塞调用方：内部用 fs/promises，失败只打日志。
 * 同时更新内存缓存，避免刚写完又读到旧值。
 */
async function save(userNS, host, state) {
  if (!host || !state) return false;
  const key = `${safeName(userNS)}|${host}`;
  memCache.set(key, { state, at: Date.now() });
  generations.set(key, (generations.get(key) || 0) + 1);

  const p = statePath(userNS, host);
  const dir = path.dirname(p);
  try {
    await fsp.mkdir(dir, { recursive: true });
    // 先写临时文件再 rename，避免写一半断电留下坏文件
    const tmp = `${p}.tmp`;
    await fsp.writeFile(tmp, JSON.stringify(state), 'utf-8');
    await fsp.rename(tmp, p);

    // meta 只是给人看的，失败不影响主流程
    const meta = {
      userNS: safeName(userNS),
      host,
      cookies: (state.cookies || []).length,
      origins: (state.origins || []).length,
      savedAt: new Date().toISOString(),
    };
    await fsp.writeFile(`${dir}/${hostHash(host)}.meta.json`, JSON.stringify(meta, null, 2), 'utf-8');
    return true;
  } catch (e) {
    console.error(`[state] 写入失败 ${p}: ${e.message}`);
    return false;
  }
}

/** 立刻把缓存丢掉，下次读盘（导入了新 cookie 后调） */
function invalidate(userNS, host) {
  const key = `${safeName(userNS)}|${host}`;
  memCache.delete(key);
  generations.set(key, (generations.get(key) || 0) + 1);
}

function generation(userNS, host) {
  return generations.get(`${safeName(userNS)}|${host}`) || 0;
}

/**
 * 直接写入外部导入的 cookie
 *
 * 接受三种格式，统一转成 Playwright storageState：
 *   A. storageState：{ cookies: [...], origins: [...] }
 *   B. netscape：    制表符分隔的 cookie.txt 文本
 *   C. simple：      { cookies: [{ name, value }] }，域名从目标 host 推
 *
 * 校验：cookie 的 domain 必须与 host 匹配（允许父域），否则拒绝——
 * 防误导入，也防把 A 站的 cookie 塞给 B 站。
 */
function normalizeImport(host, format, data) {
  const targetHost = String(host || '').toLowerCase();
  if (!targetHost) throw new Error('缺少目标域名');

  const domainMatches = (d) => {
    const dom = String(d || '').replace(/^\./, '').toLowerCase();
    if (!dom) return false;
    // 同域，或者是 targetHost 的父域
    return targetHost === dom || targetHost.endsWith('.' + dom) || dom.endsWith('.' + targetHost);
  };

  let cookies = [];
  let origins = [];

  if (format === 'storageState') {
    if (!data || typeof data !== 'object') throw new Error('storageState 必须是对象');
    cookies = Array.isArray(data.cookies) ? data.cookies : [];
    origins = Array.isArray(data.origins) ? data.origins : [];
  } else if (format === 'netscape') {
    const text = String(data || '');
    for (const line of text.split('\n')) {
      const t = line.replace(/\r$/, '');
      if (!t || t.startsWith('#')) continue;
      const f = t.split('\t');
      if (f.length < 7) continue;
      const [, , cpath, secure, expires, name, value] = f;
      cookies.push({
        name,
        value,
        domain: f[0],
        path: cpath || '/',
        expires: Number(expires) || -1,
        httpOnly: true,
        secure: String(secure).toUpperCase() === 'TRUE',
        sameSite: 'Lax',
      });
    }
  } else if (format === 'simple') {
    const list = (data && data.cookies) || [];
    for (const c of list) {
      if (!c || !c.name) continue;
      cookies.push({
        name: c.name,
        value: String(c.value ?? ''),
        domain: c.domain || targetHost,
        path: c.path || '/',
        expires: c.expires ?? -1,
        httpOnly: c.httpOnly ?? true,
        secure: c.secure ?? true,
        sameSite: c.sameSite || 'Lax',
      });
    }
  } else {
    throw new Error(`未知格式: ${format}`);
  }

  // 过滤掉域名不匹配的
  const kept = [];
  const rejected = [];
  for (const c of cookies) {
    if (domainMatches(c.domain)) {
      kept.push({
        name: c.name,
        value: c.value,
        domain: c.domain,
        path: c.path || '/',
        expires: c.expires ?? -1,
        httpOnly: c.httpOnly ?? true,
        secure: c.secure ?? true,
        sameSite: c.sameSite || 'Lax',
      });
    } else {
      rejected.push(`${c.name}@${c.domain}`);
    }
  }

  return { state: { cookies: kept, origins }, rejected };
}

/** 列出某个用户空间下已保存的站点（给 UI 用） */
function listSites(userNS) {
  const dir = path.join(ROOT, safeName(userNS));
  try {
    return fs
      .readdirSync(dir)
      .filter((f) => f.endsWith('.meta.json'))
      .map((f) => {
        try {
          return JSON.parse(fs.readFileSync(path.join(dir, f), 'utf-8'));
        } catch (e) {
          return null;
        }
      })
      .filter(Boolean);
  } catch (e) {
    return [];
  }
}

module.exports = {
  ROOT,
  statePath,
  hostOf,
  load,
  save,
  invalidate,
  normalizeImport,
  listSites,
  generation,
};
