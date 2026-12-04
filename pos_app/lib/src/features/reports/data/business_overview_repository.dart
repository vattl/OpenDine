import '../../../core/admin_api_client.dart';
import '../../../core/api_contract.dart';
import '../domain/business_overview_models.dart';

class BusinessOverviewRepository {
  const BusinessOverviewRepository(this.client);

  final AdminApiClient? client;

  Future<BusinessOverviewReport> loadOverview({
    required int shopId,
    required String startDate,
    required String endDate,
    bool includeStoredBalance = true,
  }) async {
    final scopedClient = client?.copyWith(shopId: shopId);
    if (scopedClient == null || shopId <= 0) {
      throw const ApiException('营业概况暂不可用，请确认门店与登录状态');
    }

    final result = await scopedClient.get(
      cashierReportOverviewEndpoint,
      query: {
        'startDate': startDate,
        'endDate': endDate,
        'shopId': shopId,
        'includeStoredBalance': includeStoredBalance,
      },
    );
    if (result is! Map) throw const ApiException('营业概况服务未返回有效数据');
    final data = result['overview'] is Map
        ? result['overview'] as Map
        : result['data'] is Map
            ? result['data'] as Map
            : result;
    final revenue = data['revenue'];
    if (revenue is! Map ||
        ['revenue', 'grossTotal', 'discountTotal', 'orderCount']
            .any((key) => revenue[key] is! num)) {
      throw const ApiException('营业概况服务未返回有效数据');
    }
    final report = BusinessOverviewReport.fromJson(result.cast<String, dynamic>());
    if (report.metadata.shopId != shopId) {
      throw const ApiException('营业概况的门店与当前门店不一致');
    }
    return report;
  }
}
