<template>
  <view class="my-page">
    <global-activity-popup ref="globalActivityPopup" />
    <global-loading />
    <inline-auth-sheet
      ref="authSheet"
      :visible="showLoginSheet"
      mode="login"
      title="请先微信登录"
      description="完成微信登录后即可同步积分、优惠券、储值余额并使用会员服务。"
      @close="showLoginSheet = false"
      @login-success="onInlineLoginSuccess"
      @success="onInlinePhoneSuccess"
    />

    <!-- 顶部浅灰渐变品牌字标头（适配自定义导航栏安全区） -->
    <view class="my-hero-bg">
      <view class="brand-wordmark">老肥油边王</view>
    </view>

    <view class="my-body">
      <!-- 1. 会员主卡片（未登录也展示同款极简结构，点击即原地静默登录） -->
      <view class="card member-hero-card">
        <view class="mh-top">
          <!-- 头像：已登录支持微信官方 chooseAvatar 一键换头像 -->
          <view class="mh-avatar-box" v-if="isLogin">
            <image
              class="mh-avatar-img"
              :src="displayAvatarUrl"
              mode="aspectFill"
              @error="onAvatarLoadError"
            ></image>
            <button
              class="mh-edit-avatar"
              open-type="chooseAvatar"
              @chooseavatar="onChooseAvatar"
            >
              <text class="mh-edit-icon">✎</text>
            </button>
          </view>
          <view class="mh-avatar-box mh-avatar-guest" v-else @click="handleLogin">
            <text class="mh-guest-text">老肥</text>
          </view>

          <!-- 昵称 + 会员徽章 + 完善资料入口 + 手机号 -->
          <view class="mh-info" v-if="isLogin">
            <view class="mh-name-row">
              <text class="mh-name" @click="handleNicknameClick">{{ userInfo.name || '设置昵称' }}</text>
              <text class="mh-badge">老肥会员</text>
            </view>
            <view class="mh-profile-cta" @click="goToProfileEdit">
              <text>{{ profileComplete ? '编辑资料享更多权益 ›' : '完善资料可享专属权益 ›' }}</text>
            </view>
            <text class="mh-phone">{{ maskedPhone }}</text>
          </view>
          <view class="mh-info" v-else @click="handleLogin">
            <view class="mh-name-row">
              <text class="mh-name">点击一键登录</text>
              <text class="mh-badge">开启会员</text>
            </view>
            <view class="mh-profile-cta">
              <text>登录同步优惠券、余额与积分 ›</text>
            </view>
          </view>
        </view>

        <!-- 积分 / 优惠券 / 余额 三列等宽资产区 -->
        <view class="mh-stats">
          <view class="mh-stat-item" @click="goToPointsCenter">
            <text class="mh-stat-num">{{ isLogin ? assetDisplay.points : 0 }}</text>
            <text class="mh-stat-label">积分</text>
          </view>
          <view class="mh-stat-item" @click="goToCouponList">
            <text class="mh-stat-num">{{ isLogin ? assetDisplay.couponCount : 0 }}</text>
            <text class="mh-stat-label">优惠券</text>
          </view>
          <navigator
            class="mh-stat-item mh-stat-link"
            url="/packageOther/member-recharge/member-recharge"
            hover-class="mh-stat-hover"
          >
            <text class="mh-stat-num">{{ isLogin ? balanceDisplay : '0.00' }}</text>
            <text class="mh-stat-label">余额</text>
          </navigator>
        </view>
      </view>

      <!-- 手机号待验证轻提示条 -->
      <view v-if="isLogin && verificationNotice" class="verify-banner">
        <text class="verify-text">{{ verificationNotice }}</text>
        <view
          v-if="verificationState !== 'review' && verificationState !== 'quarantine' && verificationState !== 'loading' && verificationState !== 'bound'"
          class="verify-btn"
          @click="showPhoneModal = true"
        >
          验证手机号
        </view>
      </view>

      <!-- 2. 会员储值权益横幅卡（直达真实 member-recharge） -->
      <view class="promo-banner" @click="goToMemberRecharge">
        <view class="pb-left">
          <text class="pb-eyebrow">LAOFEI MEMBER</text>
          <text class="pb-title">会员储值 · 畅享加赠</text>
          <text class="pb-sub">多档充值立享好礼，堂食打包通用</text>
        </view>
        <view class="pb-cta">前往充值 ›</view>
      </view>

      <!-- 3. 我的功能 4x3 极简细线图标网格（12个100%真实功能） -->
      <view class="card func-card">
        <text class="func-title">我的功能</text>
        <view class="func-grid">
          <view class="func-item" @click="goToAllOrders">
            <view class="my-line-icon icon-orders"></view>
            <text class="func-label">我的订单</text>
          </view>
          <view class="func-item" @click="goToCouponList">
            <view class="my-line-icon icon-coupons"></view>
            <text class="func-label">我的优惠券</text>
          </view>
          <view class="func-item" @click="goToMemberRecharge">
            <view class="my-line-icon icon-recharge"></view>
            <text class="func-label">会员充值</text>
          </view>
          <view class="func-item" @click="goToCouponCenter">
            <view class="my-line-icon icon-coupon-center"></view>
            <text class="func-label">领券中心</text>
          </view>

          <view class="func-item" @click="goToParkDiscount">
            <view class="my-line-icon icon-park"></view>
            <text class="func-label">停车优惠</text>
          </view>
          <view class="func-item" @click="goToOrderComment">
            <view class="my-line-icon icon-comment"></view>
            <text class="func-label">订单评价</text>
          </view>
          <view class="func-item" @click="goToInviteFriend">
            <view class="my-line-icon icon-invite"></view>
            <text class="func-label">邀请好友</text>
          </view>
          <view class="func-item" @click="goToAddressManagement">
            <view class="my-line-icon icon-address"></view>
            <text class="func-label">地址管理</text>
          </view>

          <view class="func-item" @click="goToAiOrder">
            <view class="my-line-icon icon-ai"></view>
            <text class="func-label">AI 点餐</text>
          </view>
          <view class="func-item" @click="goToHelpCenter">
            <view class="my-line-icon icon-help"></view>
            <text class="func-label">帮助中心</text>
          </view>
          <view class="func-item" @click="contactUs">
            <view class="my-line-icon icon-phone"></view>
            <text class="func-label">联系我们</text>
          </view>
          <view class="func-item" @click="openServiceAgreement">
            <view class="my-line-icon icon-agreement"></view>
            <text class="func-label">服务协议</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 原地手机号授权底部抽屉（合规要求：默认不勾选，须由用户主动勾选同意协议） -->
    <view class="confirm-modal phone-sheet" v-if="showPhoneModal">
      <view class="modal-mask" @click="closePhoneModal"></view>
      <view class="phone-sheet-panel" @tap.stop>
        <view class="modal-close" @click="closePhoneModal">×</view>
        <view class="sheet-brand">
          <view class="sheet-logo">老肥</view>
          <text class="sheet-title">验证会员手机号</text>
        </view>
        <text class="sheet-desc">通过微信官方授权核对手机号，验证后可同步会员资产、优惠券余额并接收出餐提醒。</text>
        <button
          v-if="phoneAgreeChecked"
          class="phone-verification-btn"
          :disabled="verificationState === 'loading'"
          open-type="getPhoneNumber"
          @getphonenumber="onGetPhoneNumber"
        >
          {{ verificationState === 'loading' ? '验证中…' : '微信手机号一键授权' }}
        </button>
        <button
          v-else
          class="phone-verification-btn phone-verification-btn--muted"
          @click="onAutoCheckPhoneAgreement"
        >
          请先勾选同意相关协议
        </button>
        <view class="sheet-cancel" @click="closePhoneModal">暂不验证</view>
        <view class="sheet-agree-row" @click="phoneAgreeChecked = !phoneAgreeChecked">
          <view class="sheet-agree-box" :class="{ 'sheet-agree-box--on': phoneAgreeChecked }">
            <text v-if="phoneAgreeChecked" class="sheet-agree-check">✓</text>
          </view>
          <text>已阅读并同意</text>
          <text class="sheet-agree-link" @click.stop="openServiceAgreement('service')">《用户服务协议》</text>
          <text>与</text>
          <text class="sheet-agree-link" @click.stop="openServiceAgreement('privacy')">《隐私保护指引》</text>
        </view>
      </view>
    </view>

    <!-- 设置昵称弹窗 -->
    <view class="confirm-modal" v-if="showNicknameModal">
      <view class="modal-mask" @click="showNicknameModal = false"></view>
      <view class="modal-content" @tap.stop>
        <view class="modal-title">设置昵称</view>
        <form @submit="onSubmitNickname">
          <view class="input-container">
            <input
              type="nickname"
              v-model="nicknameInput"
              placeholder="请输入您的昵称"
              maxlength="10"
              class="nickname-input"
              @blur="onNicknameBlur"
            />
          </view>
          <view v-if="showTips" class="tips-text">{{ tipsText }}</view>
          <view class="modal-buttons">
            <button class="modal-btn cancel" @click="showNicknameModal = false">取消</button>
            <button class="modal-btn confirm" form-type="submit">保存</button>
          </view>
        </form>
      </view>
    </view>
  </view>
