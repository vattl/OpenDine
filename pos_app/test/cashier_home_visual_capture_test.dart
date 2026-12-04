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

const _permissions = <String>{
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
  final shouldWritePng = Platform.environment['WI140_CAPTURE_VISUALS'] == '1';
  final outDir = Directory('../docs/work-items/WI-140/ui');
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

  Future<void> captureScenario(
    WidgetTester tester, {
    required String filename,
    required Size size,
    ThemeMode themeMode = ThemeMode.light,
    CashierHomeWallpaperConfig wallpaperConfig =
        const CashierHomeWallpaperConfig(),
    Future<void> Function()? afterMount,
  }) async {
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final boundaryKey = GlobalKey();
    final transport = _captureTransport();

    await tester.pumpWidget(
      RepaintBoundary(
        key: boundaryKey,
        child: MaterialApp(
          debugShowCheckedModeBanner: false,
          theme: CashierAppTheme.light(),
          darkTheme: CashierAppTheme.dark(),
          themeMode: themeMode,
          home: CashierWorkspace(
            key: ValueKey(filename),
            client: AdminApiClient(
              baseUrl: 'https://example.test',
              transport: transport,
              token: 'token',
              shopId: 2,
            ),
            permissions: _permissions,
            shops: const [
              ShopSummary(id: 2, code: 'LF001', name: '松源海鲜街总店'),
              ShopSummary(id: 3, code: 'LF002', name: '江门分店'),
            ],
            currentShopId: 2,
            storeName: '松源海鲜街总店',
            currentRealName: '张晓峰',
            currentWorkNo: '0801',
            themeMode: themeMode,
            initialWallpaperConfig: wallpaperConfig,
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

    if (afterMount != null) {
      await afterMount();
      await tester.pumpAndSettle();
    }

    expect(
      tester.takeException(),
      isNull,
      reason: 'Layout overflow or error during capture of $filename',
    );

    if (!shouldWritePng) return;

    await tester.runAsync(() async {
      await Future<void>.delayed(const Duration(milliseconds: 50));
    });
    await tester.pump();

    await tester.runAsync(() async {
      final boundary = boundaryKey.currentContext!.findRenderObject()!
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

  group('WI-140 production visual capture & layout verification', () {
    testWidgets('captures desktop 1280x800 light mist', (tester) async {
      await captureScenario(
        tester,
        filename: 'production-desktop-1280x800.png',
        size: const Size(1280, 800),
      );
      expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
    });

    testWidgets('captures desktop 1920x1080 light mist', (tester) async {
      await captureScenario(
        tester,
        filename: 'production-desktop-1920x1080.png',
        size: const Size(1920, 1080),
      );
      expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
    });

    testWidgets('captures desktop 1280x800 dark obsidian', (tester) async {
      await captureScenario(
        tester,
        filename: 'production-desktop-dark-1280x800.png',
        size: const Size(1280, 800),
        themeMode: ThemeMode.dark,
      );
      expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
    });

    testWidgets('captures desktop 1280x800 brandPhoto warm dark wallpaper', (
      tester,
    ) async {
      await captureScenario(
        tester,
        filename: 'production-wallpaper-brand-1280x800.png',
        size: const Size(1280, 800),
        themeMode: ThemeMode.dark,
        wallpaperConfig: const CashierHomeWallpaperConfig(
          preset: CashierHomeWallpaperPreset.brandPhoto,
          explicitSelection: true,
        ),
      );
      expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
    });

    testWidgets('captures More modal 1280x800', (tester) async {
      await captureScenario(
        tester,
        filename: 'production-more-drawer-1280x800.png',
        size: const Size(1280, 800),
        afterMount: () async {
          await tester.tap(find.byKey(const Key('cashier-home-tile-more')));
        },
      );
      expect(find.byKey(const Key('cashier-more-modal')), findsOneWidget);
    });

    testWidgets('captures read-only Store Info modal 1280x800', (tester) async {
      await captureScenario(
        tester,
        filename: 'production-store-info-1280x800.png',
        size: const Size(1280, 800),
        afterMount: () async {
          await tester.tap(find.byKey(const Key('cashier-home-tile-more')));
          await tester.pumpAndSettle();
          await tester.tap(find.byKey(const Key('more-tile-storeInfo')));
        },
      );
      expect(find.byKey(const Key('cashier-store-info-modal')), findsOneWidget);
    });

    testWidgets('captures Wallpaper Picker modal 1280x800', (tester) async {
      await captureScenario(
        tester,
        filename: 'production-wallpaper-picker-1280x800.png',
        size: const Size(1280, 800),
        afterMount: () async {
          await tester.tap(find.byKey(const Key('cashier-home-wallpaper-fab')));
        },
      );
      expect(find.byKey(const Key('cashier-wallpaper-modal')), findsOneWidget);
    });

    testWidgets('captures tablet 1024x768', (tester) async {
      await captureScenario(
        tester,
        filename: 'production-tablet-1024x768.png',
        size: const Size(1024, 768),
      );
      expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
    });

    testWidgets('captures mobile 390x844 home', (tester) async {
      await captureScenario(
        tester,
        filename: 'production-mobile-390x844.png',
        size: const Size(390, 844),
      );
      expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
    });

    testWidgets('captures desktop 1280x800 subpage (TableOverviewPage)', (
      tester,
    ) async {
      await captureScenario(
        tester,
        filename: 'production-subpage-1280x800.png',
        size: const Size(1280, 800),
        afterMount: () async {
          await tester.tap(find.byKey(const Key('cashier-home-tile-table')));
        },
      );
      expect(find.byKey(const Key('topbar-home-back-btn')), findsOneWidget);
      expect(find.byKey(const Key('cashier-nav-table')), findsNothing);
    });

    testWidgets('captures mobile 390x844 subpage (TableOverviewPage)', (
      tester,
    ) async {
      await captureScenario(
        tester,
        filename: 'production-subpage-mobile-390x844.png',
        size: const Size(390, 844),
        afterMount: () async {
          await tester.tap(find.byKey(const Key('cashier-home-tile-table')));
        },
      );
      expect(find.byKey(const Key('topbar-home-back-btn')), findsOneWidget);
      expect(find.byKey(const Key('cashier-nav-table')), findsNothing);
    });
  });
}

FakeHttpTransport _captureTransport() => FakeHttpTransport({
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
