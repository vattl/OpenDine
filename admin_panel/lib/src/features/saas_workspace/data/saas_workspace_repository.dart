import 'dart:math';

import '../../../core/admin_api_client.dart';
import '../../../core/api_contract.dart';

/// T1-08 SaaS V1 工作台、套餐订阅、平台账单与站内提醒仓储。
class SaasWorkspaceRepository {
  SaasWorkspaceRepository(this._client);

  final AdminApiClient? _client;

  AdminApiClient get _requireClient {
    final c = _client;
    if (c == null) {
      throw StateError('AdminApiClient is required');
    }
    return c;
  }

  static const _dashboardEndpoint = AdminEndpoint(
    method: 'GET',
    path: '/api/saas/v1/dashboard/business-day',
    permissionCode: '',
    attachShopHeader: false,
  );
  static const _entitlementsEndpoint = AdminEndpoint(
    method: 'GET',
    path: '/api/saas/v1/entitlements',
    permissionCode: '',
    attachShopHeader: false,
  );
  static const _plansEndpoint = AdminEndpoint(
    method: 'GET',
    path: '/api/saas/v1/plans',
    permissionCode: '',
    attachShopHeader: false,
  );
  static const _ordersEndpoint = AdminEndpoint(
    method: 'GET',
    path: '/api/saas/v1/billing/orders',
    permissionCode: 'shop:manage|admin:manage',
    attachShopHeader: false,
  );
  static const _createOrderEndpoint = AdminEndpoint(
    method: 'POST',
    path: '/api/saas/v1/billing/orders',
    permissionCode: 'shop:manage|admin:manage',
    attachShopHeader: false,
  );
  static const _cancelOrderEndpoint = AdminEndpoint(
    method: 'POST',
    path: '/api/saas/v1/billing/orders/{orderNo}/cancel',
    permissionCode: 'shop:manage|admin:manage',
    attachShopHeader: false,
  );
  static const _billingSummaryEndpoint = AdminEndpoint(
    method: 'GET',
    path: '/api/saas/v1/billing/summary',
    permissionCode: '',
    attachShopHeader: false,
  );
  static const _payBalanceEndpoint = AdminEndpoint(
    method: 'POST',
    path: '/api/saas/v1/billing/orders/{orderNo}/pay-balance',
    permissionCode: 'shop:manage|admin:manage',
    attachShopHeader: false,
  );
  static const _noticesEndpoint = AdminEndpoint(
    method: 'GET',
    path: '/api/saas/v1/notices',
    permissionCode: '',
    attachShopHeader: false,
  );
  static const _markNoticeReadEndpoint = AdminEndpoint(
    method: 'POST',
    path: '/api/saas/v1/notices/{id}/read',
    permissionCode: '',
    attachShopHeader: false,
  );

  Future<Map<String, dynamic>> loadBusinessDayDashboard({
    int? shopId,
    int? saasStoreId,
    String? date,
  }) async {
    final query = <String, String>{};
    if (shopId != null) query['shopId'] = '$shopId';
    if (saasStoreId != null) query['saasStoreId'] = '$saasStoreId';
    if (date != null && date.trim().isNotEmpty) query['date'] = date.trim();

    final raw = await _requireClient.get(_dashboardEndpoint, query: query);
    return _asMap(raw);
  }

  Future<Map<String, dynamic>> loadEntitlements() async {
    final raw = await _requireClient.get(_entitlementsEndpoint);
    return _asMap(raw);
  }

  Future<List<Map<String, dynamic>>> loadPlans() async {
    final raw = await _requireClient.get(_plansEndpoint);
    final map = _asMap(raw);
    return _asListOfMaps(map['plans']);
  }

  Future<List<Map<String, dynamic>>> loadBillingOrders() async {
    final raw = await _requireClient.get(_ordersEndpoint);
    final map = _asMap(raw);
    return _asListOfMaps(map['orders']);
  }

  Future<Map<String, dynamic>> createBillingOrder({
    required String planCode,
    required String billingCycle,
    int? saasStoreId,
    String? idempotencyKey,
  }) async {
    final key = idempotencyKey ??
        'pos_${DateTime.now().millisecondsSinceEpoch}_${Random().nextInt(99999)}';
    final raw = await _requireClient.post(
      _createOrderEndpoint,
      body: {
        'planCode': planCode,
        'billingCycle': billingCycle,
        if (saasStoreId != null) 'saasStoreId': saasStoreId,
        'clientIdempotencyKey': key,
      },
    );
    return _asMap(raw);
  }

  Future<Map<String, dynamic>> cancelBillingOrder(String orderNo) async {
    final raw = await _requireClient.post(
      _cancelOrderEndpoint.withPathParams({'orderNo': orderNo}),
      body: const {},
    );
    return _asMap(raw);
  }

