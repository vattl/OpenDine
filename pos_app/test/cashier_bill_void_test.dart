import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/core/admin_api_client.dart';
import 'package:pos_app/src/features/auth/data/access_approval_repository.dart';
import 'package:pos_app/src/features/auth/domain/access_approval_models.dart';
import 'package:pos_app/src/features/cashier_bills/data/cashier_bill_repository.dart';
import 'package:pos_app/src/features/cashier_bills/data/real_cashier_bill_repository.dart';
import 'package:pos_app/src/features/cashier_bills/domain/bill_void_models.dart';
import 'package:pos_app/src/features/cashier_bills/domain/cashier_bill.dart';
import 'package:pos_app/src/features/cashier_bills/presentation/cashier_bill_page.dart';
import 'package:pos_app/src/features/cashier_settings/domain/cashier_settings.dart';
import 'package:pos_app/src/features/cashier_settings/domain/receipt_preview_models.dart';

import 'fake_http_transport.dart';

class _FakeAccessApprovalRepository implements AccessApprovalRepository {
  _FakeAccessApprovalRepository()
      : client = AdminApiClient(
          baseUrl: 'http://fake',
          transport: FakeHttpTransport(const {}),
          token: 'fake-token',
        );

  @override
  final AdminApiClient client;

  @override
  Future<CashierApprovalGrant> authorize({
    required String permission,
    String? bizType,
    String? bizId,
    double? amount,
    String? reason,
    required String authorizerAccount,
    required String credential,
    String authMethod = 'PASSWORD',
    String? requestId,
    String? terminalId,
  }) async {
    return CashierApprovalGrant(
      approvalNo: 'APP-VOID-01',
      approvalToken: 'fake-void-approval-token',
      permission: permission,
      operatorId: 1,
      authorizerId: 9,
      authorizerName: authorizerAccount,
      shopId: 1,
      expireSeconds: 120,
    );
  }

  @override
  Future<AccessApprovalPage> listApprovals({
    int page = 1,
    int pageSize = 20,
    String? status,
    String? bizType,
    int? shopId,
  }) async =>
      const AccessApprovalPage();

  @override
  Future<AccessApprovalRecord?> loadApprovalDetail(int id) async => null;

  @override
  Future<List<RecentAuthor>> loadRecentAuthors({int limit = 10}) async => const [];

  @override
  Future<CashierQrApprovalRequest> createQrApproval({
    required String permission,
    String? bizType,
    String? bizId,
    double? amount,
    String? reason,
    String? requestId,
    String? terminalId,
  }) async =>
      throw UnimplementedError();

  @override
  Future<CashierQrApprovalStatus> pollQrApprovalStatus(String approvalCode) async =>
      throw UnimplementedError();

  @override
  Future<CashierQrApprovalDetails> loadQrApprovalDetails(String approvalCode) async =>
      throw UnimplementedError();

  @override
  Future<CashierQrApprovalConfirmResult> confirmQrApproval({
    required String approvalCode,
    required String action,
    String? rejectReason,
  }) async =>
      throw UnimplementedError();

  @override
  Future<CashierAccessEvaluation> evaluate({
    required int userId,
    int? shopId,
    required String permission,
    Map<String, Object?>? context,
  }) async =>
      const CashierAccessEvaluation(
        allow: true,
        approvalRequired: false,
        outcome: AuthorizationOutcome.allow,
      );
}

class _TestBillVoidRepository implements CashierBillRepository {
  _TestBillVoidRepository({
    required this.bill,
    required this.preview,
    required this.submitStatus,
  });

  final CashierBill bill;
  final BillVoidPreviewResult preview;
  final String submitStatus;
  bool submitVoidCalled = false;
  String? submittedReason;
  String? submittedStockAction;
  bool? submittedOfflineConfirmed;
  String? submittedApprovalToken;

  @override
  Future<CashierBillResult> loadBills(CashierBillQuery query) async {
    return CashierBillResult(bills: [bill], total: 1);
  }

