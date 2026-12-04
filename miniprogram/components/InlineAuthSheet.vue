<template>
  <view class="auth-root" v-if="effVisible" @touchmove.stop.prevent>
    <view class="auth-mask" @tap="onMaskTap"></view>
    <view class="auth-sheet" @tap.stop>
      <view v-if="closable !== false" class="auth-close" @tap="handleClose">×</view>

      <view class="auth-brand">
        <view class="auth-logo">
          <text class="auth-logo-text">老肥</text>
        </view>
        <text class="auth-title">{{ effTitle }}</text>
      </view>

      <text class="auth-desc">{{ effDesc }}</text>

      <view class="auth-benefits" v-if="effBenefits && effBenefits.length > 0">
        <view class="auth-benefit-row" v-for="(item, idx) in effBenefits" :key="idx">
          <text class="auth-benefit-dot">✓</text>
          <text class="auth-benefit-text">{{ item }}</text>
        </view>
      </view>

      <!-- 默认不勾选，须由用户主动勾选同意协议后才可触发微信登录或手机号授权 -->
      <button
        v-if="agreed && effMode === 'login'"
        class="auth-primary-btn"
        :disabled="loading"
        @click="onWechatLoginClick"
      >
        {{ loading ? '登录中…' : (effPrimaryText || '微信一键登录') }}
      </button>
      <button
        v-else-if="agreed"
        class="auth-primary-btn"
        :disabled="loading"
        open-type="getPhoneNumber"
        @getphonenumber="onGetPhoneNumber"
      >
        {{ loading ? '验证中…' : (effPrimaryText || '微信手机号一键授权') }}
      </button>
      <button
        v-else
        class="auth-primary-btn auth-primary-btn--warn"
        @click="onNeedAgreeTip"
      >
        请先勾选同意相关协议
      </button>

      <!-- 登录模式不提供“暂不登录”跳过执行项，提供明确的“关闭”按钮，关闭后立即中止后续提交事件 -->
      <view
        v-if="effMode !== 'login' && effGuestText"
        class="auth-guest-btn"
        @tap="handleGuestContinue"
      >{{ effGuestText }}</view>

      <view
        v-if="closable !== false"
        class="auth-cancel-btn"
        @tap="handleClose"
      >关闭</view>

      <!-- 须由用户主动点击勾选同意相关协议（合规要求禁止默认勾选） -->
      <view class="auth-agree-row" @tap="toggleAgree">
        <view class="agree-box" :class="{ 'agree-box--on': agreed }">
          <text v-if="agreed" class="agree-check">✓</text>
        </view>
        <text class="agree-text">已阅读并同意</text>
        <text class="agree-link" @tap.stop="openAgreement('service')">《用户服务协议》</text>
        <text class="agree-text">与</text>
        <text class="agree-link" @tap.stop="openAgreement('privacy')">《隐私保护指引》</text>
      </view>
    </view>
  </view>
</template>

<script>
import { requestUtil } from "../utils/requestUtil.js";
import { getStoredUserToken, persistUserAuthFromResponse } from "../utils/userAuthToken.js";

const DEFAULT_PHONE_BENEFITS = [
  "支持扫码堂食先吃后付，用餐完毕再统一结账",
  "自动累计会员积分、同步储值余额与专属优惠券",
  "实时接收订单接单与出餐进度通知",
];

function resolveApp() {
  return typeof getApp === "function" ? getApp() : null;
}

