import assert from "node:assert/strict";
import fs from "node:fs";
import vm from "node:vm";

const storage = new Map();
const sockets = [];
const requests = [];
const app = {globalData: {openid: "first"}};
let token = "first-token";
const wx = {
  getStorageSync: key => storage.get(key),
  setStorageSync: (key, value) => storage.set(key, value),
  removeStorageSync: key => storage.delete(key),
  connectSocket(options) {
    const socket = {options, close() {}, send() {}};
    for (const event of ["Open", "Message", "Error", "Close"]) {
      socket["on" + event] = callback => { socket[event] = callback; };
    }
    sockets.push(socket);
    return socket;
  }
};
const source = fs.readFileSync(new URL("../utils/unifiedNotifyCenter.js", import.meta.url), "utf8")
  .replace(/^import .*;$/gm, "").replace(/^export /gm, "");
const ctx = vm.createContext({
  wx, getApp: () => app, getBaseUrl: () => "https://example.test", getCurrentShopId: () => 1,
  getStoredUserToken: () => token, requestUtil: () => new Promise(resolve => requests.push(resolve)),
  clearTimeout, clearInterval, setInterval, setTimeout
});
vm.runInContext(source, ctx);
storage.set("openid", "first");
ctx.ensureUnifiedNotifySocketStarted();
assert.equal(sockets.length, 1);
assert.equal(sockets[0].options.header["X-User-Token"], token);
assert.equal(sockets[0].options.url.includes(token), false);
sockets[0].Open();
token = "second-token";
app.globalData.openid = "second";
storage.set("openid", "second");
ctx.notifyContextChanged();
sockets[1].Open();
sockets[0].Close();
requests[0]({code:0,data:{items:[],server_head_seq_id:444}});
await new Promise(resolve => setImmediate(resolve));
assert.equal(ctx.isUnifiedNotifySocketConnected(), true);
assert.equal(ctx.getLastSeqId(), 0);
requests[1]({code:0,data:{items:[],server_head_seq_id:7}});
await new Promise(resolve => setImmediate(resolve));
assert.equal(ctx.getLastSeqId(), 7);
ctx.stopUnifiedNotifySocket();
console.log("Notification session isolation passed");