  Future<Map<String, dynamic>> loadBillingSummary() async {
    final raw = await _requireClient.get(_billingSummaryEndpoint);
    return _asMap(raw);
  }

  Future<Map<String, dynamic>> payBillingOrderWithBalance(String orderNo) async {
    final raw = await _requireClient.post(
      _payBalanceEndpoint.withPathParams({'orderNo': orderNo}),
      body: const {},
    );
    return _asMap(raw);
  }

  Future<List<Map<String, dynamic>>> loadNotices({bool unreadOnly = false}) async {
    final raw = await _requireClient.get(
      _noticesEndpoint,
      query: {if (unreadOnly) 'unreadOnly': 'true'},
    );
    final map = _asMap(raw);
    return _asListOfMaps(map['notices']);
  }

  static const _myStoresEndpoint = AdminEndpoint(
    method: 'GET',
    path: '/api/saas/v1/me/stores',
    permissionCode: '',
    attachShopHeader: false,
  );
  static const _initTenantEndpoint = AdminEndpoint(
    method: 'POST',
    path: '/api/saas/v1/tenants/init',
    permissionCode: '',
    attachShopHeader: false,
  );
  static const _createStoreEndpoint = AdminEndpoint(
    method: 'POST',
    path: '/api/saas/v1/stores',
    permissionCode: 'shop:manage|admin:manage',
    attachShopHeader: false,
  );

  Future<Map<String, dynamic>> loadMyStores() async {
    final raw = await _requireClient.get(_myStoresEndpoint);
    return _asMap(raw);
  }

  Future<Map<String, dynamic>> initTenant({
    String? tenantName,
    String? storeName,
    String sourceMode = 'POS',
  }) async {
    final body = <String, dynamic>{
      'sourceMode': sourceMode,
    };
    if (tenantName != null && tenantName.trim().isNotEmpty) {
      body['tenantName'] = tenantName.trim();
    }
    if (storeName != null && storeName.trim().isNotEmpty) {
      body['storeName'] = storeName.trim();
    }
    final raw = await _requireClient.post(_initTenantEndpoint, body: body);
    return _asMap(raw);
  }

  Future<Map<String, dynamic>> createSaasStore({
    required String name,
    String sourceMode = 'POS',
  }) async {
    final raw = await _requireClient.post(
      _createStoreEndpoint,
      body: {
        'name': name.trim(),
        'sourceMode': sourceMode,
      },
    );
    return _asMap(raw);
  }

  Future<Map<String, dynamic>> markNoticeRead(int noticeId) async {
    final raw = await _requireClient.post(
      _markNoticeReadEndpoint.withPathParams({'id': '$noticeId'}),
      body: const {},
    );
    return _asMap(raw);
  }

  static const _importCsvEndpoint = AdminEndpoint(
    method: 'POST',
    path: '/api/saas/v1/imports/csv',
    permissionCode: 'shop:manage|admin:manage',
    attachShopHeader: false,
  );
  static const _importBatchesEndpoint = AdminEndpoint(
    method: 'GET',
    path: '/api/saas/v1/imports/batches',
    permissionCode: 'shop:manage|admin:manage',
    attachShopHeader: false,
  );
  static const _importHealthEndpoint = AdminEndpoint(
    method: 'GET',
    path: '/api/saas/v1/imports/health',
    permissionCode: 'shop:manage|admin:manage',
    attachShopHeader: false,
  );
  static const _rollbackBatchEndpoint = AdminEndpoint(
    method: 'POST',
    path: '/api/saas/v1/imports/batches/{batchId}/rollback',
    permissionCode: 'shop:manage|admin:manage',
    attachShopHeader: false,
  );
  static const _syncPosEndpoint = AdminEndpoint(
    method: 'POST',
    path: '/api/saas/v1/analytics/sync-pos',
    permissionCode: 'shop:manage|admin:manage',
    attachShopHeader: false,
  );
  static const _analyticsTrendsEndpoint = AdminEndpoint(
    method: 'GET',
    path: '/api/saas/v1/analytics/trends',
    permissionCode: 'statistics:view|shop:manage|admin:manage',
    attachShopHeader: false,
  );
  static const _aiDiagnoseEndpoint = AdminEndpoint(
    method: 'POST',
    path: '/api/saas/v1/advisor/diagnose',
    permissionCode: 'statistics:view|shop:manage|admin:manage',
    attachShopHeader: false,
  );
  static const _aiReportsEndpoint = AdminEndpoint(
    method: 'GET',
    path: '/api/saas/v1/advisor/reports',
    permissionCode: 'statistics:view|shop:manage|admin:manage',
    attachShopHeader: false,
  );
  static const _aiFeedbackEndpoint = AdminEndpoint(
    method: 'POST',
    path: '/api/saas/v1/advisor/reports/{reportId}/feedback',
    permissionCode: 'statistics:view|shop:manage|admin:manage',
    attachShopHeader: false,
  );

