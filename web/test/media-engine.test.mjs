import assert from "node:assert/strict";
import test from "node:test";
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
const engine = require("../js/media-engine.js");

test("media config defaults, normalization and play-mode labels match Android values", () => {
  assert.deepEqual(engine.normalizeMediaConfig(null), {
    openCredits: 0,
    closeCredits: 0,
    playMode: 0,
    playSpeed: 1
  });
  assert.deepEqual(engine.normalizeMediaConfig({
    openCredits: 999,
    closeCredits: "12.6",
    playMode: "list-loop",
    playSpeed: "7.5"
  }), {
    openCredits: 180,
    closeCredits: 13,
    playMode: 3,
    playSpeed: 3
  });
  assert.equal(engine.normalizePlayMode("RANDOM"), 2);
  assert.equal(engine.normalizePlayMode(99), 0);
  assert.equal(engine.normalizePlaySpeed(0.1), 0.5);
  assert.equal(engine.playModeInfo(1).android, "SINGLE_LOOP");
  assert.deepEqual(engine.PLAY_SPEED_PRESETS, [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.5, 3]);
});

test("media volume keeps an explicit mute while a fresh profile defaults to audible", () => {
  assert.equal(engine.normalizeMediaVolume(null, undefined), 100);
  assert.equal(engine.normalizeMediaVolume("", undefined), 100);
  assert.equal(engine.normalizeMediaVolume(0, 80), 0);
  assert.equal(engine.normalizeMediaVolume(null, 65), 65);
  assert.equal(engine.normalizeMediaVolume("180", 65), 100);
});

test("audio start position skips an opening only for a fresh chapter", () => {
  assert.equal(engine.resolveAudioStartPosition({
    savedPosition: 0,
    openCredits: 12,
    duration: 120,
    durationKnown: true
  }), 12);
  assert.equal(engine.resolveAudioStartPosition({
    savedPosition: 36,
    openCredits: 12,
    duration: 120,
    durationKnown: true
  }), 36);
  assert.equal(engine.resolveAudioStartPosition({
    savedPosition: 0,
    openCredits: 12,
    duration: 10,
    durationKnown: true
  }), 0);
  assert.equal(engine.resolveAudioStartPosition({
    savedPosition: 0,
    openCredits: 12,
    durationKnown: false
  }), 12);
});

test("closing-credit skip follows Android threshold without skipping a whole short clip", () => {
  assert.equal(engine.shouldSkipAudioEnd({
    currentTime: 107.9,
    duration: 120,
    closeCredits: 12
  }), false);
  assert.equal(engine.shouldSkipAudioEnd({
    currentTime: 108,
    duration: 120,
    closeCredits: 12
  }), true);
  assert.equal(engine.shouldSkipAudioEnd({
    currentTime: 1,
    duration: 10,
    closeCredits: 10
  }), false);
  assert.equal(engine.shouldSkipAudioEnd({
    currentTime: 0,
    duration: 120,
    closeCredits: 12
  }), false);
});

test("all four Android audio follow-up modes resolve a deterministic target", () => {
  assert.deepEqual(engine.nextPlaybackAction({ mode: 0, index: 1, count: 4 }), {
    action: "navigate",
    queueIndex: 2,
    mode: 0
  });
  assert.deepEqual(engine.nextPlaybackAction({ mode: 0, index: 3, count: 4 }), {
    action: "stop",
    queueIndex: 3,
    mode: 0
  });
  assert.deepEqual(engine.nextPlaybackAction({ mode: 1, index: 2, count: 4 }), {
    action: "reload",
    queueIndex: 2,
    mode: 1
  });
  assert.deepEqual(engine.nextPlaybackAction({ mode: 2, index: 2, count: 4, random: 0.1 }), {
    action: "navigate",
    queueIndex: 0,
    mode: 2
  });
  assert.deepEqual(engine.nextPlaybackAction({ mode: 2, index: 0, count: 1, random: 0 }), {
    action: "reload",
    queueIndex: 0,
    mode: 2
  });
  assert.deepEqual(engine.nextPlaybackAction({ mode: 3, index: 3, count: 4 }), {
    action: "navigate",
    queueIndex: 0,
    mode: 3
  });
  assert.deepEqual(engine.previousPlaybackAction(4, 2), { action: "navigate", queueIndex: 1 });
  assert.deepEqual(engine.previousPlaybackAction(4, 0), { action: "stop", queueIndex: 0 });
});

