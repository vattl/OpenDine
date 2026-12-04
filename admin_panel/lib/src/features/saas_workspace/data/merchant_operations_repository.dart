import 'dart:async';
import 'dart:convert';

import 'package:http/http.dart' as http;

import '../../../core/admin_api_client.dart';
import '../../../core/api_contract.dart';

/// Authenticated merchant operations. A repository belongs to exactly one
/// authorized SaaS store and strictly binds its paired POS shop header when present.
class MerchantOperationsRepository {
  MerchantOperationsRepository(
    AdminApiClient client,
    this.saasStoreId, {
    this.legacyShopId,
  }) : _aiClient = client.copyWith(
          requestTimeout: const Duration(seconds: 90),
        ) {
    if (saasStoreId <= 0) throw ArgumentError.value(saasStoreId, 'saasStoreId');
  }

  final AdminApiClient _aiClient;
  final int saasStoreId;
  final int? legacyShopId;
  static const _ai = '/api/saas/v1/ai';
  static const _ops = '/api/saas/v1/operations';
  static const _proposals = '$_ops/proposals';

  Future<Map<String, dynamic>> _call(
    String path, {
    Map<String, Object?> query = const {},
    Map<String, Object?>? body,
    bool proposal = false,
    Map<String, String> authorization = const {},
  }) async {
    final endpoint = AdminEndpoint(
      method: body == null ? 'GET' : 'POST',
      path: path,
      permissionCode: '',
      attachShopHeader: false,
    );
    final headers = <String, String>{
      if (proposal) 'X-Saas-Store-Id': '$saasStoreId',
      if (!proposal && legacyShopId != null && legacyShopId! > 0)
        'X-Shop-Id': '$legacyShopId',
      ...authorization,
    };
    final scopedQuery = {if (!proposal) 'saasStoreId': saasStoreId, ...query};
    final raw = body == null
        ? await _aiClient.get(endpoint, query: scopedQuery, headers: headers)
        : await _aiClient.post(
            endpoint,
            query: scopedQuery,
            headers: headers,
            body: body,
          );
    return _map(raw);
  }

  static Map<String, dynamic> _map(Object? raw) {
    if (raw is! Map) throw const FormatException('服务端记录格式无效');
    return Map<String, dynamic>.from(raw);
  }

  static List<Map<String, dynamic>> _rows(Object? raw) {
    if (raw is! List) throw const FormatException('服务端列表格式无效');
    return raw.map(_map).toList(growable: false);
  }

  Future<Map<String, dynamic>> capabilities({String query = ''}) => _call(
    '$_ai/capabilities',
    query: {if (query.trim().isNotEmpty) 'q': query.trim()},
  );

  Future<Map<String, dynamic>> resolve(String text) =>
      _call('$_ai/commands/resolve', body: {'text': text.trim()});

  Future<Map<String, dynamic>> resolveStream(
    String text, {
    void Function(Map<String, dynamic> event)? onProgress,
  }) => _callStream(
    '$_ai/commands/resolve/stream',
    body: {'text': text.trim()},
    onProgress: onProgress,
  );

  Future<Map<String, dynamic>> storeProfile() => _call('$_ai/store-profile');

  Future<Map<String, dynamic>> startConversation() =>
      _call('$_ai/conversations', body: {});

  Future<Map<String, dynamic>> sendMessage(
    String conversationId,
    String text,
  ) => _call(
    '$_ai/conversations/${Uri.encodeComponent(conversationId)}/messages',
    body: {'text': text.trim()},
  );

  Future<Map<String, dynamic>> sendMessageStream(
    String conversationId,
    String text, {
    void Function(Map<String, dynamic> event)? onProgress,
  }) => _callStream(
    '$_ai/conversations/${Uri.encodeComponent(conversationId)}/messages/stream',
    body: {'text': text.trim()},
    onProgress: onProgress,
  );

