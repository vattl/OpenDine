import { requestUtil } from "./requestUtil.js";
import { getCurrentShopId } from "./shopContext.js";

/** 默认兜底范围（与服务端默认一致；页面加载后会由 GET /config/recharge-tiers 覆盖） */
export const RECHARGE_AMOUNT_MIN = 50;
export const RECHARGE_AMOUNT_MAX = 10000;

/**
 * 默认充送档位兜底；线上以 GET /config/recharge-tiers 返回的后台动态配置为准
 * @type {{ amount: number, gift: number }[]}
 */
export const RECHARGE_GIFT_TIERS = [
  { amount: 100, gift: 0 },
  { amount: 200, gift: 10 },
  { amount: 500, gift: 50 },
  { amount: 1000, gift: 120 },
  { amount: 5000, gift: 750 },
  { amount: 10000, gift: 2000 },
];

export function normalizeRechargeAmountYuan(y) {
  const n = Number(y);
  if (!Number.isFinite(n)) return null;
  return Math.round(n * 100) / 100;
}

/**
 * 拉取后台动态配置的充值档位与上下限（GET /config/recharge-tiers），失败或空数据时安全回退默认档位。
 * @returns {Promise<{ minYuan: number, maxYuan: number, customEnabled: boolean, tiers: { amount: number, gift: number }[] }>}
 */
export async function fetchRechargeTiersConfig() {
  const fallback = {
    minYuan: RECHARGE_AMOUNT_MIN,
    maxYuan: RECHARGE_AMOUNT_MAX,
    customEnabled: true,
    tiers: RECHARGE_GIFT_TIERS.map((t) => ({ ...t })),
  };
  try {
    const res = await requestUtil({
      url: "/config/recharge-tiers",
      method: "get",
      showLoading: false,
    });
    if (!res || res.code !== 0) return fallback;
    const minYuan = Number(res.minYuan);
    const maxYuan = Number(res.maxYuan);
    const customEnabled = res.customEnabled !== false;
    const rawTiers = Array.isArray(res.tiers) ? res.tiers : [];
    const tiers = rawTiers
      .map((row) => ({
        amount: normalizeRechargeAmountYuan(row && row.amount),
        gift: normalizeRechargeAmountYuan((row && row.gift) || 0) || 0,
      }))
      .filter((t) => t.amount != null && t.amount > 0 && t.gift >= 0)
      .sort((a, b) => a.amount - b.amount);
    return {
      minYuan: Number.isFinite(minYuan) && minYuan > 0 ? minYuan : fallback.minYuan,
      maxYuan: Number.isFinite(maxYuan) && maxYuan > 0 ? maxYuan : fallback.maxYuan,
      customEnabled,
      tiers: tiers.length > 0 ? tiers : fallback.tiers,
    };
  } catch (e) {
    return fallback;
  }
}

/**
 * 判断充值流水行是否为余额扣减（ADMIN_DEDUCT 或金额为负）。
 * @param {Record<string, any> | null | undefined} row
 * @returns {boolean}
 */
export function isDeductHistoryRow(row) {
  if (!row || typeof row !== "object") return false;
  const bizType = String(row.biz_type || row.bizType || "").trim().toUpperCase();
  if (bizType === "ADMIN_DEDUCT") return true;
  const totalRaw = row.total_amount != null ? row.total_amount : row.totalAmount;
  if (totalRaw != null && Number.isFinite(Number(totalRaw)) && Number(totalRaw) < 0) {
    return true;
  }
  const rechargeRaw = row.recharge_amount != null ? row.recharge_amount : row.rechargeAmount;
  if (rechargeRaw != null && Number.isFinite(Number(rechargeRaw)) && Number(rechargeRaw) < 0) {
    return true;
  }
  return false;
}

/**
 * 格式化带符号的充值/扣减流水金额：扣减行永远返回 "-xx.xx"，充值行返回 "+xx.xx"，杜绝 "+-50"。
 * @param {Record<string, any> | null | undefined} row
 * @returns {string}
 */
export function formatHistorySignedAmount(row) {
  if (!row || typeof row !== "object") return "+0.00";
  const totalRaw = row.total_amount != null ? row.total_amount : row.totalAmount;
  let value = totalRaw != null ? Number(totalRaw) : NaN;
  if (!Number.isFinite(value)) {
    const r = Number(row.recharge_amount != null ? row.recharge_amount : row.rechargeAmount || 0);
    const g = Number(row.gift_amount != null ? row.gift_amount : row.giftAmount || 0);
    value = (Number.isFinite(r) ? r : 0) + (Number.isFinite(g) ? g : 0);
  }
  const absFormatted = (Math.round(Math.abs(value) * 100) / 100).toFixed(2);
  return isDeductHistoryRow(row) ? `-${absFormatted}` : `+${absFormatted}`;
}

/**
 * 充值流水渠道展示标签。
 * @param {Record<string, any> | null | undefined} row
 * @returns {string}
 */
export function historyChannelLabel(row) {
  if (isDeductHistoryRow(row)) return "门店扣减";
  const ch = String((row && row.channel) || "").trim().toLowerCase();
  if (ch === "admin") return "门店人工";
  if (ch === "wechat") return "微信充值";
  return ch || "-";
}

