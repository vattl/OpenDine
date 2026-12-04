<template>
  <view class="page">
    <view class="body">
      <view class="head-block">
        <text class="head-eyebrow">LAOFEI · DINE-IN</text>
        <text class="head-title">欢迎光临，请问几位？</text>
        <text class="head-sub">选择本次堂食人数，便于门店备齐餐具与安排出餐</text>
      </view>

      <!-- 桌台与已选人数摘要卡 -->
      <view class="card table-card">
        <view class="table-left">
          <view class="table-icon-box" :class="{ 'table-icon-box--muted': !table_number }">
            <text class="table-icon-text">桌</text>
          </view>
          <view class="table-meta">
            <text class="table-meta-label">当前就餐信息</text>
            <text class="table-meta-val">{{
              table_number ? "台号 " + table_number : "现场堂食（未绑台号）"
            }}</text>
          </view>
        </view>
        <view class="selected-pill" :class="{ 'selected-pill--active': effectiveDiners != null }">
          <text>{{ effectiveDiners != null ? ("已选 " + effectiveDiners + " 位") : "未选择" }}</text>
        </view>
      </view>

      <!-- 快捷 1～10 网格 + 步进微调 -->
      <view class="card picker-card">
        <view class="section-head">
          <text class="section-title">就餐人数</text>
          <text class="section-hint">快捷 1～10 位或下方微调</text>
        </view>

        <view class="count-grid">
          <view
            v-for="(n, idx) in people"
            :key="idx"
            class="count-cell"
            :class="{ active: effectiveDiners === n }"
            @click="selectCount(n)"
          >
            <text class="count-num">{{ n }}</text>
            <text class="count-unit">位</text>
          </view>
        </view>

        <view class="custom-box">
          <view class="custom-left">
            <text class="custom-title">更多人数 / 微调</text>
            <text class="custom-sub">支持 {{ dinersPlaceholder }}</text>
          </view>
          <view class="stepper">
            <view
              class="step-btn"
              :class="{ 'step-btn--disabled': !effectiveDiners || effectiveDiners <= 1 }"
              @click="stepDiners(-1)"
            >
              <text>−</text>
            </view>
            <input
              class="step-input"
              type="number"
              placeholder="输入"
              v-model="customInput"
              @focus="onCustomFocus"
              @input="onCustomInput"
            />
            <view
              class="step-btn"
              :class="{ 'step-btn--disabled': effectiveDiners >= 99 }"
              @click="stepDiners(1)"
            >
              <text>+</text>
            </view>
          </view>
        </view>
      </view>
    </view>

    <!-- 吸底主行动栏 -->
    <view class="footer-bar">
      <button
        class="primary-btn"
        :class="{ disabled: !canSubmit }"
        :disabled="!canSubmit"
        :hover-class="canSubmit ? 'primary-btn-hover' : 'none'"
        @click="stArt"
      >
        {{ canSubmit ? ("开始点餐（" + effectiveDiners + " 位）") : "请先选择就餐人数" }}
      </button>
      <text class="footer-tip">{{ footerTipText }}</text>
    </view>
    <global-loading />
  </view>
</template>

<script>
import { requestUtil } from "../../utils/requestUtil.js";
import { saveDinersCount } from "../../utils/dinersCache.js";

const app = typeof getApp === "function" ? getApp() : null;

/** 自定义人数上下限（与快捷 1～10 一致为整数人） */
const DINERS_MIN = 1;
const DINERS_MAX = 99;

