import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/core/admin_api_client.dart';
import 'package:pos_app/src/features/auth/data/access_approval_repository.dart';
import 'package:pos_app/src/features/auth/domain/access_approval_models.dart';
import 'package:pos_app/src/features/cashier_bills/data/cashier_bill_repository.dart';
import 'package:pos_app/src/features/cashier_bills/data/real_cashier_bill_repository.dart';
import 'package:pos_app/src/features/cashier_bills/domain/cashier_bill.dart';
import 'package:pos_app/src/features/cashier_bills/domain/bill_void_models.dart';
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
      approvalNo: 'APP-TEST-90',
      approvalToken: 'fake-approval-token',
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
  }) async => const AccessApprovalPage();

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
  }) async => throw UnimplementedError();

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
  }) async => throw UnimplementedError();

  @override
  Future<CashierAccessEvaluation> evaluate({
    required int userId,
    int? shopId,
    required String permission,
    Map<String, Object?>? context,
  }) async => const CashierAccessEvaluation(
        allow: true,
        approvalRequired: false,
        outcome: AuthorizationOutcome.allow,
      );

}

class _TestBillRepository implements CashierBillRepository {
  _TestBillRepository(this.bills);

  final List<CashierBill> bills;
  bool uncheckoutCalled = false;
  String? lastOrderNo;
  String? lastReason;
  bool? lastOfflineRefundConfirmed;
  String? lastApprovalToken;

  @override
  Future<CashierBillResult> loadBills(CashierBillQuery query) async {
    return CashierBillResult(bills: bills, total: bills.length);
  }

  @override
  Future<CashierBillSummary> loadSummary() async {
    return const CashierBillSummary(
      todayRevenue: 100.0,
      orderCount: 1,
      avgOrderPrice: 100.0,
      totalDiscount: 0.0,
    );
  }

  @override
  Future<CashierBill> loadBillDetail(CashierBill bill) async => bill;

  @override
  Future<void> toggleTestMark({
    required int orderId,
    required bool targetIsTest,
    bool rollbackMemberAssets = true,
    String? remark,
  }) async {}

  @override
  Future<void> unCheckout({
    required String orderNo,
    required String reason,
    bool offlineRefundConfirmed = false,
    String? approvalToken,
  }) async {
    uncheckoutCalled = true;
    lastOrderNo = orderNo;
    lastReason = reason;
    lastOfflineRefundConfirmed = offlineRefundConfirmed;
    lastApprovalToken = approvalToken;
  }

  @override
  Future<void> printKitchen({
    required String orderNo,
    List<String> categoryIds = const [],
  }) async {}

  @override
  Future<void> printReceipt({
    required String orderNo,
    int? orderId,
    String scenario = 'checkout',
  }) async {}

  @override
  Future<PrintPreviewResult> fetchPrintPreview({
    String scenario = 'CHECKOUT',
    int? orderId,
    String? orderNo,
    String paperSize = '58mm',
  }) async {
    return PrintPreviewResult(
      scenario: scenario,
      scenarioName: '收银结账单',
      paperSize: paperSize,
      paperWidthMm: 58,
      paperWidthChars: 32,
      shopName: '测试烧烤店',
      totalTickets: 1,
      tickets: const [],
    );
  }

  @override
  Future<void> deleteBill(
    CashierBill bill, {
    String? account,
    String? password,
    String? approvalToken,
  }) async {}

  @override
  Future<void> verifyPassword({
    required String username,
    required String password,
  }) async {}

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
  }) async {
    return CashierInvoiceResult(
      orderNo: orderNo,
      invoiceStatus: 'PENDING_SCAN',
      invoiceQrUrl: 'https://invoice.example.com/$orderNo',
      invoiceAmount: invoiceAmount ?? 0.0,
    );
  }

  @override
  Future<CashierInvoiceDetails> loadInvoiceStatus(String orderNo) async {
    return CashierInvoiceDetails(
      orderNo: orderNo,
      hasInvoice: false,
      invoiceStatus: 'NONE',
      invoiceAmount: 0.0,
    );
  }

  @override
  Future<CashierAuditTimeline> loadAuditTimeline(String orderNo) async {
    return CashierAuditTimeline(orderNo: orderNo, events: const []);
  }

  @override
  Future<Map<String, dynamic>> syncWechatPayment(String orderNo) async {
    return const {'code': 0, 'msg': '微信对账成功'};
  }

  @override
  Future<BillVoidPreviewResult> previewVoidOrder({required String orderNo}) async =>
      BillVoidPreviewResult(orderNo: orderNo);

  @override
  Future<BillVoidSubmitResult> submitVoidOrder({
    required String orderNo,
    required String reason,
    String? stockAction,
    bool offlineRefundConfirmed = false,
    String? approvalToken,
  }) async =>
      BillVoidSubmitResult(voidNo: 'VOID-TEST', orderNo: orderNo, status: 'COMPLETED', message: '作废成功');

  @override
  Future<BillVoidDetailResult> getVoidDetail({required String voidNo}) async =>
      BillVoidDetailResult(voidNo: voidNo, orderNo: '', status: 'COMPLETED');
}

