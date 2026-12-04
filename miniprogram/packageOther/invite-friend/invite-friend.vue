<template>
  <view class="invite-page">
    <!-- 1. 顶部头图区：有 invite_top 轮播图时展示轮播，无图时自动展示炭黑+品牌红权益头图 -->
    <view class="hero-swiper-wrap" v-if="bannerList.length > 0">
      <swiper
        class="hero-swiper"
        autoplay
        circular
        :indicator-dots="bannerList.length > 1"
        indicator-color="rgba(255,255,255,0.45)"
        indicator-active-color="#ffffff"
        interval="3800"
      >
        <swiper-item v-for="(banner, index) in bannerList" :key="index">
          <view class="hero-swiper-item" @tap="handleBannerClick(banner)">
            <image
              :src="banner.imageUrl"
              mode="aspectFill"
              class="hero-swiper-img"
              :lazy-load="index > 0"
            ></image>
          </view>
        </swiper-item>
      </swiper>
    </view>

    <view class="hero-brand" v-else>
      <view class="hero-glow"></view>
      <view class="hero-brand-inner">
        <view class="hero-badge">
          <view class="hero-dot"></view>
          <text class="hero-badge-text">老肥油边王 · 好友专享</text>
        </view>
        <text class="hero-title">邀好友吃烧烤，双方享福利</text>
        <text class="hero-sub">好友注册绑手机即领券，首单再赚现金返现</text>
        <view class="hero-perks">
          <text class="perk-pill">双方各得 9 折券</text>
          <text class="perk-pill">首单 5% 余额返现</text>
        </view>
      </view>
    </view>

    <!-- 主内容卡片流 -->
    <view class="cards-wrap" :class="{ 'cards-wrap--overlap': bannerList.length === 0 }">
      <!-- 2. 核心邀请主卡：头像权益 + 3 步流程 + 直达转发/海报/朋友圈 + 专属邀请码 -->
      <view class="card">
        <view class="inviter-row">
          <image class="user-avatar" :src="userAvatarUrl" mode="aspectFill"></image>
          <view class="inviter-meta">
            <text class="inviter-title">邀请好友品尝</text>
            <text class="inviter-sub">注册即可双方得 9 折优惠券</text>
          </view>
          <view class="benefit-tag">返现 5%</view>
        </view>

        <view class="steps-row">
          <view class="step-item">
            <view class="step-num">1</view>
            <text class="step-label">分享链接或海报</text>
          </view>
          <text class="step-arrow">›</text>
          <view class="step-item">
            <view class="step-num">2</view>
            <text class="step-label">好友注册绑手机</text>
          </view>
          <text class="step-arrow">›</text>
          <view class="step-item">
            <view class="step-num">3</view>
            <text class="step-label">双方领券首单返现</text>
          </view>
        </view>

        <!-- 主按钮：已登录且有邀请码直接转发；未登录点击触发两步授权并生成邀请码 -->
        <button v-if="inviteCode" class="primary-share-btn" open-type="share">
          <text class="primary-share-text">立即发给微信好友</text>
        </button>
        <button v-else class="primary-share-btn" @tap="onShareBtnNeedAuth">
          <text class="primary-share-text">立即发给微信好友</text>
        </button>

        <!-- 次按钮组：生成海报 + 转发朋友圈 -->
        <view class="secondary-btns">
          <button class="sec-btn" @tap="generateInvitePoster">
            <image
              :src="staticUrl('images/poster-ico.png')"
              mode="aspectFit"
              class="sec-btn-ico"
            ></image>
            <text class="sec-btn-text">生成邀请海报</text>
          </button>
          <button class="sec-btn" @tap="guideShareTimeline">
            <image
              :src="staticUrl('images/wechat-ico.png')"
              mode="aspectFit"
              class="sec-btn-ico"
            ></image>
            <text class="sec-btn-text">转发朋友圈</text>
          </button>
        </view>

        <!-- 专属邀请码条 -->
        <view class="code-bar">
          <view class="code-left">
            <text class="code-label">专属邀请码</text>
            <text class="code-val">{{ inviteCode || (isLoading ? '加载中...' : '点击右侧生成') }}</text>
          </view>
          <view class="copy-pill" @tap="copyInviteCode">{{ inviteCode ? '复制' : '生成' }}</view>
        </view>
      </view>

      <!-- 3. 邀请记录 / 奖励记录分段胶囊卡 -->
      <view class="card">
        <view class="seg-tabs">
          <view
            class="seg-tab"
            :class="{ 'seg-tab--active': activeTab === 'invite' }"
            @tap="switchTab('invite')"
          >
            <text>邀请记录</text>
          </view>
          <view
            class="seg-tab"
            :class="{ 'seg-tab--active': activeTab === 'reward' }"
            @tap="switchTab('reward')"
          >
            <text>奖励记录</text>
          </view>
        </view>

        <!-- 邀请记录列表 -->
        <view v-if="activeTab === 'invite'">
          <view class="record-list" v-if="inviteRecords.length > 0">
            <view
              class="rec-item"
              v-for="(item, index) in inviteRecordsPreview"
              :key="index"
            >
              <view class="rec-left">
                <image
                  class="rec-avatar"
                  :src="getRecordAvatar(item.avatar)"
                  mode="aspectFill"
                ></image>
                <view class="rec-info">
                  <text class="rec-name">{{ getShowName(item) }}</text>
                  <text class="rec-time">{{ formatTime(item.create_time) }}</text>
                  <text
                    v-if="inviteCashbackBrief(item)"
                    class="rec-brief"
                    :class="{ 'rec-brief--pending': getFirstOrderRewardYuan(item) <= 0 }"
                  >
                    {{ inviteCashbackBrief(item) }}
                  </text>
                </view>
              </view>
              <view
                class="status-pill"
                :class="item.status === 1 ? 'status-pill--ok' : 'status-pill--wait'"
              >
                {{ item.status === 1 ? '邀请成功' : '邀请中' }}
              </view>
            </view>
          </view>

          <view class="empty-record" v-else>
            <image
              :src="staticUrl('images/empty-invite.png')"
              mode="widthFix"
              class="empty-img"
            ></image>
            <text class="empty-record-text">
              {{ provenInvitesOnly ? '暂无可确认归属当前微信的邀请记录' : '暂无邀请记录，快去邀请好友吧' }}
            </text>
          </view>

          <view class="record-load-footer" v-if="inviteRecords.length > 0">
            <text v-if="inviteListLoading">加载中…</text>
            <text v-else-if="inviteRecords.length > recordPreviewLimit || inviteHasMore">
              仅展示最近 {{ recordPreviewLimit }} 条，完整记录请点下方查看
            </text>
            <text v-else>已展示全部邀请记录</text>
          </view>
        </view>

        <!-- 奖励记录列表 -->
        <view v-if="activeTab === 'reward'">
          <view class="record-list" v-if="rewardRecords.length > 0">
            <view
              class="rec-item"
              v-for="(item, index) in rewardRecordsPreview"
              :key="index"
            >
              <view class="rec-left rec-left--reward">
                <view class="rec-info">
                  <text class="rec-name">{{ getRewardRecordTitle(item) }}</text>
                  <text class="rec-time">
                    好友 {{ getRewardShowName(item) }} · {{ formatTime(item.reward_time || item.createTime) }}
                  </text>
                </view>
              </view>
              <view class="reward-right">
                <text class="reward-amt" v-if="getRewardAmountDisplay(item)">
                  {{ getRewardAmountDisplay(item) }}
                </text>
                <text class="reward-amt reward-amt--discount" v-else-if="getRewardDiscountText(item)">
                  {{ getRewardDiscountText(item) }}
                </text>
                <text
                  class="reward-sub"
                  v-if="getRewardAmountDisplay(item) && getRewardDiscountText(item)"
                >
                  {{ getRewardDiscountText(item) }}
                </text>
              </view>
            </view>
          </view>

          <view class="empty-record" v-else>
            <image
              :src="staticUrl('images/empty_reward.png')"
              mode="widthFix"
              class="empty-img"
            ></image>
            <text class="empty-record-text">
              {{ provenRewardsOnly ? '暂无可确认归属当前微信的奖励记录' : '暂无奖励记录' }}
            </text>
          </view>

          <view class="record-load-footer" v-if="rewardRecords.length > 0">
            <text v-if="rewardRecords.length > recordPreviewLimit">
              仅展示最近 {{ recordPreviewLimit }} 条，完整记录请点下方查看
            </text>
            <text v-else>已展示全部奖励记录</text>
          </view>
        </view>

        <!-- 查看全部记录入口 -->
        <view class="detail-entry-bar" v-if="showRecordsDetailEntry" @tap="goInviteRecordsDetail">
          <text class="detail-entry-text">查看全部邀请记录与奖励发放</text>
          <text class="detail-entry-arrow">›</text>
        </view>
      </view>

      <!-- 4. 活动详细规则说明（可展开/收起，保留完整 5 节条款） -->
      <view class="card rule-card">
        <view class="rule-header" @tap="toggleRulesExpanded">
          <view class="rule-title-row">
            <view class="rule-accent"></view>
            <text class="rule-title">活动详细规则说明</text>
          </view>
          <text class="rule-toggle">{{ rulesExpanded ? '收起 ∧' : '展开 ∨' }}</text>
        </view>

        <view class="rule-body" v-if="rulesExpanded">
          <view class="rule-section">
            <text class="rule-h2">一、参与对象</text>
            <text class="rule-p">本小程序注册用户，手机号完成验证即可参与。</text>
          </view>

          <view class="rule-section">
            <text class="rule-h2">二、参与方式</text>
            <text class="rule-p">用户进入小程序活动页面，点击发起邀请，生成专属邀请链接和邀请海报。</text>
            <text class="rule-p">分享给微信好友，好友通过您的邀请链接首次进入小程序并完成指定操作（注册 > 登录 > 绑定手机号），视为注册成功。</text>
            <text class="rule-p">达到活动要求后，系统自动发放9折优惠券至双方的账户。</text>
          </view>

          <view class="rule-section">
            <text class="rule-h2">三、优惠券说明</text>
            <text class="rule-p">优惠券使用条件：</text>
            <text class="rule-p rule-indent">· 仅限烧烤类商品使用；</text>
            <text class="rule-p rule-indent">· 柠檬茶、炖汤、酒水不参与折扣；</text>
            <text class="rule-p rule-indent">· 单笔消费满 50 元可用。</text>
            <text class="rule-p">优惠券不可兑换现金、不找零、不可转赠、仅限本人使用。</text>
            <text class="rule-p">优惠券有效期以到账后显示的使用期限为准，过期自动作废。</text>
            <text class="rule-p">使用账户余额支付订单时，不支持同时使用优惠券。</text>
          </view>

          <view class="rule-section">
            <text class="rule-h2">四、活动规则</text>
            <text class="rule-p">邀请成功双方都可获得一张9折优惠券。</text>
            <text class="rule-p">被邀请人完成首单消费后，其首单消费金额的 5% 将以现金余额形式返现至邀请人账户（返现基数与到账规则以系统结算为准）。</text>
            <text class="rule-p">邀请的好友需为未使用过本小程序的新用户，老用户助力、重复助力、刷号助力均视为无效。</text>
            <text class="rule-p">严禁使用任何外挂、脚本、刷量工具等违规手段参与活动，一经发现，平台有权取消活动资格、收回优惠券，并保留封禁账号的权利。</text>
            <text class="rule-p">若用户出现违规操作、虚假助力、恶意套现等行为，导致交易退款 / 取消，优惠券不予退还。</text>
          </view>

          <view class="rule-section">
            <text class="rule-h2">五、其他说明</text>
            <text class="rule-p">活动期间如遇系统维护、网络异常等不可抗力情况，平台可暂停、调整或提前终止活动，不另行单独通知。</text>
            <text class="rule-p">本平台在法律允许范围内保留对活动规则的解释权。</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 5. 专属海报弹窗（契约：GET /invite/poster?code=） -->
    <view class="poster-modal" v-if="showPosterModal" @touchmove.stop.prevent>
      <view class="poster-mask" @tap="closePosterModal"></view>
      <view class="poster-window" @tap.stop>
        <view class="poster-close" @tap="closePosterModal">
          <text class="poster-close-icon">×</text>
        </view>
        <view class="poster-title">专属邀请海报</view>
        <scroll-view scroll-y class="poster-image-wrap">
          <image class="poster-image" :src="currentPosterUrl" mode="widthFix"></image>
        </scroll-view>
        <view class="poster-actions">
          <view class="poster-btn poster-btn-save" @tap.stop="savePosterToLocal">保存到相册</view>
          <button
            class="poster-btn poster-btn-share"
            open-type="share"
            @tap="closePosterModal"
          >
            转发给朋友
          </button>
        </view>
        <view class="poster-tip">发朋友圈请先「保存到相册」，再在微信朋友圈从相册选图发布</view>
      </view>
    </view>
    <inline-auth-sheet
      ref="authSheet"
      @login-success="onForceLoginSuccess"
      @success="onForceLoginSuccess"
    />
  </view>
