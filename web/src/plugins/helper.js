// import { Message } from "element-ui";
import { getCache } from "../plugins/cache";

/**
 * 把各种形态的错误变成人话。
 *
 * 全项目原来有 102 处 `"xxx失败 " + (error && error.toString())`，
 * 用户看到的是：
 *     加载书架失败 Error: timeout of 300000ms exceeded
 *     加载书源失败 Error: Request failed with status code 500
 * 既说不清是什么失败（后缀是英文技术串），也没告诉用户能不能重试。
 *
 * 这里按「超时 / 连不上 / 登录失效 / 后端出错 / 后端自带错误文案」分类，
 * 用中文说清楚。调用方仍然是 `xxx失败：" + errText(error)`，但后缀可读了。
 */
/*
 * 把「后端原样传回来的 Java 异常字符串」翻译成人话。
 *
 * 失效书源列表里的 error 就是这种：java.net.SocketTimeoutException: timeout、
 * java.io.IOException: unexpected end of stream、java.lang.IllegalArgumentException:
 * json string can not be null...。原来 errText 对字符串是原样返回，于是这些东西
 * 直接摆在用户面前 —— 和「只弹 error.toString()」是同一个毛病。
 *
 * 已经是中文的（比如「名称不能为空」）不匹配任何规则，原样返回。
 */
export const javaErrText = function(raw) {
  const t = String(raw == null ? "" : raw);
  if (!t) return "未知错误";
  if (/UnknownHostException/i.test(t)) return "找不到这个网站（域名解析失败）";
  if (/SocketTimeoutException|Read timed out|timeout/i.test(t))
    return "连接超时，对方网站没响应";
  if (/ConnectException|Failed to connect/i.test(t)) return "连不上对方网站";
  if (/Network is unreachable/i.test(t)) return "网络不通，连不上对方网站";
  if (/SocketException|Connection reset|Broken pipe/i.test(t))
    return "连接被对方断开";
  if (/SSLHandshakeException|SSLPeerUnverified|certificate/i.test(t))
    return "HTTPS 证书校验失败";
  if (/unexpected end of stream/i.test(t)) return "对方网站提前断开了连接";
  if (/responseCode: 40[13]|status code: 40[13]/i.test(t))
    return "对方网站拒绝访问（403）";
  if (/responseCode: 404|status code: 404/i.test(t))
    return "对方网站没有这个页面（404）";
  if (/responseCode: 5\d\d|status code: 5\d\d/i.test(t))
    return "对方网站出错了（5xx）";
  if (/json string can not be null or empty/i.test(t))
    return "对方网站返回了空内容，解析不了";
  if (/Content cannot be null|内容不可空/i.test(t))
    return "对方网站返回了空内容";
  if (/JS 执行失败|ScriptException|EcmaError/i.test(t))
    return "这本书源里的脚本出错了";
  if (/NullPointerException|null cannot be cast/i.test(t))
    return "这个书源的规则拿到了空值，解析中断";
  if (/IndexOutOfBounds|ArrayIndexOutOfBounds/i.test(t))
    return "这个书源取到了不存在的元素，解析中断";
  if (/ClassCastException/i.test(t)) return "这个书源的规则类型不匹配，解析中断";
  if (/NumberFormatException/i.test(t)) return "这个书源给的不是数字，解析中断";
  return t;
};

export const errText = function(error) {
  if (!error) return "未知错误";
  if (typeof error === "string") return javaErrText(error);

  const res = error.response;
  if (res) {
    const st = res.status;
    const body = res.data;
    if (body && typeof body === "object" && body.errorMsg) return body.errorMsg;
    if (st === 401 || st === 403) return "登录已失效（" + st + "），请重新登录";
    if (st === 404) return "这个接口不存在（404）";
    if (st === 429) return "请求太频繁（429），稍后再试";
    if (st >= 500) return "后端出错了（" + st + "），可稍后重试";
    return "请求失败（" + st + "）";
  }

  const msg = error.message || "";
  if (/timeout/i.test(msg)) {
    const ms = error.config && error.config.timeout;
    return ms
      ? "后端响应超时（等了 " + Math.round(ms / 1000) + " 秒）"
      : "后端响应超时";
  }
  if (/Network Error/i.test(msg)) return "连不上后端，检查接口地址或容器状态";
  if (/ECONNABORTED/i.test(msg)) return "请求被中断";
  if (/abort/i.test(msg)) return "请求已取消";
  return msg || String(error);
};

