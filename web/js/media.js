/* Reader 新前端 · 书源媒体播放桥（openAudioPlayer/openVideoPlayer 的 Web 宿主消费端） */
(function () {
  "use strict";
  const R = window.R;
  R.components = R.components || {};

  const POLL_WAIT_MS = 15000;
  const POLL_TIMEOUT_MS = 26000;
  const POLL_RETRY_MAX_MS = 8000;
  const SPEEDS = [1, 1.25, 1.5, 2, 0.75];
  const vendorPromises = Object.create(null);
  let activeHost = null;

  R.resolveMediaUrl = function (value) {
    const raw = String(value == null ? "" : value).trim();
    if (!raw) return "";
    return raw.replace(/^__API_ROOT__/i, R.apiRoot());
  };

  function validMediaUrl(value) {
    const raw = R.resolveMediaUrl(value);
    if (!raw || /[\u0000-\u001f\u007f]/.test(raw)) return "";
    if (/^https?:\/\//i.test(raw)) return raw;
    if (raw.charAt(0) === "/" && raw.charAt(1) !== "/") return raw;
    return "";
  }

  function sourceLabel(event) {
    const ev = event || {};
    const sourceName = String(ev.sourceName == null ? "" : ev.sourceName).replace(/\s+/g, " ").trim();
    if (sourceName) return sourceName;
    const candidates = [ev.sourceKey, ev.url];
    for (let i = 0; i < candidates.length; i++) {
      const value = String(candidates[i] == null ? "" : candidates[i]).trim();
      if (!/^https?:\/\//i.test(value)) continue;
      try {
        const host = new URL(value).host;
        if (host) return host;
      } catch (e) {}
    }
    return "";
  }

  function normalizeEvent(raw) {
    if (!raw || typeof raw !== "object" || Array.isArray(raw)) return null;
    const url = validMediaUrl(raw.url);
    if (!url) return null;
    return {
      id: String(raw.id == null ? "" : raw.id),
      url: url,
      title: String(raw.title == null ? "" : raw.title).replace(/\s+/g, " ").trim(),
      isAudio: raw.isAudio === true,
      isFloat: raw.isFloat === true,
      sourceKey: raw.sourceKey == null ? "" : String(raw.sourceKey),
      sourceName: String(raw.sourceName == null ? "" : raw.sourceName).replace(/\s+/g, " ").trim(),
      createdAt: Number(raw.createdAt) || 0
    };
  }

  function formatTime(seconds) {
    const value = Math.max(0, Math.floor(Number(seconds) || 0));
    const h = Math.floor(value / 3600);
    const m = Math.floor((value % 3600) / 60);
    const s = value % 60;
    return h > 0 ? h + ":" + R.pad(m) + ":" + R.pad(s) : m + ":" + R.pad(s);
  }

  function formatRate(rate) {
    const value = Number(rate) || 1;
    return (Math.round(value * 100) / 100) + "×";
  }

  function loadVendor(key, globalName, src) {
    if (window[globalName]) return Promise.resolve(window[globalName]);
    if (vendorPromises[key]) return vendorPromises[key];
    const existing = document.querySelector('script[data-reader-media-lib="' + key + '"]');
    const promise = new Promise(function (resolve, reject) {
      function finish() {
        const api = window[globalName];
        if (api) resolve(api);
        else reject(new Error("播放器组件没有正确加载"));
      }
      if (existing) {
        existing.addEventListener("load", finish, { once: true });
        existing.addEventListener("error", function () {
          reject(new Error("播放器组件加载失败"));
        }, { once: true });
        return;
      }
      const script = document.createElement("script");
      script.src = src;
      script.async = true;
      script.dataset.readerMediaLib = key;
      script.addEventListener("load", finish, { once: true });
      script.addEventListener("error", function () {
        reject(new Error("播放器组件加载失败"));
      }, { once: true });
      document.head.appendChild(script);
    });
    vendorPromises[key] = promise.catch(function (err) {
      delete vendorPromises[key];
      throw err;
    });
    return vendorPromises[key];
  }

  function mediaErrorMessage(error) {
    const code = error && Number(error.code);
    if (code === 1) return "播放已中止";
    if (code === 2) return "网络错误，媒体无法加载";
    if (code === 3) return "媒体解码失败";
    if (code === 4) return "当前浏览器不支持该媒体格式";
    return "媒体播放失败";
  }

  R.components["r-media-surface"] = {
    name: "ReaderMediaSurface",
    props: {
      event: { type: Object, required: true },
      compact: { type: Boolean, default: false }
    },
    setup(props) {
      const mediaEl = Vue.ref(null);
      const playing = Vue.ref(false);
      const loading = Vue.ref(true);
      const buffering = Vue.ref(false);
      const blocked = Vue.ref(false);
      const error = Vue.ref("");
      const currentTime = Vue.ref(0);
      const duration = Vue.ref(0);
      const buffered = Vue.ref(0);
      const volume = Vue.ref(1);
      const muted = Vue.ref(false);
      const rate = Vue.ref(1);
      const streamKind = Vue.ref("");

      let hlsPlayer = null;
      let dashPlayer = null;
      let flvPlayer = null;
      let attachToken = 0;
      let autoPlayArmed = true;
      let suppressEvents = false;
      let destroyed = false;

      const isAudio = Vue.computed(function () {
        return props.event.isAudio === true;
      });
      const sourceText = Vue.computed(function () {
        const label = sourceLabel(props.event);
        const kind = isAudio.value ? "书源音频" : "书源视频";
        return label ? kind + " · " + label : kind;
      });
      const progress = Vue.computed(function () {
        if (!(duration.value > 0)) return 0;
        return Math.max(0, Math.min(100, currentTime.value / duration.value * 100));
      });
      const bufferedPercent = Vue.computed(function () {
        if (!(duration.value > 0)) return progress.value;
        return Math.max(progress.value, Math.min(100, buffered.value / duration.value * 100));
      });
      const rangeStyle = Vue.computed(function () {
        return {
          "--progress": progress.value + "%",
          "--buffered": bufferedPercent.value + "%"
        };
      });
      const volumePercent = Vue.computed(function () {
        if (muted.value) return 0;
        return Math.max(0, Math.min(100, volume.value * 100));
      });
      const volumeStyle = Vue.computed(function () {
        return { "--progress": volumePercent.value + "%" };
      });
      const seekMax = Vue.computed(function () {
        return duration.value > 0 ? duration.value : 0;
      });
      const progressText = Vue.computed(function () {
        return formatTime(currentTime.value) + " / " + (duration.value > 0 ? formatTime(duration.value) : "未知时长");
      });
      const streamLabel = Vue.computed(function () {
        return streamKind.value ? streamKind.value + " 流" : "";
      });

      function media() {
        return mediaEl.value || null;
      }

      function hasActiveSource() {
        const el = media();
        if (hlsPlayer || dashPlayer || flvPlayer) return true;
        return !!(el && el.getAttribute("src"));
      }

      function updateBuffered() {
        const el = media();
        if (!el || !el.buffered || !el.buffered.length) {
          buffered.value = 0;
          return;
        }
        let end = 0;
        const t = Number(el.currentTime) || 0;
        for (let i = 0; i < el.buffered.length; i++) {
          try {
            if (el.buffered.start(i) <= t + 0.25) {
              end = Math.max(end, el.buffered.end(i));
            }
          } catch (e) {}
        }
        buffered.value = duration.value > 0 ? Math.min(duration.value, end) : end;
      }

      function fail(message) {
        const el = media();
        error.value = message || "媒体播放失败";
        loading.value = false;
        buffering.value = false;
        blocked.value = false;
        playing.value = false;
        if (el) {
          try { el.pause(); } catch (e) {}
        }
      }

      function playWithPolicy() {
        const el = media();
        if (!el || destroyed || suppressEvents) return;
        if (!el.paused) return;
        try {
          const result = el.play();
          if (result && typeof result.catch === "function") {
            result.catch(function (err) {
              if (destroyed || suppressEvents) return;
              if (err && (err.name === "NotAllowedError" || err.name === "SecurityError")) {
                blocked.value = true;
                loading.value = false;
                return;
              }
              if (err && err.name === "AbortError") return;
              if (err && err.name === "NotSupportedError") {
                fail("当前浏览器不支持该媒体格式");
                return;
              }
              if (!el.error && !loading.value) fail("无法开始播放");
            });
          }
        } catch (e) {
          if (e && (e.name === "NotAllowedError" || e.name === "SecurityError")) blocked.value = true;
        }
      }

      function cleanupMedia() {
        attachToken += 1;
        suppressEvents = true;
        autoPlayArmed = false;
        if (hlsPlayer) {
          try { hlsPlayer.destroy(); } catch (e) {}
          hlsPlayer = null;
        }
        if (dashPlayer) {
          try { dashPlayer.reset(); } catch (e) {}
          dashPlayer = null;
        }
        if (flvPlayer) {
          try {
            flvPlayer.pause();
            flvPlayer.unload();
            flvPlayer.detachMediaElement();
            flvPlayer.destroy();
          } catch (e) {}
          flvPlayer = null;
        }
        const el = media();
        if (el) {
          try { el.pause(); } catch (e) {}
          try {
            el.removeAttribute("src");
            el.load();
          } catch (e) {}
        }
        playing.value = false;
        loading.value = false;
        buffering.value = false;
        blocked.value = false;
      }

      async function attachSource() {
        cleanupMedia();
        suppressEvents = false;
        autoPlayArmed = true;
        const token = ++attachToken;
        error.value = "";
        streamKind.value = "";
        currentTime.value = 0;
        duration.value = 0;
        buffered.value = 0;
        playing.value = false;
        blocked.value = false;
        loading.value = true;
        buffering.value = false;

        const el = media();
        if (!el) return;
        el.preload = "metadata";
        el.volume = 1;
        el.muted = false;
        el.playbackRate = 1;
        volume.value = 1;
        muted.value = false;
        rate.value = 1;

        const url = props.event.url;
        const path = String(url).split(/[?#]/)[0].toLowerCase();
        try {
          if (/\.m3u8$/.test(path)) {
            streamKind.value = "HLS";
            if (el.canPlayType("application/vnd.apple.mpegurl")) {
              el.src = url;
              el.load();
            } else {
              const Hls = await loadVendor("hls", "Hls", "/vendor/hls.min.js");
              if (destroyed || token !== attachToken || !media()) return;
              const hls = new Hls();
              hlsPlayer = hls;
              hls.on(Hls.Events.ERROR, function (_, data) {
                if (destroyed || token !== attachToken) return;
                if (data && data.fatal) fail("HLS 媒体流加载失败");
              });
              hls.loadSource(url);
              hls.attachMedia(el);
            }
          } else if (!props.event.isAudio && /\.mpd$/.test(path)) {
            streamKind.value = "DASH";
            const dash = await loadVendor("dash", "dashjs", "/vendor/dash.all.min.js");
            if (destroyed || token !== attachToken || !media()) return;
            if (!dash || typeof dash.MediaPlayer !== "function") throw new Error("DASH 播放器不可用");
            const player = dash.MediaPlayer().create();
            dashPlayer = player;
            try {
              player.on("error", function () {
                if (!destroyed && token === attachToken) fail("DASH 媒体流加载失败");
              });
            } catch (e) {}
            player.initialize(el, url, false);
          } else if (!props.event.isAudio && /\.flv$/.test(path)) {
            streamKind.value = "FLV";
            const flv = await loadVendor("flv", "flvjs", "/vendor/flv.min.js");
            if (destroyed || token !== attachToken || !media()) return;
            if (!flv || typeof flv.createPlayer !== "function" || !flv.isSupported()) {
              throw new Error("当前浏览器不支持 FLV 播放");
            }
            const player = flv.createPlayer({ type: "flv", url: url, isLive: false, hasAudio: true });
            flvPlayer = player;
            player.on(flv.Events.ERROR, function () {
              if (!destroyed && token === attachToken) fail("FLV 媒体流加载失败");
            });
            player.attachMediaElement(el);
            player.load();
          } else {
            el.src = url;
            el.load();
          }
        } catch (e) {
          if (!destroyed && token === attachToken) {
            console.warn("Reader media attach failed", e);
            fail(e && e.message ? e.message : "媒体加载失败");
          }
        }
      }

      function retry() {
        error.value = "";
        attachSource();
      }

      function togglePlay() {
        if (error.value) {
          retry();
          return;
        }
        const el = media();
        if (!el) return;
        if (el.paused) {
          autoPlayArmed = false;
          playWithPolicy();
        } else {
          el.pause();
        }
      }

      function seekTo(seconds) {
        const el = media();
        if (!el) return;
        let target = Number(seconds);
        if (!isFinite(target)) return;
        target = Math.max(0, target);
        if (duration.value > 0) target = Math.min(target, duration.value);
        try { el.currentTime = target; } catch (e) {}
        currentTime.value = target;
        if (target < duration.value) playing.value = !el.paused;
      }

      function seekBy(delta) {
        seekTo(currentTime.value + (Number(delta) || 0));
      }

      function onSeekInput(ev) {
        seekTo(ev && ev.target ? ev.target.value : 0);
      }

      function cycleRate() {
        const index = SPEEDS.indexOf(rate.value);
        const next = SPEEDS[(index + 1) % SPEEDS.length] || 1;
        const el = media();
        if (el) {
          try { el.playbackRate = next; } catch (e) {}
        }
        rate.value = next;
      }

      function toggleMute() {
        const el = media();
        if (!el) return;
        if (el.muted || el.volume === 0) {
          el.muted = false;
          if (el.volume === 0) {
            el.volume = 1;
            volume.value = 1;
          }
        } else {
          el.muted = true;
        }
      }

      function onVolumeInput(ev) {
        const el = media();
        if (!el) return;
        let value = Number(ev && ev.target ? ev.target.value : 0);
        if (!isFinite(value)) value = 0;
        value = Math.max(0, Math.min(1, value));
        el.muted = value <= 0;
        el.volume = value;
        volume.value = value;
        muted.value = el.muted;
      }

      function onLoadStart() {
        if (suppressEvents) return;
        loading.value = true;
      }

      function onLoadedMetadata() {
        if (suppressEvents) return;
        const el = media();
        const nextDuration = el ? Number(el.duration) : 0;
        duration.value = isFinite(nextDuration) && nextDuration > 0 ? nextDuration : 0;
        loading.value = false;
        updateBuffered();
      }

      function onDurationChange() {
        onLoadedMetadata();
      }

      function onCanPlay() {
        if (suppressEvents) return;
        loading.value = false;
        buffering.value = false;
        updateBuffered();
        if (autoPlayArmed) {
          autoPlayArmed = false;
          playWithPolicy();
        }
      }

      function onPlaying() {
        if (suppressEvents) return;
        playing.value = true;
        loading.value = false;
        buffering.value = false;
        blocked.value = false;
        error.value = "";
      }

      function onPlay() {
        if (suppressEvents) return;
        playing.value = true;
        blocked.value = false;
      }

      function onPause() {
        if (suppressEvents) return;
        playing.value = false;
      }

      function onWaiting() {
        if (suppressEvents) return;
        buffering.value = true;
      }

      function onTimeUpdate() {
        if (suppressEvents) return;
        const el = media();
        if (!el) return;
        const t = Number(el.currentTime);
        currentTime.value = isFinite(t) && t >= 0 ? t : 0;
        updateBuffered();
      }

      function onProgress() {
        if (suppressEvents) return;
        updateBuffered();
      }

      function onEnded() {
        if (suppressEvents) return;
        playing.value = false;
        buffering.value = false;
        blocked.value = false;
        if (!(duration.value > 0)) {
          const el = media();
          const d = el ? Number(el.duration) : 0;
          if (isFinite(d) && d > 0) duration.value = d;
        }
        currentTime.value = duration.value || currentTime.value;
      }

      function onVolumeChange() {
        if (suppressEvents) return;
        const el = media();
        if (!el) return;
        volume.value = Number.isFinite(Number(el.volume)) ? Number(el.volume) : 1;
        muted.value = !!el.muted;
      }

      function onRateChange() {
        if (suppressEvents) return;
        const el = media();
        if (!el) return;
        const value = Number(el.playbackRate);
        if (isFinite(value) && value > 0) rate.value = value;
      }

      function onError() {
        if (suppressEvents || !hasActiveSource()) return;
        const el = media();
        fail(mediaErrorMessage(el && el.error));
      }

      Vue.onMounted(function () {
        destroyed = false;
        attachSource();
      });
      Vue.onBeforeUnmount(function () {
        destroyed = true;
        cleanupMedia();
      });

      return {
        mediaEl,
        playing,
        loading,
        buffering,
        blocked,
        error,
        currentTime,
        duration,
        volume,
        muted,
        rate,
        isAudio,
        sourceText,
        rangeStyle,
        volumeStyle,
        seekMax,
        progressText,
        streamLabel,
        formatTime,
        formatRate,
        retry,
        togglePlay,
        onSeekInput,
        seekBy,
        cycleRate,
        toggleMute,
        onVolumeInput,
        onLoadStart,
        onLoadedMetadata,
        onDurationChange,
        onCanPlay,
        onPlaying,
        onPlay,
        onPause,
        onWaiting,
        onTimeUpdate,
        onProgress,
        onEnded,
        onVolumeChange,
        onRateChange,
        onError
      };
    },
    template: `
    <div v-if="isAudio" class="media-audio-wrap" :class="{ compact: compact, playing: playing }">
      <audio ref="mediaEl" class="media-el-hidden" preload="metadata"
        @loadstart="onLoadStart" @loadedmetadata="onLoadedMetadata" @durationchange="onDurationChange"
        @canplay="onCanPlay" @playing="onPlaying" @play="onPlay" @pause="onPause" @waiting="onWaiting"
        @timeupdate="onTimeUpdate" @progress="onProgress" @ended="onEnded"
        @volumechange="onVolumeChange" @ratechange="onRateChange" @error="onError"></audio>
      <div v-if="!compact" class="media-art" aria-hidden="true">
        <span class="media-art-ring"></span>
        <r-icon :name="playing ? 'volume' : 'speech'" :size="30" />
      </div>
      <div class="media-audio-main">
        <div v-if="!compact && sourceText" class="media-audio-source">{{ sourceText }}</div>
        <div class="media-progress-row">
          <span class="media-time" aria-hidden="true">{{ formatTime(currentTime) }}</span>
          <input class="media-range" type="range" min="0" :max="seekMax" step="0.1"
            :value="Math.min(currentTime, seekMax)" :style="rangeStyle" :disabled="!duration"
            aria-label="播放进度" :aria-valuetext="progressText" @input="onSeekInput" />
          <span class="media-time" aria-hidden="true">{{ duration ? formatTime(duration) : '--:--' }}</span>
        </div>
        <div class="media-controls">
          <div class="media-controls-main">
            <button type="button" class="media-icon-btn" :disabled="!duration" aria-label="后退 15 秒" @click="seekBy(-15)">
              <r-icon name="rewind15" :size="20" />
            </button>
            <button type="button" class="media-play-btn" :autofocus="!compact" :aria-label="playing ? '暂停' : '播放'" :aria-pressed="playing ? 'true' : 'false'" @click="togglePlay">
              <r-icon :name="playing ? 'pause' : 'play'" :size="compact ? 21 : 24" />
            </button>
            <button type="button" class="media-icon-btn" :disabled="!duration" aria-label="前进 15 秒" @click="seekBy(15)">
              <r-icon name="forward15" :size="20" />
            </button>
          </div>
          <div class="media-controls-side">
            <button type="button" class="media-chip-btn" :aria-label="'播放速度，当前 ' + formatRate(rate)" @click="cycleRate">{{ formatRate(rate) }}</button>
            <button v-if="!compact" type="button" class="media-icon-btn" :aria-label="muted ? '取消静音' : '静音'" @click="toggleMute">
              <r-icon :name="muted || volume === 0 ? 'volumeOff' : 'volume'" :size="19" />
            </button>
            <input v-if="!compact" class="media-volume" type="range" min="0" max="1" step="0.05"
              :value="muted ? 0 : volume" :style="volumeStyle" aria-label="音量" @input="onVolumeInput" />
          </div>
        </div>
        <div v-if="error" class="media-inline-error" role="alert">
          <r-icon name="alert" :size="16" />
          <span>{{ error }}</span>
          <button type="button" class="btn ghost small media-retry" @click="retry">重试</button>
        </div>
        <div v-else-if="loading" class="media-inline-note" aria-live="polite">正在载入音频…</div>
        <div v-else-if="blocked && !playing" class="media-inline-note" aria-live="polite">浏览器已暂停自动播放，点击播放继续</div>
      </div>
    </div>
    <div v-else class="media-video-wrap" :class="{ compact: compact }">
      <div class="media-video-frame">
        <video ref="mediaEl" class="media-video-el" controls playsinline preload="metadata" :tabindex="compact ? null : 0" :autofocus="!compact"
          @loadstart="onLoadStart" @loadedmetadata="onLoadedMetadata" @durationchange="onDurationChange"
          @canplay="onCanPlay" @playing="onPlaying" @play="onPlay" @pause="onPause" @waiting="onWaiting"
          @timeupdate="onTimeUpdate" @progress="onProgress" @ended="onEnded"
          @volumechange="onVolumeChange" @ratechange="onRateChange" @error="onError"></video>
        <div v-if="loading" class="media-overlay" aria-live="polite">
          <span class="media-spinner-ring" aria-hidden="true"></span>
          <span>正在载入视频…</span>
        </div>
        <div v-else-if="error" class="media-overlay media-overlay-error" role="alert">
          <r-icon name="alert" :size="24" />
          <span>{{ error }}</span>
          <button type="button" class="media-retry media-retry-dark" @click="retry">重试</button>
        </div>
        <div v-else-if="blocked && !playing" class="media-autoplay-hint">浏览器已暂停自动播放，点击播放继续</div>
      </div>
      <div v-if="!compact" class="media-video-foot">
        <span class="media-kind">{{ sourceText }}</span>
        <span v-if="streamLabel" class="media-stream-tag">{{ streamLabel }}</span>
      </div>
    </div>`
  };

  R.components["r-media-player"] = {
    name: "ReaderMediaPlayerHost",
    components: {
      "r-media-surface": R.components["r-media-surface"]
    },
    setup() {
      const current = Vue.ref(null);
      let mounted = false;
      let pollRunning = false;
      let pollEpoch = 0;
      let pollAbort = null;
      let pollTimer = null;
      let pollWake = null;

      const heading = Vue.computed(function () {
        const ev = current.value;
        if (!ev) return "媒体播放";
        return ev.title || (ev.isAudio ? "音频播放" : "视频播放");
      });
      const modalOpen = Vue.computed(function () {
        return !!(current.value && !current.value.isFloat);
      });
      const floatOpen = Vue.computed(function () {
        return !!(current.value && current.value.isFloat);
      });
      const modalWide = Vue.computed(function () {
        return !!(current.value && !current.value.isAudio);
      });
      const floatKicker = Vue.computed(function () {
        const ev = current.value;
        if (!ev) return "";
        const kind = ev.isAudio ? "音频" : "视频";
        const label = sourceLabel(ev);
        return label ? kind + " · " + label : kind;
      });

      function canPoll() {
        const st = R.store;
        if (!mounted || !st || !st.connected || st.showLogin || document.hidden) return false;
        if (st.secureLoaded && !st.secure) return true;
        return !!(st.token || (st.userInfo && st.userInfo.username) || st.isManagerMode);
      }

      function stopPolling() {
        pollEpoch += 1;
        if (pollAbort) {
          try { pollAbort.abort(); } catch (e) {}
          pollAbort = null;
        }
        if (pollTimer) {
          clearTimeout(pollTimer);
          pollTimer = null;
        }
        if (pollWake) {
          const wake = pollWake;
          pollWake = null;
          wake(false);
        }
        pollRunning = false;
      }

      function delayPoll(ms, epoch) {
        return new Promise(function (resolve) {
          let finished = false;
          function finish(alive) {
            if (finished) return;
            finished = true;
            if (pollWake === finish) pollWake = null;
            if (pollTimer) {
              clearTimeout(pollTimer);
              pollTimer = null;
            }
            resolve(alive && epoch === pollEpoch);
          }
          pollWake = finish;
          pollTimer = setTimeout(function () {
            pollTimer = null;
            finish(true);
          }, ms);
        });
      }

      function closePlayer() {
        current.value = null;
      }

      async function pollLoop(epoch) {
        let retryDelay = 0;
        while (epoch === pollEpoch && mounted && canPoll()) {
          const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
          pollAbort = controller;
          let gotEvent = false;
          try {
            const res = await R.http.get(
              "/mediaPlayback/pull",
              { waitMs: POLL_WAIT_MS },
              {
                silent: true,
                retry: false,
                timeout: POLL_TIMEOUT_MS,
                signal: controller ? controller.signal : undefined
              }
            );
            if (epoch !== pollEpoch) break;
            retryDelay = 0;
            if (res && res.isSuccess) {
              const ev = normalizeEvent(res.data);
              if (ev) {
                gotEvent = true;
                current.value = ev;
              }
            }
          } catch (err) {
            if (epoch !== pollEpoch) break;
            if (err && err.isAbort) break;
            if (err && err.needLogin) break;
            retryDelay = retryDelay
              ? Math.min(POLL_RETRY_MAX_MS, retryDelay * 2)
              : 1000;
          } finally {
            if (pollAbort === controller) pollAbort = null;
          }
          if (epoch !== pollEpoch || !canPoll()) break;
          if (!gotEvent && retryDelay > 0) {
            const alive = await delayPoll(retryDelay, epoch);
            if (!alive) break;
          }
        }
        if (epoch === pollEpoch) pollRunning = false;
      }

      function syncPolling() {
        if (!mounted) return;
        if (canPoll()) {
          if (pollRunning) return;
          pollRunning = true;
          const epoch = ++pollEpoch;
          pollLoop(epoch);
        } else {
          stopPolling();
        }
      }

      function onVisibilityChange() {
        syncPolling();
      }

      function onModalShow(value) {
        if (!value) closePlayer();
      }

      function resetFromSession() {
        if (!mounted) return;
        closePlayer();
        stopPolling();
        Vue.nextTick(syncPolling);
      }

      Vue.watch(
        function () {
          const st = R.store;
          return [
            st.connected,
            st.secure,
            st.secureLoaded,
            st.token,
            st.showLogin,
            st.isManagerMode,
            st.userNS,
            st.userInfo && st.userInfo.username ? st.userInfo.username : ""
          ].join("|");
        },
        function () {
          syncPolling();
        }
      );

      Vue.onMounted(function () {
        mounted = true;
        document.addEventListener("visibilitychange", onVisibilityChange);
        activeHost = {
          state: current,
          close: closePlayer,
          reset: resetFromSession
        };
        syncPolling();
      });

      Vue.onBeforeUnmount(function () {
        mounted = false;
        document.removeEventListener("visibilitychange", onVisibilityChange);
        stopPolling();
        closePlayer();
        if (activeHost && activeHost.state === current) activeHost = null;
      });

      return {
        current,
        heading,
        modalOpen,
        floatOpen,
        modalWide,
        floatKicker,
        closePlayer,
        onModalShow
      };
    },
    template: `
    <r-modal :show="modalOpen" :title="heading" :wide="modalWide" panel-class="media-dialog"
      body-class="media-modal-body" @update:show="onModalShow" @close="closePlayer">
      <r-media-surface v-if="current && !current.isFloat" :key="current.id || current.url" :event="current" />
    </r-modal>
    <teleport v-if="floatOpen" to="body">
      <aside class="media-float" :class="{ 'is-video': current && !current.isAudio }" role="dialog" aria-modal="false" :aria-label="heading" @keydown.esc.stop="closePlayer">
        <header class="media-float-head">
          <div class="media-float-titles">
            <span class="media-float-kicker">{{ floatKicker }}</span>
            <strong class="media-float-title" :title="heading">{{ heading }}</strong>
          </div>
          <button type="button" class="icon-btn media-float-close" aria-label="关闭播放器" @click="closePlayer">
            <r-icon name="close" :size="17" />
          </button>
        </header>
        <r-media-surface v-if="current" :key="(current.id || current.url) + ':float'" :event="current" :compact="true" />
      </aside>
    </teleport>`
  };

  R.mediaBridge = {
    get current() {
      return activeHost && activeHost.state ? activeHost.state.value : null;
    },
    close: function () {
      if (activeHost && activeHost.close) activeHost.close();
    }
  };

  if (R.onSessionReset) {
    R.onSessionReset(function () {
      if (activeHost && activeHost.reset) activeHost.reset();
    });
  }
})();
