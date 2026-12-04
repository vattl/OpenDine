import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/features/cashier_shell/presentation/cashier_app_theme.dart';
import 'package:pos_app/src/features/cashier_shell/presentation/cashier_feedback.dart';
import 'package:pos_app/src/features/pos/presentation/pos_notice_dialog.dart';

void main() {
  testWidgets('CashierToast shows and auto-dismisses cleanly', (tester) async {
    await tester.pumpWidget(
      MaterialApp(
        theme: CashierAppTheme.light(),
        home: Scaffold(
          body: Builder(
            builder: (context) => ElevatedButton(
              onPressed: () => CashierToast.success(
                context,
                '结账成功',
                subtitle: '实收 ¥186.00',
                duration: const Duration(milliseconds: 200),
              ),
              child: const Text('trigger'),
            ),
          ),
        ),
      ),
    );

    await tester.tap(find.text('trigger'));
    await tester.pump();
    expect(find.byKey(const Key('cashier-floating-toast')), findsOneWidget);
    expect(find.text('结账成功'), findsOneWidget);
    expect(find.text('实收 ¥186.00'), findsOneWidget);

    await tester.pump(const Duration(milliseconds: 250));
    expect(find.byKey(const Key('cashier-floating-toast')), findsNothing);
  });

  testWidgets('CashierDialog.confirm returns true/false in dark theme', (tester) async {
    bool? result;
    await tester.pumpWidget(
      MaterialApp(
        theme: CashierAppTheme.dark(),
        home: Scaffold(
          body: Builder(
            builder: (context) => ElevatedButton(
              onPressed: () async {
                result = await CashierDialog.confirm(
                  context,
                  title: '确认作废账单？',
                  message: '作废后不可恢复',
                  tone: CashierFeedbackTone.danger,
                  details: const [MapEntry('订单号', 'ORD001')],
                  confirmLabel: '确认作废',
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
    expect(find.text('确认作废账单？'), findsOneWidget);
    expect(find.text('ORD001'), findsOneWidget);

    await tester.tap(find.text('确认作废'));
    await tester.pumpAndSettle();
    expect(result, isTrue);
  });

  testWidgets('showPosNotice preserves legacy keys and non-blocking success toast', (tester) async {
    bool? warnResult;
    bool? okResult;
    await tester.pumpWidget(
      MaterialApp(
        theme: CashierAppTheme.light(),
        home: Scaffold(
          body: Builder(
            builder: (context) => Column(
              children: [
                ElevatedButton(
                  onPressed: () async {
                    okResult = await showPosNotice(
                      context,
                      title: '下单成功',
                      message: '已推送后厨',
                      tone: PosNoticeTone.success,
                    );
                  },
                  child: const Text('ok'),
                ),
                ElevatedButton(
                  onPressed: () async {
                    warnResult = await showPosNotice(
                      context,
                      title: '存在挂单',
                      message: '请确认后继续',
                      tone: PosNoticeTone.warning,
                      primaryLabel: '继续',
                      secondaryLabel: '取消',
                    );
                  },
                  child: const Text('warn'),
                ),
              ],
            ),
          ),
        ),
      ),
    );

    await tester.tap(find.text('ok'));
    await tester.pump();
    expect(okResult, isTrue);
    expect(find.byKey(const Key('cashier-floating-toast')), findsOneWidget);
    CashierToast.dismiss();
    await tester.pump();

    await tester.tap(find.text('warn'));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('pos-notice-dialog')), findsOneWidget);
    expect(find.byKey(const Key('pos-notice-tone')), findsOneWidget);
    expect(find.byKey(const Key('pos-notice-primary')), findsOneWidget);
    expect(find.byKey(const Key('pos-notice-secondary')), findsOneWidget);

    await tester.tap(find.byKey(const Key('pos-notice-primary')));
    await tester.pumpAndSettle();
    expect(warnResult, isTrue);
  });
}
