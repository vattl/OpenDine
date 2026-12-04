import 'package:flutter/material.dart';

import '../../cashier_shell/presentation/cashier_components.dart';
import '../../cashier_shell/presentation/cashier_tokens.dart';
import '../data/cashier_shift_repository.dart';
import '../domain/cashier_shift.dart';
import 'cashier_shift_workbench.dart';

enum CashierHistoryTab {
  shiftHistory,
  zReportHistory,
}

class CashierHistoryManagementPage extends StatefulWidget {
  const CashierHistoryManagementPage({
    super.key,
    required this.repository,
    this.shopId,
    this.initialTab = CashierHistoryTab.shiftHistory,
    this.onOpenReport,
    this.onOpenDailyClose,
  });

  final CashierShiftRepository repository;
  final int? shopId;
  final CashierHistoryTab initialTab;
  final ValueChanged<String>? onOpenReport;
  final ValueChanged<String>? onOpenDailyClose;

  @override
  State<CashierHistoryManagementPage> createState() =>
      _CashierHistoryManagementPageState();
}

class _CashierHistoryManagementPageState
    extends State<CashierHistoryManagementPage> {
  late CashierHistoryTab _currentTab;

  @override
  void initState() {
    super.initState();
    _currentTab = widget.initialTab;
  }

  @override
  Widget build(BuildContext context) {
    final isShift = _currentTab == CashierHistoryTab.shiftHistory;
    return Material(
      color: context.cashier.canvas,
      child: SafeArea(
        child: LayoutBuilder(
          builder: (context, viewport) => ListView(
            padding: const EdgeInsets.fromLTRB(24, 20, 24, 40),
            children: [
              Center(
                child: ConstrainedBox(
                  key: const Key('cashier-shift-secondary-content-frame'),
                  constraints: BoxConstraints(
                    maxWidth: _historyContentMaxWidth(viewport.maxWidth - 48),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      // Breadcrumb
                      Row(
                        children: [
                          TextButton(
                            onPressed: () => Navigator.of(context).pop(),
                            style: TextButton.styleFrom(
                              padding: EdgeInsets.zero,
                              minimumSize: const Size(0, 38),
                            ),
                            child: const Text('当班与日结'),
                          ),
                          Padding(
                            padding: const EdgeInsets.symmetric(horizontal: 9),
                            child: Text(
                              '/',
                              style: TextStyle(color: context.cashier.inkMuted),
                            ),
                          ),
                          Text(
                            isShift ? '历史交班' : '历史报表',
                            style: TextStyle(color: context.cashier.inkMuted),
                          ),
                        ],
                      ),
                      const SizedBox(height: 8),

                      // Header with Tabs
                      LayoutBuilder(
                        builder: (context, constraints) {
                          final heading = Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                isShift
                                    ? 'CLOSED DRAWER SESSIONS'
                                    : 'IMMUTABLE DAILY SNAPSHOTS',
                                style: TextStyle(
                                  color: context.cashier.inkMuted,
                                  fontSize: 12,
                                  fontWeight: FontWeight.w700,
                                  letterSpacing: 1.1,
                                ),
                              ),
                              const SizedBox(height: 5),
                              Text(
                                isShift ? '历史交班记录' : '历史 Z 报表',
                                style: const TextStyle(
                                  fontSize: 28,
                                  fontWeight: FontWeight.w800,
                                ),
                              ),
                              const SizedBox(height: 4),
                              Text(
                                isShift
                                    ? '展示已完成盲盘并关闭的钱箱会话与平账差异。'
                                    : '按服务端连续营业日历及不可变关账快照重现，未关账营业日不伪造快照。',
                                style: TextStyle(
                                  color: context.cashier.inkMuted,
                                ),
                              ),
                            ],
                          );

                          final tabSelector = Container(
                            decoration: BoxDecoration(
                              color: context.cashier.subtle,
                              borderRadius: BorderRadius.circular(8),
                              border: Border.all(color: context.cashier.border),
                            ),
                            padding: const EdgeInsets.all(3),
                            child: Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                _TabItem(
                                  key: const Key('history-tab-shift'),
                                  label: '交班历史',
                                  icon: Icons.history_rounded,
                                  selected: isShift,
                                  onTap: () => setState(
                                    () => _currentTab =
                                        CashierHistoryTab.shiftHistory,
                                  ),
                                ),
                                _TabItem(
                                  key: const Key('history-tab-report'),
                                  label: '历史报表 (Z 报表)',
                                  icon: Icons.assessment_outlined,
                                  selected: !isShift,
                                  onTap: () => setState(
                                    () => _currentTab =
                                        CashierHistoryTab.zReportHistory,
                                  ),
                                ),
                              ],
                            ),
                          );

                          if (constraints.maxWidth < 760) {
                            return Column(
                              crossAxisAlignment: CrossAxisAlignment.stretch,
                              children: [
                                heading,
                                const SizedBox(height: 14),
                                Align(
                                  alignment: Alignment.centerLeft,
                                  child: tabSelector,
                                ),
                              ],
                            );
                          }
                          return Row(
                            crossAxisAlignment: CrossAxisAlignment.end,
                            children: [
                              Expanded(child: heading),
                              const SizedBox(width: 20),
                              tabSelector,
                            ],
                          );
                        },
                      ),
                      const SizedBox(height: 18),

                      // Body View
                      AnimatedSwitcher(
                        duration: const Duration(milliseconds: 200),
                        child: isShift
                            ? _ShiftHistoryListSection(
                                key: const ValueKey('shift-history-section'),
                                repository: widget.repository,
                                shopId: widget.shopId,
                              )
                            : _ZReportHistoryListSection(
                                key: const ValueKey('zreport-history-section'),
                                repository: widget.repository,
                                shopId: widget.shopId,
                                onOpenReport: widget.onOpenReport ?? (_) {},
                                onOpenDailyClose: widget.onOpenDailyClose,
                              ),
                      ),
                    ],
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _TabItem extends StatelessWidget {
  const _TabItem({
    super.key,
    required this.label,
    required this.icon,
    required this.selected,
    required this.onTap,
  });

  final String label;
  final IconData icon;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(6),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
        decoration: BoxDecoration(
          color: selected ? context.cashier.surface : Colors.transparent,
          borderRadius: BorderRadius.circular(6),
          boxShadow: selected
              ? [
                  BoxShadow(
                    color: Colors.black.withValues(alpha: 0.05),
                    blurRadius: 4,
                    offset: const Offset(0, 1),
                  ),
                ]
              : null,
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(
              icon,
              size: 16,
              color: selected ? context.cashier.ink : context.cashier.inkMuted,
            ),
            const SizedBox(width: 6),
            Text(
              label,
              style: TextStyle(
                fontSize: 13,
                fontWeight: selected ? FontWeight.w800 : FontWeight.w600,
                color:
                    selected ? context.cashier.ink : context.cashier.inkMuted,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _ShiftHistoryListSection extends StatefulWidget {
  const _ShiftHistoryListSection({
    super.key,
    required this.repository,
    this.shopId,
  });

  final CashierShiftRepository repository;
  final int? shopId;

  @override
  State<_ShiftHistoryListSection> createState() =>
      _ShiftHistoryListSectionState();
}

class _ShiftHistoryListSectionState extends State<_ShiftHistoryListSection> {
  final List<ShiftSummaryReport> reports = [];
  int? cursor;
  bool hasMore = false;
  bool loading = true;
  Object? error;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load({bool more = false}) async {
    if (more && (!hasMore || loading)) return;
    setState(() {
      loading = true;
      error = null;
    });
    try {
      final page = await widget.repository.loadShiftReports(
        shopId: widget.shopId,
        cursor: more ? cursor : null,
      );
      if (!mounted) return;
      setState(() {
        if (!more) reports.clear();
        reports.addAll(page.items);
        cursor = page.nextCursor;
        hasMore = page.hasMore;
        loading = false;
      });
    } catch (exception) {
      if (mounted) {
        setState(() {
          error = exception;
          loading = false;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    if (error != null && reports.isEmpty) {
      return CashierStateView(
        state: CashierViewState.error,
        title: '历史交班加载失败',
        message: '$error',
        actionLabel: '重试',
        onAction: _load,
      );
    }
    if (loading && reports.isEmpty) {
      return const CashierStateView(
        state: CashierViewState.loading,
        title: '正在读取历史交班',
        message: '请稍候',
      );
    }
    if (reports.isEmpty) {
      return const CashierStateView(
        state: CashierViewState.empty,
        title: '暂无历史交班',
        message: '完成首个盲盘交班后会显示在这里。',
      );
    }
    return Column(
      children: [
        for (final report in reports) ...[
          CashierCard(
            padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 16),
            child: Row(
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        '班次 #${report.sessionId} · ${report.operatorName ?? '操作员 #${report.operatorId ?? '--'}'}',
                        style: const TextStyle(
                          fontSize: 16,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                      const SizedBox(height: 5),
                      Text(
                        '${report.businessDay ?? '--'} · ${report.terminalName ?? report.terminalId ?? '未命名终端'} / ${report.drawerName ?? report.drawerCode ?? '未命名钱箱'} · ${_formatHistoryDateTime(report.closedAt)}',
                        style: TextStyle(color: context.cashier.inkMuted),
                      ),
                    ],
                  ),
                ),
                CashierStatusBadge(
                  label: report.variance == 0
                      ? '已平账'
                      : '差额 ${_formatSignedMoney(report.variance)}',
                  variant: report.variance == 0
                      ? CashierStatusBadgeVariant.success
                      : CashierStatusBadgeVariant.warning,
                ),
                const SizedBox(width: 12),
                TextButton(
                  onPressed: () => Navigator.of(context).push<void>(
                    MaterialPageRoute(
                      builder: (_) => CashierShiftDetailPage(
                        sessionId: report.sessionId,
                        repository: widget.repository,
                        shopId: widget.shopId,
                      ),
                    ),
                  ),
                  child: const Text('查看报告'),
                ),
                TextButton(
                  onPressed: () => Navigator.of(context).push<void>(
                    MaterialPageRoute(
                      builder: (_) => CashierCashEventsPage(
                        sessionId: report.sessionId,
                        repository: widget.repository,
                        shopId: widget.shopId,
                      ),
                    ),
                  ),
                  child: const Text('现金流水'),
                ),
              ],
            ),
          ),
          const SizedBox(height: 10),
        ],
        if (hasMore)
          TextButton.icon(
            onPressed: loading ? null : () => _load(more: true),
            icon: const Icon(Icons.expand_more_rounded),
            label: Text(loading ? '加载中…' : '加载更多'),
          ),
      ],
    );
  }
}

class _ZReportHistoryListSection extends StatefulWidget {
  const _ZReportHistoryListSection({
    super.key,
    required this.repository,
    required this.onOpenReport,
    this.onOpenDailyClose,
    this.shopId,
  });

  final CashierShiftRepository repository;
  final ValueChanged<String> onOpenReport;
  final ValueChanged<String>? onOpenDailyClose;
  final int? shopId;

  @override
  State<_ZReportHistoryListSection> createState() =>
      _ZReportHistoryListSectionState();
}

class _ZReportHistoryListSectionState
    extends State<_ZReportHistoryListSection> {
  CashierZReportHistoryPage? page;
  Object? error;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    try {
      final value = await widget.repository.loadZReports(
        shopId: widget.shopId,
        limit: 100,
      );
      if (mounted) setState(() => page = value);
    } catch (exception) {
      if (mounted) setState(() => error = exception);
    }
  }

  void _open(String businessDay) {
    widget.onOpenReport(businessDay);
  }

  void _goToDailyClose(String businessDay) {
    widget.onOpenDailyClose?.call(businessDay);
  }

  CashierStatusBadgeVariant _badgeVariant(String state) {
    switch (state.toUpperCase()) {
      case 'CLOSED':
        return CashierStatusBadgeVariant.success;
      case 'REOPENED':
        return CashierStatusBadgeVariant.warning;
      case 'PENDING':
      default:
        return CashierStatusBadgeVariant.warning;
    }
  }

  String _badgeLabel(String state) {
    switch (state.toUpperCase()) {
      case 'CLOSED':
        return '已结 (快照锁定)';
      case 'REOPENED':
        return '已重开';
      case 'PENDING':
      default:
        return '待日结';
    }
  }

  @override
  Widget build(BuildContext context) {
    if (error != null) {
      return CashierStateView(
        state: CashierViewState.error,
        title: '历史 Z 报表加载失败',
        message: '$error',
        actionLabel: '重试',
        onAction: _load,
      );
    }
    if (page == null) {
      return const CashierStateView(
        state: CashierViewState.loading,
        title: '正在读取历史 Z 报表',
        message: '请稍候',
      );
    }
    if (page!.items.isEmpty) {
      return const CashierStateView(
        state: CashierViewState.empty,
        title: '暂无 Z 报表',
        message: '完成营业日关账后会显示在这里。',
      );
    }
    return Column(
      children: [
        if ((page!.pendingDayCount > 1) ||
            (page!.items.any((i) => i.closeState != 'CLOSED'))) ...[
          Container(
            margin: const EdgeInsets.only(bottom: 12),
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
            decoration: BoxDecoration(
              color: const Color(0xfffffbeb),
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: const Color(0xfffde68a)),
            ),
            child: Row(
              children: [
                const Icon(
                  Icons.info_outline_rounded,
                  color: Color(0xffd97706),
                  size: 20,
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Text(
                    page!.pendingDayCount > 0
                        ? '当前共有 ${page!.pendingDayCount} 个营业日待日结。系统严格要求按时序流转，请优先处理标注「去日结」的最早待结日。'
                        : '连续营业日历概览。系统按时序关账，不可跨日跳结。',
                    style: const TextStyle(
                      fontSize: 13,
                      color: Color(0xff92400e),
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
              ],
            ),
          ),
        ],
        for (final item in page!.items) ...[
          CashierCard(
            padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 16),
            child: Row(
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Text(
                            item.snapshotNo.isNotEmpty
                                ? '${item.businessDay} · ${item.snapshotNo}'
                                : item.businessDay,
                            style: const TextStyle(
                              fontSize: 16,
                              fontWeight: FontWeight.w800,
                            ),
                          ),
                          if (item.isNextCloseBusinessDay) ...[
                            const SizedBox(width: 8),
                            Container(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 6,
                                vertical: 2,
                              ),
                              decoration: BoxDecoration(
                                color: const Color(0xffeff6ff),
                                borderRadius: BorderRadius.circular(4),
                                border: Border.all(
                                  color: const Color(0xffbfdbfe),
                                ),
                              ),
                              child: const Text(
                                '最早待结日',
                                style: TextStyle(
                                  fontSize: 11,
                                  fontWeight: FontWeight.w700,
                                  color: Color(0xff1d4ed8),
                                ),
                              ),
                            ),
                          ],
                        ],
                      ),
                      const SizedBox(height: 5),
                      Text(
                        item.closeState == 'PENDING'
                            ? (item.canClose
                                ? '未生成关账快照 · 请点击「去日结」完成该营业日关账'
                                : '需先结更早营业日 · 营业数据待关账后锁定')
                            : (item.closeState == 'REOPENED'
                                ? '${item.orderCount} 笔 · 净销售额 ¥ ${formatCashierMoney(item.netSales)} · 快照已解除封锁待重新关账'
                                : '${item.orderCount} 笔 · 净销售额 ¥ ${formatCashierMoney(item.netSales)} · ${_formatHistoryDateTime(item.closedAt)}'),
                        style: TextStyle(color: context.cashier.inkMuted),
                      ),
                    ],
                  ),
                ),
                CashierStatusBadge(
                  label: _badgeLabel(item.closeState),
                  variant: _badgeVariant(item.closeState),
                ),
                const SizedBox(width: 12),
                if (item.canClose) ...[
                  FilledButton.tonal(
                    onPressed: () => _goToDailyClose(item.businessDay),
                    child: Text(
                      item.closeState == 'REOPENED' ? '重新日结' : '去日结',
                    ),
                  ),
                ] else if (item.closeState == 'PENDING') ...[
                  const Text(
                    '需先结更早营业日',
                    style: TextStyle(
                      fontSize: 12.5,
                      color: Color(0xff94a3b8),
                    ),
                  ),
                ],
                if (item.closeState == 'CLOSED' || item.id != null) ...[
                  TextButton(
                    onPressed: () => _open(item.businessDay),
                    child: const Text('查看报表'),
                  ),
                ],
              ],
            ),
          ),
          const SizedBox(height: 10),
        ],
      ],
    );
  }
}

double _historyContentMaxWidth(double availableWidth) =>
    availableWidth >= 1600 ? 1360 : 1120;

String _formatHistoryDateTime(DateTime? value) {
  if (value == null) return '--';
  final y = value.year.toString().padLeft(4, '0');
  final m = value.month.toString().padLeft(2, '0');
  final d = value.day.toString().padLeft(2, '0');
  final h = value.hour.toString().padLeft(2, '0');
  final min = value.minute.toString().padLeft(2, '0');
  return '$y-$m-$d $h:$min';
}

String _formatSignedMoney(double value) {
  final sign = value > 0 ? '+' : (value < 0 ? '-' : '');
  return '$sign¥ ${formatCashierMoney(value.abs())}';
}
