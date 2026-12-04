<template>
  <view class="carousel-root" v-if="(topCarouselList && topCarouselList.length > 0) || (bottomCarouselList && bottomCarouselList.length > 0)">
    <swiper
      v-if="topCarouselList && topCarouselList.length > 0"
      class="top-swiper"
      :indicator-dots="topCarouselList.length > 1"
      indicator-color="rgba(255, 255, 255, 0.45)"
      indicator-active-color="#ffffff"
      :autoplay="topCarouselList.length > 1"
      interval="4000"
      :circular="topCarouselList.length > 1"
      duration="450"
    >
      <swiper-item v-for="(item, index) in topCarouselList" :key="index">
        <view class="top-banner-item" @click="handleCarouselClick(item)">
          <image
            :src="carouselImageUrl(item, 750)"
            class="top-banner-img"
            mode="aspectFill"
            lazy-load
            @error="(e) => onImageError(e, index, 'top')"
          />
        </view>
      </swiper-item>
    </swiper>

    <swiper
      v-if="bottomCarouselList && bottomCarouselList.length > 0"
      class="bottom-swiper"
      :class="{ 'bottom-swiper--spaced': topCarouselList && topCarouselList.length > 0 }"
      :indicator-dots="bottomCarouselList.length > 1"
      indicator-color="rgba(255, 255, 255, 0.45)"
      indicator-active-color="#ffffff"
      :autoplay="bottomCarouselList.length > 1"
      interval="3500"
      :circular="bottomCarouselList.length > 1"
      duration="450"
    >
      <swiper-item v-for="(item, index) in bottomCarouselList" :key="index">
        <view class="bottom-img-wrapper" @click="handleCarouselClick(item)">
          <image
            :src="carouselImageUrl(item, 750)"
            class="bottom-carousel-img"
            mode="aspectFill"
            lazy-load
            @error="(e) => onImageError(e, index, 'bottom')"
          />
        </view>
      </swiper-item>
    </swiper>
  </view>
</template>

<script>
import { requestUtil } from '../../../utils/requestUtil.js';
import { activityCarouselStorageKey } from '../../../utils/activityCarouselCache.js';
import { navigateActivityTarget } from '../../../utils/activityLinkNavigator.js';
import {
  activityPopupImageUrl,
  IMAGE_Q_DETAIL,
  IMAGE_Q_LIST,
  preloadImages,
} from '../../../utils/imageUrl.js';

const app = getApp();

