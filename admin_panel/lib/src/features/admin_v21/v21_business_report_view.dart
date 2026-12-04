import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import 'admin_v21_theme.dart';
import 'v21_time_range_bar.dart';

/// 管理端 4 大维度「经营报表」视图（1:1 搬运收银端 CashierBusinessOverviewPage）
/// 严格仅调用 `/admin/report/overview`（`adminReportOverviewEndpoint`），严守管理端与收银端接口隔离。
class V21BusinessReportView extends StatefulWidget {
  const V21BusinessReportView({
    super.key,
    required this.appState,
    required this.client,
    this.initialPreset = V21TimePreset.thisMonth,
    this.initialRange,
    this.onRangeChanged,
    this.referenceNow,
    this.onOpenOrdersCenter,
  });

  final AppState appState;
  final AdminApiClient client;
  final V21TimePreset initialPreset;
  final V21TimeRangeValue? initialRange;
  final ValueChanged<V21TimeRangeValue>? onRangeChanged;
  final DateTime? referenceNow;
  final VoidCallback? onOpenOrdersCenter;

  @override
  State<V21BusinessReportView> createState() => _V21BusinessReportViewState();
}

class _V21BusinessReportViewState extends State<V21BusinessReportView> {
  static const Color _brandBlue = Color(0xff1890ff);
  static const Color _brandBlueDark = Color(0xff0c60d1);

  late V21TimeRangeValue _range;
  int _activeTab = 1; // 1: 营业数据, 2: 菜品销售, 3: 收款对账, 4: 会员数据
  bool _includeStoredBalance = true;
  String _channelFilter = 'all'; // all | dineIn | takeout | delivery
  String _dishCategoryType = 'major'; // major | middle
  final Set<int> _collapsedChannelSeqs = <int>{};

  bool _loading = true;
  String? _error;
  _AdminOverviewPayload? _report;
  int _requestId = 0;

  @override
  void initState() {
    super.initState();
    _range = widget.initialRange ??
        V21TimeRangeValue.fromPreset(
          widget.initialPreset,
          now: widget.referenceNow,
          settleTime: widget.appState.currentShop?.settleTime,
        );
    _loadData();
  }