</template>

<script>
import {getBaseUrl, requestUtil} from "../../utils/requestUtil.js";
import { assetDisplayForProfile } from "../../utils/memberAssetDisplay.js";
import { getStoredUserToken, persistUserAuthFromResponse } from "../../utils/userAuthToken.js";
import { formatBalanceForDisplay } from "../../utils/formatBalance.js";
import { staticUrl } from "../../utils/staticAssetUrl.js";
import { promptLoginIfNeeded } from "../../utils/loginGuard.js";
const app = getApp();

// 默认头像地址（微信官方默认头像）
const defaultAvatarUrl = 'https://mmbiz.qpic.cn/mmbiz/icTdbqWNOwNRna42FI242Lcia07jQodd2FJGIYQfG0LAJGFxM4FbnQP6yfMxBgJ0F3YRqJCJ1aPAK2dQagdusBZg/0';
// 停车优惠外链地址
const PARK_DISCOUNT_URL = 'https://qr.4pyun.com/discount?token=1156AC2846FA04790CE48D9715A8FF06';

export default {
  data() {
    return {
      verificationAttempt: 0,
      verificationState: '',
      verificationErrorMessage: '',
      assetRequest: 0,
      assetDisplay: assetDisplayForProfile(null),
      // 用户信息
      userInfo: {
        avatar: '',      // 头像
        nickname: '',   // 昵称
        name: '',        // 昵称（与 API name 一致）
        phone: '',      // 手机号
        points: 0,       // 积分
        couponCount: 0,  // 可用优惠券数量（来自 getUserInfo）
        birthday: '',     // 生日 yyyy-MM-dd，仅可设置一次
        balance: 0        // 账户余额（元），来自 getUserInfo data.balance
      },
      isLogin: false,
      showLoginSheet: false,
      showLogoutModal: false,
      loginStatusChange: null,
      showPhoneModal: false,
      phoneAgreeChecked: false,
      showNicknameModal: false,
      nicknameInput: '',
      isNicknameValid: false,
      isFirstLoginCheck: false,
      showTips: false,
      tipsText: '',
      avatarLoadError: false, // 头像图片加载失败时回退默认头像，避免变白
    };
  },
  computed: {
    // 用户头像完整地址，避免相对路径被解析到 127.0.0.1
    userAvatarUrl() {
      const av = this.userInfo && this.userInfo.avatar;
      if (!av) return staticUrl("images/default-avatar.png");
      if (av.startsWith("http://") || av.startsWith("https://")) return av;
      return getBaseUrl() + (av.startsWith("/") ? "" : "/") + av;
    },
    // 头像展示地址：加载失败时显示默认头像，避免变白
    displayAvatarUrl() {
      const defaultAvatar = staticUrl("images/default-avatar.png");
      if (this.avatarLoadError) return defaultAvatar;
      return this.userAvatarUrl || defaultAvatar;
    },
    loginIllustrationSrc() {
      return staticUrl("images/default-avatar.png");
    },
    // 手机号脱敏显示：前3后4，中间用 ****
    maskedPhone() {
      const phone = this.userInfo && this.userInfo.phone;
      if (!phone || phone === '未绑定手机' || typeof phone !== 'string') return '未绑定手机';
      const s = String(phone).trim();
      if (s.length >= 11) return s.slice(0, 3) + '****' + s.slice(-4);
      if (s.length >= 7) return s.slice(0, 3) + '****' + s.slice(-2);
      return s.length >= 4 ? s.slice(0, 2) + '****' : s || '未绑定手机';
    },
    // 用户资料是否完整：头像、昵称、手机、生日均有值
    profileComplete() {
      const u = this.userInfo;
      if (!u) return false;
      const hasAvatar = !!(u.avatar && u.avatar.trim());
      const hasName = !!(u.name && u.name.trim());
      const hasPhone = !!(u.phone && u.phone.trim() && u.phone !== '未绑定手机');
      const hasBirthday = !!(u.birthday && String(u.birthday).trim());
      return hasAvatar && hasName && hasPhone && hasBirthday;
    },
    verificationNotice() {
      return {
        restricted: '验证手机号，继续使用会员资产',
        loading: '正在验证，请稍候。',
        denied: '未完成微信授权，可稍后重新验证。',
        cancel: '尚未完成验证。',
        quarantine: '账号已进入保护状态，请联系门店核对。',
        wrongphone: '手机号与会员绑定信息不一致，请核对微信授权手机号。',
        expired: '会员身份已过期，请重新验证。',
        revoked: '之前的会员授权已失效，请重新验证。',
        review: '账号需要核对，请联系门店。请勿重复绑定。',
        error: this.verificationErrorMessage || '验证请求失败，请稍后重试。',
        bound: '手机号已核对。会员资产以当前账户授权结果为准。'
      }[this.verificationState] || '';
    },
    balanceDisplay() {
      return this.assetDisplay.balance === "—" ? "—" : formatBalanceForDisplay(this.assetDisplay.balance);
    },
  },
  onLoad(option) {
    if (option && option.invite_code) app.globalData.invite_code = option.invite_code;
    this.checkLoginStatus();
  },
  async onShow() {
    this.checkLoginStatus();
    if (!this.isLogin) {
      return;
    }
    // 每次显示时拉取最新用户信息（积分、优惠券等），保证数据实时
    this.refreshUserInfoFromServer();
  },
  onPullDownRefresh() {
    // 下拉刷新：重新拉取用户信息（积分、优惠券）
    this.refreshUserInfoFromServer().finally(() => {
      wx.stopPullDownRefresh();
    });
  },
  onHide() {
    // 微信手机号二次验证/短信授权弹窗可能触发 onHide；进行中的验证不可作废，避免丢弃返回的 GRANT token
    if (this.verificationState !== 'loading') {
      this.verificationAttempt++;
      this.verificationState = '';
      this.verificationErrorMessage = '';
    }
    this.assetRequest++;
    this.assetDisplay = assetDisplayForProfile(null);
  },
  onUnload() {
    this.verificationAttempt++;
    this.assetRequest++;
    // 安全地移除事件监听
    if (this.loginStatusChange && app.event && typeof app.event.off === 'function') {
      app.event.off('loginStatusChange', this.loginStatusChange);
    }
  },
  
  methods: {
    staticUrl,
    // 从服务端拉取最新用户信息（积分、优惠券等），更新页面与 globalData
    refreshUserInfoFromServer() {
      const request = ++this.assetRequest;
      this.assetDisplay = assetDisplayForProfile(null);
      const openid = app.globalData.openid;
      const token = getStoredUserToken();
      if (app.globalData.sessionMode === 'PUBLIC_ONLY') {
        this.verificationState = 'quarantine';
        this.showPhoneModal = false;
        return Promise.resolve();
      }
      if (!app.globalData.isLogin || !openid || !token) return Promise.resolve();
      const current = () => request === this.assetRequest && app.globalData.isLogin &&
        openid === app.globalData.openid && token === getStoredUserToken();
      return app.getUserInfo({ isCurrent: current }).then(response => {
        if (request !== this.assetRequest || openid !== app.globalData.openid || token !== getStoredUserToken()) return;
        if (response.code !== 0 || !response.data) {
          this.verificationState = response.error_code === 'INVALID_IDENTITY_GRANT' ? 'revoked' : response.code === 401 ? 'expired' : 'error';
          return;
        }
        if (!current()) return;
        if (response.data.openid && response.data.openid !== openid) return;
        this.assetDisplay = assetDisplayForProfile(response.data, response.couponCount);
        if (response.data.memberAccessRequired === true && !this.verificationState) this.verificationState = 'restricted';
        this.userInfo = app.globalData.userInfo;
        this.avatarLoadError = false;
      }).catch(() => {
        if (current()) this.assetDisplay = assetDisplayForProfile(null);
      });
    },
    checkExplicitLogin() {
      const openid = (app && app.globalData && app.globalData.openid) || wx.getStorageSync("openid");
      const token = getStoredUserToken();
      if (app && typeof app.isExplicitlyLoggedIn === "function") {
        return Boolean(app.isExplicitlyLoggedIn() && openid && token);
      }
      return Boolean(app && app.globalData && app.globalData.isLogin && openid && token);
    },
    runSubmitAuth(actionFn, options = {}) {
      if (this.$refs.authSheet && typeof this.$refs.authSheet.runSubmitAuth === "function") {
        return this.$refs.authSheet.runSubmitAuth(actionFn, options);
      }
      if (typeof actionFn === "function") actionFn();
      return true;
    },
    onInlineLoginSuccess() {
      this.showLoginSheet = false;
      this.isLogin = true;
      this.loadUserInfo();
    },
    onInlinePhoneSuccess() {
      this.isLogin = true;
      this.loadUserInfo();
    },
    // 纯 Vue + 微信小程序原生语法（无 uni-app 依赖）
    goToParkDiscount() {
      wx.navigateTo({
        url: "/packageOther/parking/parking",
      });
    },
    
    handleNicknameClick() {
      if (!this.checkExplicitLogin()) {
        this.handleLogin();
        return;
      }
      if (!this.userInfo.name) {
        this.getWechatUserInfo();
      } else {
        wx.showActionSheet({
          itemList: ['修改昵称', '使用微信昵称'],
          success: (res) => {
            if (res.tapIndex === 0) {
              this.goToSetNickname();
            } else if (res.tapIndex === 1) {
              this.getWechatUserInfo();
            }
          }
        });
      }
    },
    goToOrderComment() {
      wx.navigateTo({
        url: "/packageOther/order-comment/order-comment",
      });
    },
    // 邀请好友
    goToInviteFriend() {
      wx.navigateTo({
        url: "/packageOther/invite-friend/invite-friend",
      });
    },
    // 我的优惠券
    onAutoCheckPhoneAgreement() {
      wx.showToast({ title: "请先阅读并勾选同意《用户服务协议与隐私指引》", icon: "none" });
    },
    goToMemberRecharge() {
      wx.navigateTo({ url: "/packageOther/member-recharge/member-recharge" });
    },
    goToCouponCenter() {
      wx.navigateTo({ url: "/packageOther/coupon-center/coupon-center" });
    },
    goToAiOrder() {
      wx.navigateTo({ url: "/packageOther/ai-order-chat/ai-order-chat" });
    },
    openServiceAgreement(type) {
      const docType = type === "privacy" ? "privacy" : "service";
      wx.navigateTo({
        url: `/packageOther/legal-doc/legal-doc?type=${docType}`,
      });
    },
    goToCouponList() {
      wx.navigateTo({
        url: "/packageOther/coupon-list/coupon-list?from=my",
      });
    },
    // 完善资料子页（头像、昵称可编辑，生日仅可设一次）
    goToProfileEdit() {
      wx.navigateTo({ url: '/packageOther/profile-edit/profile-edit' });
    },
    
    // 调用微信接口获取用户信息
    getWechatUserInfo() {
      wx.showLoading({
        title: '获取信息中...',
        mask: true
      });
      wx.getUserProfile({
        desc: '用于完善用户资料',
        success: (res) => {
          wx.hideLoading();
          const userInfo = res.userInfo;
          this.nicknameInput = userInfo.name;
          this.checkNicknameValidity();
          this.showNicknameModal = true;
          if (userInfo.avatarUrl && !this.userInfo.avatar) {
            this.userInfo.avatar = userInfo.avatarUrl;
            this.uploadAvatarToServer(userInfo.avatarUrl);
          }
		  wx.setStorageSync("userInfo",this.userInfo);
        },
        fail: (err) => {
          wx.hideLoading();
          if (err.errMsg.includes('auth deny')) {
            wx.showToast({title: '需要授权才能获取昵称',icon: 'none',duration: 2000});
            this.goToSetNickname();
          } else {
            console.error('获取微信用户信息失败', err);
            wx.showToast({title: '获取信息失败',icon: 'none'});
          }
        }
      });
    },
    
    // 微信头像选择回调
    onChooseAvatar(e) {
      const { avatarUrl } = e.detail;
      if (!avatarUrl) return;
      this.avatarLoadError = false;
      this.userInfo.avatar = avatarUrl;
      this.runSubmitAuth(
        () => this.uploadAvatarToServer(avatarUrl),
        {
          loginTitle: '请先登录后更新头像',
          phoneTitle: '绑定手机号同步会员资料',
          skipPhoneText: '暂不绑定，继续上传头像',
        }
      );
    },
    // 头像图片加载失败时回退默认图，避免变白
    onAvatarLoadError() {
      this.avatarLoadError = true;
    },
    
    // 上传头像到服务器
    uploadAvatarToServer(tempPath) {
      if (!app.globalData.openid) {
        wx.showToast({title: '请先登录',icon: 'none'});
        return;
      }
      wx.showLoading({title: '上传头像中...',mask: true});
      wx.uploadFile({
        url: getBaseUrl() + '/order/updateAvatar',
        filePath: tempPath,
        name: 'avatar',
        formData: {openid: app.globalData.openid,phone: app.globalData.userInfo.phone || ''},
        success: (res) => {
          wx.hideLoading();
          if (res.statusCode !== 200) {
            console.error('上传请求失败，状态码:', res.statusCode);
            wx.showToast({title: '服务器异常',icon: 'none'});
            return;
          }
          try {
            if (!res.data) throw new Error('服务器返回空数据');
            if (res.data.trim().startsWith('<')) throw new Error('服务器返回非JSON数据');
            const data = JSON.parse(res.data);
            if (data.code === 0) {
              if (data.data && data.data.avatar) {
                let avatarUrl = data.data.avatar;
                if (avatarUrl && !avatarUrl.startsWith('http')) {
                  const baseUrl = getBaseUrl().replace(/\/api$/, '');
                  const normalizedBaseUrl = baseUrl.endsWith('/') ? baseUrl.slice(0, -1) : baseUrl;
                  const normalizedAvatarUrl = avatarUrl.startsWith('/') ? avatarUrl : `/${avatarUrl}`;
                  avatarUrl = normalizedBaseUrl + normalizedAvatarUrl;
                }
                this.avatarLoadError = false;
                this.userInfo.avatar = avatarUrl;
                wx.setStorageSync("userInfo",this.userInfo);
                if (app.globalData.userInfo) app.globalData.userInfo.avatar = avatarUrl;
                wx.showToast({title: '头像更新成功',icon: 'success'});
              } else throw new Error('未获取到头像URL');
            } else wx.showToast({title: data.msg || '头像上传失败',icon: 'none'});
          } catch (e) {
            console.error('解析头像上传结果失败', e, '返回内容:', res.data);
            wx.showToast({title: '头像上传失败',icon: 'none'});
          }
        },
        fail: (err) => {
          wx.hideLoading();
          console.error('头像上传失败', err);
          let errorMsg = '上传失败，请重试';
          if (err.errMsg && err.errMsg.includes('domain list')) {
            errorMsg = '请在小程序后台配置 uploadFile 合法域名';
          } else if (err.errMsg && err.errMsg.includes('timeout')) {
            errorMsg = '上传超时，请检查网络';
          } else if (err.errMsg && err.errMsg.includes('network')) {
            errorMsg = '网络异常，请稍后再试';
          } else if (err.errMsg && err.errMsg.includes('abort')) {
            errorMsg = '上传已取消';
          }
          wx.showToast({title: errorMsg, icon: 'none', duration: 2500});
        }
      });
    },
    
    // 提交昵称表单
    onSubmitNickname(e) {
        e.stopPropagation();
        const nickname = this.nicknameInput.trim();
        if (!nickname) {
			this.showTips = true;
			this.tipsText = '请输入昵称';
			return;
        }
        if (nickname.length < 1 || nickname.length > 10) {
          this.showTips =  true;
          this.tipsText = '昵称长度必须在1-10个字符之间';
		  return;
        }
        this.runSubmitAuth(
          () => this.saveNickname(nickname),
          {
            loginTitle: '请先登录后保存昵称',
            phoneTitle: '绑定手机号同步会员资料',
            skipPhoneText: '暂不绑定，继续保存昵称',
          }
        );
      },
    
    // 保存昵称到服务器
    saveNickname(nickname) {
      const openid = app.globalData.openid?.trim();
      if (!openid) {
        wx.showToast({title: '登录状态异常，请重新登录',icon: 'none',duration: 2000});
        setTimeout(() => {this.handleLogin();}, 1500);
        return;
      }
      const trimmedNickname = nickname?.trim();
      if (!trimmedNickname || trimmedNickname.length < 1 || trimmedNickname.length > 10) {
        wx.showToast({title: '昵称长度必须在1-10个字符之间',icon: 'none'});
        return;
      }
      wx.showLoading({title: '保存中...',mask: true});
      requestUtil({
        url: '/order/updateUser',method: 'post',data: {openid: openid,name: trimmedNickname}
      }).then(res => {
        wx.hideLoading();
        if (res.code === 0) {
          wx.showToast({title: '昵称设置成功',icon: 'success'});
          this.userInfo.name = trimmedNickname;
          if (app.globalData.userInfo) app.globalData.userInfo.name = trimmedNickname;
          this.showNicknameModal = false;
        } else wx.showToast({title: res.msg || '保存失败',icon: 'none'});
      }).catch(err => {
        wx.hideLoading();
        console.error('保存昵称失败', err);
        let errorMsg = '网络错误';
        if (err.message.includes('timeout')) errorMsg = '请求超时，请重试';
        else if (err.message.includes('401')) {
          errorMsg = '登录已过期，请重新登录';
          setTimeout(() => {this.handleLogin();}, 1500);
        }
        wx.showToast({title: errorMsg,icon: 'none'});
      });
    },

    // 检查登录状态（严格校验显式登录）
    checkLoginStatus() {
      this.isLogin = this.checkExplicitLogin();
      const gUser = app.globalData.userInfo;
      if (!this.isLogin) {
        this.assetRequest++;
        this.assetDisplay = assetDisplayForProfile(null);
        this.userInfo = {avatar: '',nickname: '',name: '',phone: '',points: 0,couponCount: 0,birthday: '',balance: 0};
        this.avatarLoadError = false;
        this.isFirstLoginCheck = false;
        return;
      }
      if (gUser) {
        this.userInfo = gUser;
        this.avatarLoadError = false;
      } else {
        this.loadUserInfo();
      }
    },
    
    // 登录：统一唤起两步登录+手机号授权弹窗
    handleLogin() {
      this.runSubmitAuth(
        () => {
          this.isLogin = true;
          this.loadUserInfo();
        },
        {
          loginTitle: '请先微信登录',
          phoneTitle: '绑定手机号同步会员权益',
          skipPhoneText: '暂不绑定，稍后再说',
        }
      );
    },
    
    // 加载用户信息
    loadUserInfo() {
      if (app.globalData.sessionMode === 'PUBLIC_ONLY') {
        this.verificationState = 'quarantine';
        this.assetDisplay = assetDisplayForProfile(null);
        this.showPhoneModal = false;
        return;
      }
      if (app.globalData.openid) {
        const request = ++this.assetRequest;
        const openid = app.globalData.openid;
        const token = getStoredUserToken();
        const current = () => request === this.assetRequest && app.globalData.isLogin && app.globalData.openid === openid && token === getStoredUserToken();
        this.assetDisplay = assetDisplayForProfile(null);
        this.fetchUserInfoByOpenid(openid)
		  .then(userInfo => {
			if (!current()) return;
            this.assetDisplay = userInfo.display;
            if (userInfo.memberAccessRequired && !this.verificationState) this.verificationState = 'restricted';
            delete userInfo.display;
            let avatar = userInfo.avatar || defaultAvatarUrl;
			if (avatar && !avatar.startsWith('http')) {
			  const baseUrl = getBaseUrl().replace(/\/api$/, '');
			  const normalizedBaseUrl = baseUrl.endsWith('/') ? baseUrl.slice(0, -1) : baseUrl;
			  const normalizedAvatarUrl = avatar.startsWith('/') ? avatar : `/${avatar}`;
			  avatar = normalizedBaseUrl + normalizedAvatarUrl;
			}
			this.userInfo = {...userInfo, avatar, name: userInfo.name || userInfo.nickname || '', birthday: userInfo.birthday || ''};
			this.avatarLoadError = false;
			app.globalData.userInfo = this.userInfo;
			wx.setStorageSync("userInfo",this.userInfo);
			this.checkFirstLogin();
      const phone = app.globalData.userInfo && app.globalData.userInfo.phone;
      const hasPhone = phone && String(phone).trim() && phone !== '未绑定手机';
      if (app.globalData.backUrl && hasPhone) {
        const targetUrl = app.globalData.backUrl;
        app.globalData.backUrl = "";
        const isTab = ['/pages/index/index', '/pages/home-page/page', '/pages/myorder/myorder', '/pages/my/my']
          .some(tab => targetUrl.startsWith(tab));
        if (isTab) {
          wx.switchTab({ url: targetUrl });
        } else {
          wx.navigateTo({
            url: targetUrl,
            fail: () => wx.reLaunch({ url: targetUrl })
          });
        }
      }
		  })
          .catch(err => {
            if (!current()) return;
            console.error('获取用户信息失败:', err);
            this.userInfo = {avatar: defaultAvatarUrl,nickname: '',name: '',phone: '',points: 0,couponCount: 0,birthday: '',balance: 0,openid: app.globalData.openid};
            this.avatarLoadError = false;
            this.verificationState = err.code === 401 ? 'expired' : 'error';
          });

      }
    },
    
    // 检查首次登录（仅在用户主动提交或点击绑定时弹窗，正常浏览不自动打断）
    checkFirstLogin() {
      this.isFirstLoginCheck = true;
    },
    
    // 获取用户信息（与接口返回字段一致：avatar/birthday/couponCount/id/invite_code/level/name/openid/phone/points/time/user_type）
    fetchUserInfoByOpenid(openid) {
      return new Promise(async (resolve, reject) => {
        try {
          const response = await requestUtil({ url: "/order/getUserInfo", data: { openid }, method: "post" });
          if (response.code === 0) {
            const d = response.data || {};
            if (d.openid && d.openid !== openid) throw new Error('Profile identity mismatch');
            const display = assetDisplayForProfile(d, response.couponCount);
            resolve({
              display, memberSummary: d.memberSummary, memberAccessRequired: d.memberAccessRequired,
              avatar: d.avatar || '',
              name: d.name || '',
              nickname: d.name || d.nickname || '',
              phone: d.phone || '',
              points: display.points === "—" ? null : display.points,
              time: d.time,
              user_type: d.user_type,
              birthday: d.birthday || '',
              id: d.id,
              invite_code: d.invite_code || '',
              level: d.level,
              openid: d.openid || openid,
              couponCount: display.couponCount === "—" ? null : display.couponCount,
              balance: display.balance === "—" ? null : display.balance,
            });
          } else reject(Object.assign(new Error(response.msg || '获取用户信息失败'), {code:response.code}));
        } catch (error) {
          console.error('获取用户信息接口调用失败:', error);
          reject(error);
        }
      });
    },
    
    // 绑定手机号
    async onGetPhoneNumber(e) {
      if (this.verificationState === 'loading') return;
      const openid = app.globalData.openid;
      const token = getStoredUserToken();
      let expectedToken = token;
      const attempt = ++this.verificationAttempt;
      const current = () => attempt === this.verificationAttempt && app.globalData.isLogin &&
        app.globalData.openid === openid && getStoredUserToken() === expectedToken;
      this.showPhoneModal = false;
      if (!e.detail || !e.detail.code) {
        this.verificationState = 'denied';
        return;
      }
      this.verificationErrorMessage = '';
      this.verificationState = 'loading';
      try {
        const response = await requestUtil({
          url: "/order/getOfficialPhoneNumber", method: "post",
          data: { openid, code: e.detail.code, invite_code: app.globalData.invite_code }
        });
        if (!current()) return;
        const reason = response && (response.error_code || response.error);
        const refusal = {PHONE_MISMATCH:'wrongphone', INVALID_IDENTITY_GRANT:'revoked', IDENTITY_STATE_CHANGED:'revoked', ACCOUNT_QUARANTINED:'quarantine'};
        if (refusal[reason]) {
          this.verificationState = refusal[reason];
          this.assetDisplay = assetDisplayForProfile(null);
          return;
        }
        if (reason === 'PHONE_REVIEW_REQUIRED' || reason === 'CURRENT_USER_ALREADY_MERGED') {
          this.verificationState = 'review';
          await this.refreshUserInfoFromServer();
          return;
        }
        if (!response || response.code !== 0 || !response.data ||
            response.data.updateSuccess !== true || !response.data.phoneNumber) {
          this.verificationErrorMessage = (response && typeof response.msg === 'string' && response.msg.trim())
            ? response.msg.trim()
            : '';
          this.verificationState = 'error';
          return;
        }
        if (response.sessionMode === 'GRANT') {
          const next = response.user_token;
          if (response.physicalOpenID !== openid || response.openid !== openid ||
              response.memberAccessRequired !== false || typeof next !== 'string' || !next.trim()) {
            this.verificationState = 'error';
            return;
          }
          persistUserAuthFromResponse(response, app);
          expectedToken = next;
          if (!current()) {
            this.verificationState = 'error';
            return;
          }
        }
        this.verificationState = 'bound';
        await this.refreshUserInfoFromServer();
        if (current() && this.userInfo.phone && app.globalData.backUrl) {
          const url = app.globalData.backUrl;
          app.globalData.backUrl = '';
          if (['/pages/index/index', '/pages/home-page/page', '/pages/myorder/myorder', '/pages/my/my'].some(tab => url.startsWith(tab))) {
            wx.switchTab({ url });
          } else {
            wx.navigateTo({ url, fail: () => wx.reLaunch({ url }) });
          }
        }
      } catch {
        if (current()) this.verificationState = 'error';
      }
    },
    closePhoneModal() {
      this.verificationState = 'cancel';
      this.phoneAgreeChecked = false;
      this.showPhoneModal = false;
    },

    // 设置昵称
    goToSetNickname() {
      this.nicknameInput = this.userInfo.name || '';
      this.checkNicknameValidity();
      this.showNicknameModal = true;
    },
    
    // 昵称输入处理
    handleNicknameInput(e) {
      this.nicknameInput = e.detail.value;
      this.checkNicknameValidity();
    },
    
    // 昵称失焦校验
    onNicknameBlur(e) {
      const value = e.detail.value.trim();
      this.nicknameInput = value;
      this.checkNicknameValidity();
      if (value.length > 0 && value.length < 1) {
        this.showTips = true;this.tipsText = '昵称长度不能少于1个字符';
      } else if (value.length > 10) {
        this.showTips = true;this.tipsText = '昵称长度不能超过10个字符';
      } else this.showTips = false;
    },
    
    // 昵称校验
    checkNicknameValidity() {
      const trimmed = this.nicknameInput.trim();
		this.isNicknameValid = trimmed.length >= 1 && trimmed.length <= 10;
		if (trimmed.length > 0 && trimmed.length < 1) {
		  this.showTips = true;this.tipsText = '昵称长度不能少于1个字符';
		} else if (trimmed.length > 10) {
		  this.showTips = true;this.tipsText = '昵称长度不能超过10个字符';
		} else this.showTips = false;
    },
    
    // 积分中心
    goToPointsCenter() {
      wx.showToast({ title: '积分商城建设中', icon: 'none' });
    },
    
    // 我的订单
    goToAllOrders() {
      wx.reLaunch({url: '/pages/myorder/myorder?status=all'});
    },
    
    // 地址管理（外卖收货地址）
    goToAddressManagement() {
      wx.navigateTo({
        url: "/packageOther/takeout-address/takeout-address?mode=manage",
      });
    },
    
    // 帮助中心
    goToHelpCenter() {
      wx.showToast({ title: '帮助中心建设中', icon: 'none' });
    },
    
    // 联系我们
    contactUs() {
      wx.showModal({
        title: '联系我们',content: "客服电话：15975017545\n工作时间：18:30-2:00",
        showCancel: false,confirmText: '拨打',
        success: (res) => {if (res.confirm) wx.makePhoneCall({phoneNumber: '15975017545'});}
      });
    }
    
  }
};
</script>

