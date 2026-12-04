<template>
  <view class="ai-chat-page">
    <!-- 顶部状态栏：用餐方式 + 桌号 + 新对话 -->
    <view class="top-bar">
      <view class="top-bar-inner">
        <view class="mode-switch">
          <view
            class="mode-pill"
            :class="{ 'mode-pill--active': diningMode === 'dine_in' }"
            @tap="setDiningMode('dine_in')"
          >堂食</view>
          <view
            class="mode-pill"
            :class="{ 'mode-pill--active': diningMode === 'take_out' }"
            @tap="setDiningMode('take_out')"
          >打包</view>
        </view>
        <view class="table-hint" v-if="diningMode === 'take_out'">
          <text class="table-value">打包自提</text>
          <text class="table-label"> · 免绑桌号</text>
        </view>
        <view class="table-hint" v-else-if="tableDisplay">
          <text class="table-label">桌号</text>
          <text class="table-value">{{ tableDisplay }}</text>
        </view>
        <view class="table-hint table-hint--weak" v-else @tap="scanAndBindTable">
          <text>未绑桌号 · </text>
          <text class="table-scan-link">扫码绑定</text>
        </view>
        <button class="btn-new-chat" size="mini" :disabled="sending || !canSend" @click="onNewChat">新对话</button>
      </view>

      <!-- 快捷配餐条件栏 -->
      <view class="pref-bar" v-if="canSend">
        <view class="pref-chip" @tap="cyclePartySize">人数 {{ prefPartySize }}人</view>
        <view class="pref-chip" @tap="cycleBudget">预算 ¥{{ prefBudgetYuan }}</view>
        <view
          class="pref-chip"
          :class="{ 'pref-chip--on': prefHasNonSpicy }"
          @tap="prefHasNonSpicy = !prefHasNonSpicy"
        >{{ prefHasNonSpicy ? '含不吃辣 ✓' : '含不吃辣' }}</view>
        <view
          class="pref-chip"
          :class="{ 'pref-chip--on': prefFitness }"
          @tap="prefFitness = !prefFitness"
        >{{ prefFitness ? '健身高蛋白 ✓' : '健身高蛋白' }}</view>
        <view class="pref-go" @tap="onQuickSolve">一键配餐</view>
      </view>
    </view>

    <!-- 对话与配餐方案区域 -->
    <scroll-view
      class="msg-scroll"
      scroll-y
      :scroll-into-view="scrollIntoView"
      scroll-with-animation
      :show-scrollbar="false"
      :enable-flex="true"
    >
      <view class="msg-list">
        <view
          v-for="m in messages"
          :key="m.id"
          :id="'msg-' + m.id"
          class="msg-row"
          :class="m.role === 'user' ? 'msg-row--user' : 'msg-row--assistant'"
        >
          <view v-if="m.role === 'assistant'" class="avatar ai-avatar">AI</view>
          <view class="bubble-wrap">
            <view v-if="m.role === 'user'" class="bubble bubble--user">
              <text class="bubble-text bubble-text--user" selectable>{{ m.text }}</text>
            </view>

            <view v-else class="bubble bubble--ai">
              <view v-if="m.loginHint" class="login-hint-bubble">
                <text class="bubble-text bubble-text--ai" selectable>{{ m.text }}</text>
                <button class="btn-login-inline" @tap="goLogin">去登录</button>
              </view>

              <template v-else>
                <!-- 方案汇总指标标签 -->
                <view v-if="m.planMeta && m.planMeta.length" class="plan-meta">
                  <view v-for="(chip, mi) in m.planMeta" :key="mi" class="plan-meta-chip">
                    <text class="plan-meta-label">{{ chip.label }}</text>
                    <text class="plan-meta-value">{{ chip.value }}</text>
                  </view>
                </view>

                <!-- 助手说明正文 -->
                <view class="ai-main-block" v-if="m.text">
                  <text class="bubble-text bubble-text--ai ai-bubble-main" selectable>{{ m.text }}</text>
                </view>

                <!-- 冲突协商快捷建议 -->
                <view v-if="m.conflictSuggestions && m.conflictSuggestions.length" class="conflict-actions">
                  <button
                    v-for="(sg, sgi) in m.conflictSuggestions"
                    :key="sgi"
                    class="btn-conflict-opt"
                    :disabled="sending"
                    @tap="onApplyConflictSuggestion(sg)"
                  >{{ sg.label }}</button>
                </view>

                <!-- 配餐菜品卡片（支持实时增减份数/删除） -->
                <view v-if="m.dishes && m.dishes.length" class="ai-dish-list">
                  <view
                    v-for="(d, di) in m.dishes"
                    :key="dishCardKey(d, di)"
                    class="ai-dish-card-wrap"
                    :class="{ 'ai-dish-card-wrap--zero': dishSliderQty(d) === 0 }"
                  >
                    <view class="classif-goods ai-dish-card" @tap="onDishCardTap(d)">
                      <view class="goods-image">
                        <image
                          class="real-img dish-card-cover"
                          :src="dishImageDisplaySrc(d)"
                          mode="aspectFill"
                          lazy-load
                        />
                      </view>
                      <view class="goods-Price">
                        <view class="goods-name">
                          <text class="Bold">{{ d.name }}</text>
                          <view class="dish-tags">
                            <text v-if="d.spice_level" class="dish-tag dish-tag--spice">{{ d.spice_level }}</text>
                            <text v-if="d.kitchen_note" class="dish-tag">{{ d.kitchen_note }}</text>
                          </view>
                          <text v-if="d.reason" class="Thinning">{{ d.reason }}</text>
                        </view>
                        <view class="unit-price">
                          <text class="Symbol">¥</text>
                          <text class="Unitprice">{{ d.priceMain }}</text>
                          <text class="unit" v-if="d.unit">/{{ d.unit }}</text>
                        </view>
                      </view>
                    </view>
                    <view class="dish-card-stepper-row" @tap.stop>
                      <text class="dish-card-stepper-sub">{{ dishLineSubtotalDisplay(d) }}</text>
                      <view class="dish-card-stepper-ctrl">
                        <view
                          class="stepper-btn"
                          :class="{ 'stepper-btn--disabled': dishSliderQty(d) <= 0 }"
                          @tap="onDishSliderDelta(m, di, -1)"
                        >−</view>
                        <text class="stepper-val">{{ dishSliderQty(d) }}</text>
                        <view
                          class="stepper-btn"
                          :class="{ 'stepper-btn--disabled': dishSliderQty(d) >= 99 }"
                          @tap="onDishSliderDelta(m, di, 1)"
                        >+</view>
                        <text class="stepper-del" @tap="onDishRemoveFromBubble(m, di)">删除</text>
                      </view>
                    </view>
                  </view>

                  <!-- 当前方案动态总计 -->
                  <view class="plan-live-total">
                    <text class="plan-live-total-label">当前已选 {{ activeDishCount(m) }} 份</text>
                    <text class="plan-live-total-val">合计 ¥{{ activeDishTotalDisplay(m) }}</text>
                  </view>
                </view>

                <!-- 方案操作按钮区 -->
                <view v-if="m.planId && m.dishes && m.dishes.length" class="plan-action-bar">
                  <button
                    class="btn-plan-primary"
                    :disabled="sending || ordering || activeDishCount(m) === 0"
                    @tap="onStartOrderFlow(m)"
                  >{{ ordering ? '校验中…' : '一键确认下单' }}</button>
                  <view class="plan-action-secondary-row">
                    <button
                      class="btn-plan-secondary"
                      :disabled="sending || ordering"
                      @tap="onSwapPlan(m.planId)"
                    >换一套方案</button>
                    <button
                      class="btn-plan-secondary"
                      :disabled="sending || ordering || activeDishCount(m) === 0"
                      @tap="onAddPlanToCart(m)"
                    >加入购物车</button>
                  </view>
                </view>

                <!-- 下单成功回执操作 -->
                <view v-if="m.orderNo" class="order-receipt-actions">
                  <button class="btn-plan-primary" @tap="goOrderDetail(m.orderNo)">查看订单 / 去支付</button>
                </view>
              </template>
            </view>
            <view v-if="m.role === 'assistant' && m.ts && !m.loginHint" class="msg-meta">{{ m.ts }}</view>
          </view>

          <view v-if="m.role === 'user'" class="avatar user-avatar">
            <image v-if="userAvatarUrl" class="user-avatar-img" :src="userAvatarUrl" mode="aspectFill" />
            <text v-else class="user-avatar-fallback">我</text>
          </view>
        </view>

        <view v-if="sending" id="msg-typing" class="msg-row msg-row--assistant">
          <view class="avatar ai-avatar">AI</view>
          <view class="bubble-wrap">
            <view class="bubble bubble--ai bubble--typing">
              <text class="typing-tip">正在结合菜品画像为您配餐</text>
              <text class="dot">·</text>
              <text class="dot">·</text>
              <text class="dot">·</text>
            </view>
          </view>
        </view>

        <view class="scroll-bottom-pad" id="chat-anchor"></view>
      </view>
    </scroll-view>

    <!-- 底部输入区 -->
    <view class="footer-area">
      <view class="quick-panel" :class="{ 'quick-panel--open': showQuickSuggest }">
        <view class="quick-panel-inner">
          <view class="quick-panel-title">试试这样说</view>
          <view
            v-for="(q, i) in quickPrompts"
            :key="i"
            class="quick-panel-item"
            :class="{ 'quick-panel-item--disabled': sending || !canSend }"
            @tap="onPickQuick(q)"
          >{{ q }}</view>
        </view>
      </view>
      <view class="composer-wrap">
        <view class="composer">
          <textarea
            class="composer-input"
            v-model="inputText"
            :maxlength="500"
            :disabled="sending || !canSend"
            :placeholder="activePlanId ? '继续微调：如「再便宜30元」「不要牛肉」「换一套」…' : '例如：3个人，1个不吃辣，预算200元，健身高蛋白…'"
            :show-confirm-bar="false"
            :cursor-spacing="24"
            :adjust-position="true"
            auto-height
            @focus="onComposerFocus"
            @blur="onComposerBlur"
            @confirm="onSend"
          />
          <button class="send-btn" type="primary" :disabled="sending || !canSend || !inputTrimmed" @click="onSend">
            {{ sending ? '配餐中' : '发送' }}
          </button>
        </view>
        <text class="composer-ai-footnote">基于门店实时菜单与菜品画像生成，下单前自动校价校库存</text>
      </view>
    </view>

    <!-- 下单前二次校验确认弹窗 -->
    <view v-if="confirmModalVisible && validatedDraft" class="draft-modal-mask" @tap="closeConfirmModal">
      <view class="draft-modal" @tap.stop>
        <view class="draft-modal-header">
          <text class="draft-modal-title">确认提交订单</text>
          <text class="draft-modal-badge">已通过校价校库存</text>
        </view>
        <view class="draft-modal-meta">
          <text class="draft-meta-item">方式：{{ diningMode === 'take_out' ? '打包自提' : '堂食 · ' + tableDisplay + '号桌' }}</text>
          <text class="draft-meta-item">人数：{{ prefPartySize }}人</text>
        </view>
        <scroll-view class="draft-item-scroll" scroll-y>
          <view v-for="(it, idx) in validatedDraftItems" :key="idx" class="draft-item-row">
            <view class="draft-item-left">
              <text class="draft-item-name">{{ it.name }}</text>
              <text v-if="it.spice_level" class="draft-item-spice">{{ it.spice_level }}</text>
            </view>
            <text class="draft-item-qty">x{{ it.quantity }}</text>
            <text class="draft-item-price">¥{{ formatMoney((it.subtotal_fen || 0) / 100) }}</text>
          </view>
        </scroll-view>
        <view class="draft-remark-wrap">
          <text class="draft-remark-label">后厨备注（选填）</text>
          <input
            class="draft-remark-input"
            v-model="orderRemark"
            maxlength="80"
            placeholder="例如：少盐、不要香菜、烤嫩一点"
          />
        </view>
        <view class="draft-total-bar">
          <text class="draft-total-label">实付估算</text>
          <text class="draft-total-amount">¥{{ formatMoney((validatedDraft.price_total_fen || 0) / 100) }}</text>
        </view>
        <view class="draft-modal-actions">
          <button class="btn-draft-cancel" :disabled="submittingOrder" @tap="closeConfirmModal">再调整</button>
          <button class="btn-draft-submit" :disabled="submittingOrder" @tap="onConfirmSubmitOrder">
            {{ submittingOrder ? '提交中…' : '确认下单' }}
          </button>
        </view>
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
import { requestUtil, getBaseUrl } from '../../utils/requestUtil.js';
import { subscribeMenuCatalogChanged } from '../../utils/menuCatalogSocket.js';
import { DISH_CACHE_KEY, DISH_CACHE_TIME_KEY } from '../../config/perf.js';
import { dishSoldOut } from '../../utils/dishSale.js';
import { staticUrl } from '../../utils/staticAssetUrl.js';
import { dishImageUrlList } from '../../utils/imageUrl.js';