  @override
  void didUpdateWidget(covariant V21BusinessReportView oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId ||
        oldWidget.client != widget.client) {
      if (_range.preset != V21TimePreset.custom && widget.initialRange == null) {
        _range = V21TimeRangeValue.fromPreset(
          _range.preset,
          now: widget.referenceNow,
          settleTime: widget.appState.currentShop?.settleTime,
        );
      } else if (widget.initialRange != null &&
          oldWidget.initialRange != widget.initialRange) {
        _range = widget.initialRange!;
      }
      _loadData();
    } else if (widget.initialRange != null &&
        oldWidget.initialRange != widget.initialRange &&
        _range != widget.initialRange) {
      _range = widget.initialRange!;
      _loadData();
    }
  }

  Future<void> _loadData() async {
    final reqId = ++_requestId;
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final raw = await widget.client.get(
        adminReportOverviewEndpoint,
        query: {
          'startDate': _range.startIso,
          'endDate': _range.endIso,
          'includeStoredBalance': _includeStoredBalance ? 'true' : 'false',
        },
      );
      if (!mounted || reqId != _requestId) return;
      setState(() {
        _report = _AdminOverviewPayload.fromRaw(raw);
        _loading = false;
      });
    } catch (e) {
      if (!mounted || reqId != _requestId) return;
      setState(() {
        _error = e.toString();
        _loading = false;
      });
    }
  }

  void _onRangeChanged(V21TimeRangeValue next) {
    setState(() => _range = next);
    widget.onRangeChanged?.call(next);
    _loadData();
  }

  void _setStoredBalanceIncluded(bool include) {
    if (_includeStoredBalance == include) return;
    setState(() => _includeStoredBalance = include);
    _loadData();
  }

  String _reported(_AdminOverviewPayload rep, String field, String formatted) =>
      rep.available(field) ? formatted : '暂无统计';

  @override
  Widget build(BuildContext context) {
    final rep = _report;
    final shopName = rep?.shopName.isNotEmpty == true
        ? rep!.shopName
        : (widget.appState.currentShop?.name ?? '当前门店');

    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 36),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              V21TimeRangeBar(
                value: _range,
                onChanged: _onRangeChanged,
                onRefresh: _loadData,
                loading: _loading,
                maxSpanDays: 92,
                referenceNow: widget.referenceNow,
                presets: const [
                  V21TimePreset.today,
                  V21TimePreset.yesterday,
                  V21TimePreset.days7,
                  V21TimePreset.days30,
                  V21TimePreset.thisMonth,
                ],
                trailing: Wrap(
                  spacing: 8,
                  runSpacing: 6,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    if (rep?.printableText != null &&
                        rep!.printableText!.trim().isNotEmpty)
                      OutlinedButton.icon(
                        onPressed: () =>
                            _showPrintablePreview(rep.printableText!),
                        icon: const Icon(Icons.print_outlined, size: 15),
                        label: const Text('小票文本'),
                      ),
                    OutlinedButton.icon(
                      key: const Key('v21-report-explain-btn'),
                      onPressed: _showExplanationDialog,
                      icon: const Icon(Icons.help_outline_rounded, size: 15),
                      label: const Text('报表说明'),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 12),
              _buildWindowNoticeStrip(context, rep, shopName),
              const SizedBox(height: 12),
              _buildMetric4TabBar(context, rep),
              const SizedBox(height: 14),
              if (_loading)
                const Padding(
                  padding: EdgeInsets.symmetric(vertical: 48),
                  child: Center(child: CircularProgressIndicator()),
                )
              else if (_error != null)
                V21ErrorBanner(message: _error!, onRetry: _loadData)
              else if (rep == null)
                const V21EmptyBox(title: '暂无经营报表统计数据')
              else
                switch (_activeTab) {
                  1 => _buildTab1Revenue(context, rep),
                  2 => rep.available('dishSales')
                      ? _buildTab2DishSales(context, rep)
                      : const V21EmptyBox(title: '菜品销售统计暂不可用'),
                  3 => _buildTab3Reconciliation(context, rep),
                  _ => rep.available('member')
                      ? _buildTab4Member(context, rep)
                      : const V21EmptyBox(title: '会员统计暂不可用'),
                },
            ],
          ),
    );
  }

  Widget _buildWindowNoticeStrip(
    BuildContext context,
    _AdminOverviewPayload? rep,
    String shopName,
  ) {
    final settleTime = widget.appState.currentSettleTime;
    final windowText = (rep != null &&
            rep.windowStart.isNotEmpty &&
            rep.windowEnd.isNotEmpty)
        ? '营业时间范围：${rep.windowStart} 至 ${rep.windowEnd}（不含结束时刻 · $shopName）'
        : '营业时间范围：${_range.startIso} $settleTime:00 至 ${_range.endIso} 次日 $settleTime:00（不含结束时刻 · $shopName）';

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
      decoration: BoxDecoration(
        color: context.isDarkV21
            ? context.v21AccentBg
            : const Color(0xfff0f7ff),
        borderRadius: BorderRadius.circular(8),
        border: Border.all(
          color: context.isDarkV21
              ? context.v21Accent.withValues(alpha: 0.4)
              : const Color(0xffbae0ff),
        ),
      ),
      child: Wrap(
        spacing: 12,
        runSpacing: 4,
        alignment: WrapAlignment.spaceBetween,
        crossAxisAlignment: WrapCrossAlignment.center,
        children: [
          Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Icon(Icons.schedule_rounded, size: 15, color: _brandBlue),
              const SizedBox(width: 6),
              Flexible(
                child: Text(
                  windowText,
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: FontWeight.w500,
                    color: context.v21Ink,
                  ),
                ),
              ),
            ],
          ),
          InkWell(
            onTap: _showExplanationDialog,
            child: const Text(
              '单日优先封账快照，跨日实时聚合已结订单 · 查看口径说明 >>',
              style: TextStyle(
                fontSize: 12,
                fontWeight: FontWeight.w600,
                color: _brandBlue,
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildMetric4TabBar(
    BuildContext context,
    _AdminOverviewPayload? rep,
  ) {
    final tabDefs = <(int, String, String)>[
      (
        1,
        '1. 营业数据',
        rep == null
            ? '核心营收卡片、未结账收入、营业指标与优惠明细'
            : '已结账订单 ${rep.orderCount} · 实收 ${rep.revenue.toStringAsFixed(2)}',
      ),
      (
        2,
        '2. 菜品销售',
        rep == null
            ? '8 大菜品指标、汇总差额与分类排行'
            : '销量 ${rep.soldQuantity} 份 / 退菜 ${rep.refundQuantity} 份',
      ),
      (
        3,
        '3. 收款对账',
        rep == null
            ? '储值计入口径切换、6 栏汇总与支付方式树'
            : '总收款 ${rep.available('reconciliation.totalCollections') ? '¥${rep.totalCollections.toStringAsFixed(2)}' : '暂无统计'} · 渠道树明细',
      ),
      (
        4,
        '4. 会员数据',
        rep == null
            ? '会员总数、储值充值消费与沉淀总余额'
            : '会员 ${rep.totalMembers} 人 · 储值池 ¥${rep.storedBalancePool.toStringAsFixed(2)}',
      ),
    ];

    return Container(
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: context.v21Border),
      ),
      clipBehavior: Clip.antiAlias,
      child: Row(
        children: [
          for (var i = 0; i < tabDefs.length; i++)
            Expanded(
              child: InkWell(
                key: ValueKey('v21-report-subtab-${tabDefs[i].$1}'),
                onTap: () => setState(() => _activeTab = tabDefs[i].$1),
                child: Container(
                  padding:
                      const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
                  decoration: BoxDecoration(
                    color: _activeTab == tabDefs[i].$1
                        ? (context.isDarkV21
                            ? context.v21Subtle
                            : const Color(0xfffafcff))
                        : context.v21Surface,
                    border: Border(
                      right: i == tabDefs.length - 1
                          ? BorderSide.none
                          : BorderSide(color: context.v21Border),
                      bottom: BorderSide(
                        color: _activeTab == tabDefs[i].$1
                            ? _brandBlue
                            : Colors.transparent,
                        width: 3,
                      ),
                    ),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        tabDefs[i].$2,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          fontSize: 15,
                          fontWeight: FontWeight.w700,
                          color: _activeTab == tabDefs[i].$1
                              ? _brandBlue
                              : context.v21Ink,
                        ),
                      ),
                      const SizedBox(height: 3),
                      Text(
                        tabDefs[i].$3,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          fontSize: 11,
                          color: context.v21Ink3,
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }

  // ===========================================================================
  // TAB 1: 营业数据
  // ===========================================================================
  Widget _buildTab1Revenue(BuildContext context, _AdminOverviewPayload rep) {
    final kpi = rep.kpiForChannel(_channelFilter);

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // Blue Gradient Hero Card
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 20),
          decoration: BoxDecoration(
            gradient: const LinearGradient(
              colors: [_brandBlue, _brandBlueDark],
              begin: Alignment.topLeft,
              end: Alignment.bottomRight,
            ),
            borderRadius: BorderRadius.circular(10),
            boxShadow: const [
              BoxShadow(
                color: Color(0x381890ff),
                blurRadius: 18,
                offset: Offset(0, 6),
              ),
            ],
          ),
          child: LayoutBuilder(
            builder: (context, constraints) {
              final compact = constraints.maxWidth < 720;
              final col1 = Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Wrap(
                    spacing: 8,
                    runSpacing: 4,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      const Text(
                        '营业收入（实收净额）',
                        style: TextStyle(
                          color: Colors.white,
                          fontSize: 13.5,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                      InkWell(
                        onTap: () => setState(() => _activeTab = 3),
                        borderRadius: BorderRadius.circular(999),
                        child: Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 9,
                            vertical: 2,
                          ),
                          decoration: BoxDecoration(
                            color: Colors.white.withValues(alpha: 0.22),
                            borderRadius: BorderRadius.circular(999),
                          ),
                          child: const Text(
                            '查看实收明细 >',
                            style: TextStyle(color: Colors.white, fontSize: 11),
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 6),
                  Text(
                    rep.revenue.toStringAsFixed(2),
                    style: const TextStyle(
                      color: Colors.white,
                      fontSize: 32,
                      fontWeight: FontWeight.w800,
                      letterSpacing: -0.5,
                      fontFeatures: [FontFeature.tabularFigures()],
                    ),
                  ),
                  const SizedBox(height: 4),
                  Text(
                    '储值消费 ${_reported(rep, 'revenue.storedConsume', rep.storedConsume.toStringAsFixed(2))} ，'
                    '挂账支付 ${_reported(rep, 'revenue.receivableAmount', rep.receivableAmount.toStringAsFixed(2))}',
                    style: TextStyle(
                      color: Colors.white.withValues(alpha: 0.88),
                      fontSize: 12,
                    ),
                  ),
                ],
              );

              final col2 = Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text(
                    '= 营业总额（应收流水）',
                    style: TextStyle(
                      color: Colors.white,
                      fontSize: 13.5,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  const SizedBox(height: 6),
                  Text(
                    rep.grossTotal.toStringAsFixed(2),
                    style: const TextStyle(
                      color: Colors.white,
                      fontSize: 25,
                      fontWeight: FontWeight.w700,
                      fontFeatures: [FontFeature.tabularFigures()],
                    ),
                  ),
                  const SizedBox(height: 4),
                  Text(
                    '已结账订单笔数 ${rep.orderCount} 笔',
                    style: TextStyle(
                      color: Colors.white.withValues(alpha: 0.88),
                      fontSize: 12,
                    ),
                  ),
                ],
              );

              final col3 = Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text(
                    '- 优惠与退款（总扣减）',
                    style: TextStyle(
                      color: Colors.white,
                      fontSize: 13.5,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  const SizedBox(height: 6),
                  Text(
                    (rep.discountTotal + rep.revenueRefundAmount)
                        .toStringAsFixed(2),
                    style: const TextStyle(
                      color: Colors.white,
                      fontSize: 25,
                      fontWeight: FontWeight.w700,
                      fontFeatures: [FontFeature.tabularFigures()],
                    ),
                  ),
                  const SizedBox(height: 4),
                  Text(
                    '优惠 ${rep.discountTotal.toStringAsFixed(2)}（${_reported(rep, 'revenue.discountRate', rep.discountRate)}）'
                    ' · 退款 ${rep.revenueRefundAmount.toStringAsFixed(2)}'
                    '${rep.giftPayAmount > 0 ? ' · 赠金抵扣 ${rep.giftPayAmount.toStringAsFixed(2)}' : ''}',
                    style: TextStyle(
                      color: Colors.white.withValues(alpha: 0.88),
                      fontSize: 12,
                    ),
                  ),
                ],
              );

              if (compact) {
                return Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    col1,
                    const SizedBox(height: 14),
                    col2,
                    const SizedBox(height: 14),
                    col3,
                  ],
                );
              }
              return Row(
                children: [
                  Expanded(flex: 14, child: col1),
                  Container(
                    width: 1,
                    height: 64,
                    margin: const EdgeInsets.symmetric(horizontal: 20),
                    color: Colors.white.withValues(alpha: 0.2),
                  ),
                  Expanded(flex: 10, child: col2),
                  Container(
                    width: 1,
                    height: 64,
                    margin: const EdgeInsets.symmetric(horizontal: 20),
                    color: Colors.white.withValues(alpha: 0.2),
                  ),
                  Expanded(flex: 10, child: col3),
                ],
              );
            },
          ),
        ),
        const SizedBox(height: 14),

        // Unsettled Revenue Card
        if (!rep.available('unsettled'))
          const V21Card(child: Text('未结账统计暂不可用'))
        else
          V21Card(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Wrap(
                  spacing: 12,
                  runSpacing: 6,
                  alignment: WrapAlignment.spaceBetween,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Text(
                          '未结账收入 (元)',
                          style: TextStyle(
                            fontSize: 14,
                            fontWeight: FontWeight.w700,
                            color: context.v21Ink,
                          ),
                        ),
                        const SizedBox(width: 12),
                        Text(
                          rep.unsettledTotal.toStringAsFixed(2),
                          style: TextStyle(
                            fontSize: 21,
                            fontWeight: FontWeight.w800,
                            color: context.v21Ink,
                            fontFeatures: const [FontFeature.tabularFigures()],
                          ),
                        ),
                      ],
                    ),
                    if (widget.onOpenOrdersCenter != null)
                      InkWell(
                        onTap: widget.onOpenOrdersCenter,
                        child: const Text(
                          '前往订单中心查看未结订单 >',
                          style: TextStyle(
                            fontSize: 12.5,
                            fontWeight: FontWeight.w600,
                            color: _brandBlue,
                          ),
                        ),
                      ),
                  ],
                ),
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: 10),
                  child: Divider(height: 1, color: context.v21Border),
                ),
                LayoutBuilder(
                  builder: (context, constraints) {
                    final cols = constraints.maxWidth >= 680 ? 4 : 2;
                    final w = (constraints.maxWidth - (cols - 1) * 12) / cols;
                    return Wrap(
                      spacing: 12,
                      runSpacing: 10,
                      children: [
                        _buildUnsettledSubCell(
                          context,
                          width: w,
                          label: '未结账营业额 (元)',
                          value: rep.unsettledGross.toStringAsFixed(2),
                          sub: '未结账订单数 ${rep.unsettledOrders} 笔',
                        ),
                        _buildUnsettledSubCell(
                          context,
                          width: w,
                          label: '未结账优惠 (元)',
                          value: '- ${rep.unsettledDiscount.toStringAsFixed(2)}',
                          sub: '自动代金券与抹零',
                        ),
                        _buildUnsettledSubCell(
                          context,
                          width: w,
                          label: '正在就餐人数 (人)',
                          value: '${rep.dineInPersons}',
                          sub: '当前在店客流',
                        ),
                        _buildUnsettledSubCell(
                          context,
                          width: w,
                          label: '使用中的桌台',
                          value: '${rep.activeTables} / ${rep.totalTables}',
                          sub: rep.activeTables == 0 ? '空闲率 100%' : '使用中',
                        ),
                      ],
                    );
                  },
                ),
              ],
            ),
          ),
        const SizedBox(height: 14),

        // Operational KPIs + Discount Details
        LayoutBuilder(
          builder: (context, constraints) {
            final wide = constraints.maxWidth >= 860;
            final kpiCard = V21Card(
              title: '营业指标',
              trailing: _buildSegmentedGroup(
                context,
                items: const [
                  ('all', '全部'),
                  ('dineIn', '堂食'),
                  ('takeout', '外带'),
                  ('delivery', '外卖'),
                ],
                selected: _channelFilter,
                onSelect: (v) => setState(() => _channelFilter = v),
              ),
              child: LayoutBuilder(
                builder: (context, inner) {
                  final cols = inner.maxWidth >= 420 ? 3 : 2;
                  final cellW = (inner.maxWidth - (cols - 1) * 10) / cols;
                  final isAll = _channelFilter == 'all';
                  return Wrap(
                    spacing: 10,
                    runSpacing: 10,
                    children: [
                      _buildMatrixCell(
                        context,
                        width: cellW,
                        label: '单均消费 (客单价)',
                        value: isAll
                            ? _reported(
                                rep,
                                'operationalKpis.avgOrderAmount',
                                '¥${kpi.avgOrderAmount.toStringAsFixed(2)}',
                              )
                            : '¥${kpi.avgOrderAmount.toStringAsFixed(2)}',
                      ),
                      _buildMatrixCell(
                        context,
                        width: cellW,
                        label: '桌均消费',
                        value: isAll
                            ? _reported(
                                rep,
                                'operationalKpis.avgTableAmount',
                                '¥${kpi.avgTableAmount.toStringAsFixed(2)}',
                              )
                            : '¥${kpi.avgTableAmount.toStringAsFixed(2)}',
                      ),
                      _buildMatrixCell(
                        context,
                        width: cellW,
                        label: '翻台率',
                        value: isAll
                            ? _reported(
                                rep,
                                'operationalKpis.tableTurnoverRate',
                                '${kpi.tableTurnoverRate.toStringAsFixed(2)} 次/桌',
                              )
                            : '${kpi.tableTurnoverRate.toStringAsFixed(2)} 次/桌',
                      ),
                      _buildMatrixCell(
                        context,
                        width: cellW,
                        label: '就餐人数',
                        value: isAll
                            ? _reported(
                                rep,
                                'operationalKpis.dinerCount',
                                '${kpi.dinerCount} 人',
                              )
                            : '${kpi.dinerCount} 人',
                      ),
                      _buildMatrixCell(
                        context,
                        width: cellW,
                        label: '退款金额',
                        value: '¥${kpi.refundAmount.toStringAsFixed(2)}',
                      ),
                      _buildMatrixCell(
                        context,
                        width: cellW,
                        label: '服务费 / 茶位费',
                        value: isAll
                            ? _reported(
                                rep,
                                'operationalKpis.serviceFee',
                                '¥${kpi.serviceFee.toStringAsFixed(2)}',
                              )
                            : '¥${kpi.serviceFee.toStringAsFixed(2)}',
                      ),
                    ],
                  );
                },
              ),
            );

            final discountCard = V21Card(
              title: '优惠明细',
              subtitle: '按抵扣来源归集',
              child: !rep.available('discounts')
                  ? const Text('优惠明细暂不可用')
                  : rep.discounts.isEmpty
                      ? const V21EmptyBox(
                          title: '所选时间范围暂无优惠抵扣记录',
                          icon: Icons.local_offer_outlined,
                        )
                      : Table(
                          columnWidths: const {
                            0: FlexColumnWidth(4),
                            1: FlexColumnWidth(2),
                            2: FlexColumnWidth(3),
                            3: FlexColumnWidth(2),
                          },
                          children: [
                            TableRow(
                              decoration: BoxDecoration(
                                color: context.v21Subtle,
                                border: Border(
                                  bottom: BorderSide(color: context.v21Border),
                                ),
                              ),
                              children: const [
                                _Th('优惠类型'),
                                _Th('笔数'),
                                _Th('优惠金额'),
                                _Th('占比'),
                              ],
                            ),
                            for (final d in rep.discounts)
                              TableRow(
                                decoration: BoxDecoration(
                                  border: Border(
                                    bottom: BorderSide(color: context.v21Row),
                                  ),
                                ),
                                children: [
                                  _Td(d.name),
                                  _Td('${d.count} 笔'),
                                  _Td(
                                    '- ¥${d.amount.toStringAsFixed(2)}',
                                    color: context.v21Danger,
                                    bold: true,
                                  ),
                                  _Td(d.percentage),
                                ],
                              ),
                          ],
                        ),
            );

            if (!wide) {
              return Column(
                children: [
                  kpiCard,
                  const SizedBox(height: 14),
                  discountCard,
                ],
              );
            }
            return Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(child: kpiCard),
                const SizedBox(width: 14),
                Expanded(child: discountCard),
              ],
            );
          },
        ),
      ],
    );
  }

  // ===========================================================================
  // TAB 2: 菜品销售
  // ===========================================================================
  Widget _buildTab2DishSales(BuildContext context, _AdminOverviewPayload rep) {
    final rankList = _dishCategoryType == 'major'
        ? rep.majorCategories
        : rep.middleCategories;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        LayoutBuilder(
          builder: (context, constraints) {
            final cols = constraints.maxWidth >= 880
                ? 4
                : (constraints.maxWidth >= 520 ? 2 : 1);
            final w = (constraints.maxWidth - (cols - 1) * 12) / cols;
            final items = <(String, String, String, bool)>[
              ('菜品销售数量', '${rep.soldQuantity}', '含赠送，已减退菜', false),
              (
                '菜品实收净额',
                rep.dishRevenue.toStringAsFixed(2),
                '已扣优惠、赠金与退菜实收',
                false,
              ),
              (
                '菜品优惠金额',
                rep.dishDiscountAmount.toStringAsFixed(2),
                '含手动折扣和促销活动',
                true,
              ),
              (
                '菜品折前原价 (备查)',
                rep.dishSalesAmount.toStringAsFixed(2),
                '折前原价小计，非实收',
                true,
              ),
              ('退菜数量', '${rep.refundQuantity}', '含部分退和整单退', true),
              (
                '退菜金额',
                rep.dishRefundAmount.toStringAsFixed(2),
                '已从实收扣除',
                true,
              ),
              ('赠菜数量', '${rep.giftQuantity}', '含手动赠菜和满赠活动', true),
              ('赠菜金额', rep.giftAmount.toStringAsFixed(2), '0元赠送菜品备查', true),
            ];
            return Wrap(
              spacing: 12,
              runSpacing: 12,
              children: [
                for (final item in items)
                  SizedBox(
                    width: w,
                    child: V21Card(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 16,
                        vertical: 14,
                      ),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            item.$1,
                            style: TextStyle(
                              fontSize: 12,
                              color: context.v21Ink3,
                            ),
                          ),
                          const SizedBox(height: 5),
                          Text(
                            item.$2,
                            style: TextStyle(
                              fontSize: 22,
                              fontWeight: FontWeight.w800,
                              color: item.$4 ? context.v21Ink2 : _brandBlue,
                              letterSpacing: -0.4,
                              fontFeatures: const [
                                FontFeature.tabularFigures(),
                              ],
                            ),
                          ),
                          const SizedBox(height: 4),
                          Text(
                            item.$3,
                            style: TextStyle(
                              fontSize: 11,
                              color: context.v21Ink3,
                            ),
                          ),
                        ],
                      ),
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
            final summaryCard = V21Card(
              title: '菜品实收与对账汇总',
              child: Column(
                children: [
                  _buildSummaryLine(
                    context,
                    '菜品实收净额',
                    rep.dishRevenue.toStringAsFixed(2),
                  ),
                  Divider(height: 18, color: context.v21Row),
                  _buildSummaryLine(
                    context,
                    '菜品折前原价 (备查)',
                    rep.dishSalesAmount.toStringAsFixed(2),
                    muted: true,
                  ),
                  Divider(height: 18, color: context.v21Row),
                  _buildSummaryLine(
                    context,
                    '包装/茶位/服务费差额',
                    rep.otherRevenueDiff.toStringAsFixed(2),
                    muted: true,
                  ),
                ],
              ),
            );

            final rankCard = V21Card(
              title: '菜品分类排行',
              trailing: _buildSegmentedGroup(
                context,
                items: const [
                  ('major', '菜品大类'),
                  ('middle', '菜品中类 / 热销单品'),
                ],
                selected: _dishCategoryType,
                onSelect: (v) => setState(() => _dishCategoryType = v),
              ),
              child: rankList.isEmpty
                  ? const V21EmptyBox(title: '所选时间范围暂无菜品销售排行')
                  : Table(
                      columnWidths: const {
                        0: FlexColumnWidth(1.2),
                        1: FlexColumnWidth(4),
                        2: FlexColumnWidth(2.2),
                        3: FlexColumnWidth(2.6),
                        4: FlexColumnWidth(2.6),
                      },
                      children: [
                        TableRow(
                          decoration: BoxDecoration(
                            color: context.v21Subtle,
                            border: Border(
                              bottom: BorderSide(color: context.v21Border),
                            ),
                          ),
                          children: const [
                            _Th('排名'),
                            _Th('名称'),
                            _Th('销售数量 ↑'),
                            _Th('折前原价 (备查)'),
                            _Th('菜品实收净额'),
                          ],
                        ),
                        for (final r in rankList)
                          TableRow(
                            decoration: BoxDecoration(
                              border: Border(
                                bottom: BorderSide(color: context.v21Row),
                              ),
                            ),
                            children: [
                              _Td('${r.rank}', bold: true),
                              _Td(r.name, bold: true),
                              _Td('${r.quantity} 份'),
                              _Td('¥${r.amount.toStringAsFixed(2)}'),
                              _Td(
                                '¥${r.revenue.toStringAsFixed(2)}',
                                bold: true,
                              ),
                            ],
                          ),
                      ],
                    ),
            );

            if (!wide) {
              return Column(
                children: [
                  summaryCard,
                  const SizedBox(height: 14),
                  rankCard,
                ],
              );
            }
            return Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                SizedBox(width: 340, child: summaryCard),
                const SizedBox(width: 14),
                Expanded(child: rankCard),
              ],
            );
          },
        ),
      ],
    );
  }

  // ===========================================================================
  // TAB 3: 收款对账
  // ===========================================================================
  Widget _buildTab3Reconciliation(
    BuildContext context,
    _AdminOverviewPayload rep,
  ) {
    final sixItems = <(String, String, bool)>[
      (
        '总收款',
        _reported(
          rep,
          'reconciliation.totalCollections',
          rep.totalCollections.toStringAsFixed(2),
        ),
        true,
      ),
      (
        '营业收款',
        _reported(
          rep,
          'reconciliation.bizCollections',
          rep.bizCollections.toStringAsFixed(2),
        ),
        false,
      ),
      (
        '会员充值收款',
        _reported(
          rep,
          'reconciliation.memberRechargeCollections',
          rep.memberRechargeCollections.toStringAsFixed(2),
        ),
        false,
      ),
      (
        '销账还款收款',
        _reported(
          rep,
          'reconciliation.receivableRepayCollections',
          rep.receivableRepayCollections.toStringAsFixed(2),
        ),
        false,
      ),
      (
        '订金收款',
        _reported(
          rep,
          'reconciliation.depositCollections',
          rep.depositCollections.toStringAsFixed(2),
        ),
        false,
      ),
      (
        '礼品卡收款',
        _reported(
          rep,
          'reconciliation.giftCardCollections',
          rep.giftCardCollections.toStringAsFixed(2),
        ),
        false,
      ),
    ];

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // Caliber control bar
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 9),
          decoration: BoxDecoration(
            color: context.isDarkV21
                ? context.v21WarnBg
                : const Color(0xfffffbe6),
            borderRadius: BorderRadius.circular(8),
            border: Border.all(
              color: context.isDarkV21
                  ? context.v21Warn.withValues(alpha: 0.4)
                  : const Color(0xffffe58f),
            ),
          ),
          child: Wrap(
            spacing: 12,
            runSpacing: 8,
            alignment: WrapAlignment.spaceBetween,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(
                    Icons.info_outline_rounded,
                    size: 16,
                    color: context.v21Warn,
                  ),
                  const SizedBox(width: 6),
                  Flexible(
                    child: Text(
                      '口径控制：是否将会员卡储值消费金额计入收款汇总（与收银端 1:1 对齐，直连 GET /admin/report/overview）',
                      style: TextStyle(fontSize: 12.5, color: context.v21Ink),
                    ),
                  ),
                ],
              ),
              _buildSegmentedGroup(
                context,
                items: const [
                  ('include', '计入储值消费'),
                  ('exclude', '不计入储值消费'),
                ],
                selected: _includeStoredBalance ? 'include' : 'exclude',
                onSelect: (v) => _setStoredBalanceIncluded(v == 'include'),
              ),
            ],
          ),
        ),
        const SizedBox(height: 12),

        // 6-Column Strip
        LayoutBuilder(
          builder: (context, constraints) {
            final wide = constraints.maxWidth >= 900;
            if (wide) {
              return Container(
                decoration: BoxDecoration(
                  color: context.v21Surface,
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(color: context.v21Border),
                ),
                clipBehavior: Clip.antiAlias,
                child: Row(
                  children: [
                    for (var i = 0; i < sixItems.length; i++)
                      Expanded(
                        child: Container(
                          padding: const EdgeInsets.all(14),
                          decoration: BoxDecoration(
                            color: sixItems[i].$3
                                ? (context.isDarkV21
                                    ? context.v21AccentBg
                                    : const Color(0xfff0f7ff))
                                : context.v21Surface,
                            border: Border(
                              right: i == sixItems.length - 1
                                  ? BorderSide.none
                                  : BorderSide(color: context.v21Border),
                            ),
                          ),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                sixItems[i].$1,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  fontSize: 12,
                                  color: context.v21Ink3,
                                ),
                              ),
                              const SizedBox(height: 5),
                              Text(
                                sixItems[i].$2,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  fontSize: 21,
                                  fontWeight: FontWeight.w800,
                                  color: context.v21Ink,
                                  fontFeatures: const [
                                    FontFeature.tabularFigures(),
                                  ],
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                  ],
                ),
              );
            }
            final cellW = (constraints.maxWidth - 2 * 10) / 3;
            return Wrap(
              spacing: 10,
              runSpacing: 10,
              children: [
                for (final cell in sixItems)
                  SizedBox(
                    width: cellW,
                    child: V21KpiTile(label: cell.$1, value: cell.$2),
                  ),
              ],
            );
          },
        ),
        const SizedBox(height: 6),
        Text(
          '(总收款 = 营业收款 + 会员充值收款 + 销账还款收款 + 订金收款 + 礼品卡收款)',
          style: TextStyle(fontSize: 11, color: context.v21Ink3),
        ),
        const SizedBox(height: 14),

        // Channel Tree Table
        V21Card(
          title: '按支付方式构成（支持展开线上子渠道）',
          child: !rep.available('reconciliation.channelGroups')
              ? const Text('支付渠道明细暂不可用')
              : rep.channelGroups.isEmpty
                  ? const V21EmptyBox(title: '所选时间范围暂无支付渠道入账明细')
                  : Table(
                      columnWidths: const {
                        0: FlexColumnWidth(1.4),
                        1: FlexColumnWidth(3.6),
                        2: FlexColumnWidth(2.4),
                        3: FlexColumnWidth(2.4),
                        4: FlexColumnWidth(2.4),
                        5: FlexColumnWidth(2.2),
                      },
                      children: [
                        TableRow(
                          decoration: BoxDecoration(
                            color: context.v21Subtle,
                            border: Border(
                              bottom: BorderSide(color: context.v21Border),
                            ),
                          ),
                          children: const [
                            _Th('序号'),
                            _Th('支付方式'),
                            _Th('总收款(实收)'),
                            _Th('营业收款(实收)'),
                            _Th('会员充值收款'),
                            _Th('销账还款收款'),
                          ],
                        ),
                        ..._buildChannelRows(context, rep.channelGroups),
                      ],
                    ),
        ),
      ],
    );
  }

  List<TableRow> _buildChannelRows(
    BuildContext context,
    List<_ChannelGroupItem> groups,
  ) {
    final rows = <TableRow>[];
    for (final ch in groups) {
      final hasSubs = ch.subChannels.isNotEmpty;
      final expanded = !_collapsedChannelSeqs.contains(ch.seq);
      rows.add(
        TableRow(
          decoration: BoxDecoration(
            border: Border(bottom: BorderSide(color: context.v21Row)),
          ),
          children: [
            InkWell(
              key: ValueKey('v21-report-channel-toggle-${ch.seq}'),
              onTap: hasSubs
                  ? () {
                      setState(() {
                        if (expanded) {
                          _collapsedChannelSeqs.add(ch.seq);
                        } else {
                          _collapsedChannelSeqs.remove(ch.seq);
                        }
                      });
                    }
                  : null,
              child: Padding(
                padding:
                    const EdgeInsets.symmetric(horizontal: 10, vertical: 10),
                child: Text(
                  hasSubs
                      ? '${expanded ? '[-]' : '[+]'} ${ch.seq}'
                      : '${ch.seq}',
                  style: TextStyle(
                    fontSize: 12.5,
                    fontWeight: FontWeight.w700,
                    color: hasSubs ? _brandBlue : context.v21Ink,
                  ),
                ),
              ),
            ),
            _Td(ch.name, bold: true),
            _Td('¥${ch.totalAmount.toStringAsFixed(2)}', bold: true),
            _Td('¥${ch.bizAmount.toStringAsFixed(2)}', bold: true),
            _Td(
              ch.rechargeAmount != null
                  ? '¥${ch.rechargeAmount!.toStringAsFixed(2)}'
                  : '--',
            ),
            _Td(
              ch.repayAmount != null
                  ? '¥${ch.repayAmount!.toStringAsFixed(2)}'
                  : '--',
            ),
          ],
        ),
      );

      if (hasSubs && expanded) {
        for (var idx = 0; idx < ch.subChannels.length; idx++) {
          final sub = ch.subChannels[idx];
          final branch = idx == ch.subChannels.length - 1 ? '└' : '├';
          rows.add(
            TableRow(
              decoration: BoxDecoration(
                color: context.v21Subtle,
                border: Border(bottom: BorderSide(color: context.v21Row)),
              ),
              children: [
                const SizedBox.shrink(),
                Padding(
                  padding: const EdgeInsets.only(
                    left: 24,
                    right: 10,
                    top: 9,
                    bottom: 9,
                  ),
                  child: Text(
                    '$branch ${sub.name}${sub.orderCount != null ? ' (${sub.orderCount} 笔)' : ''}',
                    style: TextStyle(fontSize: 12, color: context.v21Ink2),
                  ),
                ),
                _Td('¥${sub.amount.toStringAsFixed(2)}'),
                _Td('¥${sub.bizAmount.toStringAsFixed(2)}'),
                _Td(
                  sub.rechargeAmount != null
                      ? '¥${sub.rechargeAmount!.toStringAsFixed(2)}'
                      : '--',
                ),
                const _Td('--'),
              ],
            ),
          );
        }
      }
    }
    return rows;
  }

  // ===========================================================================
  // TAB 4: 会员数据
  // ===========================================================================
  Widget _buildTab4Member(BuildContext context, _AdminOverviewPayload rep) {
    final penetration = rep.revenue > 0
        ? (rep.memberConsumption / rep.revenue * 100).toStringAsFixed(2)
        : '0.00';

    return LayoutBuilder(
      builder: (context, constraints) {
        final cols = constraints.maxWidth >= 880
            ? 4
            : (constraints.maxWidth >= 520 ? 2 : 1);
        final w = (constraints.maxWidth - (cols - 1) * 12) / cols;
        return Wrap(
          spacing: 12,
          runSpacing: 12,
          children: [
            SizedBox(
              width: w,
              child: V21KpiTile(
                label: '门店关联会员总数',
                value: '${rep.totalMembers} 人',
                sub: '本期新增 +${rep.newMembers} 人',
                badge: const V21Badge('会员池', tone: V21Tone.ok),
              ),
            ),
            SizedBox(
              width: w,
              child: V21KpiTile(
                label: '本期储值总额 (充值)',
                value: '¥${rep.rechargeTotal.toStringAsFixed(2)}',
                sub:
                    '本金 ¥${rep.rechargePrincipal.toStringAsFixed(2)} · 赠送 ¥${rep.rechargeGift.toStringAsFixed(2)}',
                badge: const V21Badge('储值动销', tone: V21Tone.info),
              ),
            ),
            SizedBox(
              width: w,
              child: V21KpiTile(
                label: '会员储值消费扣减',
                value: '¥${rep.memberConsumption.toStringAsFixed(2)}',
                sub: '储值消费渗透率 $penetration%',
              ),
            ),
            SizedBox(
              width: w,
              child: V21KpiTile(
                label: '会员储值沉淀总余额',
                value: '¥${rep.storedBalancePool.toStringAsFixed(2)}',
                sub: '有余额活跃会员 ${rep.activeBalanceMembers} 人',
                valueColor: _brandBlue,
                badge: const V21Badge('沉淀余额', tone: V21Tone.info),
              ),
            ),
          ],
        );
      },
    );
  }

  // ===========================================================================
  // Shared Helpers & Modals
  // ===========================================================================
  Widget _buildUnsettledSubCell(
    BuildContext context, {
    required double width,
    required String label,
    required String value,
    required String sub,
  }) {
    return SizedBox(
      width: width,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label, style: TextStyle(fontSize: 12, color: context.v21Ink3)),
          const SizedBox(height: 4),
          Text(
            value,
            style: TextStyle(
              fontSize: 16,
              fontWeight: FontWeight.w700,
              color: context.v21Ink,
            ),
          ),
          const SizedBox(height: 2),
          Text(sub, style: TextStyle(fontSize: 11, color: context.v21Ink3)),
        ],
      ),
    );
  }

  Widget _buildMatrixCell(
    BuildContext context, {
    required double width,
    required String label,
    required String value,
  }) {
    return Container(
      width: width,
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 11),
      decoration: BoxDecoration(
        color: context.isDarkV21 ? context.v21Subtle : const Color(0xfffafafa),
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: context.v21Border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label, style: TextStyle(fontSize: 11.5, color: context.v21Ink3)),
          const SizedBox(height: 4),
          Text(
            value,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(
              fontSize: 16,
              fontWeight: FontWeight.w700,
              color: context.v21Ink,
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildSummaryLine(
    BuildContext context,
    String label,
    String value, {
    bool muted = false,
  }) {
    return Row(
      mainAxisAlignment: MainAxisAlignment.spaceBetween,
      children: [
        Text(
          label,
          style: TextStyle(
            fontSize: 13,
            color: muted ? context.v21Ink3 : context.v21Ink2,
          ),
        ),
        Text(
          value,
          style: TextStyle(
            fontSize: muted ? 13 : 15,
            fontWeight: muted ? FontWeight.w500 : FontWeight.w700,
            color: muted ? context.v21Ink3 : context.v21Ink,
          ),
        ),
      ],
    );
  }

  Widget _buildSegmentedGroup(
    BuildContext context, {
    required List<(String, String)> items,
    required String selected,
    required ValueChanged<String> onSelect,
  }) {
    final bg =
        context.isDarkV21 ? context.v21Subtle : const Color(0xfff3f4f6);
    return Container(
      padding: const EdgeInsets.all(3),
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(8),
      ),
      child: Wrap(
        spacing: 2,
        runSpacing: 2,
        children: [
          for (final item in items)
            InkWell(
              onTap: () => onSelect(item.$1),
              borderRadius: BorderRadius.circular(6),
              child: Container(
                padding:
                    const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                decoration: BoxDecoration(
                  color: selected == item.$1
                      ? context.v21Surface
                      : Colors.transparent,
                  borderRadius: BorderRadius.circular(6),
                ),
                child: Text(
                  item.$2,
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                    color:
                        selected == item.$1 ? _brandBlue : context.v21Ink2,
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }

  void _showPrintablePreview(String text) {
    showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('日结/营业小票快照文本'),
        content: SizedBox(
          width: 460,
          child: SingleChildScrollView(
            child: SelectableText(
              text,
              style: const TextStyle(fontFamily: 'monospace', fontSize: 12.5),
            ),
          ),
        ),
        actions: [
          FilledButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('关闭'),
          ),
        ],
      ),
    );
  }

  void _showExplanationDialog() {
    showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('营业概况与收款对账口径说明'),
        content: const SizedBox(
          width: 520,
          child: SingleChildScrollView(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  '1. 什么是营业结算时间？',
                  style: TextStyle(
                    fontWeight: FontWeight.w700,
                    color: _brandBlue,
                  ),
                ),
                SizedBox(height: 4),
                Text(
                  '以当前门店的财务结算切日时间（默认 04:00）作为营业日切换点，统计窗口含起始时刻，不含结束时刻。',
                  style: TextStyle(fontSize: 13, height: 1.5),
                ),
                SizedBox(height: 12),
                Text(
                  '2. 核心营收守恒等式',
                  style: TextStyle(
                    fontWeight: FontWeight.w700,
                    color: _brandBlue,
                  ),
                ),
                SizedBox(height: 4),
                Text(
                  '营业收入（实收净额）= 营业总额（应收流水）- 优惠金额（总抵扣），并已扣除已发生退款。\n单日已封账时优先读取不可变封账快照，跨日范围实时聚合已结订单。',
                  style: TextStyle(fontSize: 13, height: 1.5),
                ),
                SizedBox(height: 12),
                Text(
                  '3. 储值与挂账对账原则',
                  style: TextStyle(
                    fontWeight: FontWeight.w700,
                    color: _brandBlue,
                  ),
                ),
                SizedBox(height: 4),
                Text(
                  '可在「3. 收款对账」中一键切换是否将会员储值消费计入收款汇总；管理端严格调用 /admin/report/overview，与收银端营业概况口径 1:1 一致。',
                  style: TextStyle(fontSize: 13, height: 1.5),
                ),
              ],
            ),
          ),
        ),
        actions: [
          FilledButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('我知道了'),
          ),
        ],
      ),
    );
  }
}

