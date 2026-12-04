import assert from "node:assert/strict";
import * as rechargePay from "../utils/rechargePay.js";

// AC-04: Pure exported helpers in miniprogram/utils/rechargePay.js
assert.equal(
  typeof rechargePay.isDeductHistoryRow,
  "function",
  "isDeductHistoryRow must be exported"
);
assert.equal(
  typeof rechargePay.formatHistorySignedAmount,
  "function",
  "formatHistorySignedAmount must be exported"
);
assert.equal(
  typeof rechargePay.historyChannelLabel,
  "function",
  "historyChannelLabel must be exported"
);
assert.equal(
  typeof rechargePay.canSubmitRechargeAmount,
  "function",
  "canSubmitRechargeAmount must be exported"
);

// 1. ADMIN_DEDUCT / negative amount detection
assert.equal(
  rechargePay.isDeductHistoryRow({ biz_type: "ADMIN_DEDUCT", total_amount: -50 }),
  true
);
assert.equal(
  rechargePay.isDeductHistoryRow({ bizType: "ADMIN_DEDUCT", total_amount: 50 }),
  true
);
assert.equal(
  rechargePay.isDeductHistoryRow({ biz_type: "RECHARGE", total_amount: -20 }),
  true
);
assert.equal(
  rechargePay.isDeductHistoryRow({ biz_type: "RECHARGE", total_amount: 200 }),
  false
);

// 2. Signed amount formatting: NEVER "+-50"
const deductNeg = rechargePay.formatHistorySignedAmount({
  biz_type: "ADMIN_DEDUCT",
  total_amount: -50,
});
assert.equal(deductNeg, "-50.00");
assert.ok(!deductNeg.includes("+-"), "must never emit +- prefix");

const deductPosRaw = rechargePay.formatHistorySignedAmount({
  biz_type: "ADMIN_DEDUCT",
  total_amount: 50,
});
assert.equal(deductPosRaw, "-50.00");

const rechargePos = rechargePay.formatHistorySignedAmount({
  biz_type: "RECHARGE",
  total_amount: 200,
});
assert.equal(rechargePos, "+200.00");

// 3. Channel label mapping
assert.equal(
  rechargePay.historyChannelLabel({ biz_type: "ADMIN_DEDUCT", channel: "admin" }),
  "门店扣减"
);
assert.equal(
  rechargePay.historyChannelLabel({ biz_type: "RECHARGE", channel: "admin" }),
  "门店人工"
);
assert.equal(
  rechargePay.historyChannelLabel({ biz_type: "RECHARGE", channel: "wechat" }),
  "微信充值"
);

// 4. canSubmitRechargeAmount aligned with normalizeRechargeAmountYuan
const enabledCaps = { onlinePaymentEnabled: true, wechatPayEnabled: true };
const disabledCaps = { onlinePaymentEnabled: false, wechatPayEnabled: false };

assert.equal(rechargePay.canSubmitRechargeAmount(50, enabledCaps, false), true);
assert.equal(rechargePay.canSubmitRechargeAmount(49.999, enabledCaps, false), true);
assert.equal(rechargePay.canSubmitRechargeAmount(49.99, enabledCaps, false), false);
assert.equal(rechargePay.canSubmitRechargeAmount(10000.004, enabledCaps, false), true);
assert.equal(rechargePay.canSubmitRechargeAmount(10000.01, enabledCaps, false), false);
assert.equal(rechargePay.canSubmitRechargeAmount(100, enabledCaps, true), false);
assert.equal(rechargePay.canSubmitRechargeAmount(100, disabledCaps, false), false);

console.log("miniprogram wi146_recharge_pay.test.mjs: ALL PASS");