</template>

<script>
import { getBaseUrl, requestUtil } from "../../utils/requestUtil.js";
import { staticUrl } from "../../utils/staticAssetUrl.js";
import {
  activityPopupImageUrl,
  pickActivityPopupImage,
} from "../../utils/imageUrl.js";
import { navigateActivityTarget } from "../../utils/activityLinkNavigator.js";

const app = getApp();

export default {
  computed: {
    userAvatarUrl() {
      const u = this.userInfo || (app && app.globalData && app.globalData.userInfo);
      if (!u || !u.avatar) return staticUrl("images/default-avatar.png");
      const av = String(u.avatar).trim();
      if (!av) return staticUrl("images/default-avatar.png");
      if (av.startsWith("http://") || av.startsWith("https://")) return av;
      return getBaseUrl() + (av.startsWith("/") ? "" : "/") + av;
    },
    /** 首页仅展示最近几条，完整列表见「邀请记录与奖励」页 */
    inviteRecordsPreview() {
      const n = this.recordPreviewLimit || 5;
      return (this.inviteRecords || []).slice(0, n);
    },
    rewardRecordsPreview() {
      const n = this.recordPreviewLimit || 5;
      return (this.rewardRecords || []).slice(0, n);
    },
    showRecordsDetailEntry() {
      if (this.inviteHasMore) return true;
      if ((this.inviteRecords || []).length > 0) return true;
      if ((this.rewardRecords || []).length > 0) return true;
      return false;
    },
  },

  data() {
    return {
      baseUrl: getBaseUrl(),
      inviteCode: "", // 专属邀请码
      provenInvitesOnly: false,
      provenRewardsOnly: false,
      inviteRecords: [], // 邀请记录（分页累积）
      inviteNextPage: 1,
      invitePageSize: 5,
      /** 首页「邀请记录 / 奖励记录」各最多展示条数，其余在详情页查看 */
      recordPreviewLimit: 5,
      inviteHasMore: true,
      inviteListLoading: false,
      /** 服务端一次返回全量列表时的本地分页缓存 */
      inviteLegacyFull: null,
      rewardRecords: [], // 奖励记录
      userInfo: null,
      rewardAmount: 5, // 邀请奖励金额
      isLoading: false,
      bannerList: [],
      activeTab: "invite",
      rulesExpanded: true,
      showPosterModal: false,
      currentPosterUrl: "", // 当前展示的海报地址（Base64 或 URL，契约来自 /invite/poster）
      _initialLoadDone: false, // 防止 onLoad 被多次触发导致接口连续请求两次
      showForceLoginSheet: false,
    };
  },

  onLoad() {
    if (this._initialLoadDone) return;
    this._initialLoadDone = true;
    this.loadBanners();

    if (this.checkExplicitLogin()) {
      this._initInviteUserAssets();
    } else {
      this.inviteHasMore = false;
    }
  },

  onShow() {
    if (!this.checkExplicitLogin()) {
      return;
    }
    if (!this.inviteCode && !this.isLoading) {
      this._initInviteUserAssets();
      return;
    }
    if (this.activeTab === "reward" && this.rewardRecords.length === 0) {
      this.getRewardRecords();
    }
  },

  methods: {
    staticUrl,
    checkExplicitLogin() {
      if (app && typeof app.isExplicitlyLoggedIn === "function") {
        return Boolean(app.isExplicitlyLoggedIn());
      }
      return Boolean(app && app.globalData && app.globalData.isLogin && app.globalData.openid);
    },
    runInviteSubmitAuth(actionFn) {
      if (this.$refs.authSheet && typeof this.$refs.authSheet.runSubmitAuth === "function") {
        return this.$refs.authSheet.runSubmitAuth(
          async () => {
            if (!this.inviteCode) {
              await this._initInviteUserAssets();
            }
            if (typeof actionFn === "function") actionFn();
          },
          {
            loginTitle: "请先微信登录参与邀请",
            phoneTitle: "绑定手机号生成专属邀请码",
            phoneDesc: "根据活动规则，完成手机号验证即可生成专属邀请码与海报，好友首单双方领9折券并享5%现金返现。",
            allowSkipPhone: false,
          }
        );
      }
      if (typeof actionFn === "function") actionFn();
      return true;
    },
    async _initInviteUserAssets() {
      wx.showShareMenu({
        withShareTicket: true,
        menus: ["shareAppMessage", "shareTimeline"],
      });
      this.getUserInfo();
      await this.getInviteCode();
      this.getInviteRecords(true);
    },
    onForceLoginSuccess() {
      this.showForceLoginSheet = false;
      this._initInviteUserAssets();
    },
    onShareBtnNeedAuth() {
      this.runInviteSubmitAuth(() => {
        if (this.inviteCode) {
          wx.showToast({ title: "专属邀请码已就绪，请再次点击转发好友", icon: "none", duration: 2200 });
        }
      });
    },
    toggleRulesExpanded() {
      this.rulesExpanded = !this.rulesExpanded;
    },
    handleBannerClick(item) {
      navigateActivityTarget(item);
    },
    goBack() {
      wx.navigateBack();
    },
    goInviteRecordsDetail() {
      wx.navigateTo({
        url: "/packageOther/invite-friend/invite-records-detail",
      });
    },
    /** 首单余额返现整数元（与 openapi / t_invite_record.first_order_reward_amount 一致） */
    getFirstOrderRewardYuan(item) {
      if (!item) return 0;
      const v =
        item.first_order_reward_amount != null
          ? item.first_order_reward_amount
          : item.firstOrderRewardAmount;
      const n = Number(v);
      if (!Number.isFinite(n) || n <= 0) return 0;
      return Math.round(n);
    },
    inviteCashbackBrief(item) {
      const y = this.getFirstOrderRewardYuan(item);
      const t = item.first_order_reward_time || item.firstOrderRewardTime;
      if (y > 0 && t) return `首单已返现 ${y} 元`;
      if (item.status === 1 && y <= 0) return "待好友首单余额返现";
      return "";
    },
    getRewardRecordTitle(item) {
      const rt = String(item.reward_type || item.rewardType || "").toLowerCase();
      if (rt === "point" || rt === "points") return "积分奖励";
      if (rt === "balance" || rt === "first_order" || rt === "first_order_balance") {
        return "首单余额返现";
      }
      if (item.coupon_name) return item.coupon_name;
      return item.desc || "邀请好友注册奖励";
    },
    getRewardAmountDisplay(item) {
      const rt = String(item.reward_type || item.rewardType || "").toLowerCase();
      const fo = this.getFirstOrderRewardYuan(item);
      if (
        fo > 0 &&
        (rt === "balance" ||
          rt === "first_order" ||
          rt === "first_order_balance" ||
          (!item.coupon_name && fo))
      ) {
        return "+" + fo + "元";
      }
      if (item.amount != null && item.amount !== "") return "+" + item.amount + "元";
      if ((rt === "point" || rt === "points") && item.reward_id != null) {
        return "+" + item.reward_id + "分";
      }
      return "";
    },
    switchTab(tab) {
      if (this.activeTab === tab) return;
      this.activeTab = tab;
      if (!this.checkExplicitLogin()) return;
      if (tab === "reward") this.getRewardRecords();
      if (tab === "invite") this.getInviteRecords(true);
    },
    getRecordAvatar(avatar) {
      if (!avatar) return staticUrl("images/default-avatar.png");
      if (avatar.startsWith("http://") || avatar.startsWith("https://")) return avatar;
      return getBaseUrl() + (avatar.startsWith("/") ? "" : "/") + avatar;
    },
    // 时间格式化（iOS 兼容：后端可能返回 yyyy-MM-dd HH:mm:ss，需归一化）
    formatTime(time) {
      if (!time) return "未知时间";
      let date;
      if (typeof time === "string" && time.indexOf(" ") !== -1) {
        date = new Date(time.replace(" ", "T"));
      } else {
        date = new Date(time);
      }
      if (isNaN(date.getTime())) return String(time);
      const year = date.getFullYear();
      const month = String(date.getMonth() + 1).padStart(2, "0");
      const day = String(date.getDate()).padStart(2, "0");
      return `${year}-${month}-${day}`;
    },
    getShowName(item) {
      if (!item) return "未知好友";
      const name = item.name != null ? String(item.name).trim() : "";
      if (name && name !== "未知好友") return name;
      const phone = item.phone != null ? String(item.phone).trim() : "";
      if (phone) return this.desensitizeMobile(phone);
      return "未知好友";
    },
    desensitizeMobile(mobile) {
      if (!mobile || mobile.length !== 11) {
        return mobile;
      }
      return mobile.replace(/(\d{3})\d{4}(\d{4})/, "$1****$2");
    },
    // 奖励记录折扣展示（与 db_diancan.sql t_coupon 一致）
    getRewardDiscountText(item) {
      const type = (item.coupon_type || "").toLowerCase();
      const v = item.discount_value;
      const minAmt = item.min_amount;
      const num = v != null && v !== "" ? Number(v) : NaN;
      const minNum = minAmt != null && minAmt !== "" ? Number(minAmt) : NaN;

      if (type === "direct_reduction") {
        if (isNaN(num)) return "";
        return "减" + num + "元";
      }
      if (type === "full_reduction") {
        if (isNaN(num)) return "";
        if (!isNaN(minNum) && minNum > 0) return "满" + minNum + "元减" + num + "元";
        return "减" + num + "元";
      }
      if (type === "discount") {
        if (isNaN(num)) return "";
        if (num > 0 && num <= 1) return num * 10 + "折";
        if (num >= 1 && num <= 10) return num + "折";
        if (num > 10 && num <= 100) return num / 10 + "折";
        return num + "折";
      }
      if (!isNaN(num)) {
        if (num > 0 && num <= 1) return num * 10 + "折";
        if (num >= 1 && num <= 10) return num + "折";
        if (num > 10 && num <= 100) return num / 10 + "折";
        if (num > 100) return "减" + num + "元";
      }
      return "";
    },
    getRewardShowName(item) {
      if (!item) return "未知用户";
      const name = item.name != null ? String(item.name).trim() : "";
      if (name && name !== "未知用户") return name;
      const phone = item.phone != null ? String(item.phone).trim() : "";
      if (phone) return this.desensitizeMobile(phone);
      return "未知用户";
    },
    async getUserInfo() {
      try {
        await app.getUserInfo();
        if (app && app.globalData && app.globalData.userInfo) {
          this.userInfo = app.globalData.userInfo;
        }
      } catch (e) {
        /* ignore */
      }
    },
    // 获取用户专属邀请码（契约：POST /invite/getCode，body { openid }）
    async getInviteCode() {
      this.isLoading = true;
      try {
        const res = await requestUtil({
          url: "/invite/getCode",
          data: { openid: app.globalData.openid },
          method: "post",
          showErrorMsg: false,
        });
        if (res.code === 0) {
          this.inviteCode =
            (res.invite_code != null ? res.invite_code : res.data && res.data.invite_code) || "";
          if (!this.inviteCode && res.msg) {
            wx.showToast({ title: res.msg, icon: "none" });
          }
        } else {
          this.inviteCode = "";
          if (res.msg) wx.showToast({ title: res.msg, icon: "none" });
        }
      } catch (e) {
        console.error("获取邀请码失败:", e);
        wx.showToast({ title: "网络异常，请重试", icon: "none" });
      } finally {
        this.isLoading = false;
      }
    },
    copyInviteCode() {
      if (!this.checkExplicitLogin() || !this.inviteCode) {
        this.runInviteSubmitAuth(() => {
          if (this.inviteCode) {
            wx.setClipboardData({
              data: this.inviteCode,
              success: () => wx.showToast({ title: "邀请码已复制", icon: "success" }),
            });
          }
        });
        return;
      }
      wx.setClipboardData({
        data: this.inviteCode,
        success: () => {
          wx.showToast({
            title: "邀请码已复制",
            icon: "success",
          });
        },
      });
    },
    async getInviteRecords(reset = false) {
      if (this.inviteListLoading) return;
      if (!reset && !this.inviteHasMore) return;

      if (reset) {
        this.inviteNextPage = 1;
        this.inviteRecords = [];
        this.inviteLegacyFull = null;
        this.inviteHasMore = true;
      }

      if (this.inviteLegacyFull && !reset) {
        this._appendInviteLegacyPage();
        return;
      }

      this.inviteListLoading = true;
      try {
        const page = this.inviteNextPage;
        const res = await requestUtil({
          url: "/invite/getRecords",
          data: {
            openid: app.globalData.openid,
            page,
            pageSize: this.invitePageSize,
          },
          method: "post",
          showErrorMsg: false,
        });
        this.provenInvitesOnly =
          res.code === 0 && res.coverage && res.coverage.state === "PROVEN_ONLY";
        if (res.code !== 0) {
          if (reset) this.inviteRecords = [];
          return;
        }

        let list = [];
        let total;
        let hasMoreFlag;

        const raw = res.data != null ? res.data : res.list != null ? res.list : res.records;
        if (Array.isArray(raw)) {
          list = raw;
        } else if (raw && typeof raw === "object") {
          const inner = raw.records || raw.list || raw.data;
          list = Array.isArray(inner) ? inner : [];
          if (raw.total != null) total = Number(raw.total);
          if (raw.hasMore != null) hasMoreFlag = !!raw.hasMore;
        }

        if (res.total != null && total === undefined) total = Number(res.total);
        if (res.hasMore != null && hasMoreFlag === undefined) hasMoreFlag = !!res.hasMore;

        if (page > 1 && list.length === 0) {
          this.inviteHasMore = false;
          return;
        }

        const legacyFullDump =
          page === 1 &&
          list.length > this.invitePageSize &&
          total === undefined &&
          hasMoreFlag === undefined;

        if (legacyFullDump) {
          this.inviteLegacyFull = list;
          this.inviteRecords = list.slice(0, this.invitePageSize);
          this.inviteHasMore = list.length > this.inviteRecords.length;
          this.inviteNextPage = 2;
          return;
        }

        if (page === 1) {
          this.inviteRecords = list;
        } else {
          this.inviteRecords = [...this.inviteRecords, ...list];
        }

        if (hasMoreFlag === false) {
          this.inviteHasMore = false;
        } else if (total != null && Number.isFinite(total) && total >= 0) {
          this.inviteHasMore = this.inviteRecords.length < total;
        } else {
          this.inviteHasMore = list.length >= this.invitePageSize;
        }

        if (this.inviteHasMore) {
          this.inviteNextPage = page + 1;
        }
      } catch (e) {
        console.error("获取邀请记录失败:", e);
      } finally {
        this.inviteListLoading = false;
      }
    },
    _appendInviteLegacyPage() {
      if (!this.inviteLegacyFull || !this.inviteHasMore) return;
      const full = this.inviteLegacyFull;
      const size = this.invitePageSize;
      const start = this.inviteRecords.length;
      const chunk = full.slice(start, start + size);
      if (chunk.length === 0) {
        this.inviteHasMore = false;
        return;
      }
      this.inviteRecords = [...this.inviteRecords, ...chunk];
      this.inviteHasMore = start + chunk.length < full.length;
    },
    // 轮播图（契约：POST /activity/popupList，type: invite_top）
    async loadBanners() {
      try {
        const res = await requestUtil({
          url: "/activity/popupList",
          method: "post",
          data: { type: "invite_top" },
          showLoading: false,
        });
        if (res && res.code === 0 && Array.isArray(res.activity) && res.activity.length > 0) {
          this.bannerList = res.activity
            .filter((item) => pickActivityPopupImage(item))
            .map((item) => ({
              ...item,
              imageUrl: activityPopupImageUrl(item, 750),
            }))
            .filter((row) => row.imageUrl);
        } else {
          this.bannerList = [];
        }
      } catch (e) {
        console.error("获取轮播图失败:", e);
        this.bannerList = [];
      }
    },
    async getRewardRecords() {
      try {
        const res = await requestUtil({
          url: "/invite/getReward",
          data: { openid: app.globalData.openid },
          method: "post",
          showLoading: false,
        });
        this.provenRewardsOnly =
          res && res.code === 0 && res.coverage && res.coverage.state === "PROVEN_ONLY";
        if (res && res.code === 0) {
          const raw =
            (res.data &&
              (Array.isArray(res.data) ? res.data : res.data.records || res.data.list)) ||
            res.records ||
            [];
          this.rewardRecords = Array.isArray(raw) ? raw : [];
        } else {
          this.rewardRecords = [];
        }
      } catch (e) {
        this.rewardRecords = [];
      }
    },
    // 生成分享海报（契约：GET /invite/poster?code=xxx）
    generateInvitePoster() {
      this.runInviteSubmitAuth(() => {
        this._doGenerateInvitePoster();
      });
    },
    async _doGenerateInvitePoster() {
      if (!this.inviteCode || !this.inviteCode.trim()) {
        wx.showToast({ title: "邀请码不能为空", icon: "none" });
        return;
      }
      wx.showLoading({ title: "生成海报中...", mask: true });
      try {
        const code = encodeURIComponent(this.inviteCode.trim());
        const res = await requestUtil({
          url: `/invite/poster?code=${code}`,
          method: "get",
        });
        let posterUrl =
          res && (res.posterUrl != null ? res.posterUrl : res.data && res.data.posterUrl);
        if (!posterUrl || typeof posterUrl !== "string") {
          wx.showToast({ title: (res && res.msg) || "海报生成失败", icon: "none" });
          return;
        }
        if (!posterUrl.startsWith("data:") && !posterUrl.startsWith("http")) {
          posterUrl = "data:image/jpeg;base64," + posterUrl.trim();
        }
        this.currentPosterUrl = posterUrl;
        this.showPosterModal = true;
      } catch (e) {
        console.error("生成海报失败:", e);
        wx.showToast({ title: "海报生成失败，请重试", icon: "none" });
      } finally {
        wx.hideLoading();
      }
    },
    closePosterModal() {
      this.showPosterModal = false;
    },
    async savePosterToLocal() {
      const url = this.currentPosterUrl;
      if (!url || !String(url).trim()) {
        wx.showToast({ title: "海报未加载完成，请关闭后重新生成", icon: "none" });
        return;
      }
      wx.showLoading({ title: "保存中...", mask: true });
      let filePath = "";
      try {
        if (url.startsWith("data:")) {
          const base64 = url.replace(/^data:image\/\w+;base64,/, "");
          const dir =
            typeof wx !== "undefined" && wx.env && wx.env.USER_DATA_PATH
              ? wx.env.USER_DATA_PATH
              : "";
          const sep = dir && !dir.endsWith("/") ? "/" : "";
          filePath = `${dir}${sep}invite_poster_${Date.now()}.jpg`;
          const fs = wx.getFileSystemManager();
          await new Promise((resolve, reject) => {
            fs.writeFile({
              filePath,
              data: base64,
              encoding: "base64",
              success: resolve,
              fail: reject,
            });
          });
        } else if (url.startsWith("http")) {
          const res = await new Promise((resolve, reject) => {
            wx.downloadFile({ url, success: resolve, fail: reject });
          });
          if (res.statusCode !== 200) throw new Error("下载失败");
          filePath = res.tempFilePath;
        } else {
          filePath = url;
        }
        await new Promise((resolve, reject) => {
          wx.saveImageToPhotosAlbum({
            filePath,
            success: () => {
              wx.showToast({ title: "已保存到相册", icon: "success" });
              resolve();
            },
            fail: (err) => {
              if (err.errMsg && err.errMsg.indexOf("auth") !== -1) {
                wx.showModal({
                  title: "提示",
                  content: "需要您授权保存图片到相册",
                  confirmText: "去设置",
                  success: (r) => {
                    if (r.confirm) wx.openSetting();
                  },
                });
              } else {
                wx.showToast({ title: err.errMsg || "保存失败", icon: "none" });
              }
              reject(err);
            },
          });
        });
      } catch (e) {
        wx.showToast({
          title: e && e.errMsg ? "保存失败" : "保存失败，请重试",
          icon: "none",
        });
      } finally {
        wx.hideLoading();
      }
    },
    guideShareTimeline() {
      this.runInviteSubmitAuth(() => {
        wx.showModal({
          title: "转发朋友圈",
          content: "请点击右上角「⋯」选择「转发朋友圈」即可分享到朋友圈。",
          showCancel: false,
          confirmText: "知道了",
        });
      });
    },
  },

  onShareAppMessage() {
    const firstBanner = this.bannerList && this.bannerList[0];
    const imageUrl =
      firstBanner && firstBanner.imageUrl
        ? firstBanner.imageUrl
        : staticUrl("images/default-avatar.png");
    return {
      title: "【老肥油边王】邀请你注册，双方都能领9折优惠券！",
      path: `/pages/my/my?invite_code=${this.inviteCode}`,
      imageUrl,
    };
  },

  onShareTimeline() {
    const firstBanner = this.bannerList && this.bannerList[0];
    const imageUrl =
      firstBanner && firstBanner.imageUrl
        ? firstBanner.imageUrl
        : staticUrl("images/default-avatar.png");
    return {
      title: "【老肥油边王】邀请你注册，双方都能领9折优惠券！",
      imageUrl,
    };
  },
};
</script>