class _Th extends StatelessWidget {
  const _Th(this.text);
  final String text;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 9),
      child: Text(
        text,
        style: TextStyle(
          fontSize: 12,
          fontWeight: FontWeight.w700,
          color: context.v21Ink2,
        ),
      ),
    );
  }
}

class _Td extends StatelessWidget {
  const _Td(this.text, {this.bold = false, this.color});
  final String text;
  final bool bold;
  final Color? color;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 10),
      child: Text(
        text,
        style: TextStyle(
          fontSize: 12.5,
          fontWeight: bold ? FontWeight.w700 : FontWeight.w400,
          color: color ?? context.v21Ink,
        ),
      ),
    );
  }
}

// =============================================================================
// Typed Parsing Models for `/admin/report/overview`
// =============================================================================

class _ChannelKpiSlice {
  const _ChannelKpiSlice({
    required this.avgOrderAmount,
    required this.avgTableAmount,
    required this.tableTurnoverRate,
    required this.dinerCount,
    required this.refundAmount,
    required this.serviceFee,
  });

  final double avgOrderAmount;
  final double avgTableAmount;
  final double tableTurnoverRate;
  final int dinerCount;
  final double refundAmount;
  final double serviceFee;

  factory _ChannelKpiSlice.fromMap(Map<String, dynamic> m) {
    return _ChannelKpiSlice(
      avgOrderAmount: v21Double(m['avgOrderAmount']),
      avgTableAmount: v21Double(m['avgTableAmount']),
      tableTurnoverRate: v21Double(m['tableTurnoverRate']),
      dinerCount: v21Int(m['dinerCount']),
      refundAmount: v21Double(m['refundAmount']),
      serviceFee: v21Double(m['serviceFee']),
    );
  }
}

