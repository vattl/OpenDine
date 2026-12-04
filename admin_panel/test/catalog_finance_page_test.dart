import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:admin_panel_flutter/src/core/app_state.dart';
import 'package:admin_panel_flutter/src/features/catalog/data/catalog_repository.dart';
import 'package:admin_panel_flutter/src/features/catalog/domain/catalog_models.dart';
import 'package:admin_panel_flutter/src/features/catalog/presentation/catalog_finance_page.dart';
import 'package:admin_panel_flutter/src/features/reports/data/report_repository.dart';
import 'package:admin_panel_flutter/src/features/reports/domain/dashboard_report.dart';

class _FakeCatalogRepository implements CatalogRepository {
  DishShopStock stock = const DishShopStock(
    dishId: 1,
    shopId: 10,
    stock: 88,
    onsale: true,
    soldOut: false,
  );

  @override
  Future<DishShopStock> loadDishStock({
    required int dishId,
    required int shopId,
  }) async {
    return stock = DishShopStock(
      dishId: dishId,
      shopId: shopId,
      stock: 88,
      onsale: true,
      soldOut: false,
    );
  }

  @override
  Future<DishShopStock> updateOnSale({
    required DishShopStock stock,
    required bool onsale,
  }) async {
    return this.stock = stock.updateOnSale(onsale);
  }

  @override
  Future<DishShopStock> updateSoldOut({
    required DishShopStock stock,
    required bool soldOut,
  }) async {
    return this.stock = stock.updateSoldOut(soldOut);
  }
}

class _FakeReportRepository extends Fake implements ReportRepository {
  @override
  Future<DashboardReport> loadDashboard({required int shopId}) async {
    return const DashboardReport(
      revenue: DashboardRevenue(
        settAmount: 1280.50,
        discountAmount: 0,
        serviceFee: 0,
        refundAmount: 0,
        payAmountGift: 0,
      ),
      todayOrderCount: 15,
      successRechargeTotal: 500.00,
      pendingTakeoutCount: 2,
    );
  }
}

void main() {
  testWidgets('CatalogFinancePage renders hero, presets, and updates stock switches', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(1280, 1024);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);

    final appState = AppState();
    appState.token = 'jwt-token';
    appState.currentShopId = 10;
    appState.permissions = {'dish:manage'};
    appState.shops = const [
      ShopSummary(id: 10, code: 'SZ001', name: '深圳总店'),
    ];

    final catalogRepo = _FakeCatalogRepository();
    final reportRepo = _FakeReportRepository();

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: CatalogFinancePage(
            appState: appState,
            repository: catalogRepo,
            reportRepository: reportRepo,
          ),
        ),
      ),
    );

    await tester.pumpAndSettle();

    // Verify hero and store name
    expect(find.text('菜品管理与库存售罄调度中心'), findsOneWidget);
    expect(find.text('深圳总店'), findsOneWidget);
    expect(find.text('￥1280.50'), findsOneWidget);

    // Verify preset dish chips
    expect(find.text('招牌羊肉串 (#1)'), findsOneWidget);
    expect(find.text('秘制牛肉串 (#2)'), findsOneWidget);

    // Click preset dish chip #1
    await tester.tap(find.text('招牌羊肉串 (#1)'));
    await tester.pumpAndSettle();

    expect(find.text('88 份'), findsOneWidget);
    expect(find.text('在售中'), findsOneWidget);
    expect(find.text('供应正常'), findsOneWidget);

    // Verify switches exist and toggle onsale
    final switches = find.byType(Switch);
    expect(switches, findsNWidgets(2));

    await tester.tap(switches.first);
    await tester.pumpAndSettle();

    expect(catalogRepo.stock.onsale, false);
    expect(find.text('已下架'), findsOneWidget);

    // Toggle soldOut
    await tester.tap(switches.last);
    await tester.pumpAndSettle();

    expect(catalogRepo.stock.soldOut, true);
    expect(find.text('已售罄'), findsOneWidget);
  });
}
