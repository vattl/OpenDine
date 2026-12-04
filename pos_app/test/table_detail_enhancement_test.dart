import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/features/cashier_member/data/cashier_member_repository.dart';
import 'package:pos_app/src/features/cashier_member/domain/cashier_member.dart';
import 'package:pos_app/src/features/pos/domain/pos_models.dart';
import 'package:pos_app/src/features/pos/presentation/occupied_table_view.dart';
import 'package:pos_app/src/features/pos/presentation/pos_bind_member_dialog.dart';
import 'package:pos_app/src/features/tables/domain/dining_table.dart';

class _MockCashierMemberRepository implements CashierMemberRepository {
  int? boundOrderId;
  String? boundPhone;

  @override
  Future<void> bindOrder({required int orderId, required String phone}) async {
    boundOrderId = orderId;
    boundPhone = phone;
  }

  @override
  Future<CashierMemberProfile> loadProfile(String phone) async {
    return CashierMemberProfile(
      member: CashierMember(
        id: 1,
        name: '张三测试',
        phone: phone,
        points: 888,
        balance: 666.0,
      ),
      orderCount: 5,
      totalAmount: 1200.0,
      avgOrderValue: 240.0,
      tags: const [],
    );
  }

  @override
  Future<List<MemberConsumptionRecord>> loadConsumption(String phone) async =>
      const [];

  @override
  Future<MemberConsumptionDetail> loadConsumptionDetail(
    MemberConsumptionRecord record,
  ) async =>
      MemberConsumptionDetail(record: record, lines: const []);

  @override
  Future<List<MemberRechargeRecord>> loadRecharges(String phone) async =>
      const [];

  @override
  Future<MemberRechargeResult> recharge({
    required String phone,
    required double amount,
    required double giftAmount,
    String paymentMethod = 'CASH',
    String? idempotencyKey,
    String? remark,
    String? approvalToken,
  }) async =>
      throw UnimplementedError();

  @override
  Future<PagedCashierMembers> loadMembers({
    required int page,
    int pageSize = 20,
    String query = '',
    String phone = '',
  }) async =>
      throw UnimplementedError();

  @override
  Future<CashierMemberStats> loadStats() async => throw UnimplementedError();

  @override
  Future<PagedRechargeLogs> loadRechargeLogs({
    int page = 1,
    int pageSize = 20,
    String phone = '',
    String startTime = '',
    String endTime = '',
  }) async =>
      throw UnimplementedError();

  @override
  Future<List<CashierCoupon>> loadCoupons() async => const [];

  @override
  Future<int> batchSendCoupon({required int couponId}) async => 0;

  @override
  Future<void> grantCouponToMember({
    required int couponId,
    required String phone,
    String? openid,
  }) async {}

  @override
  Future<List<CashierUserCoupon>> loadMemberCoupons({
    required String openid,
  }) async =>
      const [];

  @override
  Future<List<CashierPersonaTag>> loadPersonaTags({
    String? phone,
    int? memberId,
  }) async =>
      const [];

  @override
  Future<List<DuplicateMemberGroup>> loadDuplicates() async => const [];

  @override
  Future<MemberMergeResult> mergeMembers({
    required int primaryUserId,
    required int secondaryUserId,
    String reason = '管理员手动合并',
  }) async =>
      throw UnimplementedError();

  @override
  Future<int> mergeAllDuplicates() async => 0;
}