<style scoped>
.my-page {
  min-height: 100vh;
  background: #f6f6f6;
  padding-bottom: 60rpx;
  box-sizing: border-box;
}

/* 顶部浅灰渐变品牌头 */
.my-hero-bg {
  background: linear-gradient(180deg, #e7e8ec 0%, #f1f2f5 62%, #f6f6f6 100%);
  padding: calc(120rpx + env(safe-area-inset-top)) 0 74rpx;
  text-align: center;
}

.brand-wordmark {
  font-size: 36rpx;
  font-weight: 800;
  letter-spacing: 6rpx;
  color: #1a1a1a;
}

.my-body {
  margin-top: -42rpx;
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

/* 会员主卡 */
.member-hero-card {
  padding: 36rpx 32rpx 32rpx;
}

.mh-top {
  display: flex;
  align-items: center;
  gap: 26rpx;
}

.mh-avatar-box {
  position: relative;
  width: 128rpx;
  height: 128rpx;
  border-radius: 50%;
  flex-shrink: 0;
  background: #f2f2f2;
}

.mh-avatar-guest {
  background: linear-gradient(135deg, #2c2420, #7a5234);
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 10rpx 26rpx rgba(122, 82, 52, 0.22);
}

.mh-guest-text {
  font-size: 34rpx;
  font-weight: 800;
  color: #ffffff;
}

.mh-avatar-img {
  width: 128rpx;
  height: 128rpx;
  border-radius: 50%;
  display: block;
}

.mh-edit-avatar {
  position: absolute;
  right: -4rpx;
  bottom: -4rpx;
  width: 44rpx;
  height: 44rpx;
  padding: 0;
  margin: 0;
  border-radius: 50%;
  background: #ffffff;
  border: 2rpx solid #e6e6e6;
  display: flex;
  align-items: center;
  justify-content: center;
  line-height: 1;
}

.mh-edit-avatar::after {
  border: none;
}

.mh-edit-icon {
  font-size: 20rpx;
  color: #1a1a1a;
}

.mh-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
}

.mh-name-row {
  display: flex;
  align-items: center;
  gap: 12rpx;
  max-width: 100%;
}

.mh-name {
  font-size: 35rpx;
  font-weight: 700;
  color: #1a1a1a;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mh-badge {
  font-size: 20rpx;
  font-weight: 600;
  color: #ffffff;
  background: #1a1a1a;
  padding: 4rpx 14rpx;
  border-radius: 8rpx;
  flex-shrink: 0;
}

.mh-profile-cta {
  margin-top: 12rpx;
  padding: 6rpx 18rpx;
  border-radius: 999rpx;
  background: #fdf6ec;
  color: #c98a3e;
  font-size: 22rpx;
  font-weight: 500;
}

.mh-phone {
  margin-top: 8rpx;
  font-size: 22rpx;
  color: #999999;
}

/* 积分 / 优惠券 / 余额 三列 */
.mh-stats {
  margin-top: 30rpx;
  padding-top: 26rpx;
  border-top: 1rpx solid #f3f3f3;
  display: grid;
  grid-template-columns: repeat(3, 1fr);
}

.mh-stat-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6rpx;
}

.mh-stat-link {
  text-decoration: none;
  color: inherit;
}

.mh-stat-hover {
  opacity: 0.78;
}

.mh-stat-num {
  font-size: 36rpx;
  font-weight: 800;
  color: #1a1a1a;
}

.mh-stat-label {
  font-size: 23rpx;
  color: #777777;
}

/* 手机号待验证提示条 */
.verify-banner {
  background: #ffffff;
  border: 1rpx solid #ffd6d6;
  border-radius: 24rpx;
  padding: 20rpx 26rpx;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
}

.verify-text {
  flex: 1;
  font-size: 23rpx;
  color: #595959;
  line-height: 1.45;
}

.verify-btn {
  padding: 10rpx 22rpx;
  border-radius: 999rpx;
  background: #1a1a1a;
  color: #ffffff;
  font-size: 22rpx;
  font-weight: 600;
  flex-shrink: 0;
}

/* 储值权益横幅卡 */
.promo-banner {
  border-radius: 28rpx;
  background: linear-gradient(115deg, #f8e9e8 0%, #f4d8d5 58%, #edd0c9 100%);
  padding: 28rpx 32rpx;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
}

.pb-left {
  display: flex;
  flex-direction: column;
  gap: 4rpx;
}

.pb-eyebrow {
  font-size: 20rpx;
  letter-spacing: 3rpx;
  color: #9c4a47;
  font-weight: 700;
}

.pb-title {
  font-size: 32rpx;
  font-weight: 800;
  color: #7a2626;
}

.pb-sub {
  font-size: 22rpx;
  color: #8c4d4a;
}

.pb-cta {
  padding: 12rpx 24rpx;
  border-radius: 999rpx;
  background: #9c2b35;
  color: #ffffff;
  font-size: 22rpx;
  font-weight: 600;
  flex-shrink: 0;
}

/* 我的功能 4x3 细线图标网格 */
.func-card {
  padding: 32rpx 18rpx 36rpx;
}

.func-title {
  display: block;
  font-size: 30rpx;
  font-weight: 700;
  color: #1a1a1a;
  padding: 0 14rpx 28rpx;
}

.func-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  row-gap: 36rpx;
  column-gap: 8rpx;
}

.func-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 14rpx;
}