test("video playlists map volumes and episodes to original catalog indexes", () => {
  const catalog = [
    { title: "第一季", isVolume: true },
    { title: "第1集" },
    { title: "第2集" },
    { title: "第二季", isVolume: true },
    { title: "第3集" },
    { title: "第4集" }
  ];
  const first = engine.buildVideoPlaylist(catalog, { currentIndex: 2 });
  assert.equal(first.volumeIndex, 0);
  assert.deepEqual(first.volumes.map(item => item.index), [0, 3]);
  assert.deepEqual(first.episodes.map(item => item.index), [1, 2]);
  assert.equal(first.episodeIndex, 1);
  assert.equal(first.currentIndex, 2);

  const second = engine.buildVideoPlaylist(catalog, { currentIndex: 4 });
  assert.equal(second.volumeIndex, 1);
  assert.deepEqual(second.episodes.map(item => item.index), [4, 5]);
  assert.equal(second.episodeIndex, 0);
  assert.equal(engine.videoPlaylistTarget(second, 1).chapter.index, 5);
  assert.equal(engine.videoPlaylistTarget(second, 2), null);

  const flat = engine.buildVideoPlaylist([
    { title: "卷首", isVolume: true },
    { title: "线路A" },
    { title: "线路B" }
  ], { currentIndex: 2 });
  assert.deepEqual(flat.episodes.map(item => item.index), [1, 2]);
  assert.equal(flat.episodeIndex, 1);
});

test("video options normalize quality labels, types and relative URLs without mutating input", () => {
  const input = {
    theme: "#3478f6",
    video: {
      url: "../video/main.m3u8",
      defaultQuality: 4,
      quality: [
        { label: "1080P", url: "../video/1080.m3u8", type: "auto" },
        { name: "DASH", url: "https://cdn.example/list.mpd" },
        { name: "禁用", url: "javascript:alert(1)" }
      ]
    },
    danmaku: { id: "fixture", api: "https://api.example/" }
  };
  const options = engine.normalizeVideoOptions(input, function (url) {
    if (url.startsWith("../")) return "http://127.0.0.1:4000/" + url.slice(3);
    return url.replace("__API_ROOT__", "http://127.0.0.1:4000/reader3");
  });

  assert.equal(options.theme, "#3478f6");
  assert.equal(options.video.url, "http://127.0.0.1:4000/video/main.m3u8");
  assert.equal(options.video.type, "hls");
  assert.equal(options.video.defaultQuality, 1);
  assert.deepEqual(options.video.quality, [
    { name: "1080P", url: "http://127.0.0.1:4000/video/1080.m3u8", type: "hls" },
    { name: "DASH", url: "https://cdn.example/list.mpd", type: "dash" }
  ]);
  assert.deepEqual(options.danmaku, { id: "fixture", api: "https://api.example/" });
  assert.equal(input.video.quality[0].name, undefined);
});

test("MPD markup becomes a DASH manifest instead of an unusable URL", () => {
  const xml = "<MPD><Period><AdaptationSet/></Period></MPD>";
  const options = engine.normalizeVideoOptions(xml, value => value);
  assert.equal(options.video.type, "dash");
  assert.equal(options.video.url, "");
  assert.equal(options.__manifestXml, xml);
});

test("LRC parsing and active-line lookup preserve timestamps and untimed lyrics", () => {
  const timed = engine.parseLyric([
    "[ar:测试歌手]",
    "[offset:500]",
    "[00:00.50][00:01.00]第一句",
    "[00:02.25]第二句 &amp; 续句"
  ].join("\n"));
  assert.equal(timed.timed, true);
  assert.deepEqual(timed.lines.map(line => line.text), ["第一句", "第一句", "第二句 & 续句"]);
  assert.deepEqual(timed.lines.map(line => line.time), [0, 0.5, 1.75]);
  assert.equal(engine.activeLyricIndex(timed.lines, 0.6), 1);
  assert.equal(engine.activeLyricIndex(timed.lines, 2), 2);

  const plain = engine.parseLyric("第一行\n第二行");
  assert.equal(plain.timed, false);
  assert.equal(engine.activeLyricIndex(plain.lines, 999), 0);
  const variables = engine.parseChapterVariable("{\"lyric\":\"[00:01.00]歌词\",\"danmaku\":\"x\"}");
  assert.equal(variables.lyric, "[00:01.00]歌词");
});

test("Bilibili XML danmaku is parsed, ordered, color-normalized and windowed", () => {
  const xml = [
    "<i>",
    "<d p=\"2.50,1,25,16777215,0,0,0,0\">第二条 &amp; 继续</d>",
    "<d p=\"1.25,1,25,16711680,0,0,0,0\">第一条</d>",
    "<d p=\"9.00,4,25,255,0,0,0,0\">太晚</d>",
    "</i>"
  ].join("");
  const parsed = engine.parseDanmaku(xml);
  assert.equal(parsed.sourceFormat, "xml");
  assert.deepEqual(parsed.items.map(item => item.text), ["第一条", "第二条 & 继续", "太晚"]);
  assert.deepEqual(parsed.items.map(item => item.color), ["#ff0000", "#ffffff", "#0000ff"]);
  assert.deepEqual(engine.activeDanmaku(parsed.items, 4, 3, 8).map(item => item.text), [
    "第一条",
    "第二条 & 继续"
  ]);
  assert.deepEqual(engine.activeDanmaku(parsed.items, 12, 3, 8).map(item => item.text), ["太晚"]);
});
