/**
 * 活动弹窗与轮播图点击跳转解析与执行
 * 支持：
 * 1. 外部小程序（wx.navigateToMiniProgram）：
 *    - 微信短链：#小程序://...
 *    - 协议格式：miniprogram://wx.../pages/index/index?foo=1（兼容 wxapp://、weapp://）
 *    - 协议查询：miniprogram://?appId=wx...&path=pages/index/index&envVersion=release
 *    - AppID 简写：wx1234567890abcdef 或 wx1234567890abcdef:pages/index/index 或 wx1234567890abcdef/pages/index/index
 *    - JSON 字符串：{"appId":"wx...","path":"pages/...","envVersion":"release","extraData":{}}
 *    - 对象显式字段：target_appid / mini_program_appid / appId + target_path / mini_program_path / path / short_link
 * 2. 本小程序 Tab 页（wx.switchTab）与普通内页（wx.navigateTo）
 * 3. http/https 外链（复制链接提示在浏览器打开）
 */

const TAB_BAR_PATHS = [
  "/pages/index/index",
  "/pages/home-page/page",
  "/pages/myorder/myorder",
  "/pages/my/my",
];

const VALID_ENV_VERSIONS = ["develop", "trial", "release"];
const WX_APPID_EXACT_RE = /^wx[a-zA-Z0-9]{16}$/;
const WX_APPID_PREFIX_RE = /^(wx[a-zA-Z0-9]{16})(?:[:|/](.*))?$/;
const MINI_SCHEME_RE = /^(?:miniprogram|wxapp|weapp):\/\/(.*)$/i;

function trimStr(v) {
  return v == null ? "" : String(v).trim();
}

function normalizeEnvVersion(v) {
  const s = trimStr(v).toLowerCase();
  return VALID_ENV_VERSIONS.includes(s) ? s : "release";
}

function parseQueryString(qs) {
  const out = {};
  const raw = trimStr(qs).replace(/^\?/, "");
  if (!raw) return out;
  raw.split("&").forEach((part) => {
    if (!part) return;
    const eq = part.indexOf("=");
    const rawKey = eq >= 0 ? part.slice(0, eq) : part;
    const rawVal = eq >= 0 ? part.slice(eq + 1) : "";
    let key = rawKey;
    let val = rawVal;
    try {
      key = decodeURIComponent(rawKey);
    } catch (e) {
      key = rawKey;
    }
    try {
      val = decodeURIComponent(rawVal);
    } catch (e) {
      val = rawVal;
    }
    if (key) out[key] = val;
  });
  return out;
}

function normalizeMiniProgramPath(p) {
  const s = trimStr(p);
  if (!s) return "";
  return s.replace(/^\/+/, "");
}

function parseMiniProgramJson(raw) {
  if (!raw || raw[0] !== "{") return null;
  try {
    const obj = JSON.parse(raw);
    if (!obj || typeof obj !== "object") return null;
    const shortLink = trimStr(obj.shortLink || obj.short_link);
    const appId = trimStr(
      obj.appId ||
        obj.appid ||
        obj.target_appid ||
        obj.targetAppId ||
        obj.mini_program_appid ||
        obj.miniProgramAppId
    );
    if (!shortLink && !appId) return null;
    const path = normalizeMiniProgramPath(
      obj.path || obj.target_path || obj.targetPath || obj.mini_program_path || obj.miniProgramPath
    );
    const extraData =
      obj.extraData && typeof obj.extraData === "object"
        ? obj.extraData
        : obj.extra_data && typeof obj.extra_data === "object"
          ? obj.extra_data
          : undefined;
    return {
      type: "miniprogram",
      appId: appId || undefined,
      path: path || undefined,
      shortLink: shortLink || undefined,
      extraData,
      envVersion: normalizeEnvVersion(obj.envVersion || obj.env_version),
    };
  } catch (e) {
    return null;
  }
}

