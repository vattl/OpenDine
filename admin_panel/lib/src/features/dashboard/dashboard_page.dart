import 'package:flutter/material.dart';

import '../../core/app_state.dart';
import '../../core/formatters.dart';
import '../reports/data/report_repository.dart';
import '../reports/domain/dashboard_report.dart';

class DashboardPage extends StatefulWidget {
  const DashboardPage({
    super.key,
    required this.appState,
    required this.repository,
  });

  final AppState appState;
  final ReportRepository repository;

  @override
  State<DashboardPage> createState() => _DashboardPageState();
}

class _DashboardPageState extends State<DashboardPage> {
  DashboardReport? report;
  bool loading = true;
  String? error;

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void didUpdateWidget(covariant DashboardPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId) {
      _load();
    }
  }

  Future<void> _load() async {
    final shopId = widget.appState.currentShopId;
    if (shopId == null) return;
    setState(() {
      loading = true;
      error = null;
    });
    try {
      final next = await widget.repository.loadDashboard(shopId: shopId);
      if (mounted) setState(() => report = next);
    } catch (e) {
      if (mounted) setState(() => error = '$e');
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final current = report;
    final shopName = widget.appState.currentShop?.name ?? '默认门店';

    return RefreshIndicator(
      onRefresh: _load,
      child: ListView(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
        physics: const AlwaysScrollableScrollPhysics(),
        children: [
          // Hero Banner
          Container(
            padding: const EdgeInsets.all(20),
            decoration: BoxDecoration(
              gradient: const LinearGradient(
                colors: [Color(0xff0f172a), Color(0xff1e293b)],
                begin: Alignment.topLeft,
                end: Alignment.bottomRight,
              ),
              borderRadius: BorderRadius.circular(16),
              boxShadow: [
                BoxShadow(
                  color: Colors.black.withValues(alpha: 0.12),
                  blurRadius: 10,
                  offset: const Offset(0, 4),
                ),
              ],
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Row(
                            children: [
                              Container(
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 8,
                                  vertical: 3,
                                ),
                                decoration: BoxDecoration(
                                  color: const Color(0xffea580c),
                                  borderRadius: BorderRadius.circular(6),
                                ),
                                child: const Text(
                                  '经营大屏',
                                  style: TextStyle(
                                    color: Colors.white,
                                    fontSize: 11,
                                    fontWeight: FontWeight.bold,
                                  ),
                                ),
                              ),
                              const SizedBox(width: 8),
                              Text(
                                '数字化经营总览与数据大屏',
                                style: Theme.of(context)
                                    .textTheme
                                    .headlineSmall
                                    ?.copyWith(
                                      color: Colors.white,
                                      fontWeight: FontWeight.w800,
                                    ),
                              ),
                            ],
                          ),
                          const SizedBox(height: 6),
                          const Text(
                            '面向餐厅经营者与财务负责人的核心决策中台，实时归集全渠道营收、订单、储值资金与履约动态。',
                            style: TextStyle(
                              color: Color(0xff94a3b8),
                              fontSize: 13,
                            ),
                          ),
                        ],
                      ),
                    ),
                    IconButton.filled(
                      onPressed: loading ? null : _load,
                      icon: loading
                          ? const SizedBox(
                              width: 16,
                              height: 16,
                              child: CircularProgressIndicator(
                                strokeWidth: 2,
                                color: Colors.white,
                              ),
                            )
                          : const Icon(Icons.refresh, size: 18),
                      tooltip: '刷新看板数据',
                      style: IconButton.styleFrom(
                        backgroundColor: const Color(0xffea580c),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 16),
                Wrap(
                  spacing: 10,
                  runSpacing: 10,
                  children: [
                    _HeroChip(
                      icon: Icons.storefront_outlined,
                      label: '当前门店',
                      value: shopName,
                    ),
                    const _HeroChip(
                      icon: Icons.sync_alt,
                      label: '数据同步',
                      value: '实时在线',
                    ),
                    const _HeroChip(
                      icon: Icons.security_outlined,
                      label: '云端中枢',
                      value: '业务唯一权威',
                    ),
                  ],
                ),
              ],
            ),
          ),
          const SizedBox(height: 16),

          if (loading && current == null)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 40),
              child: Center(child: CircularProgressIndicator()),
            ),

          if (error != null) ...[
            Card(
              color: const Color(0xfffef2f2),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(10),
                side: const BorderSide(color: Color(0xfffecaca)),
              ),
              child: ListTile(
                leading: const Icon(Icons.error_outline, color: Color(0xffdc2626)),
                title: const Text(
                  '经营总览加载失败',
                  style: TextStyle(fontWeight: FontWeight.bold, color: Color(0xff991b1b)),
                ),
                subtitle: Text(error!),
                trailing: TextButton(onPressed: _load, child: const Text('重试')),
              ),
            ),
            const SizedBox(height: 16),
          ],

          // KPI Cards
          if (current != null) ...[
            Wrap(
              spacing: 12,
              runSpacing: 12,
              children: [
                _MetricCard(
                  icon: Icons.monetization_on_outlined,
                  iconColor: const Color(0xff0284c7),
                  title: '今日营业净额',
                  value: money(current.businessRevenueNet),
                  caption: '扣除退款与折扣的净流水',
                  accentColor: const Color(0xff0284c7),
                ),
                _MetricCard(
                  icon: Icons.receipt_long_outlined,
                  iconColor: const Color(0xff16a34a),
                  title: '今日订单总量',
                  value: '${current.todayOrderCount} 单',
                  caption: '已支付及堂食外卖总单数',
                  accentColor: const Color(0xff16a34a),
                ),
                _MetricCard(
                  icon: Icons.account_balance_wallet_outlined,
                  iconColor: const Color(0xffea580c),
                  title: '会员储值充值',
                  value: money(current.successRechargeTotal),
                  caption: '仅汇总 status=success 流水',
                  accentColor: const Color(0xffea580c),
                ),
                _MetricCard(
                  icon: Icons.delivery_dining_outlined,
                  iconColor: const Color(0xff9333ea),
                  title: '待处理外卖订单',
                  value: '${current.pendingTakeoutCount} 单',
                  caption: '需履约出餐与配送的订单',
                  accentColor: const Color(0xff9333ea),
                ),
              ],
            ),
            const SizedBox(height: 20),
          ],

          // Quick Management Fast Tracks
          Card(
            elevation: 0,
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(12),
              side: BorderSide(color: Colors.grey.shade200),
            ),
            child: Padding(
              padding: const EdgeInsets.all(20),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      const Icon(Icons.hub_outlined, color: Color(0xffea580c), size: 20),
                      const SizedBox(width: 8),
                      Text(
                        '管理者与财务工作台通道',
                        style: Theme.of(context).textTheme.titleMedium?.copyWith(
                              fontWeight: FontWeight.bold,
                            ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 16),
                  const Wrap(
                    spacing: 12,
                    runSpacing: 12,
                    children: [
                      _FastTrackCard(
                        icon: Icons.fact_check_outlined,
                        iconColor: Color(0xff0284c7),
                        domain: '日终结算',
                        title: '日结对账中心',
                        description: '多渠道收入对账、账实差异核算与4项财务阻断保护。',
                      ),
                      _FastTrackCard(
                        icon: Icons.receipt_long_outlined,
                        iconColor: Color(0xff16a34a),
                        domain: '收银核对',
                        title: '订单审计与核对',
                        description: '退款、折让、改价与反结账多维度筛查与抽查。',
                      ),
                      _FastTrackCard(
                        icon: Icons.restaurant_menu_outlined,
                        iconColor: Color(0xffea580c),
                        domain: '菜品库存',
                        title: '菜品与库存控制',
                        description: '门店在售状态、临时售罄熔断与库存精确调度。',
                      ),
                      _FastTrackCard(
                        icon: Icons.account_balance_wallet_outlined,
                        iconColor: Color(0xff9333ea),
                        domain: '应收挂账',
                        title: '客户挂账管理',
                        description: '挂账白名单账户、账期监控与还款认领对账。',
                      ),
                      _FastTrackCard(
                        icon: Icons.assessment_outlined,
                        iconColor: Color(0xff0891b2),
                        domain: '报表洞察',
                        title: '经营报表分析',
                        description: '日报、周报、月报、菜品热销榜与收银员业绩。',
                      ),
                      _FastTrackCard(
                        icon: Icons.store_outlined,
                        iconColor: Color(0xff4f46e5),
                        domain: '组织档案',
                        title: '门店与权限配置',
                        description: '门店基础档案、餐区桌台编排与组织角色权限。',
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 16),

          // Invariant & Security Banner
          Card(
            elevation: 0,
            color: Colors.grey.shade50,
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(12),
              side: BorderSide(color: Colors.grey.shade200),
            ),
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Icon(Icons.verified_user_outlined,
                      color: Color(0xff0284c7), size: 22),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        const Text(
                          '业务权威与安全守则：',
                          style: TextStyle(
                            fontWeight: FontWeight.bold,
                            color: Color(0xff0f172a),
                          ),
                        ),
                        const SizedBox(height: 6),
                        Text(
                          '• 云端作为唯一业务权威，收银端仅作本地代理与离线缓存，不得单方面篡改核心结算数据；\n'
                          '• 涉及反结账、改价与大额退款必须持有相应权限并在操作日志留痕，防范资金穿透；\n'
                          '• 微信、支付宝、会员卡多渠道资金日终日结对账，确保账实相符、账证相符。',
                          style: TextStyle(
                            fontSize: 13,
                            color: Colors.grey.shade700,
                            height: 1.5,
                          ),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 32),
        ],
      ),
    );
  }
}

