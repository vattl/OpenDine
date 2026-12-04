<template>
  <view class="coupon-center-page">
    <!-- 1. 顶部兑换码 / 活动口令领券卡 + 我的卡包入口 -->
    <view class="redeem-card">
      <view class="redeem-top">
        <text class="redeem-title">兑换码 / 活动口令领券</text>
        <view class="my-wallet-link" @tap="goMyCoupons">
          <text>我的卡包 ›</text>
        </view>
      </view>
      <view class="redeem-row">
        <input
          class="redeem-input"
          v-model="redeemCode"
          placeholder="输入兑换码（私密券/活动券专用）"
          placeholder-class="redeem-placeholder"
          confirm-type="done"
          @confirm="submitRedeemCode"
        />
        <view
          class="redeem-btn"
          :class="{ 'redeem-btn--disabled': redeeming || !redeemCodeTrimmed }"
          @tap="submitRedeemCode"
        >
          {{ redeeming ? '兑换中' : '立即兑换' }}
        </view>
      </view>
    </view>

    <!-- 2. 类型筛选胶囊 -->
    <view class="filter-row" v-if="couponList.length > 0">
      <view
        class="filter-chip"
        v-for="tab in filterTabs"
        :key="tab.value"
        :class="{ 'filter-chip--active': activeType === tab.value }"
        @tap="activeType = tab.value"
      >
        <text>{{ tab.label }}</text>
      </view>
    </view>

    <!-- 3. 公开可领优惠券列表 -->
    <view class="ticket-list" v-if="filteredCoupons.length > 0">
      <view
        class="ticket-card"
        v-for="item in filteredCoupons"
        :key="item.id"
        :class="{ 'ticket-card--muted': isSoldOut(item) && !isLimitReached(item) }"
      >
        <view class="ticket-main">
          <!-- 左侧品牌红面额票根 -->
          <view class="ticket-stub">
            <view class="stub-val" v-if="item.coupon_type === 'discount'">
              <text class="stub-num">{{ formatDiscountValue(item.discount_value) }}</text>
              <text class="stub-sym">折</text>
            </view>
            <view class="stub-val" v-else>
              <text class="stub-sym">¥</text>
              <text class="stub-num">{{ formatAmountValue(item.discount_value) }}</text>
            </view>
            <text class="stub-cond">{{ formatThresholdText(item) }}</text>
          </view>

          <!-- 右侧信息与操作 -->
          <view class="ticket-info">
            <view>
              <text class="ticket-name">{{ item.coupon_name || '门店优惠券' }}</text>
              <view class="ticket-tags">
                <text
                  class="t-tag t-tag--amber"
                  v-if="hasClaimCondition(item)"
                >
                  {{ formatConditionSummary(item) }}
                </text>
                <text class="t-tag">{{ formatDiningType(item.apply_dining_type) }}</text>
                <text class="t-tag" v-if="item.has_dish_limit">指定菜品可用</text>
                <text class="t-tag t-tag--red" v-if="!isLimitReached(item)">
                  每人限领 {{ getPerUserLimit(item) }} 张
                </text>
                <text class="t-tag" v-else>
                  已领 {{ getReceivedCount(item) }}/{{ getPerUserLimit(item) }} 张
                </text>
              </view>
            </view>

            <view class="ticket-bottom">
              <view class="ticket-meta">
                <text class="ticket-date">{{ formatValidityText(item) }}</text>
                <text
                  class="ticket-ineligible-tip"
                  v-if="isLoggedIn && !isLimitReached(item) && !isSoldOut(item) && item.eligible === false && item.ineligible_reason"
                >
                  {{ item.ineligible_reason }}
                </text>
                <text
                  class="ticket-stock"
                  v-else
                  :class="{ 'ticket-stock--ok': item.stock === -1 || isSoldOut(item) }"
                >
                  {{ formatStockText(item) }}
                </text>
              </view>

              <!-- 状态 1：已达限领上限 -> 去使用 -->
              <view
                class="claim-btn claim-btn--use"
                v-if="isLimitReached(item)"
                @tap="goUseCoupon"
              >
                去使用
              </view>
              <!-- 状态 2：库存已抢光 -->
              <view
                class="claim-btn claim-btn--done"
                v-else-if="isSoldOut(item)"
              >
                已抢完
              </view>
              <!-- 状态 3：已登录但未达条件，且有明确引导动作 -->
              <view
                class="claim-btn claim-btn--guide"
                v-else-if="isLoggedIn && item.eligible === false && hasGuideAction(item)"
                @tap="handleIneligibleAction(item)"
              >
                {{ getGuideButtonText(item.guide_action) }}
              </view>
              <!-- 状态 4：已登录但未达条件，无跳转动作 -->
              <view
                class="claim-btn claim-btn--done"
                v-else-if="isLoggedIn && item.eligible === false"
                @tap="handleIneligibleAction(item)"
              >
                暂不可领
              </view>
              <!-- 状态 5：可领取（或未登录点击触发登录弹窗后领取） -->
              <view
                class="claim-btn"
                v-else
                :class="{ 'claim-btn--loading': claimingId === item.id }"
                @tap="receiveCoupon(item)"
              >
                {{ claimingId === item.id ? '领取中' : '立即领取' }}
              </view>
            </view>
          </view>
        </view>

        <!-- 底部使用规则折叠条 -->
        <view class="ticket-rule-bar" @tap="toggleRule(item.id)">
          <text
            class="ticket-rule-text"
            :class="{ 'ticket-rule-text--expanded': !!showRuleMap[item.id] }"
          >
            {{ showRuleMap[item.id] ? buildRuleDetailText(item) : '查看使用规则' }}
          </text>
          <text class="ticket-rule-arrow">{{ showRuleMap[item.id] ? '收起 ∧' : '展开 ∨' }}</text>
        </view>
      </view>
    </view>

    <!-- 4. 空状态 -->
    <view class="empty-card" v-else-if="!isLoading">
      <view class="empty-icon">
        <text class="empty-icon-text">券</text>
      </view>
      <text class="empty-title">
        {{ couponList.length > 0 ? '该分类下暂无可领优惠券' : '当前门店暂无公开可领优惠券' }}
      </text>
      <text class="empty-desc">
        专属活动券、邀请券与补偿券仅支持定向发放或通过上方兑换码领取，您也可以前往卡包查看已到账的优惠券。
      </text>
      <view class="empty-cta" @tap="goMyCoupons">查看我的卡包</view>
    </view>

    <!-- 5. 加载中 -->
    <view class="loading-state" v-if="isLoading">
      <text>正在加载可领优惠券...</text>
    </view>

    <!-- 6. 原地登录 / 手机号绑定半屏弹窗（未登录仍可公开看券，操作时唤起） -->
    <InlineAuthSheet
      ref="authSheet"
      :visible="showAuthSheet"
      :mode="authSheetMode"
      :title="authSheetTitle"
      :description="authSheetDesc"
      :benefits="authSheetBenefits"
      @close="onAuthSheetClose"
      @cancel="onAuthSheetClose"
      @login-success="onLoginSuccess"
      @success="onPhoneBindSuccess"
    />
  </view>
