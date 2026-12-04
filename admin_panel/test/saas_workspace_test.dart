import 'dart:convert';
import 'dart:typed_data';

import 'package:admin_panel_flutter/src/app/app_shell.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/app_state.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'package:admin_panel_flutter/src/features/saas/data/saas_api.dart';
import 'package:admin_panel_flutter/src/features/saas/presentation/saas_settings.dart';
import 'package:admin_panel_flutter/src/features/saas/presentation/saas_workspace.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

const _tenant = {
  'tenantId': 7,
  'name': '西桥餐饮',
  'status': 'ACTIVE',
  'roleCode': 'OWNER',
};
const _store = {
  'id': 12,
  'tenantId': 7,
  'name': '沿江店',
  'timezone': 'Asia/Shanghai',
  'settleTime': '06:00',
};

void main() {
  test(
    'uploads XLSX bytes, keeps explicit role null, and scopes requests independently from POS',
    () async {
      final transport = _SaasTransport();
      final api = _api(transport);

      expect((await api.roster()).stores.single.id, 12);
      await api.command(
        'POST',
        '/tenants/7/stores/12/analytics/imports/excel',
        query: {'from': '2025-06-01', 'through': '2025-06-03'},
        bytes: Uint8List.fromList([0x50, 0x4b, 0x03, 0x04, 0xff]),
        contentType: SaasApi.excelType,
      );
      await api.post('/roles/assign', {
        'tenantId': 7,
        'memberAdminId': 31,
        'roleId': null,
      });
      final excel = transport.requests[2];
      expect(excel.method, 'POST');
      expect(excel.uri.queryParameters, {
        'from': '2025-06-01',
        'through': '2025-06-03',
      });
      expect(excel.headers['Content-Type'], SaasApi.excelType);
      expect(excel.body, isNull);
      expect(excel.bytes, [0x50, 0x4b, 0x03, 0x04, 0xff]);
      expect(transport.requests[3].json, {
        'tenantId': 7,
        'memberAdminId': 31,
        'roleId': null,
      });
      expect(
        transport.requests.every(
          (request) => !request.headers.containsKey('X-Shop-Id'),
        ),
        isTrue,
      );
      expect(
        transport.requests.every(
          (request) =>
              request.headers['Authorization'] == 'Bearer isolated-token',
        ),
        isTrue,
      );
    },
  );

  for (final size in const [Size(1280, 900), Size(1024, 768), Size(390, 844)]) {
    testWidgets(
      'workspace navigation fits ${size.width.toInt()}×${size.height.toInt()}',
      (tester) async {
        _viewport(tester, size);
        final transport = _SaasTransport();
        await _openWorkspace(tester, transport);

        expect(find.text('沿江店'), findsOneWidget);
        expect(find.text('分析门店'), findsOneWidget);
        expect(find.text('未返回可访问门店'), findsNothing);
        for (final area in ['日报周报', '成员与角色', '订阅账单', '租户设置', '数据与分析']) {
          await tester.tap(find.text(area));
          await tester.pumpAndSettle();
          expect(tester.takeException(), isNull, reason: area);
        }
        if (size.width == 390) {
          await tester.tap(find.byTooltip('切换侧栏'));
          await tester.pumpAndSettle();
          expect(find.byType(Drawer), findsOneWidget);
        }
      },
    );
  }

  testWidgets(
    'scheduled settings save authoritative values and permissions gate restricted controls',
    (tester) async {
      final owner = _SaasTransport();
      await _openWorkspace(tester, owner);
      await tester.tap(find.text('日报周报'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('编辑报告计划'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('保存'));
      await tester.pumpAndSettle();
      final update = owner.requests.singleWhere(
        (request) => request.method == 'PUT',
      );
      expect(
        update.uri.path,
        '/admin/me/saas/tenants/7/stores/12/scheduled-reports/settings',
      );
      expect(update.json, {
        'dailyEnabled': true,
        'weeklyEnabled': false,
        'weekStartsOn': 1,
        'delayMinutes': 45,
      });
      expect(find.text('自动报告设置已保存。'), findsOneWidget);

      await tester.pumpWidget(const SizedBox.shrink());
      final limited = _SaasTransport(
        tenant: {
          ..._tenant,
          'roleCode': 'MEMBER',
          'permissions': ['VIEW'],
        },
      );
      await _openWorkspace(tester, limited);
      expect(find.text('收到的邀请'), findsOneWidget);
      expect(find.text('自定义角色'), findsNothing);
      expect(find.text('数据与分析'), findsNothing);
      expect(find.text('订阅账单'), findsNothing);
      expect(find.text('日报周报'), findsNothing);
      expect(
        limited.requests.any((request) => request.uri.path.endsWith('/roles')),
        isFalse,
      );
    },
  );

  testWidgets(
    'suspended owner retains export and billing history with deletion rejected by the server',
    (tester) async {
      _viewport(tester, const Size(1024, 768));
      final transport = _SaasTransport(
        tenant: {..._tenant, 'status': 'SUSPENDED'},
      );
      await _openWorkspace(tester, transport);
      expect(find.text('数据与分析'), findsNothing);
      expect(find.text('订阅账单'), findsOneWidget);
      await tester.tap(find.text('租户设置'));
      await tester.pumpAndSettle();
      expect(find.text('导出数据'), findsOneWidget);
      final delete = find.widgetWithText(OutlinedButton, '删除租户');
      await tester.scrollUntilVisible(
        delete,
        100,
        scrollable: find.descendant(
          of: find.byType(SaasSettingsPane),
          matching: find.byType(Scrollable),
        ),
      );
      await tester.tap(delete);
      await tester.pumpAndSettle();
      await tester.enterText(find.byType(TextFormField), 'DELETE 7');
      await tester.tap(find.text('确认删除'));
      await tester.pumpAndSettle();
      expect(transport.requests.last.json, {
        'tenantId': 7,
        'confirmation': 'DELETE 7',
      });
      expect(find.text('存在待核对账单，请先完成处理'), findsOneWidget);
      expect(find.text('租户已删除。'), findsNothing);
    },
  );
}

void _viewport(WidgetTester tester, Size size) {
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = size;
  addTearDown(tester.view.resetDevicePixelRatio);
  addTearDown(tester.view.resetPhysicalSize);
}

SaasApi _api(_SaasTransport transport) => SaasApi(
  AdminApiClient(
    baseUrl: 'https://isolated.example',
    transport: transport,
    token: 'isolated-token',
    shopId: 992,
  ),
);

Future<void> _openWorkspace(
  WidgetTester tester,
  _SaasTransport transport,
) async {
  final api = _api(transport);
  await tester.pumpWidget(
    MaterialApp(
      home: AppShell(
        appState: AppState(),
        groups: [
          ShellPageGroup(
            title: '分析租户',
            icon: Icons.business_outlined,
            pages: [
              ShellPage(
                title: '租户工作台',
                icon: Icons.insights_outlined,
                requiredPermission: 'public',
                tenantScoped: true,
                builder: (_) => SaasWorkspace(api: api),
              ),
            ],
          ),
        ],
      ),
    ),
  );
  await tester.pumpAndSettle();
}

class _Request {
  _Request(this.method, this.uri, this.headers, this.body, this.bytes);
  final String method;
  final Uri uri;
  final Map<String, String> headers;
  final String? body;
  final List<int>? bytes;

  Object? get json => jsonDecode(body ?? utf8.decode(bytes ?? const []));
}

class _SaasTransport implements HttpTransport {
  _SaasTransport({this.tenant = _tenant});
  final SaasRow tenant;
  final requests = <_Request>[];

  @override
  Future<HttpResponseData> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    String? body,
    List<int>? bodyBytes,
  }) async {
    requests.add(_Request(method, uri, headers, body, bodyBytes));
    final path = uri.path.replaceFirst('/admin/me/saas', '');
    final response = switch (path) {
      '/tenants' => {
        'list': [tenant],
      },
      '/stores' => {
        'list': [_store],
      },
      '/lifecycle/members' || '/lifecycle/invitations' => {
        'page': {'rows': []},
      },
      '/roles' => {'list': []},
      '/billing/plans' => {'paymentConfigured': false, 'plans': []},
      '/billing/orders' => {'orders': []},
      '/billing/entitlement' => {
        'entitlement': {
          'state': 'FREE',
          'importRemaining': 0,
          'aiRemaining': 0,
        },
      },
      '/lifecycle/delete' => {'code': 409, 'msg': '存在待核对账单，请先完成处理'},
      '/tenants/7/stores/12/analytics/pos-binding' => {
        'data': {'bound': false, 'active': false},
      },
      '/tenants/7/stores/12/scheduled-reports' => {
        'data': {'rows': []},
      },
      '/tenants/7/stores/12/scheduled-reports/settings' => {
        'data': {
          'dailyEnabled': true,
          'weeklyEnabled': false,
          'weekStartsOn': 1,
          'delayMinutes': 45,
        },
      },
      _ => <String, Object?>{},
    };
    return HttpResponseData(
      statusCode: 200,
      body: jsonEncode({'code': 0, ...response}),
    );
  }
}
