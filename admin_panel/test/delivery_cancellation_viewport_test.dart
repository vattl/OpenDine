import 'dart:io';
import 'dart:ui' as ui;
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/tables/data/table_repository.dart';
import 'package:admin_panel_flutter/src/features/tables/domain/dining_table.dart';
import 'package:admin_panel_flutter/src/features/tables/domain/takeout_delivery.dart';
import 'package:admin_panel_flutter/src/features/tables/presentation/fulfillment_order_detail_dialog.dart';

const order = FulfillmentOrder(id: 28, type: FulfillmentType.takeout,
  status: FulfillmentStatus.delivering, pickupCode: 'A028', orderNo: 'ORDER28',
  receivingStatus: 'rec_order', dispatchStatus: 'cancelled', amount: 68);
class CancellationRepository implements TableRepository, TakeoutDeliveryRepository {
  CancellationRepository(this.state);
  final String state;
  int loads = 0;
  int mutations = 0;
  @override
  Future<TableOverview> loadTableOverview() async => const TableOverview(tables: [], takeoutOrders: [order]);
  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
  @override
  Future<FulfillmentOrderDetail> loadFulfillmentOrderDetail(FulfillmentOrder _) async =>
      FulfillmentOrderDetail(order: order, lines: const []);
  @override
  Future<TakeoutDeliverySnapshot?> loadTakeoutDelivery(FulfillmentOrder _) async {
    loads++;
    return TakeoutDeliverySnapshot.fromJson({'order': {'order_receiving': 'rec_order', 'transac_status': 'success', 'refund_amount': 0}, 'delivery': {
      'dispatch_status': 'cancelled', 'zsq_dispatch_status': 'cancelled',
      'zsq_open_order_id': 101,
      'cancellation': {'operationId': 'cancel-101', 'cancellationState': state,
        'canRedispatch': state == 'CONFIRMED', 'lastQueryAt': '2026-11-18 00:00:00'},
    }});
  }
  @override
  Future<TakeoutDeliverySnapshot> dispatchTakeoutRider(FulfillmentOrder _, {bool redispatch = false}) async {
    if (!redispatch) throw StateError('Confirmed cancellation requires explicit redispatch');
    mutations++;
    return (await loadTakeoutDelivery(order))!;
  }
  @override
  Future<TakeoutDeliverySnapshot> cancelTakeoutDelivery(FulfillmentOrder _) async {
    mutations++;
    return (await loadTakeoutDelivery(order))!;
  }
}
void main() {
  testWidgets('dispatch list pending cancellation disables redispatch and supports refresh', (tester) async {
    tester.view.physicalSize = const Size(1280, 900);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final repo = CancellationRepository('UNKNOWN');
    await tester.pumpWidget(MaterialApp(home: Scaffold(body: Builder(builder: (context) => TextButton(
      onPressed: () => showFulfillmentDispatchDialog(context: context, repository: repo, canUpdate: true), child: const Text('打开配送列表'))))));
    await tester.tap(find.text('打开配送列表'));
    await tester.pumpAndSettle();
    expect(find.text('取消结果待确认'), findsOneWidget);
    final button = tester.widget<OutlinedButton>(find.byKey(const Key('btn-dispatch-rider-28')));
    expect(button.onPressed, isNull);
    final before = repo.loads;
    await tester.tap(find.text('刷新配送状态'));
    await tester.pumpAndSettle();
    expect(repo.loads, greaterThan(before));
    expect(repo.mutations, 0);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  for (final size in [const Size(1280, 900), const Size(1024, 768), const Size(390, 844)]) {
    for (final state in ['REQUESTED', 'UNKNOWN', 'CONFIRMED']) {
      testWidgets('production detail ${size.width.toInt()} $state', (tester) async {
        tester.view.physicalSize = size;
        tester.view.devicePixelRatio = 1;
        addTearDown(tester.view.resetPhysicalSize);
        addTearDown(tester.view.resetDevicePixelRatio);
        final font = File('C:/Windows/Fonts/msyh.ttc');
        if (font.existsSync()) {
          for (final family in ['EvidenceYaHei', 'NotoSansSC']) {
            final loader = FontLoader(family)..addFont(Future.value(ByteData.sublistView(font.readAsBytesSync())));
            await tester.runAsync(() => loader.load());
          }
        }
        final iconFont = File('C:/tools/flutter/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf');
        if (iconFont.existsSync()) {
          final icons = FontLoader('MaterialIcons')..addFont(Future.value(ByteData.sublistView(iconFont.readAsBytesSync())));
          await tester.runAsync(() => icons.load());
        }
        final repo = CancellationRepository(state);
        final boundaryKey = GlobalKey();
        await tester.pumpWidget(RepaintBoundary(key: boundaryKey, child: MaterialApp(
          debugShowCheckedModeBanner: false,
          theme: ThemeData(fontFamily: 'EvidenceYaHei'),
          home: Scaffold(body: Builder(builder: (context) => TextButton(
            onPressed: () => showFulfillmentOrderDetail(context: context,
              repository: repo, order: order, canUpdate: true), child: const Text('打开订单')))),
        )));
        await tester.tap(find.text('打开订单'));
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
        expect(find.byKey(const Key('delivery-cancellation-status-panel')), findsOneWidget);
        expect(find.text('刷新配送状态'), findsOneWidget);
        if (state != 'CONFIRMED') {
          expect(find.byKey(const Key('takeout-dispatch-rider-button')), findsNothing);
          expect(find.byKey(const Key('takeout-cancel-delivery-button')), findsNothing);
        }
        final before = repo.loads;
        await tester.tap(find.text('刷新配送状态'));
        await tester.pumpAndSettle();
        expect(repo.loads, greaterThan(before));
        expect(repo.mutations, 0);
        expect(tester.takeException(), isNull);
        final boundary = boundaryKey.currentContext!.findRenderObject()! as RenderRepaintBoundary;
        await tester.runAsync(() async {
        final image = await boundary.toImage(pixelRatio: 1);
        final bytes = await image.toByteData(format: ui.ImageByteFormat.png);
        final file = File('../docs/work-items/WI-P2-DELIVERY/verification/production/admin_panel-${size.width.toInt()}-$state.png');
        file.parent.createSync(recursive: true);
        file.writeAsBytesSync(bytes!.buffer.asUint8List());
        image.dispose();
        });
        if (state == 'CONFIRMED') {
          await tester.tap(find.byKey(const Key('takeout-dispatch-rider-button')));
          await tester.pumpAndSettle();
          expect(repo.mutations, 1);
          expect(tester.takeException(), isNull);
        }
        await tester.pumpWidget(const SizedBox.shrink());
        await tester.pump();
      });
    }
  }
}