void main() {
  group('Table Detail UI Enhancement & Member Binding Tests', () {
    const testOrder = PosOrder(
      id: 201,
      orderNo: 'ORD-20261105-001',
      tableNumber: 'A-08',
      diners: 4,
      total: 168.0,
      grossAmount: 180.0,
      discountAmount: 12.0,
      wipeZeroAmount: 0.0,
      createdAt: null,
      lines: [
        PosOrderLine(
          id: 1,
          name: '招牌烤鱼',
          quantity: 1,
          total: 128.0,
          specification: '香辣',
          refunded: false,
        ),
        PosOrderLine(
          id: 2,
          name: '毛肚',
          quantity: 1,
          total: 40.0,
          specification: '一份',
          refunded: false,
        ),
      ],
    );

    const testWorkspace = PosWorkspace(
      table: DiningTable(number: 'A-08', status: TableStatus.pending, people: 4),
      currentOrder: testOrder,
      categories: [],
      dishes: [],
      paymentMethods: [
        PosPaymentMethod(id: 1, code: 'cash', name: '现金支付', sortOrder: 1, enabled: true),
        PosPaymentMethod(id: 2, code: 'wechat', name: '微信支付', sortOrder: 2, enabled: true),
      ],
    );

    testWidgets('OccupiedTableView: button heights enlarged & pre-checkout removed & bind-member button present', (tester) async {
      tester.view.physicalSize = const Size(1920, 1080);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);

      PosOrder? boundOrderTarget;

      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: OccupiedTableView(
              workspace: testWorkspace,
              busy: false,
              isDrawerOpen: true,
              paymentMethods: testWorkspace.paymentMethods,
              onBack: () {},
              onAddDishes: ([_]) {},
              onMerge: () {},
              onTransfer: ([_]) {},
              onClear: () {},
              onRefund: (_) {},
              onGift: (_) {},
              onDiscount: ([_]) {},
              onPrintReceipt: (_, [_]) {},
              onCheckout: (_) {},
              onBalanceCheckout: () {},
              onBindMember: ([order]) => boundOrderTarget = order,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 1. Verify [打预结单] button is completely removed
      expect(find.byKey(const Key('occupied-print-pre-checkout-button')), findsNothing);

      // 2. Verify [绑定会员] button is present
      final bindMemberBtn = find.byKey(const Key('occupied-bind-member-button'));
      expect(bindMemberBtn, findsOneWidget);

      // Verify table operation grid button height is 56px
      final bindBtnSize = tester.getSize(bindMemberBtn);
      expect(bindBtnSize.height, equals(56.0));

      final discountBtnSize = tester.getSize(find.byKey(const Key('occupied-discount-button')));
      expect(discountBtnSize.height, equals(56.0));

      final updateDinersBtnSize = tester.getSize(find.byKey(const Key('occupied-update-diners-button')));
      expect(updateDinersBtnSize.height, equals(56.0));

      // 3. Verify dish operation buttons enlarged to height 54px
      final addDishesBtnSize = tester.getSize(find.byKey(const Key('occupied-add-dishes-button')));
      expect(addDishesBtnSize.height, equals(54.0));

      final refundBtnSize = tester.getSize(find.byKey(const Key('occupied-refund-dish-button')));
      expect(refundBtnSize.height, equals(54.0));

      final giftBtnSize = tester.getSize(find.byKey(const Key('occupied-gift-dish-button')));
      expect(giftBtnSize.height, equals(54.0));

      final printKitchenBtnSize = tester.getSize(find.byKey(const Key('occupied-print-kitchen-button')));
      expect(printKitchenBtnSize.height, equals(54.0));
      expect(printKitchenBtnSize.width, equals(54.0));

      // 4. Verify clicking bind member button triggers callback with order
      await tester.tap(bindMemberBtn);
      await tester.pumpAndSettle();
      expect(boundOrderTarget, isNotNull);
      expect(boundOrderTarget?.id, equals(201));
    });

    testWidgets('PosBindMemberDialog: phone validation and submit calls repository.bindOrder', (tester) async {
      final repo = _MockCashierMemberRepository();

      bool? dialogResult;

      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: Builder(
              builder: (context) => ElevatedButton(
                onPressed: () async {
                  dialogResult = await showPosBindMemberDialog(
                    context,
                    orderId: 201,
                    orderNo: 'ORD-20261105-001',
                    tableNumber: 'A-08',
                    repository: repo,
                  );
                },
                child: const Text('Open Dialog'),
              ),
            ),
          ),
        ),
      );

      // Open Dialog
      await tester.tap(find.text('Open Dialog'));
      await tester.pumpAndSettle();

      // Verify dialog components
      expect(find.text('绑定桌台会员'), findsOneWidget);
      expect(find.text('A-08 桌'), findsOneWidget);
      expect(find.text('ORD-20261105-001'), findsOneWidget);

      final phoneInput = find.byKey(const Key('pos-bind-member-phone-input'));
      final confirmBtn = find.byKey(const Key('pos-bind-member-confirm-button'));
      expect(phoneInput, findsOneWidget);
      expect(confirmBtn, findsOneWidget);

      // Test validation: invalid phone
      await tester.enterText(phoneInput, '12345');
      await tester.tap(confirmBtn);
      await tester.pumpAndSettle();
      expect(find.text('请输入 11 位有效手机号'), findsOneWidget);
      expect(repo.boundPhone, isNull);

      // Test valid phone: 13800138000
      await tester.enterText(phoneInput, '13800138000');
      await tester.pump(const Duration(milliseconds: 400));
      await tester.pumpAndSettle();

      // Verify preview profile card
      expect(find.text('张三测试'), findsOneWidget);
      expect(find.text('¥666.00'), findsOneWidget);

      // Submit
      await tester.tap(confirmBtn);
      await tester.pumpAndSettle();

      // Dialog closed with true
      expect(dialogResult, isTrue);
      expect(repo.boundOrderId, equals(201));
      expect(repo.boundPhone, equals('13800138000'));
    });
  });
}
