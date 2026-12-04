<template>
  <view class="order-page">
    <!-- 顶部极简 4 Tab 筛选栏 -->
    <view class="filter-bar">
      <view
        class="filter-tab"
        :class="{ active: currentFilter === 'all' }"
        @click="changeFilter('all')"
      >
        <text>全部</text>
      </view>
      <view
        class="filter-tab"
        :class="{ active: currentFilter === 'mis_order' }"
        @click="changeFilter('mis_order')"
      >
        <text>待接单</text>
      </view>
      <view
        class="filter-tab"
        :class="{ active: currentFilter === 'rec_order' }"
        @click="changeFilter('rec_order')"
      >
        <text>已接单</text>
      </view>
      <view
        class="filter-tab"
        :class="{ active: currentFilter === 'off_order' }"
        @click="changeFilter('off_order')"
      >
        <text>已完成</text>
      </view>
    </view>

    <!-- 订单列表内容区域 -->
    <view class="order-content">
      <scroll-view
        scroll-y="true"
        class="order-scroll"
        enhanced
        :show-scrollbar="false"
        @scrolltolower="loadMoreOrders"
      >
        <view class="order-list">
          <view
            class="order-card"
            v-for="(order, index) in filteredOrders"
            :key="index"
            @click="navigateToDetail(order)"
          >
            <!-- 头部：门店名 + 就餐方式标签 + 语义状态 -->
            <view class="card-header">
              <view class="store-left">
                <text class="store-name">{{ getOrderStoreName(order) }}</text>
                <text class="mode-tag">{{ getOrderModeTag(order) }}</text>
              </view>
              <view
                class="order-status"
                :class="{
                  pending: isUnpaidOrder(order),
                  processing: isProcessingOrder(order),
                  completed: isPaidCompletedOrder(order),
                  cancelled: isCancelledOrder(order)
                }"
              >
                <text>{{ getStatusText(order.transactionStatus, order.orderRece) }}</text>
                <text class="status-chevron">›</text>
              </view>
            </view>

            <!-- 主体：左缩略图 + 摘要 + 时间，右实付金额 + 件数 -->
            <view class="card-body">
              <view class="goods-col">
                <view class="goods-thumbs" v-if="order.orderDetails && order.orderDetails.length">
                  <view
                    class="thumb-box"
                    v-for="(goods, gIndex) in order.orderDetails"
                    :key="gIndex"
                    v-if="gIndex < 3"
                  >
                    <image
                      v-if="getGoodsThumbUrl(goods)"
                      class="thumb-img"
                      :src="getGoodsThumbUrl(goods)"
                      mode="aspectFill"
                      lazy-load
                    ></image>
                    <view v-else class="thumb-placeholder">
                      <text class="thumb-ph-text">{{ getGoodsShortName(goods) }}</text>
                    </view>
                  </view>
                </view>
                <text class="goods-summary">{{ getOrderGoodsSummary(order) }}</text>
                <text class="order-time">{{ formatTime(order.orderTime) }}</text>
              </view>

              <view class="price-col">
                <text class="amount-value">¥{{ order.totalAmount.toFixed(2) }}</text>
                <text class="item-count">共 {{ getOrderItemTotalCount(order) }} 件</text>
                <text class="fee-tag" v-if="order.serviceFee > 0">含服务费</text>
              </view>
            </view>

            <!-- 底部操作栏（用 catchtap 阻止冒泡，避免触发详情跳转） -->
            <view
              class="card-footer"
              v-if="hasOrderActions(order)"
              @tap.stop
            >
              <view class="order-actions">
                <view
                  class="action-btn"
                  hover-class="action-btn-hover"
                  v-if="isUnpaidOrder(order) && order.dineInOrTakeOut !== '堂食'"
                  @tap.stop="cancelOrder(order, index)"
                >
                  取消订单
                </view>
                <view
                  class="action-btn"
                  hover-class="action-btn-hover"
                  v-if="isProcessingOrder(order)"
                  @tap.stop="contactMerchant(order.id)"
                >
                  联系商家
                </view>
                <view
                  class="action-btn"
                  hover-class="action-btn-hover"
                  v-if="canShowCommentBtn(order)"
                  @tap.stop="goComment(order)"
                >
                  去评价
                </view>
                <view
                  class="action-btn primary"
                  hover-class="action-btn-hover"
                  v-if="isPaidCompletedOrder(order)"
                  @tap.stop="reorder(order)"
                >
                  再次购买
                </view>
              </view>
            </view>
          </view>
        </view>

        <!-- 空状态 -->
        <view class="empty-state" v-if="filteredOrders.length === 0 && !loading">
          <image :src="staticUrl('images/empty_order.png')" mode="widthFix" class="empty-img"></image>
          <text class="empty-text">{{ provenOrdersOnly ? '暂无可确认归属当前微信的相关订单' : '暂无相关订单' }}</text>
        </view>

        <!-- 加载更多 -->
        <view class="loading-more" v-if="loading">
          <view class="loading-spinner"></view>
          <text class="loading-text">加载中...</text>
        </view>

        <!-- 没有更多数据 -->
        <view class="no-more" v-if="!hasMore && filteredOrders.length > 0 && !loading">
          没有更多订单了
        </view>

        <view class="bottom-space"></view>
      </scroll-view>
    </view>

    <global-activity-popup ref="globalActivityPopup" />
    <global-loading />
    <inline-auth-sheet
      ref="authSheet"
      @login-success="onForceLoginSuccess"
    />

    <!-- 取消订单确认弹窗（契约：POST /order/cancel 传 order_no、openid） -->
    <view class="confirm-modal" v-if="showCancelConfirm">
      <view class="confirm-mask" @tap="closeCancelConfirm"></view>
      <view class="confirm-content" @tap.stop>
        <view class="confirm-title">取消订单</view>
        <view class="confirm-message">确定要取消该订单吗？</view>
        <view class="confirm-input">
          <textarea
            placeholder="请输入取消原因（选填）"
            v-model="cancelReason"
            maxlength="50"
          ></textarea>
        </view>
        <view class="confirm-buttons">
          <view class="confirm-btn cancel" @tap="closeCancelConfirm">暂不取消</view>
          <view class="confirm-btn confirm" @tap="confirmCancelOrder">确认取消</view>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { getBaseUrl, requestUtil } from "../../utils/requestUtil.js";