<style scoped>
.invite-page {
  min-height: 100vh;
  background-color: #f6f6f6;
  padding-bottom: calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
}

/* 1. 顶部轮播 / 品牌权益头图 */
.hero-swiper-wrap {
  width: 100%;
  background: #1a1a1a;
}

.hero-swiper {
  width: 100%;
  height: 400rpx;
}

.hero-swiper-item {
  width: 100%;
  height: 100%;
}

.hero-swiper-img {
  width: 100%;
  height: 100%;
  display: block;
}

.hero-brand {
  position: relative;
  width: 100%;
  padding: 40rpx 36rpx 76rpx;
  background: linear-gradient(135deg, #1b1d24 0%, #2c2123 55%, #19191c 100%);
  overflow: hidden;
  box-sizing: border-box;
}

.hero-glow {
  position: absolute;
  right: -72rpx;
  top: -72rpx;
  width: 320rpx;
  height: 320rpx;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(217, 56, 58, 0.34) 0%, rgba(217, 56, 58, 0) 72%);
  pointer-events: none;
}

.hero-brand-inner {
  position: relative;
  z-index: 2;
  display: flex;
  flex-direction: column;
}

.hero-badge {
  display: inline-flex;
  align-items: center;
  align-self: flex-start;
  gap: 12rpx;
  padding: 8rpx 20rpx;
  border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.12);
  border: 1rpx solid rgba(255, 255, 255, 0.18);
}

