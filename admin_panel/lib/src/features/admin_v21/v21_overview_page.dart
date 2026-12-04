import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import '../saas_workspace/data/saas_workspace_repository.dart';
import '../saas_workspace/presentation/saas_ingestion_page.dart';
import 'admin_v21_theme.dart';
import 'v21_business_report_view.dart';
import 'v21_time_range_bar.dart';

/// 1. 经营总览（L2：经营大屏 / 经营报表 / 数据导入）
/// - L2 顶栏右侧保持清爽，不放置任何日期选择器
/// - Tab 0「经营大屏」在内容区内部顶部嵌入 V21TimeRangeBar（默认近 7 天）
/// - Tab 1「经营报表」1:1 搬运收银端 4 大维度经营概况报表（严守 /admin/report/overview）
class V21OverviewPage extends StatefulWidget {
  const V21OverviewPage({
    super.key,
    required this.appState,
    required this.client,
    required this.onOpenAdvisor,
    this.onOpenOrdersCenter,
  });

  final AppState appState;
  final AdminApiClient client;
  final VoidCallback onOpenAdvisor;
  final VoidCallback? onOpenOrdersCenter;

  @override
  State<V21OverviewPage> createState() => _V21OverviewPageState();
}

class _V21OverviewPageState extends State<V21OverviewPage> {
  int _tab = 0; // 0: 经营大屏, 1: 经营报表, 2: 数据导入
  late V21TimeRangeValue _dashboardRange;

  bool _loading = true;
  String? _error;
  Map<String, dynamic> _overview = const {};

  @override
  void initState() {
    super.initState();
    _dashboardRange = V21TimeRangeValue.fromPreset(
      V21TimePreset.days7,
      settleTime: widget.appState.currentShop?.settleTime,
    );
    _loadOverview();
  }

