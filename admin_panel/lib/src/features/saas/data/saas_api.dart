import 'dart:convert';
import 'dart:math';
import 'dart:typed_data';

import '../../../core/admin_api_client.dart';
import '../../../core/api_contract.dart';

typedef SaasRow = Map<String, Object?>;

SaasRow saasRow(Object? value) =>
    value is Map<String, Object?> ? value : const {};

List<SaasRow> saasRows(Object? value) =>
    value is List ? value.whereType<Map<String, Object?>>().toList() : const [];

int? saasId(Object? value) {
  final id = value is int ? value : int.tryParse('$value');
  return id != null && id > 0 ? id : null;
}

String saasText(Object? value, [String empty = '—']) {
  final text = value?.toString().trim() ?? '';
  return text.isEmpty ? empty : text;
}

String saasRequestKey() {
  final random = Random.secure();
  return List.generate(
    16,
    (_) => random.nextInt(256).toRadixString(16).padLeft(2, '0'),
  ).join();
}

class SaasTenant {
  SaasTenant(this.row);

  final SaasRow row;
  int get id => saasId(row['tenantId'])!;
  String get name => saasText(row['name']);
  String get role => saasText(row['roleCode']);
  bool get owner => role == 'OWNER';
  bool get active => row['status'] == 'ACTIVE';
  bool allows(String permission) =>
      active &&
      (owner ||
          (row['permissions'] is List &&
              (row['permissions'] as List).contains(permission)));
}

class SaasStore {
  SaasStore(this.row);

  final SaasRow row;
  int get id => saasId(row['id'])!;
  int get tenantId => saasId(row['tenantId'])!;
  String get name => saasText(row['name']);
  String get timezone => saasText(row['timezone']);
  String get settleTime => saasText(row['settleTime']);
}

class SaasRoster {
  const SaasRoster(this.tenants, this.stores);

  final List<SaasTenant> tenants;
  final List<SaasStore> stores;
}

class SaasApi {
  const SaasApi(this.client);

  final AdminApiClient client;
  static const prefix = '/admin/me/saas';
  static const excelType =
      'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';

  String scoped(SaasStore store, String module) =>
      '/tenants/${store.tenantId}/stores/${store.id}/$module';

  Future<SaasRoster> roster() async {
    final parts = await Future.wait([
      get('/tenants'),
      get('/stores', query: const {'includeSuspended': true}),
    ]);
    return SaasRoster(
      saasRows(parts[0]['list'])
          .where((row) => saasId(row['tenantId']) != null)
          .map(SaasTenant.new)
          .toList(),
      saasRows(parts[1]['list'])
          .where(
            (row) =>
                saasId(row['tenantId']) != null && saasId(row['id']) != null,
          )
          .map(SaasStore.new)
          .toList(),
    );
  }

  Future<SaasRow> get(String path, {SaasRow query = const {}}) =>
      command('GET', path, query: query);

  Future<SaasRow> post(
    String path,
    SaasRow body, {
    SaasRow query = const {},
    String? key,
  }) => command('POST', path, body: body, query: query, key: key);

  Future<SaasRow> command(
    String method,
    String path, {
    SaasRow body = const {},
    SaasRow query = const {},
    String? key,
    Uint8List? bytes,
    String? contentType,
  }) => _request(
    method,
    '$prefix$path',
    body: body,
    query: query,
    key: key,
    bytes: bytes,
    contentType: contentType,
  );

  Future<SaasRow> legacyShops(int page) => _request(
    'GET',
    '/admin/me/shops',
    query: {'page': page, 'pageSize': 100},
  );

  Future<SaasRow> _request(
    String method,
    String path, {
    SaasRow body = const {},
    SaasRow query = const {},
    String? key,
    Uint8List? bytes,
    String? contentType,
  }) async {
    final explicitNulls = bytes == null && body.values.contains(null);
    final value = await client.request(
      AdminEndpoint(
        method: method,
        path: path,
        permissionCode: 'public',
        attachShopHeader: false,
        preserveEmptyCollections: true,
      ),
      body: body,
      bodyBytes: explicitNulls ? utf8.encode(jsonEncode(body)) : bytes,
      query: query,
      headers: {
        if (key != null) 'Idempotency-Key': key,
        if (contentType != null) 'Content-Type': contentType,
      },
      redactDebugPayload: true,
    );
    if (value is! Map<String, Object?>) {
      throw const ApiException('服务返回了无法识别的结果');
    }
    return value;
  }
}