.hero-dot {
  width: 12rpx;
  height: 12rpx;
  border-radius: 50%;
  background-color: #d9383a;
}

.hero-badge-text {
  font-size: 22rpx;
  font-weight: 600;
  color: #ffffff;
}

.hero-title {
  margin-top: 20rpx;
  font-size: 42rpx;
  font-weight: 800;
  color: #ffffff;
  letter-spacing: 0.5rpx;
  line-height: 1.25;
}

.hero-sub {
  margin-top: 10rpx;
  font-size: 25rpx;
  color: rgba(255, 255, 255, 0.78);
  line-height: 1.4;
}

.hero-perks {
  margin-top: 22rpx;
  display: flex;
  flex-wrap: wrap;
  gap: 14rpx;
}

.perk-pill {
  padding: 8rpx 20rpx;
  border-radius: 999rpx;
  font-size: 22rpx;
  font-weight: 600;
  color: #ffd6d6;
  background: rgba(217, 56, 58, 0.22);
  border: 1rpx solid rgba(217, 56, 58, 0.45);
}

/* 卡片流 */
.cards-wrap {
  position: relative;
  z-index: 4;
  padding: 24rpx 28rpx 0;
  display: flex;
  flex-direction: column;
  gap: 24rpx;
  box-sizing: border-box;
}