.func-item:active {
  opacity: 0.7;
}

.func-label {
  font-size: 23rpx;
  color: #333333;
  font-weight: 500;
}

/* 12 个极简细线 SVG 图标 */
.my-line-icon {
  width: 44rpx;
  height: 44rpx;
  background-repeat: no-repeat;
  background-position: center;
  background-size: contain;
}

.icon-orders {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Crect x='5' y='4' width='14' height='16' rx='2'/%3E%3Cline x1='9' y1='9' x2='15' y2='9'/%3E%3Cline x1='9' y1='13' x2='13' y2='13'/%3E%3C/svg%3E");
}
.icon-coupons {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M3 9a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v2a2 2 0 0 0 0 4v2a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-2a2 2 0 0 0 0-4V9z'/%3E%3Cline x1='10' y1='7' x2='10' y2='17' stroke-dasharray='2 2'/%3E%3C/svg%3E");
}
.icon-recharge {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M5 10c0-3 3-5 7-5s7 2 7 5v6a4 4 0 0 1-4 4H9a4 4 0 0 1-4-4v-6z'/%3E%3Cpath d='M12 9v6'/%3E%3Cpath d='M9.5 11.5h5'/%3E%3C/svg%3E");
}
.icon-coupon-center {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M20 12v8H4v-8'/%3E%3Crect x='2' y='7' width='20' height='5' rx='1'/%3E%3Cline x1='12' y1='7' x2='12' y2='20'/%3E%3C/svg%3E");
}
.icon-park {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Crect x='3' y='10' width='18' height='7' rx='2'/%3E%3Cpath d='M5 10l2-4h10l2 4'/%3E%3Ccircle cx='7.5' cy='17' r='1.5'/%3E%3Ccircle cx='16.5' cy='17' r='1.5'/%3E%3C/svg%3E");
}
.icon-comment {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M12 2l2.6 5.4 6 .9-4.3 4.2 1 6-5.3-2.8-5.3 2.8 1-6L3.4 8.3l6-.9L12 2z'/%3E%3C/svg%3E");
}
.icon-invite {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2'/%3E%3Ccircle cx='9' cy='7' r='4'/%3E%3Cline x1='19' y1='8' x2='19' y2='14'/%3E%3Cline x1='22' y1='11' x2='16' y2='11'/%3E%3C/svg%3E");
}
.icon-address {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M12 21s-6-5.3-6-10a6 6 0 1 1 12 0c0 4.7-6 10-6 10z'/%3E%3Ccircle cx='12' cy='11' r='2'/%3E%3C/svg%3E");
}
.icon-ai {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M12 3l1.8 4.2L18 9l-4.2 1.8L12 15l-1.8-4.2L6 9l4.2-1.8L12 3z'/%3E%3C/svg%3E");
}
.icon-help {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Ccircle cx='12' cy='12' r='9'/%3E%3Cpath d='M9.5 9a2.5 2.5 0 0 1 5 0c0 1.8-2.5 2-2.5 4'/%3E%3Ccircle cx='12' cy='17' r='0.7' fill='%231a1a1a'/%3E%3C/svg%3E");
}
.icon-phone {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M22 16.9v3a2 2 0 0 1-2.2 2 19.8 19.8 0 0 1-8.6-3.1 19.5 19.5 0 0 1-6-6A19.8 19.8 0 0 1 2.1 4.2 2 2 0 0 1 4.1 2h3a2 2 0 0 1 2 1.7c.1 1 .4 1.9.7 2.8a2 2 0 0 1-.5 2.1L8.1 9.9a16 16 0 0 0 6 6l1.3-1.3a2 2 0 0 1 2.1-.5c.9.3 1.8.6 2.8.7a2 2 0 0 1 1.7 2.1z'/%3E%3C/svg%3E");
}
.icon-agreement {
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%231a1a1a' stroke-width='1.65' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z'/%3E%3Cpolyline points='14 2 14 8 20 8'/%3E%3Cline x1='8' y1='13' x2='16' y2='13'/%3E%3Cline x1='8' y1='17' x2='13' y2='17'/%3E%3C/svg%3E");
}

