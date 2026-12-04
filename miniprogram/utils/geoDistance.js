/**
 * 球面距离（km），经纬度为 WGS84/ GCJ-02 均按角度计算
 */
export function distanceKm(lat1, lng1, lat2, lng2) {
  const a1 = Number(lat1);
  const o1 = Number(lng1);
  const a2 = Number(lat2);
  const o2 = Number(lng2);
  if (![a1, o1, a2, o2].every((n) => Number.isFinite(n))) {
    return NaN;
  }
  const toRad = (d) => (d * Math.PI) / 180;
  const R = 6371;
  const dLat = toRad(a2 - a1);
  const dLng = toRad(o2 - o1);
  const c =
    Math.sin(dLat / 2) * Math.sin(dLat / 2) +
    Math.cos(toRad(a1)) * Math.cos(toRad(a2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
  return R * 2 * Math.atan2(Math.sqrt(c), Math.sqrt(1 - c));
}

/**
 * 解析门店经纬度（与 openapi Shop 常见字段一致）
 * @param {object} shop
 * @returns {{ lat: number, lng: number } | null}
 */
function shopLatLng(shop) {
  if (!shop) return null;
  const la = shop.latitude;
  const lo = shop.longitude;
  const altLat = la != null ? la : shop.lat;
  const altLng = lo != null ? lo : shop.lng;
  const lat = Number(altLat);
  const lng = Number(altLng);
  if (!Number.isFinite(lat) || !Number.isFinite(lng)) return null;
  if (Math.abs(lat) < 1e-6 && Math.abs(lng) < 1e-6) return null;
  return { lat, lng };
}

/**
 * 从营业列表中选取与当前用户坐标直线距离最近的门店
 * @param {object[]} shops
 * @param {{ latitude: number, longitude: number }} user
 * @returns {object | null}
 */
export function findNearestShop(shops, user) {
  if (!Array.isArray(shops) || !user) return null;
  const uLat = Number(user.latitude);
  const uLng = Number(user.longitude);
  if (!Number.isFinite(uLat) || !Number.isFinite(uLng)) return null;
  let best = null;
  let bestD = Infinity;
  shops.forEach((s) => {
    const pos = shopLatLng(s);
    if (!pos) return;
    const d = distanceKm(uLat, uLng, pos.lat, pos.lng);
    if (!Number.isFinite(d) || d < 0) return;
    if (d < bestD) {
      bestD = d;
      best = s;
    }
  });
  return best;
}

/**
 * 用户到指定门店的直线距离（km），用于展示
 * @param {{ latitude: number, longitude: number } | null} user
 * @param {object} shop
 * @returns {number | null}
 */
export function distanceUserToShopKm(user, shop) {
  if (!user) return null;
  const uLat = Number(user.latitude);
  const uLng = Number(user.longitude);
  const pos = shopLatLng(shop);
  if (!Number.isFinite(uLat) || !Number.isFinite(uLng) || !pos) return null;
  const d = distanceKm(uLat, uLng, pos.lat, pos.lng);
  return Number.isFinite(d) && d >= 0 ? d : null;
}

/**
 * 从门店地址和名称中解析城市及区县（用于跨城/远距离强提示）
 * @param {string} address
 * @param {string} name
 * @returns {string} 例如 "江门市 · 鹤山市", "深圳市 · 宝安区"
 */
export function extractShopCity(address, name) {
  if (!address && !name) return "未知城市";
  const rawAddr = String(address || "").trim();
  const rawName = String(name || "").trim();

  // 反向地址（逗号分隔：如 航空路, 宝安区, 深圳市, 广东省）
  if (rawAddr.includes(",")) {
    const parts = rawAddr.split(",").map((s) => s.trim());
    const cityPart = parts.find((p) => /[市|州|盟]$/.test(p));
    if (cityPart) {
      const distPart = parts.find((p) => /[区|县|旗]$/.test(p));
      return distPart ? `${cityPart} · ${distPart}` : cityPart;
    }
  }

  // 正向标准地址：匹配 XX省? XX市? XX(区|县|县级市)?
  const m = rawAddr.match(
    /(?:省|自治区)?([^省市自治区]+?[市|州|盟])(?:([^市区县旗]+?[区|县|市|旗]))?/
  );
  if (m) {
    const city = m[1];
    const dist = m[2];
    if (dist && dist !== city) {
      return `${city} · ${dist}`;
    }
    return city;
  }

  // 兜底查找 XX市
  const cityM = (rawAddr + " " + rawName).match(/([^\s,，。]+市)/);
  if (cityM) return cityM[1];

  return "目标城市";
}