.cards-wrap--overlap {
  margin-top: -48rpx;
  padding-top: 0;
}

.card {
  background-color: #ffffff;
  border-radius: 28rpx;
  padding: 30rpx 28rpx;
  box-shadow: 0 8rpx 28rpx rgba(0, 0, 0, 0.045);
  box-sizing: border-box;
}

/* 2. 核心邀请主卡 */
.inviter-row {
  display: flex;
  align-items: center;
  gap: 22rpx;
  padding-bottom: 26rpx;
  border-bottom: 1rpx solid #f2f2f2;
}

.user-avatar {
  width: 96rpx;
  height: 96rpx;
  border-radius: 50%;
  background-color: #f0f0f0;
  border: 2rpx solid #f2f2f2;
  flex-shrink: 0;
}

.inviter-meta {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6rpx;
}

.inviter-title {
  font-size: 32rpx;
  font-weight: 800;
  color: #1a1a1a;
}

.inviter-sub {
  font-size: 24rpx;
  color: #8c8c8c;
}

.benefit-tag {
  padding: 8rpx 18rpx;
  border-radius: 999rpx;
  background-color: #fff1f0;
  color: #d9383a;
  font-size: 22rpx;
  font-weight: 700;
  flex-shrink: 0;
}

/* 3 步极简流程 */
.steps-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 26rpx 6rpx;
  gap: 10rpx;
}

