<template>
  <view class="home-page">
    <!-- 顶部沉浸式品牌 Hero 轮播（adImages） -->
    <view class="hero-section">
      <swiper
        class="hero-swiper"
        autoplay
        circular
        :indicator-dots="false"
        interval="3600"
        @change="onHeroSwiperChange"
      >
        <swiper-item v-for="(item, index) in (adImages || [])" :key="index">
          <view class="hero-slide" @click="handleCarouselClick(item)">
            <image
              class="hero-img"
              :src="getAdItemImageUrl(item)"
              mode="aspectFill"
              :lazy-load="index > 0"
            ></image>
            <view class="hero-scrim"></view>
          </view>
        </swiper-item>
      </swiper>

      <!-- Hero 底部渐变过渡与自定义指示器 -->
      <view class="hero-bottom-fade"></view>
      <view class="hero-overlay-footer" v-if="adImages && adImages.length > 0">
        <view class="hero-dots" v-if="adImages.length > 1">
          <view
            v-for="(item, idx) in adImages"
            :key="idx"
            class="hero-dot"
            :class="{ 'hero-dot--active': heroCurrent === idx }"
          ></view>
        </view>
        <view
          class="hero-cta-pill"
          @click="handleCarouselClick(adImages[heroCurrent] || adImages[0])"
        >
          <text>点击查看活动 ›</text>
        </view>
      </view>
    </view>

    <!-- 主内容卡片区（重叠上浮于 Hero 底部） -->
    <view class="home-cards">
      <!-- 1. 核心点单双列大卡（审核态仅显示排队取号） -->
      <view class="card mode-card" v-if="!IsReview">
        <view
          class="mode-col"
          :class="{ 'mode-col--active': orderType === 'dinein' }"
          @click="switchOrderType('dinein')"
        >
          <text class="mode-title">堂 食</text>
          <text class="mode-desc">现场用餐更便捷</text>
          <view class="mode-icon-box">
            <view class="line-icon icon-dinein"></view>
          </view>
        </view>
        <view class="mode-divider"></view>
        <view
          class="mode-col"
          :class="{ 'mode-col--active': orderType === 'takeaway' }"
          @click="switchOrderType('takeaway')"
        >
          <text class="mode-title">打 包</text>
          <text class="mode-desc">提前下单免排队</text>
          <view class="mode-icon-box">
            <view class="line-icon icon-takeaway"></view>
          </view>
        </view>
      </view>

      <view class="card review-queue-card" v-else @click="goToQueueTicket">
        <view class="review-queue-left">
          <text class="review-queue-title">排队取号</text>
          <text class="review-queue-desc">高峰期先取号，减少现场等待</text>
        </view>
        <view class="review-queue-btn">立即取号</view>
      </view>

      <!-- 2. 扫码点餐主条（非审核态始终一键直达） -->
      <view class="scan-bar" v-if="!IsReview" @click="scanCode">
        <view class="scan-bar-left">
          <view class="line-icon icon-scan"></view>
          <view class="scan-bar-texts">
            <text class="scan-bar-title">扫码点餐</text>
            <text class="scan-bar-sub">扫描桌面二维码快速入座点单</text>
          </view>
        </view>
        <view class="scan-bar-go">去扫码 ›</view>
      </view>

      <!-- 3. 会员资产卡（优惠券 / 余额 / 积分） -->
      <view class="card member-card" v-if="memberInfo">
        <view class="member-left" @click="goToMyOrder">
          <image
            class="member-avatar"
            :src="memberAvatarUrl"
            mode="aspectFill"
          ></image>
          <view class="member-info-col">
            <view class="member-name-row">
              <text class="member-name">{{ memberInfo.name || '老肥油边王' }}</text>
              <text class="member-badge" v-if="memberInfo.user_type == 1">老肥会员</text>
            </view>
            <text class="member-orders-link">全部订单 ›</text>
          </view>
        </view>
        <view class="member-stats">
          <view class="stat-item" @click="goToCouponList">
            <text class="stat-num">{{ memberInfo.couponCount || 0 }}</text>
            <text class="stat-label">优惠券</text>
          </view>
          <view class="stat-item stat-link" @click="goToMemberRecharge">
            <text class="stat-num">{{ memberBalanceDisplay }}</text>
            <text class="stat-label">余额</text>
          </view>
          <view class="stat-item">
            <text class="stat-num">{{ memberInfo.points || 0 }}</text>
            <text class="stat-label">积分</text>
          </view>
        </view>
      </view>

      <!-- 4. 快捷入口 4 宫格（全部映射 pages.json 真实页面） -->
      <view class="card quick-card" v-if="!IsReview">
        <view class="quick-item" @click="goToMemberRecharge">
          <text class="quick-pill quick-pill--hot">充赠</text>
          <view class="line-icon icon-recharge"></view>
          <text class="quick-label">储值有礼</text>
        </view>
        <view class="quick-item" @click="goToCouponCenter">
          <text class="quick-pill">福利</text>
          <view class="line-icon icon-coupon"></view>
          <text class="quick-label">领券中心</text>
        </view>
        <view class="quick-item" @click="goToInviteFriend">
          <view class="line-icon icon-invite"></view>
          <text class="quick-label">邀请好友</text>
        </view>
        <view class="quick-item" @click="goToAiOrder">
          <text class="quick-pill quick-pill--hot">AI</text>
          <view class="line-icon icon-ai"></view>
          <text class="quick-label">AI 点餐</text>
        </view>
      </view>

      <!-- 5. 首页底部活动海报（契约：POST /activity/popupList，type: home_bottom，有活动才展示，纵向排列） -->
      <view class="home-activity-section" v-if="indexPopupList.length > 0">
        <view class="home-activity-header">
          <view class="home-activity-title-row">
            <view class="home-activity-accent"></view>
            <text class="home-activity-title">精彩活动</text>
          </view>
          <text class="home-activity-count" v-if="indexPopupList.length > 1">{{ indexPopupList.length }} 项进行中</text>
        </view>
        <view class="home-activity-list">
          <view
            class="home-activity-poster-card"
            v-for="(item, index) in indexPopupList"
            :key="index"
            @click="handleIndexPopupClick(item)"
          >
            <image
              class="home-activity-poster-img"
              :src="item.imageUrl"
              mode="widthFix"
              :lazy-load="index > 0"
            ></image>
          </view>
        </view>
      </view>
    </view>

    <global-activity-popup ref="globalActivityPopup" />
    <global-loading />
    <inline-auth-sheet
      ref="authSheet"
      @login-success="refreshMemberInfo"
      @success="refreshMemberInfo"
    />

    <!-- 加载中提示 -->
    <view class="loading-mask" v-if="isLoading">
      <view class="loading-content">
        <uni-load-more type="loading" color="#1a1a1a"></uni-load-more>
      </view>
    </view>

    <!-- 兑换成功弹窗（保留既有完整交互） -->
    <view class="redeem-modal" v-if="showRedeemModal">
      <view class="redeem-mask"></view>
      <view class="redeem-panel" @tap.stop>
        <view class="redeem-icon-section">
          <view class="redeem-confetti">
            <view class="redeem-confetti-dot c1"></view>
            <view class="redeem-confetti-dot c2"></view>
            <view class="redeem-confetti-dot c3"></view>
            <view class="redeem-confetti-dot c4"></view>
            <view class="redeem-confetti-arc a1"></view>
            <view class="redeem-confetti-arc a2"></view>
          </view>
          <view class="redeem-success-circle">
            <text class="redeem-check-mark">✓</text>
          </view>
        </view>
        <view class="redeem-main-title">领取成功</view>
        <view class="redeem-subtitle">
          <text>{{ redeemCouponInfo.coupon_name || '优惠券' }}有效期至{{ formatRedeemValidDate(redeemCouponInfo.expire_time) }}</text>
        </view>
        <view class="redeem-notice-bar">
          <text class="redeem-notice-icon">ⓘ</text>
          <text class="redeem-notice-text">{{ redeemNoticeText }}</text>
        </view>
        <view class="redeem-ok-btn" @tap="closeRedeemModal">我知道了</view>
      </view>
    </view>
  </view>
