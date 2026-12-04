import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/features/tables/data/table_repository.dart';
import 'package:pos_app/src/features/tables/domain/dining_table.dart';
import 'package:pos_app/src/features/tables/domain/payment_reminder.dart';
import 'package:pos_app/src/features/tables/presentation/fulfillment_order_detail_dialog.dart';

class _FakeTableRepository extends TableRepository {
  _FakeTableRepository({
    required this.detail,
    this.reminderStatus,
    this.sendResult,
  });

  final FulfillmentOrderDetail detail;
  PaymentReminderStatus? reminderStatus;
  PaymentReminderSendResult? sendResult;
  int sendCalls = 0;

  @override
  Future<TableOverview> loadTableOverview() async => const TableOverview(
    tables: [],
    takeoutOrders: [],
    pickupOrders: [],
  );

  @override
  Future<FulfillmentOrderDetail> loadFulfillmentOrderDetail(
    FulfillmentOrder order,
  ) async => detail;

  @override
  Future<void> updateFulfillmentStatus(
    FulfillmentOrder order,
    FulfillmentStatus status,
  ) async {}

  @override
  Future<void> createTable({
    required String number,
    int peopleCount = 4,
    String? areaCode,
    String? areaName,
  }) async {}

  @override
  Future<void> deleteTable(int id) async {}

  @override
  Future<PaymentReminderStatus?> loadPaymentReminderStatus(
    String orderNo,
  ) async => reminderStatus;

  @override
  Future<PaymentReminderSendResult> sendPaymentReminder(String orderNo) async {
    sendCalls++;
    return sendResult ??
        PaymentReminderSendResult(
          success: true,
          message: '已发送待支付提醒',
          status: reminderStatus,
        );
  }
}

void main() {
  test('PaymentReminderStatus.fromJson parses fields and derived flags', () {
    final status = PaymentReminderStatus.fromJson({
      'order_no': 'OD202612030001',
      'eligible': true,
      'is_unpaid': true,
      'has_openid': true,
      'is_test_order': false,
      'order_channel': '微信小程序',
      'table_number': '12',
      'masked_phone': '138****5521',
      'full_phone': '13800135521',
      'customer_name': '王**',
      'template_configured': true,
      'has_subscribe_quota': true,
      'sent_count': 1,
      'max_count': 3,
      'cooldown_seconds': 300,
      'cooldown_remaining_seconds': 180,
      'last_sent_at': '2026-12-03 14:30:00',
      'next_allowed_at': '2026-12-03 14:35',
      'last_operator': '小李',
      'can_send': false,
    });

    expect(status.orderNo, 'OD202612030001');
    expect(status.eligible, isTrue);
    expect(status.inCooldown, isTrue);
    expect(status.reachedMaxCount, isFalse);
    expect(status.hasPhone, isTrue);
    expect(status.maskedPhone, '138****5521');
    expect(status.fullPhone, '13800135521');
  });

  testWidgets('Pending payment miniprogram order shows contact card, phone toggle, and reminder button', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(1280, 900);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);

    final order = FulfillmentOrder(
      id: 101,
      type: FulfillmentType.pickup,
      status: FulfillmentStatus.pendingPayment,
      pickupCode: 'A027',
      orderNo: 'OD202612030027',
      amount: 86,
    );
    final repo = _FakeTableRepository(
      detail: FulfillmentOrderDetail(
        order: order,
        lines: const [
          FulfillmentOrderLine(
            name: '招牌牛肉面',
            quantity: 2,
            unitPrice: 28,
            totalPrice: 56,
          ),
        ],
      ),
      reminderStatus: const PaymentReminderStatus(
        orderNo: 'OD202612030027',
        eligible: true,
        isUnpaid: true,
        hasOpenid: true,
        orderChannel: '微信小程序',
        tableNumber: '12',
        maskedPhone: '138****5521',
        fullPhone: '13800135521',
        customerName: '王**',
        templateConfigured: true,
        hasSubscribeQuota: true,
        sentCount: 0,
        maxCount: 3,
        canSend: true,
      ),
    );

    await tester.pumpWidget(
      MaterialApp(
        theme: ThemeData.light(),
        home: Builder(
          builder: (context) => Scaffold(
            body: ElevatedButton(
              onPressed: () {
                showFulfillmentOrderDetail(
                  context: context,
                  repository: repo,
                  order: order,
                  canUpdate: true,
                  onCheckout: (_) async => false,
                );
              },
              child: const Text('open'),
            ),
          ),
        ),
      ),
    );

    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();

    expect(find.byKey(const Key('fulfillment-unpaid-contact-card')), findsOneWidget);
    expect(find.byKey(const Key('fulfillment-payment-reminder-button')), findsOneWidget);
    expect(find.text('138****5521'), findsOneWidget);

    await tester.tap(find.byKey(const Key('fulfillment-toggle-phone-button')));
    await tester.pumpAndSettle();
    expect(find.text('13800135521'), findsOneWidget);

    await tester.tap(find.byKey(const Key('fulfillment-payment-reminder-button')));
    await tester.pumpAndSettle();
    expect(find.text('向顾客发送待支付提醒？'), findsOneWidget);

    await tester.tap(find.text('发送提醒'));
    await tester.pumpAndSettle();
    expect(repo.sendCalls, 1);
  });
}