class _DiscountItem {
  const _DiscountItem({
    required this.name,
    required this.count,
    required this.amount,
    required this.percentage,
  });

  final String name;
  final int count;
  final double amount;
  final String percentage;
}

class _CategoryRankRow {
  const _CategoryRankRow({
    required this.rank,
    required this.name,
    required this.quantity,
    required this.amount,
    required this.revenue,
  });

  final int rank;
  final String name;
  final int quantity;
  final double amount;
  final double revenue;
}

class _ChannelSubRow {
  const _ChannelSubRow({
    required this.name,
    required this.amount,
    required this.bizAmount,
    this.rechargeAmount,
    this.orderCount,
  });

  final String name;
  final double amount;
  final double bizAmount;
  final double? rechargeAmount;
  final int? orderCount;
}

class _ChannelGroupItem {
  const _ChannelGroupItem({
    required this.seq,
    required this.name,
    required this.totalAmount,
    required this.bizAmount,
    this.rechargeAmount,
    this.repayAmount,
    this.subChannels = const [],
  });

  final int seq;
  final String name;
  final double totalAmount;
  final double bizAmount;
  final double? rechargeAmount;
  final double? repayAmount;
  final List<_ChannelSubRow> subChannels;
}

class _AdminOverviewPayload {
  const _AdminOverviewPayload({
    required this.shopName,
    required this.windowStart,
    required this.windowEnd,
    required this.unavailable,
    required this.revenue,
    required this.grossTotal,
    required this.discountTotal,
    required this.revenueRefundAmount,
    required this.giftPayAmount,
    required this.discountRate,
    required this.orderCount,
    required this.storedConsume,
    required this.receivableAmount,
    required this.unsettledTotal,
    required this.unsettledGross,
    required this.unsettledDiscount,
    required this.unsettledOrders,
    required this.dineInPersons,
    required this.activeTables,
    required this.totalTables,
    required this.defaultKpi,
    required this.kpisByChannel,
    required this.discounts,
    required this.soldQuantity,
    required this.dishRevenue,
    required this.dishDiscountAmount,
    required this.dishSalesAmount,
    required this.refundQuantity,
    required this.dishRefundAmount,
    required this.giftQuantity,
    required this.giftAmount,
    required this.dishGrossRevenue,
    required this.otherRevenueDiff,
    required this.majorCategories,
    required this.middleCategories,
    required this.totalCollections,
    required this.bizCollections,
    required this.memberRechargeCollections,
    required this.receivableRepayCollections,
    required this.depositCollections,
    required this.giftCardCollections,
    required this.channelGroups,
    required this.totalMembers,
    required this.newMembers,
    required this.rechargeTotal,
    required this.rechargePrincipal,
    required this.rechargeGift,
    required this.memberConsumption,
    required this.storedBalancePool,
    required this.activeBalanceMembers,
    this.printableText,
  });

