import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/tables/domain/takeout_delivery.dart';

void main() {
  for (final state in ['REQUESTED', 'UNKNOWN']) {
    test('$state overrides stale terminal dispatch and keeps recovery active', () {
      final snapshot = TakeoutDeliverySnapshot.fromJson({
        'delivery': {
          'dispatch_status': 'cancelled',
          'zsq_dispatch_status': 'cancelled',
          'zsq_open_order_id': 101,
          'cancellation': {
            'operationId': 'cancel-101',
            'cancellationState': state,
            'canRedispatch': false,
          },
        },
        'tracking': {'effectiveState': {'phase': 'CANCELLED'}},
      });
      expect(snapshot.canRedispatch, isFalse);
      expect(snapshot.canCancel, isFalse);
      expect(snapshot.canRetryDispatch, isFalse);
      expect(snapshot.isCompleted, isFalse);
      expect(snapshot.isActive, isTrue);
      expect(snapshot.trackingRefreshInterval, isNotNull);
      expect(snapshot.receivingStatusLabel,
          state == 'UNKNOWN' ? '取消结果待确认' : '取消申请已提交');
    });
  }
  test('confirmed cancellation still respects a denied redispatch capability', () {
    final snapshot = TakeoutDeliverySnapshot.fromJson({
      'delivery': {
        'dispatch_status': 'cancelled',
        'zsq_dispatch_status': 'cancelled',
        'cancellation': {
          'operationId': 'cancel-101',
          'cancellationState': 'CONFIRMED',
          'canRedispatch': false,
        },
      },
    });
    expect(snapshot.canRedispatch, isFalse);
  });
  test('pending operations without a courier id remain queryable', () {
    final snapshot = TakeoutDeliverySnapshot.fromJson({'delivery': {
      'cancellation': {'cancellationState': 'REQUESTED', 'canRedispatch': false},
    }});
    expect(snapshot.canRedispatch, isFalse);
    expect(snapshot.trackingRefreshInterval, const Duration(seconds: 60));
  });
  test('confirmed operation stops active polling and preserves independent order facts', () {
    final snapshot = TakeoutDeliverySnapshot.fromJson({
      'order': {'order_receiving': 'rec_order', 'transac_status': 'success', 'refund_amount': 0},
      'delivery': {'cancellation': {'cancellationState': 'CONFIRMED', 'canRedispatch': true}},
      'tracking': {'effectiveState': {'phase': 'TO_USER'}},
    });
    expect(snapshot.canRedispatch, isTrue);
    expect(snapshot.isActive, isFalse);
    expect(snapshot.trackingRefreshInterval, isNull);
    expect(snapshot.orderFacts!.paymentLabel, '已支付');
    expect(snapshot.orderFacts!.refundLabel, '累计成功退款 ¥0.00');
    expect(snapshot.delivery.cancellation!.feeLabel, '待平台确认');
  });

}
