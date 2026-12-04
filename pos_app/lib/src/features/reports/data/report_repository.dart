import '../../../core/admin_api_client.dart';
import '../../../core/api_contract.dart';
import '../domain/dashboard_report.dart';

class ReportRepository {
  const ReportRepository(this.client);

  final AdminApiClient client;

  Future<DashboardReport> loadDashboard({required int shopId}) async {
    final data = await loadShopOperationalDashboard(
      client.copyWith(shopId: shopId),
    );
    return DashboardReport.fromJson(data);
  }
}

Future<Map<String, Object?>> loadShopOperationalDashboard(
  AdminApiClient client,
) async {
  final shopId = client.shopId;
  if (shopId == null) {
    throw const FormatException('请选择门店后查看营业简报');
  }
  final response = await client.get(
    reportDashboardEndpoint,
    query: const {'scope': 'shop'},
  );
  final data = response is Map
      ? response.cast<String, Object?>()
      : const <String, Object?>{};
  final reportedShop = data['shopId'];
  if (reportedShop != null && reportedShop.toString() != shopId.toString()) {
    throw const FormatException('营业简报返回了其他门店的数据');
  }
  final day = data['businessDay'] ?? data['business_day'];
  final revenue = day is Map
      ? day['todayRevenue'] ?? day['businessRevenueNet']
      : null;
  if (num.tryParse(revenue.toString())?.isFinite != true) {
    throw const FormatException('门店营业简报暂不可用');
  }
  return data;
}