function parseMiniProgramScheme(raw) {
  const m = raw.match(MINI_SCHEME_RE);
  if (!m) return null;
  const rest = trimStr(m[1]);
  if (!rest) return null;

  // 形式 1：miniprogram://?appId=wx...&path=pages/index/index&envVersion=trial
  if (rest.startsWith("?")) {
    const q = parseQueryString(rest);
    const shortLink = trimStr(q.shortLink || q.short_link);
    const appId = trimStr(q.appId || q.appid);
    if (!shortLink && !appId) return null;
    const path = normalizeMiniProgramPath(q.path);
    return {
      type: "miniprogram",
      appId: appId || undefined,
      path: path || undefined,
      shortLink: shortLink || undefined,
      envVersion: normalizeEnvVersion(q.envVersion || q.env_version),
    };
  }

  // 形式 2：miniprogram://wx1234567890abcdef/pages/index/index?a=1
  const slashIdx = rest.indexOf("/");
  const queryIdx = rest.indexOf("?");
  let appId = "";
  let path = "";
  let envVersion = "release";

  if (slashIdx >= 0 && (queryIdx < 0 || slashIdx < queryIdx)) {
    appId = trimStr(rest.slice(0, slashIdx));
    path = normalizeMiniProgramPath(rest.slice(slashIdx + 1));
  } else if (queryIdx >= 0) {
    appId = trimStr(rest.slice(0, queryIdx));
    const q = parseQueryString(rest.slice(queryIdx + 1));
    if (q.path) path = normalizeMiniProgramPath(q.path);
    if (q.envVersion || q.env_version) {
      envVersion = normalizeEnvVersion(q.envVersion || q.env_version);
    }
  } else {
    appId = rest;
  }

  if (!appId) return null;
  return {
    type: "miniprogram",
    appId,
    path: path || undefined,
    envVersion,
  };
}

function parseObjectExplicitMiniProgram(item) {
  if (!item || typeof item !== "object") return null;
  const shortLink = trimStr(item.short_link || item.shortLink);
  const appId = trimStr(
    item.target_appid ||
      item.targetAppId ||
      item.mini_program_appid ||
      item.miniProgramAppId ||
      item.appId ||
      item.appid
  );
  if (!shortLink && !appId) return null;
  const path = normalizeMiniProgramPath(
    item.target_path ||
      item.targetPath ||
      item.mini_program_path ||
      item.miniProgramPath ||
      item.path
  );
  const extraData =
    item.extra_data && typeof item.extra_data === "object"
      ? item.extra_data
      : item.extraData && typeof item.extraData === "object"
        ? item.extraData
        : undefined;
  return {
    type: "miniprogram",
    appId: appId || undefined,
    path: path || undefined,
    shortLink: shortLink || undefined,
    extraData,
    envVersion: normalizeEnvVersion(item.env_version || item.envVersion),
  };
}

function extractRawLink(itemOrLink) {
  if (!itemOrLink) return "";
  if (typeof itemOrLink === "string") return trimStr(itemOrLink);
  if (typeof itemOrLink === "object") {
    return trimStr(
      itemOrLink.link_url ||
        itemOrLink.linkUrl ||
        itemOrLink.url ||
        itemOrLink.image_url
    );
  }
  return "";
}

/**
 * 解析活动弹窗/轮播图目标链接
 */
export function parseActivityLinkTarget(itemOrLink) {
  if (!itemOrLink) return { type: "none" };

  if (typeof itemOrLink === "object") {
    const explicit = parseObjectExplicitMiniProgram(itemOrLink);
    if (explicit) return explicit;
  }

  const raw = extractRawLink(itemOrLink);
  if (!raw) return { type: "none" };

  // 1. 微信短链（#小程序://...）
  if (raw.startsWith("#小程序://")) {
    return {
      type: "miniprogram",
      shortLink: raw,
    };
  }

  // 2. JSON 对象字符串
  const jsonTarget = parseMiniProgramJson(raw);
  if (jsonTarget) return jsonTarget;

  // 3. miniprogram:// / wxapp:// / weapp:// 协议
  const schemeTarget = parseMiniProgramScheme(raw);
  if (schemeTarget) return schemeTarget;

  // 4. wx AppID 简写（wx1234567890abcdef 或 wx...:pages/... 或 wx.../pages/...）
  if (WX_APPID_EXACT_RE.test(raw)) {
    return {
      type: "miniprogram",
      appId: raw,
      envVersion: "release",
    };
  }
  const appIdMatch = raw.match(WX_APPID_PREFIX_RE);
  if (appIdMatch) {
    const path = normalizeMiniProgramPath(appIdMatch[2]);
    return {
      type: "miniprogram",
      appId: appIdMatch[1],
      path: path || undefined,
      envVersion: "release",
    };
  }

  // 5. HTTP / HTTPS 外链
  if (/^https?:\/\//i.test(raw)) {
    return { type: "web", url: raw };
  }

  // 6. 本小程序内页（自动识别 TabBar 页与普通页）
  const normalizedUrl = raw.startsWith("/") ? raw : `/${raw}`;
  const pathOnly = normalizedUrl.split("?")[0];
  if (TAB_BAR_PATHS.includes(pathOnly)) {
    return { type: "tab", url: pathOnly };
  }
  return { type: "page", url: normalizedUrl };
}

