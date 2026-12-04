import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";

test("coupon-center supports free public browsing and triggers 2-step submit auth on claim/redeem", () => {
  const vue = fs.readFileSync("miniprogram/packageOther/coupon-center/coupon-center.vue", "utf8");
  const pagesJson = fs.readFileSync("miniprogram/pages.json", "utf8");

  // 1. Free anonymous browsing on load/show: no kick-out and no forced entry login modal
  assert.ok(!vue.includes("wx.navigateBack()"), "must not kick unlogged users out via navigateBack");
  assert.ok(!vue.includes('this.openLoginSheet({ type: "init" }'), "must not pop login modal on page entry");
  assert.ok(vue.includes("<InlineAuthSheet"), "must embed InlineAuthSheet for submit-time login & phone bind");
  assert.ok(vue.includes("runSubmitAuth("), "receiveCoupon and submitRedeemCode must trigger 2-step runSubmitAuth");

  // 2. Claim condition rendering & guide actions wired
  assert.ok(vue.includes("formatConditionSummary(item)"), "must render claim condition summary tag");
  assert.ok(vue.includes("handleIneligibleAction(item)"), "must wire guide action handler for ineligible coupons");
  assert.ok(vue.includes("has_dish_limit"), "must show dish limit badge when applicable");

  // 3. Re-entrancy lock placed before subscribe modal
  const lockIdx = vue.indexOf("this.claimingId = item.id;");
  const subIdx = vue.indexOf('requestSceneSubscribe("COUPON_EXPIRING"');
  assert.ok(lockIdx > 0 && subIdx > lockIdx, "claimingId lock must precede requestSceneSubscribe");

  // 4. Stable v-for key & pull-down refresh enabled
  assert.ok(vue.includes(':key="item.id"'), "ticket cards must key by item.id");
  const centerIdx = pagesJson.indexOf('"coupon-center/coupon-center"');
  assert.ok(centerIdx > 0, "coupon-center route exists in pages.json");
  const centerBlock = pagesJson.slice(centerIdx, centerIdx + 260);
  assert.ok(centerBlock.includes('"enablePullDownRefresh": true'), "coupon-center must enable pull-down refresh");
});

test("InlineAuthSheet provides explicit close button that aborts downstream callbacks without offering skip-login execution", () => {
  const sheet = fs.readFileSync("miniprogram/components/InlineAuthSheet.vue", "utf8");
  assert.ok(sheet.includes("v-if=\"effMode !== 'login' && effGuestText\""), "guest continue action must be hidden in login mode");
  assert.ok(sheet.includes('v-if="closable !== false"\n        class="auth-cancel-btn"\n        @tap="handleClose"\n      >关闭</view>'), "must render explicit 关闭 button");
  assert.ok(sheet.includes("this._impCallback = null;"), "closing must clear pending imperative callback so downstream event never runs");
  assert.ok(sheet.includes("runSubmitAuth(onProceed, options = {})"), "must expose 2-step runSubmitAuth pipeline");
  assert.ok(sheet.includes("this._openImperativePhoneStep();"), "login step must chain into phone authorization when unbound");
  assert.ok(sheet.includes("agreed: false"), "privacy checkbox must remain unchecked by default");
});

test("all browsing pages allow unrestricted unlogged browsing while gating data submissions", () => {
  const browsePages = [
    "miniprogram/pages/index/index.vue",
    "miniprogram/pages/home-page/page.vue",
    "miniprogram/pages/myorder/myorder.vue",
    "miniprogram/pages/my/my.vue",
    "miniprogram/packageOther/coupon-center/coupon-center.vue",
    "miniprogram/packageOther/coupon-list/coupon-list.vue",
    "miniprogram/packageOther/member-recharge/member-recharge.vue",
    "miniprogram/packageOther/invite-friend/invite-friend.vue",
    "miniprogram/packageOther/invite-friend/invite-records-detail.vue",
    "miniprogram/packageOther/ai-order-chat/ai-order-chat.vue",
    "miniprogram/packageOther/takeout-address/takeout-address.vue",
    "miniprogram/packageOther/takeout-address/takeout-address-edit.vue",
    "miniprogram/packageOther/profile-edit/profile-edit.vue",
    "miniprogram/packageOther/queue-ticket/queue-ticket.vue",
    "miniprogram/packageOther/parking/parking.vue",
    "miniprogram/packageOther/order-comment/order-comment.vue",
  ];
  for (const rel of browsePages) {
    const src = fs.readFileSync(rel, "utf8");
    assert.ok(!src.includes("showForceLoginSheet = true"), `${rel} must not force login modal on browse`);
    assert.ok(!src.includes("showLoginSheet = true"), `${rel} must not force login modal on browse`);
    assert.ok(!src.includes("requireLoginThen("), `${rel} must not block navigation/browsing with requireLoginThen`);
  }

  const submitPages = [
    "miniprogram/pages/index/index.vue",
    "miniprogram/pages/myorder/myorder.vue",
    "miniprogram/pages/my/my.vue",
    "miniprogram/packageOther/coupon-center/coupon-center.vue",
    "miniprogram/packageOther/member-recharge/member-recharge.vue",
    "miniprogram/packageOther/invite-friend/invite-friend.vue",
    "miniprogram/packageOther/ai-order-chat/ai-order-chat.vue",
    "miniprogram/packageOther/takeout-address/takeout-address.vue",
    "miniprogram/packageOther/takeout-address/takeout-address-edit.vue",
    "miniprogram/packageOther/profile-edit/profile-edit.vue",
    "miniprogram/packageOther/queue-ticket/queue-ticket.vue",
    "miniprogram/packageOther/parking/parking.vue",
    "miniprogram/packageOther/order-details/details.vue",
  ];
  for (const rel of submitPages) {
    const src = fs.readFileSync(rel, "utf8");
    assert.ok(src.includes("runSubmitAuth("), `${rel} must wire data submissions to 2-step runSubmitAuth`);
  }
});

test("confirm-order allows coupon selection for prepay dine-in orders", () => {
  const confirmVue = fs.readFileSync("miniprogram/packageOther/confirm-order/confirm-order.vue", "utf8");
  assert.ok(confirmVue.includes("isPrepayDineInOrder()"), "confirm-order must define isPrepayDineInOrder");
  assert.ok(
    confirmVue.includes("(!this.isDineInOrder || this.isPrepayDineInOrder)"),
    "couponAllowedForOrder must allow prepay dine-in orders"
  );
});

test("goods-details dish popup removes top-left close X and keeps single back button", () => {
  const dishPopup = fs.readFileSync("miniprogram/pages/home-page/components/goods-details.vue", "utf8");
  assert.ok(!dishPopup.includes("header-close-icon"), "must not render top-left × close icon in dish popup");
  assert.ok(dishPopup.includes("header-back-btn"), "must render single back button in dish popup header");
});