export default {
  name: "InlineAuthSheet",
  props: {
    visible: {
      type: Boolean,
      default: false,
    },
    title: {
      type: String,
      default: "",
    },
    description: {
      type: String,
      default: "",
    },
    guestActionText: {
      type: String,
      default: "",
    },
    mode: {
      type: String,
      default: "phone",
    },
    primaryText: {
      type: String,
      default: "",
    },
    benefits: {
      type: Array,
      default: () => [],
    },
    closable: {
      type: Boolean,
      default: true,
    },
  },
  computed: {
    effVisible() {
      return Boolean(this.visible || this.internalVisible);
    },
    effMode() {
      return this.internalVisible ? this.internalMode : this.mode;
    },
    effTitle() {
      const t = this.internalVisible ? this.internalTitle : this.title;
      return t || (this.effMode === "login" ? "请先微信登录" : "绑定手机号继续操作");
    },
    effDesc() {
      const d = this.internalVisible ? this.internalDesc : this.description;
      return (
        d ||
        (this.effMode === "login"
          ? "提交数据需先完成微信登录，登录后即可继续当前操作并同步会员权益。"
          : "授权绑定手机号可享堂食先吃后付、同步会员资产并接收进度提醒。")
      );
    },
    effPrimaryText() {
      return this.internalVisible ? this.internalPrimaryText : this.primaryText;
    },
    effBenefits() {
      return this.internalVisible ? this.internalBenefits : this.benefits;
    },
    effGuestText() {
      return this.internalVisible ? this.internalGuestText : this.guestActionText;
    },
  },
  data() {
    return {
      // 合规要求：禁止默认勾选隐私政策与服务协议，须由用户主动点击勾选
      agreed: false,
      loading: false,
      // 命令式两步提交鉴权状态（兼容各页面通过 $refs.authSheet.runSubmitAuth 触发）
      internalVisible: false,
      internalMode: "login",
      internalTitle: "",
      internalDesc: "",
      internalPrimaryText: "",
      internalBenefits: [],
      internalGuestText: "",
    };
  },
  watch: {
    visible(val) {
      if (val) {
        this.agreed = false;
        this.loading = false;
      }
    },
  },
  methods: {
    isExplicitLoggedNow() {
      const curApp = resolveApp();
      const openid = (curApp && curApp.globalData && curApp.globalData.openid) || wx.getStorageSync("openid") || "";
      const token = getStoredUserToken();
      if (curApp && typeof curApp.isExplicitlyLoggedIn === "function") {
        return Boolean(curApp.isExplicitlyLoggedIn() && openid && token);
      }
      return Boolean(curApp && curApp.globalData && curApp.globalData.isLogin && openid && token);
    },
    hasBoundPhoneNow() {
      const curApp = resolveApp();
      const u = (curApp && curApp.globalData && curApp.globalData.userInfo) || wx.getStorageSync("userInfo") || {};
      const p = u && u.phone ? String(u.phone).trim() : "";
      return Boolean(p && p !== "未绑定手机");
    },
    /**
     * 统一数据提交两步鉴权：
     * 1) 未显式登录 -> 弹出微信登录（无暂不登录按钮）
     * 2) 登录后检测是否绑定手机 -> 未绑定则弹出手机号授权与权益说明（按 allowSkipPhone 决定是否允许暂不绑定继续提交）
     * 3) 已登录且已绑手机 -> 立即执行提交回调
     */
    runSubmitAuth(onProceed, options = {}) {
      const curApp = resolveApp();
      const logged = this.isExplicitLoggedNow();
      const hasPhone = this.hasBoundPhoneNow();
      const openid = (curApp && curApp.globalData && curApp.globalData.openid) || wx.getStorageSync("openid") || "";
      if (logged && hasPhone) {
        if (typeof onProceed === "function") {
          onProceed({ openid, hasPhone: true, skippedPhone: false });
        }
        return true;
      }
      this._impCallback = typeof onProceed === "function" ? onProceed : null;
      this._impOptions = options || {};
      this.agreed = false;
      this.loading = false;
      if (!logged) {
        this.internalMode = "login";
        this.internalTitle = options.loginTitle || "请先微信登录";
        this.internalDesc =
          options.loginDesc ||
          "提交操作需先完成微信登录，登录后将继续校验手机号绑定状态与会员权益。";
        this.internalPrimaryText = options.loginPrimaryText || "微信一键登录";
        this.internalBenefits = [];
        this.internalGuestText = "";
        this.internalVisible = true;
        return false;
      }
      this._openImperativePhoneStep();
      return false;
    },
    _openImperativePhoneStep() {
      const opts = this._impOptions || {};
      const allowSkip = opts.allowSkipPhone !== false;
      this.internalMode = "phone";
      this.internalTitle = opts.phoneTitle || "绑定手机号享完整权益";
      this.internalDesc =
        opts.phoneDesc ||
        (allowSkip
          ? "授权绑定手机号即可解锁以下会员权益；如暂不绑定，也可继续完成本次提交。"
          : "当前提交操作需要绑定手机号以核验账户身份与会员资产，请完成授权后继续。");
      this.internalPrimaryText = opts.phonePrimaryText || "微信手机号一键授权";
      this.internalBenefits =
        Array.isArray(opts.benefits) && opts.benefits.length > 0
          ? opts.benefits
          : DEFAULT_PHONE_BENEFITS;
      this.internalGuestText = allowSkip ? (opts.skipPhoneText || "暂不绑定，继续提交") : "";
      this.internalVisible = true;
    },
    _finishImperativeAuth(payload) {
      const cb = this._impCallback;
      this._impCallback = null;
      this._impOptions = null;
      this.internalVisible = false;
      if (typeof cb === "function") {
        setTimeout(() => {
          cb(payload);
        }, 80);
      }
    },
    toggleAgree() {
      this.agreed = !this.agreed;
    },
    onNeedAgreeTip() {
      wx.showToast({ title: "请先阅读并勾选同意《用户服务协议》与《隐私保护指引》", icon: "none" });
    },
    openAgreement(type) {
      const docType = type === "privacy" ? "privacy" : "service";
      wx.navigateTo({
        url: `/packageOther/legal-doc/legal-doc?type=${docType}`,
      });
    },
    onMaskTap() {
      if (this.closable === false) return;
      this.handleClose();
    },
    handleClose() {
      if (this.loading || this.closable === false) return;
      if (this.internalVisible) {
        this.internalVisible = false;
        this._impCallback = null;
        this._impOptions = null;
      }
      this.$emit("close");
    },
    handleGuestContinue() {
      if (this.loading) return;
      if (this.internalVisible) {
        const curApp = resolveApp();
        const openid = (curApp && curApp.globalData && curApp.globalData.openid) || wx.getStorageSync("openid") || "";
        this._finishImperativeAuth({ openid, hasPhone: false, skippedPhone: true });
      }
      this.$emit("guest-continue");
    },
    async onWechatLoginClick() {
      const curApp = resolveApp();
      if (this.loading || !curApp) return;
      this.loading = true;
      try {
        let authRes = null;
        if (typeof curApp.ensureSilentLogin === "function") {
          authRes = await curApp.ensureSilentLogin({ force: true, showLoading: false });
        } else if (typeof curApp.wxLogin === "function") {
          await curApp.wxLogin();
          const u = curApp.globalData.userInfo || wx.getStorageSync("userInfo") || {};
          authRes = {
            openid: curApp.globalData.openid || wx.getStorageSync("openid") || "",
            userInfo: u,
            hasPhone: !!(u && u.phone && String(u.phone).trim() && u.phone !== "未绑定手机"),
          };
        }
        const openid = (authRes && authRes.openid) || curApp.globalData.openid || wx.getStorageSync("openid") || "";
        if (!openid) {
          wx.showToast({ title: "登录失败，请重试", icon: "none" });
          return;
        }
        if (typeof curApp.markExplicitLogin === "function") {
          curApp.markExplicitLogin();
        } else {
          try { wx.setStorageSync("user_explicit_login", "1"); } catch (_) {}
        }
        const userInfo = (authRes && authRes.userInfo) || curApp.globalData.userInfo || wx.getStorageSync("userInfo") || {};
        const hasPhone = !!(
          (authRes && authRes.hasPhone) ||
          (userInfo && userInfo.phone && String(userInfo.phone).trim() && userInfo.phone !== "未绑定手机")
        );
        this.$emit("login-success", { openid, userInfo, hasPhone });
        if (this.internalVisible) {
          if (hasPhone) {
            this._finishImperativeAuth({ openid, userInfo, hasPhone: true, skippedPhone: false });
          } else {
            this._openImperativePhoneStep();
          }
        }
      } catch (err) {
        console.error("[InlineAuthSheet] 微信登录失败:", err);
        wx.showToast({ title: "登录失败，请重试", icon: "none" });
      } finally {
        this.loading = false;
      }
    },
    async onGetPhoneNumber(e) {
      if (this.loading) return;
      if (!e || !e.detail || !e.detail.code) {
        wx.showToast({ title: "已取消手机号授权", icon: "none" });
        this.$emit("cancel");
        return;
      }
      const curApp = resolveApp();
      if (!curApp) return;

      this.loading = true;
      try {
        // 确保已完成静默登录并持有最新 openid 与有效 user_token
        if (!curApp.globalData.isLogin || !curApp.globalData.openid || !getStoredUserToken()) {
          if (typeof curApp.ensureSilentLogin === "function") {
            await curApp.ensureSilentLogin({ force: !getStoredUserToken(), showLoading: false });
          } else {
            await curApp.wxLogin();
          }
        }
        let openid = curApp.globalData.openid;
        if (!openid) {
          wx.showToast({ title: "登录状态异常，请重试", icon: "none" });
          return;
        }
        const callBindPhone = async () =>
          requestUtil({
            url: "/order/getOfficialPhoneNumber",
            method: "post",
            data: {
              openid,
              code: e.detail.code,
              invite_code: curApp.globalData.invite_code,
            },
            loadingText: "验证手机号…",
          });
        let response = await callBindPhone();
        // 旧 token 失效（如服务升级或过期）时自动静默刷新一次 token 再重试
        if (
          response &&
          (response.code === 401 ||
            response.error === "invalid_user_token" ||
            response.error_code === "LOGIN_REQUIRED")
        ) {
          if (typeof curApp.ensureSilentLogin === "function") {
            await curApp.ensureSilentLogin({ force: true, showLoading: false });
          } else {
            await curApp.wxLogin();
          }
          openid = curApp.globalData.openid;
          if (openid) {
            response = await callBindPhone();
          }
        }

        const reason = response && (response.error_code || response.error);
        if (
          reason === "PHONE_MISMATCH" ||
          reason === "INVALID_IDENTITY_GRANT" ||
          reason === "IDENTITY_STATE_CHANGED" ||
          reason === "ACCOUNT_QUARANTINED"
        ) {
          wx.showToast({
            title: (response && response.msg) || "当前账号身份核验未通过，请联系门店处理",
            icon: "none",
            duration: 2800,
          });
          return;
        }
        if (reason === "PHONE_REVIEW_REQUIRED" || reason === "CURRENT_USER_ALREADY_MERGED") {
          await curApp.getUserInfo({ showLoading: false });
          wx.showToast({
            title: (response && response.msg) || "手机号正在核验中，请稍候",
            icon: "none",
            duration: 2600,
          });
          if (this.internalVisible) {
            this.internalVisible = false;
            this._impCallback = null;
            this._impOptions = null;
          }
          this.$emit("close");
          return;
        }
        if (
          !response ||
          response.code !== 0 ||
          !response.data ||
          response.data.updateSuccess !== true ||
          !response.data.phoneNumber
        ) {
          wx.showToast({
            title: (response && response.msg) || "手机号绑定失败，请重试",
            icon: "none",
          });
          return;
        }
        if (response.sessionMode === "GRANT") {
          const next = response.user_token;
          if (
            response.physicalOpenID !== openid ||
            response.openid !== openid ||
            response.memberAccessRequired !== false ||
            typeof next !== "string" ||
            !next.trim()
          ) {
            wx.showToast({ title: "身份令牌校验失败，请重试", icon: "none" });
            return;
          }
          persistUserAuthFromResponse(response, curApp);
        }

        // 刷新全局用户信息并写入手机号，确保后续提交订单立即可用
        await curApp.getUserInfo({ showLoading: false });
        if (curApp.globalData.userInfo && !curApp.globalData.userInfo.phone) {
          curApp.globalData.userInfo.phone = response.data.phoneNumber;
          wx.setStorageSync("userInfo", curApp.globalData.userInfo);
        }
        curApp.globalData.isLogin = true;
        if (curApp.event && typeof curApp.event.emit === "function") {
          curApp.event.emit("loginStatusChange", true);
        }

        wx.showToast({ title: "授权成功", icon: "success", duration: 1200 });
        const resultPayload = {
          openid,
          phoneNumber: response.data.phoneNumber,
          userInfo: curApp.globalData.userInfo,
          token: getStoredUserToken(),
          hasPhone: true,
          skippedPhone: false,
        };
        if (this.internalVisible) {
          this._finishImperativeAuth(resultPayload);
        }
        this.$emit("success", resultPayload);
      } catch (err) {
        console.error("[InlineAuthSheet] 绑定手机号失败:", err);
        wx.showToast({ title: "手机号授权失败，请重试", icon: "none" });
      } finally {
        this.loading = false;
      }
    },
  },
};
</script>

