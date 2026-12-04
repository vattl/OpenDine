import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/core/admin_api_client.dart';
import 'package:pos_app/src/core/http_transport.dart';
import 'package:pos_app/src/core/shop_summary.dart';
import 'package:pos_app/src/features/auth/data/cashier_account_storage.dart';
import 'package:pos_app/src/features/cashier_bills/presentation/cashier_bill_page.dart';
import 'package:pos_app/src/features/cashier_settings/presentation/cashier_settings_detail_pages.dart';
import 'package:pos_app/src/features/cashier_settings/presentation/cashier_settings_shared.dart';
import 'package:pos_app/src/features/cashier_shell/presentation/cashier_app_theme.dart';
import 'package:pos_app/src/features/cashier_shell/presentation/cashier_home_wallpaper_storage.dart';
import 'package:pos_app/src/features/cashier_shell/presentation/cashier_workspace.dart';

import 'fake_http_transport.dart';

const _wallpaperStorageKey = 'cashier_home_wallpaper_v1';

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

void main() {
  setUp(() async {
    await SecureAccountKeyValueStorage().delete(_wallpaperStorageKey);
  });

  tearDown(() async {
    await SecureAccountKeyValueStorage().delete(_wallpaperStorageKey);
  });

  group('WI-140 POS Home Redesign behavioral contract', () {
    testWidgets(
      'lands on sidebar-free modular home grid with exact 10 tiles in 5x2 order',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        final transport = _liveTransport();

        await tester.pumpWidget(_buildWorkspace(transport: transport));
        await tester.pumpAndSettle();

        expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
        expect(find.byKey(const Key('cashier-nav-table')), findsNothing);
        expect(find.byKey(const Key('cashier-nav-ordering')), findsNothing);
        expect(find.byKey(const Key('topbar-home-back-btn')), findsNothing);

        const orderedTiles = <(String key, String label)>[
          ('cashier-home-tile-table', '桌台'),
          ('cashier-home-tile-ordering', '点餐'),
          ('cashier-home-tile-bills', '账单'),
          ('cashier-home-tile-members', '会员'),
          ('cashier-home-tile-dishStatus', '菜品沽清'),
          ('cashier-home-tile-shift', '日结'),
          ('cashier-home-tile-report', '报表'),
          ('cashier-home-tile-manage', '门店管理'),
          ('cashier-home-tile-settings', '系统设置'),
          ('cashier-home-tile-more', '更多'),
        ];

        final positions = <Offset>[];
        for (final (keyName, label) in orderedTiles) {
          final tileFinder = find.byKey(Key(keyName));
          expect(tileFinder, findsOneWidget, reason: 'Missing tile $keyName');
          expect(
            find.descendant(of: tileFinder, matching: find.text(label)),
            findsOneWidget,
            reason: 'Missing label $label on $keyName',
          );
          positions.add(tester.getTopLeft(tileFinder));
        }

        // Row 1 (indices 0..4): strictly left-to-right on same row
        for (var i = 0; i < 4; i++) {
          expect(positions[i].dy, closeTo(positions[i + 1].dy, 2.0));
          expect(positions[i].dx, lessThan(positions[i + 1].dx));
        }
        // Row 2 (indices 5..9): below Row 1 and strictly left-to-right
        expect(positions[5].dy, greaterThan(positions[0].dy));
        for (var i = 5; i < 9; i++) {
          expect(positions[i].dy, closeTo(positions[i + 1].dy, 2.0));
          expect(positions[i].dx, lessThan(positions[i + 1].dx));
        }

        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'binds live API badges, shift, and revenue; omits figures on empty or failing APIs',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        final liveTransport = _liveTransport();

        await tester.pumpWidget(_buildWorkspace(transport: liveTransport));
        await tester.pumpAndSettle();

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
        expect(statusPill, findsOneWidget);
        expect(
          find.descendant(of: statusPill, matching: find.textContaining('松源海鲜街总店')),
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

        // Now verify zero fake/hardcoded numbers when APIs return empty or fail
        final failingTransport = FakeHttpTransport({
          'GET /cashier/table/statusMap': HttpResponseData(
            statusCode: 500,
            body: jsonEncode({'code': 500, 'msg': 'error'}),
          ),
          'GET /admin/table/status': HttpResponseData(
            statusCode: 500,
            body: jsonEncode({'code': 500, 'msg': 'error'}),
          ),
          'POST /cashier/order/list': HttpResponseData(
            statusCode: 500,
            body: jsonEncode({'code': 500, 'msg': 'error'}),
          ),
          'GET /cashier/order/hang-list': HttpResponseData(
            statusCode: 500,
            body: jsonEncode({'code': 500, 'msg': 'error'}),
          ),
          'GET /cashier/shift/current': HttpResponseData(
            statusCode: 500,
            body: jsonEncode({'code': 500, 'msg': 'error'}),
          ),
          'GET /cashier/report/daily-dashboard': HttpResponseData(
            statusCode: 500,
            body: jsonEncode({'code': 500, 'msg': 'error'}),
          ),
          'POST /order/Business': jsonEncode({
            'code': 0,
            'business': true,
            'isReview': true,
            'shopId': 2,
          }),
        });

        await tester.pumpWidget(
          _buildWorkspace(
            key: const ValueKey('failing-workspace'),
            transport: failingTransport,
          ),
        );
        await tester.pumpAndSettle();

        expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
        expect(
          find.descendant(of: tableTile, matching: find.text('8')),
          findsNothing,
        );
        expect(
          find.descendant(of: orderingTile, matching: find.text('2')),
          findsNothing,
        );
        expect(
          find.descendant(of: moreTile, matching: find.text('3')),
          findsNothing,
        );
        expect(find.textContaining('#24'), findsNothing);
        expect(find.textContaining('12,680'), findsNothing);
        expect(find.textContaining('今日实收'), findsNothing);
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'enforces RBAC fail-closed hiding restricted tiles and revenue figures',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        final transport = _liveTransport();

        await tester.pumpWidget(
          _buildWorkspace(
            transport: transport,
            permissions: const {'order:view'},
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
        expect(find.textContaining('12,680'), findsNothing);
        expect(find.textContaining('#24'), findsNothing);
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'opens sidebar-free sub-pages with TopBar home return button and returns to home',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        final transport = _liveTransport();

        await tester.pumpWidget(_buildWorkspace(transport: transport));
        await tester.pumpAndSettle();

        // Tap 桌台 tile -> opens TableOverviewPage without sidebar, with < 首页 button
        await tester.tap(find.byKey(const Key('cashier-home-tile-table')));
        await tester.pumpAndSettle();

        expect(find.byKey(const Key('cashier-home-grid')), findsNothing);
        expect(find.byKey(const Key('cashier-nav-table')), findsNothing);
        expect(find.byKey(const Key('topbar-home-back-btn')), findsOneWidget);
        final sectionPill = find.byKey(const Key('topbar-section-pill'));
        expect(sectionPill, findsOneWidget);
        expect(
          find.descendant(of: sectionPill, matching: find.text('桌台')),
          findsOneWidget,
        );

        // Tap < 首页 -> returns to Home grid
        await tester.tap(find.byKey(const Key('topbar-home-back-btn')));
        await tester.pumpAndSettle();

        expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
        expect(find.byKey(const Key('topbar-home-back-btn')), findsNothing);

        // Tap 账单 tile -> opens Bills sub-page without sidebar
        await tester.tap(find.byKey(const Key('cashier-home-tile-bills')));
        await tester.pumpAndSettle();

        expect(find.byKey(const Key('cashier-nav-table')), findsNothing);
        expect(find.byKey(const Key('topbar-home-back-btn')), findsOneWidget);
        expect(
          find.descendant(of: sectionPill, matching: find.text('账单')),
          findsOneWidget,
        );
        expect(
          transport.requests.any((r) => r.uri.path == '/cashier/order/today'),
          isTrue,
        );

        await tester.tap(find.byKey(const Key('topbar-home-back-btn')));
        await tester.pumpAndSettle();
        expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'opens More modal with all secondary modules and read-only Store Info modal from real API',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        final transport = _liveTransport();

        await tester.pumpWidget(_buildWorkspace(transport: transport));
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const Key('cashier-home-tile-more')));
        await tester.pumpAndSettle();

        final moreModal = find.byKey(const Key('cashier-more-modal'));
        expect(moreModal, findsOneWidget);
        for (final label in const [
          '外卖配送',
          '菜品估清',
          '外带打包',
          '挂账管理',
          '门店信息',
          '打印设置',
          '厨房 KDS',
          '系统设置',
        ]) {
          expect(
            find.descendant(of: moreModal, matching: find.text(label)),
            findsOneWidget,
            reason: 'Expected $label inside More modal',
          );
        }

        // Open read-only 门店信息 modal
        await tester.tap(find.byKey(const Key('more-tile-storeInfo')));
        await tester.pumpAndSettle();

        final storeModal = find.byKey(const Key('cashier-store-info-modal'));
        expect(storeModal, findsOneWidget);
        expect(
          transport.requests.any((r) => r.uri.path == '/admin/settings/store'),
          isTrue,
        );
        expect(
          find.descendant(of: storeModal, matching: find.text('松源海鲜街总店')),
          findsOneWidget,
        );
        expect(
          find.descendant(of: storeModal, matching: find.text('LF001')),
          findsOneWidget,
        );
        expect(
          find.descendant(
            of: storeModal,
            matching: find.textContaining('10:00 - 23:30'),
          ),
          findsOneWidget,
        );
        expect(
          find.descendant(
            of: storeModal,
            matching: find.text('松源海鲜街 88 号一楼临街商铺'),
          ),
          findsOneWidget,
        );
        // Strictly read-only: no text inputs inside modal
        expect(
          find.descendant(of: storeModal, matching: find.byType(EditableText)),
          findsNothing,
        );
        expect(
          find.descendant(
            of: storeModal,
            matching: find.textContaining('admin_panel'),
          ),
          findsOneWidget,
        );
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'opens wallpaper picker, switches preset, persists selection, and resets cleanly',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        final transport = _liveTransport();

        await tester.pumpWidget(_buildWorkspace(transport: transport));
        await tester.pumpAndSettle();

        final fab = find.byKey(const Key('cashier-home-wallpaper-fab'));
        expect(fab, findsOneWidget);
        await tester.tap(fab);
        await tester.pumpAndSettle();

        expect(find.byKey(const Key('cashier-wallpaper-modal')), findsOneWidget);
        expect(find.byKey(const Key('wallpaper-swatch-mist')), findsOneWidget);
        expect(find.byKey(const Key('wallpaper-swatch-ivory')), findsOneWidget);
        expect(find.byKey(const Key('wallpaper-swatch-coastal')), findsOneWidget);
        expect(
          find.byKey(const Key('wallpaper-swatch-brandPhoto')),
          findsOneWidget,
        );
        expect(
          find.byKey(const Key('wallpaper-swatch-obsidian')),
          findsOneWidget,
        );

        await tester.tap(find.byKey(const Key('wallpaper-swatch-coastal')));
        await tester.pumpAndSettle();

        final stored = await SecureAccountKeyValueStorage().read(
          _wallpaperStorageKey,
        );
        expect(stored, isNotNull);
        expect(stored, contains('coastal'));

        // Verify active semantics on coastal swatch
        final coastalSemantics = tester.widget<Semantics>(
          find
              .ancestor(
                of: find.byKey(const Key('wallpaper-swatch-coastal')),
                matching: find.byType(Semantics),
              )
              .first,
        );
        expect(coastalSemantics.properties.selected, isTrue);

        // Reset restores mist
        await tester.tap(find.byKey(const Key('wallpaper-reset-btn')));
        await tester.pumpAndSettle();

        final afterReset = await SecureAccountKeyValueStorage().read(
          _wallpaperStorageKey,
        );
        expect(afterReset == null || afterReset.contains('mist'), isTrue);
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'renders cleanly without overflow across 1920x1080, 1280x800 Light/Dark, 1024x768, and 390x844 Home/Subpage',
      (tester) async {
        final configs = <(String name, Size size, ThemeMode mode, bool openSubpage)>[
          ('desktop-1920x1080-light', const Size(1920, 1080), ThemeMode.light, false),
          ('desktop-1280x800-light', const Size(1280, 800), ThemeMode.light, false),
          ('desktop-1280x800-dark', const Size(1280, 800), ThemeMode.dark, false),
          ('tablet-1024x768-light', const Size(1024, 768), ThemeMode.light, false),
          ('mobile-390x844-home', const Size(390, 844), ThemeMode.light, false),
          ('mobile-390x844-subpage', const Size(390, 844), ThemeMode.light, true),
        ];

        for (final (name, size, mode, openSubpage) in configs) {
          _setViewport(tester, size);
          await tester.pumpWidget(
            _buildWorkspace(
              key: ValueKey(name),
              transport: _liveTransport(),
              themeMode: mode,
            ),
          );
          await tester.pumpAndSettle();

          expect(
            find.byKey(const Key('cashier-home-grid')),
            findsOneWidget,
            reason: 'Home grid missing in $name',
          );
          expect(
            find.byKey(const Key('cashier-nav-table')),
            findsNothing,
            reason: 'Sidebar leaked in $name',
          );
          expect(
            tester.takeException(),
            isNull,
            reason: 'Overflow or layout exception on Home in $name',
          );

          if (openSubpage) {
            await tester.tap(find.byKey(const Key('cashier-home-tile-table')));
            await tester.pumpAndSettle();
            expect(
              find.byKey(const Key('topbar-home-back-btn')),
              findsOneWidget,
              reason: 'TopBar home return missing on subpage in $name',
            );
            expect(
              find.byKey(const Key('cashier-nav-table')),
              findsNothing,
              reason: 'Mobile bottom nav or sidebar leaked on subpage in $name',
            );
            expect(
              tester.takeException(),
              isNull,
              reason: 'Overflow or layout exception on subpage in $name',
            );
          }
        }
      },
    );

    testWidgets(
      'syncs wallpaper preset when toggling TopBar theme in both dark->light and light->dark directions (HIGH-01)',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        final transport = _liveTransport();
        ThemeMode activeThemeMode = ThemeMode.light;

        await tester.pumpWidget(
          StatefulBuilder(
            builder: (context, setHostState) => _buildWorkspace(
              transport: transport,
              themeMode: activeThemeMode,
              onThemeModeChanged: (next) =>
                  setHostState(() => activeThemeMode = next),
            ),
          ),
        );
        await tester.pumpAndSettle();

        // Initially Light + mist -> dark clock ink #111827
        expect(
          tester.widget<Text>(find.byKey(const Key('cashier-home-clock'))).style?.color,
          const Color(0xFF111827),
        );

        // Direction A: Select dark preset 炭火暖暗, close modal, then tap TopBar theme toggle
        await tester.tap(find.byKey(const Key('cashier-home-wallpaper-fab')));
        await tester.pumpAndSettle();
        await tester.tap(find.byKey(const Key('wallpaper-swatch-brandPhoto')));
        await tester.pumpAndSettle();
        expect(activeThemeMode, ThemeMode.dark);
        await tester.tap(find.byKey(const Key('modal-close-btn')));
        await tester.pumpAndSettle();

        expect(
          tester.widget<Text>(find.byKey(const Key('cashier-home-clock'))).style?.color,
          const Color(0xFFF8FAFC),
        );

        await tester.tap(find.byKey(const Key('topbar-theme-toggle-btn')));
        await tester.pumpAndSettle();

        expect(activeThemeMode, ThemeMode.light);
        expect(
          tester.widget<Text>(find.byKey(const Key('cashier-home-clock'))).style?.color,
          const Color(0xFF111827),
        );
        final afterLightToggle = await SecureAccountKeyValueStorage().read(
          _wallpaperStorageKey,
        );
        expect(afterLightToggle, contains('"preset":"mist"'));
        expect(afterLightToggle, contains('"explicitSelection":false'));

        // Direction B: Select light preset 暖阳米瓷, close modal, then tap TopBar theme toggle
        await tester.tap(find.byKey(const Key('cashier-home-wallpaper-fab')));
        await tester.pumpAndSettle();
        await tester.tap(find.byKey(const Key('wallpaper-swatch-ivory')));
        await tester.pumpAndSettle();
        await tester.tap(find.byKey(const Key('modal-close-btn')));
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const Key('topbar-theme-toggle-btn')));
        await tester.pumpAndSettle();

        expect(activeThemeMode, ThemeMode.dark);
        expect(
          tester.widget<Text>(find.byKey(const Key('cashier-home-clock'))).style?.color,
          const Color(0xFFF8FAFC),
        );
        final afterDarkToggle = await SecureAccountKeyValueStorage().read(
          _wallpaperStorageKey,
        );
        expect(afterDarkToggle, contains('"preset":"obsidian"'));
        expect(afterDarkToggle, contains('"explicitSelection":false'));
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'keeps high-contrast dark clock text if dark ThemeMode co-occurs with explicit light preset (HIGH-01)',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        await tester.pumpWidget(
          _buildWorkspace(
            transport: _liveTransport(),
            themeMode: ThemeMode.dark,
            initialWallpaperConfig: const CashierHomeWallpaperConfig(
              preset: CashierHomeWallpaperPreset.ivory,
              explicitSelection: true,
            ),
          ),
        );
        await tester.pumpAndSettle();

        final clockText = tester.widget<Text>(
          find.byKey(const Key('cashier-home-clock')),
        );
        expect(clockText.style?.color, const Color(0xFF111827));
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'hides more-tile-kds fail-closed when onOpenKdsDiagnostics is null and user lacks manage/settings (HIGH-02)',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        await tester.pumpWidget(
          _buildWorkspace(
            transport: _liveTransport(),
            permissions: const {'order:view'},
            onOpenKdsDiagnostics: null,
          ),
        );
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const Key('cashier-home-tile-more')));
        await tester.pumpAndSettle();

        expect(find.byKey(const Key('cashier-more-modal')), findsOneWidget);
        expect(find.byKey(const Key('more-tile-kds')), findsNothing);
        expect(find.byKey(const Key('more-tile-storeInfo')), findsOneWidget);
        expect(tester.takeException(), isNull);

        // When explicit diagnostic callback is wired, KDS tile is available and fires callback
        var kdsTriggered = false;
        await tester.tap(find.byKey(const Key('modal-close-btn')));
        await tester.pumpAndSettle();
        await tester.pumpWidget(
          _buildWorkspace(
            key: const ValueKey('kds-callback-workspace'),
            transport: _liveTransport(),
            permissions: const {'order:view'},
            onOpenKdsDiagnostics: () => kdsTriggered = true,
          ),
        );
        await tester.pumpAndSettle();

        await tester.tap(find.byKey(const Key('cashier-home-tile-more')));
        await tester.pumpAndSettle();
        expect(find.byKey(const Key('more-tile-kds')), findsOneWidget);
        await tester.tap(find.byKey(const Key('more-tile-kds')));
        await tester.pumpAndSettle();
        expect(kdsTriggered, isTrue);
      },
    );

    testWidgets(
      're-opens targeted manage destination on repeated More -> 挂账管理 deep-link (HIGH-03)',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        await tester.pumpWidget(_buildWorkspace(transport: _liveTransport()));
        await tester.pumpAndSettle();

        // First deep-link: 更多 -> 挂账管理
        await tester.tap(find.byKey(const Key('cashier-home-tile-more')));
        await tester.pumpAndSettle();
        await tester.tap(find.byKey(const Key('more-tile-receivable')));
        await tester.pumpAndSettle();

        expect(
          tester
              .widget<SettingsDetailPage>(find.byType(SettingsDetailPage))
              .destination,
          SettingsDestination.receivable,
        );

        // Navigate away inside 门店管理 to 外卖管理
        await tester.tap(find.byKey(const Key('manage-nav-delivery')));
        await tester.pumpAndSettle();
        expect(
          tester
              .widget<SettingsDetailPage>(find.byType(SettingsDetailPage))
              .destination,
          SettingsDestination.delivery,
        );

        // Return Home via < 首页
        await tester.tap(find.byKey(const Key('topbar-home-back-btn')));
        await tester.pumpAndSettle();
        expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);

        // Second deep-link to the exact same destination: 更多 -> 挂账管理
        await tester.tap(find.byKey(const Key('cashier-home-tile-more')));
        await tester.pumpAndSettle();
        await tester.tap(find.byKey(const Key('more-tile-receivable')));
        await tester.pumpAndSettle();

        expect(
          tester
              .widget<SettingsDetailPage>(find.byType(SettingsDetailPage))
              .destination,
          SettingsDestination.receivable,
        );
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'gates fulfillment polling and more-tile-delivery behind order:view permission (MED-01)',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        final transport = _liveTransport();
        final refreshController = StreamController<void>.broadcast();
        addTearDown(refreshController.close);
        Set<String> activePermissions = const {'cashier:operate'};
        late StateSetter updateHostState;

        await tester.pumpWidget(
          StatefulBuilder(
            builder: (context, setHostState) {
              updateHostState = setHostState;
              return _buildWorkspace(
                key: const ValueKey('med01-workspace'),
                transport: transport,
                permissions: activePermissions,
                tableRefreshEvents: refreshController.stream,
              );
            },
          ),
        );
        await tester.pumpAndSettle();

        final beforeRefreshCalls = transport.requests
            .where((r) => r.uri.path == '/cashier/order/list')
            .length;
        // _loadFulfillmentCount() must short-circuit without order:view
        refreshController.add(null);
        await tester.pumpAndSettle();
        final afterRefreshCalls = transport.requests
            .where((r) => r.uri.path == '/cashier/order/list')
            .length;
        expect(afterRefreshCalls, equals(beforeRefreshCalls));

        expect(find.byKey(const Key('topbar-fulfillment-btn')), findsNothing);
        final moreTile = find.byKey(const Key('cashier-home-tile-more'));
        expect(find.descendant(of: moreTile, matching: find.text('3')), findsNothing);

        await tester.tap(moreTile);
        await tester.pumpAndSettle();
        expect(find.byKey(const Key('cashier-more-modal')), findsOneWidget);
        expect(find.byKey(const Key('more-tile-delivery')), findsNothing);
        await tester.tap(find.byKey(const Key('modal-close-btn')));
        await tester.pumpAndSettle();

        // Granting order:view enables fulfillment polling, badge, TopBar button, and more-tile-delivery
        updateHostState(
          () => activePermissions = const {'cashier:operate', 'order:view'},
        );
        await tester.pumpAndSettle();

        expect(
          transport.requests
              .where((r) => r.uri.path == '/cashier/order/list')
              .length,
          greaterThan(afterRefreshCalls),
        );
        expect(find.byKey(const Key('topbar-fulfillment-btn')), findsOneWidget);
        expect(find.descendant(of: moreTile, matching: find.text('3')), findsOneWidget);
        await tester.tap(moreTile);
        await tester.pumpAndSettle();
        expect(find.byKey(const Key('more-tile-delivery')), findsOneWidget);
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'reloads home shift and revenue snapshot when permissions update in-place (MED-02)',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        final transport = _liveTransport();
        Set<String> activePermissions = const {'order:view'};
        late StateSetter updateHostState;

        await tester.pumpWidget(
          StatefulBuilder(
            builder: (context, setHostState) {
              updateHostState = setHostState;
              return _buildWorkspace(
                key: const ValueKey('in-place-perm-workspace'),
                transport: transport,
                permissions: activePermissions,
              );
            },
          ),
        );
        await tester.pumpAndSettle();

        expect(find.textContaining('#24'), findsNothing);
        expect(find.textContaining('12,680'), findsNothing);

        updateHostState(() => activePermissions = _fullPermissions);
        await tester.pumpAndSettle();

        final statusPill = find.byKey(const Key('cashier-home-status-pill'));
        expect(
          find.descendant(of: statusPill, matching: find.textContaining('#24')),
          findsOneWidget,
        );
        expect(
          find.descendant(of: statusPill, matching: find.textContaining('12,680')),
          findsOneWidget,
        );
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'renders mobile translucent TopBar icon buttons at >=36dp without overflow on 390x844 (LOW-01)',
      (tester) async {
        _setViewport(tester, const Size(390, 844));
        await tester.pumpWidget(_buildWorkspace(transport: _liveTransport()));
        await tester.pumpAndSettle();

        final themeBtnSize = tester.getSize(
          find.byKey(const Key('topbar-theme-toggle-btn')),
        );
        final hangBtnSize = tester.getSize(
          find.byKey(const Key('topbar-hang-pool-btn')),
        );
        expect(themeBtnSize.width, greaterThanOrEqualTo(36.0));
        expect(themeBtnSize.height, greaterThanOrEqualTo(36.0));
        expect(hangBtnSize.width, greaterThanOrEqualTo(36.0));
        expect(hangBtnSize.height, greaterThanOrEqualTo(36.0));
        expect(tester.takeException(), isNull);

        await tester.tap(find.byKey(const Key('cashier-home-tile-table')));
        await tester.pumpAndSettle();
        final subThemeBtnSize = tester.getSize(
          find.byKey(const Key('topbar-theme-toggle-btn')),
        );
        expect(subThemeBtnSize.width, greaterThanOrEqualTo(36.0));
        expect(subThemeBtnSize.height, greaterThanOrEqualTo(36.0));
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'restores visible Home and unmounts revoked subpage after shop switch plus in-place permission revocation (CQ HIGH-01)',
      (tester) async {
        _setViewport(tester, const Size(1280, 800));
        final transport = _liveTransport();
        int activeShopId = 2;
        Set<String> activePermissions = _fullPermissions;
        late StateSetter updateHostState;

        await tester.pumpWidget(
          StatefulBuilder(
            builder: (context, setHostState) {
              updateHostState = setHostState;
              return _buildWorkspace(
                key: const ValueKey('revocation-workspace'),
                transport: transport,
                currentShopId: activeShopId,
                permissions: activePermissions,
                onShopChanged: (id) => setHostState(() => activeShopId = id),
              );
            },
          ),
        );
        await tester.pumpAndSettle();

        // 1. Navigate to 账单 (requires cashier:operate)
        await tester.tap(find.byKey(const Key('cashier-home-tile-bills')));
        await tester.pumpAndSettle();
        expect(find.byType(CashierBillPage), findsOneWidget);

        // 2. Switch shop while on 账单 -> _rebindForShopChange clears _visitedSections to [bills]
        updateHostState(() => activeShopId = 3);
        await tester.pumpAndSettle();
        expect(find.byType(CashierBillPage), findsOneWidget);

        // 3. Revoke cashier:operate in-place -> Home MUST mount visibly and CashierBillPage MUST unmount
        updateHostState(() => activePermissions = const {'order:view'});
        await tester.pumpAndSettle();

        expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
        expect(find.byType(CashierBillPage), findsNothing);
        expect(find.byKey(const Key('cashier-home-tile-bills')), findsNothing);
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'renders Home and subpage cleanly without overflow on phone landscape 840x384 (CQ LOW-02)',
      (tester) async {
        _setViewport(tester, const Size(840, 384));
        await tester.pumpWidget(_buildWorkspace(transport: _liveTransport()));
        await tester.pumpAndSettle();

        expect(find.byKey(const Key('cashier-home-grid')), findsOneWidget);
        expect(find.byKey(const Key('cashier-nav-table')), findsNothing);
        expect(tester.takeException(), isNull);

        await tester.tap(find.byKey(const Key('cashier-home-tile-table')));
        await tester.pumpAndSettle();

        expect(find.byKey(const Key('topbar-home-back-btn')), findsOneWidget);
        expect(find.byKey(const Key('cashier-nav-table')), findsNothing);
        expect(tester.takeException(), isNull);
      },
    );
  });

  group('WI-143 POS Home proportional tablet & desktop scaling', () {
    const allTileKeys = <String>[
      'cashier-home-tile-table',
      'cashier-home-tile-ordering',
      'cashier-home-tile-bills',
      'cashier-home-tile-members',
      'cashier-home-tile-dishStatus',
      'cashier-home-tile-shift',
      'cashier-home-tile-report',
      'cashier-home-tile-manage',
      'cashier-home-tile-settings',
      'cashier-home-tile-more',
    ];

    testWidgets(
      'scales 5x2 grid, clock, and labels proportionally on 1024x768 tablet landscape within viewport bounds',
      (tester) async {
        const viewport = Size(1024, 768);
        _setViewport(tester, viewport);
        await tester.pumpWidget(_buildWorkspace(transport: _liveTransport()));
        await tester.pumpAndSettle();

        final rects = <Rect>[];
        for (final keyName in allTileKeys) {
          final finder = find.byKey(Key(keyName));
          expect(finder, findsOneWidget, reason: 'Missing $keyName');
          final rect = tester.getRect(finder);
          expect(rect.left, greaterThanOrEqualTo(0));
          expect(rect.top, greaterThanOrEqualTo(0));
          expect(rect.right, lessThanOrEqualTo(viewport.width));
          expect(rect.bottom, lessThanOrEqualTo(viewport.height));
          rects.add(rect);
        }

        // 5x2 grid: indices 0..4 on row 1, indices 5..9 on row 2
        for (var i = 0; i < 4; i++) {
          expect(rects[i].top, closeTo(rects[i + 1].top, 2.0));
          expect(rects[i].left, lessThan(rects[i + 1].left));
        }
        expect(rects[5].top, greaterThan(rects[0].bottom));
        for (var i = 5; i < 9; i++) {
          expect(rects[i].top, closeTo(rects[i + 1].top, 2.0));
          expect(rects[i].left, lessThan(rects[i + 1].left));
        }

        final tileSize = rects.first.size;
        expect(tileSize.width, greaterThanOrEqualTo(148.0));
        expect(tileSize.height, greaterThanOrEqualTo(152.0));

        final clockText = tester.widget<Text>(
          find.byKey(const Key('cashier-home-clock')),
        );
        expect(clockText.style?.fontSize ?? 0, greaterThanOrEqualTo(38.0));

        final labelText = tester.widget<Text>(
          find.descendant(
            of: find.byKey(const Key('cashier-home-tile-table')),
            matching: find.text('桌台'),
          ),
        );
        expect(labelText.style?.fontSize ?? 0, greaterThanOrEqualTo(16.0));
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'scales 5x2 grid proportionally on 1280x800 POS tablet/register within viewport bounds',
      (tester) async {
        const viewport = Size(1280, 800);
        _setViewport(tester, viewport);
        await tester.pumpWidget(_buildWorkspace(transport: _liveTransport()));
        await tester.pumpAndSettle();

        final rects = <Rect>[];
        for (final keyName in allTileKeys) {
          final finder = find.byKey(Key(keyName));
          expect(finder, findsOneWidget, reason: 'Missing $keyName');
          final rect = tester.getRect(finder);
          expect(rect.left, greaterThanOrEqualTo(0));
          expect(rect.top, greaterThanOrEqualTo(0));
          expect(rect.right, lessThanOrEqualTo(viewport.width));
          expect(rect.bottom, lessThanOrEqualTo(viewport.height));
          rects.add(rect);
        }

        for (var i = 0; i < 4; i++) {
          expect(rects[i].top, closeTo(rects[i + 1].top, 2.0));
          expect(rects[i].left, lessThan(rects[i + 1].left));
        }
        expect(rects[5].top, greaterThan(rects[0].bottom));
        for (var i = 5; i < 9; i++) {
          expect(rects[i].top, closeTo(rects[i + 1].top, 2.0));
          expect(rects[i].left, lessThan(rects[i + 1].left));
        }

        final tileSize = rects.first.size;
        expect(tileSize.width, greaterThanOrEqualTo(170.0));
        expect(tileSize.height, greaterThanOrEqualTo(174.0));
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'uses spacious 3-column layout on 768x1024 tablet portrait with zero overflow',
      (tester) async {
        const viewport = Size(768, 1024);
        _setViewport(tester, viewport);
        await tester.pumpWidget(_buildWorkspace(transport: _liveTransport()));
        await tester.pumpAndSettle();

        final rects = <Rect>[];
        for (final keyName in allTileKeys) {
          final finder = find.byKey(Key(keyName));
          expect(finder, findsOneWidget, reason: 'Missing $keyName');
          final rect = tester.getRect(finder);
          expect(rect.left, greaterThanOrEqualTo(0));
          expect(rect.top, greaterThanOrEqualTo(0));
          expect(rect.right, lessThanOrEqualTo(viewport.width));
          expect(rect.bottom, lessThanOrEqualTo(viewport.height));
          rects.add(rect);
        }

        // 3 columns: positions[0..2] on row 1, positions[3] on row 2
        for (var i = 0; i < 2; i++) {
          expect(rects[i].top, closeTo(rects[i + 1].top, 2.0));
          expect(rects[i].left, lessThan(rects[i + 1].left));
        }
        expect(rects[3].top, greaterThan(rects[0].bottom));

        final tileSize = rects.first.size;
        expect(tileSize.width, greaterThanOrEqualTo(148.0));

        // F-01: TopBar left strip must have zero horizontal clipping/overflow at 768px portrait
        final topBarScrollable = tester.state<ScrollableState>(
          find.descendant(
            of: find.byKey(const Key('topbar-left-scroll')),
            matching: find.byType(Scrollable),
          ),
        );
        expect(topBarScrollable.position.maxScrollExtent, equals(0.0));
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'scales 5x2 grid on 1920x1080 desktop fullscreen with balanced wallpaper margins',
      (tester) async {
        const viewport = Size(1920, 1080);
        _setViewport(tester, viewport);
        await tester.pumpWidget(_buildWorkspace(transport: _liveTransport()));
        await tester.pumpAndSettle();

        final rects = <Rect>[];
        for (final keyName in allTileKeys) {
          final finder = find.byKey(Key(keyName));
          expect(finder, findsOneWidget, reason: 'Missing $keyName');
          final rect = tester.getRect(finder);
          expect(rect.left, greaterThanOrEqualTo(0));
          expect(rect.top, greaterThanOrEqualTo(0));
          expect(rect.right, lessThanOrEqualTo(viewport.width));
          expect(rect.bottom, lessThanOrEqualTo(viewport.height));
          rects.add(rect);
        }

        for (var i = 0; i < 4; i++) {
          expect(rects[i].top, closeTo(rects[i + 1].top, 2.0));
          expect(rects[i].left, lessThan(rects[i + 1].left));
        }
        expect(rects[5].top, greaterThan(rects[0].bottom));
        for (var i = 5; i < 9; i++) {
          expect(rects[i].top, closeTo(rects[i + 1].top, 2.0));
          expect(rects[i].left, lessThan(rects[i + 1].left));
        }

        final tileSize = rects.first.size;
        expect(tileSize.width, greaterThanOrEqualTo(196.0));
        expect(rects.first.left, greaterThanOrEqualTo(180.0));
        expect(
          viewport.width - rects[4].right,
          greaterThanOrEqualTo(180.0),
        );
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'preserves zero overflow and all 8 accessible tiles on 390x844 phone portrait and 840x384 phone landscape',
      (tester) async {
        for (final viewport in const [Size(390, 844), Size(840, 384)]) {
          _setViewport(tester, viewport);
          await tester.pumpWidget(
            _buildWorkspace(
              key: ValueKey('compact-${viewport.width}x${viewport.height}'),
              transport: _liveTransport(),
            ),
          );
          await tester.pumpAndSettle();

          for (final keyName in allTileKeys) {
            final finder = find.byKey(Key(keyName));
            expect(
              finder,
              findsOneWidget,
              reason: 'Missing $keyName at $viewport',
            );
            final rect = tester.getRect(finder);
            expect(rect.left, greaterThanOrEqualTo(0));
            expect(rect.right, lessThanOrEqualTo(viewport.width));
          }
          expect(
            tester.takeException(),
            isNull,
            reason: 'Overflow at $viewport',
          );
        }
      },
    );

    testWidgets(
      'preserves zero TopBar clipping at 768x1024 and retains online cloud capsule on 1024x768, 1280x800, 1920x1080 (F-01)',
      (tester) async {
        for (final viewport in const [
          Size(1024, 768),
          Size(1280, 800),
          Size(1920, 1080),
        ]) {
          _setViewport(tester, viewport);
          await tester.pumpWidget(
            _buildWorkspace(
              key: ValueKey('topbar-wide-${viewport.width}x${viewport.height}'),
              transport: _liveTransport(),
            ),
          );
          await tester.pumpAndSettle();

          expect(
            find.text('云端在线 (12ms)'),
            findsOneWidget,
            reason: 'Cloud status capsule should remain visible at $viewport',
          );
          final scrollable = tester.state<ScrollableState>(
            find.descendant(
              of: find.byKey(const Key('topbar-left-scroll')),
              matching: find.byType(Scrollable),
            ),
          );
          expect(
            scrollable.position.maxScrollExtent,
            equals(0.0),
            reason: 'TopBar left strip should not clip at $viewport',
          );
          expect(tester.takeException(), isNull);
        }
      },
    );

    testWidgets(
      'renders cleanly in ThemeMode.dark across all 6 AC-02 viewports with zero overflow and valid tile bounds (F-03)',
      (tester) async {
        final configs = <(Size size, bool checkVerticalBounds)>[
          (const Size(1024, 768), true),
          (const Size(1280, 800), true),
          (const Size(768, 1024), true),
          (const Size(1920, 1080), true),
          (const Size(390, 844), true),
          (const Size(840, 384), false),
        ];

        for (final (viewport, checkVerticalBounds) in configs) {
          _setViewport(tester, viewport);
          await tester.pumpWidget(
            _buildWorkspace(
              key: ValueKey('dark-${viewport.width}x${viewport.height}'),
              transport: _liveTransport(),
              themeMode: ThemeMode.dark,
            ),
          );
          await tester.pumpAndSettle();

          expect(
            find.byKey(const Key('cashier-home-grid')),
            findsOneWidget,
            reason: 'Missing home grid in dark mode at $viewport',
          );
          for (final keyName in allTileKeys) {
            final finder = find.byKey(Key(keyName));
            expect(
              finder,
              findsOneWidget,
              reason: 'Missing $keyName in dark mode at $viewport',
            );
            final rect = tester.getRect(finder);
            expect(rect.left, greaterThanOrEqualTo(0));
            expect(rect.right, lessThanOrEqualTo(viewport.width));
            if (checkVerticalBounds) {
              expect(rect.top, greaterThanOrEqualTo(0));
              expect(rect.bottom, lessThanOrEqualTo(viewport.height));
            }
          }
          expect(
            tester.takeException(),
            isNull,
            reason: 'Overflow or layout exception in dark mode at $viewport',
          );
        }
      },
    );
  });
}

Widget _buildWorkspace({
  Key? key,
  required FakeHttpTransport transport,
  int currentShopId = 2,
  Set<String> permissions = _fullPermissions,
  ThemeMode themeMode = ThemeMode.light,
  ValueChanged<ThemeMode>? onThemeModeChanged,
  ValueChanged<int>? onShopChanged,
  VoidCallback? onOpenKdsDiagnostics,
  CashierHomeWallpaperConfig? initialWallpaperConfig,
  Stream<void>? tableRefreshEvents,
}) {
  return MaterialApp(
    theme: CashierAppTheme.light(),
    darkTheme: CashierAppTheme.dark(),
    themeMode: themeMode,
    home: CashierWorkspace(
      key: key,
      client: AdminApiClient(
        baseUrl: 'https://example.test',
        transport: transport,
        token: 'token',
        shopId: currentShopId,
      ),
      permissions: permissions,
      shops: const [
        ShopSummary(id: 2, code: 'LF001', name: '松源海鲜街总店'),
        ShopSummary(id: 3, code: 'LF002', name: '江门分店'),
      ],
      currentShopId: currentShopId,
      storeName: currentShopId == 2 ? '松源海鲜街总店' : '江门分店',
      currentRealName: '张晓峰',
      currentWorkNo: '0801',
      themeMode: themeMode,
      onThemeModeChanged: onThemeModeChanged,
      onOpenKdsDiagnostics: onOpenKdsDiagnostics,
      initialWallpaperConfig: initialWallpaperConfig,
      tableRefreshEvents: tableRefreshEvents,
      onShopChanged: onShopChanged ?? (_) {},
      onLogout: () {},
      onTableSelected: (_) async {},
      onPickupOrder: () async {},
      kdsAvailable: true,
    ),
  );
}

FakeHttpTransport _liveTransport() => FakeHttpTransport({
  'GET /cashier/table/statusMap': jsonEncode({
    'code': 200,
    'data': {
      'list': [
        for (var i = 1; i <= 8; i++)
          {'id': i, 'number': '$i', 'status': 1, 'people_count': 4, 'amount': 120},
        for (var i = 9; i <= 14; i++)
          {'id': i, 'number': '$i', 'status': 0, 'people_count': 4, 'amount': 0},
      ],
    },
  }),
  'GET /admin/table/status': jsonEncode({
    'code': 200,
    'data': {
      'tableList': [
        for (var i = 1; i <= 8; i++)
          {'id': i, 'number': '$i', 'status': 1, 'people_count': 4, 'amount': 120},
        for (var i = 9; i <= 14; i++)
          {'id': i, 'number': '$i', 'status': 0, 'people_count': 4, 'amount': 0},
      ],
    },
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
        'phone': '0431-88886666',
        'address': '松源海鲜街 88 号一楼临街商铺',
      },
      'businessHours': [
        {'start': '10:00', 'end': '23:30'},
      ],
      'businessDays': [1, 2, 3, 4, 5, 6, 7],
    },
  }),
  'GET /admin/settings/overview': jsonEncode({
    'code': 0,
    'shopId': 2,
    'modules': <Object?>[],
  }),
  'GET /admin/receivables/accounts': jsonEncode({
    'code': 200,
    'data': {'items': <Object?>[]},
  }),
  'GET /admin/receivables/aging': jsonEncode({
    'code': 200,
    'data': {'aging': <String, Object?>{}},
  }),
  'GET /admin/receivables/claims': jsonEncode({
    'code': 200,
    'data': {'items': <Object?>[]},
  }),
  'GET /cashier/order/today': jsonEncode({
    'code': 0,
    'list': [
      {
        'id': 42,
        'order_no': 'ORD-42',
        'table_number': '1',
        'transac_status': 'unsettled',
      },
    ],
  }),
});

void _setViewport(WidgetTester tester, Size size) {
  tester.view.physicalSize = size;
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
}