</template>

<script>
const app = getApp();
import { getBaseUrl, requestUtil } from "../../utils/requestUtil.js";
import {
  setCurrentShop,
  sortShopsForDisplay,
  getCurrentShopId,
  markShopBoundFromQr,
} from "../../utils/shopContext.js";
import { activityCarouselStorageKey } from "../../utils/activityCarouselCache.js";
import { navigateActivityTarget } from "../../utils/activityLinkNavigator.js";
import { parseTableNumberFromMergedQuery } from "../../utils/tableQrParse.js";
import { formatBalanceForDisplay } from "../../utils/formatBalance.js";
import { staticUrl } from "../../utils/staticAssetUrl.js";
import {
  activityPopupImageUrl,
  advertisingImageUrlDetail,
  avatarImageUrl,
  imgAssetUrl,
  IMAGE_Q_DETAIL,
  IMAGE_Q_LIST,
  pickActivityPopupImage,
  preloadImages,
} from "../../utils/imageUrl.js";
import {
  getValidDinersCount,
  buildHomePageDineInQuery,
} from "../../utils/dinersCache.js";

export default {
  data() {
    return {
	  adImages: null,
      /** 首页轮播缓存按门店隔离，切店后 onShow 会刷新 */
      bannerShopId: 0,
      indexPopupList: [], // 中部轮播（POST /activity/popupList type: page_activity）
      orderType: "takeaway", // 默认选择打包
      isLoading: false,
      table_number: "",
      OrderStatus: false,
      // 会员信息
      memberInfo: {
        isMember: true,
        couponCount: 0,
        balance: 0,
        points: 0,
	  },
	  heroCurrent: 0,
	  showRedeemModal: false,
	  redeemCouponInfo: {},
	  IsReview: false,
	  showForceLoginSheet: false,
    };
  },
  computed: {
    // 会员头像完整地址，避免相对路径被解析到 127.0.0.1
    memberAvatarUrl() {
      const av = this.memberInfo && this.memberInfo.avatar;
      return avatarImageUrl(av, imgAssetUrl("member-avatar.png"));
    },
    /** 兑换成功弹窗底部胶囊条文案：优先规则说明，否则用类型+折扣兜底 */
    redeemNoticeText() {
      const c = this.redeemCouponInfo || {};
      const rule = String(c.description || "").trim();
      if (rule) return rule;
      const discount = this.getCouponDiscountText(c);
      const type = this.getRedeemCouponTypeDisplay(c);
      const parts = [];
      if (type && type !== "-") parts.push(type);
      if (discount && discount !== "-") parts.push(discount);
      if (parts.length) return parts.join("，");
      return "请在有效期内使用，具体规则以门店说明为准";
    },
    memberBalanceDisplay() {
      return formatBalanceForDisplay(this.memberInfo && this.memberInfo.balance);
    },
  },
  methods: {
    staticUrl,
    /** 从扫码路径或落地页参数解析 shop_id（餐桌二维码：...?number=1&shop_id=2） */
    parseShopIdFromAny(raw) {
      if (raw === undefined || raw === null) return null;
      const s = String(raw).trim();
      if (!s) return null;
      const m = s.match(/(?:^|[?&])shop_id=(\d+)/i);
      if (m) return Number(m[1]);
      return null;
    },
    /** 从扫码路径解析桌号（与 App / 点餐页一致，支持 D02、table= 等） */
    parseTableNumberFromAny(raw) {
      return parseTableNumberFromMergedQuery(raw);
    },
    async applyShopFromQr(shopId) {
      const id = Number(shopId);
      if (!Number.isFinite(id) || id <= 0) return;
      try {
        const res = await requestUtil({
          url: "/shop/list",
          method: "get",
          showLoading: false,
        });
        if (!res || res.code !== 0 || !Array.isArray(res.list)) {
          wx.showToast({ title: "门店列表获取失败", icon: "none" });
          return;
        }
        const shops = sortShopsForDisplay(res.list);
        const hit = shops.find((s) => Number(s.id) === id);
        if (!hit) {
          wx.showToast({ title: "门店不存在或未营业", icon: "none" });
          return;
        }
        markShopBoundFromQr(hit);
        const sid = Number(getCurrentShopId()) || 0;
        if (sid !== Number(this.bannerShopId)) {
          this.bannerShopId = sid;
          this.getBanner(true);
          this.loadIndexPopupList();
        }
      } catch (e) {
        console.error("applyShopFromQr", e);
        wx.showToast({ title: "绑定门店失败", icon: "none" });
      }
    },
  // 我的优惠券
  checkExplicitLogin() {
    if (app && typeof app.isExplicitlyLoggedIn === "function") {
      return Boolean(app.isExplicitlyLoggedIn());
    }
    return Boolean(app && app.globalData && app.globalData.isLogin && app.globalData.openid && wx.getStorageSync("user_token"));
  },
  runSubmitAuth(actionFn, options = {}) {
    if (this.$refs.authSheet && typeof this.$refs.authSheet.runSubmitAuth === "function") {
      return this.$refs.authSheet.runSubmitAuth(actionFn, options);
    }
    if (typeof actionFn === "function") actionFn();
    return true;
  },
  goToCouponList() {
    wx.navigateTo({
      url: "/packageOther/coupon-list/coupon-list?from=my",
    });
  },
    onHeroSwiperChange(e) {
      const idx = e && e.detail ? Number(e.detail.current) : 0;
      this.heroCurrent = Number.isFinite(idx) ? idx : 0;
    },
    goToMemberRecharge() {
      wx.navigateTo({
        url: "/packageOther/member-recharge/member-recharge",
      });
    },
    goToCouponCenter() {
      wx.navigateTo({
        url: "/packageOther/coupon-center/coupon-center",
      });
    },
    goToInviteFriend() {
      wx.navigateTo({
        url: "/packageOther/invite-friend/invite-friend",
      });
    },
    goToAiOrder() {
      wx.navigateTo({
        url: "/packageOther/ai-order-chat/ai-order-chat",
      });
    },
	// 从服务端拉取最新用户信息，更新会员卡片（积分、优惠券）
	refreshMemberInfo() {
	  if (app.globalData.openid) {
	    return app.getUserInfo().then(() => {
	      if (app.globalData.userInfo) this.memberInfo = { ...this.memberInfo, ...app.globalData.userInfo };
	    });
	  }
	  if (app.globalData.userInfo) this.memberInfo = { ...this.memberInfo, ...app.globalData.userInfo };
	  return Promise.resolve();
	},
    // 刷新审核态：true 仅展示“排队取号”；false 展示堂食/打包
    async refreshReviewFlag(force = false) {
      try {
        if (typeof app.fetchReviewMode === "function") {
          this.IsReview = !!(await app.fetchReviewMode(!!force));
        } else {
          this.IsReview = !!(app.globalData && app.globalData.isReviewMode);
        }
      } catch (e) {
        this.IsReview = !!(app.globalData && app.globalData.isReviewMode);
      }
    },
	getUrl(image) {
	  return advertisingImageUrlDetail(image);
	},
	getAdItemImageUrl(item) {
	  if (!item) return imgAssetUrl("brand-header.jpg", IMAGE_Q_DETAIL);
	  if (item.imageUrl) return item.imageUrl;
	  const url = activityPopupImageUrl(item, IMAGE_Q_DETAIL);
	  return url || imgAssetUrl("brand-header.jpg", IMAGE_Q_DETAIL);
	},
	getCouponTypeName(type) {
	  const t = String(type || "").toLowerCase();
	  if (t === "discount") return "折扣券";
	  if (t === "full_reduction") return "满减券";
	  if (t === "direct_reduction") return "立减券";
	  return "优惠券";
	},
	// 兑换弹窗：优先用接口返回的 type_label / typeLabel
	getRedeemCouponTypeDisplay(coupon) {
	  if (!coupon) return "-";
	  const pre = String(coupon.type_label || "").trim();
	  if (pre) return pre;
	  return this.getCouponTypeName(coupon.coupon_type);
	},
	getCouponDiscountText(coupon) {
	  if (!coupon) return "-";
	  const pre = String(coupon.discount_text || "").trim();
	  if (pre) return pre;
	  const type = String(coupon.coupon_type || "").toLowerCase();
	  const value = Number(coupon.discount_value || 0);
	  const minAmount = Number(coupon.min_amount || 0);
	  if (type === "discount") {
	    return value > 0 ? `${(value / 10).toFixed(1)}折${minAmount > 0 ? `（满${minAmount}元）` : ""}` : "-";
	  }
	  if (type === "full_reduction") {
	    return minAmount > 0 ? `满${minAmount}减${value}` : `减${value}`;
	  }
	  if (type === "direct_reduction") {
	    return `立减${value}`;
	  }
	  return value > 0 ? `${value}` : "-";
	},
	normalizeRedeemCouponInfo(res = {}) {
	  const nested = (res && (res.data || res.coupon || res.coupon_info || res.result)) || {};
	  const top = res && typeof res === "object" ? res : {};
	  const info = { ...top, ...nested };
	  return {
	    coupon_name: info.coupon_name || info.couponName || info.name || "",
	    expire_time:
	      info.expire_time ||
	      info.end_time ||
	      info.valid_until ||
	      info.validUntil ||
	      "",
	    coupon_type: info.coupon_type || info.type || "",
	    type_label: info.type_label || info.typeLabel || "",
	    discount_text: info.discount_text || info.discountText || "",
	    description:
	      info.description ||
	      info.rule ||
	      info.rule_text ||
	      info.ruleText ||
	      "",
	    discount_value: info.discount_value ?? info.value ?? 0,
	    min_amount: info.min_amount ?? info.minAmount ?? 0
	  };
	},
	closeRedeemModal() {
	  this.showRedeemModal = false;
	},
	/** 有效期展示为 YYYY.MM.DD（与参考 UI 一致） */
	formatRedeemValidDate(raw) {
	  if (raw === undefined || raw === null || String(raw).trim() === "") return "-";
	  const s = String(raw).trim();
	  const m = s.match(/^(\d{4})-(\d{2})-(\d{2})/);
	  if (m) return `${m[1]}.${m[2]}.${m[3]}`;
	  const m2 = s.match(/^(\d{4})\/(\d{1,2})\/(\d{1,2})/);
	  if (m2) {
	    const y = m2[1];
	    const mo = m2[2].length === 1 ? "0" + m2[2] : m2[2];
	    const d = m2[3].length === 1 ? "0" + m2[3] : m2[3];
	    return `${y}.${mo}.${d}`;
	  }
	  return s;
	},
	// 通过兑换码领取优惠券（openapi: GET /coupon/redeem）
	redeemCouponByCode(rawCode) {
	  const redeemCode = String(rawCode || "").trim();
	  if (!redeemCode) return;
	  this.runSubmitAuth(
	    () => this._doRedeemCouponByCode(redeemCode),
	    {
	      loginTitle: "请先微信登录后兑换",
	      phoneTitle: "绑定手机号同步卡包权益",
	      skipPhoneText: "暂不绑定，直接兑换",
	    }
	  );
	},
	async _doRedeemCouponByCode(redeemCode) {
	  const openid = app.globalData.openid || wx.getStorageSync("openid") || "";
	  const userInfo = app.globalData.userInfo || wx.getStorageSync("userInfo") || {};
	  const phone = userInfo && userInfo.phone ? String(userInfo.phone).trim() : "";
	  const data = { redeem_code: redeemCode };
	  if (openid) {
	    data.openid = openid;
	  } else if (phone) {
	    data.phone = phone;
	  }
	  try {
	    const res = await requestUtil({
	      url: "/coupon/redeem",
	      data,
	      method: "get",
	      showLoading: false,
	    });
	    if (res && res.code === 0) {
		  this.redeemCouponInfo = this.normalizeRedeemCouponInfo(res);
		  this.showRedeemModal = true;
	      this.refreshMemberInfo();
	    } else {
	      wx.showToast({
	        title: (res && (res.msg || res.message)) || "兑换失败",
	        icon: "none"
	      });
	    }
	  } catch (e) {
	    wx.showToast({ title: "兑换失败，请重试", icon: "none" });
	  }
	},
	// 轮播图点击事件 - 处理跳转
	handleCarouselClick(item) {
	  this.calculateFinishTime();
	  navigateActivityTarget(item);
	},
    // 切换订单类型（堂食/打包）
    async switchOrderType(type) {
      this.orderType = type;
      if (type === 'dinein') {
        const redirected = await this.checkOrderStatus();
        if (redirected) return;
        if (!this.OrderStatus) {
          this.navigateToSelectNumberForDineIn();
        }
      } else {
        this.navigateToHomePage('打包');
      }
    },

    /** 堂食：15 分钟内已选人数则直达点餐页，否则进入选人数页 */
    navigateToSelectNumberForDineIn() {
      const cached = getValidDinersCount(app);
      const tn = this.table_number ? String(this.table_number).trim() : '';
      if (cached != null) {
        wx.reLaunch({
          url: `/pages/home-page/page?${buildHomePageDineInQuery({
            diners: cached,
            tableNumber: tn,
          })}`,
        });
        return;
      }
      wx.navigateTo({
        url: `/packageOther/select_number/select_number?number=${encodeURIComponent(tn)}`,
      });
    },

    // 跳转首页并传递订单类型（打包等）
    navigateToHomePage(type) {
      wx.reLaunch({
        url: `/pages/home-page/page?dineInOrTakeOut=${encodeURIComponent(type)}`
      });
    },
    goToQueueTicket() {
      wx.reLaunch({
        url: "/packageOther/queue-ticket/queue-ticket",
      });
    },
	goToMyOrder(){
	  wx.reLaunch({
        url: `/pages/myorder/myorder`
      });
	},
    // 检查订单状态（已登录时走 /order/table/checkin 自动登记同桌；未登录时不静默登录，避免跳过下单登录弹窗）
    async checkOrder() {
      this.isLoading = true;
      this.unsettledOrderNo = "";
      try {
        if (this.table_number) {
          const isLoggedIn = !!(app && app.globalData && app.globalData.isLogin && app.globalData.openid && wx.getStorageSync("user_token"));
          if (!isLoggedIn) {
            this.OrderStatus = false;
            return;
          }
          try {
            const checkinRes = await requestUtil({
              url: "/order/table/checkin",
              data: { table_number: this.table_number },
              method: "post"
            });
            const payload = (checkinRes && checkinRes.data) || checkinRes || {};
            if (checkinRes && checkinRes.code === 0) {
              if (payload.hasUnsettledOrder) {
                this.OrderStatus = true;
                this.unsettledOrderNo = payload.order_no ? String(payload.order_no) : "";
                return;
              }
              this.OrderStatus = false;
              return;
            }
          } catch (_) {
            // 兼容旧后端：回退到 /order/get?from_table_scan=1
          }
          const res = await requestUtil({
            url: "/order/get",
            data: { table_number: this.table_number, transac_status: "unsettled", from_table_scan: "1" },
            method: "get"
          });
          const list = res && res.goods_list;
          const menu = res && res.menu;
          this.OrderStatus = Array.isArray(list) ? list.length > 0 : !!(menu && menu.order_no);
          this.unsettledOrderNo = menu && menu.order_no ? String(menu.order_no) : "";
        } else {
          this.OrderStatus = false;
        }
      } catch (e) {
        console.error("检查订单状态失败:", e);
        this.OrderStatus = false;
      } finally {
        this.isLoading = false;
      }
    },
	async calculateFinishTime(){
		const res = await requestUtil({
		  url: "/order/calculateFinishTime",
		  data: { dineInOrTakeOut: "堂食" },
		  method: "post"
		});
		console.log(res);
	},
    /**
     * 检查订单状态；有未结账订单时跳转订单详情。
     * @returns {Promise<boolean>} 已发起跳转订单详情时为 true，调用方不应再继续导航
     */
    async checkOrderStatus() {
      if (!this.table_number || !String(this.table_number).trim()) {
        this.OrderStatus = false;
        return false;
      }
      try {
        await this.verifyTableNumber();
        await this.checkOrder();

        if (this.OrderStatus) {
          const orderNoPart = this.unsettledOrderNo
            ? `&order_no=${encodeURIComponent(this.unsettledOrderNo)}`
            : "";
          wx.reLaunch({
            url: `/packageOther/order-details/details?table_number=${encodeURIComponent(this.table_number)}${orderNoPart}`
          });
          return true;
        }
        return false;
      } catch (e) {
        console.error("检查订单失败:", e);
        wx.showToast({
          title: "检查订单失败",
          icon: "none"
        });
        return false;
      }
    },

    // 验证台号
    async verifyTableNumber() {
      try {
        const res = await requestUtil({
          url: "/order/table_verify",
          data: { number: this.table_number },
          method: "get"
        });
        return res.code === 0;
      } catch (e) {
        console.error("验证台号失败:", e);
        return false;
      }
    },
	async getBanner(force = false) {
		try {
		  const cacheKey = activityCarouselStorageKey("adImages");
		  if (!force) {
		    const cached = app.getStorageWithExpiry(cacheKey);
		    if (cached != null) {
		      this.adImages = cached;
		      this._preloadBannerImages(cached);
		      return;
		    }
		  }
		  const res = await requestUtil({
		    url: "/activity/popupList",
		    method: "post",
		    data: { type: "home_top" },
		    showLoading: false,
		  });
		  if (res.code === 0) {
		    this.adImages = res.activity;
		    app.setStorageWithExpiry(cacheKey, this.adImages);
		    this._preloadBannerImages(this.adImages);
		  } else {
		    wx.showToast({
		      title: "获取轮播图失败",
		      icon: "none",
		    });
		  }
		} catch (e) {
		  console.log(e);
		  wx.showToast({
		    title: "获取轮播图失败",
		    icon: "none",
		  });
		}
	},
	// 中部轮播（契约：POST /activity/popupList，type: page_activity，body 含 activity: ActivityPopup[]）
	_preloadBannerImages(list) {
	  const urls = (list || [])
	    .slice(0, 2)
	    .map((item) => this.getAdItemImageUrl(item))
	    .filter(Boolean);
	  preloadImages(urls, { max: 2, concurrency: 2 });
	},
	async loadIndexPopupList() {
	  try {
	    const res = await requestUtil({
	      url: "/activity/popupList",
	      method: "post",
	      data: { openid: app.globalData.openid || undefined, type: "home_bottom" },
	      showLoading: false,
	    });
	    if (res && res.code === 0 && Array.isArray(res.activity) && res.activity.length > 0) {
	      this.indexPopupList = res.activity
	        .filter((a) => pickActivityPopupImage(a))
	        .map((a) => ({
	          ...a,
	          imageUrl: activityPopupImageUrl(a, IMAGE_Q_DETAIL),
	        }))
	        .filter((a) => a.imageUrl);
	      preloadImages(
	        this.indexPopupList.slice(0, 2).map((a) => a.imageUrl),
	        { max: 2, concurrency: 2 }
	      );
	    } else {
	      this.indexPopupList = [];
	    }
	  } catch (e) {
	    console.error("获取首页底部活动海报失败:", e);
	    this.indexPopupList = [];
	  }
	},
	handleIndexPopupClick(item) {
	  navigateActivityTarget(item);
	},
    // 扫码点餐
    scanCode() {
      app.scanCode({
        onSuccess: async (res) => {
          console.log("扫码结果:", res);
          const rawResult = res.result || res.path || "";
          if (!rawResult) {
            wx.showToast({
              title: "扫码内容无效",
              icon: "none"
            });
            return;
          }
          const merged = [res.path, res.result, rawResult].filter(Boolean).join(" ");
          const sid = this.parseShopIdFromAny(merged);
          if (sid != null) await this.applyShopFromQr(sid);
          const numFromQuery = parseTableNumberFromMergedQuery(merged);
          const rawTrim = String(rawResult || "").trim();
          this.table_number =
            numFromQuery || (rawTrim && !/[?&]/.test(rawTrim) ? rawTrim : "");
          wx.setStorageSync("table_number", this.table_number);
          app.setStorageWithExpiry("table_number", this.table_number);
          this.checkOrderStatus();
        },
        onFail: (err) => {
          console.error("扫码失败:", err);
          if (err.errMsg === "scanCode:fail cancel") {
            wx.showToast({
              title: "已取消扫码",
              icon: "none"
            });
          } else {
            wx.showToast({
              title: "扫码失败，请重试",
              icon: "none"
            });
          }
        }
      });
    }
  },
  async onLoad(options) {
    this.refreshReviewFlag(true);
    console.log(options);
    if (app.globalData.userInfo) this.memberInfo = { ...this.memberInfo, ...app.globalData.userInfo };
    if (options && options.shop_id != null && String(options.shop_id).trim() !== "") {
      await this.applyShopFromQr(options.shop_id);
    }
    this.bannerShopId = Number(getCurrentShopId()) || 0;
    if (options && options.number) {
      this.table_number = options.number;

      app.setStorageWithExpiry("table_number", this.table_number);
    }
    if (options && options.redeem_code) {
      const code = decodeURIComponent(options.redeem_code);
      this.$nextTick(() => {
        this.redeemCouponByCode(code);
      });
    }
    setTimeout(() => {
      this.getBanner();
      this.loadIndexPopupList();
      if (this.table_number) {
        this.checkOrderStatus();
      }
    }, 0);
  },
  // 每次显示时拉取最新用户信息（积分、优惠券等），保证数据实时
  async onShow() {
	this.refreshReviewFlag();
	this.refreshMemberInfo();
	const sid = Number(getCurrentShopId()) || 0;
	if (sid !== Number(this.bannerShopId)) {
	  this.bannerShopId = sid;
	  this.getBanner(true);
	  this.loadIndexPopupList();
	}
  },
  onPullDownRefresh() {
	this.refreshMemberInfo().finally(() => { wx.stopPullDownRefresh(); });
  },
  mounted() {
	if (app && app.event && typeof app.event.on === 'function') {
	  this._onUnifiedCouponGranted = () => this.refreshMemberInfo();
	  app.event.on('unified:coupon_granted', this._onUnifiedCouponGranted);
	}
  },
  beforeDestroy() {
	if (app && app.event && typeof app.event.off === 'function' && this._onUnifiedCouponGranted) {
	  app.event.off('unified:coupon_granted', this._onUnifiedCouponGranted);
	}
  }
};
</script>