<style scoped>
.auth-root {
  position: fixed;
  left: 0;
  right: 0;
  top: 0;
  bottom: 0;
  z-index: 15000;
  display: flex;
  align-items: flex-end;
}

.auth-mask {
  position: absolute;
  left: 0;
  right: 0;
  top: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.54);
}

.auth-sheet {
  position: relative;
  width: 100%;
  background: #ffffff;
  border-radius: 44rpx 44rpx 0 0;
  padding: 46rpx 40rpx calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
}

.auth-close {
  position: absolute;
  top: 28rpx;
  right: 32rpx;
  width: 56rpx;
  height: 56rpx;
  line-height: 52rpx;
  text-align: center;
  font-size: 40rpx;
  color: #999999;
}

.auth-brand {
  display: flex;
  align-items: center;
  gap: 20rpx;
  margin-bottom: 22rpx;
}

.auth-logo {
  width: 68rpx;
  height: 68rpx;
  border-radius: 20rpx;
  background: #1a1a1a;
  display: flex;
  align-items: center;
  justify-content: center;
}

.auth-logo-text {
  font-size: 23rpx;
  font-weight: 800;
  color: #ffffff;
}

.auth-title {
  font-size: 34rpx;
  font-weight: 700;
  color: #1a1a1a;
}

