import assert from 'node:assert/strict';
import test from 'node:test';
import {
  buildReservationDays,
  buildReservationSlots,
  isValidReservationDateTime,
  buildReservationOrderPayload,
} from '../utils/reservationSchedule.js';

const FIXED_NOW = new Date(2026, 10, 29, 14, 15, 0); // 2026-11-29 14:15:00 local

test('buildReservationDays returns 7 days starting today with Chinese labels', () => {
  const days = buildReservationDays(FIXED_NOW, 7);
  assert.equal(days.length, 7);
  assert.equal(days[0].dateStr, '2026-11-29');
  assert.equal(days[0].label, '今天');
  assert.equal(days[0].isToday, true);
  assert.equal(days[1].dateStr, '2026-11-30');
  assert.equal(days[1].label, '明天');
  assert.equal(days[2].label, '后天');
  assert.equal(days[6].dateStr, '2026-12-05');
});

test('buildReservationSlots produces 30-min slots and disables past slots on today', () => {
  const todaySlots = buildReservationSlots('2026-11-29', FIXED_NOW);
  assert.ok(todaySlots.length >= 10);
  const s1400 = todaySlots.find((s) => s.slot === '14:00');
  const s1430 = todaySlots.find((s) => s.slot === '14:30');
  const s1830 = todaySlots.find((s) => s.slot === '18:30');
  assert.ok(s1400 && s1400.disabled === true, '14:00 must be disabled at 14:15');
  assert.ok(s1430 && s1430.disabled === false, '14:30 must be enabled at 14:15');
  assert.ok(s1830 && s1830.disabled === false, '18:30 must be enabled at 14:15');

  const tomorrowSlots = buildReservationSlots('2026-11-30', FIXED_NOW);
  assert.ok(tomorrowSlots.every((s) => s.disabled === false), 'All future day slots enabled');
});

test('isValidReservationDateTime enforces future, <=7 days, and 30-min granularity', () => {
  assert.equal(isValidReservationDateTime('2026-11-29 18:30:00', FIXED_NOW), true);
  assert.equal(isValidReservationDateTime('2026-12-06 14:00:00', FIXED_NOW), true);
  assert.equal(isValidReservationDateTime('2026-11-29 14:00:00', FIXED_NOW), false);
  assert.equal(isValidReservationDateTime('2026-11-29 18:15:00', FIXED_NOW), false);
  assert.equal(isValidReservationDateTime('2026-12-07 18:00:00', FIXED_NOW), false);
});

test('buildReservationOrderPayload returns clean reservation payload or disabled defaults', () => {
  const disabled = buildReservationOrderPayload({
    enabled: false,
    dateStr: '2026-11-29',
    slot: '18:30',
    contactName: '张先生',
    contactPhone: '13800138801',
  });
  assert.deepEqual(disabled, { is_reservation: 0 });

  const enabled = buildReservationOrderPayload({
    enabled: true,
    dateStr: '2026-11-29',
    slot: '18:30',
    contactName: ' 张先生 ',
    contactPhone: ' 13800138801 ',
  });
  assert.deepEqual(enabled, {
    is_reservation: 1,
    reservation_time: '2026-11-29 18:30:00',
    reservation_contact_name: '张先生',
    reservation_contact_phone: '13800138801',
  });
});