</template>

<script>
import { requestUtil } from "../../utils/requestUtil.js";
import { getCurrentShopId } from "../../utils/shopContext.js";
import { getStoredUserToken } from "../../utils/userAuthToken.js";
import { matchesApplyShopIds } from "../../utils/couponRules.js";
import { requestSceneSubscribe } from "../../utils/wechatSubscribeManager.js";
import InlineAuthSheet from "../../components/InlineAuthSheet.vue";

const app = getApp();

export default {
  components: {
    InlineAuthSheet,
  },

  data() {
    return {
      couponList: [],
      isLoading: false,
      hasLoadedOnce: false,
      isLoggedIn: false,
      lastAuthSignature: "",
      claimingId: null,
      activeType: "all",
      redeemCode: "",
      redeeming: false,
      showRuleMap: {},
      showAuthSheet: false,
      authSheetMode: "login",
      authSheetTitle: "登录后领取优惠券",
      authSheetDesc: "完成微信登录后即可领取门店优惠券、使用兑换码并同步卡包权益。",
      authSheetBenefits: [],
      pendingAction: null,
      filterTabs: [
        { label: "全部", value: "all" },
        { label: "满减券", value: "full_reduction" },
        { label: "折扣券", value: "discount" },
        { label: "立减券", value: "direct_reduction" },
      ],
    };
  },

  computed: {
    redeemCodeTrimmed() {
      return String(this.redeemCode || "").trim();
    },
    filteredCoupons() {
      const list = this.couponList || [];
      if (this.activeType === "all") return list;
      return list.filter((c) => String(c.coupon_type || "").toLowerCase() === this.activeType);
    },
  },

  onLoad(options) {
    if (options && options.redeem_code) {
      try {
        this.redeemCode = decodeURIComponent(String(options.redeem_code)).trim();
      } catch (e) {
        this.redeemCode = String(options.redeem_code).trim();
      }
    }
    this.syncAuthState();
    this.getAvailableCoupons();
  },

  onShow() {
    const prevSig = this.lastAuthSignature;
    this.syncAuthState();
    // 从完善生日资料、邀请好友页或登录授权返回后自动静默刷新资格与进度
    if (this.hasLoadedOnce && (this.lastAuthSignature !== prevSig || this.isLoggedIn)) {
      this.getAvailableCoupons({ silent: true });
    }
  },

  onPullDownRefresh() {
    this.syncAuthState();
    this.getAvailableCoupons().finally(() => {
      wx.stopPullDownRefresh();
    });
  },

  methods: {
    checkExplicitLogin() {
      const openid = (app && app.globalData && app.globalData.openid) || wx.getStorageSync("openid") || "";
      const token = getStoredUserToken();
      if (app && typeof app.isExplicitlyLoggedIn === "function") {
        return Boolean(app.isExplicitlyLoggedIn() && openid && token);
      }
      return Boolean(app && app.globalData && app.globalData.isLogin && openid && token);
    },

    getActiveOpenid() {
      if (!this.checkExplicitLogin()) return "";
      return (app && app.globalData && app.globalData.openid) || wx.getStorageSync("openid") || "";
    },

    syncAuthState() {
      const logged = this.checkExplicitLogin();
      const openid = logged ? this.getActiveOpenid() : "";
      const u = (app && app.globalData && app.globalData.userInfo) || wx.getStorageSync("userInfo") || {};
      const phone = (u && u.phone) || "";
      const birthday = (u && u.birthday) || "";
      this.isLoggedIn = logged;
      this.lastAuthSignature = `${logged ? 1 : 0}|${openid}|${phone}|${birthday}`;
    },

    openLoginSheet(action, customTitle) {
      this.pendingAction = action || null;
      this.authSheetMode = "login";
      this.authSheetTitle = customTitle || "登录后继续领券";
      this.authSheetDesc = "完成微信登录后即可领取优惠券、兑换专属口令并查看卡包资产。";
      this.authSheetBenefits = [];
      this.showAuthSheet = true;
    },

    openPhoneBindSheet(action, customTitle) {
      this.pendingAction = action || null;
      this.authSheetMode = "phone";
      this.authSheetTitle = customTitle || "绑定手机号解锁领券权益";
      this.authSheetDesc = "授权微信手机号后即可解锁会员专属优惠券，并享堂食先吃后付权益。";
      this.authSheetBenefits = [
        "立即解锁「绑定手机号 / 会员专享」优惠券领取资格",
        "支持扫码堂食先吃后付，用餐完毕再统一结账",
        "同步会员积分、储值余额与优惠券临期提醒",
      ];
      this.showAuthSheet = true;
    },

    onAuthSheetClose() {
      this.showAuthSheet = false;
      this.pendingAction = null;
    },

    async onLoginSuccess() {
      this.showAuthSheet = false;
      this.syncAuthState();
      const action = this.pendingAction;
      this.pendingAction = null;
      await this.getAvailableCoupons({ silent: true });
      if (!action) return;
      if (action.type === "wallet") {
        wx.navigateTo({ url: "/packageOther/coupon-list/coupon-list?from=my" });
        return;
      }
      if (action.type === "redeem") {
        this.submitRedeemCode();
        return;
      }
      if (action.type === "claim" && action.couponId) {
        const latest = (this.couponList || []).find((c) => c.id === action.couponId);
        if (!latest) return;
        if (this.isLimitReached(latest)) {
          wx.showToast({ title: "您已领取过该优惠券", icon: "none" });
          return;
        }
        if (latest.eligible === false) {
          this.handleIneligibleAction(latest);
          return;
        }
        this.receiveCoupon(latest);
      }
    },

    async onPhoneBindSuccess() {
      this.showAuthSheet = false;
      this.syncAuthState();
      const action = this.pendingAction;
      this.pendingAction = null;
      await this.getAvailableCoupons({ silent: true });
      if (!action) return;
      if (action.type === "redeem") {
        this.submitRedeemCode();
        return;
      }
      if ((action.type === "claim" || action.type === "claim_after_phone") && action.couponId) {
        const latest = (this.couponList || []).find((c) => c.id === action.couponId);
        if (latest && latest.eligible !== false && !this.isLimitReached(latest) && !this.isSoldOut(latest)) {
          this.receiveCoupon(latest);
        }
      }
    },

    goMyCoupons() {
      wx.navigateTo({ url: "/packageOther/coupon-list/coupon-list?from=my" });
    },

    goUseCoupon() {
      wx.switchTab({ url: "/pages/home-page/page" });
    },

    getPerUserLimit(item) {
      const n = Number(item && item.per_user_limit);
      return Number.isFinite(n) && n > 0 ? Math.floor(n) : 1;
    },

    getReceivedCount(item) {
      const n = Number(item && item.received_count);
      if (Number.isFinite(n) && n >= 0) return Math.floor(n);
      return item && item.has_received ? this.getPerUserLimit(item) : 0;
    },

    isLimitReached(item) {
      if (!item || !this.isLoggedIn) return false;
      if (item.has_received) return true;
      return this.getReceivedCount(item) >= this.getPerUserLimit(item);
    },

    isSoldOut(item) {
      if (!item) return true;
      return item.stock !== -1 && Number(item.stock || 0) <= 0;
    },

    hasClaimCondition(item) {
      return Boolean(item && item.claim_condition_type && item.claim_condition_type !== "NONE");
    },

    hasGuideAction(item) {
      return Boolean(item && item.guide_action && item.guide_action !== "none");
    },

    formatConditionSummary(item) {
      if (!item) return "";
      const base = item.claim_condition_label || "专属条件券";
      const type = item.claim_condition_type;
      if (
        this.isLoggedIn &&
        (type === "MIN_ORDERS" || type === "INVITE_COUNT") &&
        Number(item.target_progress) > 0
      ) {
        const cur = Math.min(Number(item.current_progress) || 0, Number(item.target_progress));
        const unit = type === "MIN_ORDERS" ? "单" : "人";
        return `${base} (${cur}/${item.target_progress}${unit})`;
      }
      return base;
    },

    getGuideButtonText(action) {
      const map = {
        bind_phone: "去绑手机",
        edit_profile: "去完善生日",
        order: "去点餐",
        invite: "去邀请",
      };
      return map[action] || "查看条件";
    },

    handleIneligibleAction(item) {
      if (!item) return;
      const action = item.guide_action;
      if (action === "bind_phone") {
        this.openPhoneBindSheet({ type: "claim_after_phone", couponId: item.id });
        return;
      }
      if (action === "edit_profile") {
        wx.navigateTo({ url: "/packageOther/profile-edit/profile-edit" });
        return;
      }
      if (action === "invite") {
        wx.navigateTo({ url: "/packageOther/invite-friend/invite-friend" });
        return;
      }
      if (action === "order") {
        wx.switchTab({ url: "/pages/home-page/page" });
        return;
      }
      wx.showToast({
        title: item.ineligible_reason || "暂不满足该优惠券领取条件",
        icon: "none",
        duration: 2600,
      });
    },

    formatDiningType(val) {
      const s = String(val || "all").toLowerCase();
      if (s === "dine_in") return "仅限堂食";
      if (s === "take_out") return "仅限打包/外卖";
      return "堂食/打包/外卖通用";
    },

    formatThresholdText(item) {
      if (!item) return "";
      const min = Number(item.min_amount || 0);
      if (item.coupon_type === "direct_reduction" || min <= 0) {
        return item.coupon_type === "discount" ? "无门槛折扣" : "无门槛立减";
      }
      return `满 ${this.formatAmountValue(min)} 元可用`;
    },

    formatDiscountValue(value) {
      const num = Number(value);
      if (!Number.isFinite(num) || num <= 0) return "0.0";
      const fold = num > 10 ? num / 10 : num;
      const fixed = fold.toFixed(1);
      return fixed.endsWith(".0") ? fixed.slice(0, -2) : fixed;
    },

    formatAmountValue(value) {
      const num = Number(value);
      if (!Number.isFinite(num)) return "0";
      return Number.isInteger(num) ? String(num) : num.toFixed(2).replace(/\.?0+$/, "");
    },

    formatDate(timestamp) {
      if (!timestamp) return "";
      let date;
      if (typeof timestamp === "string" && timestamp.indexOf(" ") !== -1) {
        date = new Date(timestamp.replace(" ", "T"));
      } else {
        date = new Date(timestamp);
      }
      if (isNaN(date.getTime())) return "";
      const y = date.getFullYear();
      const m = String(date.getMonth() + 1).padStart(2, "0");
      const d = String(date.getDate()).padStart(2, "0");
      return `${y}.${m}.${d}`;
    },

    formatValidityText(item) {
      if (!item) return "";
      const hours = Number(item.validity_time);
      // 过滤超过 10 年（87600 小时）的历史哨兵值，回退展示模板起止日期
      if (Number.isFinite(hours) && hours > 0 && hours <= 87600) {
        if (hours % 24 === 0) {
          return `领取后 ${hours / 24} 天内有效`;
        }
        return `领取后 ${hours} 小时有效`;
      }
      const start = this.formatDate(item.start_time);
      const end = this.formatDate(item.end_time);
      if (start && end) return `${start} - ${end}`;
      if (end) return `有效期至 ${end}`;
      return "长期有效";
    },

    formatStockText(item) {
      if (!item) return "";
      if (item.stock === -1) return "不限量";
      const s = Number(item.stock || 0);
      if (s <= 0) return "已抢光";
      return s <= 30 ? `仅剩 ${s} 张` : `剩余 ${s} 张`;
    },

    buildRuleDetailText(item) {
      if (!item) return "";
      const parts = [];
      if (item.description && String(item.description).trim()) {
        parts.push(String(item.description).trim());
      } else {
        parts.push("小程序下单满足门槛即可抵扣，不与套餐及部分特价活动同享。");
      }
      if (item.has_dish_limit) {
        parts.push("仅限指定活动菜品参与抵扣。");
      }
      if (String(item.apply_dining_type || "").toLowerCase() === "dine_in") {
        parts.push("堂食先吃后付订单可在用餐完毕结账时选用；堂食预付单可在提交时直接选用。");
      }
      return parts.join(" ");
    },

    toggleRule(id) {
      this.$set(this.showRuleMap, id, !this.showRuleMap[id]);
    },

    isMemberAccessRequiredResponse(res) {
      if (!res || typeof res !== "object") return false;
      const errCode = String(res.error_code || res.error || "");
      const msg = String(res.msg || res.message || "");
      return (
        errCode === "MEMBER_ACCESS_REQUIRED" ||
        errCode === "Original identity access denied" ||
        msg.indexOf("验证手机号") !== -1
      );
    },

    async getAvailableCoupons(opts = {}) {
      const silent = Boolean(opts && opts.silent);
      if (!silent) {
        this.isLoading = true;
      }
      try {
        const shopId = getCurrentShopId();
        const openid = this.getActiveOpenid();
        const payload = {};
        if (openid) {
          payload.openid = openid;
        }
        if (shopId && Number(shopId) > 0) {
          payload.shop_id = Number(shopId);
        }
        const res = await requestUtil({
          url: "/coupon/getAvailable",
          data: payload,
          method: "post",
          showLoading: false,
        });
        if (res && res.code === 0) {
          this.hasLoadedOnce = true;
          if (!silent) {
            this.showRuleMap = {};
          }
          this.couponList = (res.data || []).map((coupon) => ({
            coupon_type: coupon.coupon_type || "",
            discount_value: coupon.discount_value || 0,
            min_amount: coupon.min_amount || 0,
            ...coupon,
          }));
        } else if (!silent) {
          wx.showToast({
            title: (res && res.msg) || "获取优惠券列表失败",
            icon: "none",
          });
        }
      } catch (e) {
        console.error("获取可领取优惠券失败:", e);
        if (!silent) {
          wx.showToast({
            title: "网络异常，请重试",
            icon: "none",
          });
        }
      } finally {
        if (!silent) {
          this.isLoading = false;
        }
      }
    },

    receiveCoupon(item) {
      if (!item || !item.id || this.claimingId != null) return;
      if (this.isLimitReached(item) || this.isSoldOut(item)) return;

      const needPhone =
        item.claim_condition_type === "BIND_PHONE" ||
        item.claim_condition_type === "MEMBER_ONLY" ||
        item.guide_action === "bind_phone";

      if (this.$refs.authSheet && typeof this.$refs.authSheet.runSubmitAuth === "function") {
        this.$refs.authSheet.runSubmitAuth(
          async () => {
            this.syncAuthState();
            await this.getAvailableCoupons({ silent: true });
            const latest = (this.couponList || []).find((c) => c.id === item.id) || item;
            if (this.isLimitReached(latest)) {
              wx.showToast({ title: "您已领取过该优惠券", icon: "none" });
              return;
            }
            if (this.isSoldOut(latest)) {
              wx.showToast({ title: "优惠券已抢光", icon: "none" });
              return;
            }
            if (latest.eligible === false) {
              this.handleIneligibleAction(latest);
              return;
            }
            await this._doReceiveCoupon(latest);
          },
          {
            loginTitle: "登录后立即领券",
            phoneTitle: needPhone ? "绑定手机号解锁专属券" : "绑定手机号同步卡包权益",
            allowSkipPhone: !needPhone,
            skipPhoneText: "暂不绑定，直接领取",
          }
        );
        return;
      }
      this._doReceiveCoupon(item);
    },

    async _doReceiveCoupon(item) {
      if (!item || !item.id || this.claimingId != null) return;
      const openid = this.getActiveOpenid();
      if (!openid) return;

      // 先加防重入锁再弹微信订阅通知，防止连点并发请求
      this.claimingId = item.id;
      try {
        await requestSceneSubscribe("COUPON_EXPIRING", {
          openid,
          showToast: false,
        });

        const res = await requestUtil({
          url: "/coupon/receive",
          data: {
            openid,
            coupon_id: item.id,
          },
          method: "post",
          showLoading: false,
        });
        if (res && res.code === 0) {
          wx.showToast({
            title: "领取成功",
            icon: "success",
          });
          this.couponList = this.couponList.map((row) => {
            if (row.id !== item.id) return row;
            const limit = this.getPerUserLimit(row);
            const nextCount = this.getReceivedCount(row) + 1;
            const nextStock = row.stock > 0 ? row.stock - 1 : row.stock;
            return {
              ...row,
              received_count: nextCount,
              has_received: nextCount >= limit,
              stock: nextStock,
            };
          });
        } else if (this.isMemberAccessRequiredResponse(res)) {
          this.openPhoneBindSheet({ type: "claim", couponId: item.id }, "验证手机号继续领券");
        } else {
          wx.showToast({
            title: (res && res.msg) || "领取失败",
            icon: "none",
            duration: 2600,
          });
        }
      } catch (e) {
        console.error("领取优惠券失败:", e);
        wx.showToast({
          title: "网络异常，请重试",
          icon: "none",
        });
      } finally {
        this.claimingId = null;
      }
    },

    submitRedeemCode() {
      const code = this.redeemCodeTrimmed;
      if (!code || this.redeeming) return;

      if (this.$refs.authSheet && typeof this.$refs.authSheet.runSubmitAuth === "function") {
        this.$refs.authSheet.runSubmitAuth(
          () => {
            this.syncAuthState();
            this._doSubmitRedeemCode(code);
          },
          {
            loginTitle: "登录后兑换优惠券",
            phoneTitle: "绑定手机号同步卡包权益",
            allowSkipPhone: true,
            skipPhoneText: "暂不绑定，直接兑换",
          }
        );
        return;
      }
      this._doSubmitRedeemCode(code);
    },

    async _doSubmitRedeemCode(code) {
      if (!code || this.redeeming) return;
      this.redeeming = true;
      try {
        const res = await requestUtil({
          url: `/coupon/redeem?redeem_code=${encodeURIComponent(code)}`,
          method: "get",
          showLoading: false,
        });
        if (res && res.code === 0) {
          const detail = res.data || {};
          const name = detail.couponName || detail.coupon_name || "专属优惠券";
          const discountText = detail.discountText || detail.discount_text || "";
          const validUntil = detail.validUntil || detail.valid_until || "";
          const currentShopId = getCurrentShopId();
          const shopMatched = matchesApplyShopIds(detail, currentShopId);
          this.redeemCode = "";
          this.getAvailableCoupons({ silent: true });

          const summaryParts = [
            discountText && discountText !== "-" ? `「${name}」（${discountText}）已发放到您的卡包。` : `「${name}」已发放到您的卡包。`,
          ];
          if (validUntil && validUntil !== "-") {
            summaryParts.push(`有效期至 ${validUntil}。`);
          }
          if (!shopMatched) {
            summaryParts.push("注意：该券仅限指定门店可用，当前所选门店不在适用范围内。");
          } else {
            summaryParts.push("点餐结算时可直接选用。");
          }

          wx.showModal({
            title: "兑换成功",
            content: summaryParts.join(""),
            confirmText: "去卡包",
            cancelText: "继续逛逛",
            success: (r) => {
              if (r.confirm) {
                this.goMyCoupons();
              }
            },
          });
        } else if (this.isMemberAccessRequiredResponse(res)) {
          this.openPhoneBindSheet({ type: "redeem" }, "验证手机号继续兑换");
        } else {
          wx.showToast({
            title: (res && res.msg) || "兑换码无效或已被使用",
            icon: "none",
            duration: 2600,
          });
        }
      } catch (e) {
        console.error("兑换码领券失败:", e);
        wx.showToast({
          title: "兑换失败，请稍后重试",
          icon: "none",
        });
      } finally {
        this.redeeming = false;
      }
    },
  },
};
</script>