  Future<Map<String, dynamic>> importCsvOrders({
    required String fileName,
    required String externalProvider,
    required String csvContent,
    int? saasStoreId,
  }) async {
    final raw = await _requireClient.post(
      _importCsvEndpoint,
      body: {
        'fileName': fileName,
        'externalProvider': externalProvider,
        'csvContent': csvContent,
        if (saasStoreId != null) 'saasStoreId': saasStoreId,
      },
    );
    return _asMap(raw);
  }

  Future<List<Map<String, dynamic>>> loadImportBatches({int? saasStoreId}) async {
    final raw = await _requireClient.get(
      _importBatchesEndpoint,
      query: {if (saasStoreId != null) 'saasStoreId': '$saasStoreId'},
    );
    return _asListOfMaps(_asMap(raw)['batches']);
  }

  Future<Map<String, dynamic>> loadImportHealth({int? saasStoreId}) async {
    final raw = await _requireClient.get(
      _importHealthEndpoint,
      query: {if (saasStoreId != null) 'saasStoreId': '$saasStoreId'},
    );
    return _asMap(raw);
  }

  Future<Map<String, dynamic>> rollbackImportBatch(int batchId) async {
    final raw = await _requireClient.post(
      _rollbackBatchEndpoint.withPathParams({'batchId': '$batchId'}),
      body: const {},
    );
    return _asMap(raw);
  }

  Future<Map<String, dynamic>> syncPosToFacts({
    int? saasStoreId,
    String? fromDate,
    String? toDate,
  }) async {
    final raw = await _requireClient.post(
      _syncPosEndpoint,
      body: {
        if (saasStoreId != null) 'saasStoreId': saasStoreId,
        if (fromDate != null && fromDate.isNotEmpty) 'fromDate': fromDate,
        if (toDate != null && toDate.isNotEmpty) 'toDate': toDate,
      },
    );
    return _asMap(raw);
  }

  Future<Map<String, dynamic>> loadAnalyticsTrends({
    int? saasStoreId,
    String? fromDate,
    String? toDate,
  }) async {
    final raw = await _requireClient.get(
      _analyticsTrendsEndpoint,
      query: {
        if (saasStoreId != null) 'saasStoreId': '$saasStoreId',
        if (fromDate != null && fromDate.isNotEmpty) 'fromDate': fromDate,
        if (toDate != null && toDate.isNotEmpty) 'toDate': toDate,
      },
    );
    return _asMap(raw);
  }

  Future<Map<String, dynamic>> runAiDiagnosis({
    int? saasStoreId,
    String reportType = 'ON_DEMAND',
    String? fromDate,
    String? toDate,
  }) async {
    final raw = await _requireClient.post(
      _aiDiagnoseEndpoint,
      body: {
        if (saasStoreId != null) 'saasStoreId': saasStoreId,
        'reportType': reportType,
        if (fromDate != null && fromDate.isNotEmpty) 'fromDate': fromDate,
        if (toDate != null && toDate.isNotEmpty) 'toDate': toDate,
      },
    );
    return _asMap(raw);
  }

  Future<List<Map<String, dynamic>>> loadAiReports({int? saasStoreId}) async {
    final raw = await _requireClient.get(
      _aiReportsEndpoint,
      query: {if (saasStoreId != null) 'saasStoreId': '$saasStoreId'},
    );
    return _asListOfMaps(_asMap(raw)['reports']);
  }

  Future<Map<String, dynamic>> submitAiFeedback({
    required int reportId,
    required String feedbackStatus,
    String? feedbackNote,
  }) async {
    final raw = await _requireClient.post(
      _aiFeedbackEndpoint.withPathParams({'reportId': '$reportId'}),
      body: {
        'feedbackStatus': feedbackStatus,
        if (feedbackNote != null && feedbackNote.isNotEmpty)
          'feedbackNote': feedbackNote,
      },
    );
    return _asMap(raw);
  }

  static Map<String, dynamic> _asMap(Object? raw) {
    if (raw is Map<String, dynamic>) return raw;
    if (raw is Map) {
      return raw.map((k, v) => MapEntry(k.toString(), v));
    }
    return <String, dynamic>{};
  }

  static List<Map<String, dynamic>> _asListOfMaps(Object? raw) {
    if (raw is! List) return const [];
    return raw.map(_asMap).toList();
  }
}
