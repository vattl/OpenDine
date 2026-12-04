import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../saas_workspace/data/saas_workspace_repository.dart';
import 'admin_v21_theme.dart';

/// 面向 SaaS 商户的正式「套餐与订阅」商业控制台（挂载于 V2.1 左侧「门店与平台」分组）。
/// L2：套餐与权益购买（当前订阅/平台余额/按月按年对比/余额即时支付或建单核销/配额用量）/ 订阅账单与提醒。
class V21SaasSubscriptionPage extends StatefulWidget {
  const V21SaasSubscriptionPage({
    super.key,
    required this.client,
    this.currentShopId,
  });

  final AdminApiClient client;
  final int? currentShopId;

  @override
  State<V21SaasSubscriptionPage> createState() =>
      _V21SaasSubscriptionPageState();
}

class _V21SaasSubscriptionPageState extends State<V21SaasSubscriptionPage> {
  int _tab = 0;
  String _billingCycle = 'YEARLY';

  bool _loading = true;
  bool _submitting = false;
  String? _error;

  late SaasWorkspaceRepository _repository =
      SaasWorkspaceRepository(widget.client);

  Map<String, dynamic> _summary = const {};
  Map<String, dynamic> _entitlements = const {};
  List<Map<String, dynamic>> _plans = const [];
  List<Map<String, dynamic>> _orders = const [];
  List<Map<String, dynamic>> _notices = const [];
  int? _primarySaasStoreId;

  @override
  void initState() {
    super.initState();
    _loadAll();
  }

