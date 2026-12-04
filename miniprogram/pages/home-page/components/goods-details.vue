<template>
  <!-- 菜品详情与规格全屏浮层（顶部安全留白栏避让胶囊 + 3:4/4:3 全宽展示 + 多规格流畅滚动） -->
  <view class="popup-container">
    <view class="popup-wrapper" @click.stop>
      <!-- 顶部白色安全留白导航栏（严格对齐微信胶囊，图片从其下方完整展示，不被状态栏/胶囊遮挡） -->
      <view
        class="popup-top-header"
        :style="{ paddingTop: safeNavTopPx + 'px' }"
      >
        <view
          class="popup-top-bar"
          :style="{ height: safeNavHeightPx + 'px' }"
        >
          <view class="header-action-group">
            <view class="header-back-btn" @click.stop="cLose">
              <text class="header-back-icon">‹</text>
              <text class="header-back-label">返回</text>
            </view>
          </view>
          <text class="header-title">菜品详情</text>
          <view class="header-right-spacer"></view>
        </view>
      </view>

      <scroll-view
        class="goods-details-scroll"
        :scroll-y="true"
        :show-scrollbar="false"
        :scroll-with-animation="true"
      >
        <view class="goods-details">
          <!-- 顶部图片全宽铺满自适配（4:3 横图 562rpx / 1:1 方图 750rpx / 3:4 竖图 920rpx，位于安全栏下方零遮挡） -->
          <view
            class="goods-image"
            :style="{ height: imageStageHeightRpx + 'rpx' }"
          >
            <image
              :src="dishImageSrc"
              mode="aspectFill"
              class="square-image"
              lazy-load
              @load="onDishImageLoad"
            ></image>
          </view>

          <!-- 菜品名称、销量与多规格区 -->
          <view class="details-padd">
            <view class="name-container">
              <text class="details-name">{{ pro_details.itemgood.name }}</text>
              <text class="details-Thinning">已售 {{ pro_details.itemgood.monthlysale || 0 }}</text>
            </view>

            <!-- 规格选择（支持多组规格换行与滚动） -->
            <view v-if="hasSpecificationGroups" class="specification-section">
              <view
                class="spec-group"
                v-for="(options, groupName) in specification"
                :key="groupName"
              >
                <view class="spec-title">{{ groupName }}</view>
                <view class="spec-options">
                  <view
                    v-for="(itemthod, itemthod_index) in options"
                    :key="itemthod_index"
                    class="spec-option"
                    :class="{ 'spec-selected': selectedSpicy[groupName] === itemthod }"
                    @click.stop="onPickSpec(groupName, itemthod)"
                  >
                    {{ itemthod }}
                  </view>
                </view>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>

      <!-- 固定底部价格、已选规格、步进器与加入购物车 -->
      <view class="main-describe">
        <view class="describe">
          <view class="describe-left">
            <view class="details-unit-price">
              <text class="details-unit-symbol">¥</text>
              <text class="details-unit-num">{{ pro_details.itemgood.unitprice }}</text>
              <text class="details-unit-unit">/{{ pro_details.itemgood.unit }}</text>
            </view>
            <text v-if="selectedSpecSummary" class="selected-spec-summary">
              已选：{{ selectedSpecSummary }}
            </text>
          </view>

          <view class="details-quantity">
            <view
              class="stepper-btn stepper-btn--minus"
              :class="{ 'stepper-btn--disabled': displayedQuantity <= 1 }"
              @click.stop="reduce"
            >
              <text class="stepper-btn-icon">−</text>
            </view>
            <text class="stepper-count">{{ displayedQuantity }}</text>
            <view class="stepper-btn stepper-btn--plus" @click.stop="plus">
              <text class="stepper-btn-icon">+</text>
            </view>
          </view>
        </view>

        <view class="add-to-cart-container">
          <button
            class="add-to-cart-btn"
            :class="{ 'add-to-cart-btn--soldout': !itemCanPurchase() }"
            @click.stop="handleAddToCart"
            :disabled="!itemCanPurchase()"
          >
            {{ addCartBtnText }}
          </button>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { getBaseUrl } from "../../../utils/requestUtil.js";
import { staticUrl } from "../../../utils/staticAssetUrl.js";
import { dishImageUrlOrDefault } from "../../../utils/imageUrl.js";
import { dishCanOrder, dishOnShelf, dishSoldOut } from "../../../utils/dishSale.js";