export const formatSize = function(value, scale) {
  if (value == null || value == "") {
    return "0 Bytes";
  }
  var unitArr = new Array(
    "Bytes",
    "KB",
    "MB",
    "GB",
    "TB",
    "PB",
    "EB",
    "ZB",
    "YB"
  );
  var index = 0;
  index = Math.floor(Math.log(value) / Math.log(1024));
  var size = value / Math.pow(1024, index);
  size = size.toFixed(scale || 2);
  return size + " " + unitArr[index];
};

export const LimitResquest = function(limit, process) {
  let currentSum = 0;
  let requests = [];

  async function run() {
    let err, result;
    try {
      ++currentSum;
      handler.leftCount = requests.length;
      const fn = requests.shift();
      result = await fn();
    } catch (error) {
      err = error;
      // console.log("Error", err);
      handler.errorCount++;
    } finally {
      --currentSum;
      handler.requestCount++;
      handler.leftCount = requests.length;
      process && process(handler, result, err);
      if (requests.length > 0) {
        run();
      }
    }
  }

  const handler = reqFn => {
    if (!reqFn || !(reqFn instanceof Function)) {
      return;
    }
    requests.push(reqFn);
    handler.leftCount = requests.length;
    if (currentSum < limit) {
      run();
    }
  };

  handler.requestCount = 0;
  handler.leftCount = 0;
  handler.errorCount = 0;
  /*
   * 原来只有一句 `requests = []` —— **只清空队列，不中止在途请求**。
   *
   * 后果有两个：
   *   1. 用户点「取消」之后，已经发出去的 limit 个请求照旧跑完
   *      （失效书源检测的 limit 是 3~15，timeout 最长 15 秒）
   *   2. 没有任何状态标记，调用方没法区分「取消了」和「跑完了」
   *
   * 补一个 cancelled 标记，调用方可以据此立刻给反馈。
   * 在途请求**不强杀**（axios 的取消需要 AbortController，
   * 而这里的 fn 是调用方自己包的一层，拿不到它的 signal）——
   * 它们会在 timeout 内自然结束，run() 的 finally 里队列已空，不会再补发。
   */
  handler.cancel = () => {
    requests = [];
    handler.cancelled = true;
    handler.leftCount = 0;
  };
  handler.cancelled = false;
  handler.isEnd = () => {
    return !handler.leftCount && !currentSum;
  };

  return handler;
};

export const networkFirstRequest = async function(requestFunc, cacheKey) {
  cacheKey = "localCache@" + cacheKey;
  const res = await requestFunc().catch(networkError => {
    // 请求出错，使用缓存
    // 使用新的异步存储
    return window.$cacheStorage
      .getItem(cacheKey)
      .then(cacheResponse => {
        if (cacheResponse) {
          /* __fromCache 让调用方知道「这是旧数据，不是这次请求的结果」 */
          return { data: cacheResponse, __fromCache: true };
        }
        /*
         * 网络挂了、本地也没缓存 —— 必须把**原始的网络错误**抛出去。
         *
         * 原来这里 return undefined（if 不成立就没有返回值），于是调用方的
         * `.then(response => response.data...)` 直接炸成
         *   「Cannot read properties of undefined (reading 'data')」
         * 用户看到的是一句 JS 内部报错，既不知道是后端连不上，也没有重试提示。
         *
         * 抛原始错误后，errText 能把它归成「连不上后端」或「接口不存在（404）」。
         */
        throw networkError || new Error("请求失败，且本地没有可用缓存");
      })
      .catch(err => {
        // 兼容旧逻辑
        const cacheResponse = getCache(cacheKey);
        if (cacheResponse) {
          return { data: cacheResponse, __fromCache: true };
        }
        throw networkError || err;
      });
  });
  if (res.data && res.data.isSuccess && !res.__fromCache) {
    /* 回退到缓存的响应不写回缓存 —— 它不是这次网络请求的结果 */
    // 使用新的异步存储
    window.$cacheStorage.setItem(cacheKey, res.data).catch(() => {});
  }
  return res;
};

