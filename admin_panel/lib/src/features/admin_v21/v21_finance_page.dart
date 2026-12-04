import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import '../daily_close/presentation/daily_reconciliation_page.dart';
import '../receivable_management/presentation/receivable_management_page.dart';
import 'admin_v21_theme.dart';
import 'v21_time_range_bar.dart';

/// 3. 财务与结算（L2：日结记录 / 渠道对账与差异 / 挂账管理 / 支付、商户与路由 / 充值流水）
class V21FinancePage extends StatefulWidget {
  const V21FinancePage({
    super.key,
    required this.appState,
    required this.client,
    this.initialTab = 0,
  });

  final AppState appState;
  final AdminApiClient client;
  final int initialTab;

  @override
  State<V21FinancePage> createState() => _V21FinancePageState();
}

class _V21FinancePageState extends State<V21FinancePage> {
  late int _tab = widget.initialTab;

  // Tab 1: 渠道对账与差异（默认近 7 天）
  late V21TimeRangeValue _reconRange =
      V21TimeRangeValue.fromPreset(V21TimePreset.days7);
  bool _loadingRecon = false;
  String? _reconError;
  Map<String, dynamic> _reconOverview = const {};
  List<Map<String, dynamic>> _reconBatches = const [];
  List<Map<String, dynamic>> _reconCases = const [];

  // Tab 3: 支付、商户与路由（微信 / 支付宝 / 银联云闪付 / 余额）
  bool _loadingPay = false;
  String? _payError;
  List<Map<String, dynamic>> _merchants = const [];
  List<Map<String, dynamic>> _routingRules = const [];
  bool _ninefoldEnabled = false;

  // Tab 4: 会员充值流水（默认当天、已到账、充值）
  late V21TimeRangeValue _rechargeRange =
      V21TimeRangeValue.fromPreset(V21TimePreset.today);
  String _rechargeStatus = 'success';
  String _rechargeBizType = 'RECHARGE';
  int _rechargePage = 1;
  int _rechargeTotal = 0;
  bool _loadingRecharges = false;
  String? _rechargeError;
  List<Map<String, dynamic>> _recharges = const [];
  Map<String, dynamic> _rechargeSummary = const {};

  @override
  void initState() {
    super.initState();
    if (_tab == 1) _loadRecon();
    if (_tab == 3) _loadPayments();
    if (_tab == 4) _loadRecharges();
  }