  Future<Map<String, dynamic>> _callStream(
    String path, {
    required Map<String, Object?> body,
    void Function(Map<String, dynamic> event)? onProgress,
  }) async {
    final base = _aiClient.baseUrl.trim().replaceFirst(RegExp(r'/$'), '');
    final rawUri = Uri.parse(base.isEmpty ? path : '$base$path');
    final nextQuery = Map<String, String>.from(rawUri.queryParameters);
    nextQuery['saasStoreId'] = '$saasStoreId';
    final uri = rawUri.replace(queryParameters: nextQuery);

    final req = http.Request('POST', uri);
    req.headers['Content-Type'] = 'application/json;charset=utf-8';
    req.headers['Accept'] = 'text/event-stream';
    req.headers['Cache-Control'] = 'no-cache';
    if (_aiClient.token != null && _aiClient.token!.isNotEmpty) {
      req.headers['Authorization'] = 'Bearer ${_aiClient.token}';
    }
    if (legacyShopId != null && legacyShopId! > 0) {
      req.headers['X-Shop-Id'] = '$legacyShopId';
    }
    req.body = jsonEncode(body);

    final client = http.Client();
    try {
      final streamed = await client.send(req).timeout(
        const Duration(seconds: 180),
      );
      if (streamed.statusCode != 200) {
        final errBody = await streamed.stream.bytesToString();
        var msg = '流式请求失败 (${streamed.statusCode})';
        try {
          final parsed = jsonDecode(errBody);
          if (parsed is Map) {
            final rawMsg = '${parsed['msg'] ?? parsed['message'] ?? ''}'.trim();
            if (rawMsg.isNotEmpty) msg = rawMsg;
          }
        } catch (_) {}
        throw ApiException(msg, statusCode: streamed.statusCode);
      }

      Map<String, dynamic>? finalResult;
      String currentEvent = 'message';
      final dataLines = <String>[];

      void dispatchEvent() {
        if (dataLines.isEmpty) {
          currentEvent = 'message';
          return;
        }
        final payloadText = dataLines.join('\n').trim();
        dataLines.clear();
        final eventName = currentEvent;
        currentEvent = 'message';
        if (payloadText.isEmpty) return;
        try {
          final decoded = jsonDecode(payloadText);
          if (decoded is! Map) return;
          final map = Map<String, dynamic>.from(decoded);
          if (eventName == 'progress') {
            onProgress?.call(map);
          } else if (eventName == 'done') {
            finalResult = map;
          } else if (eventName == 'error') {
            final code = map['code'] is num ? (map['code'] as num).toInt() : 500;
            final msg = '${map['msg'] ?? map['message'] ?? 'AI 助手请求失败'}';
            throw ApiException(msg, statusCode: code);
          }
        } on ApiException {
          rethrow;
        } catch (_) {
          // 忽略心跳或非 JSON 注释帧
        }
      }

      await for (final line in streamed.stream
          .transform(utf8.decoder)
          .transform(const LineSplitter())) {
        if (line.isEmpty) {
          dispatchEvent();
          continue;
        }
        if (line.startsWith(':')) continue;
        if (line.startsWith('event:')) {
          currentEvent = line.substring(6).trim();
        } else if (line.startsWith('data:')) {
          dataLines.add(line.substring(5).trimLeft());
        }
      }
      dispatchEvent();

      if (finalResult == null) {
        throw const FormatException('流式连接提前结束，未收到完整结果');
      }
      return finalResult!;
    } finally {
      client.close();
    }
  }

  Future<List<Map<String, dynamic>>> proposals() async =>
      _rows((await _call(_proposals, proposal: true))['items']);

  Future<Map<String, dynamic>> proposal(String id) async => _map(
    (await _call(
      '$_proposals/${Uri.encodeComponent(id)}',
      proposal: true,
    ))['proposal'],
  );

  Future<Map<String, dynamic>> createProposal({
    required String actionId,
    int? expectedCapabilityVersion,
    required Map<String, Object?> arguments,
    required String idempotencyKey,
  }) async => _map(
    (await _call(
      _proposals,
      proposal: true,
      body: {
        'actionId': actionId,
        if (expectedCapabilityVersion != null)
          'expectedCapabilityVersion': expectedCapabilityVersion,
        'arguments': arguments,
        'idempotencyKey': idempotencyKey,
      },
    ))['proposal'],
  );

  Future<Map<String, dynamic>> revise({
    required String id,
    required int version,
    required Map<String, Object?> arguments,
    required String idempotencyKey,
  }) =>
      _change(id, 'revise', version, idempotencyKey, {'arguments': arguments});

  Future<Map<String, dynamic>> reject({
    required String id,
    required int version,
    required String idempotencyKey,
  }) => _change(id, 'reject', version, idempotencyKey, {});

  /// Called only by the explicit confirmation control after rendering the
  /// server-issued proposal. Command resolution never invokes this method.
  Future<Map<String, dynamic>> confirm({
    required String id,
    required int version,
    required String idempotencyKey,
    required String confirmationDigest,
    required String confirmationProof,
  }) => _change(
    id,
    'approve',
    version,
    idempotencyKey,
    _confirmation(confirmationDigest, confirmationProof),
  );

  Future<Map<String, dynamic>> confirmWithApproval({
    required String id,
    required int version,
    required String idempotencyKey,
    required String confirmationDigest,
    required String confirmationProof,
    required String approvalToken,
    required String terminalId,
  }) {
    if (approvalToken.isEmpty || terminalId.isEmpty) {
      throw ArgumentError('缺少当前终端的二次授权');
    }
    return _change(
      id,
      'approve',
      version,
      idempotencyKey,
      _confirmation(confirmationDigest, confirmationProof),
      {'X-Approval-Token': approvalToken, 'X-Terminal-Id': terminalId},
    );
  }

