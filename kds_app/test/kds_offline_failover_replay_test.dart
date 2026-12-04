import 'package:flutter_test/flutter_test.dart';
import 'package:kds_app/core/lan_v2/kds_v2_controller.dart';
import 'package:kds_app/core/lan_v2/kds_v2_models.dart';

class _NoopTransport implements KdsV2Transport {
  @override
  Future<KdsV2Bootstrap> bootstrap() => throw UnimplementedError();

  @override
  Future<Map<String, dynamic>> businessDayOrders({int? afterId, int limit = 200}) =>
      throw UnimplementedError();

  @override
  Future<KdsV2Changes> changes(int afterSeq) => throw UnimplementedError();

  @override
  Future<KdsV2CommandResult> command(KdsV2Command command) =>
      throw UnimplementedError();

  @override
  Future<void> updateConfig(Map<String, dynamic> config) =>
      throw UnimplementedError();
}

void main() {
  test('KdsV2CommandTarget serializes and deserializes client_line_uuid', () {
    const target = KdsV2CommandTarget(
      detailId: 910012345,
      fromQueue: 'pending_cook',
      clientLineUuid: 'off-line-test-1-0',
    );
    final json = target.toJson();
    expect(json['client_line_uuid'], 'off-line-test-1-0');

    final roundTripped = KdsV2CommandTarget.fromJson(json);
    expect(roundTripped.detailId, 910012345);
    expect(roundTripped.fromQueue, 'pending_cook');
    expect(roundTripped.clientLineUuid, 'off-line-test-1-0');
  });

  test('KdsV2Controller.applyDegradedPatches merges offline lines without changing eventSeq', () {
    final controller = KdsV2Controller(_NoopTransport());
    controller.state = controller.state.copyWith(eventSeq: 42);

    final patch = KdsV2Patch.fromJson({
      'detail_id': 910012345,
      'order_id': 900012345,
      'dish_id': 17,
      'dish_name': '油边王',
      'line_quantity': 1,
      'refunded_quantity': 0,
      'prep_remaining': 0,
      'cook_remaining': 1,
      'ready_remaining': 1,
      'local_revision': 1,
      'order_revision': 1,
      'fulfillment_bucket': 'dine_in',
      'table_number': '20',
      'order_no': 'OFF-10001',
      'specification': '{"辣度":"不辣"}',
      'unit': '串',
      'remark': '',
      'created_at_ms': 1796232000000,
      'held': false,
      'rushed': false,
      'lacked': false,
      'removed': false,
      'degraded_mode': true,
      'client_line_uuid': 'off-line-test-1-0',
    });

    controller.applyDegradedPatches([patch]);

    expect(controller.state.eventSeq, 42);
    expect(controller.state.lines, hasLength(1));
    expect(controller.state.lines.first.detailId, 910012345);
    expect(controller.state.lines.first.raw['degraded_mode'], isTrue);
    expect(controller.state.lines.first.raw['client_line_uuid'], 'off-line-test-1-0');
  });
}
