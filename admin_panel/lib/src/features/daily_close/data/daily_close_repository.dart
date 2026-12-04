import 'dart:convert';
import '../../../core/admin_api_client.dart';
import '../../../core/api_contract.dart';
import '../domain/daily_close_models.dart';

class DailyZReportSummaryItem {
  const DailyZReportSummaryItem({
    required this.businessDay,
    required this.closeState,
    this.id,
    this.snapshotNo,
    this.closedAt,
    this.netSalesFen = 0,
    this.orderCount = 0,
    this.operatorName,
  });

  final int? id;
  final String businessDay;
  final String closeState; // CLOSED | REOPENED | PENDING
  final String? snapshotNo;
  final String? closedAt;
  final int netSalesFen;
  final int orderCount;
  final String? operatorName;

  bool get isArchived =>
      closeState == 'CLOSED' ||
      closeState == 'REOPENED' ||
      (snapshotNo != null && snapshotNo!.trim().isNotEmpty);

  double get netSalesYuan => netSalesFen / 100.0;

  factory DailyZReportSummaryItem.fromMap(Map<String, dynamic> m) {
    int toIntVal(Object? v) {
      if (v is num) return v.toInt();
      return int.tryParse('${v ?? ''}') ?? 0;
    }

    String? nonEmptyStr(Object? v) {
      if (v == null) return null;
      final s = v.toString().trim();
      return s.isEmpty ? null : s;
    }

    return DailyZReportSummaryItem(
      id: m['id'] is num ? (m['id'] as num).toInt() : int.tryParse('${m['id']}'),
      businessDay: (m['business_day'] ?? m['stat_date'] ?? '').toString(),
      closeState: (m['close_state'] ?? m['state'] ?? 'PENDING').toString(),
      snapshotNo: nonEmptyStr(m['snapshot_no']),
      closedAt: nonEmptyStr(m['closed_at'] ?? m['settled_at']),
      netSalesFen: toIntVal(m['net_sales_fen']),
      orderCount: toIntVal(m['order_count']),
      operatorName: nonEmptyStr(m['operator_name']),
    );
  }
}

class DailyZReportListResult {
  const DailyZReportListResult({
    required this.items,
    this.currentBusinessDay,
    this.nextCloseBusinessDay,
    this.pendingDayCount = 0,
    this.hasMore = false,
    this.nextCursor,
  });

  final List<DailyZReportSummaryItem> items;
  final String? currentBusinessDay;
  final String? nextCloseBusinessDay;
  final int pendingDayCount;
  final bool hasMore;
  final int? nextCursor;
}

class DailyCloseRepository {
  DailyCloseRepository(this.client);

  final AdminApiClient client;

  Future<DailyZReportListResult> fetchZReports({
    String? dateFrom,
    String? dateTo,
    int? cursor,
    int limit = 60,
    int? shopId,
  }) async {
    final scopedClient =
        shopId != null ? client.copyWith(shopId: shopId) : client;
    final resp = await scopedClient.get(
      adminDailyZReportsEndpoint,
      query: {
        if (dateFrom != null && dateFrom.trim().isNotEmpty)
          'date_from': dateFrom.trim(),
        if (dateTo != null && dateTo.trim().isNotEmpty)
          'date_to': dateTo.trim(),
        if (cursor != null) 'cursor': cursor,
        'limit': limit,
      },
    );
    final root = _asMap(resp);
    final payload =
        root['data'] is Map ? _asMap(root['data']) : root;
    final rawItems = payload['items'] is List
        ? payload['items'] as List
        : (payload['list'] is List ? payload['list'] as List : const []);
    final items = rawItems
        .whereType<Map>()
        .map((e) => DailyZReportSummaryItem.fromMap(e.cast<String, dynamic>()))
        .where((e) => e.businessDay.isNotEmpty)
        .toList(growable: false);

    return DailyZReportListResult(
      items: items,
      currentBusinessDay: payload['current_business_day']?.toString(),
      nextCloseBusinessDay: payload['next_close_business_day']?.toString(),
      pendingDayCount: payload['pending_day_count'] is num
          ? (payload['pending_day_count'] as num).toInt()
          : 0,
      hasMore: payload['has_more'] == true,
      nextCursor: payload['next_cursor'] is num
          ? (payload['next_cursor'] as num).toInt()
          : int.tryParse('${payload['next_cursor'] ?? ''}'),
    );
  }

