import 'dart:convert';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/core/admin_api_client.dart';
import 'package:pos_app/src/core/shop_summary.dart';
import 'package:pos_app/src/core/terminal_device_service.dart';
import 'package:pos_app/src/features/auth/data/cashier_account_storage.dart';
import 'package:pos_app/src/features/cashier_shell/presentation/cashier_app_theme.dart';
import 'package:pos_app/src/features/cashier_shell/presentation/cashier_home_wallpaper_storage.dart';
import 'package:pos_app/src/features/cashier_shell/presentation/cashier_workspace.dart';

import 'fake_http_transport.dart';

const _fullPermissions = <String>{
  'cashier:operate',
  'order:view',
  'order:operate',
  'order:config',
  'user:view',
  'user:points',
  'dish:manage',
  'report:view',
  'receivable:view',
  'admin:manage',
  'settings:view',
};

const _allTileKeys = <String>[
  'cashier-home-tile-table',
  'cashier-home-tile-bills',
  'cashier-home-tile-report',
  'cashier-home-tile-manage',
  'cashier-home-tile-ordering',
  'cashier-home-tile-shift',
  'cashier-home-tile-members',
  'cashier-home-tile-more',
];

bool _fontsLoaded = false;

Future<void> _ensureVisualFontsLoaded() async {
  if (_fontsLoaded) return;
  _fontsLoaded = true;

  Future<void> loadFontFamily(String family, List<String> paths) async {
    final loader = FontLoader(family);
    var added = false;
    for (final path in paths) {
      final file = File(path);
      if (file.existsSync()) {
        final bytes = await file.readAsBytes();
        loader.addFont(Future.value(ByteData.sublistView(bytes)));
        added = true;
      }
    }
    if (added) {
      await loader.load();
    }
  }

  await loadFontFamily('NotoSansSC', const ['assets/fonts/NotoSansSC-VF.ttf']);
  await loadFontFamily('Roboto', const [
    'assets/fonts/roboto-regular.ttf',
    'assets/fonts/roboto-medium.ttf',
    'assets/fonts/roboto-bold.ttf',
  ]);
  await loadFontFamily('monospace', const [
    'assets/fonts/roboto-regular.ttf',
    'assets/fonts/roboto-medium.ttf',
    'assets/fonts/roboto-bold.ttf',
  ]);

  final materialLoader = FontLoader('MaterialIcons');
  var loadedMaterial = false;
  final flutterRoot = Platform.environment['FLUTTER_ROOT'];
  final candidates = <String>[
    if (flutterRoot != null && flutterRoot.isNotEmpty)
      '$flutterRoot/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf',
    r'C:\tools\flutter\bin\cache\artifacts\material_fonts\MaterialIcons-Regular.otf',
  ];
  for (final path in candidates) {
    final file = File(path);
    if (file.existsSync()) {
      final bytes = await file.readAsBytes();
      materialLoader.addFont(Future.value(ByteData.sublistView(bytes)));
      loadedMaterial = true;
      break;
    }
  }
  if (!loadedMaterial) {
    try {
      final data = await rootBundle.load('fonts/MaterialIcons-Regular.otf');
      materialLoader.addFont(Future.value(data));
      loadedMaterial = true;
    } catch (_) {}
  }
  if (loadedMaterial) {
    await materialLoader.load();
  }
}