.auth-desc {
  display: block;
  font-size: 25rpx;
  color: #666666;
  line-height: 1.6;
  margin-bottom: 36rpx;
}

.auth-primary-btn {
  width: 100%;
  height: 92rpx;
  line-height: 92rpx;
  border-radius: 999rpx;
  background: #1a1a1a;
  color: #ffffff;
  font-size: 29rpx;
  font-weight: 700;
  border: none;
  box-shadow: 0 12rpx 28rpx rgba(26, 26, 26, 0.16);
}

.auth-primary-btn::after {
  border: none;
}

.auth-primary-btn--warn {
  background: #8c8c8c;
  box-shadow: none;
}

.auth-benefits {
  margin: 0 0 22rpx;
  padding: 18rpx 22rpx;
  border-radius: 16rpx;
  background: #fef2f2;
  border: 1rpx solid #fecaca;
}

.auth-benefit-row {
  display: flex;
  align-items: center;
  gap: 10rpx;
  margin-bottom: 8rpx;
}

.auth-benefit-row:last-child {
  margin-bottom: 0;
}

.auth-benefit-dot {
  font-size: 22rpx;
  font-weight: 700;
  color: #dc2626;
}

.auth-benefit-text {
  font-size: 24rpx;
  color: #374151;
  line-height: 1.4;
}

.auth-guest-btn {
  margin-top: 18rpx;
  height: 80rpx;
  line-height: 80rpx;
  text-align: center;
  border-radius: 40rpx;
  border: 2rpx solid #e5e7eb;
  background: #f9fafb;
  font-size: 27rpx;
  font-weight: 600;
  color: #374151;
}

.auth-cancel-btn {
  text-align: center;
  height: 76rpx;
  line-height: 76rpx;
  margin-top: 12rpx;
  font-size: 26rpx;
  color: #8c8c8c;
}

.auth-agree-row {
  margin-top: 20rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 8rpx;
  font-size: 22rpx;
  color: #777777;
}

.agree-box {
  width: 30rpx;
  height: 30rpx;
  border-radius: 50%;
  border: 2rpx solid #cccccc;
  display: flex;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
}

.agree-box--on {
  background: #1a1a1a;
  border-color: #1a1a1a;
}

.agree-check {
  font-size: 19rpx;
  color: #ffffff;
  font-weight: 700;
  line-height: 1;
}

.agree-link {
  color: #1a1a1a;
  font-weight: 600;
}
</style>
