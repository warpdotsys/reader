/* eslint-disable no-console */

import { register } from "register-service-worker";

export function registerServiceWorker() {
  try {
    if (
      process.env.NODE_ENV === "production" &&
      !window.getQueryString("nopwa")
    ) {
      register(`${process.env.BASE_URL}service-worker.js`, {
        ready() {
          // console.log(
          //   "App is being served from cache by a service worker.\n" +
          //     "For more details, visit https://goo.gl/AFskqB"
          // );
          window.serviceWorkerReady = true;
        },
        registered(registration) {
          if (!window.localStorage) return;
          const currentVersion = window.localStorage.getItem(
            "READER_APP_BUILD_VERSION"
          );
          const newVersion = process.env.VUE_APP_BUILD_VERSION;

          /* registration.active 在首次注册时可能是 null（新 SW 还在
             installing/waiting）。原来直接 .postMessage(...) 会抛异常，
             被外层 try/catch 吞掉，看起来「什么都没发生」。
             改成 waiting || active，并逐个判空。 */
          if (currentVersion !== newVersion) {
            const target = registration.waiting || registration.active;
            if (target) {
              try {
                target.postMessage({ type: "SKIP_WAITING" });
              } catch (e) {
                /* 发不出去就不写版本号，下次加载还会再试 */
                return;
              }
            }
            window.localStorage.setItem("READER_APP_BUILD_VERSION", newVersion);
          }
        },
        updated(registration) {
          /* 检测到新版本：让新 SW 立即接管。
             真正把页面换成新代码的是 controllerchange 里的 reload ——
             只发 SKIP_WAITING 而不刷新，用户会一直看到旧 JS。 */
          const target =
            registration && (registration.waiting || registration.active);
          if (target) {
            try {
              target.postMessage({ type: "SKIP_WAITING" });
            } catch (e) {
              /* 忽略 */
            }
          }
        }
        // cached() {
        //   console.log("Content has been cached for offline use.");
        // },
        // updatefound() {
        //   console.log("New content is downloading.");
        // },
        // updated() {
        //   console.log("New content is available; please refresh.");
        // },
        // offline() {
        //   console.log(
        //     "No internet connection found. App is running in offline mode."
        //   );
        // },
        // error(error) {
        //   console.error("Error during service worker registration:", error);
        // }
      });
    }

      /* 关键一步：SW 换班（controllerchange）之后必须刷新一次。
         否则新的 service-worker.js 已接管，但页面里跑的仍是旧 bundle ——
         这正是「部署了新版本、用户却一直看到旧界面」的原因。
         refreshing 防止刷新循环。 */
      if ("serviceWorker" in navigator) {
        let refreshing = false;
        navigator.serviceWorker.addEventListener("controllerchange", function() {
          if (refreshing) return;
          refreshing = true;
          window.location.reload();
        });
      }
  } catch (error) {
    //
  }
}