export default {
  data() {
    return {
      baseUrl: "",
      localQuantity: 1,
      selectedSpicy: {},
      specification: null,
      imageStageHeightRpx: 562,
      safeNavTopPx: 48,
      safeNavHeightPx: 32,
      safeCloseTopPx: 92,
    };
  },

  props: {
    pro_details: {
      type: Object,
      default: () => ({}),
    },
    /** 与点餐页 POST /order/Business、WS business_changed 一致：true 表示当前非营业 */
    isNonBusinessHours: {
      type: Boolean,
      default: false,
    },
  },

  computed: {
    displayedQuantity() {
      const n = Number(this.localQuantity);
      return Number.isFinite(n) && n >= 0 ? n : 1;
    },
    dishImageSrc() {
      const img = this.pro_details && this.pro_details.itemgood && this.pro_details.itemgood.image;
      return dishImageUrlOrDefault(img, "detail");
    },
    hasSpecificationGroups() {
      return (
        this.specification &&
        typeof this.specification === "object" &&
        Object.keys(this.specification).length > 0
      );
    },
    selectedSpecSummary() {
      if (!this.selectedSpicy || typeof this.selectedSpicy !== "object") return "";
      const vals = Object.keys(this.selectedSpicy)
        .map((k) => String(this.selectedSpicy[k] || "").trim())
        .filter(Boolean);
      return vals.join(" / ");
    },
    addCartBtnSoldOut() {
      return dishSoldOut(this.pro_details && this.pro_details.itemgood);
    },
    addCartBtnText() {
      if (this.isNonBusinessHours) return "非营业时间";
      if (this.addCartBtnSoldOut) return "已售罄";
      return "加入购物车";
    },
  },

  watch: {
    "pro_details.itemgood.new_quantity": {
      handler(newVal) {
        const n = Number(newVal);
        this.localQuantity = Number.isFinite(n) && n > 0 ? n : 1;
      },
      immediate: true,
      deep: true,
    },
    "pro_details.itemgood.id": {
      handler() {
        this.imageStageHeightRpx = 562;
        const spec = this.pro_details && this.pro_details.itemgood && this.pro_details.itemgood.specification;
        this.specification = null;
        this.selectedSpicy = {};
        if (spec) {
          this.spiceData(spec);
        }
      },
    },
  },

  methods: {
    staticUrl,
    initSafeNavMetrics() {
      try {
        if (typeof wx !== "undefined" && typeof wx.getMenuButtonBoundingClientRect === "function") {
          const rect = wx.getMenuButtonBoundingClientRect();
          if (rect && rect.top > 0 && rect.height > 0) {
            this.safeNavTopPx = Math.round(rect.top);
            this.safeNavHeightPx = Math.round(rect.height);
            this.safeCloseTopPx = Math.round(rect.bottom + 10);
            return;
          }
        }
        if (typeof wx !== "undefined" && typeof wx.getWindowInfo === "function") {
          const win = wx.getWindowInfo();
          const sb = Number(win && win.statusBarHeight) || 44;
          this.safeNavTopPx = Math.round(sb + 6);
          this.safeNavHeightPx = 32;
          this.safeCloseTopPx = Math.round(sb + 48);
        }
      } catch (e) {
        this.safeNavTopPx = 48;
        this.safeNavHeightPx = 32;
        this.safeCloseTopPx = 92;
      }
    },
    onDishImageLoad(e) {
      const detail = e && e.detail ? e.detail : {};
      const w = Number(detail.width);
      const h = Number(detail.height);
      if (!Number.isFinite(w) || !Number.isFinite(h) || w <= 0 || h <= 0) {
        return;
      }
      const ratio = w / h;
      // 顶部安全留白栏下方全宽铺满展示：4:3 横图 562rpx、1:1 方图 750rpx、3:4 竖图 920rpx
      const naturalHeightRpx = Math.round(750 / ratio);
      this.imageStageHeightRpx = Math.max(420, Math.min(920, naturalHeightRpx));
    },
    itemCanPurchase() {
      if (this.isNonBusinessHours) return false;
      return dishCanOrder(this.pro_details && this.pro_details.itemgood);
    },
    itemOnShelf() {
      return dishOnShelf(this.pro_details && this.pro_details.itemgood);
    },
    toastOffSale() {
      wx.showToast({ title: "该商品已下架", icon: "none" });
    },
    toastSoldOut() {
      wx.showToast({ title: "该商品已售罄", icon: "none" });
    },
    guardPurchase() {
      if (this.isNonBusinessHours) {
        wx.showToast({ title: "非营业时间", icon: "none" });
        return false;
      }
      const g = this.pro_details && this.pro_details.itemgood;
      if (!dishOnShelf(g)) {
        this.toastOffSale();
        return false;
      }
      if (dishSoldOut(g)) {
        this.toastSoldOut();
        return false;
      }
      return true;
    },
    onPickSpec(groupKey, val) {
      if (!this.guardPurchase()) {
        return;
      }
      this.$set(this.selectedSpicy, groupKey, val);
    },
    spiceData(data) {
      if (!data) {
        return;
      }
      let parsed = null;
      if (typeof data === "object") {
        parsed = data;
      } else if (typeof data === "string") {
        const trimmed = data.trim();
        if (!trimmed) return;
        try {
          parsed = JSON.parse(trimmed);
        } catch (e) {
          parsed = { 口味: [trimmed] };
        }
      }
      if (!parsed || typeof parsed !== "object") return;
      const normalized = {};
      const defaultSelected = {};
      Object.keys(parsed).forEach((type) => {
        const options = Array.isArray(parsed[type]) ? parsed[type] : [parsed[type]];
        const validOptions = options.filter((o) => o != null && String(o).trim() !== "");
        if (!validOptions.length) return;
        normalized[type] = validOptions;
        if (validOptions.length >= 2) {
          defaultSelected[type] = validOptions[1];
        } else {
          defaultSelected[type] = validOptions[0];
        }
      });
      this.specification = Object.keys(normalized).length ? normalized : null;
      this.selectedSpicy = defaultSelected;
    },
    cLose() {
      this.$emit("close-popup");
    },
    reduce() {
      if (!this.guardPurchase()) {
        return;
      }
      if (this.localQuantity <= 1) return;
      const next = Math.max(1, Number(this.localQuantity) - 1);
      this.localQuantity = next;
      if (this.pro_details && this.pro_details.itemgood) {
        this.$set(this.pro_details.itemgood, "new_quantity", next);
      }
    },
    plus() {
      if (!this.guardPurchase()) {
        return;
      }
      const next = (Number(this.localQuantity) || 0) + 1;
      this.localQuantity = next;
      if (this.pro_details && this.pro_details.itemgood) {
        this.$set(this.pro_details.itemgood, "new_quantity", next);
      }
    },
    handleAddToCart() {
      if (!this.guardPurchase()) {
        return;
      }
      const qtyToAdd = Number(this.localQuantity) || 0;
      if (qtyToAdd <= 0) {
        wx.showToast({
          title: "请选择购买数量",
          icon: "none",
        });
        return;
      }
      const { index = 0, good_index = 0, cid = "", itemgood = {} } = this.pro_details;
      const currentQty = Number(itemgood.quantity) || 0;
      itemgood.quantity = currentQty + qtyToAdd;

      this.$parent.plus(index, good_index, cid, {
        ...itemgood,
        selectedSpicy: JSON.stringify(this.selectedSpicy || {}),
        new_quantity: qtyToAdd,
      });

      this.cLose();

      wx.showToast({
        title: "已加入购物车",
        icon: "success",
        duration: 1500,
      });
    },
  },

  created() {
    this.baseUrl = getBaseUrl();
    this.initSafeNavMetrics();
    if (this.pro_details && this.pro_details.itemgood && this.pro_details.itemgood.specification) {
      this.spiceData(this.pro_details.itemgood.specification);
    }
  },
};
</script>