  @override
  void didUpdateWidget(covariant V21OverviewPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId) {
      if (_dashboardRange.preset != V21TimePreset.custom) {
        _dashboardRange = V21TimeRangeValue.fromPreset(
          _dashboardRange.preset,
          settleTime: widget.appState.currentShop?.settleTime,
        );
      }
      _loadOverview();
    }
  }

  Future<void> _onDashboardRangeChanged(V21TimeRangeValue next) async {
    setState(() => _dashboardRange = next);
    await _loadOverview();
  }

  Future<void> _loadOverview() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final raw = await widget.client.get(
        commercialOverviewEndpoint,
        query: {
          'startDate': _dashboardRange.startIso,
          'endDate': _dashboardRange.endIso,
        },
      );
      final root = v21Map(raw);
      final data = root['data'] is Map ? v21Map(root['data']) : root;
      if (!mounted) return;
      setState(() {
        _overview = data;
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

  @override
  Widget build(BuildContext context) {
    return Column(
      children: [
        V21L2TabBar(
          tabs: const ['经营大屏', '经营报表', '数据导入'],
          selectedIndex: _tab,
          onSelect: (idx) => setState(() => _tab = idx),
        ),
        Expanded(
          child: switch (_tab) {
            0 => _buildDashboardTab(context),
            1 => V21BusinessReportView(
                key: ValueKey(
                  'v21-biz-report-${widget.appState.currentShopId}',
                ),
                appState: widget.appState,
                client: widget.client,
                initialRange: _dashboardRange,
                onRangeChanged: (next) {
                  if (_dashboardRange != next) {
                    setState(() => _dashboardRange = next);
                    _loadOverview();
                  }
                },
                onOpenOrdersCenter: widget.onOpenOrdersCenter,
              ),
            _ => Padding(
                padding: const EdgeInsets.all(16),
                child: SaasIngestionPage(
                  key: ValueKey('v21-ingest-${widget.appState.currentShopId}'),
                  repository: SaasWorkspaceRepository(widget.client),
                  currentShopId: widget.appState.currentShopId,
                ),
              ),
          },
        ),
      ],
    );
  }

  Widget _buildDashboardTab(BuildContext context) {
    final orderCount = v21Int(_overview['orderCount']);
    final netRevenueFen = v21Int(_overview['netRevenueFen']);
    final refundFen = v21Int(_overview['refundAmountFen']);
    final discountFen = v21Int(_overview['discountAmountFen']);
    final giftPayFen = v21Int(_overview['giftPayAmountFen']);
    final totalDeductionFen = discountFen + giftPayFen;
    final rechargeFen = v21Int(_overview['rechargeAmountFen']);
    final rechargePrincipalFen = v21Int(_overview['rechargePrincipalFen']);
    final rechargeGiftFen = v21Int(_overview['rechargeGiftFen']);
    final rechargePrincipalDisplayFen =
        (rechargePrincipalFen > 0 || rechargeFen == 0)
            ? rechargePrincipalFen
            : rechargeFen;
    final avgTicketFen =
        orderCount > 0 ? (netRevenueFen / orderCount).round() : 0;
    final repeatRate = v21Double(_overview['repeatCustomerRate']);
    final repeatCount = v21Int(_overview['repeatCustomerCount']);
    final distinctCustomers = v21Int(_overview['distinctCustomerCount']);
    final dailyTrend = v21List(_overview['dailyTrend']);

    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 36),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              V21TimeRangeBar(
                value: _dashboardRange,
                onChanged: _onDashboardRangeChanged,
                onRefresh: _loadOverview,
                loading: _loading,
                presets: const [
                  V21TimePreset.today,
                  V21TimePreset.yesterday,
                  V21TimePreset.days7,
                  V21TimePreset.days30,
                  V21TimePreset.thisMonth,
                ],
              ),
              const SizedBox(height: 14),
              if (_loading)
                const Padding(
                  padding: EdgeInsets.symmetric(vertical: 48),
                  child: Center(child: CircularProgressIndicator()),
                )
              else ...[
                if (_error != null) ...[
                  V21ErrorBanner(message: _error!, onRetry: _loadOverview),
                  const SizedBox(height: 12),
                ],
                LayoutBuilder(
                  builder: (context, constraints) {
                    final cols = constraints.maxWidth >= 980
                        ? 5
                        : (constraints.maxWidth >= 620 ? 3 : 2);
                    final itemWidth =
                        (constraints.maxWidth - (cols - 1) * 12) / cols;
                    return Wrap(
                      spacing: 12,
                      runSpacing: 12,
                      children: [
                        SizedBox(
                          width: itemWidth,
                          child: V21KpiTile(
                            label: '实收净额',
                            value: v21FenYuan(netRevenueFen),
                            sub: orderCount > 0
                                ? '有效成交 $orderCount 单 · 实收客单 ${v21FenYuan(avgTicketFen)}'
                                : '有效成交 0 单 · 已扣优惠/赠金/退款',
                            badge: const V21Badge('实收', tone: V21Tone.ok),
                          ),
                        ),
                        SizedBox(
                          width: itemWidth,
                          child: V21KpiTile(
                            label: '顾客复购率',
                            value: '${repeatRate.toStringAsFixed(1)}%',
                            sub: '复购 $repeatCount / 消费 $distinctCustomers 人',
                            valueColor: context.v21Accent,
                            badge: const V21Badge('留存', tone: V21Tone.info),
                          ),
                        ),
                        SizedBox(
                          width: itemWidth,
                          child: V21KpiTile(
                            label: '累计退款金额',
                            value: v21FenYuan(refundFen),
                            sub: '已从实收净额扣除',
                            valueColor:
                                refundFen > 0 ? context.v21Danger : null,
                            badge: const V21Badge('退款', tone: V21Tone.danger),
                          ),
                        ),
                        SizedBox(
                          width: itemWidth,
                          child: V21KpiTile(
                            label: giftPayFen > 0 ? '累计优惠与赠金抵扣' : '累计优惠让利',
                            value: v21FenYuan(totalDeductionFen),
                            sub: giftPayFen > 0
                                ? '优惠 ${v21FenYuan(discountFen)} · 赠金 ${v21FenYuan(giftPayFen)}'
                                : '满减、折扣与券抵扣（已从实收扣除）',
                            valueColor:
                                totalDeductionFen > 0 ? context.v21Warn : null,
                            badge: const V21Badge('抵扣', tone: V21Tone.warn),
                          ),
                        ),
                        SizedBox(
                          width: itemWidth,
                          child: V21KpiTile(
                            label: '会员充值实收',
                            value: v21FenYuan(rechargePrincipalDisplayFen),
                            sub:
                                '实收本金 ${v21FenYuan(rechargePrincipalDisplayFen)} · 另赠 ${v21FenYuan(rechargeGiftFen)}',
                            valueColor: context.v21Success,
                            badge: const V21Badge('储值实收', tone: V21Tone.ok),
                          ),
                        ),
                      ],
                    );
                  },
                ),
                const SizedBox(height: 14),
                LayoutBuilder(
                  builder: (context, constraints) {
                    final wide = constraints.maxWidth >= 860;
                    final chartCard = V21Card(
                      title: '每日实收净额趋势',
                      subtitle:
                          '统计区间：${v21Str(_overview['startDate'], _dashboardRange.startIso)} 至 ${v21Str(_overview['endDate'], _dashboardRange.endIso)}（营业日 ${v21Str(_overview['settleTime'], '04:00')} 切日 · 纯实收净额）',
                      child: dailyTrend.isEmpty
                          ? const V21EmptyBox(
                              title: '该区间暂无已支付订单',
                              subtitle: '完成收银或扫码支付后将自动汇总趋势',
                            )
                          : _DailyTrendChart(points: dailyTrend),
                    );
                    final advisorCard = V21Card(
                      title: '✦ AI 经营参谋',
                      subtitle: '基于真实营收、毛利、复购与充值流水自动诊断异常与增长机会',
                      trailing: const V21Badge('置顶入口', tone: V21Tone.info),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Container(
                            padding: const EdgeInsets.all(12),
                            decoration: BoxDecoration(
                              color: context.v21AccentBg,
                              borderRadius: BorderRadius.circular(8),
                              border: Border.all(
                                color: context.v21Accent.withValues(alpha: 0.3),
                              ),
                            ),
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  '当前区间经营脉搏',
                                  style: TextStyle(
                                    fontSize: 12,
                                    fontWeight: FontWeight.w700,
                                    color: context.v21Accent,
                                  ),
                                ),
                                const SizedBox(height: 6),
                                Text(
                                  '• 有效订单 $orderCount 笔，实收净额 ${v21FenYuan(netRevenueFen)}\n'
                                  '• 复购率 ${repeatRate.toStringAsFixed(1)}%，充值实收 ${v21FenYuan(rechargePrincipalDisplayFen)}\n'
                                  '• 优惠占比与退款风险可交由 AI 经营参谋深度诊断',
                                  style: TextStyle(
                                    fontSize: 12,
                                    height: 1.55,
                                    color: context.v21Ink,
                                  ),
                                ),
                              ],
                            ),
                          ),
                          const SizedBox(height: 12),
                          SizedBox(
                            width: double.infinity,
                            child: FilledButton.icon(
                              onPressed: widget.onOpenAdvisor,
                              icon: const Icon(Icons.auto_awesome, size: 16),
                              label: const Text('打开 AI 经营参谋诊断报告'),
                            ),
                          ),
                        ],
                      ),
                    );

                    if (!wide) {
                      return Column(
                        children: [
                          chartCard,
                          const SizedBox(height: 14),
                          advisorCard,
                        ],
                      );
                    }
                    return Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Expanded(flex: 13, child: chartCard),
                        const SizedBox(width: 14),
                        Expanded(flex: 7, child: advisorCard),
                      ],
                    );
                  },
                ),
              ],
            ],
          ),
    );
  }
}

