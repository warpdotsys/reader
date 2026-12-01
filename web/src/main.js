import Vue from "vue";
import "./styles/tokens.css";
import App from "./App.vue";
import router from "./router";
import "./plugins/element.js";
import store from "./plugins/vuex.js";
import "./plugins/md5.js";
import { registerServiceWorker } from "./registerServiceWorker";
import noCover from "./assets/imgs/noCover.jpeg";
import noImage from "./assets/imgs/noImage.png";
import VueLazyload from "vue-lazyload";
import { jsonEncode } from "./plugins/safe-json-stringify";
import { errText } from "./plugins/helper";

/**
 * 失败要回答三件事：什么失败了、为什么、怎么重试。
 *
 * 原来失败只有 `$message.error("xxx失败 " + error)` —— 一闪就没，用户既来不及
 * 看清，也没有任何重试入口，只能自己猜该点哪里。
 *
 * 这个全局方法弹一条**不自动消失**的通知，点一下就地重试。
 * 用于「用户显然想让它成功」的操作：加载书架、加载书源、缓存章节之类。
 */
Vue.prototype.$retryableError = function(title, error, retry) {
  const msg = typeof error === "string" ? error : errText(error);
  /*
   * 先关掉之前那条，再弹新的。
   *
   * 原来 duration: 0（永不消失），实测会一直堆在屏幕上 —— 我自己的测试里
   * 一条「朗读失败」挂了一个多小时还在。用户连碰上几次失败，右上角就糊一片，
   * 而且新的还压在旧的上面。
   *
   * 规则：
   *   - 同时只留一条（关旧弹新），避免堆积
   *   - 45 秒后自动收起，够看清也够点到，但不会永久占位
   *   - 点一下仍然就地重试
   */
  /*
   * 有模态框开着的时候先不弹 —— modern-web-guidance 的
   * persistent-toast-notifications 指南第 32 条：
   *   DON'T surface toast notifications in the background while a modal
   *   dialog is open. It's likely the notification will be missed.
   * 对话框外的内容对读屏是 inert 的，弹了也读不到。
   *
   * 这里不排队（错误通知过期就没意义了），直接跳过；
   * 错误本身仍然走 errText 落在那条失败的操作上。
   */
  var modalOpen =
    document.querySelector(".el-dialog__wrapper:not([style*=\"display: none\"])") ||
    document.querySelector(".el-message-box__wrapper:not([style*=\"display: none\"])");
  if (modalOpen) {
    return null;
  }

  this.$notify.closeAll();
  /*
   * duration: 0 —— 不交给 Element 自己计时，改为自己管。
   *
   * 指南第 12 条：
   *   If using a pattern that does dismiss toasts after a short period of
   *   time, check whether focus is on a control in the toast before dismissal.
   *   If the user is focused on a control inside the toast, pause dismissal
   *   until focus has left the toast.
   *
   * Element 的内建计时没法暂停，所以自己计时：焦点或鼠标进入时停，
   * 离开后重新开始 45 秒。
   */
  var LIFETIME = 45000;
  var instance = this.$notify({
    title: String(title),
    message: retry ? msg + "（点这条通知重试）" : msg,
    type: "error",
    duration: 0,
    onClick: () => {
      this.$notify.closeAll();
      if (typeof retry === "function") retry();
    }
  });

  (function bindPause(inst) {
    if (!inst) return;
    var vue = this;
    vue.$nextTick(function () {
      var el = inst.$el;
      if (!el) return;
      var timer = null;
      var closing = false;
      /* 关闭前如果焦点在通知里，先把焦点还回去（指南第 23 条） */
      var focusWasInside = false;
      el.addEventListener("focusin", function () {
        focusWasInside = true;
        stop();
      });
      el.addEventListener("focusout", function (e) {
        if (el.contains(e.relatedTarget)) return; // 还在内部移动
        start();
      });
      el.addEventListener("mouseenter", stop);
      el.addEventListener("mouseleave", start);

      function stop() {
        if (timer) {
          clearTimeout(timer);
          timer = null;
        }
      }
      function close() {
        if (closing) return;
        closing = true;
        stop();
        if (focusWasInside && el.contains(document.activeElement)) {
          var back =
            window.__lastFocusBeforeNotify && document.body.contains(window.__lastFocusBeforeNotify)
              ? window.__lastFocusBeforeNotify
              : null;
          if (back && back.focus) back.focus();
          else if (document.activeElement && document.activeElement.blur) document.activeElement.blur();
        }
        inst.close();
      }
      function start() {
        stop();
        if (closing) return;
        timer = setTimeout(close, LIFETIME);
      }
      /* 记下弹出前焦点在哪，关闭时好还回去 */
      window.__lastFocusBeforeNotify =
        document.activeElement && document.activeElement !== document.body
          ? document.activeElement
          : window.__lastFocusBeforeNotify;
      start();
    });
  }).call(this, instance);

  return instance;
};
import localforage from "localforage";

