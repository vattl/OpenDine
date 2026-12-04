/**
 * 全局加载动画状态控制器（引用计数 + 防闪烁延迟 + 超时兜底）
 * 通过 uni.$emit('global:loading', state) 驱动 <global-loading /> 组件，
 * 避免原生 wx.showLoading / wx.hideLoading 配对告警。
 */

let refCount = 0;
let showTimer = null;
let safetyTimer = null;
let currentState = {
  visible: false,
  text: "加载中…",
};

function broadcast() {
  try {
    if (typeof uni !== "undefined" && typeof uni.$emit === "function") {
      uni.$emit("global:loading", { ...currentState });
    }
  } catch (e) {
    /* ignore */
  }
}

export function getGlobalLoadingState() {
  return { ...currentState };
}

export function showGlobalLoading(text = "加载中…", options = {}) {
  const delayMs = options.delayMs != null ? Number(options.delayMs) : 120;
  refCount += 1;
  currentState.text = text || "加载中…";

  if (safetyTimer) clearTimeout(safetyTimer);
  safetyTimer = setTimeout(() => {
    refCount = 0;
    currentState.visible = false;
    broadcast();
  }, 18000);

  if (currentState.visible) {
    broadcast();
    return;
  }

  if (delayMs <= 0) {
    if (showTimer) {
      clearTimeout(showTimer);
      showTimer = null;
    }
    currentState.visible = true;
    broadcast();
    return;
  }

  if (!showTimer) {
    showTimer = setTimeout(() => {
      showTimer = null;
      if (refCount > 0) {
        currentState.visible = true;
        broadcast();
      }
    }, delayMs);
  }
}

export function hideGlobalLoading(force = false) {
  refCount = force ? 0 : Math.max(0, refCount - 1);
  if (refCount > 0) return;

  if (showTimer) {
    clearTimeout(showTimer);
    showTimer = null;
  }
  if (safetyTimer) {
    clearTimeout(safetyTimer);
    safetyTimer = null;
  }
  if (currentState.visible) {
    currentState.visible = false;
    broadcast();
  }
}