<style scoped>
page {
  background-color: #f6f6f6;
  min-height: 100%;
}

.home-page {
  min-height: 100vh;
  background-color: #f6f6f6;
  padding-bottom: 48rpx;
  box-sizing: border-box;
}

/* ==================== 顶部沉浸式 Hero 轮播 ==================== */
.hero-section {
  position: relative;
  width: 100%;
  height: 680rpx;
  background: linear-gradient(175deg, #1d2230 0%, #2c2627 65%, #f6f6f6 100%);
  overflow: hidden;
}

.hero-swiper {
  width: 100%;
  height: 100%;
}

.hero-slide {
  position: relative;
  width: 100%;
  height: 100%;
}

.hero-img {
  width: 100%;
  height: 100%;
  display: block;
}

.hero-scrim {
  position: absolute;
  left: 0;
  right: 0;
  top: 0;
  height: 180rpx;
  background: linear-gradient(180deg, rgba(0, 0, 0, 0.35) 0%, rgba(0, 0, 0, 0) 100%);
  pointer-events: none;
}

.hero-bottom-fade {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 120rpx;
  background: linear-gradient(180deg, rgba(246, 246, 246, 0) 0%, rgba(246, 246, 246, 0.92) 72%, #f6f6f6 100%);
  pointer-events: none;
}

.hero-overlay-footer {
  position: absolute;
  left: 28rpx;
  right: 28rpx;
  bottom: 72rpx;
  display: flex;
  align-items: center;
  justify-content: space-between;
  z-index: 4;
}

.hero-dots {
  display: flex;
  align-items: center;
  gap: 10rpx;
}

.hero-dot {
  width: 10rpx;
  height: 10rpx;
  border-radius: 999rpx;
  background: rgba(26, 26, 26, 0.25);
  transition: all 0.2s ease;
}

.hero-dot--active {
  width: 28rpx;
  background: #1a1a1a;
}

.hero-cta-pill {
  margin-left: auto;
  padding: 10rpx 24rpx;
  border-radius: 999rpx;
  background: rgba(26, 26, 26, 0.78);
  color: #ffffff;
  font-size: 22rpx;
  font-weight: 500;
}

/* ==================== 浮层卡片流 ==================== */
.home-cards {
  position: relative;
  z-index: 10;
  margin-top: -52rpx;
  padding: 0 28rpx;
  display: flex;
  flex-direction: column;
  gap: 24rpx;
  box-sizing: border-box;
}

.card {
  background: #ffffff;
  border-radius: 32rpx;
  box-shadow: 0 8rpx 32rpx rgba(0, 0, 0, 0.045);
  box-sizing: border-box;
}

/* 1. 堂食 / 打包双列大卡 */
.mode-card {
  display: flex;
  align-items: stretch;
  padding: 36rpx 20rpx 32rpx;
}

.mode-col {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  padding: 8rpx 12rpx;
  border-radius: 20rpx;
}

.mode-col:active {
  background: #f8f8f8;
}

.mode-title {
  font-size: 40rpx;
  font-weight: 700;
  color: #1a1a1a;
  letter-spacing: 6rpx;
  padding-left: 6rpx;
  line-height: 1.25;
}

.mode-desc {
  font-size: 23rpx;
  color: #8c8c8c;
  margin-top: 10rpx;
}

.mode-icon-box {
  width: 92rpx;
  height: 92rpx;
  margin-top: 24rpx;
  border-radius: 28rpx;
  background: #f7f7f7;
  display: flex;
  align-items: center;
  justify-content: center;
}

.mode-divider {
  width: 2rpx;
  background: #efefef;
  margin: 24rpx 0;
  flex-shrink: 0;
}

/* 审核态排队卡 */
.review-queue-card {
  padding: 40rpx 32rpx;
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.review-queue-left {
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}

.review-queue-title {
  font-size: 36rpx;
  font-weight: 700;
  color: #1a1a1a;
}

.review-queue-desc {
  font-size: 24rpx;
  color: #8c8c8c;
}

.review-queue-btn {
  padding: 14rpx 30rpx;
  border-radius: 999rpx;
  background: #1a1a1a;
  color: #ffffff;
  font-size: 26rpx;
  font-weight: 600;
}

/* 2. 扫码点餐主条 */
.scan-bar {
  background: #1a1a1a;
  color: #ffffff;
  border-radius: 28rpx;
  padding: 24rpx 32rpx;
  display: flex;
  align-items: center;
  justify-content: space-between;
  box-shadow: 0 10rpx 28rpx rgba(26, 26, 26, 0.14);
}

.scan-bar:active {
  opacity: 0.92;
}

.scan-bar-left {
  display: flex;
  align-items: center;
  gap: 20rpx;
}

.scan-bar-texts {
  display: flex;
  flex-direction: column;
  gap: 4rpx;
}

.scan-bar-title {
  font-size: 29rpx;
  font-weight: 700;
  color: #ffffff;
}

.scan-bar-sub {
  font-size: 22rpx;
  color: rgba(255, 255, 255, 0.68);
}

.scan-bar-go {
  padding: 8rpx 20rpx;
  border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.14);
  font-size: 24rpx;
  color: #ffffff;
  flex-shrink: 0;
}

/* 3. 会员资产卡 */
.member-card {
  padding: 30rpx 28rpx;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
}

.member-left {
  display: flex;
  align-items: center;
  gap: 18rpx;
  min-width: 0;
  flex: 1;
}

.member-avatar {
  width: 78rpx;
  height: 78rpx;
  border-radius: 50%;
  background: #f0f0f0;
  flex-shrink: 0;
}

.member-info-col {
  display: flex;
  flex-direction: column;
  gap: 6rpx;
  min-width: 0;
}

.member-name-row {
  display: flex;
  align-items: center;
  gap: 10rpx;
}

.member-name {
  font-size: 28rpx;
  font-weight: 700;
  color: #1a1a1a;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 170rpx;
}

.member-badge {
  font-size: 19rpx;
  color: #ffffff;
  background: #1a1a1a;
  padding: 3rpx 12rpx;
  border-radius: 999rpx;
  flex-shrink: 0;
}

.member-orders-link {
  font-size: 22rpx;
  color: #8c8c8c;
}

.member-stats {
  display: flex;
  align-items: center;
  gap: 24rpx;
  flex-shrink: 0;
}

.stat-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6rpx;
}

.stat-link {
  text-decoration: none;
  color: inherit;
}

.stat-link-hover {
  opacity: 0.8;
}

.stat-num {
  font-size: 32rpx;
  font-weight: 700;
  color: #1a1a1a;
  line-height: 1.15;
}

.stat-label {
  font-size: 22rpx;
  color: #8c8c8c;
}

/* 4. 快捷入口 4 宫格 */
.quick-card {
  padding: 28rpx 16rpx 26rpx;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
}

.quick-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  position: relative;
  padding-top: 28rpx;
  gap: 14rpx;
}