import { getCurrentShopSnapshot } from "../../utils/shopContext.js";
import { staticUrl } from "../../utils/staticAssetUrl.js";
import { dishImageUrlList } from "../../utils/imageUrl.js";
import {
  canOrderBeCommented,
  openOrderComment,
} from "../../utils/wxTransactionComment.js";

const app = getApp();

export default {
  data() {
    return {
      baseUrl: getBaseUrl(),
      orderListStoreLabel: "老肥油边王",
      shopNameById: {},
      provenOrdersOnly: false,
      orders: [],               // 所有订单数据
      filteredOrders: [],       // 筛选后的订单
      currentFilter: 'all',     // 当前筛选条件（与文档 status 一致：all/mis_order/rec_order/off_order）
      currentPage: 1,           // 当前页码，从 1 开始（与文档分页约定一致）
      pageSize: 10,             // 每页条数
      hasMore: true,
      loading: false,
      showCancelConfirm: false,
      cancelReason: '',
      cancelOrderId: null,
      cancelOrderNo: '',        // 取消订单时传 order_no（与文档约定一致）
      cancelOrderIndex: -1,
      showForceLoginSheet: false,
    };
  },
  
  onLoad() {
    this.refreshOrderListStoreLabel();
    this.loadShopNameMap();
    if (this.checkExplicitLogin()) {
      this.loadOrders();
    } else {
      this.orders = [];
      this.filteredOrders = [];
      this.hasMore = false;
    }
  },
  async onShow() {
    this.refreshOrderListStoreLabel();
    if (this.checkExplicitLogin() && this.orders.length === 0) {
      this.loadOrders(true);
    } else if (!this.checkExplicitLogin()) {
      this.orders = [];
      this.filteredOrders = [];
      this.hasMore = false;
    }
  },
  
  methods: {
    staticUrl,
    checkExplicitLogin() {
      if (app && typeof app.isExplicitlyLoggedIn === 'function') {
        return Boolean(app.isExplicitlyLoggedIn());
      }
      return Boolean(app && app.globalData && app.globalData.isLogin && app.globalData.openid);
    },
    runSubmitAuth(actionFn, options = {}) {
      if (this.$refs.authSheet && typeof this.$refs.authSheet.runSubmitAuth === 'function') {
        return this.$refs.authSheet.runSubmitAuth(actionFn, options);
      }
      if (typeof actionFn === 'function') actionFn();
      return true;
    },
    onForceLoginSuccess() {
      this.showForceLoginSheet = false;
      this.loadOrders(true);
    },
    refreshOrderListStoreLabel() {
      const s = getCurrentShopSnapshot();
      const n = (s && s.name && String(s.name).trim()) || "";
      this.orderListStoreLabel = n ? `${n}` : "老肥油边王";
    },
    async loadShopNameMap() {
      try {
        const res = await requestUtil({
          url: "/shop/list",
          method: "get",
          showLoading: false
        });
        if (!res || res.code !== 0 || !Array.isArray(res.list)) return;
        const map = {};
        res.list.forEach((shop) => {
          const id = Number(shop && shop.id);
          const name = shop && shop.name != null ? String(shop.name).trim() : "";
          if (Number.isFinite(id) && id > 0 && name) {
            map[id] = name;
          }
        });
        this.shopNameById = map;
      } catch (e) {
        // 门店名称映射获取失败时使用订单内字段与默认店名兜底
      }
    },
    getOrderStoreName(order) {
      if (!order) return this.orderListStoreLabel;
      const orderName = order.shopName ? String(order.shopName).trim() : "";
      if (orderName) return orderName;
      const id = Number(order.shopId);
      if (Number.isFinite(id) && id > 0 && this.shopNameById[id]) {
        return this.shopNameById[id];
      }
      return this.orderListStoreLabel;
    },
    getOrderModeTag(order) {
      if (!order) return "打包";
      if (order.dineInOrTakeOut === "堂食") {
        const tn = order.tableNumber != null ? String(order.tableNumber).trim() : "";
        return tn ? ("堂食 · " + tn + "桌") : "堂食";
      }
      if (order.dineInOrTakeOut === "外卖") return "外卖";
      return "打包";
    },
    getGoodsThumbUrl(goods) {
      if (!goods || !goods.image) return "";
      const img = String(goods.image).trim();
      if (!img) return "";
      return dishImageUrlList(img);
    },
    getGoodsShortName(goods) {
      const n = goods && goods.name ? String(goods.name).trim() : "菜品";
      return n.length > 3 ? n.slice(0, 3) : n;
    },
    getOrderGoodsSummary(order) {
      const list = (order && Array.isArray(order.orderDetails)) ? order.orderDetails : [];
      if (!list.length) return "订单商品明细";
      const parts = list.slice(0, 2).map((g) => (g.name || "菜品") + " x" + (g.quantity || 1));
      return list.length > 2 ? (parts.join("、") + " 等") : parts.join("、");
    },
    getOrderItemTotalCount(order) {
      const list = (order && Array.isArray(order.orderDetails)) ? order.orderDetails : [];
      if (!list.length) return 0;
      const sum = list.reduce((acc, g) => acc + (Number(g && g.quantity) || 1), 0);
      return sum > 0 ? sum : list.length;
    },
    hasOrderActions(order) {
      if (!order) return false;
      return (
        (this.isUnpaidOrder(order) && order.dineInOrTakeOut !== "堂食") ||
        this.isProcessingOrder(order) ||
        this.canShowCommentBtn(order) ||
        this.isPaidCompletedOrder(order)
      );
    },
    // 加载订单数据 - 与文档约定一致：支持 page、pageSize、status
    async loadOrders(refresh = false) {
      if (this.loading) return;

      if (refresh) {
        this.orders = [];
        this.currentPage = 1;
        this.hasMore = true;
      }

      if (!this.hasMore && !refresh) return;

      this.loading = true;

      try {
        const openid = app.globalData.openid;
        if (!this.checkExplicitLogin() || !openid) {
          this.orders = [];
          this.filteredOrders = [];
          this.hasMore = false;
          this.loading = false;
          return;
        }

        const res = await requestUtil({
          url: "/order/history",
          data: {
            openid,
            page: this.currentPage,
            pageSize: this.pageSize,
            status: this.currentFilter === 'all' ? 'all' : this.currentFilter
          },
          method: "post"
        });

        this.provenOrdersOnly = res.code === 0 && res.coverage && res.coverage.state === 'PROVEN_ONLY';
        if (res.code === 0 && res.hasHistory) {
          const formattedOrders = (res.orders || []).map(order => this.formatOrderData(order));
          if (refresh) {
            this.orders = formattedOrders;
          } else {
            this.orders = [...this.orders, ...formattedOrders];
          }
          this.filterOrders();
          const total = res.total != null ? res.total : res.orderCount;
          this.hasMore = this.orders.length < (total || 0);
          if (formattedOrders.length >= this.pageSize) {
            this.currentPage += 1; // 下一页，供下次 loadMore 使用
          }
        } else {
          if (refresh) {
            this.orders = [];
            this.filterOrders();
          }
          if (res.msg) {
            wx.showToast({ title: res.msg, icon: 'none' });
          }
        }
      } catch (error) {
        console.error('获取订单失败:', error);
        wx.showToast({ title: '获取订单失败，请重试', icon: 'none' });
      } finally {
        this.loading = false;
      }
    },
    
    // 格式化订单数据 - sett_amount=商品+打包，实付=sett_amount+服务费-优惠
    formatOrderData(order) {
      const goodsAndPack = Number(order.sett_amount || 0);
      const serviceFee = Number(order.service_fee ?? 0);
      const discount = Number(order.discount_amount || 0);
      const payAmount = Math.max(0, Math.round((goodsAndPack + serviceFee - discount) * 100) / 100);
      return {
        id: order.id,
        shopId: order.shop_id != null ? Number(order.shop_id) : null,
        shopName: order.shop_name || order.shopName || "",
        orderNo: order.order_no,
        dineInOrTakeOut: order.dineInOrTakeOut,
        transactionStatus: order.transac_status,
        orderTime: order.order_time,
        payTime: order.pay_time,
        tableNumber: order.table_number,
        totalAmount: payAmount, // 实付 = 商品+打包+服务费-优惠
        serviceFee,
        orderDetails: order.orderDetails || [],
        orderRece: order.order_receiving || order.receiving,
        transaction_id: order.transaction_id,
        transac_status: order.transac_status,
        order_receiving: order.order_receiving,
        order_no: order.order_no,
      };
    },

    canShowCommentBtn(order) {
      return canOrderBeCommented(order);
    },

    async goComment(order) {
      await openOrderComment(order);
    },
    
	
    // 未支付订单（可取消）：后端 transac_status 为 unsettled，或前端 transactionStatus 为 pending
    isUnpaidOrder(order) {
      const s = order.transactionStatus || '';
      return s === 'unsettled' || s === 'pending';
    },
    // 已支付进行中（联系商家）：transac_status 为 success 且 待接单/已接单
    isProcessingOrder(order) {
      const s = order.transactionStatus || '';
      const rec = order.orderRece || '';
      return s === 'success' && (rec === 'mis_order' || rec === 'rec_order');
    },
    // 已支付且已完成：后端 success 且 order_receiving 为 off_order，或前端 completed
    isPaidCompletedOrder(order) {
      const s = order.transactionStatus || '';
      const rec = order.orderRece || '';
      return (s === 'success' && rec === 'off_order') || s === 'completed';
    },
    // 已取消
    isCancelledOrder(order) {
      const s = order.transactionStatus || '';
      return s === 'cancelled';
    },

    // 筛选订单
    filterOrders() {
      if (this.currentFilter === 'all') {
        this.filteredOrders = [...this.orders];
      } else{
        this.filteredOrders = this.orders.filter(order => order.orderRece === this.currentFilter);
      }
    },
    
    // 切换筛选条件
    changeFilter(filter) {
      if (this.currentFilter === filter) return;
      
      this.currentFilter = filter;
      this.loadOrders(true); // 重新加载数据
    },
    
    // 加载更多订单
    loadMoreOrders() {
      if (!this.loading && this.hasMore) {
        this.loadOrders();
      }
    },
    
    // 新增：跳转到订单详情页
    navigateToDetail(order) {
		
      wx.navigateTo({
        url: `/packageOther/order-details/details?order_no=${order.orderNo}`
      });
    },
    
    cancelOrder(order, index = -1) {
      this.cancelOrderId = order.id;
      this.cancelOrderNo = order.orderNo || '';
      this.cancelOrderIndex = index;
      this.cancelReason = '';
      this.showCancelConfirm = true;
    },

    closeCancelConfirm() {
      this.showCancelConfirm = false;
    },

    /** 确认取消订单（契约：POST /order/cancel 请求体 { order_no, openid }） */
    confirmCancelOrder() {
      const orderNo = this.cancelOrderNo && this.cancelOrderNo.trim();
      if (!orderNo) {
        wx.showToast({ title: '订单号无效', icon: 'none' });
        return;
      }
      this.runSubmitAuth(
        () => this._doConfirmCancelOrder(orderNo),
        {
          loginTitle: '请先登录后取消订单',
          phoneTitle: '绑定手机号同步订单状态',
          skipPhoneText: '暂不绑定，确认取消订单',
        }
      );
    },
    async _doConfirmCancelOrder(orderNo) {
      const openid = app.globalData.openid;
      if (!openid) {
        return;
      }

      this.loading = true;
      try {
        const targetOrder = (this.cancelOrderIndex !== -1 && this.cancelOrderIndex < this.filteredOrders.length)
          ? this.filteredOrders[this.cancelOrderIndex]
          : null;
        const cancelData = {
          order_no: orderNo,
          openid
        };
        if (targetOrder && (targetOrder.shop_id || targetOrder.shopId)) {
          cancelData.shop_id = targetOrder.shop_id || targetOrder.shopId;
        }
        const res = await requestUtil({
          url: "/order/cancel",
          data: cancelData,
          method: "post"
        });
        
        if (res.code === 0) {
          wx.showToast({
            title: '订单已取消',
            icon: 'success'
          });
          
          // 更新本地订单状态
          if (this.cancelOrderIndex !== -1 && this.cancelOrderIndex < this.filteredOrders.length) {
            this.$set(this.filteredOrders[this.cancelOrderIndex], 'transactionStatus', 'cancelled');
          }
          
          this.showCancelConfirm = false;
        } else {
          wx.showToast({
            title: res.msg || '取消订单失败',
            icon: 'none'
          });
        }
      } catch (error) {
        console.error('取消订单失败:', error);
        wx.showToast({
          title: '取消订单失败，请重试',
          icon: 'none'
        });
      } finally {
        this.loading = false;
      }
    },
    
    // 再次购买：点餐页为 tabBar，用 reLaunch 关闭当前栈并打开点餐页（也可用 switchTab）
    reorder(order) {
      const goodsParam = encodeURIComponent(JSON.stringify(order.dineInOrTakeOut));
      wx.reLaunch({
        url: `/pages/home-page/page?dineInOrTakeOut=${order.dineInOrTakeOut}`
      });
    },
    
    contactMerchant(orderId) {
      wx.showModal({
        title: '联系商家',
        content: '是否拨打商家电话：15975017545',
        confirmText: '拨打',
        cancelText: '取消',
        success(res) {
          if (res.confirm) {
            wx.makePhoneCall({
              phoneNumber: '15975017545'
            });
          }
        }
      });
    },
    
    goToHome() {
      wx.switchTab({
        url: '/pages/home-page/page'
      });
    },
    
    // iOS 仅支持 yyyy-MM-dd、yyyy-MM-ddTHH:mm:ss 等，后端可能返回 yyyy-MM-dd HH:mm:ss，需归一化
    formatTime(timestamp) {
      if (!timestamp) return '';
      let date;
      if (typeof timestamp === 'string' && timestamp.indexOf(' ') !== -1) {
        date = new Date(timestamp.replace(' ', 'T'));
      } else {
        date = new Date(timestamp);
      }
      if (isNaN(date.getTime())) return String(timestamp);
      const year = date.getFullYear();
      const month = (date.getMonth() + 1).toString().padStart(2, '0');
      const day = date.getDate().toString().padStart(2, '0');
      const hours = date.getHours().toString().padStart(2, '0');
      const minutes = date.getMinutes().toString().padStart(2, '0');
      return `${year}-${month}-${day} ${hours}:${minutes}`;
    },
    
    getStatusText(status, reve) {
      const statusMap = {
        'mis_order': '待接单',
        'rec_order': '已接单',
        'off_order': '已完成',
        'unsettled': '未支付',
        'cancelled': '已取消',
        'success': '已支付'
      };
      if (status === 'cancelled') {
        return statusMap[status] || '已取消';
      }
      if (reve === 'off_order') {
        return statusMap[reve] || '已完成';
      }
      const receText = statusMap[reve] || '';
      const statusText = statusMap[status] || '';
      if (receText && statusText) {
        return `${receText}【${statusText}】`;
      }
      return receText || statusText || '未知状态';
    },
    
    getSpicyText(spicy) {
      switch(spicy) {
        case 'mild':
          return '微辣';
        case 'none':
          return '不辣';
        default:
          return '默认辣度';
      }
    }
  },
  
  onPullDownRefresh() {
    this.loadOrders(true).then(() => {
      wx.stopPullDownRefresh();
    });
  },
  
  onReachBottom() {
    this.loadMoreOrders();
  }
};
</script>