void main() {
  final shouldWritePng = Platform.environment['WI143_CAPTURE_VISUALS'] == '1';
  final outDir = Directory('../docs/work-items/WI-143/evidence');
  final fixedClock = DateTime(2026, 11, 24, 16, 15);

  setUpAll(() async {
    TestWidgetsFlutterBinding.ensureInitialized();
    if (shouldWritePng) {
      await _ensureVisualFontsLoaded();
    }
  });

  setUp(() async {
    await SecureAccountKeyValueStorage().delete(
      CashierHomeWallpaperStorage.storageKey,
    );
    TerminalDeviceService.instance.setTerminalId('POS-SY-01');
  });

  tearDown(() async {
    await SecureAccountKeyValueStorage().delete(
      CashierHomeWallpaperStorage.storageKey,
    );
    TerminalDeviceService.instance.setTerminalId(null);
  });

  Future<void> verifyAndCaptureProfile(
    WidgetTester tester, {
    required String profileLabel,
    required String? filename,
    required Size size,
    required double minTileW,
    required double minTileH,
    bool assertAllTilesInViewportHeight = true,
  }) async {
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final boundaryKey = GlobalKey();
    final transport = _liveEvidenceTransport();

    await tester.pumpWidget(
      RepaintBoundary(
        key: boundaryKey,
        child: MaterialApp(
          debugShowCheckedModeBanner: false,
          theme: CashierAppTheme.light(),
          darkTheme: CashierAppTheme.dark(),
          themeMode: ThemeMode.light,
          home: CashierWorkspace(
            key: ValueKey('wi143-full-$profileLabel'),
            client: AdminApiClient(
              baseUrl: 'https://example.test',
              transport: transport,
              token: 'token',
              shopId: 2,
            ),
            permissions: _fullPermissions,
            shops: const [
              ShopSummary(id: 2, code: 'LF001', name: '松源海鲜街总店'),
              ShopSummary(id: 3, code: 'LF002', name: '江门分店'),
            ],
            currentShopId: 2,
            storeName: '松源海鲜街总店',
            currentRealName: '张晓峰',
            currentWorkNo: '0801',
            themeMode: ThemeMode.light,
            initialWallpaperConfig: const CashierHomeWallpaperConfig(),
            clockNowOverride: fixedClock,
            onShopChanged: (_) {},
            onLogout: () {},
            onTableSelected: (_) async {},
            onPickupOrder: () async {},
            kdsAvailable: true,
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
    expect(find.byKey(const Key('cashier-nav-table')), findsNothing);
    if (size.width > 680) {
      final topBarScrollable = tester.state<ScrollableState>(
        find.descendant(
          of: find.byKey(const Key('topbar-left-scroll')),
          matching: find.byType(Scrollable),
        ),
      );
      expect(
        topBarScrollable.position.maxScrollExtent,
        equals(0.0),
        reason: 'TopBar left strip clipped in $profileLabel',
      );
    }

    // 1. Live backend API badge, shift, and revenue verification
    final tableTile = find.byKey(const Key('cashier-home-tile-table'));
    final orderingTile = find.byKey(const Key('cashier-home-tile-ordering'));
    final moreTile = find.byKey(const Key('cashier-home-tile-more'));
    final statusPill = find.byKey(const Key('cashier-home-status-pill'));
    expect(
      find.descendant(of: tableTile, matching: find.text('8')),
      findsOneWidget,
    );
    expect(
      find.descendant(of: orderingTile, matching: find.text('2')),
      findsOneWidget,
    );
    expect(
      find.descendant(of: moreTile, matching: find.text('3')),
      findsOneWidget,
    );
    expect(
      find.descendant(of: statusPill, matching: find.textContaining('#24')),
      findsOneWidget,
    );
    expect(
      find.descendant(of: statusPill, matching: find.textContaining('12,680')),
      findsOneWidget,
    );

    // 2. Proportional sizing & viewport bounds verification
    final rects = <Rect>[];
    for (final keyName in _allTileKeys) {
      final finder = find.byKey(Key(keyName));
      expect(finder, findsOneWidget, reason: 'Missing $keyName');
      final rect = tester.getRect(finder);
      expect(rect.left, greaterThanOrEqualTo(0));
      expect(rect.right, lessThanOrEqualTo(size.width));
      if (assertAllTilesInViewportHeight) {
        expect(rect.top, greaterThanOrEqualTo(0));
        expect(rect.bottom, lessThanOrEqualTo(size.height));
      }
      rects.add(rect);
    }

    final tileSize = rects.first.size;
    expect(tileSize.width, greaterThanOrEqualTo(minTileW));
    expect(tileSize.height, greaterThanOrEqualTo(minTileH));

    final clockText = tester.widget<Text>(
      find.byKey(const Key('cashier-home-clock')),
    );
    final labelText = tester.widget<Text>(
      find.descendant(of: tableTile, matching: find.text('桌台')),
    );
    final gridRect = tester.getRect(find.byKey(const Key('cashier-home-grid')));
    debugPrint(
      'WI143_METRICS[$profileLabel]: '
      'viewport=${size.width.toInt()}x${size.height.toInt()} '
      'tile=${tileSize.width.toStringAsFixed(1)}x${tileSize.height.toStringAsFixed(1)} '
      'clock=${(clockText.style?.fontSize ?? 0).toStringAsFixed(1)} '
      'label=${(labelText.style?.fontSize ?? 0).toStringAsFixed(1)} '
      'grid=${gridRect.width.toStringAsFixed(1)}x${gridRect.height.toStringAsFixed(1)} '
      'marginL=${gridRect.left.toStringAsFixed(1)} '
      'marginR=${(size.width - gridRect.right).toStringAsFixed(1)}',
    );
    expect(tester.takeException(), isNull);

    // 3. Real rendered PNG capture (8-bit RGBA)
    if (shouldWritePng && filename != null) {
      await tester.runAsync(() async {
        await Future<void>.delayed(const Duration(milliseconds: 50));
      });
      await tester.pump();

      await tester.runAsync(() async {
        final boundary =
            boundaryKey.currentContext!.findRenderObject()!
                as RenderRepaintBoundary;
        final image = await boundary.toImage(pixelRatio: 1.0);
        final byteData = await image.toByteData(format: ui.ImageByteFormat.png);
        image.dispose();
        if (!outDir.existsSync()) {
          outDir.createSync(recursive: true);
        }
        final target = File('${outDir.path}/$filename');
        await target.writeAsBytes(byteData!.buffer.asUint8List());
      });
    }

    // 4. Business invariant: tap 桌台 -> opens sidebar-free subpage -> return home cleanly
    await tester.tap(tableTile);
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('topbar-home-back-btn')), findsOneWidget);
    expect(find.byKey(const Key('cashier-nav-table')), findsNothing);
    expect(tester.takeException(), isNull);

    await tester.tap(find.byKey(const Key('topbar-home-back-btn')));
    await tester.pumpAndSettle();
    expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
    expect(tester.takeException(), isNull);

    // 5. RBAC fail-closed verification
    await tester.pumpWidget(
      MaterialApp(
        debugShowCheckedModeBanner: false,
        theme: CashierAppTheme.light(),
        darkTheme: CashierAppTheme.dark(),
        themeMode: ThemeMode.light,
        home: CashierWorkspace(
          key: ValueKey('wi143-rbac-$profileLabel'),
          client: AdminApiClient(
            baseUrl: 'https://example.test',
            transport: _liveEvidenceTransport(),
            token: 'token',
            shopId: 2,
          ),
          permissions: const {'order:view'},
          shops: const [ShopSummary(id: 2, code: 'LF001', name: '松源海鲜街总店')],
          currentShopId: 2,
          storeName: '松源海鲜街总店',
          currentRealName: '张晓峰',
          currentWorkNo: '0801',
          themeMode: ThemeMode.light,
          initialWallpaperConfig: const CashierHomeWallpaperConfig(),
          clockNowOverride: fixedClock,
          onShopChanged: (_) {},
          onLogout: () {},
          onTableSelected: (_) async {},
          onPickupOrder: () async {},
          kdsAvailable: true,
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.byKey(const Key('cashier-home-tile-table')), findsOneWidget);
    expect(find.byKey(const Key('cashier-home-tile-ordering')), findsOneWidget);
    expect(find.byKey(const Key('cashier-home-tile-more')), findsOneWidget);
    expect(find.byKey(const Key('cashier-home-tile-bills')), findsNothing);
    expect(find.byKey(const Key('cashier-home-tile-report')), findsNothing);
    expect(find.byKey(const Key('cashier-home-tile-manage')), findsNothing);
    expect(find.byKey(const Key('cashier-home-tile-shift')), findsNothing);
    expect(find.byKey(const Key('cashier-home-tile-members')), findsNothing);
    expect(find.textContaining('今日实收'), findsNothing);
    expect(find.textContaining('#24'), findsNothing);
    expect(tester.takeException(), isNull);
  }

  group('WI-143 minor UI proportional verification & visual capture', () {
    testWidgets('profile:tablet_landscape', (tester) async {
      await verifyAndCaptureProfile(
        tester,
        profileLabel: 'tablet-landscape-1024x768',
        filename: 'tablet-landscape-1024x768.png',
        size: const Size(1024, 768),
        minTileW: 164.0,
        minTileH: 168.0,
      );
      await verifyAndCaptureProfile(
        tester,
        profileLabel: 'tablet-landscape-1280x800',
        filename: 'tablet-landscape-1280x800.png',
        size: const Size(1280, 800),
        minTileW: 184.0,
        minTileH: 188.0,
      );
    });

    testWidgets('profile:tablet_portrait', (tester) async {
      await verifyAndCaptureProfile(
        tester,
        profileLabel: 'tablet-portrait-768x1024',
        filename: 'tablet-portrait-768x1024.png',
        size: const Size(768, 1024),
        minTileW: 178.0,
        minTileH: 182.0,
      );
    });

    testWidgets('profile:desktop', (tester) async {
      await verifyAndCaptureProfile(
        tester,
        profileLabel: 'desktop-1920x1080',
        filename: 'desktop-1920x1080.png',
        size: const Size(1920, 1080),
        minTileW: 208.0,
        minTileH: 214.0,
      );
    });

    testWidgets('profile:phone', (tester) async {
      await verifyAndCaptureProfile(
        tester,
        profileLabel: 'phone-390x844',
        filename: 'phone-390x844.png',
        size: const Size(390, 844),
        minTileW: 100.0,
        minTileH: 104.0,
      );
      await verifyAndCaptureProfile(
        tester,
        profileLabel: 'phone-landscape-840x384',
        filename: null,
        size: const Size(840, 384),
        minTileW: 84.0,
        minTileH: 86.0,
        assertAllTilesInViewportHeight: false,
      );
    });
  });
}

FakeHttpTransport _liveEvidenceTransport() => FakeHttpTransport({
  'GET /cashier/table/statusMap': jsonEncode({
    'code': 200,
    'data': {
      'list': [
        for (var i = 1; i <= 8; i++)
          {
            'id': i,
            'number': 'A${i.toString().padLeft(2, '0')}',
            'status': 1,
            'people_count': 4,
            'amount': 188 + i * 20,
            'area_code': 'hall',
            'area_name': '大厅散座',
          },
        for (var i = 9; i <= 16; i++)
          {
            'id': i,
            'number': 'A${i.toString().padLeft(2, '0')}',
            'status': 0,
            'people_count': 4,
            'amount': 0,
            'area_code': 'hall',
            'area_name': '大厅散座',
          },
      ],
    },
  }),
  'GET /admin/table/status': jsonEncode({
    'code': 200,
    'data': {
      'tableList': [
        for (var i = 1; i <= 8; i++)
          {
            'id': i,
            'number': 'A${i.toString().padLeft(2, '0')}',
            'status': 1,
            'people_count': 4,
            'amount': 188 + i * 20,
          },
        for (var i = 9; i <= 16; i++)
          {
            'id': i,
            'number': 'A${i.toString().padLeft(2, '0')}',
            'status': 0,
            'people_count': 4,
            'amount': 0,
          },
      ],
    },
  }),
  'GET /cashier/table/areas': jsonEncode({
    'code': 200,
    'data': [
      {'code': 'hall', 'name': '大厅散座', 'sort': 1},
      {'code': 'box', 'name': '特色包厢', 'sort': 2},
    ],
  }),
  'POST /cashier/order/list': jsonEncode({
    'code': 200,
    'data': {
      'orderList': [
        {
          'id': 201,
          'shop_id': 2,
          'order_no': 'TO-201',
          'order_type': '外卖',
          'receiving_status': 'rec_order',
          'transac_status': 'success',
          'pickup_code': 'B01',
        },
        {
          'id': 202,
          'shop_id': 2,
          'order_no': 'TO-202',
          'order_type': '外卖',
          'receiving_status': 'rec_order',
          'transac_status': 'success',
          'pickup_code': 'B02',
        },
        {
          'id': 203,
          'shop_id': 2,
          'order_no': 'PK-203',
          'order_type': '自提',
          'receiving_status': 'rec_order',
          'transac_status': 'success',
          'pickup_code': 'A03',
        },
      ],
      'total': 3,
    },
  }),
  'GET /cashier/order/hang-list': jsonEncode({
    'code': 200,
    'data': {
      'list': [
        {
          'orderId': 901,
          'orderNo': 'H-901',
          'tableNumber': 'A03',
          'numberOfDiners': 2,
          'settAmount': 88.0,
        },
        {
          'orderId': 902,
          'orderNo': 'H-902',
          'tableNumber': 'A05',
          'numberOfDiners': 3,
          'settAmount': 126.0,
        },
      ],
    },
  }),
  'GET /cashier/shift/current': jsonEncode({
    'code': 200,
    'data': {
      'shift': {
        'id': 24,
        'shop_id': 2,
        'state': 'OPEN',
        'start_time': '2026-11-24T09:00:00Z',
      },
    },
  }),
  'GET /cashier/report/daily-dashboard': jsonEncode({
    'code': 200,
    'data': {
      'shopId': 2,
      'businessDay': {
        'todayRevenue': 12680.0,
        'todayPaidOrderCount': 64,
        'todayOrderCount': 68,
      },
    },
  }),
  'POST /order/Business': jsonEncode({
    'code': 0,
    'business': true,
    'isReview': true,
    'shopId': 2,
  }),
  'GET /admin/settings/store': jsonEncode({
    'code': 200,
    'data': {
      'module': 'store',
      'source': 'SHOP',
      'version': 3,
      'basic': {
        'name': '松源海鲜街总店',
        'address': '松源海鲜街 88 号一楼临街商铺',
      },
      'businessHours': [
        {'start': '10:00', 'end': '23:30'},
      ],
      'businessDays': [1, 2, 3, 4, 5, 6, 7],
    },
  }),
});