const app = getApp();
const STORAGE_PREFIX = 'ai_smart_dining_v3_';
const MAX_STORED_MESSAGES = 60;
const DEFAULT_DISH_IMAGE = staticUrl('images/default-avatar.png');
const BUDGET_PRESETS = [80, 120, 180, 240, 320, 500];

function storageKey(openid) {
  return STORAGE_PREFIX + (openid || 'guest');
}

function nowTimeStr() {
  const d = new Date();
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
}

function formatMoney(n) {
  const num = Number(n);
  if (!Number.isFinite(num)) return '0';
  const s = num.toFixed(2);
  return s.replace(/\.00$/, '').replace(/(\.\d)0$/, '$1');
}

function parseChinesePromptToConstraints(prompt, fallback) {
  const text = String(prompt || '').trim();
  let partySize = fallback.partySize || 2;
  let budgetYuan = fallback.budgetYuan || 160;
  let nonSpicyCount = fallback.hasNonSpicy ? 1 : 0;
  let fitness = !!fallback.fitness;
  let strategy = fitness ? 'high_protein' : 'balanced';
  const dislikes = [];

  // 人数解析：如「3个人」「4位」「两人」「一家三口」
  const cnNumMap = { 一: 1, 两: 2, 二: 2, 三: 3, 四: 4, 五: 5, 六: 6, 七: 7, 八: 8, 九: 9, 十: 10 };
  const digitParty = text.match(/(\d{1,2})\s*(?:个?人|位|口)/);
  if (digitParty) {
    const p = parseInt(digitParty[1], 10);
    if (p >= 1 && p <= 20) partySize = p;
  } else {
    const cnParty = text.match(/([一两二三四五六七八九十])\s*(?:个?人|位|口)/);
    if (cnParty && cnNumMap[cnParty[1]]) {
      partySize = cnNumMap[cnParty[1]];
    }
  }

  // 预算解析：如「预算200」「150元以内」「200块」
  const budgetHit =
    text.match(/预算\D{0,4}(\d{2,4})/) ||
    text.match(/(\d{2,4})\s*(?:元|块|rmb|以内|左右)/i);
  if (budgetHit) {
    const b = parseInt(budgetHit[1], 10);
    if (b >= 20 && b <= 5000) budgetYuan = b;
  }

  // 辣度解析
  if (/全员不辣|都不吃辣|全免辣|全要不辣|完全不辣/.test(text)) {
    nonSpicyCount = partySize;
  } else {
    const nsHit = text.match(/(\d{1,2}|[一两二三四五])\s*(?:个?人|位)?\s*(?:不吃辣|免辣|不能吃辣)/);
    if (nsHit) {
      const rawN = nsHit[1];
      const n = /^\d+$/.test(rawN) ? parseInt(rawN, 10) : (cnNumMap[rawN] || 1);
      nonSpicyCount = Math.min(partySize, Math.max(1, n));
    } else if (/不吃辣|免辣|不要辣|不太辣|清淡/.test(text)) {
      nonSpicyCount = Math.max(1, nonSpicyCount);
    }
  }

  // 忌口/排除
  const dislikeRe = /(?:不要|不吃|忌口|去掉|别放)([\u4e00-\u9fa5]{1,5})/g;
  let dm;
  while ((dm = dislikeRe.exec(text)) !== null) {
    const kw = (dm[1] || '').trim();
    if (kw && !/辣|太贵|太油/.test(kw) && !dislikes.includes(kw)) {
      dislikes.push(kw);
    }
  }

  // 健身/高蛋白/夜宵/省钱策略
  if (/健身|减脂|增肌|高蛋白|低脂|控卡/.test(text)) {
    fitness = true;
    strategy = 'high_protein';
  } else if (/性价比|省钱|实惠|划算/.test(text)) {
    strategy = 'budget_first';
  } else if (/宵夜|夜宵|喝酒|下酒/.test(text)) {
    strategy = 'late_night_pub';
  }

  const members = [];
  for (let i = 1; i <= partySize; i++) {
    members.push({
      diner_id: `P${i}`,
      alias: `顾客${i}`,
      is_non_spicy: i <= nonSpicyCount,
      portion_target: 'normal',
      join_shared_dishes: true,
      disliked_ingredients: i === 1 && dislikes.length ? dislikes : [],
      verified_allergens: [],
      fitness_goals: fitness ? ['high_protein'] : [],
    });
  }

  return {
    party_size: partySize,
    budget_fen: budgetYuan * 100,
    strategy,
    table_goals: fitness ? ['fitness'] : [],
    members,
    nonSpicyCount,
    fitness,
  };
}

