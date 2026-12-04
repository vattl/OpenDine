import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:pos_app/src/features/cashier_bills/domain/bill_void_models.dart';
import 'package:pos_app/src/features/cashier_bills/presentation/full_order_void_dialog.dart';
import 'package:pos_app/src/features/pos/domain/pos_models.dart';

void main() {
  Widget wrapDialog(FullOrderVoidDialog dialog, void Function(FullOrderVoidDialogResult?) onResult) {
    return MaterialApp(
      home: Scaffold(
        body: Builder(
          builder: (context) => ElevatedButton(
            onPressed: () async {
              final res = await showDialog<FullOrderVoidDialogResult>(
                context: context,
                builder: (_) => dialog,
              );
              onResult(res);
            },
            child: const Text('open'),
          ),
        ),
      ),
    );
  }

  testWidgets('unsettled order defaults to RESTORE and submits with preset reason', (tester) async {
    tester.view.physicalSize = const Size(1280, 900);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    FullOrderVoidDialogResult? captured;
    const preview = BillVoidPreviewResult(
      orderNo: 'ORD-UNSETTLED-01',
      tableNumber: 'A08',
      transacStatus: 'unsettled',
      directVoidWithoutRefund: true,
      canVoid: true,
    );

    await tester.pumpWidget(
      wrapDialog(
        const FullOrderVoidDialog(preview: preview, activeItemCount: 3),
        (r) => captured = r,
      ),
    );
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();

    expect(find.byKey(const Key('full-order-void-dialog')), findsOneWidget);
    expect(find.text('未结账（免退款直退）'), findsOneWidget);
    expect(find.byKey(const Key('full-order-void-offline-checkbox')), findsNothing);

    final submitBtnFinder = find.byKey(const Key('full-order-void-submit-button'));
    expect(tester.widget<ElevatedButton>(submitBtnFinder).onPressed, isNull);

    await tester.tap(find.text('顾客临时取消'));
    await tester.pumpAndSettle();
    expect(tester.widget<ElevatedButton>(submitBtnFinder).onPressed, isNotNull);

    await tester.tap(submitBtnFinder);
    await tester.pumpAndSettle();

    expect(captured, isNotNull);
    expect(captured!.reason, '顾客临时取消');
    expect(captured!.stockAction, PosRefundStockAction.restore);
    expect(captured!.offlineRefundConfirmed, isFalse);
  });

  testWidgets('settled order requires offline cash confirmation and defaults to NO_RESTORE', (tester) async {
    tester.view.physicalSize = const Size(1280, 960);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    FullOrderVoidDialogResult? captured;
    const preview = BillVoidPreviewResult(
      orderNo: 'ORD-SETTLED-02',
      tableNumber: 'B02',
      transacStatus: 'success',
      originalPaidAmount: 130.0,
      remainingRefundAmount: 130.0,
      directVoidWithoutRefund: false,
      isDailyClosed: true,
      statDate: '2026-12-01',
      requireOfflineConfirm: true,
      canVoid: true,
      channelRefunds: [
        BillVoidChannelPreview(
          channel: 'wechat',
          channelName: '微信支付',
          originalPaidAmount: 100.0,
          alreadyRefundedAmount: 0.0,
          remainingRefundAmount: 100.0,
          isOnline: true,
        ),
        BillVoidChannelPreview(
          channel: 'cash',
          channelName: '现金',
          originalPaidAmount: 30.0,
          alreadyRefundedAmount: 0.0,
          remainingRefundAmount: 30.0,
          isOnline: false,
        ),
      ],
    );

    await tester.pumpWidget(
      wrapDialog(
        const FullOrderVoidDialog(preview: preview),
        (r) => captured = r,
      ),
    );
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();

    expect(find.text('跨日结财务提示'), findsOneWidget);
    expect(find.byKey(const Key('full-order-void-offline-checkbox')), findsOneWidget);

    await tester.enterText(find.byKey(const Key('full-order-void-reason-input')), '菜品质量问题退单');
    await tester.pumpAndSettle();

    final submitBtnFinder = find.byKey(const Key('full-order-void-submit-button'));
    // Still disabled before checking offline cash confirmation
    expect(tester.widget<ElevatedButton>(submitBtnFinder).onPressed, isNull);

    await tester.tap(find.byKey(const Key('full-order-void-offline-checkbox')));
    await tester.pumpAndSettle();
    expect(tester.widget<ElevatedButton>(submitBtnFinder).onPressed, isNotNull);

    await tester.tap(submitBtnFinder);
    await tester.pumpAndSettle();

    expect(captured, isNotNull);
    expect(captured!.reason, '菜品质量问题退单');
    expect(captured!.stockAction, PosRefundStockAction.noRestore);
    expect(captured!.offlineRefundConfirmed, isTrue);
  });
}
