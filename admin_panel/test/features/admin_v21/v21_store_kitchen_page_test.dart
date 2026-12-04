import 'dart:convert';

import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/app_state.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/admin_v21_theme.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_store_kitchen_page.dart';
import 'package:admin_panel_flutter/src/features/auth/domain/auth_models.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

class _StoreKitchenStubTransport implements HttpTransport {
  @override
  Future<HttpResponseData> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    String? body,
    List<int>? bodyBytes,
  }) async {
    final path = uri.path;
    Object respBody = {'code': 0, 'data': {}};

    if (path.contains('/settings/store')) {
      respBody = {
        'code': 0,
        'version': 3,
        'source': 'SHOP',
        'basic': {
          'id': 1,
          'shopId': 1,
          'name': '春熙路旗舰店',
          'code': '1001',
          'phone': '13800138000',
          'address': '成都市锦江区春熙路88号',
          'openTime': '09:00',
          'closeTime': '23:30',
          'status': 1,
          'settleTime': '04:00',
          'shiftRequired': 1,
          'settleRequired': 1,
          'wechatQrConfigured': true,
          'alipayQrConfigured': true,
          'offlineCollectWechatImagePath':
              '/image/offline-collect/shop_1_wechat.png',
          'offlineCollectAlipayImagePath':
              '/image/offline-collect/shop_1_alipay.png',
        },
        'businessHours': [
          {'open': '09:00', 'close': '23:30'},
        ],
        'businessDays': [1, 2, 3, 4, 5, 6, 7],
      };
    } else if (path.contains('/announcement') || path.contains('/notice')) {
      respBody = {
        'code': 0,
        'items': [
          {
            'id': 1,
            'title': '营业高峰温馨公告',
            'content': '<p>欢迎光临春熙路旗舰店</p>',
            'status': 1,
            'sort': 1,
          },
        ],
      };
    } else if (path.contains('/kds/config')) {
      respBody = {
        'code': 0,
        'config': {
          'enable_prep_workflow': 1,
          'serve_print_enabled': 1,
          'kds_pin': '888666',
        },
      };
    } else if (path.contains('/takeout') || path.contains('/delivery')) {
      respBody = {
        'code': 0,
        'items': [
          {
            'order_no': 'ORD20261204001',
            'dispatch_status': 'DELIVERING',
            'zsq_rider_name': '张师傅',
            'zsq_rider_phone': '13900001111',
            'updated_at': '2026-12-04 12:30:00',
          },
        ],
      };
    } else if (path.contains('/kds/devices') || path.contains('/kds/device')) {
      respBody = {
        'code': 0,
        'list': [
          {
            'shop_id': 1,
            'device_code': 'KDS-MAIN-01',
            'device_name': '后厨烤台总屏',
            'screen_tag': 'workflow_board',
            'screen_tags': ['meat_grill', 'seafood_special'],
            'enabled': 1,
          },
        ],
      };
    } else if (path.contains('/printing/devices')) {
      respBody = {
        'code': 0,
        'total': 3,
        'page': 1,
        'pageSize': 20,
        'items': [
          {
            'id': 11,
            'name': '前台收银机',
            'vendor': '飞鹅云',
            'transport': 'CLOUD',
            'sn': '930011223',
            'paperSize': '80mm',
            'copies': 1,
            'online': true,
            'enabled': true,
            'isDefault': true,
          },
          {
            'id': 12,
            'name': '后厨烧烤分单机',
            'vendor': '飞鹅云',
            'transport': 'CLOUD',
            'sn': '930011224',
            'paperSize': '80mm',
            'copies': 1,
            'online': true,
            'enabled': true,
          },
          {
            'id': 13,
            'name': '传菜台标签机',
            'vendor': '佳博',
            'transport': 'LAN',
            'ip': '192.168.1.201',
            'paperSize': '58mm',
            'copies': 1,
            'online': true,
            'enabled': true,
          },
        ],
      };
    } else if (path.contains('/printing/templates')) {
      respBody = {
        'code': 0,
        'items': [
          {
            'id': 1,
            'templateCode': 'STD_80',
            'templateName': '标准收银小票 80mm',
            'scenario': 'ORDER',
            'paperSize': '80mm',
            'isSystem': true,
            'isDefault': true,
            'version': 1,
          },
          {
            'id': 2,
            'templateCode': 'KITCHEN_80',
            'templateName': '后厨烧烤分单 80mm',
            'scenario': 'KITCHEN',
            'paperSize': '80mm',
            'isSystem': true,
            'isDefault': true,
            'version': 1,
          },
        ],
      };
    } else if (path.contains('/subscribe')) {
      respBody = {
        'code': 0,
        'data': [
          {
            'id': 1,
            'sceneCode': 'ORDER_PICKUP',
            'title': '取餐通知',
            'templateId': 'wx_tpl_001',
            'triggerPoint': 'SUBMIT_ORDER',
            'isActive': 1,
          },
          {
            'id': 2,
            'sceneCode': 'ORDER_DELIVERY',
            'title': '骑手配送通知',
            'templateId': 'wx_tpl_002',
            'triggerPoint': 'PAY_SUCCESS',
            'isActive': 1,
          },
          {
            'id': 3,
            'sceneCode': 'COUPON_EXPIRING',
            'title': '优惠券到期提醒',
            'templateId': 'wx_tpl_003',
            'triggerPoint': 'PAY_SUCCESS',
            'isActive': 1,
          },
        ],
      };
    } else if (path.contains('/app/versions') || path.contains('/app-version')) {
      respBody = {
        'code': 0,
        'data': [
          {
            'id': 1,
            'platform': 'windows',
            'channel': 'pos',
            'latestVersion': '2.1.0',
            'minSupported': '2.0.0',
            'forceUpdate': false,
            'enabled': true,
            'downloadUrl': 'https://example.com/pos.exe',
          },
          {
            'id': 2,
            'platform': 'android',
            'channel': 'kds',
            'latestVersion': '2.1.0',
            'minSupported': '2.0.0',
            'forceUpdate': false,
            'enabled': true,
            'downloadUrl': 'https://example.com/kds.apk',
          },
          {
            'id': 3,
            'platform': 'ios',
            'channel': 'mobile',
            'latestVersion': '2.1.0',
            'minSupported': '2.0.0',
            'forceUpdate': false,
            'enabled': true,
            'downloadUrl': 'https://example.com/app.ipa',
          },
        ],
      };
    } else if (path.contains('/auto-accept')) {
      respBody = {
        'code': 0,
        'data': {'enabled': true},
      };
    } else if (path.contains('/test-data')) {
      respBody = {'code': 0, 'items': []};
    } else if (path.contains('/audit') || path.contains('/log')) {
      respBody = {
        'code': 0,
        'total': 1,
        'page': 1,
        'pageSize': 20,
        'items': [
          {
            'id': 901,
            'createdAt': '2026-12-04 12:00:00',
            'module': 'STORE',
            'category': 'CONFIG',
            'action': 'UPDATE_STORE_PROFILE',
            'targetId': 'shop:1',
            'operatorName': '店长王姐',
            'shopName': '春熙路旗舰店',
            'result': 'SUCCESS',
          },
        ],
      };
    }

    return HttpResponseData(
      statusCode: 200,
      headers: const {'content-type': 'application/json'},
      body: jsonEncode(respBody),
    );
  }
}

