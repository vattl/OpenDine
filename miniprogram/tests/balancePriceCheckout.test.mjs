import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';

const source = fs.readFileSync(new URL('../packageOther/order-details/details.vue', import.meta.url), 'utf8');
const script = source.split('<script>')[1].split('</script>')[0]
  .replace(/^\s*import\s+[\s\S]*?from\s+['"][^'"]+['"];?/gm, '')
  .replace('export default', 'globalThis.component =');

const requests = [];
const notifications = [];
const modals = [];
let respond = { code: 40937 };
const page = vm.runInNewContext(script, {
  paymentCapModule: {},
  staticUrl: String,
  dishImageUrlOrDefault: String,
  canOrderBeCommented: () => false,
  Order: {},
  getApp: () => ({ globalData: { openid: 'customer', userInfo: { phone: 'bound' } } }),
  requestUtil: async (request) => { requests.push(request); return respond; },
  wx: { showModal: (modal) => modals.push(modal), getStorageSync() {} },
  console,
});

function state(quote) {
  const context = {
    balanceQuoteFen: quote,
    paymentMethod: 'balance',
    other_data: { order_no: 'ORD-PRICE', transac_status: 'unsettled' },
    canProceedOnlineCheckout: true,
    canUseWechatPay: true,
    balanceChannelEnabled: true,
    showOnlinePaymentMethods: true,
    nightNinefoldShowPreview: true,
    displaySettAmount: '9.27',
    payAmountYuan: 9.27,
    userBalance: 10.3,
    get_menu: async () => notifications.push('refresh'),
    showToastMessage: (message) => notifications.push(message),
    openInsufficientBalanceModal: () => assert.fail('Unavailable quote must not suggest recharge'),
  };
  for (const name of [
    'usesBalanceQuote', 'isQuotedBalanceSelected', 'balanceAmountFormatted',
    'checkoutAmountFormatted', 'blocksBalanceForNinefold', 'canPayByBalance',
  ]) {
    Object.defineProperty(context, name, { get: page.computed[name].bind(context) });
  }
  context.payOrderByBalance = page.methods.payOrderByBalance.bind(context);
  return context;
}

const legacy = state(null);
assert.equal(legacy.canPayByBalance, false);
assert.equal(legacy.checkoutAmountFormatted, '9.27');

const current = state(1030);
assert.equal(current.blocksBalanceForNinefold, false);
assert.equal(current.canPayByBalance, true);
assert.equal(current.checkoutAmountFormatted, '10.30');
current.userBalance = 10.29;
assert.equal(current.canPayByBalance, false);
current.userBalance = 10.30;

const firstCheckout = page.methods.handleCheckout.call(current);
assert.match(modals.at(-1).content, /¥10\.30/);
current.balanceQuoteFen = 0;
modals.at(-1).success({ confirm: true });
await firstCheckout;
assert.equal(requests.length, 0);
assert.match(notifications.at(-1), /重新确认/);

await page.methods.handleCheckout.call(current);
assert.match(notifications.at(-1), /暂不可用/);
assert.equal(requests.length, 0);

current.balanceQuoteFen = 1030;
const confirmed = page.methods.handleCheckout.call(current);
modals.at(-1).success({ confirm: true });
await confirmed;
assert.equal(requests.length, 1);
assert.equal(requests[0].url, '/order/payByBalance');
assert.equal(requests[0].data.orderNo, 'ORD-PRICE');
assert.equal(requests[0].data.expectedBalanceFen, '1030');
assert.equal(notifications.at(-2), 'refresh');
assert.match(notifications.at(-1), /金额或规则已更新/);