export default {
  data() {
    return {
      topCarouselList: null,
      bottomCarouselList: null,
      topScrollLeft: 0,
      topCurrentIndex: 0,
      topAutoTimer: null,
      topItemWidthPx: 0,
      winWidth: 375
    }
  },
  computed: {
    topCarouselInnerWidth() {
      if (!this.topCarouselList || this.topCarouselList.length === 0) return 'auto';
      const n = this.topCarouselList.length;
      const totalRpx = 20 + n * 320;
      const px = Math.ceil((totalRpx * this.winWidth) / 750);
      return px + 'px';
    }
  },
  created() {
    const win = wx.getWindowInfo();
    this.winWidth = win.windowWidth || 375;
    this.topItemWidthPx = Math.round((320 * this.winWidth) / 750);
    this.loadAllCarouselData();
  },
  beforeDestroy() {
    this.stopTopAutoScroll();
  },
  methods: {
    carouselImageUrl(item, q = IMAGE_Q_DETAIL) {
      return activityPopupImageUrl(item, q);
    },
    // 轮播图点击跳转：支持外部小程序（appId / miniprogram:// / #小程序://）、本小程序页内路径与 http/https
    handleCarouselClick(item) {
      navigateActivityTarget(item);
    },
    async reloadCarouselData(force = false) {
      this.stopTopAutoScroll();
      this.topCarouselList = [];
      this.bottomCarouselList = [];
      this.topScrollLeft = 0;
      this.topCurrentIndex = 0;
      await this.loadAllCarouselData(force);
    },
    async loadAllCarouselData(force = false) {
      try {
        await Promise.all([
          this.fetchCarouselList('page_top', 'topCarouselList', 'topCarouselList', force),
          this.fetchCarouselList('page_hor', 'bottomCarouselList', 'bottomCarouselList', force)
        ]);
        this.$emit('swiperDataChange', {
          topCarouselList: this.topCarouselList,
          bottomCarouselList: this.bottomCarouselList,
          isEmpty: !(this.topCarouselList && this.topCarouselList.length) && !(this.bottomCarouselList && this.bottomCarouselList.length)
        });
        if (this.topCarouselList && this.topCarouselList.length >= 3) {
          this.startTopAutoScroll();
        }
        const topUrls = (this.topCarouselList || [])
          .slice(0, 2)
          .map((item) => this.carouselImageUrl(item, IMAGE_Q_DETAIL));
        const bottomUrls = (this.bottomCarouselList || [])
          .slice(0, 1)
          .map((item) => this.carouselImageUrl(item, IMAGE_Q_LIST));
        preloadImages([].concat(topUrls, bottomUrls).filter(Boolean), {
          max: 4,
          concurrency: 2,
        });
      } catch (e) {
        console.error('轮播数据加载异常', e);
      }
    },
    async fetchCarouselList(type, storageKey, dataKey, force = false) {
      const cacheKey = activityCarouselStorageKey(storageKey);
      if (!force) {
        const cached = app.getStorageWithExpiry(cacheKey);
        if (cached && cached.length > 0) {
          this[dataKey] = cached;
          return cached;
        }
      }
      try {
        const res = await requestUtil({
          url: '/activity/popupList',
          method: 'post',
          data: { type },
          showLoading: false,
        });
        if (res.code === 0 && res.activity && res.activity.length) {
          this[dataKey] = res.activity;
          app.setStorageWithExpiry(cacheKey, res.activity, 30);
        } else {
          this[dataKey] = [];
        }
      } catch (e) {
        this[dataKey] = [];
      }
      return this[dataKey];
    }, 
    onImageError(e, index, type) {
      if (type === 'top' && this.topCarouselList && this.topCarouselList[index]) {
        this.topCarouselList[index].imageUrl = "https://picsum.photos/300/400?random=999";
      } else if (this.bottomCarouselList && this.bottomCarouselList[index]) {
        this.bottomCarouselList[index].imageUrl = "https://picsum.photos/400/150?random=888";
      }
    },
    startTopAutoScroll() {
      this.stopTopAutoScroll();
      this.topAutoTimer = setInterval(() => {
        if (!this.topCarouselList || this.topCarouselList.length < 3) return;
        this.topCurrentIndex = (this.topCurrentIndex + 1) % this.topCarouselList.length;
        this.topScrollLeft = this.topCurrentIndex * this.topItemWidthPx;
      }, 2000);
    },
    stopTopAutoScroll() {
      if (this.topAutoTimer) {
        clearInterval(this.topAutoTimer);
        this.topAutoTimer = null;
      }
    },
    onTopScroll(e) {
      const left = e.detail.scrollLeft;
      if (this.topItemWidthPx > 0 && this.topCarouselList && this.topCarouselList.length) {
        const index = Math.round(left / this.topItemWidthPx);
        this.topCurrentIndex = Math.min(Math.max(0, index), this.topCarouselList.length - 1);
      }
    }
  }
}
</script>

<style scoped>
.carousel-root {
  width: 100%;
  box-sizing: border-box;
}
/* 顶部横向主轮播：702rpx × 126rpx（约 50:9 横幅比例） */
.top-swiper {
  width: 100%;
  height: 126rpx;
  border-radius: 20rpx;
  overflow: hidden;
  background-color: #f5f5f5;
}
.top-banner-item {
  width: 100%;
  height: 100%;
  position: relative;
  overflow: hidden;
  border-radius: 20rpx;
}
.top-banner-img {
  width: 100%;
  height: 100%;
  display: block;
  border-radius: 20rpx;
}
/* 底部横向补充轮播：同宽 702rpx × 126rpx */
.bottom-swiper {
  width: 100%;
  height: 126rpx;
  border-radius: 20rpx;
  overflow: hidden;
  background-color: #f5f5f5;
}
.bottom-swiper--spaced {
  margin-top: 16rpx;
}
.bottom-img-wrapper {
  width: 100%;
  height: 100%;
  position: relative;
  overflow: hidden;
  border-radius: 20rpx;
}
.bottom-carousel-img {
  width: 100%;
  height: 100%;
  display: block;
  border-radius: 20rpx;
}
</style>