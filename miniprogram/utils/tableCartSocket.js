/**
 * 同桌共享购物车 WebSocket 客户端（统一扫同一桌台码即可实时同步购物车）。
 * 连接路径：wss://<host>/ws/table-cart?shopId=<shopId>&tableNumber=<tableNumber>&clientId=<clientId>&nickname=<nickname>
 * 同时配合 HTTP /table-cart/snapshot 与 /table-cart/sync 做首屏兜底与断线补同步。
 */

import { getBaseUrl, requestUtil } from './requestUtil.js';

const HEARTBEAT_MS = 25000;
const RECONNECT_BASE_MS = 1200;
const RECONNECT_MAX_MS = 12000;

function deriveTableCartWsUrl(baseUrl, { shopId, tableNumber, clientId, nickname }) {
  const cleanBase = String(baseUrl || '').replace(/\/+$/, '');
  let wsBase = '';
  if (cleanBase.startsWith('https://')) {
    wsBase = 'wss://' + cleanBase.slice(8) + '/ws/table-cart';
  } else if (cleanBase.startsWith('http://')) {
    wsBase = 'ws://' + cleanBase.slice(7) + '/ws/table-cart';
  } else {
    wsBase = 'wss://' + cleanBase + '/ws/table-cart';
  }
  const params = [
    `shopId=${encodeURIComponent(String(shopId || 1))}`,
    `tableNumber=${encodeURIComponent(String(tableNumber || '').trim())}`,
    `clientId=${encodeURIComponent(String(clientId || ''))}`,
  ];
  if (nickname) {
    params.push(`nickname=${encodeURIComponent(String(nickname).slice(0, 24))}`);
  }
  return `${wsBase}?${params.join('&')}`;
}

function normalizeCartItems(items) {
  if (!Array.isArray(items)) return [];
  const out = [];
  for (let i = 0; i < items.length; i++) {
    const it = items[i];
    if (!it || typeof it !== 'object') continue;
    const qty = Number(it.quantity) || 0;
    if (qty <= 0) continue;
    out.push({
      ...it,
      quantity: qty,
    });
  }
  return out;
}

function createClientId() {
  return 'mp_' + Date.now().toString(36) + '_' + Math.random().toString(36).slice(2, 8);
}

class TableCartClient {
  constructor() {
    this.clientId = createClientId();
    this.shopId = 0;
    this.tableNumber = '';
    this.nickname = '';
    this.socketTask = null;
    this.connected = false;
    this.closedManually = false;
    this.reconnectTimer = null;
    this.heartbeatTimer = null;
    this.pushDebounceTimer = null;
    this.reconnectAttempt = 0;
    this.lastVersion = -1;
    this.onlineCount = 1;
    this.callbacks = {};
  }

  connect({ shopId, tableNumber, nickname = '', onSnapshot, onCartUpdated, onPresence, onOrderSubmitted }) {
    const tn = String(tableNumber || '').trim();
    const sid = Number(shopId) || 1;
    if (!tn) {
      this.disconnect();
      return;
    }

    const sameRoom = this.shopId === sid && this.tableNumber === tn && this.socketTask && !this.closedManually;
    this.callbacks = { onSnapshot, onCartUpdated, onPresence, onOrderSubmitted };
    this.nickname = nickname || this.nickname || '';

    if (sameRoom) {
      return;
    }

    this.disconnect();
    this.shopId = sid;
    this.tableNumber = tn;
    this.closedManually = false;
    this.reconnectAttempt = 0;
    this.lastVersion = -1;

    this._fetchHttpSnapshot();
    this._openSocket();
  }

  disconnect() {
    this.closedManually = true;
    this.connected = false;
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
    if (this.heartbeatTimer) {
      clearInterval(this.heartbeatTimer);
      this.heartbeatTimer = null;
    }
    if (this.pushDebounceTimer) {
      clearTimeout(this.pushDebounceTimer);
      this.pushDebounceTimer = null;
    }
    if (this.socketTask) {
      try {
        this.socketTask.close({ code: 1000, reason: 'leave_table' });
      } catch (_) {}
      this.socketTask = null;
    }
    this.shopId = 0;
    this.tableNumber = '';
    this.onlineCount = 1;
  }

  async _fetchHttpSnapshot() {
    if (!this.tableNumber) return;
    try {
      const res = await requestUtil({
        url: '/table-cart/snapshot',
        method: 'get',
        data: { table_number: this.tableNumber, shop_id: this.shopId },
        silent: true,
      });
      if (res && res.code === 0) {
        this._handleIncomingSnapshot('CART_SNAPSHOT', res, '');
      }
    } catch (_) {
      // WSS 连接建立后会立即下发快照，此处静默兜底
    }
  }