export default {
  data() {
    return {
      table_number: "",
      /** 快捷档位 1～10，与自定义互斥时为 null */
      selectedPeople: null,
      useCustom: false,
      customInput: "",
      people: [1, 2, 3, 4, 5, 6, 7, 8, 9, 10],
    };
  },
  computed: {
    dinersPlaceholder() {
      return `${DINERS_MIN}～${DINERS_MAX} 位整数`;
    },
    /** 当前生效人数：处于自定义模式时解析输入框，否则取快捷档位 */
    effectiveDiners() {
      if (this.useCustom) {
        const raw = String(this.customInput || "").trim();
        if (!raw) return null;
        if (!/^\d+$/.test(raw)) return null;
        const n = parseInt(raw, 10);
        if (n < DINERS_MIN || n > DINERS_MAX) return null;
        return n;
      }
      return this.selectedPeople;
    },
    canSubmit() {
      return this.effectiveDiners != null;
    },
    footerTipText() {
      return "确认后进入点餐页，未下单前可随时返回修改人数";
    },
  },
  onLoad(e) {
    const raw = e && e.number != null ? String(e.number).trim() : "";
    this.table_number = raw || "";
    if (this.table_number) {
      this.checkOrderStatus();
    }
    /* 进入本页不恢复缓存人数，须用户重新选择后按钮才可点 */
  },
  methods: {
    selectCount(n) {
      this.useCustom = false;
      this.selectedPeople = n;
      this.customInput = String(n);
    },
    stepDiners(delta) {
      const cur = this.effectiveDiners != null ? this.effectiveDiners : 0;
      const next = Math.max(DINERS_MIN, Math.min(DINERS_MAX, cur + delta));
      if (next >= 1 && next <= 10) {
        this.useCustom = false;
        this.selectedPeople = next;
      } else {
        this.useCustom = true;
        this.selectedPeople = null;
      }
      this.customInput = String(next);
    },
    onCustomFocus() {
      this.useCustom = true;
      this.selectedPeople = null;
    },
    onCustomInput(e) {
      const raw = e && e.detail ? String(e.detail.value || "").trim() : String(this.customInput || "").trim();
      this.customInput = raw;
      if (/^\d+$/.test(raw)) {
        const n = parseInt(raw, 10);
        if (n >= 1 && n <= 10) {
          this.useCustom = false;
          this.selectedPeople = n;
          return;
        }
      }
      this.useCustom = true;
      this.selectedPeople = null;
    },
    stArt() {
      const diners = this.effectiveDiners;
      if (diners == null) {
        wx.showToast({
          title: `请选择人数或输入 ${DINERS_MIN}～${DINERS_MAX} 的整数`,
          icon: "none",
        });
        return;
      }
      saveDinersCount(app, diners);
      wx.setStorageSync("dineInOrTakeOut", "堂食");
      if (app && typeof app.setStorageWithExpiry === "function") {
        try {
          app.setStorageWithExpiry("dineInOrTakeOut", "堂食", 7 * 24 * 60);
        } catch (e) {
          /* 忽略 */
        }
      }
      const tn = this.table_number ? String(this.table_number).trim() : "";
      const qs = [
        `dineInOrTakeOut=${encodeURIComponent("堂食")}`,
        `number_people=${encodeURIComponent(String(diners))}`,
      ];
      if (tn) qs.push(`table_number=${encodeURIComponent(tn)}`);
      wx.reLaunch({
        url: `/pages/home-page/page?${qs.join("&")}`,
      });
    },
    async verifyTableNumber(tableNumber) {
      try {
        const res = await requestUtil({
          url: "/order/table_verify",
          data: { number: tableNumber },
          method: "get",
          showLoading: false,
        });
        return res.code;
      } catch (e) {
        console.error("验证台号失败:", e);
        return false;
      }
    },
    async checkOrderStatus() {
      if (!this.table_number) return;
      try {
        const isValid = await this.verifyTableNumber(this.table_number);
        if (isValid !== 0) {
          wx.showToast({
            title: "无效的桌台号",
            icon: "none",
            duration: 2000,
          });
          setTimeout(() => {
            wx.reLaunch({ url: "/pages/index/index" });
          }, 1000);
          return;
        }
        const res = await requestUtil({
          url: "/order/get",
          data: { table_number: this.table_number, transac_status: "unsettled" },
          method: "get",
          showLoading: false,
        });
        if (res && res.goods_list && res.goods_list.length > 0) {
          wx.redirectTo({
            url: "/packageOther/order-details/details?table_number=" + this.table_number,
          });
          wx.hideLoading();
        }
      } catch (e) {
        console.error("检查订单状态失败:", e);
      }
    },
  },
};
</script>

<style scoped>
.page {
  min-height: 100vh;
  background: #f6f6f6;
  display: flex;
  flex-direction: column;
  box-sizing: border-box;
}

.body {
  flex: 1;
  padding: 28rpx 28rpx 220rpx;
  box-sizing: border-box;
}

.head-block {
  padding: 8rpx 6rpx 24rpx;
}

.head-eyebrow {
  display: block;
  font-size: 21rpx;
  letter-spacing: 3rpx;
  color: #8c8c8c;
  margin-bottom: 10rpx;
}

.head-title {
  display: block;
  font-size: 44rpx;
  font-weight: 800;
  color: #1a1a1a;
  line-height: 1.28;
}

.head-sub {
  display: block;
  margin-top: 10rpx;
  font-size: 25rpx;
  color: #8c8c8c;
  line-height: 1.45;
}

.card {
  background: #ffffff;
  border-radius: 32rpx;
  box-shadow: 0 8rpx 32rpx rgba(0, 0, 0, 0.045);
  box-sizing: border-box;
}