/**
 * 与 normalizeRechargeAmountYuan 保持一致的提交前校验（兼容动态上下限）。
 * @param {number | string} amountYuan
 * @param {Record<string, any> | null | undefined} paymentCapabilities
 * @param {boolean} paying
 * @param {number} [minYuan]
 * @param {number} [maxYuan]
 * @returns {boolean}
 */
export function canSubmitRechargeAmount(
  amountYuan,
  paymentCapabilities,
  paying,
  minYuan = RECHARGE_AMOUNT_MIN,
  maxYuan = RECHARGE_AMOUNT_MAX
) {
  if (paying) return false;
  if (paymentCapabilities != null && typeof paymentCapabilities === "object") {
    if (
      paymentCapabilities.onlinePaymentEnabled === false ||
      paymentCapabilities.wechatPayEnabled === false
    ) {
      return false;
    }
  }
  const normalized = normalizeRechargeAmountYuan(amountYuan);
  if (normalized == null) return false;
  const minLimit = Number.isFinite(Number(minYuan)) && Number(minYuan) > 0 ? Number(minYuan) : RECHARGE_AMOUNT_MIN;
  const maxLimit = Number.isFinite(Number(maxYuan)) && Number(maxYuan) >= minLimit ? Number(maxYuan) : RECHARGE_AMOUNT_MAX;
  return normalized >= minLimit && normalized <= maxLimit;
}

/**
 * 本金命中活动档时返回赠送（元），否则 0（与 openapi：不传/0 表示不要赠送）
 * @param {number} y
 * @param {{ amount: number, gift: number }[]} [tiers]
 * @returns {number}
 */
export function giftForRechargeAmountYuan(y, tiers = RECHARGE_GIFT_TIERS) {
  const n = normalizeRechargeAmountYuan(y);
  if (n == null || n <= 0) return 0;
  const list = Array.isArray(tiers) && tiers.length > 0 ? tiers : RECHARGE_GIFT_TIERS;
  const hit = list.find((t) => Math.abs(Number(t.amount) - n) < 1e-6);
  return hit ? Number(hit.gift) || 0 : 0;
}

/** 赠送金额序列化为接口字符串（元） */
function giftYuanToApiString(giftYuan) {
  const g = normalizeRechargeAmountYuan(giftYuan);
  if (g == null || g <= 0) return null;
  return Number.isInteger(g) ? String(g) : (Math.round(g * 100) / 100).toFixed(2);
}

/**
 * C 端会员微信充值：先 `POST /order/recharge`，若换单无 payParams，则仅用 `POST /order/getPrepayId` 续拉（勿重复 recharge）。
 * @param {{ openid: string, amountYuan: number, takeOut?: string, tiers?: { amount: number, gift: number }[], minYuan?: number, maxYuan?: number }} p
 * @returns {Promise<any>}
 */
export async function rechargeCreateAndGetPayParams({
  openid,
  amountYuan,
  takeOut = "",
  tiers = RECHARGE_GIFT_TIERS,
  minYuan = RECHARGE_AMOUNT_MIN,
  maxYuan = RECHARGE_AMOUNT_MAX,
}) {
  const minLimit = Number.isFinite(Number(minYuan)) && Number(minYuan) > 0 ? Number(minYuan) : RECHARGE_AMOUNT_MIN;
  const maxLimit = Number.isFinite(Number(maxYuan)) && Number(maxYuan) >= minLimit ? Number(maxYuan) : RECHARGE_AMOUNT_MAX;
  const amount = normalizeRechargeAmountYuan(amountYuan);
  if (amount == null || amount < minLimit || amount > maxLimit) {
    return {
      code: -1,
      msg: `充值金额须在 ${minLimit}～${maxLimit} 元之间`,
    };
  }
  const amountStr = String(amount);
  const giftStr = giftYuanToApiString(giftForRechargeAmountYuan(amount, tiers));

  /** @type {Record<string, string>} */
  const payload = { openid, amount: amountStr };
  if (giftStr != null) {
    payload.gift_amount = giftStr;
  }
  if (takeOut != null && String(takeOut).trim() !== "") {
    payload.takeOut = String(takeOut);
  }
  const sid = getCurrentShopId();
  if (sid != null && sid > 0) {
    payload.shop_id = String(sid);
  }

  const first = await requestUtil({
    url: "/order/recharge",
    method: "post",
    data: payload,
    showLoading: false,
  });
  if (!first || first.code !== 0) return first;
  if (first.payParams) return first;

  const orderNo = first.newOrderNo || first.orderNo;
  if (!orderNo) return first;

  const payData = {
    orderNo,
    openid,
    totalAmount: amountStr,
    takeOut: takeOut != null ? String(takeOut) : "",
    coupon_id: "",
    coupon_type: "",
    discount_amount: 0,
  };

  let prep = await requestUtil({
    url: "/order/getPrepayId",
    method: "post",
    data: payData,
    showLoading: false,
  });
  let guard = 0;
  while (prep && prep.code === 0 && prep.newOrderNo && !prep.payParams && guard < 5) {
    guard += 1;
    payData.orderNo = prep.newOrderNo;
    prep = await requestUtil({
      url: "/order/getPrepayId",
      method: "post",
      data: payData,
      showLoading: false,
    });
  }
  return prep;
}
