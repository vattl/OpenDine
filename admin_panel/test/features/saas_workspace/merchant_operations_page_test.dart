import 'dart:convert';

import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'package:admin_panel_flutter/src/features/cashier_shell/presentation/cashier_tokens.dart';
import 'package:admin_panel_flutter/src/features/saas_workspace/presentation/merchant_operations_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

class _ScriptedTransport implements HttpTransport {
  final List<String> requests = [];
  final Map<String, Map<String, String>> requestHeaders = {};
  bool failApprove = false;
  bool highRiskProposal = false;
  String proposalStatus = 'PENDING';
  String? proposalError;

  static const digest =
      '8f4e2a9c11223344556677889900aabbccddeeff00112233445566778899aabb';

  Map<String, dynamic> _proposalMap() => {
    'id': 'prop-uat03-1',
    'actionId': highRiskProposal
        ? 'payment.channel.update'
        : 'product.price.update',
    'version': 1,
    'risk': highRiskProposal ? 'HIGH' : 'MEDIUM',
    'status': proposalStatus,
    'confirmationDigest': digest,
    'confirmationProof': 'proof-session-42',
    'arguments': highRiskProposal
        ? {'terminal': 'CASHIER', 'channel': 'WECHAT', 'enabled': false}
        : {'dishId': 1042, 'priceFen': 1300},
    if (proposalError != null) 'errorMessage': proposalError,
  };

  @override
  Future<HttpResponseData> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    String? body,
    List<int>? bodyBytes,
  }) async {
    final key = '$method ${uri.path}';
    requests.add(key);
    requestHeaders[key] = headers;

    if (uri.path.endsWith('/api/saas/v1/ai/capabilities')) {
      return HttpResponseData(
        statusCode: 200,
        body: jsonEncode({
          'code': 0,
          'data': {
            'items': [
              {'actionId': 'product.price.update', 'description': '商品调价'},
              {'actionId': 'payment.channel.update', 'description': '关停收银微信'},
            ],
          },
        }),
      );
    }
    if (uri.path.endsWith('/api/saas/v1/operations/proposals') &&
        method == 'GET') {
      return HttpResponseData(
        statusCode: 200,
        body: jsonEncode({
          'code': 0,
          'items': [_proposalMap()],
        }),
      );
    }
    if (uri.path.endsWith('/api/saas/v1/operations/tasks')) {
      return HttpResponseData(
        statusCode: 200,
        body: jsonEncode({'code': 0, 'items': []}),
      );
    }
    if (uri.path.endsWith('/api/saas/v1/operations/market-signals')) {
      return HttpResponseData(
        statusCode: 200,
        body: jsonEncode({'code': 0, 'items': []}),
      );
    }
    if (uri.path.endsWith('/api/saas/v1/ai/conversations') && method == 'POST') {
      return HttpResponseData(
        statusCode: 200,
        body: jsonEncode({
          'code': 0,
          'data': {'conversationId': 'conv-uat03'},
        }),
      );
    }
    if (uri.path.contains('/api/saas/v1/ai/conversations/') &&
        method == 'POST') {
      // Simulate optimistic assistant text even though backend will fail on confirm (UAT-03)
      return HttpResponseData(
        statusCode: 200,
        body: jsonEncode({
          'code': 0,
          'data': {
            'status': 'PROPOSAL_READY',
            'reply': '已为您准备提案并预计成功执行',
            'proposal': _proposalMap(),
          },
        }),
      );
    }
    if (uri.path.endsWith('/approve') && method == 'POST') {
      if (failApprove) {
        proposalStatus = 'FAILED';
        proposalError = '商品版本冲突（期望 v1，实际 v2），已回滚';
        return HttpResponseData(
          statusCode: 409,
          body: jsonEncode({'code': 409, 'msg': proposalError}),
        );
      }
      proposalStatus = 'EXECUTED';
      return HttpResponseData(
        statusCode: 200,
        body: jsonEncode({'code': 0, 'proposal': _proposalMap()}),
      );
    }
    if (uri.path.contains('/api/saas/v1/operations/proposals/prop-uat03-1') &&
        method == 'GET') {
      return HttpResponseData(
        statusCode: 200,
        body: jsonEncode({'code': 0, 'proposal': _proposalMap()}),
      );
    }
    return HttpResponseData(statusCode: 200, body: jsonEncode({'code': 0}));
  }
}

