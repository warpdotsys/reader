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
  this.$notify({
    title: String(title),
    message: retry ? msg + "（点这条通知重试）" : msg,
    type: "error",
    duration: 0,
    onClick: () => {
      this.$notify.closeAll();
      if (typeof retry === "function") retry();
    }
  });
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

  Vue.config.errorHandler = e => {
    if (window.errorAlert) {
      window.alert(jsonEncode(e));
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
