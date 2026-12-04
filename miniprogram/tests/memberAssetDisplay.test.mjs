import assert from "node:assert/strict";
import fs from "node:fs";
import vm from "node:vm";

const read = path => fs.readFileSync(new URL(path, import.meta.url), "utf8");
const helper = read("../utils/memberAssetDisplay.js");
const { assetDisplayForProfile: display } = await import("data:text/javascript;base64," + Buffer.from(helper).toString("base64"));
assert.equal(display({balance: 0}).balance, 0);
assert.equal(display({balance: 90, memberAccessRequired: true}).balance, "—");
assert.equal(display({balance: 90, memberSummary: null}).balance, "—");
assert.equal(display({points: false}).points, "—");
assert.equal(display({memberSummary: {points: 3}}).points, 3);

const pending = [];
const cache = new Map();
let token = "one";
const context = {
  staticUrl: String, getStoredUserToken: () => token,
  persistUserAuthFromResponse: res => { token = res.user_token; },
  assetDisplayForProfile: display, wx: {setStorageSync: (k,v) => cache.set(k,v)},
  requestUtil: () => new Promise(resolve => pending.push(resolve))
};
function component(path) {
  const script = read(path).split("<script>")[1].split("</script>")[0]
    .replace(/^\s*import\s+[\s\S]*?from\s+['"][^'"]+['"];?/gm, "")
    .replace("export default", "globalThis.component =");
  return vm.runInNewContext(script, {...context});
}
const root = component("../App.vue");
const app = {globalData: {openid:"first",isLogin:true},getUserInfo:root.methods.getUserInfo};
context.getApp = () => app;
const page = component("../pages/my/my.vue");
const state = {assetRequest:0, assetDisplay:display(null)};
const refresh = () => page.methods.refreshUserInfoFromServer.call(state);
const old = refresh();
token = "two";
app.globalData.openid = "second";
const fresh = refresh();
pending[1]({code:0,data:{openid:"second",balance:12,session_key:"hidden"}});
await fresh;
pending[0]({code:0,data:{openid:"first",balance:99}});
await old;
assert.equal(state.assetDisplay.balance,12);
assert.equal(cache.get("userInfo").openid,"second");
assert.equal(cache.get("userInfo").session_key,undefined);
page.onHide.call(state);
assert.equal(state.assetDisplay.balance,"—");
console.log("Member asset display and stale profile regression checks passed");
const auth = page.methods.onGetPhoneNumber.bind(state);
state.verificationAttempt = 0;
state.verificationState = "";
state.refreshUserInfoFromServer = async () => {};
await auth({detail:{}});
assert.equal(state.verificationState, "denied");
const denied = auth({detail:{code:"official-test-code"}});
pending[2]({code:0,data:{phoneNumber:"example",updateSuccess:false}});
await denied;
assert.equal(state.verificationState, "error");
const collision = auth({detail:{code:"another-code"}});
pending[3]({code:409,error_code:"PHONE_REVIEW_REQUIRED"});
await collision;
assert.equal(state.verificationState, "review");

const verified = auth({detail:{code:"verified-code"}});
pending[4]({code:0,sessionMode:"GRANT",openid:"second",physicalOpenID:"second",memberAccessRequired:false,user_token:"grant",data:{updateSuccess:true,phoneNumber:"example"}});
state.userInfo = {};
await verified;
assert.equal(token,"grant");
assert.equal(state.verificationState,"bound");
const mismatched = auth({detail:{code:"other-code"}});
pending[5]({code:0,sessionMode:"GRANT",openid:"other",physicalOpenID:"other",memberAccessRequired:false,user_token:"foreign",data:{updateSuccess:true,phoneNumber:"example"}});
await mismatched;
assert.equal(token,"grant");
assert.equal(state.verificationState,"error");

// onHide during active WeChat phone verification must not discard returning GRANT token
const midHide = auth({detail:{code:"sms-flow-code"}});
assert.equal(state.verificationState,"loading");
page.onHide.call(state);
assert.equal(state.verificationState,"loading");
assert.equal(state.assetDisplay.balance,"—");
pending[6]({code:0,sessionMode:"GRANT",openid:"second",physicalOpenID:"second",memberAccessRequired:false,user_token:"grant-after-hide",data:{updateSuccess:true,phoneNumber:"13800135521"}});
await midHide;
assert.equal(token,"grant-after-hide");
assert.equal(state.verificationState,"bound");

const codes = [];
const calls = [];
const loginState = {globalData:{openid:"member", sessionMode:"GRANT"}};
context.wx.login = ({success}) => {
  const code = "fresh-" + (codes.length + 1);
  codes.push(code);
  success({code});
};
context.requestUtil = req => new Promise(resolve => calls.push({req, resolve}));
context.persistUserAuthFromResponse = res => {
  token = res.user_token;
  loginState.globalData.openid = res.openid;
  loginState.globalData.sessionMode = res.sessionMode;
  return true;
};
const login = component("../App.vue").methods.wxLogin.bind(loginState);
const turn = () => new Promise(resolve => setImmediate(resolve));
const renewal = login();
await turn();
assert.equal(calls[0].req.url, "/user/identity/renew");
calls[0].resolve({code:0,openid:"member",physicalOpenID:"member",sessionMode:"GRANT",user_token:"new"});
assert.equal(await renewal, "member");
const fallback = login();
await turn();
calls[1].resolve({code:401,error_code:"INVALID_IDENTITY_GRANT"});
await turn();
assert.equal(calls[2].req.url, "/order/getOpenid");
assert.notEqual(calls[1].req.data.code, calls[2].req.data.code);
calls[2].resolve({code:0,openid:"member",sessionMode:"ORIGINAL_ONLY",user_token:"original"});
await fallback;
assert.equal(loginState.globalData.sessionMode, "ORIGINAL_ONLY");
const stale = login();
await turn();
loginState.globalData.openid = "changed";
calls[3].resolve({code:0,openid:"member",user_token:"stale"});
await assert.rejects(stale);
assert.equal(token,"original");
console.log("Member session renewal, fresh-code fallback and account switching passed");