/* ==================== 弹窗样式 ==================== */
.confirm-modal {
  position: fixed;
  left: 0;
  right: 0;
  top: 0;
  bottom: 0;
  z-index: 12000;
  display: flex;
  align-items: center;
  justify-content: center;
}

.confirm-modal.phone-sheet {
  align-items: flex-end;
}

.modal-mask {
  position: absolute;
  left: 0;
  right: 0;
  top: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.54);
}

.phone-sheet-panel {
  position: relative;
  width: 100%;
  background: #ffffff;
  border-radius: 44rpx 44rpx 0 0;
  padding: 46rpx 40rpx calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
}

.modal-close {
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

.sheet-brand {
  display: flex;
  align-items: center;
  gap: 20rpx;
  margin-bottom: 22rpx;
}

.sheet-logo {
  width: 68rpx;
  height: 68rpx;
  border-radius: 20rpx;
  background: #1a1a1a;
  color: #ffffff;
  font-size: 23rpx;
  font-weight: 800;
  display: flex;
  align-items: center;
  justify-content: center;
}

.sheet-title {
  font-size: 34rpx;
  font-weight: 700;
  color: #1a1a1a;
}

.sheet-desc {
  display: block;
  font-size: 25rpx;
  color: #666666;
  line-height: 1.6;
  margin-bottom: 36rpx;
}

.phone-verification-btn {
  width: 100%;
  height: 92rpx;
  line-height: 92rpx;
  border-radius: 999rpx;
  background: #1a1a1a;
  color: #ffffff;
  font-size: 29rpx;
  font-weight: 700;
  border: none;
}

.phone-verification-btn::after {
  border: none;
}

.phone-verification-btn--muted {
  background: #8c8c8c;
}

.sheet-cancel {
  text-align: center;
  height: 76rpx;
  line-height: 76rpx;
  margin-top: 12rpx;
  font-size: 26rpx;
  color: #8c8c8c;
}

.sheet-agree-row {
  margin-top: 20rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10rpx;
  font-size: 22rpx;
  color: #777777;
}

.sheet-agree-box {
  width: 30rpx;
  height: 30rpx;
  border-radius: 50%;
  border: 2rpx solid #cccccc;
  display: flex;
  align-items: center;
  justify-content: center;
}

.sheet-agree-box--on {
  background: #1a1a1a;
  border-color: #1a1a1a;
}

.sheet-agree-check {
  font-size: 19rpx;
  color: #ffffff;
  font-weight: 700;
}

.sheet-agree-link {
  color: #1a1a1a;
  font-weight: 600;
}

/* 设置昵称弹窗 */
.modal-content {
  position: relative;
  width: 82%;
  max-width: 620rpx;
  background: #ffffff;
  border-radius: 32rpx;
  padding: 40rpx 36rpx 34rpx;
  box-sizing: border-box;
}

.modal-title {
  text-align: center;
  font-size: 34rpx;
  font-weight: 700;
  color: #1a1a1a;
  margin-bottom: 24rpx;
}

.input-container {
  background: #f6f6f6;
  border-radius: 18rpx;
  padding: 18rpx 24rpx;
  margin-bottom: 18rpx;
}

.nickname-input {
  width: 100%;
  font-size: 28rpx;
  color: #1a1a1a;
}

.tips-text {
  font-size: 23rpx;
  color: #d9383a;
  margin-bottom: 18rpx;
  text-align: center;
}

.modal-buttons {
  display: flex;
  gap: 18rpx;
  margin-top: 12rpx;
}

.modal-btn {
  flex: 1;
  height: 82rpx;
  line-height: 82rpx;
  border-radius: 999rpx;
  font-size: 27rpx;
  font-weight: 600;
  border: none;
}

.modal-btn::after {
  border: none;
}

.modal-btn.cancel {
  background: #f2f2f2;
  color: #595959;
}

.modal-btn.confirm {
  background: #1a1a1a;
  color: #ffffff;
}
</style>