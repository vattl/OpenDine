import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import 'admin_v21_theme.dart';

/// 10. SaaS 超级管理（开发者平台管理端）
/// L2：租户生命周期管理（注册/充值/变更套餐/停用恢复/二次确认注销） / 平台套餐与资金台账
class V21SaasSuperPage extends StatefulWidget {
  const V21SaasSuperPage({super.key, required this.client});

  final AdminApiClient client;

  @override
  State<V21SaasSuperPage> createState() => _V21SaasSuperPageState();
}

class _V21SaasSuperPageState extends State<V21SaasSuperPage> {
  int _tab = 0;

  bool _loading = true;
  String? _error;
  List<Map<String, dynamic>> _tenants = const [];
  int _totalCount = 0;
  int _activeCount = 0;
  int _totalStores = 0;
  int _totalBalanceFen = 0;

  List<Map<String, dynamic>> _plans = const [];
  List<Map<String, dynamic>> _ledger = const [];
  List<Map<String, dynamic>> _billingOrders = const [];
  List<Map<String, dynamic>> _applications = const [];
  int _pendingAppCount = 0;

  @override
  void initState() {
    super.initState();
    _loadAll();
  }

  Future<void> _loadAll() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final tRaw = await widget.client.get(adminSaasSuperTenantsEndpoint);
      final pRaw = await widget.client.get(adminSaasSuperPlansEndpoint);
      Map<String, dynamic> am = const {};
      try {
        final aRaw = await widget.client.get(adminSaasSuperApplicationsEndpoint);
        am = v21Map(aRaw);
      } catch (_) {}
      List<Map<String, dynamic>> billingOrders = const [];
      try {
        final boRaw = await widget.client.get(adminSaasSuperBillingOrdersEndpoint);
        billingOrders = v21List(v21Map(boRaw)['items']);
      } catch (_) {}
      final tm = v21Map(tRaw);
      final pm = v21Map(pRaw);
      if (!mounted) return;
      setState(() {
        _tenants = v21List(tm['items']);
        _totalCount = v21Int(tm['totalCount'], _tenants.length);
        _activeCount = v21Int(tm['activeCount']);
        _totalStores = v21Int(tm['totalStores']);
        _totalBalanceFen = v21Int(tm['totalBalanceFen']);
        _plans = v21List(pm['plans']);
        _ledger = v21List(pm['ledger']);
        _billingOrders = billingOrders;
        _applications = v21List(am['items']);
        _pendingAppCount = v21Int(am['pendingCount']);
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

  Future<void> _confirmBillingOrderPaid(Map<String, dynamic> order) async {
    final orderNo = v21Str(order['orderNo']);
    final txnCtrl = TextEditingController();
    final remarkCtrl = TextEditingController(text: '线下对公/微信收款核销开通');
    String channel = 'OFFLINE_TRANSFER';
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setModal) => AlertDialog(
          title: Text('确认收款并开通 · $orderNo'),
          content: SizedBox(
            width: 400,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '租户：${v21Str(order['tenantName'])} · 套餐：${v21Str(order['planCode'])} (${v21Str(order['billingCycle'])}) · 金额：${v21FenYuan(order['amountFen'])}',
                  style: TextStyle(fontSize: 12.5, color: context.v21Ink2),
                ),
                const SizedBox(height: 12),
                DropdownButtonFormField<String>(
                  isExpanded: true,
                  initialValue: channel,
                  decoration: const InputDecoration(labelText: '收款渠道'),
                  items: const [
                    DropdownMenuItem(value: 'OFFLINE_TRANSFER', child: Text('对公/线下转账')),
                    DropdownMenuItem(value: 'WECHAT', child: Text('微信转账/收款码')),
                    DropdownMenuItem(value: 'ALIPAY', child: Text('支付宝转账')),
                  ],
                  onChanged: (v) {
                    if (v != null) setModal(() => channel = v);
                  },
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: txnCtrl,
                  decoration: const InputDecoration(
                    labelText: '外部流水/凭证号（可选）',
                    hintText: '留空自动生成 MANUAL-单号',
                  ),
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: remarkCtrl,
                  decoration: const InputDecoration(labelText: '核销备注'),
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
              child: const Text('确认收款并开通'),
            ),
          ],
        ),
      ),
    );
    if (ok != true) return;
    try {
      await widget.client.post(
        adminSaasSuperConfirmOrderPaidEndpoint
            .withPathParams({'orderNo': orderNo}),
        body: {
          'channel': channel,
          if (txnCtrl.text.trim().isNotEmpty) 'providerTxnId': txnCtrl.text.trim(),
          'remark': remarkCtrl.text.trim(),
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已确认收款并激活租户订阅（账单 $orderNo）')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('核销失败：$e')),
      );
    }
  }

  Future<void> _openRegisterDialog() async {
    final nameCtrl = TextEditingController();
    final storeCtrl = TextEditingController();
    final codeCtrl = TextEditingController();
    final balCtrl = TextEditingController(text: '500');
    final daysCtrl = TextEditingController(text: '365');
    String planCode =
        _plans.isNotEmpty ? v21Str(_plans.first['planCode'], 'PRO') : 'PRO';

    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setModal) => AlertDialog(
          title: const Text('注册开通新 SaaS 租户'),
          content: SizedBox(
            width: 440,
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  TextField(
                    controller: nameCtrl,
                    decoration: const InputDecoration(
                      labelText: '商户/品牌名称 *',
                      hintText: '例如：川香楼餐饮连锁',
                    ),
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: storeCtrl,
                    decoration: const InputDecoration(
                      labelText: '默认初始门店名称',
                      hintText: '留空默认“品牌名（总店）”',
                    ),
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: codeCtrl,
                    decoration: const InputDecoration(
                      labelText: '租户编码（可选，留空自动生成）',
                      hintText: '例如：TNT-CX001',
                    ),
                  ),
                  const SizedBox(height: 10),
                  DropdownButtonFormField<String>(
                    isExpanded: true,
initialValue: planCode,
                    decoration: const InputDecoration(labelText: '开通套餐'),
                    items: [
                      if (_plans.isEmpty) ...const [
                        DropdownMenuItem(value: 'FREE', child: Text('FREE')),
                        DropdownMenuItem(value: 'PRO', child: Text('PRO')),
                      ] else
                        for (final p in _plans)
                          DropdownMenuItem(
                            value: v21Str(p['planCode']),
                            child: Text(
                              '${v21Str(p['name'])} (${v21Str(p['planCode'])})',
                            ),
                          ),
                    ],
                    onChanged: (v) {
                      if (v != null) setModal(() => planCode = v);
                    },
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: balCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(
                            labelText: '初始平台预存 (元)',
                          ),
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: daysCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(
                            labelText: '有效期 (天)',
                          ),
                        ),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('确认开通'),
            ),
          ],
        ),
      ),
    );
    if (ok != true || nameCtrl.text.trim().isEmpty) return;
    final balFen = ((double.tryParse(balCtrl.text.trim()) ?? 0) * 100).round();
    final days = int.tryParse(daysCtrl.text.trim()) ?? 365;
    try {
      await widget.client.post(
        adminSaasSuperRegisterEndpoint,
        body: {
          'name': nameCtrl.text.trim(),
          if (storeCtrl.text.trim().isNotEmpty)
            'storeName': storeCtrl.text.trim(),
          if (codeCtrl.text.trim().isNotEmpty)
            'tenantCode': codeCtrl.text.trim(),
          'planCode': planCode,
          'initialBalanceFen': balFen,
          'durationDays': days,
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已成功开通租户：${nameCtrl.text.trim()}')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('注册开通失败：$e')),
      );
    }
  }

  Future<void> _openRechargeDialog(Map<String, dynamic> t) async {
    final amtCtrl = TextEditingController(text: '1000');
    final remarkCtrl = TextEditingController(text: '超管线下收款人工入账');
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('平台余额充值 · ${v21Str(t['name'])}'),
        content: SizedBox(
          width: 380,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(
                controller: amtCtrl,
                keyboardType: TextInputType.number,
                decoration: const InputDecoration(labelText: '充值金额 (元) *'),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: remarkCtrl,
                decoration: const InputDecoration(labelText: '入账凭证备注'),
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
            child: const Text('确认充值'),
          ),
        ],
      ),
    );
    if (ok != true) return;
    final fen = ((double.tryParse(amtCtrl.text.trim()) ?? 0) * 100).round();
    if (fen <= 0) return;
    try {
      await widget.client.post(
        adminSaasSuperRechargeEndpoint
            .withPathParams({'tenantId': '${t['id']}'}),
        body: {'amountFen': fen, 'remark': remarkCtrl.text.trim()},
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已为 ${v21Str(t['name'])} 充值 ${v21FenYuan(fen)}')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('充值失败：$e')),
      );
    }
  }

  Future<void> _openPlanDialog(Map<String, dynamic> t) async {
    String planCode = v21Str(t['planCode'], 'PRO');
    final expCtrl = TextEditingController(
      text: v21DateIso(DateTime.now().add(const Duration(days: 365))),
    );
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setModal) => AlertDialog(
          title: Text('变更套餐与续期 · ${v21Str(t['name'])}'),
          content: SizedBox(
            width: 380,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                DropdownButtonFormField<String>(
                  isExpanded: true,
initialValue: _plans.any((p) => v21Str(p['planCode']) == planCode)
                      ? planCode
                      : (_plans.isNotEmpty
                          ? v21Str(_plans.first['planCode'])
                          : 'PRO'),
                  decoration: const InputDecoration(labelText: '目标套餐'),
                  items: [
                    if (_plans.isEmpty) ...const [
                      DropdownMenuItem(value: 'FREE', child: Text('FREE')),
                      DropdownMenuItem(value: 'PRO', child: Text('PRO')),
                    ] else
                      for (final p in _plans)
                        DropdownMenuItem(
                          value: v21Str(p['planCode']),
                          child: Text(
                            '${v21Str(p['name'])} (${v21Str(p['planCode'])})',
                          ),
                        ),
                  ],
                  onChanged: (v) {
                    if (v != null) setModal(() => planCode = v);
                  },
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: expCtrl,
                  decoration: const InputDecoration(
                    labelText: '新到期日期 (YYYY-MM-DD)',
                  ),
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
              child: const Text('确认变更'),
            ),
          ],
        ),
      ),
    );
    if (ok != true) return;
    try {
      await widget.client.put(
        adminSaasSuperPlanEndpoint.withPathParams({'tenantId': '${t['id']}'}),
        body: {'planCode': planCode, 'expiresAt': expCtrl.text.trim()},
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已变更套餐为 $planCode')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('变更失败：$e')),
      );
    }
  }

  Future<void> _toggleStatus(Map<String, dynamic> t) async {
    final active = v21Str(t['status']).toUpperCase() == 'ACTIVE';
    final next = active ? 'SUSPENDED' : 'ACTIVE';
    try {
      await widget.client.put(
        adminSaasSuperStatusEndpoint
            .withPathParams({'tenantId': '${t['id']}'}),
        body: {'status': next},
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('租户状态已更新为 $next')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('状态更新失败：$e')),
      );
    }
  }

  Future<void> _openDeleteDialog(Map<String, dynamic> t) async {
    final code = v21Str(t['tenantCode']);
    final confirmCtrl = TextEditingController();
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('安全注销租户 · ${v21Str(t['name'])}'),
        content: SizedBox(
          width: 400,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                '高危操作：注销后将软停用该租户及下属全部门店。请输入精确租户编码 $code 确认：',
                style: TextStyle(fontSize: 12.5, color: context.v21Danger),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: confirmCtrl,
                decoration: InputDecoration(
                  labelText: '输入 $code 以确认注销',
                ),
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
            style: FilledButton.styleFrom(backgroundColor: context.v21Danger),
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('确认注销'),
          ),
        ],
      ),
    );
    if (ok != true) return;
    try {
      await widget.client.delete(
        adminSaasSuperDeleteEndpoint
            .withPathParams({'tenantId': '${t['id']}'}),
        query: {'confirmTenantCode': confirmCtrl.text.trim()},
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已安全注销租户：$code')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('注销被拒：$e')),
      );
    }
  }

  Future<void> _openApproveApplicationDialog(Map<String, dynamic> app) async {
    final balCtrl = TextEditingController(text: '0');
    final daysCtrl = TextEditingController(text: '365');
    final userCtrl = TextEditingController(text: v21Str(app['contactPhone']));
    final passCtrl = TextEditingController();
    final noteCtrl = TextEditingController(text: '审核通过并开通正式租户');
    String planCode =
        _plans.isNotEmpty ? v21Str(_plans.first['planCode'], 'PRO') : 'PRO';

    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setModal) => AlertDialog(
          title: Text('审核并开通租户 · ${v21Str(app['brandName'])}'),
          content: SizedBox(
            width: 440,
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  DropdownButtonFormField<String>(
                    isExpanded: true,
                    initialValue: planCode,
                    decoration: const InputDecoration(labelText: '开通正式套餐'),
                    items: [
                      if (_plans.isEmpty) ...const [
                        DropdownMenuItem(value: 'PRO', child: Text('PRO')),
                        DropdownMenuItem(value: 'FREE', child: Text('FREE')),
                      ] else
                        for (final p in _plans)
                          DropdownMenuItem(
                            value: v21Str(p['planCode']),
                            child: Text(
                              '${v21Str(p['name'])} (${v21Str(p['planCode'])})',
                            ),
                          ),
                    ],
                    onChanged: (v) {
                      if (v != null) setModal(() => planCode = v);
                    },
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: balCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(
                            labelText: '初始预存 (元)',
                          ),
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: daysCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(
                            labelText: '有效期 (天)',
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: userCtrl,
                          decoration: const InputDecoration(
                            labelText: '初始登录手机号 / 账号',
                            hintText: '默认使用申请人手机号',
                          ),
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: passCtrl,
                          obscureText: true,
                          decoration: const InputDecoration(
                            labelText: '初始密码（≥6位）',
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: noteCtrl,
                    decoration: const InputDecoration(labelText: '审核备注'),
                  ),
                ],
              ),
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('确认开通'),
            ),
          ],
        ),
      ),
    );
    if (ok != true) return;
    try {
      final yuan = double.tryParse(balCtrl.text.trim()) ?? 0;
      final days = int.tryParse(daysCtrl.text.trim()) ?? 365;
      await widget.client.post(
        adminSaasSuperApproveApplicationEndpoint
            .withPathParams({'applicationId': '${app['id']}'}),
        body: {
          'planCode': planCode,
          'initialBalanceFen': (yuan * 100).round(),
          'durationDays': days,
          'initialUsername': userCtrl.text.trim(),
          'initialPassword': passCtrl.text,
          'reviewNote': noteCtrl.text.trim(),
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已审核通过并开通租户：${v21Str(app['brandName'])}')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('审核开通失败：$e')),
      );
    }
  }

  Future<void> _openRejectApplicationDialog(Map<String, dynamic> app) async {
    final noteCtrl = TextEditingController(text: '暂不符合当前入驻条件');
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('驳回入驻申请 · ${v21Str(app['brandName'])}'),
        content: SizedBox(
          width: 380,
          child: TextField(
            controller: noteCtrl,
            decoration: const InputDecoration(labelText: '驳回原因'),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(backgroundColor: context.v21Danger),
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('确认驳回'),
          ),
        ],
      ),
    );
    if (ok != true) return;
    try {
      await widget.client.post(
        adminSaasSuperRejectApplicationEndpoint
            .withPathParams({'applicationId': '${app['id']}'}),
        body: {'reviewNote': noteCtrl.text.trim()},
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已驳回申请：${v21Str(app['applicationNo'])}')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('驳回失败：$e')),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    final appTabTitle =
        _pendingAppCount > 0 ? '入驻申请审核 ($_pendingAppCount)' : '入驻申请审核';
    return Column(
      children: [
        V21L2TabBar(
          tabs: ['租户生命周期管理', '平台套餐与资金台账', appTabTitle],
          selectedIndex: _tab.clamp(0, 2),
          onSelect: (idx) => setState(() => _tab = idx),
        ),
        Expanded(
          child: _tab == 0
              ? _buildTenantsTab(context)
              : _tab == 1
                  ? _buildPlansTab(context)
                  : _buildApplicationsTab(context),
        ),
      ],
    );
  }

  Widget _buildApplicationsTab(BuildContext context) {
    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: V21Card(
            title: '企业入驻申请台账（模式 C · 混合入驻）',
            subtitle: '来自登录页「企业入驻」提交的真实商户线索，审核通过后一键开通正式 SaaS 租户与初始账号',
            trailing: OutlinedButton.icon(
              onPressed: _loading ? null : _loadAll,
              icon: const Icon(Icons.refresh_rounded, size: 16),
              label: const Text('刷新'),
            ),
            child: _loading
                ? const Padding(
                    padding: EdgeInsets.all(24),
                    child: Center(child: CircularProgressIndicator()),
                  )
                : _applications.isEmpty
                    ? Padding(
                        padding: const EdgeInsets.all(24),
                        child: Text(
                          '暂无企业入驻申请记录。',
                          style: TextStyle(color: context.v21Ink3),
                        ),
                      )
                    : Column(
                        children: [
                          for (final app in _applications)
                            Container(
                              margin: const EdgeInsets.only(bottom: 10),
                              padding: const EdgeInsets.all(14),
                              decoration: BoxDecoration(
                                color: context.v21Surface,
                                borderRadius: BorderRadius.circular(10),
                                border: Border.all(color: context.v21Border),
                              ),
                              child: Row(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Expanded(
                                    child: Column(
                                      crossAxisAlignment:
                                          CrossAxisAlignment.start,
                                      children: [
                                        Wrap(
                                          spacing: 8,
                                          runSpacing: 4,
                                          crossAxisAlignment:
                                              WrapCrossAlignment.center,
                                          children: [
                                            Text(
                                              v21Str(app['brandName']),
                                              style: TextStyle(
                                                fontWeight: FontWeight.w700,
                                                fontSize: 15,
                                                color: context.v21Ink,
                                              ),
                                            ),
                                            V21Badge(
                                              v21Str(app['applicationNo']),
                                              tone: V21Tone.info,
                                            ),
                                            V21Badge(
                                              v21Str(app['status']) == 'APPROVED'
                                                  ? '已开通'
                                                  : v21Str(app['status']) ==
                                                          'REJECTED'
                                                      ? '已驳回'
                                                      : '待审核',
                                              tone: v21Str(app['status']) ==
                                                      'APPROVED'
                                                  ? V21Tone.ok
                                                  : v21Str(app['status']) ==
                                                          'REJECTED'
                                                      ? V21Tone.danger
                                                      : V21Tone.warn,
                                            ),
                                          ],
                                        ),
                                        const SizedBox(height: 6),
                                        Text(
                                          '联系人：${v21Str(app['contactName'])} · 电话：${v21Str(app['contactPhone'])} · 规模：${v21Str(app['storeCountRange'])} · 业态：${v21Str(app['businessType'])}',
                                          style: TextStyle(
                                            fontSize: 12.5,
                                            color: context.v21Ink2,
                                          ),
                                        ),
                                        if (v21Str(app['remark']).isNotEmpty) ...[
                                          const SizedBox(height: 4),
                                          Text(
                                            '需求说明：${v21Str(app['remark'])}',
                                            style: TextStyle(
                                              fontSize: 12,
                                              color: context.v21Ink3,
                                            ),
                                          ),
                                        ],
                                        if (v21Str(app['reviewNote'])
                                            .isNotEmpty) ...[
                                          const SizedBox(height: 4),
                                          Text(
                                            '审核记录：${v21Str(app['reviewNote'])}${v21Str(app['provisionedAdminUsername']).isNotEmpty ? '（初始账号：${v21Str(app['provisionedAdminUsername'])}）' : ''}',
                                            style: TextStyle(
                                              fontSize: 12,
                                              color: context.v21Ink3,
                                            ),
                                          ),
                                        ],
                                      ],
                                    ),
                                  ),
                                  if (v21Str(app['status']) == 'PENDING') ...[
                                    const SizedBox(width: 12),
                                    Row(
                                      mainAxisSize: MainAxisSize.min,
                                      children: [
                                        OutlinedButton(
                                          onPressed: () =>
                                              _openRejectApplicationDialog(app),
                                          child: const Text('驳回'),
                                        ),
                                        const SizedBox(width: 8),
                                        FilledButton(
                                          onPressed: () =>
                                              _openApproveApplicationDialog(app),
                                          child: const Text('审核并开通'),
                                        ),
                                      ],
                                    ),
                                  ],
                                ],
                              ),
                            ),
                        ],
                      ),
          ),
    );
  }

  Widget _buildTenantsTab(BuildContext context) {
    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (_error != null) ...[
                V21ErrorBanner(message: _error!, onRetry: _loadAll),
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
                          label: '平台注册租户总数',
                          value: '$_totalCount 户',
                          sub: '不含已注销归档租户',
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '正常活跃租户',
                          value: '$_activeCount 户',
                          valueColor: context.v21Success,
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '累计接入门店数',
                          value: '$_totalStores 家',
                          valueColor: context.v21Accent,
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '租户平台预存余额池',
                          value: v21FenYuan(_totalBalanceFen),
                          valueColor: context.v21Success,
                        ),
                      ),
                    ],
                  );
                },
              ),
              const SizedBox(height: 14),
              V21Card(
                title: 'SaaS 租户全生命周期控制台',
                subtitle: '面向平台开发者：支持新客注册开通、人工充值、改套餐/续期、停用恢复与二次编码确认注销',
                trailing: Wrap(
                  spacing: 8,
                  children: [
                    OutlinedButton.icon(
                      onPressed: _loading ? null : _loadAll,
                      icon: const Icon(Icons.refresh, size: 15),
                      label: const Text('刷新'),
                    ),
                    FilledButton.icon(
                      onPressed: _openRegisterDialog,
                      icon: const Icon(Icons.add_business_outlined, size: 16),
                      label: const Text('注册开通新租户'),
                    ),
                  ],
                ),
                child: _loading
                    ? const Padding(
                        padding: EdgeInsets.all(24),
                        child: Center(child: CircularProgressIndicator()),
                      )
                    : _tenants.isEmpty
                        ? const V21EmptyBox(
                            title: '暂无在网 SaaS 租户',
                            subtitle: '点击右上角“注册开通新租户”创建首个 SaaS 商业租户',
                          )
                        : SingleChildScrollView(
                            scrollDirection: Axis.horizontal,
                            child: DataTable(
                              columns: const [
                                DataColumn(label: Text('租户编码')),
                                DataColumn(label: Text('商户名称')),
                                DataColumn(label: Text('当前套餐')),
                                DataColumn(label: Text('门店数')),
                                DataColumn(label: Text('平台余额')),
                                DataColumn(label: Text('状态')),
                                DataColumn(label: Text('管理操作')),
                              ],
                              rows: [
                                for (final t in _tenants)
                                  DataRow(cells: [
                                    DataCell(Text(v21Str(t['tenantCode']))),
                                    DataCell(Text(
                                      v21Str(t['name']),
                                      style: const TextStyle(
                                        fontWeight: FontWeight.w600,
                                      ),
                                    )),
                                    DataCell(V21Badge(
                                      v21Str(t['planCode'], 'FREE'),
                                      tone: V21Tone.info,
                                    )),
                                    DataCell(Text('${t['storeCount'] ?? 0} 家')),
                                    DataCell(Text(
                                      v21FenYuan(t['platformBalanceFen']),
                                      style: TextStyle(
                                        fontWeight: FontWeight.w700,
                                        color: context.v21Success,
                                      ),
                                    )),
                                    DataCell(V21Badge(
                                      v21Str(t['status']) == 'ACTIVE'
                                          ? '正常'
                                          : '已停用',
                                      tone: v21Str(t['status']) == 'ACTIVE'
                                          ? V21Tone.ok
                                          : V21Tone.warn,
                                    )),
                                    DataCell(Row(
                                      mainAxisSize: MainAxisSize.min,
                                      children: [
                                        TextButton(
                                          onPressed: () => _openRechargeDialog(t),
                                          child: const Text('充值'),
                                        ),
                                        TextButton(
                                          onPressed: () => _openPlanDialog(t),
                                          child: const Text('改套餐'),
                                        ),
                                        TextButton(
                                          onPressed: () => _toggleStatus(t),
                                          child: Text(
                                            v21Str(t['status']) == 'ACTIVE'
                                                ? '停用'
                                                : '恢复',
                                          ),
                                        ),
                                        TextButton(
                                          onPressed: () => _openDeleteDialog(t),
                                          child: Text(
                                            '注销',
                                            style: TextStyle(
                                              color: context.v21Danger,
                                            ),
                                          ),
                                        ),
                                      ],
                                    )),
                                  ]),
                              ],
                            ),
                          ),
              ),
            ],
          ),
    );
  }

  Widget _buildPlansTab(BuildContext context) {
    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              V21Card(
                title: '平台 SaaS 商业套餐目录（${_plans.length} 套）',
                child: Wrap(
                  spacing: 12,
                  runSpacing: 12,
                  children: [
                    for (final p in _plans)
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
                                  Expanded(
                                    child: Text(
                                      v21Str(p['name']),
                                      style: const TextStyle(
                                        fontWeight: FontWeight.w700,
                                        fontSize: 14,
                                      ),
                                    ),
                                  ),
                                  V21Badge(
                                    v21Str(p['planCode']),
                                    tone: V21Tone.info,
                                  ),
                                ],
                              ),
                              const SizedBox(height: 6),
                              Text(
                                '月付 ${v21FenYuan(p['monthlyPriceFen'])} · 年付 ${v21FenYuan(p['yearlyPriceFen'])}',
                                style: TextStyle(
                                  fontWeight: FontWeight.w700,
                                  color: context.v21Accent,
                                ),
                              ),
                              const SizedBox(height: 4),
                              Text(
                                v21Str(p['description'], '标准 SaaS 经营权益包'),
                                style: TextStyle(
                                  fontSize: 11.5,
                                  color: context.v21Ink3,
                                ),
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
                title: '平台超管资金与变更不可变台账（最近 ${_ledger.length} 条）',
                child: _ledger.isEmpty
                    ? const V21EmptyBox(title: '暂无超管平台资金/套餐操作台账')
                    : SingleChildScrollView(
                        scrollDirection: Axis.horizontal,
                        child: DataTable(
                          columns: const [
                            DataColumn(label: Text('时间')),
                            DataColumn(label: Text('租户')),
                            DataColumn(label: Text('动作类型')),
                            DataColumn(label: Text('金额变动')),
                            DataColumn(label: Text('变动后余额')),
                            DataColumn(label: Text('备注')),
                          ],
                          rows: [
                            for (final l in _ledger)
                              DataRow(cells: [
                                DataCell(Text(v21Str(l['createdAt'], '-'))),
                                DataCell(Text(v21Str(
                                    l['tenantName'], '租户 #${l['tenantId']}'))),
                                DataCell(V21Badge(
                                  v21Str(l['entryType']),
                                  tone: V21Tone.info,
                                )),
                                DataCell(Text(v21FenYuan(l['amountFen']))),
                                DataCell(
                                    Text(v21FenYuan(l['balanceAfterFen']))),
                                DataCell(Text(v21Str(l['remark'], '-'))),
                              ]),
                          ],
                        ),
                      ),
              ),
              const SizedBox(height: 16),
              V21Card(
                title: '全平台租户订阅账单与线下收款核销（最新 ${_billingOrders.length} 笔）',
                subtitle: '租户自助提交的待支付订阅账单可在此一键确认收款并实时开通/续期套餐',
                child: _billingOrders.isEmpty
                    ? const V21EmptyBox(title: '暂无租户自助订阅账单')
                    : SingleChildScrollView(
                        scrollDirection: Axis.horizontal,
                        child: DataTable(
                          headingRowHeight: 36,
                          columns: const [
                            DataColumn(label: Text('账单号')),
                            DataColumn(label: Text('租户')),
                            DataColumn(label: Text('套餐 / 周期')),
                            DataColumn(label: Text('金额')),
                            DataColumn(label: Text('状态')),
                            DataColumn(label: Text('创建时间')),
                            DataColumn(label: Text('操作')),
                          ],
                          rows: [
                            for (final o in _billingOrders)
                              DataRow(cells: [
                                DataCell(Text(
                                  v21Str(o['orderNo']),
                                  style: const TextStyle(fontFamily: 'monospace'),
                                )),
                                DataCell(Text(v21Str(
                                  o['tenantName'],
                                  '租户 #${o['tenantId']}',
                                ))),
                                DataCell(Text(
                                  '${v21Str(o['planCode'])} (${v21Str(o['billingCycle'])})',
                                )),
                                DataCell(Text(v21FenYuan(o['amountFen']))),
                                DataCell(V21Badge(
                                  v21Str(o['status']),
                                  tone: v21Str(o['status']) == 'PAID'
                                      ? V21Tone.ok
                                      : (v21Str(o['status']) == 'CREATED' ||
                                              v21Str(o['status']) == 'PAYING')
                                          ? V21Tone.warn
                                          : V21Tone.neutral,
                                )),
                                DataCell(Text(v21Str(o['createdAt'], '-'))),
                                DataCell(
                                  (v21Str(o['status']) == 'CREATED' ||
                                          v21Str(o['status']) == 'PAYING')
                                      ? FilledButton(
                                          onPressed: () =>
                                              _confirmBillingOrderPaid(o),
                                          child: const Text('确认收款并开通'),
                                        )
                                      : const Text('--'),
                                ),
                              ]),
                          ],
                        ),
                      ),
              ),
            ],
          ),
    );
  }
}
