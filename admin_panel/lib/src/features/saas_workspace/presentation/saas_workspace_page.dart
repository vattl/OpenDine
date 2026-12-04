import 'package:flutter/material.dart';

import '../../cashier_shell/presentation/cashier_tokens.dart';
import '../data/saas_workspace_repository.dart';

/// T1-08 SaaS 工作台（今日营业工作台 / 套餐与权益中心 / 平台账单与提醒）。
class SaasWorkspacePage extends StatefulWidget {
  const SaasWorkspacePage({
    super.key,
    required this.repository,
    required this.section,
    this.currentShopId,
    this.onNavigateSection,
  });

  final SaasWorkspaceRepository repository;
  final String section;
  final int? currentShopId;
  final ValueChanged<String>? onNavigateSection;

  @override
  State<SaasWorkspacePage> createState() => _SaasWorkspacePageState();
}

class _SaasWorkspacePageState extends State<SaasWorkspacePage> {
  bool _loading = true;
  String? _error;
  bool _needsTenantInit = false;
  bool _initializingTenant = false;
  String _billingCycle = 'MONTHLY';
  bool _submittingOrder = false;
  int? _selectedSaasStoreId;

  Map<String, dynamic> _dashboard = const {};
  Map<String, dynamic> _entitlements = const {};
  List<Map<String, dynamic>> _plans = const [];
  List<Map<String, dynamic>> _orders = const [];
  List<Map<String, dynamic>> _notices = const [];
  List<Map<String, dynamic>> _saasStores = const [];
  String? _tenantCode;

  final _initTenantNameCtrl = TextEditingController();
  final _initStoreNameCtrl = TextEditingController();
  String _initSourceMode = 'POS';

  @override
  void initState() {
    super.initState();
    _loadAll();
  }

  @override
  void dispose() {
    _initTenantNameCtrl.dispose();
    _initStoreNameCtrl.dispose();
    super.dispose();
  }