function isCancelError(err) {
  const msg = trimStr(err && err.errMsg).toLowerCase();
  return msg.includes("cancel");
}

/**
 * 执行活动弹窗/轮播图点击跳转
 * @returns {boolean} 是否识别为有效目标并发起跳转
 */
export function navigateActivityTarget(itemOrLink, options = {}) {
  const target = parseActivityLinkTarget(itemOrLink);
  if (!target || target.type === "none") return false;

  const onBeforeNavigate =
    typeof options.onBeforeNavigate === "function" ? options.onBeforeNavigate : null;
  const onNavigateSuccess =
    typeof options.onNavigateSuccess === "function" ? options.onNavigateSuccess : null;
  const onNavigateFail =
    typeof options.onNavigateFail === "function" ? options.onNavigateFail : null;

  if (target.type === "miniprogram") {
    const params = {
      success: (res) => {
        if (onNavigateSuccess) onNavigateSuccess(res, target);
      },
      fail: (err) => {
        if (isCancelError(err)) return;
        wx.showToast({ title: "跳转外部小程序失败", icon: "none" });
        if (onNavigateFail) onNavigateFail(err, target);
      },
    };
    if (target.shortLink) {
      params.shortLink = target.shortLink;
    } else {
      params.appId = target.appId;
      if (target.path) params.path = target.path;
      if (target.extraData) params.extraData = target.extraData;
      if (target.envVersion) params.envVersion = target.envVersion;
    }
    if (typeof wx.navigateToMiniProgram === "function") {
      wx.navigateToMiniProgram(params);
      return true;
    }
    wx.showToast({ title: "当前微信版本不支持跳转", icon: "none" });
    return false;
  }

  if (target.type === "web") {
    if (onBeforeNavigate) onBeforeNavigate(target);
    wx.setClipboardData({
      data: target.url,
      success: () => {
        wx.showToast({
          title: "链接已复制，请在浏览器中打开",
          icon: "none",
          duration: 2500,
        });
        if (onNavigateSuccess) onNavigateSuccess(null, target);
      },
      fail: (err) => {
        if (onNavigateFail) onNavigateFail(err, target);
      },
    });
    return true;
  }

  if (target.type === "tab") {
    if (onBeforeNavigate) onBeforeNavigate(target);
    wx.switchTab({
      url: target.url,
      success: (res) => {
        if (onNavigateSuccess) onNavigateSuccess(res, target);
      },
      fail: (err) => {
        wx.showToast({ title: "页面不存在", icon: "none" });
        if (onNavigateFail) onNavigateFail(err, target);
      },
    });
    return true;
  }

  if (onBeforeNavigate) onBeforeNavigate(target);
  wx.navigateTo({
    url: target.url,
    success: (res) => {
      if (onNavigateSuccess) onNavigateSuccess(res, target);
    },
    fail: (err) => {
      const msg = trimStr(err && err.errMsg).toLowerCase();
      if (msg.includes("tabbar")) {
        wx.switchTab({
          url: target.url.split("?")[0],
          success: (res) => {
            if (onNavigateSuccess) onNavigateSuccess(res, target);
          },
          fail: () => {
            wx.showToast({ title: "页面不存在", icon: "none" });
            if (onNavigateFail) onNavigateFail(err, target);
          },
        });
        return;
      }
      wx.showToast({ title: "页面不存在", icon: "none" });
      if (onNavigateFail) onNavigateFail(err, target);
    },
  });
  return true;
}