.quick-item:active {
  opacity: 0.75;
}

.quick-pill {
  position: absolute;
  top: 0;
  font-size: 18rpx;
  color: #666666;
  border: 1rpx solid #dcdcdc;
  background: #ffffff;
  padding: 0 12rpx;
  line-height: 26rpx;
  border-radius: 999rpx;
  white-space: nowrap;
}

.quick-pill--hot {
  border-color: #1a1a1a;
  color: #1a1a1a;
  font-weight: 600;
}

.quick-label {
  font-size: 23rpx;
  color: #262626;
  font-weight: 500;
}

/* 5. 首页底部活动海报（纵向排列，原比例完整展示） */
.home-activity-section {
  display: flex;
  flex-direction: column;
  gap: 18rpx;
  padding-bottom: 12rpx;
}

.home-activity-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 4rpx 6rpx 0;
}

.home-activity-title-row {
  display: flex;
  align-items: center;
  gap: 12rpx;
}

.home-activity-accent {
  width: 6rpx;
  height: 26rpx;
  border-radius: 999rpx;
  background: #1a1a1a;
}

.home-activity-title {
  font-size: 30rpx;
  font-weight: 700;
  color: #1a1a1a;
  letter-spacing: 0.5rpx;
}

.home-activity-count {
  font-size: 22rpx;
  color: #8c8c8c;
}

