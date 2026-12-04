import 'dart:convert';
import 'package:admin_panel_flutter/src/core/api_debug_log.dart';

import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'package:admin_panel_flutter/src/features/saas_workspace/data/merchant_operations_repository.dart';
import 'package:flutter_test/flutter_test.dart';

class _Transport implements HttpTransport {
  String response = '{}';
  final paths = <String>[];
  Map<String, String> lastHeaders = {};
  Map<String, String> query = {};
  Object? data;

  @override
  Future<HttpResponseData> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    String? body,
    List<int>? bodyBytes,
  }) async {
    paths.add('$method ${uri.path}');
    query = uri.queryParameters;
    lastHeaders = headers;
    data = body == null ? null : jsonDecode(body);
    return HttpResponseData(statusCode: 200, body: response);
  }
}

void main() {
  const digest =
      '9e124a33e34de77d9f6ec012345abcde9e124a33e34de77d9f6ec012345abcde';
  final wire = _Transport();
  final api = MerchantOperationsRepository(
    AdminApiClient(
      baseUrl: 'https://example.test',
      shopId: 999,
      terminalId: 'unit-device',
      token: 'session',
      transport: wire,
    ),
    42,
  );

  test('resolving only sends text and explicit SaaS store query', () async {
    wire.response = '{"code":0,"data":{"status":"NEEDS_INPUT"}}';
    final r = await api.resolve(' 调整售价 ');
    expect(r['status'], 'NEEDS_INPUT');
    expect(wire.paths.last, 'POST /api/saas/v1/ai/commands/resolve');
    expect(wire.data, {'text': '调整售价'});
    expect(wire.query['saasStoreId'], '42');
    expect(wire.lastHeaders['X-Shop-Id'], isNull);
    expect(wire.lastHeaders['Authorization'], 'Bearer session');
  });

  test(
    'proposal approval carries version and same retry key, and supports a separate readback',
    () async {
      wire.response =
          '{"code":0,"proposal":{"id":"p1","status":"PENDING","version":1}}';
      await api.createProposal(
        actionId: 'expense.create',
        arguments: {'amountFen': 123},
        expectedCapabilityVersion: 2,
        idempotencyKey: 'new-key',
      );
      expect(wire.lastHeaders['X-Saas-Store-Id'], '42');
      expect(wire.lastHeaders['X-Shop-Id'], isNull);
      expect((wire.data as Map).containsKey('confirmed'), false);
      expect((wire.data as Map)['expectedCapabilityVersion'], 2);
      await api.confirmWithApproval(
        id: 'p1',
        version: 1,
        idempotencyKey: 'approval-request',
        confirmationDigest: digest,
        confirmationProof: 'session-proof-42',
        approvalToken: 'bound-ticket',
        terminalId: 'unit-device',
      );
      expect(
        wire.paths.last,
        'POST /api/saas/v1/operations/proposals/p1/approve',
      );
      expect(wire.data, {
        'expectedVersion': 1,
        'idempotencyKey': 'approval-request',
        'confirmed': true,
        'confirmationDigest': digest,
        'confirmationProof': 'session-proof-42',
      });
      expect(wire.lastHeaders['X-Approval-Token'], 'bound-ticket');
      expect(wire.lastHeaders['X-Terminal-Id'], 'unit-device');
      wire.response =
          '{"code":0,"proposal":{"id":"p1","status":"EXECUTED","readback":{"expenseId":7}}}';
      expect((await api.proposal('p1'))['readback'], {'expenseId': 7});
      expect(wire.paths.last, 'GET /api/saas/v1/operations/proposals/p1');
      expect(wire.lastHeaders['X-Approval-Token'], isNull);
    },
  );

  test('errors and malformed receipts remain visible to client', () async {
    wire.response = '{"code":409,"msg":"版本已改变"}';
    await expectLater(
      api.confirm(
        id: 'p1',
        version: 1,
        idempotencyKey: 'retry-key',
        confirmationDigest: digest,
        confirmationProof: 'session-proof-42',
      ),
      throwsA(isA<ApiException>()),
    );
    wire.response = '{"code":0}';
    await expectLater(api.proposal('p1'), throwsFormatException);
    await expectLater(api.marketSignals(), throwsFormatException);
  });
  test('request and receipt logs mask the session confirmation proof', () {
    final raw = jsonEncode({
      'proposal': {'confirmationProof': 'session-proof-42'},
    });
    expect(
      ApiDebugLogStore.sanitizeBody(raw),
      isNot(contains('session-proof-42')),
    );
  });
  test('scoped conversations propagate model redaction and expiry', () async {
    wire.response = '{"code":0,"data":{"conversationId":"c42"}}';
    final id = (await api.startConversation())['conversationId'] as String;
    expect(wire.paths.last, 'POST /api/saas/v1/ai/conversations');
    wire.response =
        '{"code":0,"data":{"status":"NEEDS_INPUT","reasonCode":"REDACT_INPUT"}}';
    expect((await api.sendMessage(id, '请核对'))['reasonCode'], 'REDACT_INPUT');
    expect(wire.paths.last, 'POST /api/saas/v1/ai/conversations/c42/messages');
    expect(wire.query['saasStoreId'], '42');
    wire.response = '{"code":410,"msg":"过期"}';
    await expectLater(api.sendMessage(id, '续办'), throwsA(isA<ApiException>()));
    expect(
      ApiDebugLogStore.sanitizeBody('{"confirmationProof":"session-proof-42'),
      isNot(contains('session-proof-42')),
    );
  });
}
