import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/cashier_shell/presentation/cashier_tokens.dart';
import 'package:admin_panel_flutter/src/features/saas_workspace/data/saas_workspace_repository.dart';
import 'package:admin_panel_flutter/src/features/saas_workspace/presentation/saas_workspace_page.dart';

class _FakeSaasWorkspaceRepository extends SaasWorkspaceRepository {
  _FakeSaasWorkspaceRepository() : super(null);

  bool cancelled = false;
  bool noticeRead = false;
  String? createdPlan;

  @override
  Future<Map<String, dynamic>> loadBusinessDayDashboard({
    int? shopId,
    int? saasStoreId,
    String? date,
  }) async {
    return {
      'saasStoreId': 100,
      'planCode': 'FREE',
      'settleTime': '06:00',
      'historyAnalyticsAllowed': false,
      'overview': {
        'netAmount': 12840.5,
        'orderCount': 168,
        'avgOrderAmount': 76.43,
        'refundAmount': 186.0,
      },
    };
  }

  @override
  Future<Map<String, dynamic>> loadEntitlements() async {
    return {
      'planCode': 'FREE',
      'quotas': {'ai.diagnosis.run': 0, 'ai.chat.use': 0, 'data.import.csv': 0},
      'usage': <String, dynamic>{},
    };
  }

  @override
  Future<List<Map<String, dynamic>>> loadPlans() async {
    return [
      {
        'planCode': 'FREE',
        'name': '基础免费版',
        'description': '永久免费核心收银',
        'monthlyPriceFen': 0,
        'yearlyPriceFen': 0,
      },
      {
        'planCode': 'PRO',
        'name': '专业经营版',
        'description': '解锁多日趋势与毛利分析',
        'monthlyPriceFen': 5900,
        'yearlyPriceFen': 59000,
      },
    ];
  }

  @override
  Future<List<Map<String, dynamic>>> loadBillingOrders() async {
    return [
      {
        'orderNo': 'SB202611150001',
        'planCode': 'PRO',
        'billingCycle': 'MONTHLY',
        'amountFen': 5900,
        'status': cancelled ? 'CANCELLED' : 'CREATED',
      },
    ];
  }

  @override
  Future<Map<String, dynamic>> createBillingOrder({
    required String planCode,
    required String billingCycle,
    int? saasStoreId,
    String? idempotencyKey,
  }) async {
    createdPlan = planCode;
    return {
      'order': {'orderNo': 'SB_NEW_001', 'planCode': planCode},
    };
  }

  @override
  Future<Map<String, dynamic>> cancelBillingOrder(String orderNo) async {
    cancelled = true;
    return {
      'order': {'orderNo': orderNo, 'status': 'CANCELLED'},
    };
  }

  @override
  Future<List<Map<String, dynamic>>> loadNotices({bool unreadOnly = false}) async {
    return [
      {
        'id': 101,
        'title': '订阅即将到期提醒',
        'content': '请及时续费',
        'isRead': noticeRead ? 1 : 0,
      },
    ];
  }

  @override
  Future<Map<String, dynamic>> markNoticeRead(int noticeId) async {
    noticeRead = true;
    return {
      'notice': {'id': noticeId, 'isRead': 1},
    };
  }
}

Widget _wrap(Widget child) {
  return MaterialApp(
    theme: ThemeData.light().copyWith(extensions: [CashierTokens.light]),
    home: Scaffold(body: child),
  );
}

void main() {
  testWidgets('renders dashboard KPIs, plans purchase and billing cancel/notice read', (tester) async {
    final repo = _FakeSaasWorkspaceRepository();
    String? navigatedTo;

    await tester.pumpWidget(_wrap(SaasWorkspacePage(
      repository: repo,
      section: 'dashboard',
      onNavigateSection: (s) => navigatedTo = s,
    )));
    await tester.pumpAndSettle();

    expect(find.text('¥12840.50'), findsOneWidget);
    expect(find.text('168 单'), findsOneWidget);
    await tester.tap(find.text('查看套餐'));
    expect(navigatedTo, 'plans');

    // Plans section -> create PRO order
    await tester.pumpWidget(_wrap(SaasWorkspacePage(
      repository: repo,
      section: 'plans',
      onNavigateSection: (s) => navigatedTo = s,
    )));
    await tester.pumpAndSettle();

    expect(find.text('专业经营版'), findsOneWidget);
    await tester.tap(find.text('购买 PRO'));
    await tester.pumpAndSettle();
    expect(repo.createdPlan, 'PRO');
    expect(navigatedTo, 'billing');

    // Billing & notices section -> cancel order & mark notice read
    await tester.pumpWidget(_wrap(SaasWorkspacePage(
      repository: repo,
      section: 'billing',
    )));
    await tester.pumpAndSettle();

    expect(find.text('SB202611150001 · PRO (MONTHLY)'), findsOneWidget);
    await tester.tap(find.text('取消账单'));
    await tester.pumpAndSettle();
    expect(repo.cancelled, isTrue);

    await tester.tap(find.text('标为已读'));
    await tester.pumpAndSettle();
    expect(repo.noticeRead, isTrue);
  });
}