AppState _createSuperAppState() {
  final state = AppState(initialBaseUrl: 'http://localhost:8080');
  state.applySession(
    const LoginSession(
      token: 'test-token',
      scope: 'ALL',
      adminId: 1,
      actorName: 'superadmin',
      displayName: '超级管理员',
      isSuperAdmin: true,
      permissions: {
        'admin:super',
        'admin:manage',
        'shop:manage',
        'store:manage',
        'settings:view',
        'settings:manage',
        'order:view',
        'order:config',
        'kds:config',
        'printing:view',
        'printing:manage',
        'printer:manage',
        'notifications:view',
        'notifications:manage',
        'log:view',
        'audit:read',
      },
      shops: [ShopSummary(id: 1, name: '春熙路旗舰店', code: 'SHOP-01')],
    ),
  );
  return state;
}

void main() {
  testWidgets(
    'V21StoreKitchenPage spans full left-to-right width across all 5 L2 tabs on 1680x980 widescreen',
    (tester) async {
      tester.view.physicalSize = const Size(1680, 980);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);

      final transport = _StoreKitchenStubTransport();
      final client = AdminApiClient(
        baseUrl: 'http://localhost:8080',
        transport: transport,
        token: 'test-token',
        shopId: 1,
      );
      final appState = _createSuperAppState();

      await tester.pumpWidget(
        MaterialApp(
          theme: V21Colors.buildTheme(Brightness.light),
          home: Scaffold(
            body: V21StoreKitchenPage(
              appState: appState,
              client: client,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);

      // 1) Tab 0: 店铺资料 — L2 tab bar and store card span edge-to-edge
      final l2BarRect = tester.getRect(find.byType(V21L2TabBar));
      expect(l2BarRect.left, 0.0);
      expect(l2BarRect.right, 1680.0);

      // Embedded SettingsDetailPage omits redundant 52px '当前门店' header
      expect(find.text('当前门店'), findsNothing);

      // Store info save bar & card fill full width (1680 - 40 padding = 1640)
      final storeHeaderFinder = find.ancestor(
        of: find.text('生产店铺配置'),
        matching: find.byType(Container),
      );
      expect(tester.getSize(storeHeaderFinder.first).width, greaterThanOrEqualTo(1620));

      // Switch to 店铺公告 and verify side-by-side dual-pane layout fills width
      await tester.tap(find.text('店铺公告'));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      expect(find.text('发布与展示排期'), findsOneWidget);
      final publishBtnRect = tester.getRect(
        find.byKey(const Key('settings-store-publish-notice')),
      );
      // Right-hand publish pane extends near the right edge (> 1580px)
      expect(publishBtnRect.right, greaterThan(1580));

      // Switch to 营业日 and verify side-by-side cards reach right edge
      await tester.tap(find.text('营业日'));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      final forceFlowSwitchRect = tester.getRect(
        find.byKey(const Key('store-shift-required-switch')),
      );
      expect(forceFlowSwitchRect.right, greaterThan(1580));

      // 2) Tab 1: KDS 后厨与设备 — Realtime KPI + 2-column & KDS Devices DataTable
      await tester.tap(find.text('KDS 后厨与设备'));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      expect(find.byKey(const Key('realtime-prep-workflow-switch')), findsOneWidget);
      final deliveryTableRect = tester.getRect(find.byType(DataTable));
      expect(deliveryTableRect.right, greaterThan(1600));

      await tester.tap(find.text('KDS 设备与档口绑定'));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      final kdsDeviceTableRect = tester.getRect(find.byType(DataTable));
      expect(kdsDeviceTableRect.left, lessThanOrEqualTo(24));
      expect(kdsDeviceTableRect.right, greaterThanOrEqualTo(1656));

      // 3) Tab 2: 打印设备与模板 — Full-width 4-column device grid
      await tester.tap(find.text('打印设备与模板'));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      final printerGridRect = tester.getRect(find.byType(GridView));
      expect(printerGridRect.left, lessThanOrEqualTo(28));
      expect(printerGridRect.right, greaterThanOrEqualTo(1652));

      // 4) Tab 3: 通知与版本发布 — Subscribe cards & 3-column version policy grid
      await tester.tap(find.text('通知与版本发布'));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      final thirdNotifCardRect = tester.getRect(
        find.text('优惠券到期提醒').first,
      );
      expect(thirdNotifCardRect.left, greaterThan(1050));

      await tester.tap(find.text('客户端版本发布'));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      final versionGridRect = tester.getRect(find.byType(GridView));
      expect(versionGridRect.left, lessThanOrEqualTo(28));
      expect(versionGridRect.right, greaterThanOrEqualTo(1652));

      // 5) Tab 4: 营业规则与审计 — Top strip & Operation Log Table span edge-to-edge
      await tester.tap(find.text('营业规则与审计'));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      final logTableRect = tester.getRect(find.byType(Table).first);
      expect(logTableRect.left, lessThanOrEqualTo(28));
      expect(logTableRect.right, greaterThanOrEqualTo(1652));
    },
  );
}
