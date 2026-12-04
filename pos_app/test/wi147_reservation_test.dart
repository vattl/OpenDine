import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/core/api_contract.dart';
import 'package:pos_app/src/features/cashier_shell/presentation/cashier_shell.dart';
import 'package:pos_app/src/features/tables/data/table_repository.dart';
import 'package:pos_app/src/features/tables/domain/dining_table.dart';
import 'package:pos_app/src/features/tables/domain/reservation_order.dart';
import 'package:pos_app/src/features/tables/presentation/reservation_order_dialog.dart';

class _FakeReservationTableRepository extends TableRepository {
  _FakeReservationTableRepository({
    required List<ReservationOrder> initialOrders,
    this.freeTables = const [],
  }) : _orders = List<ReservationOrder>.from(initialOrders);

  final List<ReservationOrder> _orders;
  final List<DiningTable> freeTables;
  final List<({int orderId, String? tableNumber})> acceptedCalls = [];

  @override
  Future<TableOverview> loadTableOverview() async {
    return TableOverview(
      tables: freeTables,
      takeoutOrders: const [],
      pickupOrders: const [],
    );
  }

  @override
  Future<FulfillmentOrderDetail> loadFulfillmentOrderDetail(
    FulfillmentOrder order,
  ) async {
    throw UnimplementedError();
  }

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
  Future<ReservationOverview> loadReservationOrders({
    String status = 'all',
    String day = 'all',
  }) async {
    final now = DateTime.now();
    bool isSameDay(DateTime? dt) =>
        dt != null &&
        dt.year == now.year &&
        dt.month == now.month &&
        dt.day == now.day;

    final pendingCount = _orders.where((o) => o.isPending).length;
    final acceptedCount = _orders.where((o) => o.isAccepted).length;
    final filtered = _orders.where((o) {
      if (status == 'pending' && !o.isPending) return false;
      if (status == 'accepted' && !o.isAccepted) return false;
      if (day == 'today' && !isSameDay(o.reservationTime)) return false;
      if (day == 'future' && isSameDay(o.reservationTime)) return false;
      return true;
    }).toList(growable: false);

    return ReservationOverview(
      orders: filtered,
      pendingCount: pendingCount,
      acceptedCount: acceptedCount,
    );
  }

  @override
  Future<ReservationOrder> acceptReservationOrder({
    required int orderId,
    String? tableNumber,
  }) async {
    acceptedCalls.add((orderId: orderId, tableNumber: tableNumber));
    final idx = _orders.indexWhere((o) => o.id == orderId);
    final old = _orders[idx];
    final updated = ReservationOrder(
      id: old.id,
      orderNo: old.orderNo,
      reservationTime: old.reservationTime,
      contactName: old.contactName,
      contactPhone: old.contactPhone,
      diners: old.diners,
      tableNumber: (tableNumber != null && tableNumber.trim().isNotEmpty)
          ? tableNumber.trim()
          : old.tableNumber,
      paidAmount: old.paidAmount,
      paymentMethod: old.paymentMethod,
      orderReceiving: '已接单',
      stockLocked: old.stockLocked,
      remark: old.remark,
      items: old.items,
    );
    _orders[idx] = updated;
    return updated;
  }
}

List<ReservationOrder> _sampleOrders() {
  final now = DateTime.now();
  final todayEvening = DateTime(now.year, now.month, now.day, 18, 30);
  final tomorrowNoon =
      DateTime(now.year, now.month, now.day, 12, 0).add(const Duration(days: 1));
  return [
    ReservationOrder(
      id: 901,
      orderNo: 'RES202611290001',
      reservationTime: todayEvening,
      contactName: '张先生',
      contactPhone: '13800138801',
      diners: 4,
      tableNumber: '',
      paidAmount: 268.00,
      paymentMethod: '微信支付',
      orderReceiving: '待接单',
      stockLocked: true,
      remark: '靠窗位置，微辣',
      items: const [
        ReservationOrderItem(name: '厚切雪花牛肉', quantity: 2, totalPrice: 168.0),
        ReservationOrderItem(name: '秘制猪五花', quantity: 1, totalPrice: 48.0),
        ReservationOrderItem(name: '蒜蓉烤生蚝', quantity: 1, totalPrice: 52.0),
      ],
    ),
    ReservationOrder(
      id: 902,
      orderNo: 'RES202611300001',
      reservationTime: tomorrowNoon,
      contactName: '林女士',
      contactPhone: '13900132045',
      diners: 6,
      tableNumber: '',
      paidAmount: 412.00,
      paymentMethod: '余额支付',
      orderReceiving: '待接单',
      stockLocked: true,
      remark: '带小朋友，提前备儿童椅',
      items: const [
        ReservationOrderItem(name: '招牌和牛拼盘', quantity: 1, totalPrice: 288.0),
        ReservationOrderItem(name: '石锅拌饭', quantity: 2, totalPrice: 124.0),
      ],
    ),
    ReservationOrder(
      id: 903,
      orderNo: 'RES202611290000',
      reservationTime: todayEvening.subtract(const Duration(hours: 6)),
      contactName: '赵女士',
      contactPhone: '13500134418',
      diners: 2,
      tableNumber: 'A02',
      paidAmount: 156.00,
      paymentMethod: '微信支付',
      orderReceiving: '已接单',
      stockLocked: true,
      remark: '',
      items: const [
        ReservationOrderItem(name: '肥牛卷', quantity: 2, totalPrice: 156.0),
      ],
    ),
  ];
}