.step-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10rpx;
  text-align: center;
}

.step-num {
  width: 44rpx;
  height: 44rpx;
  border-radius: 50%;
  background-color: #1a1a1a;
  color: #ffffff;
  font-size: 22rpx;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
}

.step-label {
  font-size: 22rpx;
  color: #595959;
  font-weight: 500;
  line-height: 1.35;
}

.step-arrow {
  font-size: 28rpx;
  color: #d4d4d4;
  margin-bottom: 28rpx;
}

/* 分享按钮组 */
.primary-share-btn {
  width: 100%;
  height: 90rpx;
  line-height: 90rpx;
  border-radius: 999rpx;
  background-color: #1a1a1a;
  color: #ffffff;
  font-size: 30rpx;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 0;
  margin: 0 0 18rpx 0;
  border: none;
}

.primary-share-btn::after,
.sec-btn::after,
.poster-btn-share::after {
  border: none;
}

.primary-share-text {
  color: #ffffff;
  font-size: 30rpx;
  font-weight: 700;
}

.secondary-btns {
  display: flex;
  gap: 18rpx;
  margin-bottom: 24rpx;
}

.sec-btn {
  flex: 1;
  height: 80rpx;
  line-height: 80rpx;
  border-radius: 999rpx;
  background-color: #f6f6f7;
  border: 1rpx solid #e8e8ea;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10rpx;
  padding: 0 16rpx;
  margin: 0;
}