  final String shopName;
  final String windowStart;
  final String windowEnd;
  final Set<String> unavailable;

  final double revenue;
  final double grossTotal;
  final double discountTotal;
  final double revenueRefundAmount;
  final double giftPayAmount;
  final String discountRate;
  final int orderCount;
  final double storedConsume;
  final double receivableAmount;

  final double unsettledTotal;
  final double unsettledGross;
  final double unsettledDiscount;
  final int unsettledOrders;
  final int dineInPersons;
  final int activeTables;
  final int totalTables;

  final _ChannelKpiSlice defaultKpi;
  final Map<String, _ChannelKpiSlice> kpisByChannel;
  final List<_DiscountItem> discounts;

  final int soldQuantity;
  final double dishRevenue;
  final double dishDiscountAmount;
  final double dishSalesAmount;
  final int refundQuantity;
  final double dishRefundAmount;
  final int giftQuantity;
  final double giftAmount;
  final double dishGrossRevenue;
  final double otherRevenueDiff;
  final List<_CategoryRankRow> majorCategories;
  final List<_CategoryRankRow> middleCategories;

  final double totalCollections;
  final double bizCollections;
  final double memberRechargeCollections;
  final double receivableRepayCollections;
  final double depositCollections;
  final double giftCardCollections;
  final List<_ChannelGroupItem> channelGroups;

