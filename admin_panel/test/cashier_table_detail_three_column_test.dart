import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/pos/domain/pos_models.dart';
import 'package:admin_panel_flutter/src/features/pos/presentation/occupied_table_view.dart';
import 'package:admin_panel_flutter/src/features/tables/domain/dining_table.dart';

void main() {
  group('OccupiedTableView 3-Column Layout Tests (WI-044)', () {
    const defaultOrder = PosOrder(
      id: 101,
      orderNo: 'ORD-20261016-001',
      tableNumber: '08',
      diners: 4,
      total: 188.0,
      grossAmount: 200.0,
      discountAmount: 12.0,
      wipeZeroAmount: 0.0,
      createdAt: null,
      lines: [
        PosOrderLine(
          id: 1,
          name: '招牌烤牛肉串',
          quantity: 20,
          total: 100.0,
          specification: '微辣',
          refunded: false,
        ),
        PosOrderLine(
          id: 2,
          name: '精酿啤酒',
          quantity: 4,
          total: 100.0,
          specification: '大杯',
          refunded: false,
        ),
      ],
    );

    const defaultWorkspace = PosWorkspace(
      table: DiningTable(number: '08', status: TableStatus.pending, people: 4),
      currentOrder: defaultOrder,
      categories: [],
      dishes: [],
      paymentMethods: [
        PosPaymentMethod(id: 1, code: 'cash', name: '现金支付', sortOrder: 1, enabled: true),
        PosPaymentMethod(id: 2, code: 'wechat', name: '微信支付', sortOrder: 2, enabled: true),
        PosPaymentMethod(id: 3, code: 'alipay', name: '支付宝', sortOrder: 3, enabled: true),
      ],
    );

    testWidgets('Renders 3-column layout with left, middle, and right columns', (tester) async {
      tester.view.physicalSize = const Size(1920, 1080);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);

      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: OccupiedTableView(
              workspace: defaultWorkspace,
              busy: false,
              isDrawerOpen: true,
              paymentMethods: defaultWorkspace.paymentMethods,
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
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // Verify 3 columns exist and have identical widths (1:1:1)
      final leftColumnFinder = find.byKey(const Key('occupied-left-column'));
      final midColumnFinder = find.byKey(const Key('occupied-mid-column'));
      final rightColumnFinder = find.byKey(const Key('occupied-right-column'));
      expect(leftColumnFinder, findsOneWidget);
      expect(midColumnFinder, findsOneWidget);
      expect(rightColumnFinder, findsOneWidget);

      final leftWidth = tester.getSize(leftColumnFinder).width;
      final midWidth = tester.getSize(midColumnFinder).width;
      final rightWidth = tester.getSize(rightColumnFinder).width;
      expect(leftWidth, equals(midWidth));
      expect(midWidth, equals(rightWidth));

      // Verify column 1 contains order lines and edge toolbar button
      expect(find.descendant(of: leftColumnFinder, matching: find.byKey(const Key('occupied-order-lines'))), findsOneWidget);
      expect(find.descendant(of: leftColumnFinder, matching: find.byKey(const Key('occupied-add-dishes-button'))), findsOneWidget);

      // Verify column 2 contains amount bar and table operation buttons
      expect(find.descendant(of: midColumnFinder, matching: find.byKey(const Key('occupied-amount-bar'))), findsOneWidget);
      expect(find.descendant(of: midColumnFinder, matching: find.byKey(const Key('occupied-discount-button'))), findsOneWidget);

      // Verify column 3 contains payment bar and square payment cards
      expect(find.descendant(of: rightColumnFinder, matching: find.byKey(const Key('occupied-payment-bar'))), findsOneWidget);
      expect(find.descendant(of: rightColumnFinder, matching: find.byKey(const Key('pay-card-cash'))), findsOneWidget);
      expect(find.descendant(of: rightColumnFinder, matching: find.byKey(const Key('pay-card-wechat'))), findsOneWidget);
      expect(find.descendant(of: rightColumnFinder, matching: find.byKey(const Key('pay-card-alipay'))), findsOneWidget);

      // Verify amount bar values
      expect(find.text('原价合计'), findsOneWidget);
      expect(find.text('¥200.00'), findsOneWidget);
      expect(find.text('优惠金额'), findsOneWidget);
      expect(find.text('-¥12.00'), findsOneWidget);
      expect(find.text('实收金额'), findsWidgets);
      expect(find.text('￥188.00'), findsOneWidget);

      // Verify payment cards exist in right column
      expect(find.byKey(const Key('pay-card-cash')), findsOneWidget);
      expect(find.byKey(const Key('pay-card-wechat')), findsOneWidget);
      expect(find.byKey(const Key('pay-card-alipay')), findsOneWidget);
    });

    testWidgets('Tapping payment card invokes onCheckout callback with payment code', (tester) async {
      tester.view.physicalSize = const Size(1920, 1080);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);

      String? selectedMethod;

      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: OccupiedTableView(
              workspace: defaultWorkspace,
              busy: false,
              isDrawerOpen: true,
              paymentMethods: defaultWorkspace.paymentMethods,
              onBack: () {},
              onAddDishes: ([_]) {},
              onMerge: () {},
              onTransfer: ([_]) {},
              onClear: () {},
              onRefund: (_) {},
              onGift: (_) {},
              onDiscount: ([_]) {},
              onPrintReceipt: (_, [_]) {},
              onCheckout: (method) => selectedMethod = method,
              onBalanceCheckout: () {},
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byKey(const Key('pay-card-wechat')));
      await tester.pumpAndSettle();

      expect(selectedMethod, equals('wechat'));
    });

    testWidgets('Renders cash unopened badge in right column when drawer is closed', (tester) async {
      tester.view.physicalSize = const Size(1920, 1080);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);

      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: OccupiedTableView(
              workspace: defaultWorkspace,
              busy: false,
              isDrawerOpen: false,
              paymentMethods: defaultWorkspace.paymentMethods,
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
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('未开班'), findsOneWidget);
    });

    testWidgets('Dish selection enables refund and gift buttons on edge toolbar', (tester) async {
      tester.view.physicalSize = const Size(1920, 1080);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);

      PosOrderLine? refundedLine;
      PosOrderLine? giftedLine;

      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: OccupiedTableView(
              workspace: defaultWorkspace,
              busy: false,
              isDrawerOpen: true,
              paymentMethods: defaultWorkspace.paymentMethods,
              onBack: () {},
              onAddDishes: ([_]) {},
              onMerge: () {},
              onTransfer: ([_]) {},
              onClear: () {},
              onRefund: (line) => refundedLine = line,
              onGift: (line) => giftedLine = line,
              onDiscount: ([_]) {},
              onPrintReceipt: (_, [_]) {},
              onCheckout: (_) {},
              onBalanceCheckout: () {},
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      final refundBtnFinder = find.byKey(const Key('occupied-refund-dish-button'));
      final giftBtnFinder = find.byKey(const Key('occupied-gift-dish-button'));
      expect(refundBtnFinder, findsOneWidget);
      expect(giftBtnFinder, findsOneWidget);

      // Initially unselected: refund and gift buttons are disabled (onPressed == null)
      expect(tester.widget<OutlinedButton>(refundBtnFinder).onPressed, isNull);
      expect(tester.widget<OutlinedButton>(giftBtnFinder).onPressed, isNull);

      // Tap first dish row (ID 1)
      await tester.tap(find.byKey(const Key('order-row-1')));
      await tester.pumpAndSettle();

      // Now buttons are enabled!
      expect(tester.widget<OutlinedButton>(refundBtnFinder).onPressed, isNotNull);
      expect(tester.widget<OutlinedButton>(giftBtnFinder).onPressed, isNotNull);

      // Tapping refund invokes callback with line 1
      await tester.tap(refundBtnFinder);
      await tester.pumpAndSettle();
      expect(refundedLine?.id, equals(1));

      // Tapping gift invokes callback with line 1
      await tester.tap(giftBtnFinder);
      await tester.pumpAndSettle();
      expect(giftedLine?.id, equals(1));

      // Tapping first dish row again deselects it
      await tester.tap(find.byKey(const Key('order-row-1')));
      await tester.pumpAndSettle();

      // Buttons are disabled again!
      expect(tester.widget<OutlinedButton>(refundBtnFinder).onPressed, isNull);
      expect(tester.widget<OutlinedButton>(giftBtnFinder).onPressed, isNull);
    });
  });
}