<style scoped>
.order-page {
  background-color: #f6f6f6;
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  box-sizing: border-box;
}

/* 顶部极简 4 Tab 筛选栏 */
.filter-bar {
  position: sticky;
  top: 0;
  z-index: 98;
  background-color: #ffffff;
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  padding: 4rpx 16rpx 0;
  border-bottom: 1rpx solid #f0f0f0;
}

.filter-tab {
  position: relative;
  text-align: center;
  padding: 24rpx 0 22rpx;
  font-size: 27rpx;
  color: #777777;
  font-weight: 500;
}

.filter-tab.active {
  color: #1a1a1a;
  font-weight: 700;
}

.filter-tab.active::after {
  content: "";
  position: absolute;
  left: 50%;
  transform: translateX(-50%);
  bottom: 0;
  width: 44rpx;
  height: 6rpx;
  border-radius: 999rpx;
  background-color: #1a1a1a;
}

.order-content {
  flex: 1;
}

.order-scroll {
  min-height: calc(100vh - 96rpx);
}

.order-list {
  padding: 24rpx 28rpx 0;
  display: flex;
  flex-direction: column;
  gap: 24rpx;
}

/* 极简白底圆角订单卡片 */
.order-card {
  background-color: #ffffff;
  border-radius: 30rpx;
  padding: 28rpx 30rpx;
  box-shadow: 0 8rpx 32rpx rgba(0, 0, 0, 0.045);
  box-sizing: border-box;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
  padding-bottom: 22rpx;
  border-bottom: 1rpx solid #f4f4f4;
}

