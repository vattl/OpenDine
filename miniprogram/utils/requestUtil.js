import { getShopRequestHeaders } from "./shopContext.js";
import { getStoredUserToken } from "./userAuthToken.js";
import { showGlobalLoading, hideGlobalLoading } from "./globalLoading.js";

// 同时进行中的请求数（含 showLoading: false 的请求）
let ajaxTimes = 0;
// 本批请求中需要显示全局加载动画的计数
let loadingMaskRef = 0;
// 并发 401 时复用同一次静默续期，避免多个接口同时触发 wx.login 互相打断
let inFlightAuthRefresh = null;

// 定义公共的 url（与 docs 约定一致：统一 baseUrl、错误提示）
// const baseUrl = "http://localhost";
const baseUrl = "https://api.opendine.example.com";

/** 默认请求超时时间（毫秒），与文档「请求超时」约定一致 */
const DEFAULT_TIMEOUT = 15000;

const AUTH_EXCHANGE_PATHS = ["/order/getOpenid", "/user/identity/renew", "/users/wxlogin", "/users/login"];

/**
 * 返回 baseUrl
 */
export const getBaseUrl = () => {
  return baseUrl;
};

export function isAuthExpiredResponse(statusCode, data) {
  if (Number(statusCode) === 401) return true;
  if (data && typeof data === "object") {
    const code = Number(data.code);
    if (code === 401 || code === 40101) return true;
  }
  return false;
}

function isAuthExchangeUrl(url) {
  const path = String(url || "").split("?")[0];
  return AUTH_EXCHANGE_PATHS.some((p) => path === p || path.indexOf(p) !== -1);
}

async function refreshUserTokenOnce() {
  if (inFlightAuthRefresh) return inFlightAuthRefresh;
  inFlightAuthRefresh = (async () => {
    try {
      const app = typeof getApp === "function" ? getApp() : null;
      if (!app || typeof app.wxLogin !== "function") return "";
      await app.wxLogin();
      return getStoredUserToken() || "";
    } catch (e) {
      return "";
    } finally {
      inFlightAuthRefresh = null;
    }
  })();
  return inFlightAuthRefresh;
}

function buildRequestHeaders(params, overrideToken) {
  /** 门店：以 X-Shop-Id 为准；放在最后合并，避免调用方 header 覆盖丢失门店 */
  const header = { ...(params.header || {}), ...getShopRequestHeaders() };
  const userToken = overrideToken != null ? overrideToken : getStoredUserToken();
  if (userToken) {
    if (overrideToken != null || header["X-User-Token"] == null) {
      header["X-User-Token"] = userToken;
    }
    // 历史小程序曾使用 token 头；短期保留，避免后端灰度期间兼容字段缺失。
    if (overrideToken != null || header["token"] == null) {
      header["token"] = userToken;
    }
  }
  return header;
}

function finishLoadingCounter(needLoading) {
  ajaxTimes = Math.max(0, ajaxTimes - 1);
  if (needLoading) {
    loadingMaskRef = Math.max(0, loadingMaskRef - 1);
    hideGlobalLoading(loadingMaskRef === 0);
  } else if (ajaxTimes === 0 && loadingMaskRef === 0) {
    hideGlobalLoading(true);
  }
}

/**
 * 后端请求工具类（与 docs 约定：code===0 判断成功，非 0 展示 msg；网络失败/超时统一提示）
 * 遇到 401 / 40101 登录态过期时自动单次静默续期并重放原请求，且先释放 loading 再弹 toast。
 * @param {Object} params 请求参数（url、method、data、header、showLoading、timeout、showErrorMsg、skipAuthRetry）
 */
export const requestUtil = (params) => {
  const header = buildRequestHeaders(params, params._overrideUserToken);

  ajaxTimes++;
  const needLoading = params.showLoading !== false;
  if (needLoading) {
    loadingMaskRef++;
    showGlobalLoading(params.loadingText || "加载中…");
  }

  const timeout = params.timeout != null ? params.timeout : DEFAULT_TIMEOUT;
  const canRetryAuth =
    !params.skipAuthRetry &&
    params._authRetried !== true &&
    !isAuthExchangeUrl(params.url);

  return new Promise((resolve, reject) => {
    let released = false;
    const ensureReleased = () => {
      if (!released) {
        released = true;
        finishLoadingCounter(needLoading);
      }
    };

    wx.request({
      ...params,
      header,
      url: baseUrl + params.url,
      timeout,
      success: (result) => {
        ensureReleased();
        const data = result.data;
        if (canRetryAuth && isAuthExpiredResponse(result.statusCode, data)) {
          refreshUserTokenOnce()
            .then((freshToken) => {
              if (!freshToken) {
                if (data && data.code !== undefined && data.code !== 0 && params.showErrorMsg === true && data.msg) {
                  wx.showToast({ icon: "none", title: data.msg, duration: 2500 });
                }
                resolve(data);
                return;
              }
              const retryHeader = { ...(params.header || {}) };
              delete retryHeader["X-User-Token"];
              delete retryHeader["token"];
              return requestUtil({
                ...params,
                header: retryHeader,
                skipAuthRetry: true,
                _authRetried: true,
                _overrideUserToken: freshToken,
              }).then(resolve, reject);
            })
            .catch(() => {
              resolve(data);
            });
          return;
        }

        if (data && data.code !== undefined && data.code !== 0 && params.showErrorMsg === true && data.msg) {
          wx.showToast({
            icon: "none",
            title: data.msg,
            duration: 2500,
          });
        }
        resolve(data);
      },
      fail: (err) => {
        ensureReleased();
        const isTimeout = err.errMsg && (err.errMsg.indexOf("timeout") !== -1 || err.errMsg.indexOf("超时") !== -1);
        wx.showToast({
          icon: "none",
          title: isTimeout ? "请求超时" : "连接服务器失败",
          duration: 3000,
        });
        reject(err);
      },
      complete: () => {
        ensureReleased();
      },
    });
  });
};