.home-activity-list {
  display: flex;
  flex-direction: column;
  gap: 20rpx;
}

.home-activity-poster-card {
  width: 100%;
  border-radius: 24rpx;
  overflow: hidden;
  background: #ffffff;
  box-shadow: 0 8rpx 28rpx rgba(0, 0, 0, 0.045);
}

.home-activity-poster-img {
  width: 100%;
  display: block;
}

/* ==================== 极简细线 SVG 图标 ==================== */
.line-icon {
  width: 44rpx;
  height: 44rpx;
  background-repeat: no-repeat;
  background-position: center;
  background-size: contain;
  flex-shrink: 0;
}

.icon-dinein {
  width: 48rpx;
  height: 48rpx;
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.7' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M3 11h18'/%3E%3Cpath d='M5 11a7 7 0 0 0 14 0'/%3E%3Cpath d='M8 20h8'/%3E%3Cpath d='M12 18v2'/%3E%3Cpath d='M9 7c0-1.5 1-2 1-3.5'/%3E%3Cpath d='M14 7c0-1.5 1-2 1-3.5'/%3E%3C/svg%3E");
}

.icon-takeaway {
  width: 48rpx;
  height: 48rpx;
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.7' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M6 8h12l1 12H5L6 8z'/%3E%3Cpath d='M9 8V6a3 3 0 0 1 6 0v2'/%3E%3Cpath d='M9.5 13h5'/%3E%3C/svg%3E");
}

