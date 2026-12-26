/*
 * Reader 媒体引擎纯逻辑：
 * - 书级播放配置归一化与边界校验
 * - 音频四种播放模式、片头片尾、续播位置
 * - 视频卷/线路/剧集队列
 * - 歌词、弹幕、DPlayer 选项解析
 *
 * 这一层不触碰 DOM，可在浏览器与 Node 测试中复用。
 */
(function (root, factory) {
  "use strict";
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  else {
    root.RMediaEngine = api;
    if (root.R) {
      root.R.MediaEngine = api;
      root.R.mediaEngine = api;
    }
  }
})(typeof globalThis !== "undefined" ? globalThis : this, function () {
  "use strict";

  const PLAY_MODES = Object.freeze([
    Object.freeze({
      value: 0,
      key: "list-end-stop",
      android: "LIST_END_STOP",
      label: "列表停播",
      hint: "按目录顺序播放，播到最后一章停止"
    }),
    Object.freeze({
      value: 1,
      key: "single-loop",
      android: "SINGLE_LOOP",
      label: "单章循环",
      hint: "当前章节播放结束后从头重播"
    }),
    Object.freeze({
      value: 2,
      key: "random",
      android: "RANDOM",
      label: "随机播放",
      hint: "播放结束后随机跳到另一章"
    }),
    Object.freeze({
      value: 3,
      key: "list-loop",
      android: "LIST_LOOP",
      label: "列表循环",
      hint: "按目录顺序播放，末章结束后回到第一章"
    })
  ]);

  const DEFAULT_MEDIA_CONFIG = Object.freeze({
    openCredits: 0,
    closeCredits: 0,
    playMode: 0,
    playSpeed: 1
  });

  const PLAY_SPEED_PRESETS = Object.freeze([0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.5, 3]);

  function finiteNumber(value) {
    if (typeof value === "number") return Number.isFinite(value) ? value : null;
    if (typeof value === "string" && value.trim()) {
      const n = Number(value.trim());
      return Number.isFinite(n) ? n : null;
    }
    return null;
  }

  function clamp(value, min, max) {
    return Math.max(min, Math.min(max, value));
  }

  function normalizePlayMode(value) {
    if (typeof value === "string") {
      const trimmed = value.trim();
      const named = PLAY_MODES.find(function (mode) {
        return mode.key === trimmed.toLowerCase() ||
          mode.android.toLowerCase() === trimmed.toLowerCase() ||
          mode.label === trimmed;
      });
      if (named) return named.value;
      value = trimmed;
    }
    const n = finiteNumber(value);
    if (n === null || Math.floor(n) !== n) return DEFAULT_MEDIA_CONFIG.playMode;
    return n >= 0 && n < PLAY_MODES.length ? n : DEFAULT_MEDIA_CONFIG.playMode;
  }

  function playModeInfo(value) {
    return PLAY_MODES[normalizePlayMode(value)];
  }

  function normalizePlaySpeed(value) {
    const n = finiteNumber(value);
    if (n === null) return DEFAULT_MEDIA_CONFIG.playSpeed;
    const bounded = clamp(n, 0.5, 3);
    return Math.round(bounded * 100) / 100;
  }

  function normalizeMediaVolume(value, fallback) {
    let n = finiteNumber(value);
    if (n === null) n = finiteNumber(fallback);
    if (n === null) n = 100;
    return Math.round(clamp(n, 0, 100));
  }

  function normalizeCredits(value) {
    const n = finiteNumber(value);
    if (n === null) return 0;
    return Math.round(clamp(n, 0, 180));
  }

  function normalizeMediaConfig(raw) {
    let source = raw;
    if (source && typeof source === "object" && source.readConfig &&
      typeof source.readConfig === "object" && source.openCredits === undefined) {
      source = source.readConfig;
    }
    if (!source || typeof source !== "object") source = {};
    return {
      openCredits: normalizeCredits(source.openCredits),
      closeCredits: normalizeCredits(source.closeCredits),
      playMode: normalizePlayMode(source.playMode),
      playSpeed: normalizePlaySpeed(source.playSpeed)
    };
  }

  function parseChapterVariable(value) {
    if (value && typeof value === "object" && !Array.isArray(value)) return Object.assign({}, value);
    if (typeof value !== "string") return {};
    const raw = value.trim();
    if (!raw) return {};
    try {
      const parsed = JSON.parse(raw);
      if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) return parsed;
    } catch (_) {}
    return {};
  }

  function decodeEntities(text) {
    return String(text == null ? "" : text)
      .replace(/&#x([0-9a-f]+);/gi, function (_, hex) {
        const n = parseInt(hex, 16);
        return Number.isFinite(n) && n >= 0 && n <= 0x10ffff ? String.fromCodePoint(n) : "";
      })
      .replace(/&#(\d+);/g, function (_, dec) {
        const n = Number(dec);
        return Number.isFinite(n) && n >= 0 && n <= 0x10ffff ? String.fromCodePoint(n) : "";
      })
      .replace(/&nbsp;/gi, " ")
      .replace(/&quot;/gi, "\"")
      .replace(/&#39;|&apos;/gi, "'")
      .replace(/&lt;/gi, "<")
      .replace(/&gt;/gi, ">")
      .replace(/&amp;/gi, "&");
  }

  function stripSimpleTags(text) {
    return decodeEntities(String(text == null ? "" : text).replace(/<br\s*\/?>/gi, "\n")
      .replace(/<[^>]*>/g, "")).trim();
  }

  function lyricItem(time, text) {
    return {
      time: Math.max(0, Math.round(Number(time || 0) * 100) / 100),
      text: stripSimpleTags(text).slice(0, 500)
    };
  }

  function parseLyric(raw) {
    let source = raw;
    if (source && typeof source === "object") {
      if (typeof source.lyric === "string") source = source.lyric;
      else source = JSON.stringify(source);
    }
    const textValue = String(source == null ? "" : source).replace(/^\uFEFF/, "").trim();
    if (!textValue) return { lines: [], timed: false };

    if (textValue[0] === "{" || textValue[0] === "[") {
      try {
        const parsed = JSON.parse(textValue);
        if (typeof parsed === "string") return parseLyric(parsed);
        if (parsed && typeof parsed === "object" && typeof parsed.lyric === "string") {
          return parseLyric(parsed.lyric);
        }
        if (Array.isArray(parsed)) {
          const lines = parsed.map(function (item) {
            if (typeof item === "string") return lyricItem(0, item);
            return lyricItem(
              item && (item.time ?? item.startTime ?? item.t ?? 0),
              item && (item.text ?? item.lineLyric ?? item.content ?? item.lrc ?? "")
            );
          }).filter(function (item) { return item.text; });
          return { lines: lines, timed: lines.some(function (item) { return item.time > 0; }) };
        }
      } catch (_) {}
    }

    const rawLines = textValue.split(/\r?\n/);
    let offset = 0;
    const offsetMatch = /\[offset:([+-]?\d+)\]/i.exec(textValue);
    if (offsetMatch) offset = Number(offsetMatch[1]) / 1000;
    const timed = [];
    const timestampPattern = /\[(\d{1,3}):(\d{1,2}(?:[.:]\d{1,3})?)\]/g;
    let hasTimestamp = false;
    rawLines.forEach(function (line) {
      timestampPattern.lastIndex = 0;
      const matches = [];
      let match;
      while ((match = timestampPattern.exec(line))) matches.push(match);
      if (!matches.length) return;
      hasTimestamp = true;
      const lyricText = line.replace(timestampPattern, "").trim();
      if (!lyricText) return;
      matches.forEach(function (item) {
        const seconds = Number(String(item[2]).replace(":", "."));
        const time = Number(item[1]) * 60 + seconds - offset;
        timed.push(lyricItem(time, lyricText));
      });
    });
    if (hasTimestamp) {
      timed.sort(function (a, b) { return a.time - b.time; });
      return { lines: timed, timed: timed.some(function (item) { return item.time > 0; }) };
    }

    const lines = rawLines.map(function (line) {
      const clean = line
        .replace(/^\[(?:ar|ti|al|by|offset|re|ve):[^\]]*\]$/i, "")
        .replace(/\s+/g, " ")
        .trim();
      return clean ? lyricItem(0, clean) : null;
    }).filter(Boolean);
    return { lines: lines, timed: false };
  }

  function activeLyricIndex(lines, currentTime) {
    if (!Array.isArray(lines) || !lines.length) return -1;
    const allUntimed = lines.every(function (line) { return !(Number(line.time) > 0); });
    if (allUntimed) return 0;
    const time = Math.max(0, Number(currentTime) || 0);
    let low = 0;
    let high = lines.length - 1;
    let result = -1;
    while (low <= high) {
      const mid = (low + high) >> 1;
      if (Number(lines[mid].time) <= time) {
        result = mid;
        low = mid + 1;
      } else {
        high = mid - 1;
      }
    }
    return result;
  }

  function normalizeDanmakuColor(value) {
    const n = finiteNumber(value);
    if (n !== null) {
      const color = Math.max(0, Math.min(0xffffff, Math.round(n)));
      return "#" + color.toString(16).padStart(6, "0");
    }
    const raw = String(value == null ? "" : value).trim();
    return /^#[0-9a-f]{3,8}$/i.test(raw) ? raw : "#ffffff";
  }

  function normalizeDanmakuItem(item, index) {
    if (!item || typeof item !== "object") return null;
    const time = finiteNumber(item.time ?? item.t ?? item.start ?? item.st);
    const text = stripSimpleTags(item.text ?? item.content ?? item.msg ?? item.m ?? "")
      .replace(/\s+/g, " ")
      .trim()
      .slice(0, 240);
    if (time === null || time < 0 || !text) return null;
    const modeValue = finiteNumber(item.mode ?? item.type ?? item.modeValue ?? item.pos) || 0;
    return {
      time: Math.round(time * 100) / 100,
      text: text,
      color: normalizeDanmakuColor(item.color),
      mode: Math.max(-1, Math.min(9, Math.round(modeValue))),
      id: "d" + index + "-" + Math.round(time * 100)
    };
  }

  function parseDanmaku(raw) {
    let source = raw;
    if (source && typeof source === "object") {
      if (!Array.isArray(source)) source = source.comments ?? source.danmaku ?? source.data ?? source;
      if (source && typeof source === "object" && !Array.isArray(source)) source = [];
      return normalizeDanmakuArray(source);
    }
    const textValue = String(source == null ? "" : source).replace(/^\uFEFF/, "").trim();
    if (!textValue) return { items: [], sourceFormat: "empty" };

    if (textValue[0] === "[" || textValue[0] === "{") {
      try {
        const parsed = JSON.parse(textValue);
        if (Array.isArray(parsed)) {
          const items = normalizeDanmakuArray(parsed);
          return { items: items, sourceFormat: "json" };
        }
        if (parsed && Array.isArray(parsed.comments || parsed.danmaku || parsed.data)) {
          return {
            items: normalizeDanmakuArray(parsed.comments || parsed.danmaku || parsed.data),
            sourceFormat: "json"
          };
        }
      } catch (_) {}
    }

    const xmlItems = [];
    const danmakuPattern = /<d\b[^>]*\bp=["']([^"']+)["'][^>]*>([\s\S]*?)<\/d>/gi;
    let match;
    while ((match = danmakuPattern.exec(textValue))) {
      const fields = match[1].split(",");
      const time = finiteNumber(fields[0]);
      if (time === null || time < 0) continue;
      xmlItems.push(normalizeDanmakuItem({
        time: time,
        mode: fields[1],
        size: fields[2],
        color: fields[3],
        text: decodeEntities(match[2])
      }, xmlItems.length));
    }
    if (xmlItems.length) {
      return { items: xmlItems.filter(Boolean).sort(function (a, b) { return a.time - b.time; }), sourceFormat: "xml" };
    }

    const plain = [];
    textValue.split(/\r?\n/).forEach(function (line) {
      const value = line.trim();
      if (!value) return;
      const parts = value.split(/\t+/);
      const first = finiteNumber(parts[0]);
      if (parts.length > 1 && first !== null) {
        plain.push(normalizeDanmakuItem({ time: first, text: parts.slice(1).join(" ") }, plain.length));
      }
    });
    return { items: plain.filter(Boolean), sourceFormat: plain.length ? "text" : "unknown" };
  }

  function normalizeDanmakuArray(list) {
    if (!Array.isArray(list)) return [];
    return list.slice(0, 5000)
      .map(normalizeDanmakuItem)
      .filter(Boolean)
      .sort(function (a, b) { return a.time - b.time; });
  }

  function activeDanmaku(items, currentTime, windowSeconds, maxItems) {
    if (!Array.isArray(items) || !items.length) return [];
    const time = Math.max(0, Number(currentTime) || 0);
    const windowSize = Math.max(0.5, Number(windowSeconds) || 4.5);
    const limit = Math.max(1, Math.min(20, Number(maxItems) || 8));
    const out = [];
    for (let i = 0; i < items.length; i++) {
      const item = items[i];
      if (!item || !item.text) continue;
      if (item.time > time) break;
      if (item.time >= time - windowSize) out.push(item);
    }
    return out.slice(-limit);
  }

  function resolveAudioStartPosition(options) {
    const opts = options || {};
    const saved = Math.max(0, Number(opts.savedPosition) || 0);
    const duration = Number(opts.duration);
    const known = opts.durationKnown !== false && Number.isFinite(duration) && duration > 0;
    const maximum = known ? Math.max(0, duration - 0.05) : null;
    if (saved > 0) return known ? Math.min(saved, maximum) : saved;
    const credits = normalizeCredits(opts.openCredits);
    if (!credits) return 0;
    if (known && credits >= duration - 0.05) return 0;
    return known ? Math.min(credits, maximum) : credits;
  }

  function shouldSkipAudioEnd(options) {
    const opts = options || {};
    const current = Number(opts.currentTime);
    const duration = Number(opts.duration);
    const credits = normalizeCredits(opts.closeCredits);
    if (!credits || !Number.isFinite(current) || current <= 0) return false;
    if (!Number.isFinite(duration) || duration <= 0) return false;
    if (credits >= duration) return false;
    return current >= duration - credits;
  }

  function nextPlaybackAction(options) {
    const opts = options || {};
    const count = Math.max(0, Math.floor(Number(opts.count) || 0));
    const current = clamp(Math.floor(Number(opts.index) || 0), 0, Math.max(0, count - 1));
    const mode = normalizePlayMode(opts.mode);
    if (!count) return { action: "stop", queueIndex: -1, mode: mode };
    if (mode === 1) return { action: "reload", queueIndex: current, mode: mode };
    if (mode === 2) {
      if (count === 1) return { action: "reload", queueIndex: 0, mode: mode };
      const rawRandom = typeof opts.random === "function" ? opts.random() : opts.random;
      const random = finiteNumber(rawRandom);
      const unit = random === null ? 0 : clamp(random, 0, 0.999999999);
      let target = Math.floor(unit * count);
      if (target === current) target = (target + 1) % count;
      return { action: "navigate", queueIndex: target, mode: mode };
    }
    if (current + 1 < count) return { action: "navigate", queueIndex: current + 1, mode: mode };
    if (mode === 3) return { action: "navigate", queueIndex: 0, mode: mode };
    return { action: "stop", queueIndex: current, mode: mode };
  }

  function previousPlaybackAction(count, index) {
    const size = Math.max(0, Math.floor(Number(count) || 0));
    const current = clamp(Math.floor(Number(index) || 0), 0, Math.max(0, size - 1));
    if (!size || current <= 0) return { action: "stop", queueIndex: current };
    return { action: "navigate", queueIndex: current - 1 };
  }

  function catalogEntry(catalog, index, role) {
    const chapter = catalog[index] || {};
    return {
      index: index,
      title: String(chapter.title || ("第 " + (index + 1) + " 章")),
      url: String(chapter.url || ""),
      isVolume: !!chapter.isVolume,
      role: role || (chapter.isVolume ? "volume" : "episode")
    };
  }

  function buildVideoPlaylist(catalog, options) {
    const list = Array.isArray(catalog) ? catalog : [];
    const opts = options || {};
    const volumeIndices = [];
    list.forEach(function (chapter, index) {
      if (chapter && chapter.isVolume) volumeIndices.push(index);
    });
    const volumes = volumeIndices.map(function (index) { return catalogEntry(list, index, "volume"); });
    const currentIndex = Number.isInteger(Number(opts.currentIndex))
      ? Math.max(0, Math.min(list.length - 1, Number(opts.currentIndex)))
      : -1;

    if (!volumeIndices.length) {
      const episodes = [];
      list.forEach(function (chapter, index) {
        if (chapter && !chapter.isVolume) episodes.push(catalogEntry(list, index, "episode"));
      });
      let episodeIndex = currentIndex >= 0
        ? episodes.findIndex(function (item) { return item.index === currentIndex; })
        : -1;
      if (episodeIndex < 0) {
        episodeIndex = clamp(Math.floor(Number(opts.episodeIndex) || 0), 0, Math.max(0, episodes.length - 1));
      }
      return {
        volumes: [],
        volumeIndex: 0,
        episodes: episodes,
        episodeIndex: episodes.length ? episodeIndex : 0,
        currentIndex: episodes[episodeIndex] ? episodes[episodeIndex].index : -1
      };
    }

    let volumeIndex = clamp(
      Math.floor(Number(opts.volumeIndex) || 0),
      0,
      volumeIndices.length - 1
    );
    if (currentIndex >= 0) {
      for (let i = volumeIndices.length - 1; i >= 0; i--) {
        if (volumeIndices[i] <= currentIndex) {
          volumeIndex = i;
          break;
        }
      }
    }
    const start = volumeIndices[volumeIndex];
    const end = volumeIndex + 1 < volumeIndices.length ? volumeIndices[volumeIndex + 1] : list.length;
    const episodes = [];
    for (let i = start + 1; i < end; i++) {
      if (list[i] && !list[i].isVolume) episodes.push(catalogEntry(list, i, "episode"));
    }
    let episodeIndex = currentIndex > start && currentIndex < end
      ? episodes.findIndex(function (item) { return item.index === currentIndex; })
      : -1;
    if (episodeIndex < 0) {
      episodeIndex = clamp(Math.floor(Number(opts.episodeIndex) || 0), 0, Math.max(0, episodes.length - 1));
    }
    return {
      volumes: volumes,
      volumeIndex: volumeIndex,
      episodes: episodes,
      episodeIndex: episodes.length ? episodeIndex : 0,
      currentIndex: episodes[episodeIndex] ? episodes[episodeIndex].index : -1
    };
  }

  function videoPlaylistTarget(playlist, offset) {
    if (!playlist || !Array.isArray(playlist.episodes) || !playlist.episodes.length) return null;
    const target = Math.floor(Number(playlist.episodeIndex) || 0) + Math.floor(Number(offset) || 0);
    if (target < 0 || target >= playlist.episodes.length) return null;
    return { episodeIndex: target, chapter: playlist.episodes[target] };
  }

  function inferVideoType(url, fallback) {
    const value = String(url || "");
    if (/\.m3u8(?:#|\?|$)/i.test(value)) return "hls";
    if (/\.mpd(?:#|\?|$)/i.test(value)) return "dash";
    if (/\.flv(?:#|\?|$)/i.test(value)) return "flv";
    const declared = String(fallback || "").trim().toLowerCase();
    return declared || "auto";
  }

  function normalizeVideoOptions(raw, resolveUrl) {
    const rawText = typeof raw === "string" ? raw.trim() : "";
    const resolver = typeof resolveUrl === "function"
      ? resolveUrl
      : function (value) { return String(value == null ? "" : value).trim(); };
    const safeUrl = function (value) {
      const resolved = resolver(String(value == null ? "" : value).trim());
      if (!resolved) return "";
      if (/^\s*(?:javascript|vbscript):/i.test(resolved)) return "";
      return resolved;
    };
    let manifestXml = "";
    let parsed = null;

    if (raw && typeof raw === "object" && !Array.isArray(raw)) parsed = raw;
    else if (rawText.startsWith("<")) manifestXml = rawText;
    else if (rawText) {
      try {
        const value = JSON.parse(rawText);
        if (typeof value === "string") parsed = { video: { url: value } };
        else if (value && typeof value === "object" && !Array.isArray(value)) parsed = value;
      } catch (_) {}
      if (!parsed) parsed = { video: { url: rawText } };
    }
    if (!parsed) parsed = { video: { url: "" } };

    const options = Object.assign({}, parsed);
    let video = parsed.video;
    if (typeof video === "string") video = { url: video };
    if (!video || typeof video !== "object" || Array.isArray(video)) video = { url: rawText };
    video = Object.assign({}, video);
    options.video = video;

    const rawQuality = Array.isArray(video.quality)
      ? video.quality
      : (Array.isArray(parsed.quality) ? parsed.quality : []);
    const quality = [];
    rawQuality.forEach(function (item, index) {
      if (!item || typeof item !== "object") return;
      const url = safeUrl(item.url ?? item.src ?? "");
      if (!url) return;
      const copy = Object.assign({}, item);
      copy.name = String(item.name ?? item.label ?? item.title ?? ("线路 " + (index + 1))).trim() || ("线路 " + (index + 1));
      copy.url = url;
      copy.type = inferVideoType(url, item.type);
      delete copy.label;
      quality.push(copy);
    });
    if (quality.length) {
      video.quality = quality;
      const defaultIndex = Number(video.defaultQuality ?? options.defaultQuality);
      video.defaultQuality = Number.isInteger(defaultIndex)
        ? clamp(defaultIndex, 0, quality.length - 1)
        : 0;
    } else {
      delete video.quality;
      delete video.defaultQuality;
    }

    video.url = safeUrl(video.url ?? "");
    if (!video.url && quality.length) video.url = quality[video.defaultQuality || 0].url;
    if (manifestXml) {
      video.url = "";
      video.type = "dash";
      options.__manifestXml = manifestXml;
    } else if (video.url || quality.length) {
      video.type = inferVideoType(video.url, video.type);
    }
    if (options.danmaku && typeof options.danmaku === "object") {
      options.danmaku = Object.assign({}, options.danmaku);
    }
    return options;
  }

  return {
    PLAY_MODES: PLAY_MODES,
    DEFAULT_MEDIA_CONFIG: DEFAULT_MEDIA_CONFIG,
    PLAY_SPEED_PRESETS: PLAY_SPEED_PRESETS,
    normalizePlayMode: normalizePlayMode,
    playModeInfo: playModeInfo,
    normalizePlaySpeed: normalizePlaySpeed,
    normalizeMediaVolume: normalizeMediaVolume,
    normalizeCredits: normalizeCredits,
    normalizeMediaConfig: normalizeMediaConfig,
    parseChapterVariable: parseChapterVariable,
    decodeEntities: decodeEntities,
    parseLyric: parseLyric,
    activeLyricIndex: activeLyricIndex,
    parseDanmaku: parseDanmaku,
    activeDanmaku: activeDanmaku,
    resolveAudioStartPosition: resolveAudioStartPosition,
    shouldSkipAudioEnd: shouldSkipAudioEnd,
    nextPlaybackAction: nextPlaybackAction,
    previousPlaybackAction: previousPlaybackAction,
    buildVideoPlaylist: buildVideoPlaylist,
    videoPlaylistTarget: videoPlaylistTarget,
    inferVideoType: inferVideoType,
    normalizeVideoOptions: normalizeVideoOptions
  };
});
