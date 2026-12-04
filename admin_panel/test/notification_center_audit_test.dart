import 'package:admin_panel_flutter/src/features/realtime/domain/unified_cashier_notification.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('silent invalidate frames are flagged as silent and excluded from inbox', () {
    final kdsPulse = UnifiedCashierNotification.fromJson({
      'message_id': 'ntf_kds_1',
      'seq_id': 10,
      'business_type': 'KDS',
      'event_type': 'KDS_DELIVERY_AVAILABLE',
      'priority': 'P2',
      'require_ack': false,
      'display_strategy': {'ui_type': 'SILENT_INVALIDATE'},
      'payload': {'shop_id': 1},
    });
    expect(kdsPulse.isSilentSync, isTrue);

    final shopPulse = UnifiedCashierNotification.fromJson({
      'message_id': 'ntf_shop_1',
      'seq_id': 11,
      'business_type': 'SYSTEM',
      'event_type': 'SHOP_BUSINESS_CHANGED',
      'priority': 'P2',
      'require_ack': false,
      'display_strategy': {'ui_type': 'SILENT_INVALIDATE'},
      'payload': {'shop_id': 1},
    });
    expect(shopPulse.isSilentSync, isTrue);
  });

  test('actionable store alerts parse priority, timestamp, and Chinese text cleanly', () {
    final timeoutAlert = UnifiedCashierNotification.fromJson({
      'message_id': 'ntf_timeout_1001_stage1',
      'seq_id': 42,
      'business_type': 'ORDER',
      'event_type': 'ORDER_PREP_TIMEOUT',
      'priority': 'P0',
      'require_ack': true,
      'read_status': 0,
      'timestamp': DateTime(2026, 12, 4, 12, 30).millisecondsSinceEpoch,
      'display_strategy': {'ui_type': 'PERSISTENT_ALERT_BANNER'},
      'payload': {
        'table_number': 'A06',
        'elapsed_minutes': 22,
        'timeout_threshold_minutes': 15,
      },
    });
    expect(timeoutAlert.isSilentSync, isFalse);
    expect(timeoutAlert.isRead, isFalse);
    expect(timeoutAlert.title, '桌号 A06 出餐超时告警');
    expect(timeoutAlert.summary, contains('22 分钟'));
    expect(timeoutAlert.formattedTime, contains('12:30'));
  });
}