function mapLineItemsToDishCards(lineItems) {
  if (!Array.isArray(lineItems)) return [];
  return lineItems.map((it) => {
    const unitYuan = (Number(it.unit_price_fen) || 0) / 100;
    const qty = Math.max(1, Math.round(Number(it.quantity) || 1));
    return {
      dish_id: it.dish_id,
      id: it.dish_id,
      name: it.name || '菜品',
      image: it.image || '',
      unit: it.unit || '份',
      unit_price_fen: Number(it.unit_price_fen) || 0,
      priceMain: formatMoney(unitYuan),
      quantity: qty,
      sliderQty: qty,
      spice_level: it.spice_level || '',
      kitchen_note: it.kitchen_note || '',
      allocated_to: Array.isArray(it.allocated_to) ? it.allocated_to : [],
      reason: it.reason || '',
    };
  });
}

function buildPlanMetaChips(plan, partySize, budgetFen) {
  const chips = [];
  if (partySize) chips.push({ label: '人数', value: `${partySize}人` });
  if (budgetFen) chips.push({ label: '预算', value: `¥${formatMoney(budgetFen / 100)}` });
  if (plan && plan.price_total_fen != null) {
    chips.push({ label: '方案合计', value: `¥${formatMoney(plan.price_total_fen / 100)}` });
  }
  if (plan && plan.remaining_budget_fen != null && plan.remaining_budget_fen >= 0) {
    chips.push({ label: '结余', value: `¥${formatMoney(plan.remaining_budget_fen / 100)}` });
  }
  return chips;
}