/* 桌台摘要卡 */
.table-card {
  padding: 30rpx 32rpx;
  margin-bottom: 24rpx;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
}

.table-left {
  display: flex;
  align-items: center;
  gap: 22rpx;
  min-width: 0;
  flex: 1;
}

.table-icon-box {
  width: 82rpx;
  height: 82rpx;
  border-radius: 24rpx;
  background: #1a1a1a;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.table-icon-box--muted {
  background: #595959;
}

.table-icon-text {
  font-size: 30rpx;
  font-weight: 700;
  color: #ffffff;
}

.table-meta {
  display: flex;
  flex-direction: column;
  gap: 6rpx;
  min-width: 0;
}

.table-meta-label {
  font-size: 22rpx;
  color: #8c8c8c;
}

.table-meta-val {
  font-size: 30rpx;
  font-weight: 700;
  color: #1a1a1a;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.selected-pill {
  padding: 10rpx 24rpx;
  border-radius: 999rpx;
  background: #f5f5f5;
  color: #8c8c8c;
  font-size: 24rpx;
  font-weight: 600;
  flex-shrink: 0;
}

.selected-pill--active {
  background: #fff2f2;
  color: #d9383a;
}

/* 人数选择网格卡 */
.picker-card {
  padding: 32rpx 28rpx;
}

.section-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 26rpx;
}

.section-title {
  font-size: 30rpx;
  font-weight: 700;
  color: #1a1a1a;
}

.section-hint {
  font-size: 23rpx;
  color: #999999;
}

.count-grid {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 18rpx;
}

.count-cell {
  height: 112rpx;
  border-radius: 22rpx;
  background: #f7f7f7;
  border: 2rpx solid transparent;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
  transition: all 0.15s ease;
}

.count-cell:active {
  transform: scale(0.96);
}

.count-num {
  font-size: 36rpx;
  font-weight: 700;
  color: #1a1a1a;
  line-height: 1.1;
}

.count-unit {
  font-size: 20rpx;
  color: #8c8c8c;
  margin-top: 4rpx;
}

.count-cell.active {
  background: #1a1a1a;
  border-color: #1a1a1a;
  box-shadow: 0 10rpx 24rpx rgba(26, 26, 26, 0.18);
}

.count-cell.active .count-num,
.count-cell.active .count-unit {
  color: #ffffff;
}

/* 更多人数 / 步进微调 */
.custom-box {
  margin-top: 32rpx;
  padding-top: 28rpx;
  border-top: 1rpx solid #f0f0f0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20rpx;
}

.custom-left {
  display: flex;
  flex-direction: column;
  gap: 6rpx;
}

.custom-title {
  font-size: 27rpx;
  font-weight: 600;
  color: #1a1a1a;
}

.custom-sub {
  font-size: 22rpx;
  color: #999999;
}

.stepper {
  display: flex;
  align-items: center;
  background: #f6f6f6;
  border-radius: 999rpx;
  padding: 6rpx;
  border: 1rpx solid #e8e8e8;
}

.step-btn {
  width: 60rpx;
  height: 60rpx;
  border-radius: 50%;
  background: #ffffff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 32rpx;
  font-weight: 600;
  color: #1a1a1a;
  box-shadow: 0 2rpx 8rpx rgba(0, 0, 0, 0.06);
}

.step-btn--disabled {
  color: #cccccc;
  box-shadow: none;
}

.step-input {
  width: 104rpx;
  height: 60rpx;
  line-height: 60rpx;
  text-align: center;
  font-size: 28rpx;
  font-weight: 700;
  color: #1a1a1a;
}

/* 吸底行动栏 */
.footer-bar {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  background: #ffffff;
  border-top: 1rpx solid #f0f0f0;
  padding: 22rpx 32rpx calc(26rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
  z-index: 20;
}

.primary-btn {
  width: 100%;
  height: 94rpx;
  line-height: 94rpx;
  border-radius: 999rpx;
  background: #1a1a1a;
  color: #ffffff;
  font-size: 30rpx;
  font-weight: 700;
  border: none;
  box-shadow: 0 12rpx 32rpx rgba(26, 26, 26, 0.16);
}

.primary-btn::after {
  border: none;
}

.primary-btn-hover {
  opacity: 0.9;
}

.primary-btn.disabled {
  background: #e6e6e6 !important;
  color: #a6a6a6 !important;
  box-shadow: none;
}

.footer-tip {
  display: block;
  text-align: center;
  font-size: 22rpx;
  color: #999999;
  margin-top: 16rpx;
}
</style>