.sec-btn-ico {
  width: 32rpx;
  height: 32rpx;
  flex-shrink: 0;
}

.sec-btn-text {
  font-size: 26rpx;
  font-weight: 600;
  color: #1a1a1a;
}

/* 专属邀请码条 */
.code-bar {
  background-color: #f7f7f8;
  border-radius: 20rpx;
  padding: 20rpx 24rpx;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
}

.code-left {
  display: flex;
  align-items: center;
  gap: 14rpx;
  min-width: 0;
  flex: 1;
}

.code-label {
  font-size: 24rpx;
  color: #8c8c8c;
  flex-shrink: 0;
}

.code-val {
  font-size: 30rpx;
  font-weight: 800;
  color: #1a1a1a;
  letter-spacing: 2rpx;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.copy-pill {
  padding: 10rpx 26rpx;
  border-radius: 999rpx;
  background-color: #ffffff;
  border: 1rpx solid #e0e0e0;
  font-size: 24rpx;
  font-weight: 600;
  color: #1a1a1a;
  flex-shrink: 0;
}

/* 3. 记录分段胶囊卡 */
.seg-tabs {
  display: flex;
  background-color: #f4f4f5;
  border-radius: 999rpx;
  padding: 6rpx;
  margin-bottom: 18rpx;
}

.seg-tab {
  flex: 1;
  text-align: center;
  padding: 14rpx 0;
  font-size: 26rpx;
  font-weight: 600;
  color: #8c8c8c;
  border-radius: 999rpx;
  transition: all 0.2s ease;
}

.seg-tab--active {
  background-color: #ffffff;
  color: #1a1a1a;
  box-shadow: 0 4rpx 12rpx rgba(0, 0, 0, 0.06);
}

.record-list {
  display: flex;
  flex-direction: column;
}

.rec-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 22rpx 0;
  border-bottom: 1rpx solid #f2f2f2;
  gap: 16rpx;
}

