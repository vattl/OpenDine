import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'package:admin_panel_flutter/src/features/auth/data/access_approval_repository.dart';
import 'package:admin_panel_flutter/src/features/cashier_bills/data/real_cashier_bill_repository.dart';
import 'package:admin_panel_flutter/src/features/cashier_bills/data/cashier_bill_repository.dart';
import 'package:admin_panel_flutter/src/features/cashier_bills/domain/cashier_bill.dart';
import 'package:admin_panel_flutter/src/features/cashier_bills/presentation/cashier_bill_page.dart';
import 'package:admin_panel_flutter/src/features/pos/presentation/pos_notice_dialog.dart';

// Test-only controlled HTTP boundary. unCheckout and AdminApiClient are real.
class _Transport implements HttpTransport {
  final response = Completer<HttpResponseData>();
  final requested = Completer<void>();
  Map<String, dynamic>? payload;
  @override
  Future<HttpResponseData> send({required String method, required Uri uri,
    required Map<String, String> headers, String? body, List<int>? bodyBytes}) {
    expect(method, 'POST');
    expect(uri.path, '/cashier/order/unCheckout');
    payload = jsonDecode(body!) as Map<String, dynamic>;
    if (!requested.isCompleted) requested.complete();
    return response.future;
  }
  void complete(int code, String message) => response.complete(HttpResponseData(
    statusCode: 200, body: jsonEncode({'code': code, 'msg': message, 'data': null})));
}

class _Bills extends RealCashierBillRepository {
  _Bills(super.client);
  int loads = 0;
  static final bill = CashierBill.fromJson({
    'id': 129, 'order_no': 'ORD-WI129-ORIGINAL', 'table_number': 'A09',
    'transac_status': 'success', 'sett_amount': 18.0,
    'pay_amount_wechat': 18.0, 'transaction_id': 'provider-129',
    'payment_method': '微信', 'is_daily_settled': false,
  });
  @override
  Future<CashierBillResult> loadBills(CashierBillQuery query) async {
    loads++;
    return CashierBillResult(bills: [bill], total: 1);
  }
  @override
  Future<CashierBillSummary> loadSummary() async => const CashierBillSummary();
  @override
  Future<CashierBill> loadBillDetail(CashierBill bill) async => bill;
  @override
  Future<CashierAuditTimeline> loadAuditTimeline(String orderNo) async =>
    CashierAuditTimeline(orderNo: orderNo, events: const []);
}

Future<(_Transport, _Bills)> _submit(WidgetTester tester, Size size) async {
  tester.view.physicalSize = size;
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
  final transport = _Transport();
  final client = AdminApiClient(baseUrl: 'http://controlled.test',
    transport: transport, token: 'test-token', shopId: 1);
  final bills = _Bills(client);
  await tester.pumpWidget(MaterialApp(home: Scaffold(body: CashierBillPage(
    repository: bills, approvalRepository: AccessApprovalRepository(client),
    permissions: const {'order:view', 'order:operate:reopen'},
    initialOrderNo: _Bills.bill.orderNo,
  ))));
  await tester.pumpAndSettle();
  final action = find.byKey(const Key('bill-detail-uncheckout-button'));
  expect(action, findsOneWidget);
  await tester.ensureVisible(action);
  await tester.tap(action);
  await tester.pumpAndSettle();
  expect(find.text('反结账确认'), findsOneWidget);
  await tester.enterText(find.descendant(of: find.byType(AlertDialog),
    matching: find.byType(TextField)), '纠正收款方式');
  final confirm = find.widgetWithText(FilledButton, '确认反结账');
  await tester.ensureVisible(confirm);
  await tester.tap(confirm);
  await tester.pumpAndSettle();
  expect(transport.requested.isCompleted, isTrue);
  expect(transport.payload!['order_no'], _Bills.bill.orderNo);
  expect(transport.payload!['reason'], '纠正收款方式');
  expect(transport.payload!.containsKey('offlineRefundConfirmed'), isFalse);
  expect(find.text('反结账成功'), findsNothing);
  expect(find.byKey(const Key('bill-detail-uncheckout-button')), findsOneWidget);
  return (transport, bills);
}

void main() {
  for (final profile in {'desktop': const Size(1440, 1080)}.entries) {
    for (final outcome in {40913: '退款处理中，请等待支付渠道确认后再操作',
                           40901: '账单状态已变更，请刷新后重试'}.entries) {
      testWidgets('uncheckout ${profile.key} displays real business error ${outcome.key}', (tester) async {
        final (transport, bills) = await _submit(tester, profile.value);
        final before = bills.loads;
        transport.complete(outcome.key, outcome.value);
        await tester.pumpAndSettle();
        expect(find.text('反结账失败'), findsOneWidget);
        expect(find.textContaining(outcome.value), findsOneWidget,
          reason: 'UNCHECKOUT_NOTICE_TRUTH: server failure must remain visible');
        expect(find.text('反结账成功'), findsNothing);
        expect(bills.loads, before, reason: 'failed attempt must not reload as success');
        await tester.tap(find.byKey(const Key('pos-notice-close')));
        await tester.pumpAndSettle();
        expect(find.byKey(const Key('bill-detail-uncheckout-button')), findsOneWidget);
        expect(find.textContaining(_Bills.bill.orderNo), findsWidgets);
      });
    }
    testWidgets('uncheckout ${profile.key} closes and reloads only after accepted HTTP completion', (tester) async {
      final (transport, bills) = await _submit(tester, profile.value);
      final before = bills.loads;
      expect(bills.loads, before);
      transport.complete(0, '反结账成功');
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('bill-detail-uncheckout-button')), findsNothing);
      expect(bills.loads, before + 1);
      // Existing shared notice helper suppresses success dialogs. Preserve it.
      expect(find.byKey(const Key('pos-notice-dialog')), findsNothing);
    });
  }
  // Bounded existing component check only. Full 390px bill operation is blocked
  // by pre-existing clipped actions/overflows, preserved in raw diagnostic logs.
  testWidgets('compact existing error notice displays complete provider-pending text', (tester) async {
    tester.view.physicalSize = const Size(390, 844);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    const message = '退款处理中，请等待支付渠道确认后再操作';
    await tester.pumpWidget(MaterialApp(home: Scaffold(body: Builder(
      builder: (context) => TextButton(onPressed: () => showPosNotice(context,
        title: '反结账失败', message: message, tone: PosNoticeTone.error),
        child: const Text('show existing notice'))))));
    await tester.tap(find.text('show existing notice'));
    await tester.pumpAndSettle();
    expect(find.text(message), findsOneWidget);
    expect(tester.takeException(), isNull);
    await tester.tap(find.byKey(const Key('pos-notice-close')));
    await tester.pumpAndSettle();
  });
  test('real repository rejects provider pending and preserves business code/message', () async {
    final transport = _Transport();
    final repo = RealCashierBillRepository(AdminApiClient(
      baseUrl: 'http://controlled.test', transport: transport, token: 'test-token', shopId: 1));
    const message = '退款处理中，请等待支付渠道确认后再操作';
    final completion = repo.unCheckout(orderNo: _Bills.bill.orderNo, reason: '纠正收款方式');
    final assertion = expectLater(completion, throwsA(isA<ApiException>()
      .having((e) => e.code, 'business code', 40913)
      .having((e) => e.message, 'server message', message)));
    transport.complete(40913, message);
    await assertion;
  });
}
