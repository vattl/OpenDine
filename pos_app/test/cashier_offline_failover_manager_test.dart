import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/features/kds_local/runtime/cashier_offline_failover_manager.dart';

void main() {
  test('toKdsV2Lines produces explicit degraded_mode lines with client_line_uuid', () {
    final offlineOrder = {
      'shop_id': 1,
      'local_order_id': 900012345,
      'client_order_uuid': 'off-ord-test-1',
      'order_no': 'OFF-12345-1',
      'table_number': '20',
      'dining_type': '堂食',
      'diners': 2,
      'remark': '少辣',
      'created_at_ms': 1796232000000,
      'sync_status': 'PENDING',
      'lines': [
        {
          'client_line_uuid': 'off-line-test-1-0',
          'local_detail_id': 910012345,
          'dish_id': 17,
          'dish_name': '油边王',
          'quantity': 2,
          'unit': '串',
          'total_price': 30.0,
          'selected_spicy': '{"辣度":"不辣"}',
        },
      ],
    };

    final lines = CashierOfflineFailoverManager.toKdsV2Lines(offlineOrder);
    expect(lines, hasLength(1));
    final line = lines.first;
    expect(line['degraded_mode'], isTrue);
    expect(line['client_order_uuid'], 'off-ord-test-1');
    expect(line['client_line_uuid'], 'off-line-test-1-0');
    expect(line['order_id'], 900012345);
    expect(line['detail_id'], 910012345);
    expect(line['dish_id'], 17);
    expect(line['dish_name'], '油边王');
    expect(line['table_number'], '20');
    expect(line['workflow_queue'], 'pending_cook');
    expect(line['cook_remaining'], 2);
  });

  test('isCloudUnreachableError identifies transport and 502-504 errors only', () {
    expect(
      CashierOfflineFailoverManager.isCloudUnreachableError(
        Exception('SocketException: Connection refused'),
      ),
      isTrue,
    );
    expect(
      CashierOfflineFailoverManager.isCloudUnreachableError(
        Exception('HTTP 503 Service Unavailable'),
      ),
      isTrue,
    );
    expect(
      CashierOfflineFailoverManager.isCloudUnreachableError(
        Exception('HTTP 400 Bad Request: 菜品已售罄'),
      ),
      isFalse,
    );
  });
}