  final int totalMembers;
  final int newMembers;
  final double rechargeTotal;
  final double rechargePrincipal;
  final double rechargeGift;
  final double memberConsumption;
  final double storedBalancePool;
  final int activeBalanceMembers;
  final String? printableText;

  bool available(String field) => !unavailable.contains(field);

  _ChannelKpiSlice kpiForChannel(String key) =>
      kpisByChannel[key] ?? defaultKpi;

  factory _AdminOverviewPayload.fromRaw(Object? raw) {
    final root = v21Map(raw);
    final data = root['overview'] is Map
        ? v21Map(root['overview'])
        : (root['data'] is Map ? v21Map(root['data']) : root);

    final meta = v21Map(data['metadata']);
    final rev = v21Map(data['revenue']);
    final uns = v21Map(data['unsettled']);
    final kpis = v21Map(data['operationalKpis']);
    final ds = v21Map(data['dishSales']);
    final rec = v21Map(data['reconciliation']);
    final mem = v21Map(data['member']);

    final blockedRaw = data['unavailable'];
    final unavailable = <String>{
      if (blockedRaw is List) ...blockedRaw.map((e) => e.toString()),
      for (final f in const ['unsettled', 'discounts', 'dishSales', 'member'])
        if (data[f] == null) f,
      if (rev['storedConsume'] == null) 'revenue.storedConsume',
      if (rev['receivableAmount'] == null) 'revenue.receivableAmount',
      if (rev['discountRate'] == null) 'revenue.discountRate',
      if (kpis['avgOrderAmount'] == null) 'operationalKpis.avgOrderAmount',
      if (kpis['avgTableAmount'] == null) 'operationalKpis.avgTableAmount',
      if (kpis['tableTurnoverRate'] == null) 'operationalKpis.tableTurnoverRate',
      if (kpis['dinerCount'] == null) 'operationalKpis.dinerCount',
      if (kpis['serviceFee'] == null) 'operationalKpis.serviceFee',
      for (final f in const [
        'totalCollections',
        'bizCollections',
        'memberRechargeCollections',
        'receivableRepayCollections',
        'depositCollections',
        'giftCardCollections',
        'channelGroups',
      ])
        if (rec[f] == null) 'reconciliation.$f',
    };

    final byChannelMap = <String, _ChannelKpiSlice>{};
    final rawByChannel = v21Map(kpis['byChannel']);
    for (final entry in rawByChannel.entries) {
      if (entry.value is Map) {
        byChannelMap[entry.key] =
            _ChannelKpiSlice.fromMap(v21Map(entry.value));
      }
    }

    List<_CategoryRankRow> parseRanks(Object? listRaw) {
      if (listRaw is! List) return const [];
      return listRaw.whereType<Map>().map((e) {
        final m = v21Map(e);
        return _CategoryRankRow(
          rank: v21Int(m['rank'], 1),
          name: v21Str(m['name'], '未分类'),
          quantity: v21Int(m['quantity']),
          amount: v21Double(m['amount']),
          revenue: v21Double(m['revenue']),
        );
      }).toList(growable: false);
    }

    final discounts = (data['discounts'] is List)
        ? (data['discounts'] as List).whereType<Map>().map((e) {
            final m = v21Map(e);
            return _DiscountItem(
              name: v21Str(m['name'], '优惠明细'),
              count: v21Int(m['count']),
              amount: v21Double(m['amount']),
              percentage: v21Str(m['percentage'], '0.0%'),
            );
          }).toList(growable: false)
        : const <_DiscountItem>[];

    final channelGroups = (rec['channelGroups'] is List)
        ? (rec['channelGroups'] as List).whereType<Map>().map((e) {
            final m = v21Map(e);
            final subs = (m['subChannels'] is List)
                ? (m['subChannels'] as List).whereType<Map>().map((s) {
                    final sm = v21Map(s);
                    return _ChannelSubRow(
                      name: v21Str(sm['name']),
                      amount: v21Double(sm['amount']),
                      bizAmount: v21Double(sm['bizAmount']),
                      rechargeAmount: sm['rechargeAmount'] != null
                          ? v21Double(sm['rechargeAmount'])
                          : null,
                      orderCount: sm['orderCount'] != null
                          ? v21Int(sm['orderCount'])
                          : null,
                    );
                  }).toList(growable: false)
                : const <_ChannelSubRow>[];
            return _ChannelGroupItem(
              seq: v21Int(m['seq'], 1),
              name: v21Str(m['name']),
              totalAmount: v21Double(m['totalAmount']),
              bizAmount: v21Double(m['bizAmount']),
              rechargeAmount: m['rechargeAmount'] != null
                  ? v21Double(m['rechargeAmount'])
                  : null,
              repayAmount:
                  m['repayAmount'] != null ? v21Double(m['repayAmount']) : null,
              subChannels: subs,
            );
          }).toList(growable: false)
        : const <_ChannelGroupItem>[];

    return _AdminOverviewPayload(
      shopName: v21Str(meta['shopName']),
      windowStart: v21Str(meta['windowStart']),
      windowEnd: v21Str(meta['windowEnd']),
      unavailable: unavailable,
      revenue: v21Double(rev['revenue']),
      grossTotal: v21Double(rev['grossTotal']),
      discountTotal: v21Double(rev['discountTotal']),
      revenueRefundAmount: rev['refundAmount'] != null
          ? v21Double(rev['refundAmount'])
          : v21Double(kpis['refundAmount']),
      giftPayAmount: v21Double(rev['giftPayAmount']),
      discountRate: v21Str(rev['discountRate'], '0.00%'),
      orderCount: v21Int(rev['orderCount']),
      storedConsume: v21Double(rev['storedConsume']),
      receivableAmount: v21Double(rev['receivableAmount']),
      unsettledTotal: v21Double(uns['unsettledTotal']),
      unsettledGross: v21Double(uns['unsettledGross']),
      unsettledDiscount: v21Double(uns['unsettledDiscount']),
      unsettledOrders: v21Int(uns['unsettledOrders']),
      dineInPersons: v21Int(uns['dineInPersons']),
      activeTables: v21Int(uns['activeTables']),
      totalTables: v21Int(uns['totalTables']),
      defaultKpi: _ChannelKpiSlice.fromMap(kpis),
      kpisByChannel: byChannelMap,
      discounts: discounts,
      soldQuantity: v21Int(ds['soldQuantity']),
      dishRevenue: v21Double(ds['dishRevenue']),
      dishDiscountAmount: v21Double(ds['dishDiscountAmount']),
      dishSalesAmount: v21Double(ds['dishSalesAmount']),
      refundQuantity: v21Int(ds['refundQuantity']),
      dishRefundAmount: v21Double(ds['refundAmount']),
      giftQuantity: v21Int(ds['giftQuantity']),
      giftAmount: v21Double(ds['giftAmount']),
      dishGrossRevenue: v21Double(ds['grossRevenue']),
      otherRevenueDiff: v21Double(ds['otherRevenueDiff']),
      majorCategories: parseRanks(ds['majorCategories']),
      middleCategories: parseRanks(ds['middleCategories']),
      totalCollections: v21Double(rec['totalCollections']),
      bizCollections: v21Double(rec['bizCollections']),
      memberRechargeCollections: v21Double(rec['memberRechargeCollections']),
      receivableRepayCollections: v21Double(rec['receivableRepayCollections']),
      depositCollections: v21Double(rec['depositCollections']),
      giftCardCollections: v21Double(rec['giftCardCollections']),
      channelGroups: channelGroups,
      totalMembers: v21Int(mem['totalMembers']),
      newMembers: v21Int(mem['newMembers']),
      rechargeTotal: v21Double(mem['rechargeTotal']),
      rechargePrincipal: v21Double(mem['rechargePrincipal']),
      rechargeGift: v21Double(mem['rechargeGift']),
      memberConsumption: v21Double(mem['memberConsumption']),
      storedBalancePool: v21Double(mem['storedBalancePool']),
      activeBalanceMembers: v21Int(mem['activeBalanceMembers']),
      printableText: data['printableText'] as String?,
    );
  }
}