export default {
  data() {
    return {
      shopping_card: [],
      messages: [],
      msgId: 0,
      inputText: '',
      sending: false,
      ordering: false,
      submittingOrder: false,
      scrollIntoView: '',
      canSend: false,
      table_number: '',
      diningMode: 'dine_in',
      inputFocused: false,
      userAvatarUrl: '',
      // 快捷配餐偏好
      prefPartySize: 2,
      prefBudgetYuan: 160,
      prefHasNonSpicy: false,
      prefFitness: false,
      // Plan 2 会话状态
      sessionId: '',
      sessionRevision: 1,
      activePlanId: '',
      // 下单确认弹窗状态
      confirmModalVisible: false,
      validatedDraft: null,
      validatedDraftItems: [],
      orderRemark: '',
      quickPrompts: [
        '3个人，1个不吃辣，预算200以内',
        '2人健身减脂高蛋白，预算150',
        '再便宜30元',
        '不要牛肉，换一套方案',
      ],
      showForceLoginSheet: false,
    };
  },
  computed: {
    inputTrimmed() {
      return (this.inputText || '').trim();
    },
    tableDisplay() {
      return this.table_number && String(this.table_number).trim() ? String(this.table_number).trim() : '';
    },
    showQuickSuggest() {
      if (!this.canSend || this.sending) return false;
      if (!this.inputFocused) return false;
      return !this.inputText || this.inputText.length === 0;
    },
  },
  onLoad() {
    this.refreshTable();
    this.syncLoginUi();
    this._unsubMenuCatalog = subscribeMenuCatalogChanged((payload) => {
      if (!payload || payload.type !== 'dish_catalog_changed') return;
      try {
        wx.removeStorageSync(DISH_CACHE_KEY);
        wx.removeStorageSync(DISH_CACHE_TIME_KEY);
      } catch (e) {}
    });
  },
  onUnload() {
    if (this._unsubMenuCatalog) {
      this._unsubMenuCatalog();
      this._unsubMenuCatalog = null;
    }
  },
  onShow() {
    this.showForceLoginSheet = false;
    this.refreshTable();
    this.syncLoginUi();
  },
  methods: {
    formatMoney,
    runSubmitAuth(actionFn, options = {}) {
      if (this.$refs.authSheet && typeof this.$refs.authSheet.runSubmitAuth === 'function') {
        return this.$refs.authSheet.runSubmitAuth(actionFn, options);
      }
      if (typeof actionFn === 'function') actionFn();
      return true;
    },
    onForceLoginSuccess() {
      this.showForceLoginSheet = false;
      this.syncLoginUi();
    },
    dishCardKey(d, di) {
      return d && d.dish_id != null ? `dish-${d.dish_id}-${di}` : `dish-i-${di}`;
    },
    setDiningMode(mode) {
      this.diningMode = mode === 'take_out' ? 'take_out' : 'dine_in';
    },
    cyclePartySize() {
      this.prefPartySize = this.prefPartySize >= 8 ? 1 : this.prefPartySize + 1;
    },
    cycleBudget() {
      const idx = BUDGET_PRESETS.findIndex((x) => x >= this.prefBudgetYuan);
      this.prefBudgetYuan = BUDGET_PRESETS[(idx + 1) % BUDGET_PRESETS.length];
    },
    refreshTable() {
      const n = app.getStorageWithExpiry('table_number');
      this.table_number = n != null && n !== '' ? String(n).trim() : '';
    },
    resolveShopId() {
      const stored = wx.getStorageSync('mp_current_shop_id');
      const n = Number(stored);
      return Number.isFinite(n) && n > 0 ? n : undefined;
    },
    dishImageDisplaySrc(d) {
      if (!d || !d.image) return DEFAULT_DISH_IMAGE;
      const u = dishImageUrlList(String(d.image).trim());
      return u && String(u).trim() ? u : DEFAULT_DISH_IMAGE;
    },
    dishSliderQty(d) {
      if (!d) return 0;
      const q = d.sliderQty != null ? Number(d.sliderQty) : Number(d.quantity || 1);
      return Number.isFinite(q) ? Math.max(0, Math.min(99, Math.round(q))) : 1;
    },
    dishLineSubtotalDisplay(d) {
      const q = this.dishSliderQty(d);
      const unitYuan = (Number(d && d.unit_price_fen) || 0) / 100;
      if (q <= 0) return '已移除';
      return `小计 ¥${formatMoney(unitYuan * q)}`;
    },
    activeDishCount(m) {
      if (!m || !Array.isArray(m.dishes)) return 0;
      return m.dishes.reduce((sum, d) => sum + this.dishSliderQty(d), 0);
    },
    activeDishTotalDisplay(m) {
      if (!m || !Array.isArray(m.dishes)) return '0';
      const fen = m.dishes.reduce((sum, d) => sum + (Number(d.unit_price_fen) || 0) * this.dishSliderQty(d), 0);
      return formatMoney(fen / 100);
    },
    onDishSliderDelta(m, di, delta) {
      const mi = this.messages.findIndex((x) => x.id === m.id);
      if (mi < 0 || !this.messages[mi].dishes || !this.messages[mi].dishes[di]) return;
      const cur = this.dishSliderQty(this.messages[mi].dishes[di]);
      const next = Math.max(0, Math.min(99, cur + delta));
      this.$set(this.messages[mi].dishes[di], 'sliderQty', next);
      this.messages = this.messages.slice();
      this.persistHistory();
    },
    onDishRemoveFromBubble(m, di) {
      const mi = this.messages.findIndex((x) => x.id === m.id);
      if (mi < 0 || !this.messages[mi].dishes) return;
      const next = this.messages[mi].dishes.filter((_, idx) => idx !== di);
      this.$set(this.messages[mi], 'dishes', next);
      this.messages = this.messages.slice();
      this.persistHistory();
    },
    onDishCardTap() {
      wx.switchTab({ url: '/pages/home-page/page' });
    },
    syncLoginUi() {
      if (this.sending) return;
      this.refreshUserAvatar();
      this.canSend = true;
      this.messages = this.messages.filter((m) => !m.loginHint);
      const isLogged = app && typeof app.isExplicitlyLoggedIn === 'function'
        ? app.isExplicitlyLoggedIn()
        : Boolean(app && app.globalData && app.globalData.isLogin && app.globalData.openid);
      if (isLogged && !this._loadedUserHistoryOnce) {
        if (this.loadHistory()) {
          this._loadedUserHistoryOnce = true;
        }
      }
      if (this.messages.length === 0) {
        this.pushAssistant({
          text: '您好！我是智能配餐助手。直接告诉我人数、口味（如不吃辣/忌口/健身）和预算，或点上方「一键配餐」，我会结合门店菜品画像为您生成可一键下单的配餐方案。',
        });
      }
    },
    refreshUserAvatar() {
      const u = app.globalData.userInfo || wx.getStorageSync('userInfo') || {};
      const raw = u && u.avatar ? String(u.avatar).trim() : '';
      if (!raw) {
        this.userAvatarUrl = '';
        return;
      }
      if (/^https?:\/\//i.test(raw)) {
        this.userAvatarUrl = raw;
      } else {
        const base = String(getBaseUrl() || '').replace(/\/$/, '');
        this.userAvatarUrl = base ? `${base}/${raw.replace(/^\/+/, '')}` : raw;
      }
    },
    goLogin() {
      wx.switchTab({ url: '/pages/my/my' });
    },
    nextMsgId() {
      this.msgId += 1;
      return this.msgId;
    },
    persistHistory() {
      const openid = app.globalData.openid || wx.getStorageSync('openid');
      if (!openid || !this.canSend) return;
      try {
        wx.setStorageSync(
          storageKey(openid),
          JSON.stringify({
            msgId: this.msgId,
            sessionId: this.sessionId,
            sessionRevision: this.sessionRevision,
            activePlanId: this.activePlanId,
            prefPartySize: this.prefPartySize,
            prefBudgetYuan: this.prefBudgetYuan,
            prefHasNonSpicy: this.prefHasNonSpicy,
            prefFitness: this.prefFitness,
            messages: this.messages.filter((m) => !m.loginHint).slice(-MAX_STORED_MESSAGES),
          })
        );
      } catch (e) {}
    },
    loadHistory() {
      const openid = app.globalData.openid || wx.getStorageSync('openid');
      if (!openid) return false;
      try {
        const raw = wx.getStorageSync(storageKey(openid));
        if (!raw) return false;
        const data = typeof raw === 'string' ? JSON.parse(raw) : raw;
        if (!data || !Array.isArray(data.messages) || !data.messages.length) return false;
        this.messages = data.messages;
        this.msgId = data.msgId || this.messages.reduce((max, x) => Math.max(max, x.id || 0), 0);
        this.sessionId = data.sessionId || '';
        this.sessionRevision = data.sessionRevision || 1;
        this.activePlanId = data.activePlanId || '';
        if (data.prefPartySize) this.prefPartySize = data.prefPartySize;
        if (data.prefBudgetYuan) this.prefBudgetYuan = data.prefBudgetYuan;
        this.prefHasNonSpicy = !!data.prefHasNonSpicy;
        this.prefFitness = !!data.prefFitness;
        return true;
      } catch (e) {
        return false;
      }
    },
    pushUser(text) {
      this.messages.push({ id: this.nextMsgId(), role: 'user', text: String(text || '') });
      this.messages = this.messages.slice();
      this.persistHistory();
    },
    pushAssistant(payload) {
      this.messages.push({
        id: this.nextMsgId(),
        role: 'assistant',
        text: payload.text || '',
        dishes: Array.isArray(payload.dishes) ? payload.dishes : [],
        planMeta: Array.isArray(payload.planMeta) ? payload.planMeta : null,
        planId: payload.planId || '',
        sessionId: payload.sessionId || '',
        conflictSuggestions: Array.isArray(payload.conflictSuggestions) ? payload.conflictSuggestions : [],
        orderNo: payload.orderNo || '',
        ts: nowTimeStr(),
      });
      this.messages = this.messages.slice();
      this.persistHistory();
      this.$nextTick(() => this.scrollToBottom());
    },
    scrollToBottom() {
      const snap = () => {
        this.scrollIntoView = '';
        this.$nextTick(() => {
          this.scrollIntoView = 'chat-anchor';
        });
      };
      snap();
      setTimeout(snap, 120);
      setTimeout(snap, 360);
    },
    onComposerFocus() {
      if (this._quickBlurTimer) {
        clearTimeout(this._quickBlurTimer);
        this._quickBlurTimer = null;
      }
      this.inputFocused = true;
    },
    onComposerBlur() {
      if (this._quickBlurTimer) clearTimeout(this._quickBlurTimer);
      this._quickBlurTimer = setTimeout(() => {
        this.inputFocused = false;
        this._quickBlurTimer = null;
      }, 220);
    },
    onPickQuick(q) {
      if (this.sending || !this.canSend) return;
      this.inputText = q;
      this.inputFocused = false;
      this.$nextTick(() => this.onSend());
    },
    scanAndBindTable(onBound) {
      app.scanCode({
        onSuccess: (res) => {
          const raw = [res && res.path, res && res.result].filter(Boolean).join(' ');
          const hit = String(raw).match(/(?:number|table_number)=([A-Za-z0-9_-]+)/i) || String(raw).match(/\b(\d{1,6})\b/);
          if (!hit) {
            wx.showToast({ title: '未识别到桌号', icon: 'none' });
            return;
          }
          const table = String(hit[1]);
          this.table_number = table;
          this.diningMode = 'dine_in';
          wx.setStorageSync('table_number', table);
          app.setStorageWithExpiry('table_number', table);
          wx.showToast({ title: `已绑定桌号 ${table}`, icon: 'success' });
          if (typeof onBound === 'function') onBound(table);
        },
        onFail: () => {
          wx.showToast({ title: '未完成扫码', icon: 'none' });
        },
      });
    },
    onQuickSolve() {
      if (this.sending || !this.canSend) return;
      const parts = [`${this.prefPartySize}个人`, `预算${this.prefBudgetYuan}元`];
      if (this.prefHasNonSpicy) parts.push('有1人不吃辣');
      if (this.prefFitness) parts.push('健身高蛋白');
      this.inputText = parts.join('，');
      // 一键配餐按当前快捷栏条件重新建会话求解
      this.sessionId = '';
      this.activePlanId = '';
      this.$nextTick(() => this.onSend());
    },
    onSend() {
      const prompt = this.inputTrimmed;
      if (!prompt || this.sending || !this.canSend) return;
      this.runSubmitAuth(
        () => this._doSendPrompt(prompt),
        {
          loginTitle: '请先微信登录后智能配餐',
          phoneTitle: '绑定手机号同步会员权益',
          skipPhoneText: '暂不绑定，继续智能配餐',
        }
      );
    },
    async _doSendPrompt(prompt) {
      if (!prompt || this.sending) return;

      // 若用户直接输入「确认下单」，触发最近一次有效方案的下单校验流程
      if (/^(确认下单|直接下单|就这些下单|提交订单)$/.test(prompt)) {
        this.inputText = '';
        const latestPlanMsg = [...this.messages].reverse().find((x) => x.planId && x.dishes && x.dishes.length);
        if (latestPlanMsg) {
          this.onStartOrderFlow(latestPlanMsg);
        } else {
          this.pushAssistant({ text: '当前还没有生成的配餐方案，请先告诉我人数和预算为您配餐。' });
        }
        return;
      }

      this.pushUser(prompt);
      this.inputText = '';
      this.sending = true;
      this.$nextTick(() => this.scrollToBottom());

      try {
        this.refreshTable();
        if (this.activePlanId && this.sessionId) {
          await this.adjustCurrentPlan({ natural_language_patch: prompt });
        } else {
          await this.createSessionAndSolve(prompt);
        }
      } catch (e) {
        console.error('smartDining error', e);
        this.pushAssistant({ text: '网络或服务异常，请稍后重试。' });
      } finally {
        this.sending = false;
        this.$nextTick(() => this.scrollToBottom());
      }
    },
    async createSessionAndSolve(prompt) {
      const parsed = parseChinesePromptToConstraints(prompt, {
        partySize: this.prefPartySize,
        budgetYuan: this.prefBudgetYuan,
        hasNonSpicy: this.prefHasNonSpicy,
        fitness: this.prefFitness,
      });
      this.prefPartySize = parsed.party_size;
      this.prefBudgetYuan = Math.round(parsed.budget_fen / 100);
      this.prefHasNonSpicy = parsed.nonSpicyCount > 0;
      this.prefFitness = parsed.fitness;

      const sessionRes = await requestUtil({
        url: '/api/v1/ai/dining-sessions',
        method: 'POST',
        data: {
          shop_id: this.resolveShopId(),
          table_number: this.diningMode === 'take_out' ? '666' : (this.tableDisplay || 'A01'),
          dining_mode: this.diningMode,
          party_size: parsed.party_size,
          budget_fen: parsed.budget_fen,
          strategy: parsed.strategy,
          table_goals: parsed.table_goals,
          members: parsed.members,
        },
        showLoading: false,
      });

      if (!sessionRes || sessionRes.code !== 0 || !sessionRes.data || !sessionRes.data.session) {
        this.pushAssistant({ text: (sessionRes && sessionRes.msg) || '创建配餐会话失败，请重试。' });
        return;
      }

      const sess = sessionRes.data.session;
      this.sessionId = sess.session_id;
      this.sessionRevision = sess.revision || 1;
      await this.solveForSession(sess.session_id, parsed.strategy, parsed.party_size, parsed.budget_fen);
    },
    async solveForSession(sessionId, strategy, partySize, budgetFen) {
      const qs = `session_id=${encodeURIComponent(sessionId)}` + (strategy ? `&strategy=${encodeURIComponent(strategy)}` : '');
      const solveRes = await requestUtil({
        url: `/api/v1/ai/meal-plans:solve?${qs}`,
        method: 'POST',
        showLoading: false,
      });
      if (!solveRes || solveRes.code !== 0 || !solveRes.data) {
        this.pushAssistant({ text: (solveRes && solveRes.msg) || '配餐计算失败，请稍后重试。' });
        return;
      }
      this.renderMealPlanResponse(solveRes.data, partySize, budgetFen);
    },
    async adjustCurrentPlan(patchBody) {
      const res = await requestUtil({
        url: `/api/v1/ai/meal-plans/${encodeURIComponent(this.activePlanId)}:adjust`,
        method: 'POST',
        data: patchBody,
        showLoading: false,
      });
      if (!res || res.code !== 0 || !res.data) {
        // 若旧会话已过期，自动按当前文字重建会话求解
        if (patchBody && patchBody.natural_language_patch) {
          this.sessionId = '';
          this.activePlanId = '';
          await this.createSessionAndSolve(patchBody.natural_language_patch);
          return;
        }
        this.pushAssistant({ text: (res && res.msg) || '调整方案失败，请重试。' });
        return;
      }
      const plan = res.data;
      if (plan.revision) this.sessionRevision = plan.revision;
      this.renderMealPlanResponse(plan, this.prefPartySize, (plan.price_total_fen || 0) + Math.max(0, plan.remaining_budget_fen || 0));
    },
    renderMealPlanResponse(plan, partySize, budgetFen) {
      if (!plan.feasible) {
        const conflict = plan.conflict_details || {};
        const msg = conflict.message || '当前条件下暂无法生成可行配餐方案，请适当放宽预算或调整忌口条件。';
        const suggestions = Array.isArray(conflict.suggestions) ? conflict.suggestions : [];
        this.pushAssistant({
          text: msg,
          conflictSuggestions: suggestions,
        });
        return;
      }

      this.activePlanId = plan.plan_id || '';
      const dishes = mapLineItemsToDishCards(plan.line_items);
      const summary = plan.allocation_summary || {};
      const notes = [];
      if (summary.non_spicy_diners_coverage) notes.push(`• ${summary.non_spicy_diners_coverage}`);
      if (summary.fitness_goal_alignment) notes.push(`• ${summary.fitness_goal_alignment}`);
      if (!notes.length) notes.push('已根据门店实时菜单与菜品画像为您生成以下方案，您可以直接增减份数，确认后一键下单：');

      this.pushAssistant({
        text: notes.join('\n'),
        dishes,
        planMeta: buildPlanMetaChips(plan, partySize, budgetFen),
        planId: plan.plan_id,
        sessionId: plan.session_id || this.sessionId,
      });
    },
    async onApplyConflictSuggestion(sg) {
      if (!sg || this.sending || !this.sessionId) return;
      this.sending = true;
      try {
        if (sg.action === 'INCREASE_BUDGET' && sg.suggested_budget_fen) {
          this.prefBudgetYuan = Math.ceil(sg.suggested_budget_fen / 100);
          await requestUtil({
            url: `/api/v1/ai/dining-sessions/${encodeURIComponent(this.sessionId)}`,
            method: 'PATCH',
            data: {
              expected_revision: this.sessionRevision,
              budget_fen: sg.suggested_budget_fen,
            },
            showLoading: false,
          });
          this.sessionRevision += 1;
          await this.solveForSession(this.sessionId, this.prefFitness ? 'high_protein' : 'balanced', this.prefPartySize, sg.suggested_budget_fen);
        } else {
          await this.solveForSession(this.sessionId, 'budget_first', this.prefPartySize, this.prefBudgetYuan * 100);
        }
      } catch (e) {
        wx.showToast({ title: '调整失败，请重试', icon: 'none' });
      } finally {
        this.sending = false;
      }
    },
    async onSwapPlan(planId) {
      if (this.sending || !planId) return;
      this.activePlanId = planId;
      this.sending = true;
      try {
        await this.adjustCurrentPlan({ natural_language_patch: '换一套' });
      } finally {
        this.sending = false;
      }
    },
    /** 完整方案 2 下单链路 Step 1 + 2：同步桌号 -> 创建草稿（含用户份数修改服务端重算）-> 二次校价校库存 -> 弹确认单 */
    onStartOrderFlow(msg) {
      if (this.ordering || this.sending) return;
      this.runSubmitAuth(
        () => this._doStartOrderFlow(msg),
        {
          loginTitle: '请先微信登录后校验下单',
          phoneTitle: this.diningMode === 'dine_in' ? '绑定手机号享先吃后付' : '绑定手机号同步会员权益',
          allowSkipPhone: this.diningMode !== 'dine_in',
          skipPhoneText: '暂不绑定，继续下单',
        }
      );
    },
    async _doStartOrderFlow(msg) {
      if (this.ordering || this.sending) return;
      this.refreshTable();

      if (this.diningMode === 'dine_in' && !this.tableDisplay) {
        wx.showModal({
          title: '堂食需绑定桌号',
          content: '请先扫描餐桌二维码绑定桌号，或切换为顶部「打包」自提下单。',
          confirmText: '去扫码',
          cancelText: '改用打包',
          success: (r) => {
            if (r.confirm) {
              this.scanAndBindTable(() => this.onStartOrderFlow(msg));
            } else if (r.cancel) {
              this.diningMode = 'take_out';
              this.onStartOrderFlow(msg);
            }
          },
        });
        return;
      }

      const selectedItems = (msg.dishes || [])
        .filter((d) => this.dishSliderQty(d) > 0)
        .map((d) => ({
          dish_id: d.dish_id,
          quantity: this.dishSliderQty(d),
          spice_level: d.spice_level || '',
          kitchen_note: d.kitchen_note || '',
          allocated_to: d.allocated_to || [],
          reason: d.reason || '',
        }));

      if (!selectedItems.length) {
        wx.showToast({ title: '请至少保留一道菜品', icon: 'none' });
        return;
      }

      const targetSessionId = msg.sessionId || this.sessionId;
      const targetTable = this.diningMode === 'take_out' ? '666' : this.tableDisplay;

      this.ordering = true;
      try {
        // 若堂食桌号或用餐方式变更，先同步到会话
        if (targetSessionId) {
          const patchRes = await requestUtil({
            url: `/api/v1/ai/dining-sessions/${encodeURIComponent(targetSessionId)}`,
            method: 'PATCH',
            data: {
              table_number: targetTable,
              dining_mode: this.diningMode,
            },
            showLoading: false,
          });
          if (patchRes && patchRes.code === 0 && patchRes.data && patchRes.data.revision) {
            this.sessionRevision = patchRes.data.revision;
          }
        }

        // Step 1: 创建订单草稿（服务端实时重算单价与总价）
        const draftRes = await requestUtil({
          url: '/api/v1/ai/order-drafts',
          method: 'POST',
          data: {
            plan_id: msg.planId,
            session_id: targetSessionId,
            table_number: targetTable,
            dining_mode: this.diningMode,
            items: selectedItems,
          },
          showLoading: true,
          loadingText: '核对菜单与价格…',
        });

        if (!draftRes || draftRes.code !== 0 || !draftRes.data || !draftRes.data.draft_id) {
          wx.showToast({ title: (draftRes && draftRes.msg) || '生成订单草稿失败', icon: 'none' });
          return;
        }

        const draftId = draftRes.data.draft_id;

        // Step 2: 二次校价、校库存、校在售状态
        const valRes = await requestUtil({
          url: `/api/v1/ai/order-drafts/${encodeURIComponent(draftId)}:validate`,
          method: 'POST',
          showLoading: true,
          loadingText: '校验实时库存…',
        });

        if (!valRes || valRes.code !== 0 || !valRes.data) {
          wx.showToast({ title: (valRes && valRes.msg) || '订单校验失败', icon: 'none' });
          return;
        }

        const checked = valRes.data;
        if (checked.validation_status !== 'PASSED') {
          const reasonMap = {
            EXPIRED: '草稿已过期，请重新生成方案',
            PRICE_CHANGED: '门店菜品价格刚刚更新，请重新生成方案获取最新报价',
            OUT_OF_STOCK: '部分菜品刚刚售罄或库存不足，请换一套方案',
            UPSTREAM_UNAVAILABLE: '门店菜单服务暂不可用，请稍后重试',
          };
          wx.showToast({
            title: reasonMap[checked.validation_status] || '菜单状态已变动，请重新配餐',
            icon: 'none',
            duration: 2800,
          });
          return;
        }

        let itemsParsed = [];
        try {
          itemsParsed = JSON.parse(checked.items_snapshot_json || '[]');
        } catch (e) {
          itemsParsed = selectedItems;
        }
        this.validatedDraft = checked;
        this.validatedDraftItems = Array.isArray(itemsParsed) ? itemsParsed : [];
        this.orderRemark = '';
        this.confirmModalVisible = true;
      } catch (e) {
        console.error('order draft flow failed', e);
        wx.showToast({ title: '网络异常，请重试', icon: 'none' });
      } finally {
        this.ordering = false;
      }
    },
    closeConfirmModal() {
      if (this.submittingOrder) return;
      this.confirmModalVisible = false;
    },
    /** 完整方案 2 下单链路 Step 3：用户显式确认 -> 带幂等键提交正式订单 -> 跳转订单详情/支付页 */
    onConfirmSubmitOrder() {
      if (this.submittingOrder || !this.validatedDraft) return;
      this.runSubmitAuth(
        () => this._doConfirmSubmitOrder(),
        {
          loginTitle: '请先微信登录后提交订单',
          phoneTitle: this.diningMode === 'dine_in' ? '绑定手机号享先吃后付' : '绑定手机号同步会员权益',
          allowSkipPhone: this.diningMode !== 'dine_in',
          skipPhoneText: '暂不绑定，确认提交订单',
        }
      );
    },
    async _doConfirmSubmitOrder() {
      if (this.submittingOrder || !this.validatedDraft) return;
      this.submittingOrder = true;
      const draftId = this.validatedDraft.draft_id;
      const modeLabel = this.diningMode === 'take_out' ? '打包' : '堂食';
      const targetTable = this.diningMode === 'take_out' ? '666' : this.tableDisplay;
      const idempotencyKey = `mp_${draftId}_${Date.now()}`;

      try {
        const res = await requestUtil({
          url: '/api/v1/ai/orders',
          method: 'POST',
          data: {
            draft_id: draftId,
            idempotency_key: idempotencyKey,
            dineInOrTakeOut: modeLabel,
            table_number: targetTable,
            remark: (this.orderRemark || '').trim(),
          },
          showLoading: true,
          loadingText: '正在提交订单…',
        });

        if (!res || res.code !== 0 || !res.data || !res.data.order_no) {
          wx.showModal({
            title: '下单未完成',
            content: (res && res.msg) || '订单创建失败，请检查桌台状态或重新配餐。',
            showCancel: false,
          });
          return;
        }

        const order = res.data;
        this.confirmModalVisible = false;
        this.validatedDraft = null;
        this.validatedDraftItems = [];

        this.pushAssistant({
          text: `下单成功！\n订单号：${order.order_no}\n用餐方式：${modeLabel}${modeLabel === '堂食' ? `（${order.table_number || targetTable}号桌）` : ''}\n订单金额：¥${formatMoney(order.sett_amount)}`,
          orderNo: order.order_no,
        });

        wx.showToast({ title: '下单成功', icon: 'success' });
        setTimeout(() => {
          this.goOrderDetail(order.order_no);
        }, 600);
      } catch (e) {
        console.error('submitOrder error', e);
        wx.showToast({ title: '提交订单失败，请重试', icon: 'none' });
      } finally {
        this.submittingOrder = false;
      }
    },
    goOrderDetail(orderNo) {
      if (!orderNo) return;
      wx.navigateTo({
        url: `/packageOther/order-details/details?order_no=${encodeURIComponent(orderNo)}`,
      });
    },
    /** 可选辅助：将当前方案覆盖写入点餐页购物车，方便顾客继续加菜 */
    onAddPlanToCart(msg) {
      const items = (msg.dishes || []).filter((d) => this.dishSliderQty(d) > 0);
      if (!items.length) {
        wx.showToast({ title: '没有可加入的菜品', icon: 'none' });
        return;
      }
      const cart = items
        .map((d) => {
          const qty = this.dishSliderQty(d);
          const unitprice = (Number(d.unit_price_fen) || 0) / 100;
          return {
            id: d.dish_id,
            name: d.name,
            image: String(d.image || '').replace(/^\/?image\/dish\//i, ''),
            unitprice,
            quantity: qty,
            unit: d.unit || '份',
            total_price: Number((unitprice * qty).toFixed(2)),
            onsale: true,
            sold_out: 0,
            selectedSpicy: d.spice_level ? JSON.stringify({ 辣度: d.spice_level }) : '{}',
          };
        })
        .filter((x) => !dishSoldOut(x));

      wx.setStorageSync('shopping_cart', cart);
      const totalQty = cart.reduce((s, x) => s + x.quantity, 0);
      wx.showToast({ title: `已加入购物车（${totalQty}份）`, icon: 'success' });
      wx.switchTab({ url: '/pages/home-page/page' });
    },
    onNewChat() {
      if (this.sending) return;
      wx.showModal({
        title: '开始新配餐',
        content: '将清空当前配餐会话与聊天记录，重新开始。',
        success: (r) => {
          if (!r.confirm) return;
          const openid = app.globalData.openid || wx.getStorageSync('openid');
          if (openid) {
            try {
              wx.removeStorageSync(storageKey(openid));
            } catch (e) {}
          }
          this.sessionId = '';
          this.sessionRevision = 1;
          this.activePlanId = '';
          this.messages = [];
          this.msgId = 0;
          this.pushAssistant({
            text: '已开启新配餐！告诉我人数、口味偏好和预算，或点上方「一键配餐」开始。',
          });
        },
      });
    },
  },
};
</script>

<style scoped>
.ai-chat-page {
  display: flex;
  flex-direction: column;
  height: 100vh;
  background: linear-gradient(180deg, #fff5f0 0%, #f7f8fa 32%, #f0f2f5 100%);
  box-sizing: border-box;
}

.top-bar {
  flex-shrink: 0;
  padding: 16rpx 24rpx 12rpx;
  background: rgba(255, 255, 255, 0.96);
  border-bottom: 1rpx solid #eee;
}

.top-bar-inner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14rpx;
}

.mode-switch {
  display: flex;
  background: #f3f4f6;
  border-radius: 28rpx;
  padding: 4rpx;
  flex-shrink: 0;
}

.mode-pill {
  padding: 6rpx 18rpx;
  font-size: 22rpx;
  color: #666;
  border-radius: 24rpx;
}

.mode-pill--active {
  background: #e10606;
  color: #fff;
  font-weight: 600;
}

.table-hint {
  flex: 1;
  min-width: 0;
  font-size: 24rpx;
  color: #333;
}

.table-hint--weak {
  color: #888;
}

.table-label {
  color: #999;
  margin-right: 6rpx;
}

.table-value {
  font-weight: 600;
  color: #e10606;
}

.table-scan-link {
  color: #e10606;
  font-weight: 600;
  text-decoration: underline;
}

.btn-new-chat {
  flex-shrink: 0;
  margin: 0;
  padding: 0 20rpx;
  font-size: 22rpx;
  line-height: 48rpx;
  height: 48rpx;
  background: #fff;
  color: #e10606;
  border: 1rpx solid #e10606;
  border-radius: 24rpx;
}

.pref-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10rpx;
  margin-top: 12rpx;
}