.store-left {
  display: flex;
  align-items: center;
  gap: 12rpx;
  min-width: 0;
  flex: 1;
}

.store-name {
  font-size: 29rpx;
  font-weight: 700;
  color: #1a1a1a;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mode-tag {
  font-size: 20rpx;
  color: #595959;
  background: #f3f3f3;
  padding: 4rpx 12rpx;
  border-radius: 8rpx;
  flex-shrink: 0;
}

.order-status {
  display: flex;
  align-items: center;
  gap: 4rpx;
  font-size: 25rpx;
  font-weight: 600;
  color: #595959;
  flex-shrink: 0;
}

.order-status.pending,
.order-status.processing {
  color: #d9383a;
}

.order-status.completed {
  color: #1a1a1a;
}

.order-status.cancelled {
  color: #999999;
}

.status-chevron {
  font-size: 28rpx;
  opacity: 0.7;
}

/* 卡片主体 */
.card-body {
  padding: 24rpx 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20rpx;
}

.goods-col {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 12rpx;
}

.goods-thumbs {
  display: flex;
  align-items: center;
  gap: 12rpx;
}

.thumb-box {
  width: 96rpx;
  height: 96rpx;
  border-radius: 18rpx;
  overflow: hidden;
  background: #f5f5f5;
  flex-shrink: 0;
}

