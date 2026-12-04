import { getStoredUserToken } from "./userAuthToken.js";

/** 是否已完成显式微信登录（持有有效 openid + user_token 且已完成显式登录） */
export function isLoggedIn() {
  const app = typeof getApp === "function" ? getApp() : null;
  if (!app || !app.globalData) return false;
  const openid = app.globalData.openid || wx.getStorageSync("openid");
  const token = getStoredUserToken();
  if (typeof app.isExplicitlyLoggedIn === "function") {
    return Boolean(app.isExplicitlyLoggedIn() && openid && token);
  }
  return Boolean(app.globalData.isLogin && openid && token);
}

/**
 * 校验显式登录态；未登录时不再后台静默登录，统一提示并交由页面的强制登录弹窗承接。
 * @param {{ toast?: string }} [options]
 * @returns {boolean} 已登录为 true
 */
export function promptLoginIfNeeded(options = {}) {
  if (isLoggedIn()) return true;
  const toast = (options && options.toast) || "请先完成微信登录";
  wx.showToast({ title: toast, icon: "none" });
  return false;
}