  @override
  Future<CashierBillSummary> loadSummary() async => const CashierBillSummary();

  @override
  Future<CashierBill> loadBillDetail(CashierBill b) async => b;

  @override
  Future<BillVoidPreviewResult> previewVoidOrder({required String orderNo}) async {
    return preview;
  }

  @override
  Future<BillVoidSubmitResult> submitVoidOrder({
    required String orderNo,
    required String reason,
    String? stockAction,
    bool offlineRefundConfirmed = false,
    String? approvalToken,
  }) async {
    submitVoidCalled = true;
    submittedReason = reason;
    submittedStockAction = stockAction;
    submittedOfflineConfirmed = offlineRefundConfirmed;
    submittedApprovalToken = approvalToken;
    return BillVoidSubmitResult(
      voidNo: 'VOID-20261105-0001',
      orderNo: orderNo,
      status: submitStatus,
      message: '',
      totalRefundAmount: preview.remainingRefundAmount,
      completedSteps: const ['STEP_DRAWER_REFUND'],
    );
  }

  @override
  Future<BillVoidDetailResult> getVoidDetail({required String voidNo}) async {
    return BillVoidDetailResult(
      voidNo: voidNo,
      orderNo: bill.orderNo,
      status: 'COMPLETED',
      originalAmount: preview.originalPaidAmount,
      refundAmount: preview.remainingRefundAmount,
    );
  }

  @override
  Future<void> unCheckout({
    required String orderNo,
    required String reason,
    bool offlineRefundConfirmed = false,
    String? approvalToken,
  }) async {}

  @override
  Future<void> printKitchen({required String orderNo, List<String> categoryIds = const []}) async {}

  @override
  Future<void> printReceipt({required String orderNo, int? orderId, String scenario = 'checkout'}) async {}

  @override
  Future<PrintPreviewResult> fetchPrintPreview({
    String scenario = 'CHECKOUT',
    int? orderId,
    String? orderNo,
    String paperSize = '58mm',
  }) async =>
      PrintPreviewResult(
        scenario: scenario,
        scenarioName: '收银结账单',
        paperSize: paperSize,
        paperWidthMm: 58,
        paperWidthChars: 32,
        shopName: '测试烧烤店',
        totalTickets: 1,
        tickets: const [],
      );

  @override
  Future<void> deleteBill(
    CashierBill bill, {
    String? account,
    String? password,
    String? approvalToken,
  }) async {}

  @override
  Future<void> toggleTestMark({
    required int orderId,
    required bool targetIsTest,
    bool rollbackMemberAssets = true,
    String? remark,
  }) async => throw UnimplementedError();

  @override
  Future<void> verifyPassword({required String username, required String password}) async {}

  @override
  Future<void> refundOrder({
    required String orderNo,
    String? transactionId,
    double? refundAmount,
    String? reason,
    String? account,
    String? password,
    String? approvalToken,
  }) async {}

  @override
  Future<void> manualRefund({
    required String orderNo,
    double? refundAmount,
    String? reason,
    String? account,
    String? password,
    String? approvalToken,
  }) async {}

  @override
  Future<CashierInvoiceResult> createInvoiceQrcode({
    required String orderNo,
    String? tableNumber,
    double? invoiceAmount,
    double? taxRate,
  }) async =>
      CashierInvoiceResult(
        orderNo: orderNo,
        invoiceStatus: 'SUCCESS',
        invoiceQrUrl: 'http://test',
        invoiceAmount: invoiceAmount ?? 0.0,
      );

  @override
  Future<CashierInvoiceDetails> loadInvoiceStatus(String orderNo) async =>
      CashierInvoiceDetails(
        orderNo: orderNo,
        hasInvoice: false,
        invoiceStatus: 'NONE',
        invoiceAmount: 0.0,
      );