.pref-chip {
  padding: 6rpx 16rpx;
  font-size: 22rpx;
  color: #444;
  background: #f5f6f8;
  border: 1rpx solid #e6e8ec;
  border-radius: 24rpx;
}

.pref-chip--on {
  color: #e10606;
  background: #fff1f0;
  border-color: #ffccc7;
  font-weight: 600;
}

.pref-go {
  margin-left: auto;
  padding: 6rpx 20rpx;
  font-size: 22rpx;
  font-weight: 600;
  color: #fff;
  background: linear-gradient(135deg, #ff4d4f 0%, #e10606 100%);
  border-radius: 24rpx;
}

.msg-scroll {
  flex: 1;
  min-height: 0;
  padding: 16rpx 0 0;
}

.msg-list {
  padding: 0 20rpx 24rpx;
}

.msg-row {
  display: flex;
  align-items: flex-start;
  margin-bottom: 24rpx;
}

.msg-row--user {
  justify-content: flex-end;
}

.avatar {
  width: 64rpx;
  height: 64rpx;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 24rpx;
  font-weight: 700;
  flex-shrink: 0;
}

.ai-avatar {
  background: linear-gradient(135deg, #ff5f43 0%, #e10606 100%);
  color: #fff;
  margin-right: 14rpx;
}

.user-avatar {
  background: #333;
  color: #fff;
  margin-left: 14rpx;
  overflow: hidden;
}

.user-avatar-img {
  width: 64rpx;
  height: 64rpx;
}

.bubble-wrap {
  max-width: calc(100% - 96rpx);
  display: flex;
  flex-direction: column;
}

.bubble {
  padding: 20rpx 24rpx;
  border-radius: 20rpx;
  font-size: 28rpx;
  line-height: 1.55;
}

.bubble--user {
  background: #e10606;
  color: #fff;
  border-top-right-radius: 6rpx;
}

.bubble--ai {
  background: #fff;
  color: #222;
  border-top-left-radius: 6rpx;
  box-shadow: 0 4rpx 16rpx rgba(0, 0, 0, 0.05);
}

.msg-meta {
  font-size: 20rpx;
  color: #aaa;
  margin-top: 6rpx;
}

.plan-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 10rpx;
  margin-bottom: 14rpx;
}

.plan-meta-chip {
  display: flex;
  align-items: center;
  gap: 6rpx;
  padding: 6rpx 14rpx;
  background: #fff7f2;
  border: 1rpx solid #ffe0d2;
  border-radius: 12rpx;
  font-size: 22rpx;
}

.plan-meta-label {
  color: #888;
}

.plan-meta-value {
  color: #e10606;
  font-weight: 700;
}

.ai-dish-list {
  margin-top: 14rpx;
}

.ai-dish-card-wrap {
  background: #fafafa;
  border: 1rpx solid #efefef;
  border-radius: 16rpx;
  padding: 16rpx;
  margin-bottom: 14rpx;
}

.ai-dish-card-wrap--zero {
  opacity: 0.45;
}

.ai-dish-card {
  display: flex;
  gap: 16rpx;
}

.goods-image {
  width: 112rpx;
  height: 112rpx;
  border-radius: 12rpx;
  overflow: hidden;
  flex-shrink: 0;
  background: #eee;
}

.dish-card-cover {
  width: 112rpx;
  height: 112rpx;
}

.goods-Price {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
}

.Bold {
  font-size: 28rpx;
  font-weight: 700;
  color: #222;
}

.dish-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8rpx;
  margin-top: 6rpx;
}