export const cacheFirstRequest = async function(
  requestFunc,
  cacheKey,
  validateCache
) {
  cacheKey = "localCache@" + cacheKey;
  // validateCache === true 时，直接刷新缓存
  if (validateCache !== true) {
    let cacheResponse = await window.$cacheStorage
      .getItem(cacheKey)
      .then(cacheResponse => {
        if (cacheResponse) {
          // 与 JAR (reader-pro) 一致：缓存命中时标记 isCache，便于调用方保存阅读进度
          if (typeof cacheResponse === "object") {
            cacheResponse.isCache = true;
          }
          return cacheResponse;
        }
        // console.log("Cache not found in new cache");
        throw new Error("Cache not found");
      })
      .catch(() => {
        // 兼容旧逻辑
        const cacheResponse = getCache(cacheKey);
        return cacheResponse;
      });
    if (cacheResponse) {
      if (!validateCache || (validateCache && validateCache(cacheResponse))) {
        return { data: cacheResponse };
      }
    }
  }
  const res = await requestFunc();
  if (res.data && res.data.isSuccess) {
    // 使用新的异步存储
    window.$cacheStorage.setItem(cacheKey, res.data).catch(() => {});
  }
  return res;
};

export const isMiniInterface = () => window.innerWidth <= 750;

export const editDistance = function(strA, strB) {
  // Levenshtein Edit Distance
  if (strA === strB) {
    return 1.0;
  }
  if (!strA || !strB) {
    return 0.0;
  }
  const arr = new Array(strA.length + 1);
  for (let i1 = 0; i1 <= strA.length; i1++) {
    arr[i1] = new Array(strB.length + 1);
  }
  for (let i1 = 0; i1 <= strA.length; i1++) {
    for (let i2 = 0; i2 <= strB.length; i2++) {
      if (i1 === 0) {
        arr[0][i2] = i2;
      } else if (i2 === 0) {
        arr[i1][0] = i1;
      } else if (strA.charAt(i1 - 1) === strB.charAt(i2 - 1)) {
        arr[i1][i2] = arr[i1 - 1][i2 - 1];
      } else {
        arr[i1][i2] =
          1 +
          Math.min(
            arr[i1 - 1][i2 - 1],
            Math.min(arr[i1][i2 - 1], arr[i1 - 1][i2])
          );
      }
    }
  }
  return 1 - arr[strA.length][strB.length] / Math.max(strA.length, strB.length);
};

export const loadFont = function(fontName, fontUrl) {
  window.customFonts = window.customFonts || {};
  if (
    !window.customFonts[fontName] ||
    window.customFonts[fontName] !== fontUrl
  ) {
    // 动态插入CSS
    const style = document.createElement("style");
    style.textContent = `
    @font-face {
      font-family: "${fontName}";
      src: url("${fontUrl}");
    }`;
    style.id = "custom-font-" + fontName;
    document.head.appendChild(style);
    window.customFonts[fontName] = fontUrl;
  }
};

export const removeFont = function(fontName) {
  window.customFonts = window.customFonts || {};
  delete window.customFonts[fontName];
  const nodeList = document.querySelectorAll("#custom-font-" + fontName);
  for (let i = 0; i < nodeList.length; i++) {
    const node = nodeList[i];
    node.remove();
  }
};