  @override
  Future<CashierAuditTimeline> loadAuditTimeline(String orderNo) async =>
      CashierAuditTimeline(orderNo: orderNo, events: const []);

  @override
  Future<Map<String, dynamic>> syncWechatPayment(String orderNo) async =>
      const {'code': 0, 'msg': '微信对账成功'};
}

void main() {
  test('repository only recovers manual-review receipts for the requested order',
      () async {
    final transport = FakeHttpTransport({
      'POST /cashier/orders/ORD-MANUAL/void':
          '{"code":500,"msg":"需人工核查","data":{"status":"MANUAL_INTERVENTION",'
          '"orderNo":"ORD-MANUAL","voidNo":"VOID-123"}}',
      'POST /cashier/orders/ORD-OTHER/void':
          '{"code":500,"msg":"需人工核查","data":{"status":"MANUAL_INTERVENTION",'
          '"orderNo":"ORD-MANUAL","voidNo":"VOID-123"}}',
    });
    final repository = RealCashierBillRepository(AdminApiClient(
      baseUrl: 'http://fake',
      token: 'fake-token',
      shopId: 1,
      transport: transport,
    ));
    final receipt = await repository.submitVoidOrder(
      orderNo: 'ORD-MANUAL',
      reason: '需要核查',
      offlineRefundConfirmed: true,
    );
    expect(receipt.isManualIntervention, isTrue);
    expect(receipt.voidNo, 'VOID-123');
    expect(transport.requests.single.body, contains('"offlineRefundConfirmed":true'));
    await expectLater(
      repository.submitVoidOrder(orderNo: 'ORD-OTHER', reason: '需要核查'),
      throwsA(isA<ApiException>()),
    );
  });

  const notices = {
    'COMPLETED': '退单成功',
    'PROCESSING': '退单处理中',
    'MANUAL_INTERVENTION': '退单需人工处理',
    'UNKNOWN': '退单状态待确认',
  };
  for (final scenario in notices.entries) {
    _testVoidNotice(scenario.key, scenario.value);
  }
}

