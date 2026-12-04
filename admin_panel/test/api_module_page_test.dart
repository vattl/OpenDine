import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/api_contract.dart';
import 'package:admin_panel_flutter/src/features/common/presentation/api_module_page.dart';
import 'fake_http_transport.dart';

void main() {
  testWidgets('ApiModulePage renders business view, switches view mode, and opens details', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(1280, 1024);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);

    final client = AdminApiClient(
      baseUrl: 'https://api.test',
      transport: FakeHttpTransport({
        'POST /admin/dish/list': '''
        {
          "code": 200,
          "data": {
            "total": 2,
            "records": [
              {
                "id": 1,
                "name": "招牌烤五花肉",
                "unitprice": 38.00,
                "onsale": true,
                "sold_out": false,
                "category_name": "烧烤系列"
              },
              {
                "id": 2,
                "name": "冰镇杨梅汁",
                "unitprice": 12.00,
                "onsale": false,
                "sold_out": true,
                "category_name": "酒水饮料"
              }
            ]
          }
        }
        ''',
      }),
    );

    final actions = [
      const ApiModuleAction(
        label: '菜品列表',
        endpoint: AdminEndpoint(
          method: 'POST',
          path: '/admin/dish/list',
          permissionCode: 'dish:manage',
        ),
        defaultBody: {'pageNum': 1, 'pageSize': 20},
      ),
      const ApiModuleAction(
        label: '新增菜品',
        endpoint: AdminEndpoint(
          method: 'POST',
          path: '/admin/dish/save',
          permissionCode: 'dish:manage',
        ),
        defaultBody: {'name': '测试菜品', 'unitprice': 25.0},
      ),
    ];

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: ApiModulePage.scoped(
            title: '菜品维护',
            description: '菜品基础档案与库存维护',
            currentShopId: 1,
            storeName: '测试分店',
            client: client,
            actions: actions,
          ),
        ),
      ),
    );

    await tester.pumpAndSettle();

    // Verify Hero title & shop name
    expect(find.text('菜品维护'), findsOneWidget);
    expect(find.text('测试分店'), findsOneWidget);
    expect(find.text('POST /admin/dish/list'), findsOneWidget);

    // Verify Action tabs
    expect(find.text('菜品列表'), findsOneWidget);
    expect(find.text('新增菜品'), findsOneWidget);

    // Verify Table view data rendering
    expect(find.text('招牌烤五花肉'), findsOneWidget);
    expect(find.text('冰镇杨梅汁'), findsOneWidget);
    expect(find.text('￥38.00'), findsOneWidget);
    expect(find.text('￥12.00'), findsOneWidget);

    // Switch to Card Grid view
    await tester.tap(find.byTooltip('卡片网格视图'));
    await tester.pumpAndSettle();

    expect(find.text('招牌烤五花肉'), findsOneWidget);
    expect(find.text('#1'), findsOneWidget);

    // Open detail modal
    await tester.tap(find.text('详情').first);
    await tester.pumpAndSettle();

    expect(find.text('记录详情 #1'), findsOneWidget);
    expect(find.text('业务属性'), findsOneWidget);
    expect(find.text('原始 JSON'), findsOneWidget);

    // Close detail modal
    await tester.tap(find.text('关闭'));
    await tester.pumpAndSettle();

    // Toggle Advanced JSON mode
    await tester.tap(find.text('调试/JSON'));
    await tester.pumpAndSettle();

    expect(find.text('高级请求参数 (JSON 模式)'), findsOneWidget);
    expect(find.text('Body JSON (请求体)'), findsOneWidget);
  });
}