  _openSocket() {
    if (this.closedManually || !this.tableNumber) return;
    if (typeof wx === 'undefined' || typeof wx.connectSocket !== 'function') return;

    const url = deriveTableCartWsUrl(getBaseUrl(), {
      shopId: this.shopId,
      tableNumber: this.tableNumber,
      clientId: this.clientId,
      nickname: this.nickname,
    });

    const task = wx.connectSocket({ url });
    this.socketTask = task;

    task.onOpen(() => {
      if (this.socketTask !== task || this.closedManually) {
        try { task.close({}); } catch (_) {}
        return;
      }
      this.connected = true;
      this.reconnectAttempt = 0;
      this._startHeartbeat();
    });

    task.onMessage((evt) => {
      if (this.socketTask !== task || this.closedManually) return;
      this._onMessage(evt && evt.data);
    });

    task.onClose(() => {
      if (this.socketTask !== task) return;
      this.connected = false;
      this._stopHeartbeat();
      this.socketTask = null;
      if (!this.closedManually) {
        this._scheduleReconnect();
      }
    });

    task.onError(() => {
      if (this.socketTask !== task) return;
      this.connected = false;
      this._stopHeartbeat();
    });
  }

  _startHeartbeat() {
    this._stopHeartbeat();
    this.heartbeatTimer = setInterval(() => {
      if (!this.connected || !this.socketTask) return;
      try {
        this.socketTask.send({ data: JSON.stringify({ type: 'PING' }) });
      } catch (_) {}
    }, HEARTBEAT_MS);
  }

  _stopHeartbeat() {
    if (this.heartbeatTimer) {
      clearInterval(this.heartbeatTimer);
      this.heartbeatTimer = null;
    }
  }

  _scheduleReconnect() {
    if (this.closedManually || !this.tableNumber || this.reconnectTimer) return;
    const delay = Math.min(RECONNECT_BASE_MS * Math.pow(2, this.reconnectAttempt), RECONNECT_MAX_MS);
    this.reconnectAttempt += 1;
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      this._openSocket();
    }, delay);
  }

  _onMessage(raw) {
    if (!raw || typeof raw !== 'string') return;
    let msg = null;
    try {
      msg = JSON.parse(raw);
    } catch (_) {
      return;
    }
    if (!msg || !msg.type) return;
    const type = String(msg.type).toUpperCase();
    if (type === 'PONG') return;

    if (type === 'PRESENCE') {
      const cnt = Number(msg.data && msg.data.onlineCount) || 1;
      this.onlineCount = cnt;
      if (typeof this.callbacks.onPresence === 'function') {
        this.callbacks.onPresence(cnt);
      }
      return;
    }

    if (type === 'ORDER_SUBMITTED') {
      const data = msg.data || {};
      this.lastVersion = Number(data.version) || this.lastVersion + 1;
      if (typeof this.callbacks.onOrderSubmitted === 'function') {
        this.callbacks.onOrderSubmitted(data);
      }
      return;
    }

    if (type === 'CART_SNAPSHOT' || type === 'CART_UPDATED') {
      this._handleIncomingSnapshot(type, msg.data || {}, msg.senderClientId || '');
    }
  }

  _handleIncomingSnapshot(type, data, senderClientId) {
    if (!data || typeof data !== 'object') return;
    const ver = Number(data.version);
    if (Number.isFinite(ver) && ver < this.lastVersion) {
      return;
    }
    if (Number.isFinite(ver)) {
      this.lastVersion = ver;
    }
    if (data.onlineCount != null) {
      this.onlineCount = Math.max(1, Number(data.onlineCount) || 1);
      if (typeof this.callbacks.onPresence === 'function') {
        this.callbacks.onPresence(this.onlineCount);
      }
    }
    // 忽略本端刚发出去的回声，避免本地连续点击时抖动
    if (type === 'CART_UPDATED' && senderClientId && senderClientId === this.clientId) {
      return;
    }
    const items = normalizeCartItems(data.items);
    const payload = { ...data, items };
    if (type === 'CART_SNAPSHOT' && typeof this.callbacks.onSnapshot === 'function') {
      this.callbacks.onSnapshot(payload);
    } else if (typeof this.callbacks.onCartUpdated === 'function') {
      this.callbacks.onCartUpdated(payload);
    }
  }

  pushCart(items, { immediate = false } = {}) {
    if (!this.tableNumber) return;
    const normalized = normalizeCartItems(items);
    const sendNow = () => {
      const frame = {
        type: 'SYNC_CART',
        items: normalized,
        actorName: this.nickname || '',
      };
      if (this.connected && this.socketTask) {
        try {
          this.socketTask.send({ data: JSON.stringify(frame) });
          return;
        } catch (_) {}
      }
      // WSS 未就绪时走 HTTP 同步并触发服务端同桌广播
      requestUtil({
        url: '/table-cart/sync',
        method: 'post',
        data: {
          shop_id: this.shopId,
          table_number: this.tableNumber,
          clientId: this.clientId,
          actorName: this.nickname || '',
          items: normalized,
        },
        silent: true,
      }).catch(() => {});
    };

    if (this.pushDebounceTimer) {
      clearTimeout(this.pushDebounceTimer);
      this.pushDebounceTimer = null;
    }
    if (immediate) {
      sendNow();
    } else {
      this.pushDebounceTimer = setTimeout(() => {
        this.pushDebounceTimer = null;
        sendNow();
      }, 100);
    }
  }

  clearCart() {
    this.pushCart([], { immediate: true });
  }
}

const tableCartClient = new TableCartClient();

export {
  tableCartClient,
  TableCartClient,
  deriveTableCartWsUrl,
  normalizeCartItems,
};