.thumb-img {
  width: 100%;
  height: 100%;
  display: block;
}

.thumb-placeholder {
  width: 100%;
  height: 100%;
  background: #f0f0f0;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 6rpx;
  box-sizing: border-box;
}

.thumb-ph-text {
  font-size: 20rpx;
  color: #666666;
  font-weight: 600;
  text-align: center;
}

.goods-summary {
  font-size: 24rpx;
  color: #595959;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.order-time {
  font-size: 22rpx;
  color: #999999;
}

.price-col {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 6rpx;
  flex-shrink: 0;
}

.amount-value {
  font-size: 32rpx;
  font-weight: 800;
  color: #1a1a1a;
}

.item-count {
  font-size: 22rpx;
  color: #999999;
}

.fee-tag {
  font-size: 19rpx;
  color: #d9383a;
  background: #fff2f2;
  padding: 2rpx 10rpx;
  border-radius: 6rpx;
}

/* 卡片底部操作按钮 */
.card-footer {
  padding-top: 20rpx;
  border-top: 1rpx solid #f4f4f4;
  display: flex;
  justify-content: flex-end;
}

.order-actions {
  display: flex;
  align-items: center;
  gap: 16rpx;
}

.action-btn {
  height: 60rpx;
  line-height: 58rpx;
  padding: 0 28rpx;
  border-radius: 999rpx;
  font-size: 24rpx;
  font-weight: 500;
  color: #333333;
  background: #ffffff;
  border: 1rpx solid #dcdcdc;
  box-sizing: border-box;
}