.dish-tag {
  font-size: 20rpx;
  padding: 2rpx 10rpx;
  border-radius: 8rpx;
  background: #f0f2f5;
  color: #666;
}

.dish-tag--spice {
  background: #fff1f0;
  color: #cf1322;
}

.Thinning {
  display: block;
  margin-top: 6rpx;
  font-size: 22rpx;
  color: #777;
}

.unit-price {
  margin-top: 6rpx;
  color: #e10606;
  font-weight: 700;
}

.Symbol {
  font-size: 22rpx;
}

.Unitprice {
  font-size: 30rpx;
}

.unit {
  font-size: 22rpx;
  color: #999;
  font-weight: 400;
}

.dish-card-stepper-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 12rpx;
  padding-top: 10rpx;
  border-top: 1rpx dashed #e8e8e8;
}

.dish-card-stepper-sub {
  font-size: 24rpx;
  font-weight: 600;
  color: #333;
}

.dish-card-stepper-ctrl {
  display: flex;
  align-items: center;
  gap: 12rpx;
}

.stepper-btn {
  width: 44rpx;
  height: 44rpx;
  line-height: 42rpx;
  text-align: center;
  border-radius: 50%;
  border: 1rpx solid #d9d9d9;
  background: #fff;
  font-size: 28rpx;
  color: #333;
}