class _HeroChip extends StatelessWidget {
  const _HeroChip({
    required this.icon,
    required this.label,
    required this.value,
  });

  final IconData icon;
  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      decoration: BoxDecoration(
        color: Colors.white.withValues(alpha: 0.06),
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: Colors.white.withValues(alpha: 0.12)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, size: 14, color: const Color(0xff94a3b8)),
          const SizedBox(width: 6),
          Text(
            '$label: ',
            style: const TextStyle(color: Color(0xff94a3b8), fontSize: 12),
          ),
          Text(
            value,
            style: const TextStyle(
              color: Colors.white,
              fontWeight: FontWeight.w600,
              fontSize: 12,
            ),
          ),
        ],
      ),
    );
  }
}

class _MetricCard extends StatelessWidget {
  const _MetricCard({
    required this.icon,
    required this.iconColor,
    required this.title,
    required this.value,
    required this.caption,
    required this.accentColor,
  });

  final IconData icon;
  final Color iconColor;
  final String title;
  final String value;
  final String caption;
  final Color accentColor;

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      width: 260,
      height: 150,
      child: Card(
        elevation: 0,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(12),
          side: BorderSide(color: Colors.grey.shade200),
        ),
        child: Padding(
          padding: const EdgeInsets.all(18),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    padding: const EdgeInsets.all(6),
                    decoration: BoxDecoration(
                      color: accentColor.withValues(alpha: 0.1),
                      borderRadius: BorderRadius.circular(6),
                    ),
                    child: Icon(icon, size: 18, color: iconColor),
                  ),
                  const SizedBox(width: 8),
                  Text(
                    title,
                    style: TextStyle(
                      fontSize: 13,
                      fontWeight: FontWeight.w600,
                      color: Colors.grey.shade700,
                    ),
                  ),
                ],
              ),
              const Spacer(),
              Text(
                value,
                style: const TextStyle(
                  fontSize: 24,
                  fontWeight: FontWeight.w800,
                  color: Color(0xff0f172a),
                ),
              ),
              const SizedBox(height: 4),
              Text(
                caption,
                style: TextStyle(fontSize: 12, color: Colors.grey.shade500),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _FastTrackCard extends StatelessWidget {
  const _FastTrackCard({
    required this.icon,
    required this.iconColor,
    required this.domain,
    required this.title,
    required this.description,
  });

  final IconData icon;
  final Color iconColor;
  final String domain;
  final String title;
  final String description;

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      width: 260,
      child: Container(
        padding: const EdgeInsets.all(14),
        decoration: BoxDecoration(
          color: Colors.grey.shade50,
          borderRadius: BorderRadius.circular(10),
          border: Border.all(color: Colors.grey.shade200),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(icon, size: 18, color: iconColor),
                const SizedBox(width: 6),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                  decoration: BoxDecoration(
                    color: iconColor.withValues(alpha: 0.1),
                    borderRadius: BorderRadius.circular(4),
                  ),
                  child: Text(
                    domain,
                    style: TextStyle(
                      fontSize: 10,
                      fontWeight: FontWeight.bold,
                      color: iconColor,
                    ),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 8),
            Text(
              title,
              style: const TextStyle(
                fontWeight: FontWeight.bold,
                fontSize: 14,
                color: Color(0xff0f172a),
              ),
            ),
            const SizedBox(height: 4),
            Text(
              description,
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(
                fontSize: 12,
                color: Colors.grey.shade600,
                height: 1.4,
              ),
            ),
          ],
        ),
      ),
    );
  }
}
