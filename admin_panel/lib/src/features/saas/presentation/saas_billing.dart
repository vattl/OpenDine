import 'package:flutter/material.dart';
import 'package:qr_flutter/qr_flutter.dart';

import '../../../core/admin_api_client.dart';
import '../data/saas_api.dart';
import 'saas_widgets.dart';

class SaasBillingPane extends StatefulWidget {
  const SaasBillingPane(
    this.api,
    this.tenant,
    this.store,
    this.checkoutKeys, {
    super.key,
  });

  final SaasApi api;
  final SaasTenant tenant;
  final SaasStore store;
  final Map<String, String> checkoutKeys;

  @override
  State<SaasBillingPane> createState() => _SaasBillingPaneState();
}

class _SaasBillingPaneState extends State<SaasBillingPane>
    with SaasOperations<SaasBillingPane> {
  static const prefix = '/billing';
  static const pageSize = 25;
  SaasRow? entitlement;
  bool? paymentConfigured;
  List<SaasRow>? plans;
  List<SaasRow>? orders;
  int? beforeId;

  SaasRow get scope => {
    'tenantId': widget.tenant.id,
    'storeId': widget.store.id,
  };

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) => _load());
  }

  Future<void> _readOrders([int? cursor]) async {
    final response = await widget.api.get(
      '$prefix/orders',
      query: {...scope, 'beforeId': cursor ?? 0, 'limit': pageSize},
    );
    if (!mounted) return;
    final page = saasRows(response['orders']);
    setState(() {
      orders = cursor == null ? page : [...?orders, ...page];
      beforeId = page.length == pageSize ? saasId(page.last['id']) : null;
    });
  }

  Future<void> _readEntitlement() async {
    final response = await widget.api.get('$prefix/entitlement', query: scope);
    if (mounted) setState(() => entitlement = saasRow(response['entitlement']));
  }

  Future<void> _readPlans() async {
    final response = await widget.api.get('$prefix/plans');
    if (!mounted) return;
    setState(() {
      plans = saasRows(response['plans']);
      paymentConfigured = response['paymentConfigured'] == true;
    });
  }

  Future<void> _load() => runOperation(() async {
    await Future.wait([
      _readOrders(),
      if (widget.tenant.active) ...[_readPlans(), _readEntitlement()],
    ]);
    return null;
  });

  String _keyScope(SaasRow item) =>
      '${widget.tenant.id}:${widget.store.id}:${item['planCode']}:${item['revision']}';

  Future<void> _checkout(SaasRow plan) async {
    final code = saasText(plan['planCode'], '');
    final revision = saasId(plan['revision']);
    if (code.isEmpty || revision == null) return;
    if (!await saasConfirm(
          context,
          '确认订阅',
          [
            '${widget.store.name} · ${saasText(plan['name'])}',
            '${saasMoney(plan['amountFen'])} / ${saasText(plan['periodDays'])} 天',
            '退款条款  ${saasText(plan['refundTerms'], '请查看套餐详情')}',
          ].join('\n'),
          '生成订阅账单',
        ) ||
        !mounted)
      return;
    await runOperation(() async {
      final keyScope = _keyScope(plan);
      final result = await widget.api.post(
        '$prefix/orders',
        {...scope, 'planCode': code, 'revision': revision},
        key: widget.checkoutKeys.putIfAbsent(keyScope, saasRequestKey),
      );
      final order = _order(result);
      widget.checkoutKeys.remove(keyScope);
      _mergeOrder(order);
      await _readEntitlement();
      return '账单 ${saasText(order['orderNo'])} · ${saasStatus(order['status'])}';
    });
  }

  SaasRow _order(SaasRow response) {
    final order = saasRow(response['order']);
    if (saasText(order['orderNo'], '').isEmpty) {
      throw const ApiException('服务端尚未返回有效账单，请刷新后查询。');
    }
    return order;
  }

  void _mergeOrder(SaasRow order) {
    if (!mounted) return;
    setState(
      () => orders = [
        order,
        for (final row in orders ?? const <SaasRow>[])
          if (row['orderNo'] != order['orderNo']) row,
      ],
    );
  }

  Future<void> _act(SaasRow order, String action) async {
    final label = switch (action) {
      'cancel' => '取消待付款订单',
      'request-refund' => '申请退款',
      _ => '核对付款状态',
    };
    final no = saasText(order['orderNo']);
    if (action != 'reconcile') {
      final details = action == 'request-refund'
          ? '提交后等待平台处理。退款条款  ${saasText(order['refundTerms'])}'
          : '如果平台已收到付款，应以核对后的状态为准。';
      if (!await saasConfirm(context, label, '账单 $no\n$details', label) ||
          !mounted)
        return;
    }
    await runOperation(() async {
      final result = await widget.api.post('$prefix/orders/$action', {
        ...scope,
        'orderNo': no,
      });
      final verified = _order(result);
      _mergeOrder(verified);
      if (widget.tenant.active) await _readEntitlement();
      return '账单状态 · ${saasStatus(verified['status'])}';
    });
  }

  String? _paymentCode(SaasRow order) {
    if (order['status'] != 'PENDING_PAYMENT' || !widget.tenant.active)
      return null;
    final link = order['codeUrl'];
    final deadline = DateTime.tryParse('${order['paymentDeadline'] ?? ''}');
    return link is String &&
            link.length <= 512 &&
            link.startsWith('weixin://wxpay/bizpayurl?') &&
            deadline != null &&
            deadline.isAfter(DateTime.now())
        ? link
        : null;
  }

  Future<void> _showPayment(SaasRow order) async {
    final code = _paymentCode(order);
    if (code == null) return;
    await showDialog<void>(
      context: context,
      builder: (context) => AlertDialog(
        scrollable: true,
        title: const Text('微信扫码付款'),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Text('${widget.store.name} · ${saasMoney(order['amountFen'])}'),
            const SizedBox(height: 8),
            QrImageView(data: code, size: 210, backgroundColor: Colors.white),
            Text('付款截止 ${saasTime(order['paymentDeadline'])}'),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('关闭'),
          ),
          FilledButton(
            onPressed: () {
              Navigator.pop(context);
              _act(order, 'reconcile');
            },
            child: const Text('我已付款，核对状态'),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final current = entitlement;
    final active = widget.tenant.active;
    final hasPendingOrder =
        orders?.any((row) => row['status'] == 'PENDING_PAYMENT') ?? false;
    return ListView(
      children: [
        operationStatus(context),
        SaasSection(
          title: '门店订阅权益',
          children: [
            if (current != null)
              SaasLine(
                saasStatus(current['state']),
                description:
                    '${widget.store.name} · 有效至 ${saasTime(current['expiresAt'])}\n'
                    '剩余导入 ${saasText(current['importRemaining'])} 次 · 经营诊断 ${saasText(current['aiRemaining'])} 次',
              ),
            if (!active) const Text('租户已停用，可以查看及处理现有账单。'),
            Align(
              alignment: Alignment.centerLeft,
              child: TextButton(
                onPressed: busy ? null : _load,
                child: const Text('刷新订阅与账单'),
              ),
            ),
          ],
        ),
        if (active)
          SaasSection(
            title: '可订阅套餐',
            children: [
              if (paymentConfigured == false) const Text('当前环境的订阅付款暂不可用。'),
              if (plans?.isEmpty == true) const Text('当前没有已发布的套餐。'),
              if (hasPendingOrder) const Text('请先核对或取消现有待付款账单。'),
              for (final plan in plans ?? const <SaasRow>[])
                SaasLine(
                  saasText(plan['name']),
                  description:
                      '${saasMoney(plan['amountFen'])} / ${saasText(plan['periodDays'])} 天\n${saasText(plan['refundTerms'], '—')}',
                  actions: [
                    FilledButton(
                      onPressed:
                          busy || paymentConfigured != true || hasPendingOrder
                          ? null
                          : () => _checkout(plan),
                      child: const Text('订阅'),
                    ),
                  ],
                ),
            ],
          ),
        SaasSection(
          title: '订阅账单',
          children: [
            if (orders?.isEmpty == true) const Text('暂无订阅账单。'),
            for (final order in orders ?? const <SaasRow>[])
              SaasLine(
                '${saasText(order['name'])} · ${saasStatus(order['status'])}',
                description:
                    '${saasText(order['orderNo'])} · ${saasMoney(order['amountFen'])} · ${saasTime(order['createdAt'])}'
                    '${order['refundRejectReason'] == null ? '' : '\n退款说明  ${saasText(order['refundRejectReason'])}'}',
                actions: [
                  if (_paymentCode(order) != null)
                    FilledButton(
                      onPressed: busy ? null : () => _showPayment(order),
                      child: const Text('付款码'),
                    ),
                  if (order['status'] == 'PENDING_PAYMENT') ...[
                    TextButton(
                      onPressed: busy ? null : () => _act(order, 'reconcile'),
                      child: const Text('核对付款'),
                    ),
                    TextButton(
                      onPressed: busy ? null : () => _act(order, 'cancel'),
                      child: const Text('取消账单'),
                    ),
                  ],
                  if (order['status'] == 'PAID')
                    TextButton(
                      onPressed: busy
                          ? null
                          : () => _act(order, 'request-refund'),
                      child: const Text('申请退款'),
                    ),
                ],
              ),
            if (beforeId case final cursor?)
              TextButton(
                onPressed: busy
                    ? null
                    : () => runOperation(() async {
                        await _readOrders(cursor);
                        return null;
                      }),
                child: const Text('加载更多账单'),
              ),
          ],
        ),
      ],
    );
  }
}
