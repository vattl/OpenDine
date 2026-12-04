import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/saas_workspace/data/saas_workspace_repository.dart';
import 'package:admin_panel_flutter/src/features/saas_workspace/presentation/saas_advisor_page.dart';

class _FakeAdvisorRepo extends SaasWorkspaceRepository {
  _FakeAdvisorRepo() : super(null);

  bool diagnosed = false;
  String? feedback;

  @override
  Future<List<Map<String, dynamic>>> loadAiReports({int? saasStoreId}) async {
    return [
      {
        'id': 12,
        'reportType': 'ON_DEMAND',
        'status': 'COMPLETED',
        'findingsCount': 1,
        'feedbackStatus': feedback ?? 'NONE',
        'reportJson': jsonEncode({
          'headline': '共检测到 1 项经营异常信号，均已关联可追溯指标。',
          'findings': [
            {
              'ruleCode': 'REFUND_SPIKE',
              'severity': 'HIGH',
              'metricId': 'refund_rate_pct',
              'fact': '周期内退款率达 8.5%',
              'hypothesis': '高峰出餐延迟',
              'recommendedAction': '复盘 KDS 超时工单',
            },
          ],
        }),
      },
    ];
  }

  @override
  Future<Map<String, dynamic>> runAiDiagnosis({
    int? saasStoreId,
    String reportType = 'ON_DEMAND',
    String? fromDate,
    String? toDate,
  }) async {
    diagnosed = true;
    return {'cached': false};
  }

  @override
  Future<Map<String, dynamic>> submitAiFeedback({
    required int reportId,
    required String feedbackStatus,
    String? feedbackNote,
  }) async {
    feedback = feedbackStatus;
    return {'id': reportId, 'feedbackStatus': feedbackStatus};
  }
}

void main() {
  testWidgets('renders AI diagnosis findings and submits feedback', (tester) async {
    final repo = _FakeAdvisorRepo();
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(body: SaasAdvisorPage(repository: repo)),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('AI 经营参谋工作台'), findsOneWidget);
    expect(find.textContaining('REFUND_SPIKE'), findsOneWidget);
    expect(find.textContaining('事实：周期内退款率达 8.5%'), findsOneWidget);

    await tester.tap(find.text('立即执行 AI 诊断'));
    await tester.pumpAndSettle();
    expect(repo.diagnosed, isTrue);

    await tester.tap(find.text('有帮助'));
    await tester.pumpAndSettle();
    expect(repo.feedback, 'HELPFUL');
  });
}