.stepper-btn--disabled {
  opacity: 0.35;
}

.stepper-val {
  min-width: 36rpx;
  text-align: center;
  font-size: 26rpx;
  font-weight: 600;
}

.stepper-del {
  font-size: 22rpx;
  color: #999;
  margin-left: 6rpx;
}

.plan-live-total {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 10rpx 8rpx 4rpx;
}

.plan-live-total-label {
  font-size: 24rpx;
  color: #666;
}

.plan-live-total-val {
  font-size: 30rpx;
  font-weight: 700;
  color: #e10606;
}

.plan-action-bar {
  margin-top: 14rpx;
  display: flex;
  flex-direction: column;
  gap: 10rpx;
}

.btn-plan-primary {
  width: 100%;
  height: 76rpx;
  line-height: 76rpx;
  border-radius: 38rpx;
  font-size: 28rpx;
  font-weight: 700;
  color: #fff;
  background: linear-gradient(135deg, #ff4d4f 0%, #e10606 100%);
  border: none;
}

.plan-action-secondary-row {
  display: flex;
  gap: 12rpx;
}

.btn-plan-secondary {
  flex: 1;
  height: 64rpx;
  line-height: 64rpx;
  border-radius: 32rpx;
  font-size: 24rpx;
  color: #444;
  background: #f5f6f8;
  border: 1rpx solid #e0e3e8;
}

.conflict-actions {
  margin-top: 12rpx;
  display: flex;
  flex-wrap: wrap;
  gap: 10rpx;
}

.btn-conflict-opt {
  margin: 0;
  padding: 0 22rpx;
  height: 60rpx;
  line-height: 60rpx;
  font-size: 24rpx;
  color: #e10606;
  background: #fff2f0;
  border: 1rpx solid #ffccc7;
  border-radius: 30rpx;
}

.order-receipt-actions {
  margin-top: 14rpx;
}

.btn-login-inline {
  margin-top: 14rpx;
  background: #e10606;
  color: #fff;
  font-size: 26rpx;
  border-radius: 32rpx;
}

.footer-area {
  flex-shrink: 0;
  background: #fff;
  border-top: 1rpx solid #eee;
  padding-bottom: env(safe-area-inset-bottom);
}

.quick-panel {
  max-height: 0;
  overflow: hidden;
  transition: max-height 0.2s ease;
}

.quick-panel--open {
  max-height: 360rpx;
}

.quick-panel-inner {
  padding: 16rpx 24rpx 6rpx;
}

.quick-panel-title {
  font-size: 22rpx;
  color: #999;
  margin-bottom: 10rpx;
}

.quick-panel-item {
  padding: 12rpx 18rpx;
  margin-bottom: 10rpx;
  font-size: 25rpx;
  color: #333;
  background: #f7f8fa;
  border-radius: 14rpx;
}

.composer-wrap {
  padding: 14rpx 20rpx 12rpx;
}

.composer {
  display: flex;
  align-items: flex-end;
  gap: 12rpx;
}

.composer-input {
  flex: 1;
  min-height: 72rpx;
  max-height: 180rpx;
  padding: 16rpx 20rpx;
  background: #f5f6f8;
  border-radius: 20rpx;
  font-size: 28rpx;
  box-sizing: border-box;
}

.send-btn {
  flex-shrink: 0;
  height: 72rpx;
  line-height: 72rpx;
  padding: 0 28rpx;
  border-radius: 36rpx;
  font-size: 26rpx;
  background: #e10606 !important;
}

.composer-ai-footnote {
  display: block;
  text-align: center;
  font-size: 20rpx;
  color: #aaa;
  margin-top: 8rpx;
}

.scroll-bottom-pad {
  height: 24rpx;
}

/* 确认下单弹窗 */
.draft-modal-mask {
  position: fixed;
  left: 0;
  right: 0;
  top: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.55);
  z-index: 999;
  display: flex;
  align-items: flex-end;
  justify-content: center;
}

