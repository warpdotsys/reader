import Vue from "vue";
import VueRouter from "vue-router";

Vue.use(VueRouter);

const originalPush = VueRouter.prototype.push;

VueRouter.prototype.push = function push(location) {
  return originalPush.call(this, location).catch(err => err);
};

const routes = [
  {
    path: "/",
    name: "index",
    component: () =>
      import(/* webpackChunkName: "index" */ "../views/Index.vue")
  },
  {
    path: "/reader",
    name: "Reader",
    component: () =>
      import(/* webpackChunkName: "reader" */ "../views/Reader.vue")
  },
  {
    path: "/setting",
    name: "Setting",
    component: () =>
      import(/* webpackChunkName: "setting" */ "../views/Setting.vue")
  },
  /*
   * 兜底路由。
   *
   * 原来只有上面三条，任何其它 hash 都匹配不到组件 —— Vue Router
   * 什么也不渲染，用户看到的是一张**白屏**，而且没有任何提示。
   *
   * 触发场景不少：
   *   - 地址栏敲错（#/seting）
   *   - 旧的深链接、别人发来的链接
   *   - 页内锚点：skip-link 的 href="#shelf-list" 在 @click.prevent 没生效时
   *     会把 hash 变成 #/shelf-list（中键打开、JS 出错、辅助技术直接设 hash）
   *
   * 重定向回首页比白屏好得多。
   */
  {
    path: "*",
    redirect: "/"
  }
];

const router = new VueRouter({
  // mode: "history",
  base: process.env.BASE_URL,
  routes
});

export default router;