const _kAllPerms = {
  'cashier:operate',
  'order:operate',
  'order:operate:reopen',
  'order:view',
};

void main() {
  group('WI-090 CashierBill Channel Perception', () {
    test('pure online wechat payment correctly perceives channel states', () {
      final bill = CashierBill.fromJson({
        'id': 1,
        'order_no': 'ORD-ONLINE-1',
        'transac_status': 'success',
        'sett_amount': 128.0,
        'pay_amount_wechat': 128.0,
        'payment_method': '微信支付',
        'transaction_id': '42000021345678912345',
      });

      expect(bill.hasOfflineChannels, isFalse);
      expect(bill.offlineAmount, 0.0);
      expect(bill.onlineWechatAmount, 128.0);
      expect(bill.hasOnlineWechat, isTrue);
      expect(bill.hasMemberBalance, isFalse);
    });

    test('offline wechat qr payment correctly perceives offline channel', () {
      final bill = CashierBill.fromJson({
        'id': 2,
        'order_no': 'ORD-QR-1',
        'transac_status': 'success',
        'sett_amount': 96.0,
        'payment_method': '微信收款码',
        'pay_amount_wechat': 96.0,
        'transaction_id': '',
      });

      expect(bill.hasOfflineChannels, isTrue);
      expect(bill.offlineAmount, 96.0);
      expect(bill.onlineWechatAmount, 0.0);
      expect(bill.hasOnlineWechat, isFalse);
    });

    test('cash payment correctly perceives offline cash channel', () {
      final bill = CashierBill.fromJson({
        'id': 3,
        'order_no': 'ORD-CASH-1',
        'transac_status': 'success',
        'sett_amount': 65.0,
        'payment_method': '现金',
        'pay_amount_cash': 65.0,
      });

      expect(bill.hasOfflineChannels, isTrue);
      expect(bill.offlineAmount, 65.0);
      expect(bill.hasCashChannel, isTrue);
    });

    test('combination payment accurately splits channels and calculates amounts', () {
      final bill = CashierBill.fromJson({
        'id': 4,
        'order_no': 'ORD-COMBO-1',
        'transac_status': 'success',
        'sett_amount': 380.0,
        'payment_method': '组合支付',
        'payment_split': {
          'offline_wechat_qr': 200.0,
          'balance': 100.0,
          'cash': 80.0,
        },
      });

      expect(bill.hasOfflineChannels, isTrue);
      expect(bill.offlineAmount, 280.0); // 200 qr + 80 cash
      expect(bill.memberBalanceAmount, 100.0);
      expect(bill.hasMemberBalance, isTrue);
      expect(bill.onlineWechatAmount, 0.0);
    });
  });

  group('WI-090 RealCashierBillRepository unCheckout serialization', () {
    test('sends offlineRefundConfirmed true when confirmed', () async {
      final transport = FakeHttpTransport({
        'POST /cashier/order/unCheckout': jsonEncode({'code': 200, 'data': {}}),
      });
      final repo = RealCashierBillRepository(
        AdminApiClient(baseUrl: 'http://api.test', transport: transport),
      );

      await repo.unCheckout(
        orderNo: 'ORD-90-1',
        reason: '收款码退款后重开',
        offlineRefundConfirmed: true,
      );

      final req = transport.requests.single;
      expect(req.uri.path, '/cashier/order/unCheckout');
      final body = jsonDecode(req.body!) as Map<String, dynamic>;
      expect(body['order_no'], 'ORD-90-1');
      expect(body['reason'], '收款码退款后重开');
      expect(body['offlineRefundConfirmed'], isTrue);
    });

    test('omits offlineRefundConfirmed when false or not set', () async {
      final transport = FakeHttpTransport({
        'POST /cashier/order/unCheckout': jsonEncode({'code': 200, 'data': {}}),
      });
      final repo = RealCashierBillRepository(
        AdminApiClient(baseUrl: 'http://api.test', transport: transport),
      );

      await repo.unCheckout(
        orderNo: 'ORD-90-2',
        reason: '纯微信退款重开',
        offlineRefundConfirmed: false,
      );

      final req = transport.requests.single;
      final body = jsonDecode(req.body!) as Map<String, dynamic>;
      expect(body['order_no'], 'ORD-90-2');
      expect(body.containsKey('offlineRefundConfirmed'), isFalse);
    });
  });

  group('WI-090 CashierBillPage uncheckout interactive dialog', () {
    testWidgets('offline payment requires confirmation checkbox before submit', (tester) async {
      tester.view.physicalSize = const Size(1920, 1080);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);

      final bill = CashierBill.fromJson({
        'id': 10,
        'order_no': 'ORD-OFFLINE-TEST',
        'table_number': 'A-08',
        'transac_status': 'success',
        'sett_amount': 96.0,
        'payment_method': '微信收款码',
        'pay_amount_wechat': 96.0,
      });

      final repo = _TestBillRepository([bill]);

      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: CashierBillPage(
            repository: repo,
            approvalRepository: _FakeAccessApprovalRepository(),
            permissions: _kAllPerms,
            isSuperAdmin: true,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 进入详情
      await tester.tap(find.text('详情'));
      await tester.pumpAndSettle();

      // 点击反结账按钮
      await tester.tap(find.text('反结账'));
      await tester.pumpAndSettle();

      // 验证反结账弹窗渲染
      expect(find.text('反结账确认'), findsOneWidget);
      expect(find.textContaining('包含线下实收款项'), findsOneWidget);
      expect(find.textContaining('我已线下退还顾客款项并核对无误'), findsOneWidget);

      // 输入反结账原因
      final reasonField = find.byType(TextField).last;
      await tester.enterText(reasonField, '退款重开');
      await tester.pumpAndSettle();

      // 未勾选直接点击【确认反结账】
      await tester.tap(find.text('确认反结账'));
      await tester.pumpAndSettle();

      // 断言：由于未勾选强确认，仓储层未被调用，并提示错误
      expect(repo.uncheckoutCalled, isFalse);
      expect(find.textContaining('请先线下退还顾客款项'), findsOneWidget);

      // 勾选强确认复选框
      final checkbox = find.byType(Checkbox).first;
      await tester.tap(checkbox);
      await tester.pumpAndSettle();

      // 再次点击【确认反结账】
      await tester.tap(find.text('确认反结账'));
      await tester.pumpAndSettle();

      // 断言：成功调用仓储层且 offlineRefundConfirmed 为 true
      expect(repo.uncheckoutCalled, isTrue);
      expect(repo.lastOrderNo, 'ORD-OFFLINE-TEST');
      expect(repo.lastReason, '退款重开');
      expect(repo.lastOfflineRefundConfirmed, isTrue);
    });

    testWidgets('pure online wechat uncheckout shows auto-refund note without checkbox', (tester) async {
      tester.view.physicalSize = const Size(1920, 1080);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);

      final bill = CashierBill.fromJson({
        'id': 11,
        'order_no': 'ORD-ONLINE-TEST',
        'table_number': 'B-02',
        'transac_status': 'success',
        'sett_amount': 128.0,
        'payment_method': '微信支付',
        'pay_amount_wechat': 128.0,
        'transaction_id': '42000099998888',
      });

      final repo = _TestBillRepository([bill]);

      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: CashierBillPage(
            repository: repo,
            approvalRepository: _FakeAccessApprovalRepository(),
            permissions: _kAllPerms,
            isSuperAdmin: true,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 进入详情
      await tester.tap(find.text('详情'));
      await tester.pumpAndSettle();

      // 点击反结账按钮
      await tester.tap(find.text('反结账'));
      await tester.pumpAndSettle();

      // 验证弹窗渲染：展示自动退款提示，不包含线下警告复选框
      expect(find.text('反结账确认'), findsOneWidget);
      expect(find.textContaining('微信线上支付'), findsOneWidget);
      expect(find.textContaining('自动原路全额退还'), findsOneWidget);
      expect(find.textContaining('包含线下实收款项'), findsNothing);
      expect(find.byType(Checkbox), findsNothing);

      // 输入原因并提交
      final reasonField = find.byType(TextField).last;
      await tester.enterText(reasonField, '换桌重开');
      await tester.pumpAndSettle();

      await tester.tap(find.text('确认反结账'));
      await tester.pumpAndSettle();

      // 断言：成功调用仓储层且 offlineRefundConfirmed 为 false
      expect(repo.uncheckoutCalled, isTrue);
      expect(repo.lastOrderNo, 'ORD-ONLINE-TEST');
      expect(repo.lastReason, '换桌重开');
      expect(repo.lastOfflineRefundConfirmed, isFalse);
    });
  });
}