  @override
  void didUpdateWidget(SaasWorkspacePage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.currentShopId != widget.currentShopId ||
        oldWidget.repository != widget.repository) {
      _selectedSaasStoreId = null;
      _loadAll();
    }
  }

  Future<void> _loadAll() async {
    setState(() {
      _loading = true;
      _error = null;
      _needsTenantInit = false;
    });
    try {
      Map<String, dynamic> storePayload = const {};
      try {
        storePayload = await widget.repository.loadMyStores();
      } catch (e) {
        if ('$e'.contains('尚未归属')) {
          if (!mounted) return;
          setState(() {
            _needsTenantInit = true;
            _loading = false;
          });
          return;
        }
      }
      final rawStores = storePayload['stores'];
      final parsedStores = rawStores is List
          ? rawStores
              .whereType<Map>()
              .map((e) => Map<String, dynamic>.from(e))
              .toList(growable: false)
          : const <Map<String, dynamic>>[];

      final results = await Future.wait<Object?>([
        widget.repository.loadBusinessDayDashboard(
          shopId: _selectedSaasStoreId == null ? widget.currentShopId : null,
          saasStoreId: _selectedSaasStoreId,
        ),
        widget.repository.loadEntitlements(),
        widget.repository.loadPlans(),
        widget.repository.loadBillingOrders(),
        widget.repository.loadNotices(),
      ]);
      if (!mounted) return;
      final dash = results[0] as Map<String, dynamic>;
      final resolvedStoreId = (dash['saasStoreId'] as num?)?.toInt();
      setState(() {
        _saasStores = parsedStores;
        _tenantCode = storePayload['tenantCode']?.toString();
        _selectedSaasStoreId ??= resolvedStoreId;
        _dashboard = dash;
        _entitlements = results[1] as Map<String, dynamic>;
        _plans = results[2] as List<Map<String, dynamic>>;
        _orders = results[3] as List<Map<String, dynamic>>;
        _notices = results[4] as List<Map<String, dynamic>>;
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      final msg = '$e';
      setState(() {
        if (msg.contains('尚未归属')) {
          _needsTenantInit = true;
        } else {
          _error = msg;
        }
        _loading = false;
      });
    }
  }

  Future<void> _createOrder(String planCode) async {
    if (_submittingOrder) return;
    setState(() => _submittingOrder = true);
    try {
      final saasStoreId = (_dashboard['saasStoreId'] as num?)?.toInt();
      final res = await widget.repository.createBillingOrder(
        planCode: planCode,
        billingCycle: _billingCycle,
        saasStoreId: saasStoreId,
      );
      if (!mounted) return;
      final order = res['order'];
      final orderNo = order is Map ? order['orderNo']?.toString() : null;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(orderNo != null ? '已创建订阅账单：$orderNo' : '订阅账单创建成功')),
      );
      await _loadAll();
      widget.onNavigateSection?.call('billing');
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('创建账单失败：$e')),
      );
    } finally {
      if (mounted) setState(() => _submittingOrder = false);
    }
  }

  Future<void> _cancelOrder(String orderNo) async {
    try {
      await widget.repository.cancelBillingOrder(orderNo);
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('账单 $orderNo 已取消')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('取消账单失败：$e')),
      );
    }
  }

  Future<void> _markNoticeRead(int id) async {
    try {
      await widget.repository.markNoticeRead(id);
      if (!mounted) return;
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('标记已读失败：$e')),
      );
    }
  }

  Future<void> _submitTenantInit() async {
    if (_initializingTenant) return;
    final tenantName = _initTenantNameCtrl.text.trim();
    final storeName = _initStoreNameCtrl.text.trim();
    if (tenantName.isEmpty && storeName.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('请填写商户名称或首店名称')),
      );
      return;
    }
    setState(() => _initializingTenant = true);
    try {
      await widget.repository.initTenant(
        tenantName: tenantName.isEmpty ? storeName : tenantName,
        storeName: storeName.isEmpty ? null : storeName,
        sourceMode: _initSourceMode,
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('SaaS 服务已开通')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('开通失败：$e')),
      );
    } finally {
      if (mounted) setState(() => _initializingTenant = false);
    }
  }

  Future<void> _openCreateStoreDialog() async {
    final nameCtrl = TextEditingController();
    var mode = 'POS';
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setDialogState) => AlertDialog(
          title: const Text('新建 SaaS 门店'),
          content: SizedBox(
            width: 380,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                TextField(
                  controller: nameCtrl,
                  decoration: const InputDecoration(
                    labelText: '门店名称',
                    hintText: '例如：老肥家烧烤(三里庵店)',
                    border: OutlineInputBorder(),
                  ),
                ),
                const SizedBox(height: 12),
                DropdownButtonFormField<String>(
                  value: mode,
                  decoration: const InputDecoration(
                    labelText: '接入模式',
                    border: OutlineInputBorder(),
                  ),
                  items: const [
                    DropdownMenuItem(value: 'POS', child: Text('POS 门店（联动收银与 KDS）')),
                    DropdownMenuItem(value: 'IMPORT_ONLY', child: Text('IMPORT_ONLY 纯导入门店（仅 CSV/历史分析）')),
                    DropdownMenuItem(value: 'HYBRID', child: Text('HYBRID 混合模式')),
                  ],
                  onChanged: (v) {
                    if (v != null) setDialogState(() => mode = v);
                  },
                ),
              ],
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.of(ctx).pop(false),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.of(ctx).pop(true),
              child: const Text('创建门店'),
            ),
          ],
        ),
      ),
    );
    final name = nameCtrl.text.trim();
    nameCtrl.dispose();
    if (confirmed != true || name.isEmpty) return;
    try {
      final res = await widget.repository.createSaasStore(name: name, sourceMode: mode);
      final store = res['store'];
      final newId = store is Map ? (store['saasStoreId'] as num?)?.toInt() : null;
      if (!mounted) return;
      if (newId != null) {
        _selectedSaasStoreId = newId;
      }
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('SaaS 门店「$name」创建成功')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('创建门店失败：$e')),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    if (_loading) {
      return const Center(child: CircularProgressIndicator());
    }
    if (_needsTenantInit) {
      return _buildTenantInitCard();
    }
    if (_error != null) {
      return Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Text('加载 SaaS 工作台失败：$_error', textAlign: TextAlign.center),
              const SizedBox(height: 12),
              FilledButton(onPressed: _loadAll, child: const Text('重试')),
            ],
          ),
        ),
      );
    }

    return RefreshIndicator(
      onRefresh: _loadAll,
      child: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          _buildPosCoreGuarantee(),
          const SizedBox(height: 12),
          if (widget.section == 'plans')
            _buildPlansSection()
          else if (widget.section == 'billing')
            _buildBillingSection()
          else
            _buildDashboardSection(),
        ],
      ),
    );
  }

  Widget _buildTenantInitCard() {
    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 460),
        child: Card(
          margin: const EdgeInsets.all(24),
          child: Padding(
            padding: const EdgeInsets.all(24),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  '开通 SaaS 数字化经营服务',
                  style: TextStyle(fontSize: 18, fontWeight: FontWeight.w700),
                ),
                const SizedBox(height: 8),
                const Text(
                  '当前账号尚未初始化 SaaS 商户主体。开通后可使用多店工作台、CSV 历史导入、经营趋势与 AI 经营参谋。POS 核心收银与 KDS 永久免费。',
                  style: TextStyle(color: Color(0xFF4B5563), fontSize: 13),
                ),
                const SizedBox(height: 16),
                TextField(
                  controller: _initTenantNameCtrl,
                  decoration: const InputDecoration(
                    labelText: '商户/品牌名称',
                    hintText: '例如：老肥家烧烤',
                    border: OutlineInputBorder(),
                  ),
                ),
                const SizedBox(height: 12),
                TextField(
                  controller: _initStoreNameCtrl,
                  decoration: const InputDecoration(
                    labelText: '首店名称（可选）',
                    hintText: '例如：老肥家烧烤(大东门总店)',
                    border: OutlineInputBorder(),
                  ),
                ),
                const SizedBox(height: 12),
                DropdownButtonFormField<String>(
                  value: _initSourceMode,
                  decoration: const InputDecoration(
                    labelText: '首店接入模式',
                    border: OutlineInputBorder(),
                  ),
                  items: const [
                    DropdownMenuItem(value: 'POS', child: Text('POS 门店（联动收银）')),
                    DropdownMenuItem(value: 'IMPORT_ONLY', child: Text('IMPORT_ONLY 纯导入门店')),
                  ],
                  onChanged: (v) {
                    if (v != null) setState(() => _initSourceMode = v);
                  },
                ),
                const SizedBox(height: 16),
                SizedBox(
                  width: double.infinity,
                  child: FilledButton.icon(
                    onPressed: _initializingTenant ? null : _submitTenantInit,
                    icon: const Icon(Icons.rocket_launch_outlined),
                    label: Text(_initializingTenant ? '正在开通...' : '立即开通 SaaS 服务'),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildPosCoreGuarantee() {
    final planCode = (_entitlements['planCode'] ?? _dashboard['planCode'] ?? 'FREE').toString();
    final settleTime = (_dashboard['settleTime'] ?? '06:00').toString();
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
      decoration: BoxDecoration(
        color: const Color(0xFFF0FDF4),
        border: Border.all(color: const Color(0xFFBBF7D0)),
        borderRadius: BorderRadius.circular(10),
      ),
      child: Wrap(
        spacing: 12,
        runSpacing: 8,
        crossAxisAlignment: WrapCrossAlignment.center,
        children: [
          Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Icon(Icons.verified_user_outlined, color: Color(0xFF16A34A), size: 18),
              const SizedBox(width: 8),
              Text(
                'POS 核心收银、KDS 后厨与交接班永久免费保障 · 营业日截止 $settleTime · 当前套餐：$planCode'
                '${_tenantCode != null && _tenantCode!.isNotEmpty ? ' · 租户 $_tenantCode' : ''}',
                style: const TextStyle(color: Color(0xFF166534), fontSize: 13, fontWeight: FontWeight.w500),
              ),
            ],
          ),
          if (_saasStores.isNotEmpty)
            DropdownButton<int>(
              value: _saasStores.any((s) => (s['saasStoreId'] as num?)?.toInt() == _selectedSaasStoreId)
                  ? _selectedSaasStoreId
                  : (_saasStores.first['saasStoreId'] as num?)?.toInt(),
              isDense: true,
              underline: const SizedBox.shrink(),
              items: _saasStores.map((s) {
                final id = (s['saasStoreId'] as num?)?.toInt() ?? 0;
                final name = (s['name'] ?? '门店 #$id').toString();
                final mode = (s['sourceMode'] ?? 'POS').toString();
                return DropdownMenuItem<int>(
                  value: id,
                  child: Text('$name ($mode)', style: const TextStyle(fontSize: 13)),
                );
              }).toList(growable: false),
              onChanged: (v) {
                if (v != null && v != _selectedSaasStoreId) {
                  setState(() => _selectedSaasStoreId = v);
                  _loadAll();
                }
              },
            ),
          OutlinedButton.icon(
            onPressed: _openCreateStoreDialog,
            icon: const Icon(Icons.add_business_outlined, size: 16),
            label: const Text('新建 SaaS 门店'),
          ),
        ],
      ),
    );
  }

  Widget _buildDashboardSection() {
    final planCode = (_dashboard['planCode'] ?? 'FREE').toString();
    final historyAllowed = _dashboard['historyAnalyticsAllowed'] == true;
    final emptyReason = _dashboard['emptyReason']?.toString();
    final overview = _dashboard['overview'] is Map
        ? Map<String, dynamic>.from(_dashboard['overview'] as Map)
        : <String, dynamic>{};

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (!historyAllowed)
          Container(
            margin: const EdgeInsets.only(bottom: 12),
            padding: const EdgeInsets.all(14),
            decoration: BoxDecoration(
              color: const Color(0xFFEFF6FF),
              border: Border.all(color: const Color(0xFFBFDBFE)),
              borderRadius: BorderRadius.circular(10),
            ),
            child: Row(
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text('当前套餐 ($planCode) 仅开放今日营业工作台',
                          style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
                      const SizedBox(height: 2),
                      const Text('升级 PRO 或 AI 经营参谋版即可解锁多日趋势、毛利排行与 AI 经营建议。',
                          style: TextStyle(fontSize: 12, color: Color(0xFF475569))),
                    ],
                  ),
                ),
                const SizedBox(width: 12),
                FilledButton(
                  onPressed: () => widget.onNavigateSection?.call('plans'),
                  child: const Text('查看套餐'),
                ),
              ],
            ),
          ),
        if (emptyReason == 'IMPORT_DATA_REQUIRED')
          Container(
            padding: const EdgeInsets.all(24),
            decoration: BoxDecoration(
              color: context.cashier.surface,
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: context.cashier.border),
            ),
            child: const Column(
              children: [
                Text('当前门店为纯导入模式（IMPORT_ONLY），尚未导入营业数据',
                    style: TextStyle(fontWeight: FontWeight.w700, fontSize: 15)),
                SizedBox(height: 6),
                Text('上传收银 CSV 账单后即可生成今日工作台与 AI 诊断报告。',
                    style: TextStyle(fontSize: 13, color: Color(0xFF64748B))),
              ],
            ),
          )
        else
          Wrap(
            spacing: 12,
            runSpacing: 12,
            children: [
              _kpiCard('今日营业净实收', '¥${_fmtNum(overview['netAmount'] ?? overview['totalAmount'])}'),
              _kpiCard('有效订单数', '${overview['orderCount'] ?? 0} 单'),
              _kpiCard('客单价', '¥${_fmtNum(overview['avgOrderAmount'] ?? overview['averageAmount'])}'),
              _kpiCard('退款金额', '¥${_fmtNum(overview['refundAmount'])}'),
            ],
          ),
      ],
    );
  }

  Widget _kpiCard(String label, String value) {
    return Container(
      width: 220,
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: context.cashier.surface,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: context.cashier.border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label, style: const TextStyle(fontSize: 12, color: Color(0xFF64748B))),
          const SizedBox(height: 6),
          Text(value, style: const TextStyle(fontSize: 22, fontWeight: FontWeight.w700)),
        ],
      ),
    );
  }

  Widget _buildPlansSection() {
    final currentPlan = (_entitlements['planCode'] ?? 'FREE').toString();
    final quotas = _entitlements['quotas'] is Map
        ? Map<String, dynamic>.from(_entitlements['quotas'] as Map)
        : <String, dynamic>{};
    final usage = _entitlements['usage'] is Map
        ? Map<String, dynamic>.from(_entitlements['usage'] as Map)
        : <String, dynamic>{};

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Row(
          mainAxisAlignment: MainAxisAlignment.spaceBetween,
          children: [
            const Text('SaaS 订阅套餐', style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700)),
            SegmentedButton<String>(
              segments: const [
                ButtonSegment(value: 'MONTHLY', label: Text('按月')),
                ButtonSegment(value: 'YEARLY', label: Text('按年')),
              ],
              selected: {_billingCycle},
              onSelectionChanged: (s) => setState(() => _billingCycle = s.first),
            ),
          ],
        ),
        const SizedBox(height: 12),
        Wrap(
          spacing: 12,
          runSpacing: 12,
          children: [
            for (final plan in _plans) _planCard(plan, currentPlan),
          ],
        ),
        const SizedBox(height: 16),
        Container(
          padding: const EdgeInsets.all(14),
          decoration: BoxDecoration(
            color: context.cashier.surface,
            borderRadius: BorderRadius.circular(10),
            border: Border.all(color: context.cashier.border),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text('本月权益配额用量', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
              const SizedBox(height: 8),
              _quotaRow('AI 经营诊断 (ai.diagnosis.run)', usage['ai.diagnosis.run'], quotas['ai.diagnosis.run']),
              _quotaRow('AI 参谋问答 (ai.chat.use)', usage['ai.chat.use'], quotas['ai.chat.use']),
              _quotaRow('CSV 导入 (data.import.csv)', usage['data.import.csv'], quotas['data.import.csv']),
            ],
          ),
        ),
      ],
    );
  }

  Widget _planCard(Map<String, dynamic> plan, String currentPlan) {
    final code = (plan['planCode'] ?? '').toString();
    final name = (plan['name'] ?? code).toString();
    final desc = (plan['description'] ?? '').toString();
    final priceFen = _billingCycle == 'YEARLY'
        ? (plan['yearlyPriceFen'] as num?)?.toInt() ?? 0
        : (plan['monthlyPriceFen'] as num?)?.toInt() ?? 0;
    final isCurrent = code == currentPlan;
    final isFree = code == 'FREE';

    return Container(
      width: 245,
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: context.cashier.surface,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(
          color: isCurrent ? const Color(0xFF2563EB) : context.cashier.border,
          width: isCurrent ? 1.8 : 1,
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(name, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 15)),
          const SizedBox(height: 4),
          Text('¥${(priceFen / 100).toStringAsFixed(0)} / ${_billingCycle == 'YEARLY' ? '年' : '月'}',
              style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w800)),
          const SizedBox(height: 6),
          Text(desc, style: const TextStyle(fontSize: 12, color: Color(0xFF64748B))),
          const SizedBox(height: 12),
          SizedBox(
            width: double.infinity,
            child: isFree
                ? OutlinedButton(onPressed: null, child: Text(isCurrent ? '当前基础版' : '永久免费'))
                : FilledButton(
                    onPressed: _submittingOrder ? null : () => _createOrder(code),
                    child: Text(isCurrent ? '续费 $code' : '购买 $code'),
                  ),
          ),
        ],
      ),
    );
  }

  Widget _quotaRow(String title, Object? usedRaw, Object? limitRaw) {
    final used = (usedRaw as num?)?.toInt() ?? 0;
    final limit = (limitRaw as num?)?.toInt() ?? 0;
    final ratio = limit > 0 ? (used / limit).clamp(0.0, 1.0) : 0.0;
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Text(title, style: const TextStyle(fontSize: 12)),
              Text('$used / $limit', style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w600)),
            ],
          ),
          const SizedBox(height: 4),
          LinearProgressIndicator(value: ratio, minHeight: 6),
        ],
      ),
    );
  }

  Widget _buildBillingSection() {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const Text('平台订阅账单', style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700)),
        const SizedBox(height: 8),
        if (_orders.isEmpty)
          const Text('暂无平台订阅账单', style: TextStyle(color: Color(0xFF64748B)))
        else
          for (final o in _orders) _orderTile(o),
        const SizedBox(height: 16),
        const Text('站内到期与降级提醒', style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700)),
        const SizedBox(height: 8),
        if (_notices.isEmpty)
          const Text('暂无站内提醒消息', style: TextStyle(color: Color(0xFF64748B)))
        else
          for (final n in _notices) _noticeTile(n),
      ],
    );
  }

  Widget _orderTile(Map<String, dynamic> o) {
    final orderNo = (o['orderNo'] ?? '').toString();
    final planCode = (o['planCode'] ?? '').toString();
    final cycle = (o['billingCycle'] ?? '').toString();
    final amountFen = (o['amountFen'] as num?)?.toInt() ?? 0;
    final status = (o['status'] ?? '').toString();
    final canCancel = status == 'CREATED' || status == 'PAYING';

    return Card(
      margin: const EdgeInsets.only(bottom: 8),
      child: ListTile(
        title: Text('$orderNo · $planCode ($cycle)'),
        subtitle: Text('应付：¥${(amountFen / 100).toStringAsFixed(2)} · 状态：$status'),
        trailing: canCancel
            ? OutlinedButton(
                onPressed: () => _cancelOrder(orderNo),
                child: const Text('取消账单'),
              )
            : null,
      ),
    );
  }

  Widget _noticeTile(Map<String, dynamic> n) {
    final id = (n['id'] as num?)?.toInt();
    final title = (n['title'] ?? '').toString();
    final content = (n['content'] ?? '').toString();
    final isRead = n['isRead'] == 1 || n['isRead'] == true;

    return Card(
      margin: const EdgeInsets.only(bottom: 8),
      color: isRead ? null : const Color(0xFFFFFBEB),
      child: ListTile(
        title: Text(title, style: const TextStyle(fontWeight: FontWeight.w600)),
        subtitle: Text(content),
        trailing: isRead || id == null
            ? const Text('已读', style: TextStyle(color: Color(0xFF64748B), fontSize: 12))
            : TextButton(
                onPressed: () => _markNoticeRead(id),
                child: const Text('标为已读'),
              ),
      ),
    );
  }

  static String _fmtNum(Object? val) {
    if (val is num) return val.toStringAsFixed(2);
    return '0.00';
  }
}