<style scoped>
.coupon-center-page {
  min-height: 100vh;
  background-color: #f6f6f6;
  padding: 24rpx 28rpx calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  gap: 22rpx;
}

/* 1. 顶部兑换码卡 */
.redeem-card {
  background-color: #ffffff;
  border-radius: 28rpx;
  padding: 26rpx;
  box-shadow: 0 8rpx 28rpx rgba(0, 0, 0, 0.04);
}

.redeem-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 18rpx;
}

.redeem-title {
  font-size: 27rpx;
  font-weight: 800;
  color: #1a1a1a;
}

.my-wallet-link {
  padding: 8rpx 18rpx;
  border-radius: 999rpx;
  background-color: #f5f5f6;
  font-size: 23rpx;
  font-weight: 600;
  color: #595959;
}

.redeem-row {
  display: flex;
  align-items: center;
  gap: 14rpx;
}

.redeem-input {
  flex: 1;
  height: 76rpx;
  border-radius: 999rpx;
  background-color: #f6f6f7;
  border: 1rpx solid #ebebed;
  padding: 0 26rpx;
  font-size: 25rpx;
  color: #1a1a1a;
  box-sizing: border-box;
}

.redeem-placeholder {
  color: #9a9aa0;
  font-size: 24rpx;
}

.redeem-btn {
  height: 76rpx;
  padding: 0 30rpx;
  border-radius: 999rpx;
  background-color: #1a1a1a;
  color: #ffffff;
  font-size: 25rpx;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.redeem-btn--disabled {
  opacity: 0.45;
}

/* 2. 分类筛选胶囊 */
.filter-row {
  display: flex;
  align-items: center;
  gap: 14rpx;
  flex-wrap: wrap;
}

.filter-chip {
  padding: 12rpx 26rpx;
  border-radius: 999rpx;
  background-color: #ffffff;
  border: 1rpx solid #eaeaea;
  font-size: 24rpx;
  font-weight: 600;
  color: #595959;
}

.filter-chip--active {
  background-color: #1a1a1a;
  border-color: #1a1a1a;
  color: #ffffff;
}

/* 3. 票根优惠券卡 */
.ticket-list {
  display: flex;
  flex-direction: column;
  gap: 22rpx;
}

.ticket-card {
  background-color: #ffffff;
  border-radius: 28rpx;
  overflow: hidden;
  box-shadow: 0 8rpx 28rpx rgba(0, 0, 0, 0.045);
}

.ticket-card--muted {
  opacity: 0.72;
}

.ticket-main {
  display: flex;
  min-height: 214rpx;
}

.ticket-stub {
  width: 214rpx;
  background: linear-gradient(155deg, #e24345 0%, #c82629 100%);
  color: #ffffff;
  padding: 24rpx 16rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  position: relative;
  flex-shrink: 0;
  box-sizing: border-box;
}

.ticket-card--muted .ticket-stub {
  background: linear-gradient(155deg, #9ca3af 0%, #6b7280 100%);
}

.stub-val {
  display: flex;
  align-items: baseline;
  gap: 4rpx;
  line-height: 1;
}

.stub-sym {
  font-size: 26rpx;
  font-weight: 700;
}

.stub-num {
  font-size: 56rpx;
  font-weight: 900;
  letter-spacing: -1rpx;
}

.stub-cond {
  margin-top: 12rpx;
  font-size: 21rpx;
  color: rgba(255, 255, 255, 0.92);
  text-align: center;
}

.ticket-info {
  flex: 1;
  min-width: 0;
  padding: 22rpx 24rpx 20rpx;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  box-sizing: border-box;
}

.ticket-name {
  display: block;
  font-size: 29rpx;
  font-weight: 800;
  color: #1a1a1a;
  line-height: 1.3;
}

.ticket-tags {
  margin-top: 12rpx;
  display: flex;
  flex-wrap: wrap;
  gap: 10rpx;
}

.t-tag {
  padding: 4rpx 14rpx;
  border-radius: 10rpx;
  background-color: #f5f5f6;
  color: #595959;
  font-size: 20rpx;
  font-weight: 600;
}

.t-tag--red {
  background-color: #fff1f0;
  color: #d9383a;
}

.t-tag--amber {
  background-color: #fff7ed;
  color: #c2410c;
}

.ticket-bottom {
  margin-top: 18rpx;
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 14rpx;
}

.ticket-meta {
  display: flex;
  flex-direction: column;
  gap: 4rpx;
  min-width: 0;
  flex: 1;
}

.ticket-date {
  font-size: 21rpx;
  color: #8c8c8c;
}

.ticket-ineligible-tip {
  font-size: 21rpx;
  color: #c2410c;
  font-weight: 600;
  line-height: 1.35;
}

.ticket-stock {
  font-size: 21rpx;
  color: #b45309;
  font-weight: 600;
}

.ticket-stock--ok {
  color: #8c8c8c;
  font-weight: 400;
}

.claim-btn {
  padding: 12rpx 26rpx;
  border-radius: 999rpx;
  background-color: #1a1a1a;
  color: #ffffff;
  font-size: 24rpx;
  font-weight: 700;
  flex-shrink: 0;
}

.claim-btn--loading {
  opacity: 0.65;
}

.claim-btn--use {
  background-color: #ffffff;
  color: #1a1a1a;
  border: 1rpx solid #d4d4d8;
}

.claim-btn--guide {
  background-color: #fff7ed;
  color: #c2410c;
  border: 1rpx solid #fed7aa;
}

.claim-btn--done {
  background-color: #f3f4f6;
  color: #9ca3af;
}

.ticket-rule-bar {
  border-top: 1rpx solid #f2f2f2;
  background-color: #fafafa;
  padding: 16rpx 24rpx;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16rpx;
}

.ticket-rule-text {
  flex: 1;
  font-size: 22rpx;
  color: #8c8c8c;
  line-height: 1.5;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ticket-rule-text--expanded {
  white-space: normal;
  color: #595959;
}

.ticket-rule-arrow {
  font-size: 22rpx;
  color: #8c8c8c;
  flex-shrink: 0;
}

/* 4. 空状态 */
.empty-card {
  background-color: #ffffff;
  border-radius: 28rpx;
  padding: 84rpx 44rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  gap: 18rpx;
  box-shadow: 0 8rpx 28rpx rgba(0, 0, 0, 0.04);
}

.empty-icon {
  width: 112rpx;
  height: 112rpx;
  border-radius: 50%;
  background-color: #f4f4f5;
  display: flex;
  align-items: center;
  justify-content: center;
}

.empty-icon-text {
  font-size: 46rpx;
  font-weight: 800;
  color: #9ca3af;
}

.empty-title {
  font-size: 30rpx;
  font-weight: 700;
  color: #1a1a1a;
}

.empty-desc {
  font-size: 24rpx;
  color: #8c8c8c;
  line-height: 1.6;
}

.empty-cta {
  margin-top: 10rpx;
  padding: 18rpx 44rpx;
  border-radius: 999rpx;
  background-color: #1a1a1a;
  color: #ffffff;
  font-size: 26rpx;
  font-weight: 700;
}

/* 5. 加载态 */
.loading-state {
  padding: 40rpx 0;
  text-align: center;
  font-size: 25rpx;
  color: #8c8c8c;
}
</style>