class _DailyTrendChart extends StatelessWidget {
  const _DailyTrendChart({required this.points});

  final List<Map<String, dynamic>> points;

  @override
  Widget build(BuildContext context) {
    final maxVal = points.fold<double>(
      100,
      (prev, e) => math.max(prev, v21Double(e['netRevenueFen'])),
    );
    return SizedBox(
      height: 196,
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.end,
        children: [
          for (final p in points)
            Expanded(
              child: Padding(
                padding: const EdgeInsets.symmetric(horizontal: 4),
                child: Column(
                  mainAxisAlignment: MainAxisAlignment.end,
                  children: [
                    Text(
                      v21FenYuan(p['netRevenueFen']),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: 10,
                        color: context.v21Ink3,
                        fontFeatures: const [FontFeature.tabularFigures()],
                      ),
                    ),
                    const SizedBox(height: 4),
                    Expanded(
                      child: Align(
                        alignment: Alignment.bottomCenter,
                        child: Tooltip(
                          message:
                              '${v21Str(p['date'])}\n净收：${v21FenYuan(p['netRevenueFen'])}\n订单：${v21Int(p['orderCount'])} 单',
                          child: FractionallySizedBox(
                            heightFactor: (v21Double(p['netRevenueFen']) /
                                    maxVal)
                                .clamp(0.05, 1.0),
                            child: Container(
                              width: double.infinity,
                              constraints: const BoxConstraints(maxWidth: 38),
                              decoration: BoxDecoration(
                                color: context.v21Accent,
                                borderRadius: const BorderRadius.vertical(
                                  top: Radius.circular(6),
                                ),
                              ),
                            ),
                          ),
                        ),
                      ),
                    ),
                    const SizedBox(height: 6),
                    Text(
                      v21Str(p['date']).length >= 10
                          ? v21Str(p['date']).substring(5)
                          : v21Str(p['date']),
                      style: TextStyle(fontSize: 10.5, color: context.v21Ink2),
                    ),
                  ],
                ),
              ),
            ),
        ],
      ),
    );
  }
}
