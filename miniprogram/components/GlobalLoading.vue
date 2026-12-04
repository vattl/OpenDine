<template>
  <view class="gl-overlay" v-if="visible" @touchmove.stop.prevent>
    <view class="gl-card">
      <view class="gl-dots">
        <view class="gl-dot gl-dot-1"></view>
        <view class="gl-dot gl-dot-2"></view>
        <view class="gl-dot gl-dot-3"></view>
      </view>
      <text class="gl-text">{{ text }}</text>
    </view>
  </view>
</template>

<script>
import { getGlobalLoadingState } from "../utils/globalLoading.js";

export default {
  name: "GlobalLoading",
  data() {
    const init = getGlobalLoadingState();
    return {
      visible: !!init.visible,
      text: init.text || "加载中…",
    };
  },
  created() {
    this._onLoadingChange = (state) => {
      if (!state) return;
      this.visible = !!state.visible;
      if (state.text) this.text = state.text;
    };
    if (typeof uni !== "undefined" && typeof uni.$on === "function") {
      uni.$on("global:loading", this._onLoadingChange);
    }
  },
  beforeDestroy() {
    if (this._onLoadingChange && typeof uni !== "undefined" && typeof uni.$off === "function") {
      uni.$off("global:loading", this._onLoadingChange);
    }
  },
};
</script>

<style scoped>
.gl-overlay {
  position: fixed;
  left: 0;
  right: 0;
  top: 0;
  bottom: 0;
  z-index: 19999;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(0, 0, 0, 0.08);
}

.gl-card {
  min-width: 200rpx;
  padding: 30rpx 44rpx;
  border-radius: 30rpx;
  background: rgba(26, 26, 26, 0.9);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 18rpx;
  box-shadow: 0 16rpx 48rpx rgba(0, 0, 0, 0.22);
}

.gl-dots {
  display: flex;
  align-items: center;
  gap: 14rpx;
}

.gl-dot {
  width: 15rpx;
  height: 15rpx;
  border-radius: 50%;
  background: #ffffff;
  animation: glPulse 1.05s infinite ease-in-out both;
}

.gl-dot-2 {
  background: #d9383a;
  animation-delay: 0.16s;
}

.gl-dot-3 {
  animation-delay: 0.32s;
}

@keyframes glPulse {
  0%, 80%, 100% {
    transform: scale(0.55);
    opacity: 0.45;
  }
  40% {
    transform: scale(1.1);
    opacity: 1;
  }
}

.gl-text {
  font-size: 24rpx;
  color: rgba(255, 255, 255, 0.92);
  letter-spacing: 1rpx;
}
</style>