  @override
  void didUpdateWidget(covariant V21SaasSubscriptionPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.client != widget.client ||
        oldWidget.currentShopId != widget.currentShopId) {
      _repository = SaasWorkspaceRepository(widget.client);
      _loadAll();
    }
  }

  Future<void> _loadAll() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      int? storeId;
      try {
        final storePayload = await _repository.loadMyStores();
        final stores = v21List(storePayload['stores']);
        if (stores.isNotEmpty) {
          final activeShopId = widget.client.shopId;
          Map<String, dynamic> matched = stores.first;
          if (activeShopId != null && activeShopId > 0) {
            for (final s in stores) {
              final legacyId = v21Int(
                s['legacyShopId'] ?? s['posShopId'] ?? s['shopId'],
              );
              if (legacyId == activeShopId) {
                matched = s;
                break;
              }
            }
          }
          final parsed = v21Int(
            matched['saasStoreId'] ?? matched['id'] ?? matched['storeId'],
          );
          if (parsed > 0) {
            storeId = parsed;
          }
        }
      } catch (_) {}

      String? ordersLoadError;
      final results = await Future.wait<Object?>([
        _repository.loadBillingSummary().catchError((_) => <String, dynamic>{}),
        _repository.loadEntitlements().catchError((_) => <String, dynamic>{}),
        _repository.loadPlans(),
        _repository.loadBillingOrders().catchError((Object e) {
          ordersLoadError = '$e';
          return <Map<String, dynamic>>[];
        }),
        _repository.loadNotices().catchError((_) => <Map<String, dynamic>>[]),
      ]);

      if (!mounted) return;
      setState(() {
        _primarySaasStoreId = storeId;
        _summary = results[0] is Map
            ? Map<String, dynamic>.from(results[0] as Map)
            : const {};
        _entitlements = results[1] is Map
            ? Map<String, dynamic>.from(results[1] as Map)
            : const {};
        _plans = results[2] as List<Map<String, dynamic>>;
        _orders = results[3] as List<Map<String, dynamic>>;
        _notices = results[4] as List<Map<String, dynamic>>;
        _error = ordersLoadError;
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = e.toString();
        _loading = false;
      });
    }
  }

  Future<void> _openCheckoutDialog(Map<String, dynamic> plan) async {
    final code = v21Str(plan['planCode']);
    final name = v21Str(plan['name'], code);
    final amountFen = _billingCycle == 'YEARLY'
        ? v21Int(plan['yearlyPriceFen'])
        : v21Int(plan['monthlyPriceFen']);
    final balanceFen = v21Int(_summary['platformBalanceFen']);
    final canPayWithBalance = balanceFen >= amountFen && amountFen > 0;
    final cycleLabel = _billingCycle == 'YEARLY' ? '按年订阅（365 天）' : '按月订阅（30 天）';

    final choice = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('确认订阅 · $name'),
        content: SizedBox(
          width: 440,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              _kvRow('目标套餐', '$name ($code)'),
              _kvRow('订阅周期', cycleLabel),
              _kvRow('应付金额', v21FenYuan(amountFen), highlight: true),
              const Divider(height: 20),
              _kvRow(
                '当前平台预存余额',
                v21FenYuan(balanceFen),
                valueColor: canPayWithBalance
                    ? const Color(0xff059669)
                    : const Color(0xffd97706),
              ),
              const SizedBox(height: 8),
              Text(
                canPayWithBalance
                    ? '您的平台预存余额充足，点击「余额立即支付并开通」将实时扣款并立即生效/顺延有效期。'
                    : '当前平台预存余额不足，您可先生成待支付账单，完成线下/对公转账后由平台超管一键核销开通（或在平台充值后再使用余额支付）。',
                style: TextStyle(fontSize: 12, color: context.v21Ink2, height: 1.45),
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('取消'),
          ),
          OutlinedButton(
            key: const Key('saas-checkout-order-only-btn'),
            onPressed: () => Navigator.pop(ctx, 'ORDER_ONLY'),
            child: const Text('仅生成待支付账单'),
          ),
          FilledButton(
            key: const Key('saas-checkout-pay-balance-btn'),
            onPressed: canPayWithBalance
                ? () => Navigator.pop(ctx, 'PAY_BALANCE')
                : null,
            child: const Text('余额立即支付并开通'),
          ),
        ],
      ),
    );

    if (!mounted || choice == null || _submitting) return;
    setState(() => _submitting = true);
    try {
      final created = await _repository.createBillingOrder(
        planCode: code,
        billingCycle: _billingCycle,
        saasStoreId: _primarySaasStoreId,
      );
      final orderMap = created['order'] is Map
          ? Map<String, dynamic>.from(created['order'] as Map)
          : created;
      final orderNo = v21Str(orderMap['orderNo']);

      if (choice == 'PAY_BALANCE' && orderNo.isNotEmpty) {
        await _repository.payBillingOrderWithBalance(orderNo);
        if (!mounted) return;
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('余额支付成功！套餐 $name 已立即生效/续期（账单 $orderNo）')),
        );
        await _loadAll();
      } else {
        if (!mounted) return;
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('已生成待支付账单：$orderNo，可在「订阅账单与提醒」支付或联系平台核销')),
        );
        setState(() => _tab = 1);
        await _loadAll();
      }
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('订阅操作失败：$e')),
      );
    } finally {
      if (mounted) setState(() => _submitting = false);
    }
  }

  Future<void> _payExistingOrderWithBalance(Map<String, dynamic> order) async {
    final orderNo = v21Str(order['orderNo']);
    final amountFen = v21Int(order['amountFen']);
    final planCode = v21Str(order['planCode']);
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('确认使用平台余额支付'),
        content: Text(
          '确认使用平台预存余额支付账单 $orderNo（$planCode，金额 ${v21FenYuan(amountFen)}）并立即开通/续期套餐？',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('确认支付'),
          ),
        ],
      ),
    );
    if (!mounted || ok != true || _submitting) return;
    setState(() => _submitting = true);
    try {
      await _repository.payBillingOrderWithBalance(orderNo);
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('账单 $orderNo 已通过平台余额支付并生效')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('余额支付失败：$e')),
      );
    } finally {
      if (mounted) setState(() => _submitting = false);
    }
  }

  Future<void> _cancelOrder(String orderNo) async {
    if (_submitting) return;
    setState(() => _submitting = true);
    try {
      await _repository.cancelBillingOrder(orderNo);
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已取消待支付账单：$orderNo')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('取消账单失败：$e')),
      );
    } finally {
      if (mounted) setState(() => _submitting = false);
    }
  }

  Future<void> _markNoticeRead(int id) async {
    try {
      await _repository.markNoticeRead(id);
      await _loadAll();
    } catch (_) {}
  }

  Widget _kvRow(
    String label,
    String value, {
    bool highlight = false,
    Color? valueColor,
  }) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 4),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Text(label, style: TextStyle(fontSize: 12.5, color: context.v21Ink2)),
          Text(
            value,
            style: TextStyle(
              fontSize: highlight ? 16 : 13,
              fontWeight: highlight ? FontWeight.w800 : FontWeight.w600,
              color: valueColor ?? context.v21Ink,
            ),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final pendingCnt = _orders
        .where((o) {
          final st = v21Str(o['status']).toUpperCase();
          return st == 'CREATED' || st == 'PAYING';
        })
        .length;
    final billingTabTitle =
        pendingCnt > 0 ? '订阅账单与提醒 ($pendingCnt)' : '订阅账单与提醒';

    return Column(
      children: [
        V21L2TabBar(
          tabs: ['套餐与权益购买', billingTabTitle],
          selectedIndex: _tab,
          onSelect: (idx) => setState(() => _tab = idx),
        ),
        Expanded(
          child: _loading
              ? const Center(child: CircularProgressIndicator())
              : _error != null
                  ? Center(
                      child: Padding(
                        padding: const EdgeInsets.all(24),
                        child: V21ErrorBanner(
                          message: _error!,
                          onRetry: _loadAll,
                        ),
                      ),
                    )
                  : _tab == 0
                      ? _buildPlansTab(context)
                      : _buildBillingTab(context),
        ),
      ],
    );
  }

  Widget _buildPlansTab(BuildContext context) {
    final currentPlan = v21Str(
      _summary['planCode'] ?? _entitlements['planCode'],
      'FREE',
    );
    final subStatus = v21Str(_summary['subscriptionStatus'], 'ACTIVE');
    final expiresAt = v21Str(_summary['expiresAt'], '--');
    final remainDays = v21Int(_summary['remainingDays']);
    final balanceFen = v21Int(_summary['platformBalanceFen']);
    final pendingCnt = v21Int(_summary['pendingOrderCount']);
    final quotas = _entitlements['quotas'] is Map
        ? Map<String, dynamic>.from(_entitlements['quotas'] as Map)
        : <String, dynamic>{};
    final usage = _entitlements['usage'] is Map
        ? Map<String, dynamic>.from(_entitlements['usage'] as Map)
        : <String, dynamic>{};

    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              LayoutBuilder(
                builder: (ctx, c) {
                  final cols = c.maxWidth >= 820 ? 4 : 2;
                  final w = (c.maxWidth - (cols - 1) * 12) / cols;
                  return Wrap(
                    spacing: 12,
                    runSpacing: 12,
                    children: [
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '当前生效套餐',
                          value: currentPlan,
                          sub: '订阅状态：$subStatus',
                          valueColor: const Color(0xff2563eb),
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '有效期与剩余天数',
                          value: remainDays > 0 ? '$remainDays 天' : '基础版 / 待续期',
                          sub: expiresAt != '--' && expiresAt.length >= 10
                              ? '到期日：${expiresAt.substring(0, 10)}'
                              : '长期有效（免费版）',
                          valueColor: remainDays > 15
                              ? const Color(0xff059669)
                              : const Color(0xffd97706),
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '平台预存余额',
                          value: v21FenYuan(balanceFen),
                          sub: '可用于一键余额购买/续期套餐',
                          valueColor: const Color(0xff0f766e),
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '待支付订阅账单',
                          value: '$pendingCnt 笔',
                          sub: pendingCnt > 0
                              ? '请前往「订阅账单与提醒」完成支付'
                              : '无待处理账单',
                        ),
                      ),
                    ],
                  );
                },
              ),
              const SizedBox(height: 16),
              V21Card(
                title: '选择 SaaS 商业订阅套餐',
                subtitle: '支持平台预存余额实时扣款开通，或生成待支付账单由平台超管线下收款核销',
                trailing: Wrap(
                  spacing: 10,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    SegmentedButton<String>(
                      segments: const [
                        ButtonSegment(value: 'MONTHLY', label: Text('按月付费')),
                        ButtonSegment(value: 'YEARLY', label: Text('按年付费 · 更省')),
                      ],
                      selected: {_billingCycle},
                      onSelectionChanged: (s) =>
                          setState(() => _billingCycle = s.first),
                    ),
                    OutlinedButton.icon(
                      onPressed: _loadAll,
                      icon: const Icon(Icons.refresh_rounded, size: 15),
                      label: const Text('刷新'),
                    ),
                  ],
                ),
                child: _plans.isEmpty
                    ? const V21EmptyBox(title: '暂无在售 SaaS 套餐')
                    : Wrap(
                        spacing: 14,
                        runSpacing: 14,
                        children: [
                          for (final plan in _plans)
                            _buildPlanCard(context, plan, currentPlan),
                        ],
                      ),
              ),
              const SizedBox(height: 16),
              V21Card(
                title: '本月权益配额使用进度',
                subtitle: '升级更高版本套餐可立即扩展 AI 经营诊断、AI 助手问答与数据导入月度额度',
                child: Column(
                  children: [
                    _buildQuotaBar(
                      context,
                      'AI 经营诊断 (ai.diagnosis.run)',
                      usage['ai.diagnosis.run'],
                      quotas['ai.diagnosis.run'],
                    ),
                    _buildQuotaBar(
                      context,
                      'AI 经营助手对话与提案 (ai.chat.use)',
                      usage['ai.chat.use'],
                      quotas['ai.chat.use'],
                    ),
                    _buildQuotaBar(
                      context,
                      '历史经营账单 CSV 导入 (data.import.csv)',
                      usage['data.import.csv'],
                      quotas['data.import.csv'],
                    ),
                  ],
                ),
              ),
            ],
          ),
    );
  }

  Widget _buildPlanCard(
    BuildContext context,
    Map<String, dynamic> plan,
    String currentPlan,
  ) {
    final code = v21Str(plan['planCode']);
    final name = v21Str(plan['name'], code);
    final desc = v21Str(plan['description']);
    final monthlyFen = v21Int(plan['monthlyPriceFen']);
    final yearlyFen = v21Int(plan['yearlyPriceFen']);
    final priceFen = _billingCycle == 'YEARLY' ? yearlyFen : monthlyFen;
    final isCurrent = code.toUpperCase() == currentPlan.toUpperCase();
    final isFree = code.toUpperCase() == 'FREE';
    final savePct = (monthlyFen > 0 && yearlyFen > 0 && yearlyFen < monthlyFen * 12)
        ? (((monthlyFen * 12 - yearlyFen) * 100) / (monthlyFen * 12)).round()
        : 0;

    return Container(
      width: 280,
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        color: isCurrent
            ? (context.isDarkV21 ? context.v21AccentBg : const Color(0xfff0f7ff))
            : context.v21Subtle,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(
          color: isCurrent ? const Color(0xff2563eb) : context.v21Border,
          width: isCurrent ? 1.6 : 1.0,
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Text(
                name,
                style: TextStyle(
                  fontSize: 15,
                  fontWeight: FontWeight.w800,
                  color: context.v21Ink,
                ),
              ),
              if (isCurrent)
                const V21Badge('当前生效', tone: V21Tone.ok)
              else if (_billingCycle == 'YEARLY' && savePct > 0)
                V21Badge('年付省 $savePct%', tone: V21Tone.info)
              else
                V21Badge(code, tone: V21Tone.neutral),
            ],
          ),
          const SizedBox(height: 10),
          Row(
            crossAxisAlignment: CrossAxisAlignment.baseline,
            textBaseline: TextBaseline.alphabetic,
            children: [
              Text(
                '¥${(priceFen / 100).toStringAsFixed(0)}',
                style: TextStyle(
                  fontSize: 26,
                  fontWeight: FontWeight.w800,
                  color: context.v21Ink,
                ),
              ),
              const SizedBox(width: 4),
              Text(
                '/ ${_billingCycle == 'YEARLY' ? '年' : '月'}',
                style: TextStyle(fontSize: 12, color: context.v21Ink3),
              ),
            ],
          ),
          const SizedBox(height: 8),
          Text(
            desc.isNotEmpty ? desc : '标准 SaaS 商业运营能力套件',
            style: TextStyle(
              fontSize: 12,
              color: context.v21Ink2,
              height: 1.45,
            ),
          ),
          const SizedBox(height: 14),
          SizedBox(
            width: double.infinity,
            child: isFree
                ? OutlinedButton(
                    onPressed: null,
                    child: Text(isCurrent ? '当前使用中' : '永久免费基础版'),
                  )
                : FilledButton(
                    key: ValueKey('saas-plan-buy-$code'),
                    onPressed:
                        _submitting ? null : () => _openCheckoutDialog(plan),
                    child: Text(isCurrent ? '立即续费 $name' : '立即购买 $name'),
                  ),
          ),
        ],
      ),
    );
  }

  Widget _buildQuotaBar(
    BuildContext context,
    String title,
    Object? usedRaw,
    Object? limitRaw,
  ) {
    final used = (usedRaw as num?)?.toInt() ?? 0;
    final limit = (limitRaw as num?)?.toInt() ?? 0;
    final ratio = limit > 0 ? (used / limit).clamp(0.0, 1.0) : 0.0;
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Text(title, style: TextStyle(fontSize: 12.5, color: context.v21Ink2)),
              Text(
                limit > 0 ? '$used / $limit' : '$used / 不限或未开通',
                style: TextStyle(
                  fontSize: 12.5,
                  fontWeight: FontWeight.w700,
                  color: context.v21Ink,
                ),
              ),
            ],
          ),
          const SizedBox(height: 5),
          ClipRRect(
            borderRadius: BorderRadius.circular(4),
            child: LinearProgressIndicator(value: ratio, minHeight: 7),
          ),
        ],
      ),
    );
  }

  Widget _buildBillingTab(BuildContext context) {
    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              V21Card(
                title: '订阅账单明细',
                subtitle: '待支付账单支持直接使用平台预存余额支付，或线下转账后由平台超管一键核销开通',
                trailing: OutlinedButton.icon(
                  onPressed: _loadAll,
                  icon: const Icon(Icons.refresh_rounded, size: 15),
                  label: const Text('刷新账单'),
                ),
                child: _orders.isEmpty
                    ? const V21EmptyBox(
                        title: '暂无平台订阅账单',
                        subtitle: '前往「套餐与权益购买」选择套餐即可创建订阅账单',
                      )
                    : SingleChildScrollView(
                        scrollDirection: Axis.horizontal,
                        child: DataTable(
                          headingRowHeight: 38,
                          dataRowMinHeight: 46,
                          dataRowMaxHeight: 54,
                          columns: const [
                            DataColumn(label: Text('账单号')),
                            DataColumn(label: Text('套餐 / 周期')),
                            DataColumn(label: Text('应付金额')),
                            DataColumn(label: Text('状态')),
                            DataColumn(label: Text('创建时间')),
                            DataColumn(label: Text('支付时间')),
                            DataColumn(label: Text('操作')),
                          ],
                          rows: [
                            for (final o in _orders) ...[
                              () {
                                final orderNo = v21Str(o['orderNo']);
                                final status = v21Str(o['status']).toUpperCase();
                                final canPay =
                                    status == 'CREATED' || status == 'PAYING';
                                final (badgeLabel, tone) = switch (status) {
                                  'PAID' => ('已支付', V21Tone.ok),
                                  'CREATED' || 'PAYING' => ('待支付', V21Tone.warn),
                                  'CANCELLED' => ('已取消', V21Tone.neutral),
                                  _ => (status, V21Tone.info),
                                };
                                return DataRow(
                                  cells: [
                                    DataCell(
                                      Text(
                                        orderNo,
                                        style: const TextStyle(
                                          fontFamily: 'monospace',
                                          fontWeight: FontWeight.w600,
                                        ),
                                      ),
                                    ),
                                    DataCell(
                                      Text(
                                        '${v21Str(o['planCode'])} (${v21Str(o['billingCycle'])})',
                                      ),
                                    ),
                                    DataCell(
                                      Text(
                                        v21FenYuan(o['amountFen']),
                                        style: const TextStyle(
                                          fontWeight: FontWeight.w700,
                                        ),
                                      ),
                                    ),
                                    DataCell(V21Badge(badgeLabel, tone: tone)),
                                    DataCell(Text(v21Str(o['createdAt'], '--'))),
                                    DataCell(Text(v21Str(o['paidAt'], '--'))),
                                    DataCell(
                                      canPay
                                          ? Row(
                                              mainAxisSize: MainAxisSize.min,
                                              children: [
                                                FilledButton(
                                                  onPressed: _submitting
                                                      ? null
                                                      : () =>
                                                          _payExistingOrderWithBalance(
                                                            o,
                                                          ),
                                                  child: const Text('余额支付'),
                                                ),
                                                const SizedBox(width: 6),
                                                OutlinedButton(
                                                  onPressed: _submitting
                                                      ? null
                                                      : () =>
                                                          _cancelOrder(orderNo),
                                                  child: const Text('取消'),
                                                ),
                                              ],
                                            )
                                          : Text(
                                              '--',
                                              style: TextStyle(
                                                color: context.v21Ink3,
                                              ),
                                            ),
                                    ),
                                  ],
                                );
                              }(),
                            ],
                          ],
                        ),
                      ),
              ),
              const SizedBox(height: 16),
              V21Card(
                title: '站内到期与订阅提醒',
                child: _notices.isEmpty
                    ? Padding(
                        padding: const EdgeInsets.all(16),
                        child: Text(
                          '暂无站内提醒消息。',
                          style: TextStyle(color: context.v21Ink3),
                        ),
                      )
                    : Column(
                        children: [
                          for (final n in _notices)
                            Container(
                              margin: const EdgeInsets.only(bottom: 8),
                              padding: const EdgeInsets.all(12),
                              decoration: BoxDecoration(
                                color: context.v21Subtle,
                                borderRadius: BorderRadius.circular(8),
                                border: Border.all(color: context.v21Border),
                              ),
                              child: Row(
                                children: [
                                  Expanded(
                                    child: Column(
                                      crossAxisAlignment:
                                          CrossAxisAlignment.start,
                                      children: [
                                        Text(
                                          v21Str(n['title']),
                                          style: const TextStyle(
                                            fontWeight: FontWeight.w700,
                                          ),
                                        ),
                                        const SizedBox(height: 3),
                                        Text(
                                          v21Str(n['content']),
                                          style: TextStyle(
                                            fontSize: 12,
                                            color: context.v21Ink2,
                                          ),
                                        ),
                                      ],
                                    ),
                                  ),
                                  if (n['isRead'] == 1 || n['isRead'] == true)
                                    const V21Badge('已读', tone: V21Tone.neutral)
                                  else
                                    TextButton(
                                      onPressed: () =>
                                          _markNoticeRead(v21Int(n['id'])),
                                      child: const Text('标为已读'),
                                    ),
                                ],
                              ),
                            ),
                        ],
                      ),
              ),
            ],
          ),
    );
  }
}