<style scoped>
/* 根容器：全屏 fixed 顶层沉浸式浮层，彻底避免 iOS 触控穿透与越界裁剪 */
.popup-container {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 10005;
  display: flex;
  flex-direction: column;
  background-color: #ffffff;
}

.popup-wrapper {
  position: relative;
  width: 100%;
  height: 100vh;
  background-color: #ffffff;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  box-sizing: border-box;
}

/* 顶部白色安全留白导航栏（对齐微信胶囊 + 下方留白，确保菜品图完全不被遮挡） */
.popup-top-header {
  width: 100%;
  background-color: #ffffff;
  padding-left: 24rpx;
  padding-right: 24rpx;
  padding-bottom: 20rpx;
  box-sizing: border-box;
  flex-shrink: 0;
  border-bottom: 1rpx solid #f2f2f2;
}

.popup-top-bar {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.header-action-group {
  display: flex;
  align-items: center;
  width: 160rpx;
}

.header-back-btn {
  height: 60rpx;
  padding: 0 22rpx 0 16rpx;
  border-radius: 999rpx;
  background-color: #f4f4f5;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6rpx;
}

.header-back-icon {
  font-size: 40rpx;
  line-height: 1;
  color: #1a1a1a;
  margin-top: -4rpx;
}

.header-back-label {
  font-size: 26rpx;
  font-weight: 600;
  line-height: 1;
  color: #1a1a1a;
}

.header-title {
  flex: 1;
  text-align: center;
  font-size: 30rpx;
  font-weight: 700;
  color: #1a1a1a;
}

.header-right-spacer {
  width: 160rpx;
}

.goods-details-scroll {
  width: 100%;
  flex: 1;
  min-height: 0;
  height: 0;
  -webkit-overflow-scrolling: touch;
}

.goods-details {
  width: 100%;
  background-color: #ffffff;
}

/* 商品头图全宽铺满自适配（位于安全顶栏下方，零遮挡） */
.goods-image {
  width: 100%;
  position: relative;
  overflow: hidden;
  background-color: #f5f5f5;
  box-sizing: border-box;
  transition: height 0.16s ease;
}

.square-image {
  width: 100%;
  height: 100%;
  display: block;
}

.details-padd {
  padding: 28rpx 32rpx 36rpx;
  background-color: #ffffff;
}

.name-container {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 16rpx;
}

.details-name {
  font-size: 36rpx;
  font-weight: 800;
  color: #1a1a1a;
  flex: 1;
  word-break: break-all;
  line-height: 1.3;
}

.details-Thinning {
  font-size: 24rpx;
  color: #8c8c8c;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

/* 多规格区 */
.specification-section {
  margin-top: 24rpx;
}

.spec-group {
  margin-bottom: 24rpx;
}

.spec-group:last-child {
  margin-bottom: 0;
}

.spec-title {
  font-size: 26rpx;
  font-weight: 600;
  color: #595959;
  margin-bottom: 16rpx;
}

.spec-options {
  display: flex;
  flex-wrap: wrap;
  gap: 16rpx;
}

.spec-option {
  padding: 14rpx 28rpx;
  border: 1.5rpx solid #eaeaea;
  background-color: #f6f6f6;
  color: #333333;
  border-radius: 999rpx;
  font-size: 25rpx;
  font-weight: 500;
  line-height: 1.25;
  transition: all 0.15s ease;
}

.spec-selected {
  border-color: #1a1a1a;
  background-color: #1a1a1a;
  color: #ffffff;
  font-weight: 600;
}

/* 底部固定加购栏 */
.main-describe {
  flex-shrink: 0;
  position: relative;
  z-index: 5;
  background-color: #ffffff;
  padding: 22rpx 32rpx calc(24rpx + env(safe-area-inset-bottom));
  border-top: 1rpx solid #f2f2f2;
  box-sizing: border-box;
}

.describe {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20rpx;
  margin-bottom: 24rpx;
}

.describe-left {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.details-unit-price {
  color: #d9383a;
  font-weight: 800;
  display: flex;
  align-items: baseline;
  font-variant-numeric: tabular-nums;
}

.details-unit-symbol {
  font-size: 26rpx;
}

.details-unit-num {
  font-size: 42rpx;
  line-height: 1.1;
}

.details-unit-unit {
  font-size: 24rpx;
  font-weight: 400;
  color: #8c8c8c;
  margin-left: 4rpx;
}

.selected-spec-summary {
  margin-top: 6rpx;
  font-size: 22rpx;
  color: #8c8c8c;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 极简黑白步进器 */
.details-quantity {
  display: flex;
  align-items: center;
  gap: 20rpx;
  flex-shrink: 0;
}

.stepper-btn {
  width: 56rpx;
  height: 56rpx;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
}

.stepper-btn--minus {
  background-color: #f2f2f2;
  color: #1a1a1a;
}

.stepper-btn--plus {
  background-color: #1a1a1a;
  color: #ffffff;
}

.stepper-btn--disabled {
  opacity: 0.35;
}

.stepper-btn-icon {
  font-size: 32rpx;
  font-weight: 700;
  line-height: 1;
}

.stepper-count {
  min-width: 40rpx;
  text-align: center;
  font-size: 30rpx;
  font-weight: 700;
  color: #1a1a1a;
  font-variant-numeric: tabular-nums;
}

.add-to-cart-container {
  padding: 0;
}

.add-to-cart-btn {
  width: 100%;
  height: 88rpx;
  line-height: 88rpx;
  background: #1a1a1a;
  color: #ffffff;
  font-size: 30rpx;
  font-weight: 700;
  border-radius: 999rpx;
  border: none;
  margin: 0;
}

.add-to-cart-btn::after {
  border: none;
}

.add-to-cart-btn:disabled {
  background-color: #d4d4d4;
  color: #ffffff;
}

/* sold_out=1：灰色不可点 */
.add-to-cart-btn--soldout,
.add-to-cart-btn--soldout:disabled {
  background: #e5e5e5 !important;
  background-image: none !important;
  color: #8c8c8c !important;
}
</style>