  Future<DailyCloseContext> fetchDailyContext({
    required String statDate,
    String merchantKey = 'ALL',
    int? shopId,
  }) async {
    final scopedClient = shopId != null ? client.copyWith(shopId: shopId) : client;

    try {
      // 1. 尝试首选单接口聚合上下文 /admin/daily/context
      final contextResp = await scopedClient.get(
        dailyContextEndpoint,
        query: {
          'stat_date': statDate,
          'merchant_key': merchantKey,
        },
      );

      final root = _asMap(contextResp);
      final map = root['data'] is Map ? _asMap(root['data']) : root;

      // 2. 尝试获取利润指标 /admin/daily/grossProfit 进行补充
      double? bomCost;
      double? grossProfitRate;
      try {
        final gpResp = await scopedClient.get(
          dailyGrossProfitEndpoint,
          query: {'stat_date': statDate},
        );
        final gpRoot = _asMap(gpResp);
        final gpMap = gpRoot['data'] is Map ? _asMap(gpRoot['data']) : gpRoot;
        bomCost = _asDouble(gpMap['cost'] ?? gpMap['bom_cost'] ?? gpMap['materialCost']);
        grossProfitRate = _asDouble(gpMap['rate'] ?? gpMap['margin_rate'] ?? gpMap['gross_profit_rate']);
      } catch (_) {
        // 利润接口异常不阻塞日结主视图
      }

      final enriched = Map<String, dynamic>.from(map);
      if (bomCost != null && bomCost > 0) enriched['bom_cost'] = bomCost;
      if (grossProfitRate != null && grossProfitRate > 0) enriched['gross_profit_rate'] = grossProfitRate;

      return DailyCloseContext.fromMap(enriched, defaultDate: statDate);
    } on ApiException catch (e) {
      // 如果聚合接口未覆盖旧版环境，执行降级组装 (summary + byChannel + pre-check)
      if (e.statusCode == 404) {
        return _fetchFallbackContext(statDate: statDate, scopedClient: scopedClient);
      }
      rethrow;
    }
  }

  Future<DailyCloseContext> _fetchFallbackContext({
    required String statDate,
    required AdminApiClient scopedClient,
  }) async {
    final summaryResp = await scopedClient.get(
      dailySummaryEndpoint,
      query: {'stat_date': statDate},
    );
    final summaryMap = _asMap(summaryResp);

    final Map<String, dynamic> combined = {
      'stat_date': statDate,
      'summary': summaryMap,
    };

    try {
      final chResp = await scopedClient.get(
        dailyByChannelEndpoint,
        query: {'stat_date': statDate},
      );
      final chMap = _asMap(chResp);
      if (chMap['list'] is Map) {
        combined['channels'] = chMap['list'];
      }
    } catch (_) {}

    try {
      final precheckResp = await scopedClient.get(
        dailyPrecheckEndpoint,
        query: {'stat_date': statDate},
      );
      final pMap = _asMap(precheckResp);
      combined['blockers'] = pMap['blockers'];
      combined['can_settle'] = pMap['can_settle'];
      combined['precheck_token'] = pMap['precheck_token'];
    } catch (_) {}

    return DailyCloseContext.fromMap(combined, defaultDate: statDate);
  }

  Future<void> executeDailySettle({
    required String statDate,
    int? shopId,
  }) async {
    final scopedClient = shopId != null ? client.copyWith(shopId: shopId) : client;
    await scopedClient.post(
      dailySettleEndpoint,
      body: {'stat_date': statDate},
    );
  }

  Future<Map<String, dynamic>> fetchZReport({
    required String statDate,
    String merchantKey = 'ALL',
    int? shopId,
  }) async {
    final scopedClient = shopId != null ? client.copyWith(shopId: shopId) : client;
    final resp = await scopedClient.get(
      dailyZReportEndpoint,
      query: {
        'stat_date': statDate,
        'merchant_key': merchantKey,
      },
    );
    final root = _asMap(resp);
    final map = root['data'] is Map ? _asMap(root['data']) : root;
    if (map['zReport'] is Map) {
      return (map['zReport'] as Map).cast<String, dynamic>();
    }
    return map;
  }

  Map<String, dynamic> _asMap(Object? data) {
    if (data == null) return {};
    if (data is Map<String, dynamic>) return data;
    if (data is Map) return data.cast<String, dynamic>();
    if (data is String) {
      try {
        final decoded = jsonDecode(data);
        if (decoded is Map) return decoded.cast<String, dynamic>();
      } catch (_) {}
    }
    return {};
  }

  double? _asDouble(dynamic val) {
    if (val == null) return null;
    if (val is num) return val.toDouble();
    return double.tryParse(val.toString());
  }
}