  Map<String, Object?> _confirmation(String digest, String proof) {
    if (proof.trim().isEmpty ||
        !RegExp(r'^[A-Fa-f0-9]{64}$').hasMatch(digest)) {
      throw ArgumentError('请重新读取待确认提案');
    }
    return {
      'confirmed': true,
      'confirmationDigest': digest,
      'confirmationProof': proof,
    };
  }

  Future<Map<String, dynamic>> _change(
    String id,
    String operation,
    int version,
    String key,
    Map<String, Object?> fields, [
    Map<String, String> authorization = const {},
  ]) async => _map(
    (await _call(
      '$_proposals/${Uri.encodeComponent(id)}/$operation',
      proposal: true,
      authorization: authorization,
      body: {'expectedVersion': version, 'idempotencyKey': key, ...fields},
    ))['proposal'],
  );

  Future<List<Map<String, dynamic>>> tasks({int? beforeId}) async => _rows(
    (await _call(
      '$_ops/tasks',
      query: {if (beforeId != null) 'beforeId': beforeId},
    ))['items'],
  );

  Future<Map<String, dynamic>> task(int id) async =>
      _map((await _call('$_ops/tasks/$id'))['task']);

  Future<List<Map<String, dynamic>>> assignees(
    String domain, {
    int? afterId,
  }) async => _rows(
    (await _call(
      '$_ops/assignees',
      query: {'domain': domain, if (afterId != null) 'afterId': afterId},
    ))['items'],
  );

  Future<Map<String, dynamic>> createTask({
    required String domain,
    required String title,
    required int ownerMemberId,
    required String dueDate,
    required String reviewMetric,
    required String requestKey,
    int? reportId,
  }) async => _map(
    (await _call(
      '$_ops/tasks',
      body: {
        'domain': domain,
        'title': title,
        'ownerMemberId': ownerMemberId,
        'dueDate': dueDate,
        'reviewMetric': reviewMetric,
        'requestKey': requestKey,
        if (reportId != null) 'reportId': reportId,
      },
    ))['task'],
  );

  Future<Map<String, dynamic>> reviewTask(
    int id,
    int version,
    String note,
  ) async => _map(
    (await _call(
      '$_ops/tasks/$id/review',
      body: {'expectedVersion': version, 'reviewNote': note},
    ))['task'],
  );

  Future<List<Map<String, dynamic>>> marketSignals({
    bool includeExpired = false,
    int? beforeId,
  }) async => _rows(
    (await _call(
      '$_ops/market-signals',
      query: {
        'includeExpired': includeExpired,
        if (beforeId != null) 'beforeId': beforeId,
      },
    ))['items'],
  );
  Future<Map<String, dynamic>> workflow(int taskId) async =>
      _map((await _call('$_ops/tasks/$taskId/workflow'))['workflow']);

  Future<Map<String, dynamic>> startWorkflow(
    int taskId,
    int version,
    String key,
    List<Map<String, Object?>> steps,
  ) async => _map(
    (await _call(
      '$_ops/tasks/$taskId/workflow',
      body: {'expectedVersion': version, 'requestKey': key, 'steps': steps},
    ))['workflow'],
  );

  Future<Map<String, dynamic>> completeStep(
    int taskId,
    int step,
    int version,
    String key,
    String evidence, {
    String outcome = 'OK',
  }) async => _map(
    (await _call(
      '$_ops/tasks/$taskId/workflow/steps/$step/complete',
      body: {
        'expectedVersion': version,
        'requestKey': key,
        'evidence': evidence,
        'outcome': outcome,
      },
    ))['workflow'],
  );

  Future<Map<String, dynamic>> cancelWorkflow(
    int taskId,
    int version,
    String key,
    String reason,
  ) async => _map(
    (await _call(
      '$_ops/tasks/$taskId/workflow/cancel',
      body: {'expectedVersion': version, 'requestKey': key, 'evidence': reason},
    ))['workflow'],
  );

  Future<List<Map<String, dynamic>>> marketSources({int? beforeId}) async =>
      _rows(
        (await _call(
          '$_ops/market-sources',
          query: {if (beforeId != null) 'beforeId': beforeId},
        ))['items'],
      );
  Future<Map<String, dynamic>> registerSource(
    Map<String, Object?> registration,
  ) async =>
      _map((await _call('$_ops/market-sources', body: registration))['source']);
  Future<Map<String, dynamic>> revokeSource(int sourceId) async => _map(
    (await _call('$_ops/market-sources/$sourceId/revoke', body: {}))['source'],
  );
  Future<Map<String, dynamic>> ingestSignal(
    Map<String, Object?> signal,
  ) async =>
      _map((await _call('$_ops/market-signals', body: signal))['signal']);
}