.icon-scan {
  width: 42rpx;
  height: 42rpx;
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%23ffffff' stroke-width='1.8' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M4 7V5a1 1 0 0 1 1-1h2'/%3E%3Cpath d='M17 4h2a1 1 0 0 1 1 1v2'/%3E%3Cpath d='M20 17v2a1 1 0 0 1-1 1h-2'/%3E%3Cpath d='M7 20H5a1 1 0 0 1-1-1v-2'/%3E%3Cline x1='4' y1='12' x2='20' y2='12'/%3E%3C/svg%3E");
}

.icon-recharge {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M5 10c0-3 3-5 7-5s7 2 7 5v6a4 4 0 0 1-4 4H9a4 4 0 0 1-4-4v-6z'/%3E%3Cpath d='M12 9v6'/%3E%3Cpath d='M9.5 11.5h5'/%3E%3C/svg%3E");
}

.icon-coupon {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M3 9a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v2a2 2 0 0 0 0 4v2a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-2a2 2 0 0 0 0-4V9z'/%3E%3Cline x1='10' y1='7' x2='10' y2='17' stroke-dasharray='2 2'/%3E%3C/svg%3E");
}

.icon-invite {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2'/%3E%3Ccircle cx='9' cy='7' r='4'/%3E%3Cline x1='19' y1='8' x2='19' y2='14'/%3E%3Cline x1='22' y1='11' x2='16' y2='11'/%3E%3C/svg%3E");
}

