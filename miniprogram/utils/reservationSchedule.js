const WEEKDAYS = ['周日', '周一', '周二', '周三', '周四', '周五', '周六'];
const DEFAULT_START_MINUTES = 11 * 60; // 11:00
const DEFAULT_END_MINUTES = 21 * 60 + 30; // 21:30
const SLOT_STEP_MINUTES = 30;
const SEVEN_DAYS_MS = 7 * 24 * 60 * 60 * 1000;

function pad2(n) {
  return String(n).padStart(2, '0');
}

function formatDateStr(d) {
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`;
}

function parseLocalDateTime(str) {
  if (typeof str !== 'string') return null;
  const trimmed = str.trim().replace('T', ' ');
  const m = /^(\d{4})-(\d{2})-(\d{2})\s+(\d{2}):(\d{2})(?::(\d{2}))?$/.exec(trimmed);
  if (!m) return null;
  const year = Number(m[1]);
  const month = Number(m[2]);
  const day = Number(m[3]);
  const hour = Number(m[4]);
  const minute = Number(m[5]);
  const second = m[6] !== undefined ? Number(m[6]) : 0;
  const dt = new Date(year, month - 1, day, hour, minute, second, 0);
  if (
    dt.getFullYear() !== year ||
    dt.getMonth() !== month - 1 ||
    dt.getDate() !== day ||
    dt.getHours() !== hour ||
    dt.getMinutes() !== minute ||
    dt.getSeconds() !== second
  ) {
    return null;
  }
  return dt;
}

/**
 * Build today + next (count - 1) days for dine-in advance reservation (default 7 days).
 */
export function buildReservationDays(now = new Date(), count = 7) {
  const base = now instanceof Date ? new Date(now.getTime()) : new Date(now);
  base.setHours(0, 0, 0, 0);
  const total = Math.max(1, Number(count) || 7);
  const days = [];
  for (let i = 0; i < total; i += 1) {
    const d = new Date(base.getTime() + i * 24 * 60 * 60 * 1000);
    const label = i === 0 ? '今天' : i === 1 ? '明天' : i === 2 ? '后天' : WEEKDAYS[d.getDay()];
    days.push({
      dateStr: formatDateStr(d),
      label,
      sub: `${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`,
      isToday: i === 0,
    });
  }
  return days;
}

/**
 * Build 30-minute reservation slots (11:00..21:30), disabling past slots when dateStr is today.
 */
export function buildReservationSlots(dateStr, now = new Date()) {
  const effectiveNow = now instanceof Date ? now : new Date(now);
  const todayStr = formatDateStr(effectiveNow);
  const isToday = dateStr === todayStr;
  const nowMinutes = effectiveNow.getHours() * 60 + effectiveNow.getMinutes();

  const slots = [];
  for (let mins = DEFAULT_START_MINUTES; mins <= DEFAULT_END_MINUTES; mins += SLOT_STEP_MINUTES) {
    const hh = Math.floor(mins / 60);
    const mm = mins % 60;
    const slot = `${pad2(hh)}:${pad2(mm)}`;
    const disabled = isToday ? mins <= nowMinutes : false;
    slots.push({ slot, disabled });
  }
  return slots;
}

/**
 * Validate reservation datetime: strictly in future, within 7 days, 30-minute granularity (:00 or :30).
 */
export function isValidReservationDateTime(isoStr, now = new Date()) {
  const parsed = parseLocalDateTime(isoStr);
  if (!parsed) return false;
  const effectiveNow = now instanceof Date ? now : new Date(now);
  const diff = parsed.getTime() - effectiveNow.getTime();
  if (diff <= 0 || diff > SEVEN_DAYS_MS) return false;
  const minute = parsed.getMinutes();
  const second = parsed.getSeconds();
  return (minute === 0 || minute === 30) && second === 0;
}

/**
 * Build reservation payload fields merged into dine-in order creation request.
 */
export function buildReservationOrderPayload({
  enabled = false,
  dateStr = '',
  slot = '',
  contactName = '',
  contactPhone = '',
} = {}) {
  if (!enabled) {
    return { is_reservation: 0 };
  }
  const cleanDate = String(dateStr || '').trim();
  const cleanSlot = String(slot || '').trim();
  const payload = {
    is_reservation: 1,
    reservation_time: cleanDate && cleanSlot ? `${cleanDate} ${cleanSlot}:00` : '',
  };
  const cleanName = String(contactName || '').trim();
  const cleanPhone = String(contactPhone || '').trim();
  if (cleanName) payload.reservation_contact_name = cleanName;
  if (cleanPhone) payload.reservation_contact_phone = cleanPhone;
  return payload;
}