void _testVoidNotice(String status, String expectedTitle) {
  testWidgets('收银账单作废状态 $status', (tester) async {
    tester.view.physicalSize = const Size(1920, 1080);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() => tester.view.resetPhysicalSize());
    addTearDown(() => tester.view.resetDevicePixelRatio());

    final testBill = CashierBill.fromJson({
      'id': 88,
      'order_no': 'ORD-20261105-0088',
      'table_number': 'A08',
      'transac_status': 'success',
      'sett_amount': 118.0,
      'refund_amount': 20.0,
      'payment_method': '现金',
      'is_daily_settled': true,
      'pay_amount_cash': 50.0,
      'pay_amount_wechat': 68.0,
      'transaction_id': '42000000000',
    });

    final testPreview = BillVoidPreviewResult(
      orderNo: 'ORD-20261105-0088',
      orderId: 88,
      shopId: 1,
      tableNumber: 'A08',
      originalPaidAmount: 118.0,
      alreadyRefundedAmount: 20.0,
      remainingRefundAmount: 98.0,
      canVoid: true,
      isDailyClosed: true,
      statDate: '2026-11-04',
      requireOfflineConfirm: true,
      channelRefunds: const [
        BillVoidChannelPreview(
          channel: 'WECHAT',
          channelName: '微信支付',
          originalPaidAmount: 68.0,
          alreadyRefundedAmount: 0.0,
          remainingRefundAmount: 68.0,
          isOnline: true,
        ),
        BillVoidChannelPreview(
          channel: 'CASH',
          channelName: '现金',
          originalPaidAmount: 50.0,
          alreadyRefundedAmount: 20.0,
          remainingRefundAmount: 30.0,
          isOnline: false,
        ),
      ],
    );

    final repo = _TestBillVoidRepository(
      bill: testBill,
      preview: testPreview,
      submitStatus: status,
    );
    final approvalRepo = _FakeAccessApprovalRepository();

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: CashierBillPage(
            repository: repo,
            approvalRepository: approvalRepo,
            isSuperAdmin: true,
            permissions: const {'order:operate', 'cashier:operate'},
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    // 点击该账单卡片展开详情
    final billCard = find.text('ORD-20261105-0088');
    expect(billCard, findsOneWidget);
    await tester.tap(billCard);
    await tester.pumpAndSettle();

    // 验证顶栏出现【全单退单】按钮并点击（普通收银员亦可触发，提交时走审批）
    final voidBtn = find.byKey(const Key('bill-detail-void-button'));
    expect(voidBtn, findsOneWidget);
    await tester.tap(voidBtn);
    await tester.pumpAndSettle();

    // 验证弹窗渲染了本次应退金额 ¥98.00 及渠道拆解
    final voidDialog = find.byKey(const Key('full-order-void-dialog'));
    expect(find.text('全单退单确认'), findsOneWidget);
    expect(voidDialog, findsOneWidget);
    expect(find.descendant(of: voidDialog, matching: find.text('¥98.00')), findsOneWidget);
    expect(find.descendant(of: voidDialog, matching: find.textContaining('原实收 ¥118.00')), findsOneWidget);
    expect(find.descendant(of: voidDialog, matching: find.textContaining('微信支付')), findsOneWidget);
    expect(find.descendant(of: voidDialog, matching: find.textContaining('现金')), findsWidgets);

    // 验证日结封账警告
    expect(find.textContaining('原账单所属营业日'), findsOneWidget);

    // 验证确认按钮在未勾选线下退款且未填原因时处于禁用态
    final confirmBtn = find.byKey(const Key('full-order-void-submit-button'));
    expect(confirmBtn, findsOneWidget);
    final elevatedBtn = tester.widget<ElevatedButton>(confirmBtn);
    expect(elevatedBtn.onPressed, isNull);

    // 勾选【我已线下全额退还顾客现金】复选框
    final checkbox = find.byKey(const Key('full-order-void-offline-checkbox'));
    expect(checkbox, findsOneWidget);
    await tester.tap(checkbox);
    await tester.pumpAndSettle();

    // 输入退单原因
    final reasonField = find.byKey(const Key('full-order-void-reason-input'));
    await tester.enterText(reasonField, '顾客突发急事离店退餐');
    await tester.pumpAndSettle();

    // 此时确认按钮已激活
    final activatedBtn = tester.widget<ElevatedButton>(confirmBtn);
    expect(activatedBtn.onPressed, isNotNull);

    // 点击确认全单退单
    await tester.tap(confirmBtn);
    await tester.pumpAndSettle();

    // 验证触发审批弹窗，输入授权并确认
    if (find.text('全单退单审批').evaluate().isNotEmpty) {
      final pwdField = find.byType(TextField).last;
      await tester.enterText(pwdField, '123456');
      await tester.pumpAndSettle();
      final authConfirmBtn = find.widgetWithText(ElevatedButton, '确定');
      if (authConfirmBtn.evaluate().isNotEmpty) {
        await tester.tap(authConfirmBtn);
        await tester.pumpAndSettle();
      }
    }

    // 验证仓储层提交退单被正确调用，且传递了订单号、原因、库存策略与线下退款确认
    expect(repo.submitVoidCalled, isTrue);
    expect(repo.submittedReason, equals('顾客突发急事离店退餐'));
    expect(repo.submittedStockAction, equals('NO_RESTORE'));
    expect(repo.submittedOfflineConfirmed, isTrue);
    if (status == 'COMPLETED') {
      expect(find.byKey(const Key('pos-notice-dialog')), findsNothing);
    } else {
      expect(find.text(expectedTitle), findsOneWidget);
      expect(find.textContaining('VOID-20261105-0001'), findsOneWidget);
      expect(find.text('退单成功'), findsNothing);
    }
  });
}