.rec-item:last-child {
  border-bottom: none;
}

.rec-left {
  display: flex;
  align-items: center;
  gap: 20rpx;
  flex: 1;
  min-width: 0;
}

.rec-left--reward {
  gap: 0;
}

.rec-avatar {
  width: 76rpx;
  height: 76rpx;
  border-radius: 50%;
  background-color: #f0f0f0;
  flex-shrink: 0;
}

.rec-info {
  display: flex;
  flex-direction: column;
  gap: 6rpx;
  min-width: 0;
  flex: 1;
}

.rec-name {
  font-size: 28rpx;
  font-weight: 700;
  color: #1a1a1a;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rec-time {
  font-size: 22rpx;
  color: #8c8c8c;
}

.rec-brief {
  font-size: 22rpx;
  font-weight: 600;
  color: #d9383a;
}

.rec-brief--pending {
  color: #8c8c8c;
  font-weight: 500;
}

.status-pill {
  padding: 8rpx 20rpx;
  border-radius: 999rpx;
  font-size: 22rpx;
  font-weight: 700;
  flex-shrink: 0;
}

.status-pill--ok {
  background-color: #ecfdf5;
  color: #059669;
}

.status-pill--wait {
  background-color: #f3f4f6;
  color: #6b7280;
}

.reward-right {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4rpx;
  flex-shrink: 0;
}

.reward-amt {
  font-size: 32rpx;
  font-weight: 800;
  color: #d9383a;
}

.reward-amt--discount {
  font-size: 28rpx;
}

.reward-sub {
  font-size: 22rpx;
  color: #8c8c8c;
}

.empty-record {
  padding: 44rpx 20rpx 28rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 16rpx;
}

.empty-img {
  width: 180rpx;
  opacity: 0.85;
}

.empty-record-text {
  font-size: 25rpx;
  color: #8c8c8c;
  text-align: center;
  line-height: 1.5;
}

.record-load-footer {
  padding: 14rpx 0 4rpx;
  text-align: center;
  font-size: 22rpx;
  color: #999999;
}

.detail-entry-bar {
  margin-top: 16rpx;
  padding-top: 22rpx;
  border-top: 1rpx solid #f2f2f2;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8rpx;
}

.detail-entry-text {
  font-size: 26rpx;
  font-weight: 600;
  color: #1a1a1a;
}

.detail-entry-arrow {
  font-size: 30rpx;
  color: #8c8c8c;
  line-height: 1;
}

/* 4. 活动规则卡 */
.rule-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.rule-title-row {
  display: flex;
  align-items: center;
  gap: 12rpx;
}

.rule-accent {
  width: 6rpx;
  height: 26rpx;
  border-radius: 999rpx;
  background-color: #1a1a1a;
}

.rule-title {
  font-size: 28rpx;
  font-weight: 800;
  color: #1a1a1a;
}

.rule-toggle {
  font-size: 24rpx;
  color: #8c8c8c;
}

.rule-body {
  margin-top: 20rpx;
  padding-top: 18rpx;
  border-top: 1rpx solid #f2f2f2;
  display: flex;
  flex-direction: column;
  gap: 20rpx;
}

.rule-section {
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}

.rule-h2 {
  font-size: 26rpx;
  font-weight: 700;
  color: #1a1a1a;
}

.rule-p {
  font-size: 24rpx;
  color: #595959;
  line-height: 1.65;
}

.rule-indent {
  padding-left: 14rpx;
}

/* 5. 专属海报弹窗 */
.poster-modal {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 10010;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40rpx;
  box-sizing: border-box;
}

.poster-mask {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background-color: rgba(15, 17, 21, 0.72);
}

.poster-window {
  position: relative;
  z-index: 2;
  width: 100%;
  max-width: 640rpx;
  background-color: #ffffff;
  border-radius: 32rpx;
  padding: 36rpx 28rpx 28rpx;
  box-sizing: border-box;
}

.poster-close {
  position: absolute;
  top: 24rpx;
  right: 24rpx;
  width: 56rpx;
  height: 56rpx;
  border-radius: 50%;
  background-color: #f3f4f6;
  display: flex;
  align-items: center;
  justify-content: center;
}

.poster-close-icon {
  font-size: 38rpx;
  line-height: 1;
  color: #333333;
  margin-top: -2rpx;
}

.poster-title {
  font-size: 32rpx;
  font-weight: 800;
  color: #1a1a1a;
  text-align: center;
  margin-bottom: 24rpx;
}

.poster-image-wrap {
  width: 100%;
  max-height: 62vh;
  border-radius: 20rpx;
  overflow: hidden;
  background-color: #f5f5f5;
  margin-bottom: 26rpx;
}

.poster-image {
  width: 100%;
  display: block;
}

.poster-actions {
  display: flex;
  gap: 18rpx;
}

.poster-btn {
  flex: 1;
  height: 84rpx;
  line-height: 84rpx;
  border-radius: 999rpx;
  font-size: 27rpx;
  font-weight: 700;
  text-align: center;
  padding: 0;
  margin: 0;
  display: flex;
  align-items: center;
  justify-content: center;
}

.poster-btn-save {
  background-color: #1a1a1a;
  color: #ffffff;
}

.poster-btn-share {
  background-color: #f5f5f6;
  color: #1a1a1a;
  border: 1rpx solid #e2e2e4;
}

.poster-tip {
  margin-top: 18rpx;
  font-size: 22rpx;
  color: #8c8c8c;
  text-align: center;
  line-height: 1.45;
}
</style>