.draft-modal {
  width: 100%;
  background: #fff;
  border-top-left-radius: 28rpx;
  border-top-right-radius: 28rpx;
  padding: 28rpx 28rpx calc(28rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
}

.draft-modal-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16rpx;
}

.draft-modal-title {
  font-size: 34rpx;
  font-weight: 700;
  color: #222;
}

.draft-modal-badge {
  font-size: 22rpx;
  color: #1677ff;
  background: #e6f4ff;
  padding: 4rpx 14rpx;
  border-radius: 16rpx;
}

.draft-modal-meta {
  display: flex;
  gap: 24rpx;
  font-size: 24rpx;
  color: #666;
  margin-bottom: 16rpx;
}

.draft-item-scroll {
  max-height: 420rpx;
  border-top: 1rpx solid #f0f0f0;
  border-bottom: 1rpx solid #f0f0f0;
  padding: 10rpx 0;
}

.draft-item-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12rpx 0;
  font-size: 26rpx;
}

.draft-item-left {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8rpx;
}

.draft-item-name {
  color: #222;
  font-weight: 600;
}

.draft-item-spice {
  font-size: 20rpx;
  color: #cf1322;
  background: #fff1f0;
  padding: 2rpx 8rpx;
  border-radius: 6rpx;
}

.draft-item-qty {
  width: 72rpx;
  text-align: center;
  color: #666;
}

.draft-item-price {
  width: 120rpx;
  text-align: right;
  font-weight: 600;
  color: #222;
}

.draft-remark-wrap {
  margin-top: 18rpx;
}

.draft-remark-label {
  display: block;
  font-size: 24rpx;
  color: #666;
  margin-bottom: 8rpx;
}

.draft-remark-input {
  height: 72rpx;
  padding: 0 20rpx;
  background: #f5f6f8;
  border-radius: 14rpx;
  font-size: 26rpx;
}

.draft-total-bar {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-top: 20rpx;
}

.draft-total-label {
  font-size: 26rpx;
  color: #555;
}

.draft-total-amount {
  font-size: 40rpx;
  font-weight: 700;
  color: #e10606;
}

.draft-modal-actions {
  display: flex;
  gap: 16rpx;
  margin-top: 22rpx;
}

.btn-draft-cancel {
  flex: 1;
  height: 80rpx;
  line-height: 80rpx;
  border-radius: 40rpx;
  font-size: 28rpx;
  color: #555;
  background: #f3f4f6;
}

.btn-draft-submit {
  flex: 2;
  height: 80rpx;
  line-height: 80rpx;
  border-radius: 40rpx;
  font-size: 28rpx;
  font-weight: 700;
  color: #fff;
  background: linear-gradient(135deg, #ff4d4f 0%, #e10606 100%);
}
</style>
