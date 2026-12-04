import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../../core/settlement_day.dart';
import '../../cashier_shell/presentation/cashier_tokens.dart';
import '../data/saas_workspace_repository.dart';

/// 收银端 SaaS 工作台轻量专版（今日营业看板 / 当前套餐特权与配额只读 / 一键联动 Web 运营后台）。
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
  int? _selectedSaasStoreId;

  Map<String, dynamic> _dashboard = const {};
  Map<String, dynamic> _entitlements = const {};
  List<Map<String, dynamic>> _plans = const [];
  List<Map<String, dynamic>> _saasStores = const [];
  String? _tenantCode;

  @override
  void initState() {
    super.initState();
    _loadAll();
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
        if ('$e'.contains('尚未归属 SaaS 商户')) {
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
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      final msg = '$e';
      setState(() {
        if (msg.contains('尚未归属 SaaS 商户')) {
          _needsTenantInit = true;
        } else {
          _error = msg;
        }
        _loading = false;
      });
    }
  }

  Future<void> _openAdminWeb() async {
    const urlString = 'http://127.0.0.1:28081';
    final uri = Uri.parse(urlString);
    try {
      if (await canLaunchUrl(uri)) {
        await launchUrl(uri, mode: LaunchMode.externalApplication);
      } else {
        if (!mounted) return;
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('请直接在浏览器中访问管理后台：http://127.0.0.1:28081')),
        );
      }
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('启动浏览器失败：$e')),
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
          else
            _buildDashboardSection(),
        ],
      ),
    );
  }

  Widget _buildTenantInitCard() {
    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 480),
        child: Card(
          margin: const EdgeInsets.all(24),
          child: Padding(
            padding: const EdgeInsets.all(28),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: const [
                    Icon(Icons.storefront_outlined, color: Color(0xFF2563EB), size: 28),
                    SizedBox(width: 10),
                    Text(
                      'SaaS 数字化经营服务',
                      style: TextStyle(fontSize: 18, fontWeight: FontWeight.w700),
                    ),
                  ],
                ),
                const SizedBox(height: 12),
                const Text(
                  '当前账号尚未初始化 SaaS 商户主体。\n开通后可使用多店协同、全渠道数据清洗、经营趋势分析与 AI 经营参谋。\n\n注：POS 核心桌台收银、厨房 KDS 与交接班永久免费保障。',
                  style: TextStyle(color: Color(0xFF4B5563), fontSize: 13, height: 1.5),
                ),
                const SizedBox(height: 20),
                SizedBox(
                  width: double.infinity,
                  child: FilledButton.icon(
                    onPressed: _openAdminWeb,
                    icon: const Icon(Icons.open_in_browser),
                    label: const Text('在浏览器中打开 Web 运营后台进行开通'),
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
    final settleTime = ShopSettleTimeRegistry.normalizeSettleTime(
      _dashboard['settleTime'],
      fallback: ShopSettleTimeRegistry.instance.currentSettleTime,
    );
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
        alignment: WrapAlignment.spaceBetween,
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
          Wrap(
            spacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              if (_saasStores.length > 1)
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
              FilledButton.icon(
                onPressed: _openAdminWeb,
                icon: const Icon(Icons.open_in_browser, size: 16),
                label: const Text('打开 Web 运营后台'),
                style: FilledButton.styleFrom(
                  visualDensity: VisualDensity.compact,
                ),
              ),
            ],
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
            padding: const EdgeInsets.all(12),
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
                      Text('当前套餐 ($planCode) 仅开放今日当班营业数据',
                          style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
                      const SizedBox(height: 2),
                      const Text('升级至更高版本即可在 Web 运营后台查看多日历史趋势、商品损耗与 AI 经营参谋。',
                          style: TextStyle(fontSize: 12, color: Color(0xFF475569))),
                    ],
                  ),
                ),
                const SizedBox(width: 12),
                OutlinedButton(
                  onPressed: _openAdminWeb,
                  child: const Text('管理后台升级'),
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
                Text('请登录 Web 运营后台上传收银账单 CSV 即可生成今日工作台与经营分析。',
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
        Container(
          padding: const EdgeInsets.all(16),
          decoration: BoxDecoration(
            color: const Color(0xFFF8FAFC),
            borderRadius: BorderRadius.circular(10),
            border: Border.all(color: const Color(0xFFE2E8F0)),
          ),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Icon(Icons.info_outline, color: Color(0xFF3B82F6), size: 20),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: const [
                    Text('收银端权益只读说明', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
                    SizedBox(height: 4),
                    Text(
                      '为确保门店资金与订阅安全，收银终端仅支持查看当前套餐与权益额度。\n如需购买/升级套餐、增减门店配额或处理平台订阅账单，请商户管理员登录 Web 运营后台办理。',
                      style: TextStyle(fontSize: 12, color: Color(0xFF64748B), height: 1.4),
                    ),
                  ],
                ),
              ),
              const SizedBox(width: 12),
              FilledButton.tonalIcon(
                onPressed: _openAdminWeb,
                icon: const Icon(Icons.launch, size: 16),
                label: const Text('前往 Web 后台'),
              ),
            ],
          ),
        ),
        const SizedBox(height: 16),
        const Text('当前可用套餐方案', style: TextStyle(fontSize: 15, fontWeight: FontWeight.w700)),
        const SizedBox(height: 10),
        Wrap(
          spacing: 12,
          runSpacing: 12,
          children: [
            for (final plan in _plans) _planReadonlyCard(plan, currentPlan),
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

  Widget _planReadonlyCard(Map<String, dynamic> plan, String currentPlan) {
    final code = (plan['planCode'] ?? '').toString();
    final name = (plan['name'] ?? code).toString();
    final desc = (plan['description'] ?? '').toString();
    final isCurrent = code == currentPlan;

    return Container(
      width: 245,
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: isCurrent ? const Color(0xFFEFF6FF) : context.cashier.surface,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(
          color: isCurrent ? const Color(0xFF2563EB) : context.cashier.border,
          width: isCurrent ? 1.8 : 1,
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Text(name, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 15)),
              if (isCurrent)
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                  decoration: BoxDecoration(
                    color: const Color(0xFF2563EB),
                    borderRadius: BorderRadius.circular(4),
                  ),
                  child: const Text('当前生效', style: TextStyle(color: Colors.white, fontSize: 11)),
                ),
            ],
          ),
          const SizedBox(height: 6),
          Text(desc, style: const TextStyle(fontSize: 12, color: Color(0xFF64748B))),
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

  static String _fmtNum(Object? val) {
    if (val is num) return val.toStringAsFixed(2);
    return '0.00';
  }
}