  @override
  void didUpdateWidget(covariant V21FinancePage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId) {
      if (_tab == 1) _loadRecon();
      if (_tab == 3) _loadPayments();
      if (_tab == 4) _loadRecharges();
    }
  }

  Future<void> _loadRecon() async {
    setState(() {
      _loadingRecon = true;
      _reconError = null;
    });
    final rangeQuery = <String, Object?>{
      'start_date': _reconRange.startIso,
      'end_date': _reconRange.endIso,
    };
    try {
      final ov = await widget.client.get(
        adminReconciliationOverviewEndpoint,
        query: rangeQuery,
      );
      List<Map<String, dynamic>> batches = const [];
      try {
        final bt = await widget.client.get(
          adminReconciliationBatchesEndpoint,
          query: rangeQuery,
        );
        batches = v21List(bt);
      } catch (_) {}
      final cs = await widget.client.get(
        adminReconciliationCasesEndpoint,
        query: rangeQuery,
      );
      if (!mounted) return;
      final ovMap = v21Map(ov);
      setState(() {
        _reconOverview = ovMap['data'] is Map ? v21Map(ovMap['data']) : ovMap;
        _reconBatches = batches;
        _reconCases = v21List(cs);
        _loadingRecon = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _reconError = e.toString();
        _loadingRecon = false;
      });
    }
  }

  Future<void> _loadPayments() async {
    setState(() {
      _loadingPay = true;
      _payError = null;
    });
    try {
      final allMerchants = <Map<String, dynamic>>[];
      for (final ch in const ['wechat', 'alipay', 'unionpay', 'balance']) {
        try {
          final mRaw = await widget.client.get(
            paymentMerchantsEndpoint,
            query: {'channel': ch},
          );
          final mm = v21Map(mRaw);
          for (final item in v21List(mm['owned'])) {
            allMerchants.add({...item, 'inherited': false});
          }
          for (final item in v21List(mm['inheritedTemplates'])) {
            allMerchants.add({...item, 'inherited': true});
          }
        } catch (_) {}
      }
      final rRaw = await widget.client.get(adminPaymentRoutingRulesListEndpoint);
      final nRaw = await widget.client.get(paymentNinefoldEndpoint);
      if (!mounted) return;
      final nm = v21Map(nRaw);
      final nd = nm['data'] is Map ? v21Map(nm['data']) : nm;
      setState(() {
        _merchants = allMerchants;
        _routingRules = v21List(rRaw);
        _ninefoldEnabled = v21Bool(nd['enabled']);
        _loadingPay = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _payError = e.toString();
        _loadingPay = false;
      });
    }
  }

  Future<void> _toggleNinefold(bool next) async {
    try {
      await widget.client.put(
        paymentNinefoldSaveEndpoint,
        body: {'enabled': next},
      );
      if (!mounted) return;
      setState(() => _ninefoldEnabled = next);
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(next ? '已开启夜间九折配置' : '已关闭夜间九折配置')),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('保存失败：$e')),
      );
    }
  }

  Future<void> _openAddMerchantDialog() async {
    String channel = 'wechat';
    final keyCtrl = TextEditingController(text: 'default');
    final appIdCtrl = TextEditingController();
    final mchIdCtrl = TextEditingController();
    final feeCtrl = TextEditingController(text: '0.6');
    final remarkCtrl = TextEditingController();

    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setModal) => AlertDialog(
          title: const Text('新增支付商户配置'),
          content: SizedBox(
            width: 440,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                DropdownButtonFormField<String>(
                  isExpanded: true,
                  initialValue: channel,
                  decoration: const InputDecoration(labelText: '支付渠道 *'),
                  items: const [
                    DropdownMenuItem(
                      value: 'wechat',
                      child: Text('微信支付 (WeChat Pay)'),
                    ),
                    DropdownMenuItem(
                      value: 'alipay',
                      child: Text('支付宝 (Alipay)'),
                    ),
                    DropdownMenuItem(
                      value: 'unionpay',
                      child: Text('银联云闪付 (UnionPay)'),
                    ),
                    DropdownMenuItem(
                      value: 'balance',
                      child: Text('储值余额通道'),
                    ),
                  ],
                  onChanged: (v) {
                    if (v != null) setModal(() => channel = v);
                  },
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: keyCtrl,
                  decoration: const InputDecoration(
                    labelText: '商户标识 (merchantKey) *',
                    hintText: 'default / branch_a / unionpay_main',
                  ),
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: appIdCtrl,
                  decoration: const InputDecoration(labelText: 'AppID / 应用号'),
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: mchIdCtrl,
                  decoration: const InputDecoration(labelText: '商户号 (MchID)'),
                ),
                const SizedBox(height: 10),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        controller: feeCtrl,
                        decoration: const InputDecoration(
                          labelText: '渠道费率 (%)',
                        ),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: TextField(
                        controller: remarkCtrl,
                        decoration: const InputDecoration(labelText: '备注'),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('保存商户'),
            ),
          ],
        ),
      ),
    );
    if (ok != true) return;
    try {
      await widget.client.put(
        paymentMerchantSaveEndpoint,
        body: {
          'channel': channel,
          'merchantKey': keyCtrl.text.trim().isEmpty
              ? 'default'
              : keyCtrl.text.trim(),
          'appId': appIdCtrl.text.trim(),
          'mchId': mchIdCtrl.text.trim(),
          'feeRate': feeCtrl.text.trim(),
          'remark': remarkCtrl.text.trim(),
          'enabled': true,
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已保存 $channel 商户配置')),
      );
      await _loadPayments();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('保存商户失败：$e')),
      );
    }
  }

  Future<void> _testChannelReadiness(String channelCode, String title) async {
    try {
      final raw = await widget.client.post(
        adminPaymentChannelTestEndpoint
            .withPathParams({'channel': channelCode}),
        body: {
          'amount': 0.01,
          'terminal': 'admin-panel',
          'idempotencyKey':
              'test-$channelCode-${DateTime.now().millisecondsSinceEpoch}',
        },
      );
      if (!mounted) return;
      final m = v21Map(raw);
      final data = m['data'] is Map ? v21Map(m['data']) : m;
      final status = v21Str(data['status'], 'DONE');
      final err = v21Str(data['error']);
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            err.isNotEmpty
                ? '$title 就绪检测：$status ($err)'
                : '$title 就绪检测：$status',
          ),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('$title 检测异常：$e')),
      );
    }
  }

  Future<void> _loadRecharges({int? page}) async {
    final targetPage = page ?? _rechargePage;
    setState(() {
      _rechargePage = targetPage;
      _loadingRecharges = true;
      _rechargeError = null;
    });
    try {
      final raw = await widget.client.get(
        adminMemberRechargeListV21Endpoint,
        query: {
          'createdStart': _rechargeRange.startIso,
          'createdEnd': _rechargeRange.endIso,
          if (_rechargeStatus.isNotEmpty) 'status': _rechargeStatus,
          if (_rechargeBizType.isNotEmpty) 'bizType': _rechargeBizType,
          'page': targetPage,
          'pageSize': 50,
        },
      );
      if (!mounted) return;
      final rawMap = v21Map(raw);
      final rows = v21List(raw);
      final summaryRaw = rawMap['summary'];
      final summaryMap = summaryRaw is Map ? v21Map(summaryRaw) : const <String, dynamic>{};
      final total = v21Int(rawMap['total'], rows.length);
      setState(() {
        _recharges = rows;
        _rechargeSummary = summaryMap;
        _rechargeTotal = total;
        _loadingRecharges = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _rechargeError = e.toString();
        _loadingRecharges = false;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    return Column(
      children: [
        V21L2TabBar(
          tabs: const ['日结记录', '渠道对账与差异', '挂账管理', '支付、商户与路由', '充值流水'],
          selectedIndex: _tab,
          onSelect: (idx) {
            setState(() => _tab = idx);
            if (idx == 1 && _reconOverview.isEmpty) _loadRecon();
            if (idx == 3 && _merchants.isEmpty) _loadPayments();
            if (idx == 4 && _recharges.isEmpty) _loadRecharges();
          },
        ),
        Expanded(
          child: switch (_tab) {
            0 => DailyCloseRecordPage(
                key: ValueKey('v21-daily-${widget.appState.currentShopId}'),
                client: widget.client,
                permissions: widget.appState.permissions,
                isSuperAdmin: widget.appState.isSuperAdmin,
                currentShopId: widget.appState.currentShopId,
              ),
            1 => _buildReconTab(context),
            2 => Padding(
                padding: const EdgeInsets.all(14),
                child: ReceivableManagementPage(
                  key: ValueKey('v21-recv-${widget.appState.currentShopId}'),
                  client: widget.client,
                  permissions: widget.appState.permissions,
                  currentShopId: widget.appState.currentShopId,
                ),
              ),
            3 => _buildPaymentsTab(context),
            _ => _buildRechargesTab(context),
          },
        ),
      ],
    );
  }

  Widget _buildReconTab(BuildContext context) {
    final l1 = v21Map(_reconOverview['layer1_order_vs_ledger']);
    final l2 = v21Map(_reconOverview['layer2_ledger_vs_channel']);
    final l3 = v21Map(_reconOverview['layer3_fee_and_settlement']);
    final l1DiffFen = v21Int(l1['diff_fen'] ?? _reconOverview['diff_fen']);
    final openCasesCount = v21Int(
      _reconOverview['open_cases_count'],
      _reconCases.where((c) => v21Str(c['status']) != 'CLOSED').length,
    );
    final batchCount = v21Int(l2['imported_batches'], _reconBatches.length);
    final netSettleFen = v21Int(l3['net_settlement_fen']);
    final feeFen = v21Int(l3['channel_fee_fen']);

    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 36),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              V21TimeRangeBar(
                value: _reconRange,
                todayLabel: '当天',
                presets: const [
                  V21TimePreset.today,
                  V21TimePreset.days7,
                  V21TimePreset.days30,
                ],
                onChanged: (next) {
                  setState(() => _reconRange = next);
                  _loadRecon();
                },
                onRefresh: _loadRecon,
                loading: _loadingRecon,
              ),
              const SizedBox(height: 14),
              if (_reconError != null) ...[
                V21ErrorBanner(message: _reconError!, onRetry: _loadRecon),
                const SizedBox(height: 12),
              ],
              LayoutBuilder(
                builder: (context, constraints) {
                  final cols = constraints.maxWidth >= 880 ? 4 : 2;
                  final w = (constraints.maxWidth - (cols - 1) * 12) / cols;
                  return Wrap(
                    spacing: 12,
                    runSpacing: 12,
                    children: [
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '第一层：订单 vs 内部支付台账',
                          value: '${v21FenYuan(l1DiffFen)} 差额',
                          sub: l1DiffFen == 0 ? '订单与内部台账平衡' : '发现台账差异待核查',
                          valueColor: l1DiffFen == 0
                              ? context.v21Success
                              : context.v21Danger,
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '第二层：内部台账 vs 渠道账单',
                          value: '$batchCount 批次已核',
                          sub: '微信/支付宝官方对账单比对',
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '第三层：渠道手续费与结算净额',
                          value: v21FenYuan(netSettleFen),
                          sub: '渠道手续费 ${v21FenYuan(feeFen)}',
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '待处理长短款差异单',
                          value: '$openCasesCount 单',
                          sub: openCasesCount == 0
                              ? '所选时间范围内全部平账'
                              : '存在待跟进差异工单',
                          valueColor: openCasesCount == 0
                              ? context.v21Success
                              : context.v21Warn,
                        ),
                      ),
                    ],
                  );
                },
              ),
              if (_reconBatches.isNotEmpty) ...[
                const SizedBox(height: 14),
                V21Card(
                  title: '已导入渠道对账单批次（${_reconBatches.length}）',
                  subtitle:
                      '统计范围：${_reconRange.startIso} ~ ${_reconRange.endIso}',
                  child: SingleChildScrollView(
                    scrollDirection: Axis.horizontal,
                    child: DataTable(
                      columns: const [
                        DataColumn(label: Text('导入批次号')),
                        DataColumn(label: Text('账单归属日')),
                        DataColumn(label: Text('渠道')),
                        DataColumn(label: Text('交易笔数')),
                        DataColumn(label: Text('渠道总金额')),
                        DataColumn(label: Text('手续费')),
                      ],
                      rows: [
                        for (final b in _reconBatches)
                          DataRow(
                            cells: [
                              DataCell(
                                Text(
                                  v21Str(
                                    b['batch_no'] ?? b['batchNo'],
                                    '#${b['id']}',
                                  ),
                                ),
                              ),
                              DataCell(
                                Text(
                                  v21Str(
                                    b['statement_date'] ?? b['statementDate'],
                                    '-',
                                  ),
                                ),
                              ),
                              DataCell(Text(v21Str(b['channel'], '-'))),
                              DataCell(
                                Text(
                                  '${v21Int(b['total_count'] ?? b['totalCount'])} 笔',
                                ),
                              ),
                              DataCell(
                                Text(
                                  v21FenYuan(
                                    b['total_amount_fen'] ??
                                        b['totalAmountFen'],
                                  ),
                                ),
                              ),
                              DataCell(
                                Text(
                                  v21FenYuan(
                                    b['total_fee_fen'] ?? b['totalFeeFen'],
                                  ),
                                ),
                              ),
                            ],
                          ),
                      ],
                    ),
                  ),
                ),
              ],
              const SizedBox(height: 14),
              V21Card(
                title: '渠道对账差异工单明细（GET /admin/reconciliation/cases）',
                subtitle:
                    '按时间范围 ${_reconRange.startIso} ~ ${_reconRange.endIso} 核对长短款差异',
                child: _loadingRecon
                    ? const Padding(
                        padding: EdgeInsets.all(24),
                        child: Center(child: CircularProgressIndicator()),
                      )
                    : _reconCases.isEmpty
                        ? const V21EmptyBox(
                            title: '当前时间范围无未处理对账差异工单',
                            subtitle: '所有已导入的对账批次账实一致',
                            icon: Icons.verified_outlined,
                          )
                        : SingleChildScrollView(
                            scrollDirection: Axis.horizontal,
                            child: DataTable(
                              columns: const [
                                DataColumn(label: Text('差异单号')),
                                DataColumn(label: Text('渠道')),
                                DataColumn(label: Text('差异类型')),
                                DataColumn(label: Text('差异金额')),
                                DataColumn(label: Text('状态')),
                              ],
                              rows: [
                                for (final c in _reconCases)
                                  DataRow(
                                    cells: [
                                      DataCell(
                                        Text(
                                          v21Str(
                                            c['case_no'] ?? c['caseNo'],
                                            '#${c['id'] ?? '-'}',
                                          ),
                                        ),
                                      ),
                                      DataCell(Text(v21Str(c['channel'], '-'))),
                                      DataCell(
                                        Text(
                                          v21Str(
                                            c['discrepancy_type'] ??
                                                c['discrepancyType'] ??
                                                c['type'],
                                            '-',
                                          ),
                                        ),
                                      ),
                                      DataCell(
                                        Text(
                                          c['diff_fen'] != null
                                              ? v21FenYuan(c['diff_fen'])
                                              : v21Yuan(c['diffAmount'] ?? 0),
                                        ),
                                      ),
                                      DataCell(
                                        V21Badge(
                                          v21Str(c['status'], 'OPEN'),
                                          tone: const {'RESOLVED', 'CLOSED'}
                                                  .contains(v21Str(c['status']))
                                              ? V21Tone.ok
                                              : V21Tone.warn,
                                        ),
                                      ),
                                    ],
                                  ),
                              ],
                            ),
                          ),
              ),
            ],
          ),
    );
  }

  Widget _buildPaymentsTab(BuildContext context) {
    final channels = [
      (
        'online_wechat',
        '微信支付',
        'WeChat Pay V3/V2 商户通道',
        Icons.chat_bubble_outline,
      ),
      (
        'online_alipay',
        '支付宝支付',
        'Alipay 当面付/刷脸收款通道',
        Icons.account_balance_wallet_outlined,
      ),
      (
        'online_unionpay',
        '银联云闪付',
        'UnionPay 银联二维码与云闪付通道',
        Icons.credit_card_outlined,
      ),
      (
        'online_balance',
        '会员储值余额',
        '店内储值钱包扣款与组合支付',
        Icons.savings_outlined,
      ),
    ];

    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (_payError != null) ...[
                V21ErrorBanner(message: _payError!, onRetry: _loadPayments),
                const SizedBox(height: 12),
              ],
              V21Card(
                title: '多渠道支付接入能力',
                subtitle: '支持微信支付、支付宝、银联云闪付及会员余额通道就绪检测',
                trailing: Wrap(
                  spacing: 8,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        const Text('夜间九折', style: TextStyle(fontSize: 12)),
                        Switch(
                          value: _ninefoldEnabled,
                          onChanged: _toggleNinefold,
                        ),
                      ],
                    ),
                    FilledButton.icon(
                      onPressed: _openAddMerchantDialog,
                      icon: const Icon(Icons.add, size: 16),
                      label: const Text('新增商户配置'),
                    ),
                  ],
                ),
                child: Wrap(
                  spacing: 12,
                  runSpacing: 12,
                  children: [
                    for (final ch in channels)
                      SizedBox(
                        width: 280,
                        child: Container(
                          padding: const EdgeInsets.all(13),
                          decoration: BoxDecoration(
                            color: context.v21Subtle,
                            borderRadius: BorderRadius.circular(9),
                            border: Border.all(color: context.v21Border),
                          ),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Row(
                                children: [
                                  Icon(ch.$4, size: 18, color: context.v21Accent),
                                  const SizedBox(width: 7),
                                  Expanded(
                                    child: Text(
                                      ch.$2,
                                      style: const TextStyle(
                                        fontWeight: FontWeight.w700,
                                        fontSize: 13.5,
                                      ),
                                    ),
                                  ),
                                  const V21Badge('支持', tone: V21Tone.ok),
                                ],
                              ),
                              const SizedBox(height: 4),
                              Text(
                                ch.$3,
                                style: TextStyle(
                                  fontSize: 11.5,
                                  color: context.v21Ink3,
                                ),
                              ),
                              const SizedBox(height: 10),
                              OutlinedButton(
                                onPressed: () =>
                                    _testChannelReadiness(ch.$1, ch.$2),
                                child: const Text('通道就绪自检'),
                              ),
                            ],
                          ),
                        ),
                      ),
                  ],
                ),
              ),
              const SizedBox(height: 14),
              V21Card(
                title: '已配置支付商户列表',
                subtitle: '敏感私钥与证书仅以掩码展示，严禁在管理端暴露明文凭证',
                trailing: OutlinedButton.icon(
                  onPressed: _loadingPay ? null : _loadPayments,
                  icon: const Icon(Icons.refresh, size: 15),
                  label: const Text('刷新'),
                ),
                child: _loadingPay
                    ? const Padding(
                        padding: EdgeInsets.all(24),
                        child: Center(child: CircularProgressIndicator()),
                      )
                    : _merchants.isEmpty
                        ? const V21EmptyBox(
                            title: '尚未配置支付商户',
                            subtitle: '点击右上角“新增商户配置”添加微信/支付宝/银联商户号',
                          )
                        : SingleChildScrollView(
                            scrollDirection: Axis.horizontal,
                            child: DataTable(
                              columns: const [
                                DataColumn(label: Text('渠道')),
                                DataColumn(label: Text('商户标识')),
                                DataColumn(label: Text('商户号')),
                                DataColumn(label: Text('AppID')),
                                DataColumn(label: Text('状态')),
                                DataColumn(label: Text('备注')),
                              ],
                              rows: [
                                for (final m in _merchants)
                                  DataRow(
                                    cells: [
                                      DataCell(
                                        V21Badge(
                                          _channelLabel(v21Str(m['channel'])),
                                          tone: V21Tone.info,
                                        ),
                                      ),
                                      DataCell(
                                        Text(
                                          v21Str(
                                            m['merchantKey'] ??
                                                m['merchant_key'],
                                            'default',
                                          ),
                                        ),
                                      ),
                                      DataCell(
                                        Text(
                                          v21Str(
                                            m['mchId'] ?? m['mch_id'],
                                            '-',
                                          ),
                                        ),
                                      ),
                                      DataCell(
                                        Text(
                                          v21Str(
                                            m['appId'] ?? m['app_id'],
                                            '-',
                                          ),
                                        ),
                                      ),
                                      DataCell(
                                        V21Badge(
                                          v21Bool(m['enabled'], true)
                                              ? '启用'
                                              : '停用',
                                          tone: v21Bool(m['enabled'], true)
                                              ? V21Tone.ok
                                              : V21Tone.neutral,
                                        ),
                                      ),
                                      DataCell(Text(v21Str(m['remark'], '-'))),
                                    ],
                                  ),
                              ],
                            ),
                          ),
              ),
              if (_routingRules.isNotEmpty) ...[
                const SizedBox(height: 14),
                V21Card(
                  title: '商户路由分流规则（${_routingRules.length} 条）',
                  child: Column(
                    children: [
                      for (final r in _routingRules)
                        ListTile(
                          dense: true,
                          title: Text(
                            v21Str(
                              r['name'] ?? r['ruleName'],
                              '规则 #${r['id']}',
                            ),
                          ),
                          subtitle: Text(
                            '目标商户：${v21Str(r['targetMerchantKey'] ?? r['merchantKey'], 'default')}',
                          ),
                          trailing: V21Badge(
                            v21Bool(r['enabled'], true) ? '生效中' : '停用',
                            tone: v21Bool(r['enabled'], true)
                                ? V21Tone.ok
                                : V21Tone.neutral,
                          ),
                        ),
                    ],
                  ),
                ),
              ],
            ],
          ),
    );
  }

  Widget _buildRechargesTab(BuildContext context) {
    final hasSummary = _rechargeSummary.isNotEmpty;
    final rechargeCount = hasSummary
        ? v21Int(
            _rechargeSummary['successCount'] ??
                _rechargeSummary['rechargeCount'],
            _recharges.length,
          )
        : _recharges.length;
    final totalPrincipal = hasSummary
        ? v21Double(
            _rechargeSummary['principalTotal'] ??
                _rechargeSummary['rechargePrincipal'],
          )
        : _recharges.fold<double>(
            0,
            (sum, r) =>
                sum + v21Double(r['rechargeAmount'] ?? r['recharge_amount']),
          );
    final totalGift = hasSummary
        ? v21Double(
            _rechargeSummary['giftTotal'] ?? _rechargeSummary['rechargeGift'],
          )
        : _recharges.fold<double>(
            0,
            (sum, r) => sum + v21Double(r['giftAmount'] ?? r['gift_amount']),
          );
    final totalAmount = hasSummary
        ? v21Double(
            _rechargeSummary['creditedTotal'] ??
                _rechargeSummary['rechargeTotal'],
          )
        : _recharges.fold<double>(
            0,
            (sum, r) => sum + v21Double(r['totalAmount'] ?? r['total_amount']),
          );
    final deductCount = v21Int(_rechargeSummary['deductCount']);
    final deductTotal = v21Double(_rechargeSummary['deductTotal']);
    final totalPages = (_rechargeTotal <= 0) ? 1 : ((_rechargeTotal + 49) ~/ 50);

    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 36),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              V21TimeRangeBar(
                value: _rechargeRange,
                todayLabel: '当天',
                presets: const [
                  V21TimePreset.today,
                  V21TimePreset.days7,
                  V21TimePreset.days30,
                ],
                onChanged: (next) {
                  setState(() => _rechargeRange = next);
                  _loadRecharges(page: 1);
                },
                onRefresh: () => _loadRecharges(),
                loading: _loadingRecharges,
              ),
              const SizedBox(height: 10),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  const Text(
                    '状态：',
                    style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600),
                  ),
                  for (final opt in const [
                    ('', '全部'),
                    ('success', '已到账'),
                    ('pending', '待支付'),
                    ('cancelled', '已取消'),
                  ])
                    ChoiceChip(
                      label: Text(opt.$2),
                      selected: _rechargeStatus == opt.$1,
                      onSelected: (selected) {
                        if (!selected || _rechargeStatus == opt.$1) return;
                        setState(() => _rechargeStatus = opt.$1);
                        _loadRecharges(page: 1);
                      },
                    ),
                  const SizedBox(width: 12),
                  const Text(
                    '类型：',
                    style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600),
                  ),
                  for (final opt in const [
                    ('', '全部'),
                    ('RECHARGE', '充值'),
                    ('ADMIN_DEDUCT', '扣减'),
                  ])
                    ChoiceChip(
                      label: Text(opt.$2),
                      selected: _rechargeBizType == opt.$1,
                      onSelected: (selected) {
                        if (!selected || _rechargeBizType == opt.$1) return;
                        setState(() => _rechargeBizType = opt.$1);
                        _loadRecharges(page: 1);
                      },
                    ),
                ],
              ),
              const SizedBox(height: 14),
              if (_rechargeError != null) ...[
                V21ErrorBanner(
                  message: _rechargeError!,
                  onRetry: () => _loadRecharges(),
                ),
                const SizedBox(height: 12),
              ],
              LayoutBuilder(
                builder: (context, constraints) {
                  final cols = constraints.maxWidth >= 880 ? 4 : 2;
                  final w = (constraints.maxWidth - (cols - 1) * 12) / cols;
                  return Wrap(
                    spacing: 12,
                    runSpacing: 12,
                    children: [
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '筛选区间充值笔数',
                          value: '$rechargeCount 笔',
                          sub: deductCount > 0
                              ? '${_rechargeRange.startIso} ~ ${_rechargeRange.endIso}（扣减 $deductCount 笔 ${v21Yuan(deductTotal)}）'
                              : '${_rechargeRange.startIso} ~ ${_rechargeRange.endIso}',
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '实充本金总额',
                          value: v21Yuan(totalPrincipal),
                          valueColor: context.v21Success,
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '赠送金额合计',
                          value: v21Yuan(totalGift),
                          valueColor: context.v21Warn,
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '会员入账合计',
                          value: v21Yuan(totalAmount),
                          valueColor: context.v21Accent,
                        ),
                      ),
                    ],
                  );
                },
              ),
              const SizedBox(height: 14),
              V21Card(
                title: '会员储值充值订单流水（GET /admin/member/recharge/list）',
                subtitle: '默认筛选当天已到账充值，支持按状态、业务类型及分页检索',
                child: _loadingRecharges
                    ? const Padding(
                        padding: EdgeInsets.all(24),
                        child: Center(child: CircularProgressIndicator()),
                      )
                    : _recharges.isEmpty
                        ? const V21EmptyBox(
                            title: '该筛选条件下暂无充值流水',
                            subtitle: '可切换时间范围、状态或业务类型查看历史流水',
                          )
                        : Column(
                            crossAxisAlignment: CrossAxisAlignment.stretch,
                            children: [
                              SingleChildScrollView(
                                scrollDirection: Axis.horizontal,
                                child: DataTable(
                                  columns: const [
                                    DataColumn(label: Text('流水单号 / 备注')),
                                    DataColumn(label: Text('业务类型')),
                                    DataColumn(label: Text('支付渠道 / 方式')),
                                    DataColumn(label: Text('本金')),
                                    DataColumn(label: Text('赠送金')),
                                    DataColumn(label: Text('变动总额')),
                                    DataColumn(label: Text('状态')),
                                    DataColumn(label: Text('时间')),
                                  ],
                                  rows: [
                                    for (final r in _recharges)
                                      _buildRechargeRow(context, r),
                                  ],
                                ),
                              ),
                              if (_rechargeTotal > 50 || _rechargePage > 1) ...[
                                const SizedBox(height: 12),
                                Row(
                                  mainAxisAlignment: MainAxisAlignment.end,
                                  children: [
                                    Text(
                                      '第 $_rechargePage / $totalPages 页（共 $_rechargeTotal 条）',
                                      style: const TextStyle(fontSize: 12),
                                    ),
                                    const SizedBox(width: 12),
                                    OutlinedButton(
                                      onPressed: _rechargePage > 1 &&
                                              !_loadingRecharges
                                          ? () => _loadRecharges(
                                                page: _rechargePage - 1,
                                              )
                                          : null,
                                      child: const Text('上一页'),
                                    ),
                                    const SizedBox(width: 8),
                                    OutlinedButton(
                                      onPressed: _rechargePage < totalPages &&
                                              !_loadingRecharges
                                          ? () => _loadRecharges(
                                                page: _rechargePage + 1,
                                              )
                                          : null,
                                      child: const Text('下一页'),
                                    ),
                                  ],
                                ),
                              ],
                            ],
                          ),
              ),
            ],
          ),
    );
  }

  DataRow _buildRechargeRow(BuildContext context, Map<String, dynamic> r) {
    final bizType = v21Str(r['bizType'] ?? r['biz_type'], 'RECHARGE')
        .toUpperCase();
    final totalRaw = v21Double(r['totalAmount'] ?? r['total_amount']);
    final isDeduct = bizType == 'ADMIN_DEDUCT' || totalRaw < 0;
    final principalRaw = v21Double(r['rechargeAmount'] ?? r['recharge_amount']);
    final giftRaw = v21Double(r['giftAmount'] ?? r['gift_amount']);
    final remark = v21Str(r['remark']);
    final orderNo = v21Str(r['orderNo'] ?? r['order_no'], '#${r['id']}');
    final channelText = _channelWithMethodLabel(
      v21Str(r['channel']),
      v21Str(r['paymentMethod'] ?? r['payment_method']),
    );
    final statusRaw = v21Str(r['status']).toLowerCase();
    final (statusLabel, statusTone) = _rechargeStatusBadge(statusRaw);

    return DataRow(
      cells: [
        DataCell(
          Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Text(orderNo),
              if (remark.isNotEmpty)
                Text(
                  remark,
                  style: TextStyle(fontSize: 11, color: context.v21Ink3),
                  overflow: TextOverflow.ellipsis,
                ),
            ],
          ),
        ),
        DataCell(
          V21Badge(
            isDeduct ? '余额扣减' : '储值充值',
            tone: isDeduct ? V21Tone.warn : V21Tone.ok,
          ),
        ),
        DataCell(Text(channelText)),
        DataCell(
          Text(
            _signedYuan(principalRaw, forceNegative: isDeduct),
            style: isDeduct ? TextStyle(color: context.v21Warn) : null,
          ),
        ),
        DataCell(Text(_signedYuan(giftRaw, forceNegative: isDeduct && giftRaw != 0))),
        DataCell(
          Text(
            _signedYuan(totalRaw, forceNegative: isDeduct),
            style: TextStyle(
              fontWeight: FontWeight.w700,
              color: isDeduct ? context.v21Warn : null,
            ),
          ),
        ),
        DataCell(V21Badge(statusLabel, tone: statusTone)),
        DataCell(
          Text(
            v21Str(
              r['createdAt'] ?? r['created_at'] ?? r['pay_time'],
              '-',
            ),
          ),
        ),
      ],
    );
  }

  static String _signedYuan(double value, {bool forceNegative = false}) {
    final abs = value.abs();
    if (forceNegative || value < 0) {
      return '-¥${abs.toStringAsFixed(2)}';
    }
    return '¥${abs.toStringAsFixed(2)}';
  }

  static (String, V21Tone) _rechargeStatusBadge(String raw) {
    switch (raw) {
      case 'success':
      case 'paid':
        return ('已到账', V21Tone.ok);
      case 'pending':
        return ('待支付', V21Tone.warn);
      case 'cancelled':
      case 'canceled':
        return ('已取消', V21Tone.neutral);
      default:
        return (raw.isEmpty ? '已到账' : raw, V21Tone.neutral);
    }
  }

  static String _paymentMethodLabel(String raw) {
    switch (raw.trim().toUpperCase()) {
      case 'CASH':
        return '现金';
      case 'WECHAT':
        return '微信';
      case 'ALIPAY':
        return '支付宝';
      case 'CARD':
        return '刷卡';
      case 'OTHER':
        return '其他';
      default:
        return '';
    }
  }

  static String _channelWithMethodLabel(String channel, String paymentMethod) {
    final base = _channelLabel(channel);
    final pm = _paymentMethodLabel(paymentMethod);
    if (pm.isEmpty || base.contains(pm)) return base;
    return '$base · $pm';
  }

  static String _channelLabel(String raw) {
    final c = raw.toLowerCase();
    if (c == 'admin') return '门店人工';
    if (c.contains('wechat') || c == 'wx') return '微信支付';
    if (c.contains('alipay') || c == 'ali') return '支付宝';
    if (c.contains('union')) return '银联云闪付';
    if (c.contains('balance')) return '储值余额';
    if (c.contains('cash')) return '现金';
    return raw.isEmpty ? '微信支付' : raw;
  }
}
