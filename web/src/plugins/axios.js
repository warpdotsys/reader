import Axios from "axios";
import { Message, MessageBox, Notification } from "element-ui";
import { errorTypeList } from "./config";
import store from "./vuex";

const service = Axios.create({
  baseURL: store.getters.api,
  withCredentials: true,
  /*
   * 默认 30 秒，不再是 5 分钟。
   *
   * 原来是 5 * 60 * 1000 —— 后端一卡，用户就在「正在获取书籍信息」上
   * 干等五分钟，期间什么都做不了，连哪出问题都不知道。
   *
   * 真正需要长超时的调用都已经自己显式指定了：
   *   搜索  180s / 单源 30s        书源失效检查  可配置
   *   文件管理 300s                远程书源订阅 600s
   *   章节内容  chapterRequestTimeout（默认 10s）
   * 所以把默认值降到 30 秒，只影响那些「本来就该很快返回」的元数据接口，
   * 让它们尽快失败、尽快让用户看到可重试的错误。
   */
  timeout: 30 * 1000
});

store.watch(
  state => state.api,
  () => {
    service.defaults.baseURL = store.getters.api;
  }
);

service.interceptors.request.use(
  config => config,
  error => {
    // console.log(error); // for debug
    return Promise.reject(error);
  }
);

service.interceptors.response.use(
  response => {
    return response;
  },
  error => {
    return Promise.reject(error);
  }
);

let isShowLoginTip = false;

export const request = async ({
  url,
  method = "get",
  params = {},
  data = {},
  headers = {},
  options = {},
  alert
}) => {
  // post 默认显示返回的信息
  if (alert === undefined) {
    alert = method === "post";
  }
  if (store.state.token) {
    params.accessToken = store.state.token;
  }
  if (store.state.isManagerMode && store.state.secureKey) {
    params.secureKey = store.state.secureKey;
    params.userNS = store.state.userNS;
  }
  // 防止 ie 缓存 GET 请求
  params.v = new Date().getTime();
  const query = {
    url,
    method,
    headers,
    params,
    data,
    ...options
  };
  const response = await service(query).catch(e => {
    if (params.bookSourceUrl && store.state.failureIncludeTimeout) {
      // 判断是否失效书源
      const errorMsg = e.toString();
      window.errorMsgList = window.errorMsgList || [];
      window.errorMsgList.push(errorMsg);
      if (errorMsg.indexOf("timeout") >= 0) {
        store.commit("addFailureBookSource", {
          bookSourceUrl: params.bookSourceUrl,
          errorMsg
        });
      }
    }
    throw e;
  });
  if (!response) {
    return;
  }
  const res = response.data;

  const { isSuccess, errorMsg } = res;
  if (!isSuccess) {
    let result;
    switch (res.data) {
      case "NEED_LOGIN":
        // 需要登录
        store.commit("setShowLogin", true);
        if (!isShowLoginTip) {
          isShowLoginTip = true;
          setTimeout(() => {
            errorMsg && Message.error({ message: errorMsg, duration: 2000 });
            setTimeout(() => {
              isShowLoginTip = false;
            }, 2000);
          }, 200);
        }
        break;
      case "NEED_SECURE_KEY":
        result = await MessageBox.prompt(
          "请输入管理密码后继续操作",
          "操作确认"
        );
        if (result && result.action === "confirm" && result.value) {
          params.secureKey = result.value;
          store.commit("setSecureKey", result.value);
          return await request({
            url,
            method,
            params,
            data,
            headers,
            alert
          });
        }
        break;
      default:
        if (params.bookSourceUrl) {
          // 判断是否失效书源
          if (errorMsg) {
            window.errorMsgList = window.errorMsgList || [];
            window.errorMsgList.push(errorMsg);
            for (let index = 0; index < errorTypeList.length; index++) {
              if (errorMsg.indexOf(errorTypeList[index]) >= 0) {
                store.commit("addFailureBookSource", {
                  bookSourceUrl: params.bookSourceUrl,
                  errorMsg
                });
                break;
              }
            }
          }
        }
        if (!options.silent) {
          /*
           * 失败提示要回答三件事：什么失败了、能不能重试、重试入口在哪。
           *
           * 原来这里只 `Message.error(errorMsg)` —— 只有第一件。用户看到
           * 「保存失败」这种话，没有任何可点的东西，只能自己猜是不是该
           * 再点一次。
           *
           * 现在：
           *   - GET（幂等）→ 弹可点击重试的通知，点一下就地重发
           *   - POST 等非幂等 → **不给重试入口**。盲目重发可能把一个
           *     已经部分成功的写入再做一遍（比如重复加书、重复扣次数），
           *     那种风险比「不能让用户一点就重试」更大。仍按原来的短提示。
           */
          if (errorMsg) {
            const idempotent = String(method).toLowerCase() === "get";
            if (idempotent) {
              // 同一时刻只留一条（关旧弹新），45 秒收起，点一下就地重发
              Notification.closeAll();
              Notification({
                title: "请求失败",
                message: String(errorMsg) + "（点这条通知重试）",
                type: "error",
                duration: 45000,
                onClick: () => {
                  Notification.closeAll();
                  request({ url, method, params: { ...params }, data, headers, options, alert });
                }
              });
            } else {
              Message.error({ message: errorMsg, duration: 2000 });
            }
          }
        }
        break;
    }
  } else {
    alert && errorMsg && Message.success({ message: errorMsg, duration: 1500 });
  }

  return response;
};

request.get = async (url, options) => {
  options = options || {};
  return await request({
    url,
    method: "get",
    params: options.params || {},
    options
  });
};

request.post = async (url, data, options) => {
  return await request({
    url,
    data,
    method: "post",
    options
  });
};

export default request;