Widget _wrap(Widget child) {
  return MaterialApp(
    theme: ThemeData.light().copyWith(extensions: const [CashierTokens.light]),
    home: Scaffold(body: child),
  );
}

void main() {
  testWidgets(
    'UAT-03 desktop 1280x900: authoritative server failure readback overrides optimistic assistant text',
    (tester) async {
      tester.view.physicalSize = const Size(1280, 900);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);

      final transport = _ScriptedTransport()..failApprove = true;
      final client = AdminApiClient(
        baseUrl: 'https://example.test',
        shopId: 99,
        terminalId: 'cashier-03',
        token: 'jwt-owner',
        transport: transport,
      );

      await tester.pumpWidget(
        _wrap(MerchantOperationsPage(client: client, initialSaasStoreId: 2)),
      );
      await tester.pumpAndSettle();

      // Send command -> assistant produces optimistic text
      await tester.enterText(
        find.byKey(const Key('merchant-command-input')),
        '把招牌羊肉串调价为13元',
      );
      await tester.tap(find.byKey(const Key('merchant-command-submit')));
      await tester.pumpAndSettle();
      expect(find.textContaining('已为您准备提案'), findsOneWidget);

      // Click explicit confirm -> backend fails 409 -> page forces server readback GET & shows red banner
      await tester.tap(find.byKey(const Key('proposal-confirm-button')));
      await tester.pumpAndSettle();

      expect(
        find.byKey(const Key('uat03-authoritative-failure-banner')),
        findsOneWidget,
      );
      expect(find.textContaining('服务端权威回读：执行失败'), findsOneWidget);
      expect(find.textContaining('商品版本冲突'), findsOneWidget);
      expect(
        transport.requests,
        contains('GET /api/saas/v1/operations/proposals/prop-uat03-1'),
      );
    },
  );

  testWidgets(
    'HIGH-risk payment.channel.update sends X-Approval-Token and X-Terminal-Id headers',
    (tester) async {
      tester.view.physicalSize = const Size(1280, 900);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);

      final transport = _ScriptedTransport()..highRiskProposal = true;
      final client = AdminApiClient(
        baseUrl: 'https://example.test',
        shopId: 99,
        terminalId: 'cashier-03',
        token: 'jwt-owner',
        transport: transport,
      );

      await tester.pumpWidget(
        _wrap(
          MerchantOperationsPage(
            client: client,
            initialSaasStoreId: 2,
            terminalId: 'cashier-03',
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.byKey(const Key('stepup-approval-box')), findsOneWidget);
      await tester.enterText(
        find.byKey(const Key('stepup-token-input')),
        'owner-stepup-secret',
      );
      await tester.tap(find.byKey(const Key('proposal-confirm-button')));
      await tester.pumpAndSettle();

      final headers =
          transport.requestHeaders['POST /api/saas/v1/operations/proposals/prop-uat03-1/approve'];
      expect(headers, isNotNull);
      expect(headers!['X-Approval-Token'], 'owner-stepup-secret');
      expect(headers['X-Terminal-Id'], 'cashier-03');
      expect(headers['X-Saas-Store-Id'], '2');
      expect(headers['X-Shop-Id'], isNull);
    },
  );

  testWidgets(
    'Mobile 390x844 adaptive profile switches panes cleanly without overflow',
    (tester) async {
      tester.view.physicalSize = const Size(390, 844);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.resetPhysicalSize);

      final transport = _ScriptedTransport();
      final client = AdminApiClient(
        baseUrl: 'https://example.test',
        shopId: 99,
        terminalId: 'mobile-01',
        token: 'jwt-owner',
        transport: transport,
      );

      await tester.pumpWidget(
        _wrap(MerchantOperationsPage(client: client, initialSaasStoreId: 2)),
      );
      await tester.pumpAndSettle();

      expect(find.text('指令与对话'), findsOneWidget);
      expect(find.text('待确认提案 (1)'), findsOneWidget);

      await tester.tap(find.text('待确认提案 (1)'));
      await tester.pumpAndSettle();
      expect(find.byKey(const Key('proposal-confirm-button')), findsOneWidget);
    },
  );
}