.icon-ai {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M12 3l1.8 4.2L18 9l-4.2 1.8L12 15l-1.8-4.2L6 9l4.2-1.8L12 3z'/%3E%3Cpath d='M19 15l.9 2.1L22 18l-2.1.9L19 21l-.9-2.1L16 18l2.1-.9L19 15z'/%3E%3C/svg%3E");
}

/* 加载遮罩 */
.loading-mask {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background-color: rgba(255,255,255,0.8);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 999;
}

.loading-content {
  background-color: #fff;
  padding: 40rpx 60rpx;
  border-radius: 10rpx;
  box-shadow: 0 4rpx 20rpx rgba(0,0,0,0.1);
}

.redeem-modal {
  position: fixed;
  left: 0;
  right: 0;
  top: 0;
  bottom: 0;
  z-index: 1200;
  display: flex;
  align-items: center;
  justify-content: center;
}

.redeem-mask {
  position: absolute;
  left: 0;
  right: 0;
  top: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.55);
}

.redeem-panel {
  position: relative;
  width: 78%;
  max-width: 600rpx;
  background: #fff7f7;
  border-radius: 48rpx;
  padding: 48rpx 40rpx 44rpx;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  box-shadow: 0 16rpx 64rpx rgba(191, 24, 24, 0.18);
}

