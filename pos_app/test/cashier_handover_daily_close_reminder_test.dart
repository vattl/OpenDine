import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/features/cashier_shift/domain/cashier_shift.dart';
import 'package:pos_app/src/features/cashier_shift/presentation/cashier_shift_workbench.dart';

void main() {
  group('CashierHandoverResult model & handover daily close reminder', () {
    test('CashierHandoverResult.fromJson parses daily close fields correctly', () {
      final json = {
        'order_count': 15,
        'total_amount': 880.50,
        'counted_cash': 300.0,
        'variance': 0.0,
        'daily_settled': false,
        'needs_daily_close': true,
        'can_daily_close': true,
        'business_day': '2026-11-05',
      };

      final result = CashierHandoverResult.fromJson(json);
      expect(result.orderCount, 15);
      expect(result.totalAmount, 880.50);
      expect(result.dailySettled, false);
      expect(result.needsDailyClose, true);
      expect(result.canDailyClose, true);
      expect(result.businessDay, '2026-11-05');
    });

    testWidgets('Handover banner shows unclosed badge and [前往门店日结] button when needsDailyClose is true',
        (tester) async {
      bool dailyCloseTapped = false;
      const handoverResult = CashierHandoverResult(
        orderCount: 12,
        totalAmount: 1234.50,
        countedCash: 500.0,
        variance: 0.0,
        needsDailyClose: true,
        dailySettled: false,
        businessDay: '2026-11-05',
      );

      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: CashierHandoverResultBanner(
              result: handoverResult,
              onViewReport: () {},
              onReprint: () {},
              needsDailyClose: true,
              onDailyClose: () {
                dailyCloseTapped = true;
              },
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 验证交班完成信息
      expect(find.text('交班完成'), findsOneWidget);
      expect(find.text('12 笔'), findsOneWidget);

      // 验证未日结状态标签与前往门店日结按钮
      expect(find.text('⚠️ 当前营业日未日结'), findsOneWidget);
      expect(find.byKey(const Key('handover-go-daily-close-button')), findsOneWidget);
      expect(find.text('前往门店日结'), findsOneWidget);

      // 点击前往门店日结
      await tester.tap(find.byKey(const Key('handover-go-daily-close-button')));
      await tester.pumpAndSettle();
      expect(dailyCloseTapped, isTrue);
    });

    testWidgets('Handover banner hides unclosed badge and button when already settled',
        (tester) async {
      const handoverResult = CashierHandoverResult(
        orderCount: 12,
        totalAmount: 1234.50,
        countedCash: 500.0,
        variance: 0.0,
        needsDailyClose: false,
        dailySettled: true,
        businessDay: '2026-11-05',
      );

      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: CashierHandoverResultBanner(
              result: handoverResult,
              onViewReport: () {},
              onReprint: () {},
              needsDailyClose: false,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('交班完成'), findsOneWidget);
      expect(find.text('⚠️ 当前营业日未日结'), findsNothing);
      expect(find.byKey(const Key('handover-go-daily-close-button')), findsNothing);
    });
  });
}