List<DiningTable> _sampleFreeTables() => const [
      DiningTable(
        id: 1,
        number: 'A01',
        status: TableStatus.empty,
        people: 4,
      ),
      DiningTable(
        id: 2,
        number: 'A03',
        status: TableStatus.empty,
        people: 6,
      ),
    ];

Future<void> _captureBoundaryPng(
  WidgetTester tester,
  GlobalKey boundaryKey,
  String relativePath,
) async {
  await tester.pumpAndSettle();
  await tester.runAsync(() async {
    final boundary =
        boundaryKey.currentContext!.findRenderObject() as RenderRepaintBoundary;
    final image = await boundary.toImage(pixelRatio: 1.0);
    final byteData = await image.toByteData(format: ui.ImageByteFormat.png);
    final bytes = byteData!.buffer.asUint8List();
    final outFile = File(relativePath);
    outFile.parent.createSync(recursive: true);
    outFile.writeAsBytesSync(bytes);
    image.dispose();
  });
}

void main() {
  setUpAll(() async {
    final loader = FontLoader('NotoSansSC')
      ..addFont(rootBundle.load('assets/fonts/NotoSansSC-VF.ttf'));
    await loader.load();
  });

  test('api_contract defines reservation endpoints with proper RBAC', () {
    expect(orderReservationListEndpoint.method, 'GET');
    expect(orderReservationListEndpoint.path, '/admin/order/reservation/list');
    expect(orderReservationListEndpoint.permissionCode, 'order:view');

    expect(orderReservationAcceptEndpoint.method, 'POST');
    expect(
      orderReservationAcceptEndpoint.path,
      '/admin/order/reservation/accept',
    );
    expect(orderReservationAcceptEndpoint.permissionCode, 'order:operate');
  });

  testWidgets(
    'CashierShell renders topbar-reservation-btn with badge and opens dialog + captures desktop & tablet PNGs',
    (tester) async {
      final repo = _FakeReservationTableRepository(
        initialOrders: _sampleOrders(),
        freeTables: _sampleFreeTables(),
      );
      final boundaryKey = GlobalKey();
      int pendingBadge = 2;

      Future<void> pumpHarness(Size size) async {
        tester.view.physicalSize = size;
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.resetPhysicalSize);
        addTearDown(tester.view.resetDevicePixelRatio);

        await tester.pumpWidget(
          RepaintBoundary(
            key: boundaryKey,
            child: MaterialApp(
              theme: ThemeData(fontFamily: 'NotoSansSC'),
              home: StatefulBuilder(
                builder: (context, setState) {
                  return CashierShell(
                    currentSection: CashierSection.table,
                    onSectionChanged: (_) {},
                    cashierName: '张店长',
                    cashierWorkNo: '1001',
                    storeText: '老肥烤肉 · 旗舰店',
                    hangOrderCount: 1,
                    reservationCount: pendingBadge,
                    fulfillmentCount: 1,
                    onOpenReservations: () async {
                      await showReservationOrderDialog(
                        context: context,
                        repository: repo,
                        canAccept: true,
                        onAccepted: () async {
                          final ov = await repo.loadReservationOrders();
                          setState(() => pendingBadge = ov.pendingCount);
                        },
                      );
                    },
                    onOpenFulfillment: () {},
                    body: const Center(child: Text('桌台主页')),
                  );
                },
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();
      }

      // Desktop 1366x900
      await pumpHarness(const Size(1366, 900));
      final resBtn = find.byKey(const Key('topbar-reservation-btn'));
      expect(resBtn, findsOneWidget);
      expect(find.byKey(const Key('topbar-fulfillment-btn')), findsOneWidget);

      await tester.tap(resBtn);
      await tester.pumpAndSettle();

      expect(find.text('堂食预定单管理'), findsOneWidget);
      expect(find.textContaining('RES202611290001'), findsOneWidget);
      expect(find.textContaining('客户已到 · 确认接单并出票'), findsWidgets);

      // Capture real production desktop PNG (1366x900)
      await _captureBoundaryPng(
        tester,
        boundaryKey,
        '../docs/work-items/WI-147/ui/production-pos-desktop-1366x900.png',
      );

      // Accept first reservation order & verify badge decrements from 2 to 1
      await tester.tap(find.byKey(const Key('reservation-accept-btn-901')));
      await tester.pumpAndSettle();

      expect(repo.acceptedCalls.length, 1);
      expect(repo.acceptedCalls.first.orderId, 901);
      expect(pendingBadge, 1);

      // Switch to "已接单" tab and verify order 901 appears as accepted
      await tester.tap(find.byKey(const Key('reservation-tab-accepted')));
      await tester.pumpAndSettle();
      expect(find.text('单号：RES202611290001'), findsOneWidget);

      // Close dialog and capture tablet 1024x768 with dialog open
      Navigator.of(tester.element(find.text('堂食预定单管理'))).pop();
      await tester.pumpAndSettle();

      await pumpHarness(const Size(1024, 768));
      await tester.tap(find.byKey(const Key('topbar-reservation-btn')));
      await tester.pumpAndSettle();
      await _captureBoundaryPng(
        tester,
        boundaryKey,
        '../docs/work-items/WI-147/ui/production-pos-tablet-1024x768.png',
      );
    },
  );
}
