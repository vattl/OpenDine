import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/saas_workspace/data/saas_workspace_repository.dart';
import 'package:admin_panel_flutter/src/features/saas_workspace/presentation/saas_ingestion_page.dart';

class _FakeIngestionRepo extends SaasWorkspaceRepository {
  _FakeIngestionRepo() : super(null);

  bool imported = false;
  bool rolledBack = false;

  @override
  Future<Map<String, dynamic>> loadImportHealth({int? saasStoreId}) async {
    return {
      'sources': [
        {'id': 1, 'sourceName': 'MEITUAN CSV'},
      ],
      'factOrderCount': imported && !rolledBack ? 2 : 0,
      'totalNetAmountFen': imported && !rolledBack ? 12500 : 0,
      'totalRefundAmountFen': 0,
    };
  }

  @override
  Future<List<Map<String, dynamic>>> loadImportBatches({int? saasStoreId}) async {
    return [
      {
        'id': 55,
        'fileName': 'orders_import.csv',
        'status': rolledBack ? 'ROLLED_BACK' : 'COMMITTED',
        'coverFrom': '2026-11-15',
        'coverTo': '2026-11-15',
        'validRows': 2,
        'errorRows': 0,
        'duplicateRows': 0,
      },
    ];
  }

  @override
  Future<Map<String, dynamic>> loadAnalyticsTrends({
    int? saasStoreId,
    String? fromDate,
    String? toDate,
  }) async {
    return {
      'metricVersion': 'metric-v1',
      'summary': {'netAmountFen': 12500, 'refundRatePct': 0.0},
      'dataQuality': {
        'coverageDays': 1,
        'costDataStatus': 'INSUFFICIENT_COST_DATA',
      },
    };
  }

  @override
  Future<Map<String, dynamic>> importCsvOrders({
    required String fileName,
    required String externalProvider,
    required String csvContent,
    int? saasStoreId,
  }) async {
    imported = true;
    return {
      'idempotentReplay': false,
      'batch': {'id': 56, 'validRows': 2, 'errorRows': 0, 'duplicateRows': 0},
    };
  }

  @override
  Future<Map<String, dynamic>> rollbackImportBatch(int batchId) async {
    rolledBack = true;
    return {'id': batchId, 'status': 'ROLLED_BACK'};
  }
}

void main() {
  testWidgets('renders ingestion health, imports CSV and rolls back batch', (tester) async {
    final repo = _FakeIngestionRepo();
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(body: SaasIngestionPage(repository: repo)),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('数据接入与规范事实中心'), findsOneWidget);
    expect(find.textContaining('#55  orders_import.csv  [COMMITTED]'), findsOneWidget);
    expect(find.textContaining('INSUFFICIENT_COST_DATA'), findsOneWidget);

    await tester.tap(find.text('填充示例 CSV'));
    await tester.pump();
    await tester.ensureVisible(find.text('提交导入并投影至事实表'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('提交导入并投影至事实表'));
    await tester.pumpAndSettle();
    expect(repo.imported, isTrue);

    await tester.ensureVisible(find.text('撤销批次'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('撤销批次'));
    await tester.pumpAndSettle();
    expect(repo.rolledBack, isTrue);
  });
}