/* 顶部成功图标 + 轻量装饰 */
.redeem-icon-section {
  position: relative;
  width: 220rpx;
  height: 140rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 8rpx;
}

.redeem-confetti {
  position: absolute;
  left: 0;
  right: 0;
  top: 0;
  bottom: 0;
  pointer-events: none;
}

.redeem-confetti-dot {
  position: absolute;
  width: 14rpx;
  height: 14rpx;
  border-radius: 50%;
}

.redeem-confetti-dot.c1 {
  top: 18%;
  left: 8%;
  background: #ff8d8d;
}

.redeem-confetti-dot.c2 {
  top: 28%;
  right: 6%;
  background: #ffd1d1;
}

.redeem-confetti-dot.c3 {
  bottom: 22%;
  left: 18%;
  background: #d92b2b;
  width: 10rpx;
  height: 10rpx;
}

.redeem-confetti-dot.c4 {
  bottom: 30%;
  right: 14%;
  background: #ff6b6b;
  width: 12rpx;
  height: 12rpx;
}

.redeem-confetti-arc {
  position: absolute;
  width: 24rpx;
  height: 24rpx;
  border: 4rpx solid transparent;
  border-top-color: #ff8d8d;
  border-right-color: #ff8d8d;
  border-radius: 50%;
  opacity: 0.85;
}

.redeem-confetti-arc.a1 {
  top: 8%;
  right: 22%;
  transform: rotate(-30deg);
}

.redeem-confetti-arc.a2 {
  bottom: 12%;
  right: 8%;
  transform: rotate(120deg);
  border-top-color: #ffd1d1;
  border-right-color: #ffd1d1;
}

.redeem-success-circle {
  width: 100rpx;
  height: 100rpx;
  border-radius: 50%;
  background: linear-gradient(135deg, #ff5a5a, #d8001f);
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 8rpx 24rpx rgba(216, 0, 31, 0.35);
}

.redeem-check-mark {
  color: #fff2c7;
  font-size: 56rpx;
  font-weight: 700;
  line-height: 1;
  margin-top: -4rpx;
}

.redeem-main-title {
  font-size: 40rpx;
  font-weight: 700;
  color: #c1121f;
  margin-top: 12rpx;
  margin-bottom: 16rpx;
  letter-spacing: 1rpx;
}

.redeem-subtitle {
  width: 100%;
  padding: 0 8rpx;
  box-sizing: border-box;
}

.redeem-subtitle text {
  font-size: 28rpx;
  color: #9b4b4b;
  line-height: 1.5;
}

/* 规则 / 说明胶囊条 */
.redeem-notice-bar {
  width: 100%;
  box-sizing: border-box;
  margin-top: 32rpx;
  padding: 22rpx 28rpx;
  background: #ffe7e7;
  border: 1rpx solid #ffd3d3;
  border-radius: 999rpx;
  display: flex;
  flex-direction: row;
  align-items: flex-start;
}

.redeem-notice-icon {
  color: #d43838;
  font-size: 28rpx;
  line-height: 1.4;
  margin-right: 12rpx;
  flex-shrink: 0;
}

.redeem-notice-text {
  flex: 1;
  text-align: left;
  font-size: 24rpx;
  color: #c93a3a;
  line-height: 1.5;
}

.redeem-ok-btn {
  margin-top: 40rpx;
  width: 100%;
  height: 88rpx;
  line-height: 88rpx;
  text-align: center;
  border-radius: 999rpx;
  color: #ffffff;
  font-size: 30rpx;
  font-weight: 600;
  background: linear-gradient(135deg, #ff4b4b, #d7001f);
}
</style>