try {
  // 设置全局错误收集
  if (window.location.href.indexOf("errorAlert") > 0) {
    window.errorAlert = true;
  }
  window.onerror = function(event, source, lineno, colno, error) {
    if (window.errorAlert) {
      window.alert(
        jsonEncode({
          event: event,
          source,
          lineno,
          colno,
          error: error
        })
      );
    }
  };
  window.addEventListener("unhandledrejection", e => {
    if (window.errorAlert) {
      window.alert(jsonEncode(e));
    }
  });

  /*
   * 懒加载的 chunk 拿不到时，用户看到的是白屏或卡住 —— 什么都不知道。
   *
   * 这在本项目里是**真实会发生的**：前端产物打进同一个 jar，部署换版本之后
   * 文件名带新 hash，还开着旧页面的用户一切换路由，那个旧 chunk 就 404。
   *
   * 三个全局处理器原本全都锁在 `window.errorAlert` 后面（只有 URL 带
   * errorAlert 才为真），正常使用时一点反应都没有。
   *
   * 这里单独认「chunk 加载失败」这一类：说清是什么，并给一个重新加载的入口。
   * 不做自动刷新——用户可能正在输东西。
   */
  const isChunkLoadError = e => {
    const msg = String((e && (e.message || e.toString && e.toString())) || "");
    return (
      /Loading chunk \d+ failed/i.test(msg) ||
      /Loading CSS chunk/i.test(msg) ||
      /ChunkLoadError/i.test(msg) ||
      /*
       * 实测：Chrome 对动态 import() 失败抛的是
       *     TypeError: Failed to fetch dynamically imported module: <url>
       * 上面那三种 webpack 4 时代的文案**一个都不匹配** —— 我第一版就漏在这里，
       * 加完之后真触发一次才看到通知。
       */
      /Failed to fetch dynamically imported module/i.test(msg) ||
      /Importing a module script failed/i.test(msg) ||
      (e && e.name === "ChunkLoadError")
    );
  };
  const explainChunkError = () => {
    Vue.prototype.$notify.closeAll();
    const n = Vue.prototype.$notify({
      title: "有新版本了",
      message: "这一页用的前端文件已经更新，点这条通知重新加载",
      type: "warning",
      duration: 0,
      onClick: () => {
        Vue.prototype.$notify.closeAll();
        window.location.reload();
      }
    });
    return n;
  };
  window.addEventListener("unhandledrejection", e => {
    if (window.errorAlert) {
      window.alert(jsonEncode(e));
    } else if (isChunkLoadError(e && e.reason)) {
      explainChunkError();
    }
  });
  Vue.config.errorHandler = e => {
    if (window.errorAlert) {
      window.alert(jsonEncode(e));
    } else if (isChunkLoadError(e)) {
      explainChunkError();
    }
  };

  window.$cacheStorage = localforage.createInstance({
    name: "cacheStorage"
  });

  registerServiceWorker();

  Vue.config.productionTip = false;

  Vue.use(VueLazyload, {
    observer: true
  });

  Vue.mixin({
    computed: {
      api() {
        return this.$store.getters.api;
      },
      isWebApp() {
        return window.navigator.standalone;
      },
      isPWA() {
        return ["fullscreen", "standalone", "minimal-ui"].some(
          displayMode =>
            window.matchMedia("(display-mode: " + displayMode + ")").matches
        );
      },
      isNightTheme() {
        return this.$store.getters.isNight;
      },
      currentUserName() {
        return this.$store.getters.currentUserName;
      }
    },
    methods: {
      getImagePath(url, useSW) {
        if (
          url &&
          (url.startsWith("http://") ||
            url.startsWith("https://") ||
            url.startsWith("//"))
        ) {
          if (useSW && window.serviceWorkerReady) {
            return url;
          }
          return this.api + "/cover?path=" + url;
        }
        if (!url) return false;
        // 默认是接口服务器上的资源
        return this.$store.getters.apiRoot + url;
      },
      getCover(coverUrl, normal, useSW) {
        coverUrl = this.getImagePath(coverUrl, useSW);
        if (coverUrl) {
          return normal
            ? coverUrl
            : {
                src: coverUrl,
                error: noCover
              };
        }
        return noCover;
      },
      getImage(imageUrl, normal, useSW) {
        imageUrl = this.getImagePath(imageUrl, useSW);
        if (imageUrl) {
          return normal
            ? imageUrl
            : {
                src: imageUrl,
                error: noCover
              };
        }
        return noImage;
      },
      renderForm(name, info, items, onChange) {
        this.$createElement;
        Vue.component(name, {
          render() {
            const h = arguments[0];
            return h(
              "div",
              { style: { textAlign: "center" } },
              items.map(item => {
                switch (item.type) {
                  case "input":
                    return h("div", { class: "form-item" }, [
                      h(
                        "span",
                        { style: { display: "inline-block", width: "85px" } },
                        [item.label, "："]
                      ),
                      h("el-input", {
                        attrs: { size: "mini" },
                        style: { width: "172px" },
                        model: {
                          value: this.info[item.name],
                          callback: value => this.$set(this.info, item.name, value)
                        }
                      })
                    ]);
                  case "select":
                    return h("div", { class: "form-item" }, [
                      h(
                        "span",
                        { style: { display: "inline-block", width: "85px" } },
                        [item.label, "："]
                      ),
                      h(
                        "el-select",
                        {
                          attrs: {
                            size: "mini",
                            filterable: true,
                            multiple:
                              typeof item.multiple === "undefined" ||
                              item.multiple,
                            placeholder: item.placeholder || ""
                          },
                          model: {
                            value: this.info[item.name],
                            callback: value => this.$set(this.info, item.name, value)
                          }
                        },
                        item.options.map((option, index) =>
                          h("el-option", {
                            key: item.name + "-op-" + index,
                            attrs: { label: option.label, value: option.value }
                          })
                        )
                      )
                    ]);
                  default:
                    return null;
                }
              })
            );
          },
          data() {
            return { info, items };
          },
          watch: {
            info: {
              handler(value) {
                onChange(value);
              },
              deep: true
            }
          }
        });
        const component = Vue.component(name);
        return this.$createElement(component);
      }
    }
  });

  new Vue({
    router,
    store,
    render: h => h(App)
  }).$mount("#app");
} catch (error) {
  alert(error.stack);
}