.action-btn.primary {
  background: #1a1a1a;
  border-color: #1a1a1a;
  color: #ffffff;
  font-weight: 600;
}

.action-btn-hover {
  opacity: 0.8;
}

/* 空状态 / 加载 / 底栏 */
.empty-state {
  padding: 160rpx 40rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 24rpx;
}

.empty-img {
  width: 240rpx;
  opacity: 0.85;
}

.empty-text {
  font-size: 26rpx;
  color: #999999;
}

.loading-more {
  padding: 36rpx 0;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 14rpx;
}

.loading-spinner {
  width: 32rpx;
  height: 32rpx;
  border: 4rpx solid #e5e5e5;
  border-top-color: #1a1a1a;
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  0% { transform: rotate(0deg); }
  100% { transform: rotate(360deg); }
}

.loading-text,
.no-more {
  text-align: center;
  padding: 32rpx 0;
  font-size: 24rpx;
  color: #999999;
}

.bottom-space {
  height: 60rpx;
}

/* 取消订单确认弹窗（极简黑白圆角） */
.confirm-modal {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 1200;
  display: flex;
  align-items: center;
  justify-content: center;
}

.confirm-mask {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.56);
}

.confirm-content {
  position: relative;
  width: 82%;
  max-width: 620rpx;
  background: #ffffff;
  border-radius: 32rpx;
  padding: 40rpx 36rpx 34rpx;
  box-sizing: border-box;
}

.confirm-title {
  text-align: center;
  font-size: 34rpx;
  font-weight: 700;
  color: #1a1a1a;
  margin-bottom: 14rpx;
}

.confirm-message {
  text-align: center;
  font-size: 26rpx;
  color: #666666;
  margin-bottom: 24rpx;
}

.confirm-input {
  background: #f6f6f6;
  border-radius: 18rpx;
  padding: 18rpx 20rpx;
  margin-bottom: 30rpx;
}

.confirm-input textarea {
  width: 100%;
  height: 120rpx;
  font-size: 26rpx;
  color: #1a1a1a;
}

.confirm-buttons {
  display: flex;
  gap: 18rpx;
}

.confirm-btn {
  flex: 1;
  height: 82rpx;
  line-height: 82rpx;
  text-align: center;
  border-radius: 999rpx;
  font-size: 27rpx;
  font-weight: 600;
}

.confirm-btn.cancel {
  background: #f2f2f2;
  color: #595959;
}

.confirm-btn.confirm {
  background: #1a1a1a;
  color: #ffffff;
}
</style>