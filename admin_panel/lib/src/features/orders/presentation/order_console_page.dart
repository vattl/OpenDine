import 'dart:convert';
import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../../core/app_state.dart';
import '../../../core/formatters.dart';
import '../../admin_v21/admin_v21_theme.dart';
import '../../admin_v21/v21_time_range_bar.dart';
import '../../auth/data/access_approval_repository.dart';
import '../../cashier_settings/domain/receipt_preview_models.dart';
import '../../cashier_settings/presentation/cashier_receipt_preview_dialog.dart';
import '../../cashier_shell/presentation/cashier_approval_dialog.dart';
import '../data/order_repository.dart';
import '../domain/admin_order.dart';
import '../domain/order_query.dart';

class OrderConsolePage extends StatefulWidget {
  const OrderConsolePage({
    super.key,
    required this.appState,
    required this.repository,
    required this.approvalRepository,
  });

  final AppState appState;
  final OrderRepository repository;

  /// 权限中心审批仓库：删除订单等敏感操作统一走店长现场授权。
  final AccessApprovalRepository approvalRepository;

  @override
  State<OrderConsolePage> createState() => _OrderConsolePageState();
}

class _OrderConsolePageState extends State<OrderConsolePage> {
  final keywordController = TextEditingController();
  final tableController = TextEditingController();
  final minAmountController = TextEditingController();
  final maxAmountController = TextEditingController();
  late V21TimeRangeValue _timeRange =
      V21TimeRangeValue.fromPreset(V21TimePreset.today);
  late OrderQuery query = OrderQuery(
    startTime: _timeRange.startIso,
    endTime: _timeRange.endIso,
  );
  PagedOrders? page;
  String? error;
  bool loading = false;
  int? busyOrderId;
  String? auditFilter;

  void _setAuditFilter(String? filter) {
    setState(() {
      auditFilter = filter;
      query = query.copyWith(pageNum: 1, auditFilter: filter);
    });
    _load();
  }

  void _resetFilters() {
    keywordController.clear();
    tableController.clear();
    minAmountController.clear();
    maxAmountController.clear();
    setState(() {
      auditFilter = null;
      _timeRange = V21TimeRangeValue.fromPreset(V21TimePreset.today);
      query = OrderQuery(
        startTime: _timeRange.startIso,
        endTime: _timeRange.endIso,
      );
    });
    _load();
  }

  static const statusOptions = <_StatusFilter>[
    _StatusFilter(label: '全部订单', value: null),
    _StatusFilter(label: '未结账', value: 'unsettled'),
    _StatusFilter(label: '已结账', value: 'success'),
    _StatusFilter(label: '已退款', value: 'refunded'),
    _StatusFilter(label: '已取消', value: 'cancelled'),
  ];

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void didUpdateWidget(covariant OrderConsolePage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId) {
      query = OrderQuery(
        startTime: _timeRange.startIso,
        endTime: _timeRange.endIso,
      );
      keywordController.clear();
      _load();
    }
  }

  void _onTimeRangeChanged(V21TimeRangeValue next) {
    setState(() {
      _timeRange = next;
      query = query.copyWith(
        pageNum: 1,
        startTime: next.startIso,
        endTime: next.endIso,
      );
    });
    _load();
  }

  @override
  void dispose() {
    keywordController.dispose();
    tableController.dispose();
    minAmountController.dispose();
    maxAmountController.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    final shopId = widget.appState.currentShopId;
    if (shopId == null) {
      setState(() {
        error = '当前账号没有可访问门店，无法查询订单';
        loading = false;
      });
      return;
    }
    setState(() {
      loading = true;
      error = null;
    });
    try {
      final next = await widget.repository.listOrders(query, shopId: shopId);
      if (mounted) {
        setState(() {
          page = next;
          error = null;
        });
      }
    } catch (e) {
      if (mounted) setState(() => error = '$e');
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  void _search() {
    final minVal = double.tryParse(minAmountController.text.trim());
    final maxVal = double.tryParse(maxAmountController.text.trim());
    setState(() {
      query = query.copyWith(
        pageNum: 1,
        keyword: keywordController.text.trim(),
        tableNumber: tableController.text.trim(),
        minAmount: minVal,
        maxAmount: maxVal,
      );
    });
    _load();
  }

  void _setPaymentMethod(String? value) {
    setState(() {
      query = query.copyWith(pageNum: 1, paymentMethod: value);
    });
    _load();
  }

  void _setOrderChannel(String? value) {
    setState(() {
      query = query.copyWith(pageNum: 1, orderChannel: value);
    });
    _load();
  }

  void _setDineScene(String? value) {
    setState(() {
      query = query.copyWith(pageNum: 1, dineInOrTakeOut: value);
    });
    _load();
  }

  void _setIgnoreTimeRange(bool value) {
    setState(() {
      query = query.copyWith(pageNum: 1, ignoreTimeRange: value);
    });
    _load();
  }

  void _setStatus(String? status) {
    query = query.copyWith(pageNum: 1, status: status);
    _load();
  }

  void _turnPage(int delta) {
    final next = query.pageNum + delta;
    if (next < 1) return;
    query = query.copyWith(pageNum: next);
    _load();
  }

  Future<void> _openDetail(AdminOrder order) async {
    setState(() => busyOrderId = order.id);
    AdminOrder detail;
    try {
      detail = await widget.repository.loadOrderDetails(order);
    } catch (e) {
      if (!mounted) return;
      setState(() => busyOrderId = null);
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(SnackBar(content: Text('订单详情加载失败：$e')));
      return;
    }
    if (!mounted) return;
    setState(() => busyOrderId = null);
    final changed = await showGeneralDialog<bool>(
      context: context,
      barrierDismissible: true,
      barrierLabel: '关闭订单详情',
      barrierColor: Colors.black.withValues(alpha: .28),
      transitionDuration: const Duration(milliseconds: 180),
      pageBuilder: (context, _, _) {
        return Align(
          alignment: Alignment.centerRight,
          child: _OrderDetailDrawer(
            initialOrder: detail,
            repository: widget.repository,
            appState: widget.appState,
            approvalRepository: widget.approvalRepository,
          ),
        );
      },
      transitionBuilder: (context, animation, _, child) {
        return SlideTransition(
          position: Tween<Offset>(
            begin: const Offset(1, 0),
            end: Offset.zero,
          ).animate(animation),
          child: child,
        );
      },
    );
    if (changed == true) _load();
  }

  @override
  Widget build(BuildContext context) {
    final data = page;
    final allOrders = data?.orders ?? const <AdminOrder>[];
    final displayedOrders = auditFilter == null
        ? allOrders
        : allOrders.where((o) {
            return switch (auditFilter) {
              'refund' => o.refundAmount > 0 || o.payStatus == 'refunded',
              'discount' => o.discountAmount > 0,
              'revision' => o.revision != null && o.revision! > 1,
              _ => true,
            };
          }).toList(growable: false);

    return RefreshIndicator(
      onRefresh: _load,
      child: ListView(
        physics: const AlwaysScrollableScrollPhysics(),
        children: [
          V21TimeRangeBar(
            value: _timeRange,
            todayLabel: '当天',
            presets: const [
              V21TimePreset.today,
              V21TimePreset.days7,
              V21TimePreset.days30,
            ],
            onChanged: _onTimeRangeChanged,
            onRefresh: _load,
            loading: loading,
          ),
          const SizedBox(height: 12),
          _Header(
            todayCount: data?.todayCount ?? 0,
            total: data?.total ?? 0,
            pageNum: query.pageNum,
            pageSize: query.pageSize,
            orders: displayedOrders,
            shopName: widget.appState.currentShop?.name ?? '未选择门店',
            loading: loading,
          ),
          const SizedBox(height: 12),
          _FilterBar(
            keywordController: keywordController,
            tableController: tableController,
            minAmountController: minAmountController,
            maxAmountController: maxAmountController,
            status: query.status,
            statusOptions: statusOptions,
            paymentMethod: query.paymentMethod,
            orderChannel: query.orderChannel,
            dineInOrTakeOut: query.dineInOrTakeOut,
            ignoreTimeRange: query.ignoreTimeRange,
            auditFilter: auditFilter,
            onSearch: _search,
            onReset: _resetFilters,
            onStatusChanged: _setStatus,
            onPaymentMethodChanged: _setPaymentMethod,
            onOrderChannelChanged: _setOrderChannel,
            onDineSceneChanged: _setDineScene,
            onIgnoreTimeRangeChanged: _setIgnoreTimeRange,
            onAuditChanged: _setAuditFilter,
            onRefresh: _load,
          ),
          const SizedBox(height: 12),
          if (error != null) _ErrorPanel(message: error!, onRetry: _load),
          if (error == null && data == null)
            const _LoadingPanel()
          else if (error == null && data != null && displayedOrders.isEmpty)
            const _EmptyPanel()
          else if (error == null && data != null) ...[
            _OrderTable(
              orders: displayedOrders,
              busyOrderId: busyOrderId,
              onDetail: _openDetail,
            ),
            const SizedBox(height: 12),
            _Pager(
              pageNum: query.pageNum,
              pageSize: query.pageSize,
              total: data.total,
              onPrevious: loading ? null : () => _turnPage(-1),
              onNext: loading ? null : () => _turnPage(1),
            ),
          ],
        ],
      ),
    );
  }
}

class _Header extends StatelessWidget {
  const _Header({
    required this.todayCount,
    required this.total,
    required this.pageNum,
    required this.pageSize,
    required this.orders,
    required this.shopName,
    required this.loading,
  });

  final int todayCount;
  final int total;
  final int pageNum;
  final int pageSize;
  final List<AdminOrder> orders;
  final String shopName;
  final bool loading;

  @override
  Widget build(BuildContext context) {
    final totalPages = total <= 0 ? 1 : ((total + pageSize - 1) ~/ pageSize);
    double pageNet = 0;
    int refundCnt = 0;
    int discountCnt = 0;
    int revCnt = 0;
    for (final o in orders) {
      pageNet += o.totalAmount;
      if (o.refundAmount > 0 || o.payStatus == 'refunded') refundCnt++;
      if (o.discountAmount > 0) discountCnt++;
      if (o.revision != null && o.revision! > 1) revCnt++;
    }
    final auditAttention = refundCnt + discountCnt + revCnt;

    return LayoutBuilder(
      builder: (context, constraints) {
        final cols = constraints.maxWidth >= 980 ? 4 : 2;
        final spacing = 12.0;
        final itemWidth =
            (constraints.maxWidth - spacing * (cols - 1)) / cols;
        return Wrap(
          spacing: spacing,
          runSpacing: spacing,
          children: [
            SizedBox(
              width: itemWidth,
              child: _SaasKpiCard(
                label: '今日订单总数',
                tag: loading ? '同步中' : '实时',
                tagTone: V21Tone.info,
                value: '$todayCount 单',
                sub: '$shopName · 当前营业日',
              ),
            ),
            SizedBox(
              width: itemWidth,
              child: _SaasKpiCard(
                label: '当前筛选命中',
                tag: '第 $pageNum / $totalPages 页',
                tagTone: V21Tone.neutral,
                value: '$total 笔',
                sub: '支持 8 维度联合检索与精确单号跨日查',
              ),
            ),
            SizedBox(
              width: itemWidth,
              child: _SaasKpiCard(
                label: '当前页实收汇总',
                tag: '已扣折让/退款',
                tagTone: V21Tone.ok,
                value: money(pageNet),
                valueColor: context.v21Success,
                sub: '当前页共 ${orders.length} 笔订单实收净额',
              ),
            ),
            SizedBox(
              width: itemWidth,
              child: _SaasKpiCard(
                label: '财务审计关注',
                tag: auditAttention > 0 ? '需核查' : '正常',
                tagTone: auditAttention > 0 ? V21Tone.warn : V21Tone.ok,
                value: '$auditAttention 项',
                valueColor:
                    auditAttention > 0 ? context.v21Warn : context.v21Ink,
                sub: '退款 $refundCnt · 折让 $discountCnt · 反结账 $revCnt',
              ),
            ),
          ],
        );
      },
    );
  }
}

class _SaasKpiCard extends StatelessWidget {
  const _SaasKpiCard({
    required this.label,
    required this.tag,
    required this.tagTone,
    required this.value,
    required this.sub,
    this.valueColor,
  });

  final String label;
  final String tag;
  final V21Tone tagTone;
  final String value;
  final String sub;
  final Color? valueColor;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: context.v21Border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: Text(
                  label,
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: FontWeight.w500,
                    color: context.v21Ink3,
                  ),
                  overflow: TextOverflow.ellipsis,
                ),
              ),
              V21Badge(tag, tone: tagTone),
            ],
          ),
          const SizedBox(height: 8),
          Text(
            value,
            style: TextStyle(
              fontSize: 22,
              fontWeight: FontWeight.w800,
              letterSpacing: -0.4,
              color: valueColor ?? context.v21Ink,
            ),
          ),
          const SizedBox(height: 4),
          Text(
            sub,
            style: TextStyle(fontSize: 11.5, color: context.v21Ink3),
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
          ),
        ],
      ),
    );
  }
}

class _FilterBar extends StatelessWidget {
  const _FilterBar({
    required this.keywordController,
    required this.tableController,
    required this.minAmountController,
    required this.maxAmountController,
    required this.status,
    required this.statusOptions,
    required this.paymentMethod,
    required this.orderChannel,
    required this.dineInOrTakeOut,
    required this.ignoreTimeRange,
    required this.auditFilter,
    required this.onSearch,
    required this.onReset,
    required this.onStatusChanged,
    required this.onPaymentMethodChanged,
    required this.onOrderChannelChanged,
    required this.onDineSceneChanged,
    required this.onIgnoreTimeRangeChanged,
    required this.onAuditChanged,
    required this.onRefresh,
  });

  final TextEditingController keywordController;
  final TextEditingController tableController;
  final TextEditingController minAmountController;
  final TextEditingController maxAmountController;
  final String? status;
  final List<_StatusFilter> statusOptions;
  final String? paymentMethod;
  final String? orderChannel;
  final String? dineInOrTakeOut;
  final bool ignoreTimeRange;
  final String? auditFilter;
  final VoidCallback onSearch;
  final VoidCallback onReset;
  final ValueChanged<String?> onStatusChanged;
  final ValueChanged<String?> onPaymentMethodChanged;
  final ValueChanged<String?> onOrderChannelChanged;
  final ValueChanged<String?> onDineSceneChanged;
  final ValueChanged<bool> onIgnoreTimeRangeChanged;
  final ValueChanged<String?> onAuditChanged;
  final VoidCallback onRefresh;

  @override
  Widget build(BuildContext context) {
    return Container(
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: context.v21Border),
      ),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Wrap(
              spacing: 10,
              runSpacing: 10,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                SizedBox(
                  width: 320,
                  child: TextField(
                    controller: keywordController,
                    textInputAction: TextInputAction.search,
                    onSubmitted: (_) => onSearch(),
                    decoration: const InputDecoration(
                      labelText: '订单号 / 微信流水 / 桌台 / 手机号 / 备注',
                      hintText: '输入 ORD 单号自动跨日检索',
                      prefixIcon: Icon(Icons.search),
                      isDense: true,
                    ),
                  ),
                ),
                for (final option in statusOptions)
                  ChoiceChip(
                    label: Text(option.label),
                    selected: status == option.value,
                    onSelected: (_) => onStatusChanged(option.value),
                  ),
                FilterChip(
                  avatar: const Icon(Icons.all_inclusive_rounded, size: 16),
                  label: const Text('跨日查全历史'),
                  selected: ignoreTimeRange,
                  onSelected: onIgnoreTimeRangeChanged,
                ),
                FilledButton.icon(
                  onPressed: onSearch,
                  icon: const Icon(Icons.manage_search),
                  label: const Text('查询'),
                ),
                OutlinedButton.icon(
                  onPressed: onReset,
                  icon: const Icon(Icons.restart_alt_rounded, size: 18),
                  label: const Text('重置'),
                ),
                OutlinedButton.icon(
                  onPressed: onRefresh,
                  icon: const Icon(Icons.refresh),
                  label: const Text('刷新'),
                ),
              ],
            ),
            const SizedBox(height: 10),
            const Divider(height: 1),
            const SizedBox(height: 10),
            Wrap(
              spacing: 10,
              runSpacing: 10,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                SizedBox(
                  width: 148,
                  child: DropdownButtonFormField<String?>(
                    initialValue: paymentMethod,
                    isExpanded: true,
                    decoration: const InputDecoration(
                      labelText: '支付方式',
                      isDense: true,
                      contentPadding: EdgeInsets.symmetric(horizontal: 10, vertical: 10),
                    ),
                    items: const [
                      DropdownMenuItem(value: null, child: Text('全部支付')),
                      DropdownMenuItem(value: 'wechat', child: Text('微信支付')),
                      DropdownMenuItem(value: 'alipay', child: Text('支付宝')),
                      DropdownMenuItem(value: 'balance', child: Text('会员余额')),
                      DropdownMenuItem(value: 'cash', child: Text('现金')),
                      DropdownMenuItem(value: 'gift', child: Text('赠送金')),
                      DropdownMenuItem(value: 'mixed', child: Text('组合支付')),
                    ],
                    onChanged: onPaymentMethodChanged,
                  ),
                ),
                SizedBox(
                  width: 140,
                  child: DropdownButtonFormField<String?>(
                    initialValue: orderChannel,
                    isExpanded: true,
                    decoration: const InputDecoration(
                      labelText: '下单渠道',
                      isDense: true,
                      contentPadding: EdgeInsets.symmetric(horizontal: 10, vertical: 10),
                    ),
                    items: const [
                      DropdownMenuItem(value: null, child: Text('全部渠道')),
                      DropdownMenuItem(value: 'mini_program', child: Text('小程序')),
                      DropdownMenuItem(value: 'cashier', child: Text('收银台')),
                      DropdownMenuItem(value: 'takeout', child: Text('外卖')),
                      DropdownMenuItem(value: 'ai', child: Text('AI 点餐')),
                    ],
                    onChanged: onOrderChannelChanged,
                  ),
                ),
                SizedBox(
                  width: 130,
                  child: DropdownButtonFormField<String?>(
                    initialValue: dineInOrTakeOut,
                    isExpanded: true,
                    decoration: const InputDecoration(
                      labelText: '用餐场景',
                      isDense: true,
                      contentPadding: EdgeInsets.symmetric(horizontal: 10, vertical: 10),
                    ),
                    items: const [
                      DropdownMenuItem(value: null, child: Text('全部场景')),
                      DropdownMenuItem(value: '堂食', child: Text('堂食')),
                      DropdownMenuItem(value: '打包', child: Text('打包')),
                      DropdownMenuItem(value: '外卖', child: Text('外卖')),
                    ],
                    onChanged: onDineSceneChanged,
                  ),
                ),
                SizedBox(
                  width: 112,
                  child: TextField(
                    controller: tableController,
                    textInputAction: TextInputAction.search,
                    onSubmitted: (_) => onSearch(),
                    decoration: const InputDecoration(
                      labelText: '桌号',
                      hintText: '如 A05',
                      isDense: true,
                      contentPadding: EdgeInsets.symmetric(horizontal: 10, vertical: 10),
                    ),
                  ),
                ),
                Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    SizedBox(
                      width: 96,
                      child: TextField(
                        controller: minAmountController,
                        keyboardType: const TextInputType.numberWithOptions(decimal: true),
                        textInputAction: TextInputAction.search,
                        onSubmitted: (_) => onSearch(),
                        decoration: const InputDecoration(
                          labelText: '最低 ¥',
                          isDense: true,
                          contentPadding: EdgeInsets.symmetric(horizontal: 10, vertical: 10),
                        ),
                      ),
                    ),
                    const Padding(
                      padding: EdgeInsets.symmetric(horizontal: 6),
                      child: Text('~'),
                    ),
                    SizedBox(
                      width: 96,
                      child: TextField(
                        controller: maxAmountController,
                        keyboardType: const TextInputType.numberWithOptions(decimal: true),
                        textInputAction: TextInputAction.search,
                        onSubmitted: (_) => onSearch(),
                        decoration: const InputDecoration(
                          labelText: '最高 ¥',
                          isDense: true,
                          contentPadding: EdgeInsets.symmetric(horizontal: 10, vertical: 10),
                        ),
                      ),
                    ),
                  ],
                ),
              ],
            ),
            const SizedBox(height: 10),
            const Divider(height: 1),
            const SizedBox(height: 10),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                const Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Icon(Icons.shield_outlined, size: 16, color: Color(0xff7c2d12)),
                    SizedBox(width: 4),
                    Text(
                      '财务审计过滤：',
                      style: TextStyle(
                        fontSize: 13,
                        fontWeight: FontWeight.w700,
                        color: Color(0xff7c2d12),
                      ),
                    ),
                  ],
                ),
                ChoiceChip(
                  label: const Text('全部'),
                  selected: auditFilter == null,
                  onSelected: (_) => onAuditChanged(null),
                ),
                ChoiceChip(
                  avatar: const Icon(Icons.assignment_return_outlined, size: 16, color: Color(0xffdc2626)),
                  label: const Text('退款核查'),
                  selected: auditFilter == 'refund',
                  onSelected: (_) => onAuditChanged('refund'),
                ),
                ChoiceChip(
                  avatar: const Icon(Icons.discount_outlined, size: 16, color: Color(0xffd97706)),
                  label: const Text('折让/改价'),
                  selected: auditFilter == 'discount',
                  onSelected: (_) => onAuditChanged('discount'),
                ),
                ChoiceChip(
                  avatar: const Icon(Icons.history_toggle_off, size: 16, color: Color(0xff7c3aed)),
                  label: const Text('反结账/重算'),
                  selected: auditFilter == 'revision',
                  onSelected: (_) => onAuditChanged('revision'),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _OrderTable extends StatelessWidget {
  const _OrderTable({
    required this.orders,
    required this.busyOrderId,
    required this.onDetail,
  });

  final List<AdminOrder> orders;
  final int? busyOrderId;
  final ValueChanged<AdminOrder> onDetail;

  static const double _minTableWidth = 1020;

  @override
  Widget build(BuildContext context) {
    return Container(
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: context.v21Border),
      ),
      clipBehavior: Clip.antiAlias,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
            decoration: BoxDecoration(
              border: Border(bottom: BorderSide(color: context.v21Border)),
            ),
            child: Row(
              children: [
                Text(
                  '全渠道订单流水',
                  style: TextStyle(
                    fontSize: 14,
                    fontWeight: FontWeight.w700,
                    color: context.v21Ink,
                  ),
                ),
                const SizedBox(width: 10),
                Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 8,
                    vertical: 2,
                  ),
                  decoration: BoxDecoration(
                    color: context.v21Subtle,
                    borderRadius: BorderRadius.circular(999),
                    border: Border.all(color: context.v21Border),
                  ),
                  child: Text(
                    '本页 ${orders.length} 笔',
                    style: TextStyle(
                      fontSize: 11,
                      fontWeight: FontWeight.w600,
                      color: context.v21Ink2,
                    ),
                  ),
                ),
                const Spacer(),
                Flexible(
                  child: Text(
                    '点击任意行或右侧「详情」滑出审计抽屉（菜品明细 · 退款 · 重打小票）',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(fontSize: 12, color: context.v21Ink3),
                  ),
                ),
              ],
            ),
          ),
          LayoutBuilder(
            builder: (context, constraints) {
              final needsScroll = constraints.maxWidth < _minTableWidth;
              final tableWidth = math.max(constraints.maxWidth, _minTableWidth);
              final tableContent = SizedBox(
                width: tableWidth,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    _buildHeaderRow(context),
                    for (var i = 0; i < orders.length; i++)
                      _buildDataRow(
                        context,
                        orders[i],
                        isLast: i == orders.length - 1,
                      ),
                  ],
                ),
              );
              if (needsScroll) {
                return SingleChildScrollView(
                  scrollDirection: Axis.horizontal,
                  child: tableContent,
                );
              }
              return tableContent;
            },
          ),
        ],
      ),
    );
  }

  Widget _buildHeaderRow(BuildContext context) {
    final style = TextStyle(
      fontSize: 12,
      fontWeight: FontWeight.w600,
      color: context.v21Ink3,
      letterSpacing: 0.2,
    );
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
      decoration: BoxDecoration(
        color: context.v21Canvas,
        border: Border(bottom: BorderSide(color: context.v21Border)),
      ),
      child: Row(
        children: [
          Expanded(flex: 26, child: Text('订单号 / 财务标记', style: style)),
          Expanded(
            flex: 10,
            child: Center(child: Text('就餐类型', style: style)),
          ),
          Expanded(
            flex: 10,
            child: Center(child: Text('取餐码', style: style)),
          ),
          Expanded(
            flex: 9,
            child: Center(child: Text('桌台', style: style)),
          ),
          Expanded(
            flex: 13,
            child: Align(
              alignment: Alignment.centerRight,
              child: Text('实收金额', style: style),
            ),
          ),
          Expanded(
            flex: 10,
            child: Center(child: Text('接单状态', style: style)),
          ),
          Expanded(
            flex: 10,
            child: Center(child: Text('厨显状态', style: style)),
          ),
          Expanded(
            flex: 15,
            child: Padding(
              padding: const EdgeInsets.only(left: 10),
              child: Text('下单时间', style: style),
            ),
          ),
          SizedBox(
            width: 82,
            child: Align(
              alignment: Alignment.centerRight,
              child: Text('操作', style: style),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildDataRow(
    BuildContext context,
    AdminOrder order, {
    required bool isLast,
  }) {
    final isDark = context.isDarkV21;
    final hasAuditTags = order.refundAmount > 0 ||
        order.payStatus == 'refunded' ||
        order.discountAmount > 0 ||
        (order.revision != null && order.revision! > 1);

    return Material(
      color: Colors.transparent,
      child: InkWell(
        onTap: () => onDetail(order),
        hoverColor: isDark
            ? Colors.white.withValues(alpha: 0.04)
            : const Color(0xFFF8FAFC),
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 11),
          decoration: BoxDecoration(
            border: isLast
                ? null
                : Border(
                    bottom: BorderSide(
                      color: context.v21Border.withValues(alpha: 0.75),
                    ),
                  ),
          ),
          child: Row(
            children: [
              // 1. 订单号 / 财务标记
              Expanded(
                flex: 26,
                child: Padding(
                  padding: const EdgeInsets.only(right: 10),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(
                        dash(order.orderNo),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          fontFamily: 'monospace',
                          fontSize: 13,
                          fontWeight: FontWeight.w700,
                          color: context.v21Ink,
                          fontFeatures: const [FontFeature.tabularFigures()],
                        ),
                      ),
                      const SizedBox(height: 3),
                      Wrap(
                        spacing: 5,
                        runSpacing: 3,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          Text(
                            _payStatusLabel(order.payStatus),
                            style: TextStyle(
                              fontSize: 11,
                              fontWeight: FontWeight.w500,
                              color: order.payStatus == 'success'
                                  ? context.v21Success
                                  : context.v21Ink3,
                            ),
                          ),
                          if (hasAuditTags) ...[
                            if (order.refundAmount > 0 ||
                                order.payStatus == 'refunded')
                              _AuditMiniTag(
                                label: order.refundAmount > 0
                                    ? '退 ${money(order.refundAmount)}'
                                    : '已退款',
                                color: const Color(0xffdc2626),
                                bgColor: isDark
                                    ? const Color(0x33dc2626)
                                    : const Color(0xfffef2f2),
                              ),
                            if (order.discountAmount > 0)
                              _AuditMiniTag(
                                label: '折 ${money(order.discountAmount)}',
                                color: const Color(0xffd97706),
                                bgColor: isDark
                                    ? const Color(0x33d97706)
                                    : const Color(0xfffffbeb),
                              ),
                            if (order.revision != null && order.revision! > 1)
                              _AuditMiniTag(
                                label: '反结账 v${order.revision}',
                                color: const Color(0xff7c3aed),
                                bgColor: isDark
                                    ? const Color(0x337c3aed)
                                    : const Color(0xfff5f3ff),
                              ),
                          ],
                        ],
                      ),
                    ],
                  ),
                ),
              ),
              // 2. 就餐类型
              Expanded(
                flex: 10,
                child: Center(child: _OrderTypeBadge(order: order)),
              ),
              // 3. 取餐码
              Expanded(
                flex: 10,
                child: Center(child: _PickupCodeBadge(order: order)),
              ),
              // 4. 桌台
              Expanded(
                flex: 9,
                child: Center(
                  child: Text(
                    dash(order.tableNumber),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      fontSize: 13,
                      fontWeight: FontWeight.w600,
                      color: context.v21Ink2,
                    ),
                  ),
                ),
              ),
              // 5. 实收金额
              Expanded(
                flex: 13,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.end,
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(
                      money(order.totalAmount),
                      maxLines: 1,
                      style: TextStyle(
                        fontSize: 13.5,
                        fontWeight: FontWeight.w700,
                        color: context.v21Ink,
                        fontFeatures: const [FontFeature.tabularFigures()],
                      ),
                    ),
                    if (order.discountAmount > 0 || order.refundAmount > 0)
                      Text(
                        '原价 ${money(order.goodsAmount)}',
                        style: TextStyle(
                          fontSize: 10.5,
                          color: context.v21Ink3,
                          fontFeatures: const [FontFeature.tabularFigures()],
                        ),
                      )
                    else if (order.checkoutChangeAmount > 0)
                      Text(
                        '找零 ${money(order.checkoutChangeAmount)}',
                        style: TextStyle(
                          fontSize: 10.5,
                          color: context.v21Ink3,
                          fontFeatures: const [FontFeature.tabularFigures()],
                        ),
                      ),
                  ],
                ),
              ),
              // 6. 接单状态
              Expanded(
                flex: 10,
                child: Center(
                  child: _StatusBadge(
                    text: _receivingLabel(order.receivingStatus),
                    raw: order.receivingStatus,
                  ),
                ),
              ),
              // 7. 厨显状态
              Expanded(
                flex: 10,
                child: Center(
                  child: _StatusBadge(
                    text: _kdsLabel(order.kdsOrderStatus),
                    raw: order.kdsOrderStatus,
                  ),
                ),
              ),
              // 8. 下单时间
              Expanded(
                flex: 15,
                child: Padding(
                  padding: const EdgeInsets.only(left: 10),
                  child: Text(
                    dash(order.createdAt),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      fontSize: 12.5,
                      color: context.v21Ink2,
                      fontFeatures: const [FontFeature.tabularFigures()],
                    ),
                  ),
                ),
              ),
              // 9. 操作
              SizedBox(
                width: 82,
                child: Align(
                  alignment: Alignment.centerRight,
                  child: busyOrderId == order.id
                      ? const SizedBox(
                          width: 20,
                          height: 20,
                          child: CircularProgressIndicator(strokeWidth: 2),
                        )
                      : OutlinedButton(
                          style: OutlinedButton.styleFrom(
                            padding: const EdgeInsets.symmetric(
                              horizontal: 12,
                              vertical: 6,
                            ),
                            minimumSize: Size.zero,
                            tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                            side: BorderSide(color: context.v21Border),
                            shape: RoundedRectangleBorder(
                              borderRadius: BorderRadius.circular(7),
                            ),
                          ),
                          onPressed: () => onDetail(order),
                          child: Text(
                            '详情',
                            style: TextStyle(
                              fontSize: 12,
                              fontWeight: FontWeight.w600,
                              color: context.v21Ink,
                            ),
                          ),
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

class _OrderDetailDrawer extends StatefulWidget {
  const _OrderDetailDrawer({
    required this.initialOrder,
    required this.repository,
    required this.appState,
    required this.approvalRepository,
  });

  final AdminOrder initialOrder;
  final OrderRepository repository;
  final AppState appState;
  final AccessApprovalRepository approvalRepository;

  @override
  State<_OrderDetailDrawer> createState() => _OrderDetailDrawerState();
}

class _OrderDetailDrawerState extends State<_OrderDetailDrawer> {
  late AdminOrder order = widget.initialOrder;
  bool loading = false;
  bool changed = false;

  bool get canOperate => widget.appState.hasPermission('order:operate');
  bool get canKds => widget.appState.hasPermission('kds:config');
  bool get canDelete => widget.appState.hasPermission('order:delete');
  bool get canRefund => widget.appState.hasPermission('order:operate');
  int get shopId => widget.appState.currentShopId ?? 0;

  Future<void> _reload() async {
    setState(() => loading = true);
    try {
      final next = await widget.repository.loadOrderDetails(order);
      if (mounted) setState(() => order = next);
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  Future<void> _run(String success, Future<void> Function() action) async {
    setState(() => loading = true);
    try {
      await action();
      changed = true;
      if (!mounted) return;
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(SnackBar(content: Text(success)));
      await _reload();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(SnackBar(content: Text('操作失败：$e')));
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  Future<void> _printReceipt() async {
    await _run('打印小票请求已发送', () async {
      await widget.repository.printReceipt(order);
    });
  }

  Future<void> _previewReceipt() async {
    await showCashierReceiptPreviewDialog(
      context: context,
      orderId: order.id > 0 ? order.id : null,
      orderNo: order.orderNo,
      initialScenario: ReceiptTemplateScenario.standardReceipt,
      onFetchPreview: (scenario, paperSize, customContent) async {
        return await widget.repository.fetchPrintPreview(
          scenario: scenario.code,
          orderId: order.id > 0 ? order.id : null,
          orderNo: order.orderNo,
          paperSize: paperSize,
        );
      },
      onExecutePrint: () async {
        await _printReceipt();
      },
    );
  }

  Future<void> _reprintKitchen() async {
    await _run('厨房小票补打请求已发送', () async {
      await widget.repository.reprintKitchenTicket(order);
    });
  }

  Future<void> _repushKds() async {
    await _run('KDS 重推已提交', () async {
      await widget.repository.repushKdsTicket(order);
    });
  }

  Future<void> _refundLine(OrderLine line) async {
    final yes = await _confirm('退菜', '确定将「${line.name}」标记为已退菜并回退库存吗？');
    if (yes != true) return;
    await _run('退菜已提交', () => widget.repository.refundLine(line));
  }

  Future<void> _changeQuantity(OrderLine line) async {
    final controller = TextEditingController(text: '${line.quantity}');
    final value = await showDialog<int>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text('修改数量：${line.name}'),
        content: TextField(
          controller: controller,
          keyboardType: TextInputType.number,
          decoration: const InputDecoration(labelText: '新数量'),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () =>
                Navigator.pop(context, int.tryParse(controller.text.trim())),
            child: const Text('保存'),
          ),
        ],
      ),
    );
    controller.dispose();
    if (value == null || value < 1 || value == line.quantity) return;
    await _run(
      '菜品数量已更新',
      () => widget.repository.updateLineQuantity(line, value),
    );
  }

  Future<void> _wechatRefund() async {
    final amount = order.paidAmount <= 0 ? order.totalAmount : order.paidAmount;
    final amountController = TextEditingController(
      text: amount.toStringAsFixed(2),
    );
    final reasonController = TextEditingController(text: '后台手动退款');
    final payload = await showDialog<({double amount, String reason})>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('微信退款'),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            TextField(
              controller: amountController,
              keyboardType: const TextInputType.numberWithOptions(
                decimal: true,
              ),
              decoration: const InputDecoration(labelText: '退款金额'),
            ),
            const SizedBox(height: 12),
            TextField(
              controller: reasonController,
              decoration: const InputDecoration(labelText: '退款原因'),
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () {
              final parsed = double.tryParse(amountController.text.trim());
              if (parsed == null || parsed <= 0) return;
              Navigator.pop(context, (
                amount: parsed,
                reason: reasonController.text,
              ));
            },
            child: const Text('提交退款'),
          ),
        ],
      ),
    );
    amountController.dispose();
    reasonController.dispose();
    if (payload == null) return;
    await _run(
      '退款请求已提交',
      () => widget.repository.refundWechat(
        order,
        amount: payload.amount,
        reason: payload.reason,
      ),
    );
  }

  Future<void> _showTakeout() async {
    try {
      final data = await widget.repository.loadTakeoutDelivery(order);
      if (!mounted) return;
      await showDialog<void>(
        context: context,
        builder: (context) => AlertDialog(
          title: const Text('外卖配送详情'),
          content: SizedBox(
            width: 620,
            child: SingleChildScrollView(
              child: SelectableText(
                const JsonEncoder.withIndent('  ').convert(data),
              ),
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('关闭'),
            ),
          ],
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(SnackBar(content: Text('配送详情加载失败：$e')));
    }
  }

  Future<void> _deleteOrder() async {
    final yes = await _confirm('删除订单', '删除后不可恢复。确定删除订单 ${order.orderNo} 吗？');
    if (yes != true) return;
    // 统一审批授权：删除订单仅允许超级管理员，首次执行返回"缺少现场授权"，
    // 自动唤起店长授权弹窗，获取一次性审批令牌后携带 approvalToken 重试。
    final executed = await runSensitiveWithApproval(
      context: context,
      repository: widget.approvalRepository,
      request: CashierApprovalRequest(
        title: '删除订单审批',
        permission: 'order:delete',
        permissionLabel: '删除订单',
        bizType: 'ORDER',
        bizId: order.orderNo,
        amount: order.totalAmount,
        reason: '删除订单记录（删除后不可恢复）',
        requiredRoles: '仅超级管理员可授权删除订单',
      ),
      execute: (approvalToken) => widget.repository.deleteOrder(
        order,
        approvalToken: approvalToken,
      ),
    );
    if (!executed || !mounted) return;
    ScaffoldMessenger.of(
      context,
    ).showSnackBar(const SnackBar(content: Text('订单已删除')));
    await _reload();
    if (mounted) Navigator.pop(context, true);
  }

  Future<void> _showPhoneHistory() async {
    final phone = order.user?.phone ?? '';
    if (phone.isEmpty || shopId <= 0) return;
    try {
      final page = await widget.repository.loadPhoneHistory(
        phone,
        shopId: shopId,
      );
      if (!mounted) return;
      await showDialog<void>(
        context: context,
        builder: (context) => AlertDialog(
          title: Text('$phone 的历史订单'),
          content: SizedBox(
            width: 720,
            child: page.orders.isEmpty
                ? const Padding(
                    padding: EdgeInsets.symmetric(vertical: 24),
                    child: Center(child: Text('暂无历史订单')),
                  )
                : SingleChildScrollView(
                    child: DataTable(
                      columns: const [
                        DataColumn(label: Text('订单号')),
                        DataColumn(label: Text('金额')),
                        DataColumn(label: Text('状态')),
                        DataColumn(label: Text('时间')),
                      ],
                      rows: [
                        for (final item in page.orders)
                          DataRow(
                            cells: [
                              DataCell(Text(item.orderNo)),
                              DataCell(Text(money(item.totalAmount))),
                              DataCell(Text(_payStatusLabel(item.payStatus))),
                              DataCell(Text(item.createdAt)),
                            ],
                          ),
                      ],
                    ),
                  ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('关闭'),
            ),
          ],
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(SnackBar(content: Text('历史订单加载失败：$e')));
    }
  }

  Future<bool?> _confirm(String title, String message) {
    return showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(title),
        content: Text(message),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('确定'),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final user = order.user;
    final userPhone = user?.phone ?? '';
    return Material(
      color: Colors.white,
      elevation: 18,
      child: SizedBox(
        width: 820,
        height: double.infinity,
        child: SafeArea(
          child: Stack(
            children: [
              ListView(
                padding: const EdgeInsets.fromLTRB(22, 16, 22, 22),
                children: [
                  Row(
                    children: [
                      Expanded(
                        child: Text(
                          '订单详情 ${order.orderNo}',
                          style: Theme.of(context).textTheme.titleLarge,
                        ),
                      ),
                      IconButton(
                        onPressed: () => Navigator.pop(context, changed),
                        icon: const Icon(Icons.close),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  _SectionCard(
                    title: '费用明细',
                    child: Wrap(
                      spacing: 10,
                      runSpacing: 10,
                      children: [
                        _MoneyTile(label: '实付金额', value: order.paidAmount),
                        _MoneyTile(label: '商品金额', value: order.goodsAmount),
                        _MoneyTile(label: '优惠金额', value: order.discountAmount),
                        _MoneyTile(label: '配送费', value: order.deliveryFee),
                        _MoneyTile(label: '服务费', value: order.serviceFee),
                        _MoneyTile(label: '已退金额', value: order.refundAmount),
                      ],
                    ),
                  ),
                  _SectionCard(
                    title: '财务与操作审计',
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Container(
                          width: double.infinity,
                          padding: const EdgeInsets.symmetric(
                            horizontal: 14,
                            vertical: 10,
                          ),
                          decoration: BoxDecoration(
                            color: (order.refundAmount > 0 ||
                                    (order.revision != null &&
                                        order.revision! > 1))
                                ? const Color(0xfffff1f2)
                                : const Color(0xfff0fdf4),
                            borderRadius: BorderRadius.circular(8),
                            border: Border.all(
                              color: (order.refundAmount > 0 ||
                                      (order.revision != null &&
                                          order.revision! > 1))
                                  ? const Color(0xfffecdd3)
                                  : const Color(0xffbbf7d0),
                            ),
                          ),
                          child: Row(
                            children: [
                              Icon(
                                (order.refundAmount > 0 ||
                                        (order.revision != null &&
                                            order.revision! > 1))
                                    ? Icons.warning_amber_rounded
                                    : Icons.verified_outlined,
                                size: 20,
                                color: (order.refundAmount > 0 ||
                                        (order.revision != null &&
                                            order.revision! > 1))
                                    ? const Color(0xffe11d48)
                                    : const Color(0xff16a34a),
                              ),
                              const SizedBox(width: 8),
                              Expanded(
                                child: Text(
                                  (order.refundAmount > 0 ||
                                          (order.revision != null &&
                                              order.revision! > 1))
                                      ? '【重点审计关注】此单包含退款或反结账重算记录，请核验审批留痕与流水一致性。'
                                      : '【常规结算】此单结算状态正常，无退款或异常反结账记录。',
                                  style: TextStyle(
                                    fontSize: 13,
                                    fontWeight: FontWeight.w600,
                                    color: (order.refundAmount > 0 ||
                                            (order.revision != null &&
                                                order.revision! > 1))
                                        ? const Color(0xff9f1239)
                                        : const Color(0xff15803d),
                                  ),
                                ),
                              ),
                            ],
                          ),
                        ),
                        const SizedBox(height: 12),
                        _InfoGrid(
                          items: {
                            '修订版本': (order.revision != null &&
                                    order.revision! > 1)
                                ? 'Rev ${order.revision}（曾进行反结账重算）'
                                : 'Rev 1（原始结算单）',
                            '第三方交易号': order.transactionId.isNotEmpty
                                ? order.transactionId
                                : '无 / 线下未直连',
                            '原菜品总价': money(order.goodsAmount),
                            '手工折让/优惠': order.discountAmount > 0
                                ? '${money(order.discountAmount)}（存在改价）'
                                : '¥0.00',
                            '服务与配送费':
                                money(order.serviceFee + order.deliveryFee),
                            '累计退款金额': order.refundAmount > 0
                                ? '${money(order.refundAmount)}（已退款）'
                                : '¥0.00',
                            '最终实收': money(order.paidAmount),
                            '找零金额': money(order.checkoutChangeAmount),
                            '找零渠道': dash(order.checkoutChangeChannelLabel),
                            '安全与留痕': '高危操作强制店长二次扫码授权',
                          },
                        ),
                      ],
                    ),
                  ),
                  _SectionCard(
                    title: '订单详情',
                    child: _InfoGrid(
                      items: {
                        '订单号': order.orderNo,
                        '取餐码': '${order.id}',
                        '台号': dash(order.tableNumber),
                        '就餐类型': dash(order.orderType),
                        '下单次数': order.orderNumber <= 0
                            ? '-'
                            : '${order.orderNumber}',
                        '结账状态': _payStatusLabel(order.payStatus),
                        '接单状态': _receivingLabel(order.receivingStatus),
                        '下单时间': dash(order.createdAt),
                        '结账时间': dash(order.payTime),
                        '支付方式': dash(order.paymentMethod),
                        '备注': dash(order.remark),
                      },
                    ),
                  ),
                  _SectionCard(
                    title: '用户信息',
                    child: _InfoGrid(
                      items: {
                        '昵称': dash(user?.nickname),
                        '手机号': userPhone.isNotEmpty ? userPhone : '-',
                        '余额': money(user?.balance ?? 0),
                        '本金余额': money(user?.principalBalance ?? 0),
                        '赠送余额': money(user?.giftBalance ?? 0),
                        '积分': '${user?.points ?? 0}',
                        '累计消费': money(user?.consumeAmount ?? 0),
                        'openid': dash(order.openid),
                      },
                      actionLabel: userPhone.isNotEmpty ? '查历史订单' : null,
                      onAction: userPhone.isNotEmpty ? _showPhoneHistory : null,
                    ),
                  ),
                  _SectionCard(
                    title: '菜品明细',
                    child: _LineTable(
                      lines: order.lines,
                      canOperate: canOperate && order.isUnsettled,
                      onRefund: _refundLine,
                      onQuantity: _changeQuantity,
                    ),
                  ),
                  _SectionCard(
                    title: '其他操作',
                    child: Wrap(
                      spacing: 10,
                      runSpacing: 10,
                      children: [
                        FilledButton.icon(
                          onPressed: _printReceipt,
                          icon: const Icon(Icons.print_outlined),
                          label: const Text('打印小票'),
                        ),
                        OutlinedButton.icon(
                          onPressed: _previewReceipt,
                          icon: const Icon(Icons.preview_outlined),
                          label: const Text('预览小票'),
                        ),
                        OutlinedButton.icon(
                          onPressed: canOperate ? _reprintKitchen : null,
                          icon: const Icon(Icons.kitchen_outlined),
                          label: Text(
                            canOperate ? '补打厨房小票' : '补打厨房小票（需 order:operate）',
                          ),
                        ),
                        OutlinedButton.icon(
                          onPressed: canKds ? _repushKds : null,
                          icon: const Icon(Icons.monitor_outlined),
                          label: Text(
                            canKds ? '重推 KDS' : '重推 KDS（需 kds:config）',
                          ),
                        ),
                        OutlinedButton.icon(
                          onPressed: canRefund && order.canWechatRefund
                              ? _wechatRefund
                              : null,
                          icon: const Icon(Icons.currency_yen_outlined),
                          label: Text(
                            canRefund ? '微信退款' : '微信退款（需 order:operate）',
                          ),
                        ),
                        OutlinedButton.icon(
                          onPressed: order.isTakeout ? _showTakeout : null,
                          icon: const Icon(Icons.delivery_dining_outlined),
                          label: const Text('外卖配送'),
                        ),
                        FilledButton.icon(
                          style: FilledButton.styleFrom(
                            backgroundColor: const Color(0xffdc2626),
                          ),
                          onPressed: canDelete ? _deleteOrder : null,
                          icon: const Icon(Icons.delete_outline),
                          label: Text(
                            canDelete ? '删除订单' : '删除订单（需 order:delete）',
                          ),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
              if (loading)
                Positioned.fill(
                  child: ColoredBox(
                    color: Colors.white.withValues(alpha: .45),
                    child: const Center(child: CircularProgressIndicator()),
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }
}

class _LineTable extends StatelessWidget {
  const _LineTable({
    required this.lines,
    required this.canOperate,
    required this.onRefund,
    required this.onQuantity,
  });

  final List<OrderLine> lines;
  final bool canOperate;
  final ValueChanged<OrderLine> onRefund;
  final ValueChanged<OrderLine> onQuantity;

  @override
  Widget build(BuildContext context) {
    if (lines.isEmpty) return const Text('暂无菜品明细');
    return Column(
      children: [
        for (final line in lines) ...[
          DecoratedBox(
            decoration: BoxDecoration(
              color: const Color(0xFFFFFCF8),
              border: Border.all(color: const Color(0xFFF3E0D4)),
              borderRadius: BorderRadius.circular(14),
            ),
            child: Padding(
              padding: const EdgeInsets.all(12),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Container(
                    width: 52,
                    height: 52,
                    alignment: Alignment.center,
                    decoration: BoxDecoration(
                      color: const Color(0xFFFFEFE2),
                      borderRadius: BorderRadius.circular(12),
                    ),
                    child: Text(
                      line.orderRound <= 0 ? '-' : '第${line.orderRound}次',
                      textAlign: TextAlign.center,
                      style: const TextStyle(
                        color: Color(0xFF8A3E22),
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Expanded(
                              child: Text(
                                line.name,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: const TextStyle(
                                  fontSize: 15,
                                  fontWeight: FontWeight.w700,
                                ),
                              ),
                            ),
                            const SizedBox(width: 8),
                            _StatusPill(_lineStatusLabel(line.lineStatus)),
                          ],
                        ),
                        const SizedBox(height: 8),
                        Wrap(
                          spacing: 12,
                          runSpacing: 6,
                          children: [
                            _MetaText('规格', _formatSpec(line.specification)),
                            _MetaText('数量', '${line.quantity}${line.unit}'),
                            _MetaText('小计', money(line.totalPrice)),
                          ],
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(width: 12),
                  SizedBox(
                    width: 142,
                    child: Wrap(
                      alignment: WrapAlignment.end,
                      spacing: 6,
                      runSpacing: 6,
                      children: [
                        OutlinedButton(
                          onPressed: canOperate && line.refundable
                              ? () => onQuantity(line)
                              : null,
                          child: const Text('改数量'),
                        ),
                        FilledButton.tonal(
                          onPressed: canOperate && line.refundable
                              ? () => onRefund(line)
                              : null,
                          child: const Text('退菜'),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 10),
        ],
      ],
    );
  }
}

class _StatusPill extends StatelessWidget {
  const _StatusPill(this.label);

  final String label;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
      decoration: BoxDecoration(
        color: const Color(0xFFE8F8EE),
        borderRadius: BorderRadius.circular(999),
      ),
      child: Text(
        label,
        style: const TextStyle(
          color: Color(0xFF17803D),
          fontSize: 12,
          fontWeight: FontWeight.w700,
        ),
      ),
    );
  }
}

class _MetaText extends StatelessWidget {
  const _MetaText(this.label, this.value);

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    return Text.rich(
      TextSpan(
        text: '$label：',
        style: TextStyle(color: Colors.grey.shade600),
        children: [
          TextSpan(
            text: value,
            style: const TextStyle(
              color: Color(0xFF2F261F),
              fontWeight: FontWeight.w600,
            ),
          ),
        ],
      ),
    );
  }
}

class _SectionCard extends StatelessWidget {
  const _SectionCard({required this.title, required this.child});

  final String title;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    return Card(
      margin: const EdgeInsets.only(bottom: 14),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(title, style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 12),
            child,
          ],
        ),
      ),
    );
  }
}

class _MoneyTile extends StatelessWidget {
  const _MoneyTile({required this.label, required this.value});

  final String label;
  final double value;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: 118,
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: const Color(0xfffff7ed),
        borderRadius: BorderRadius.circular(10),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label, style: const TextStyle(color: Color(0xff9a3412))),
          const SizedBox(height: 6),
          Text(
            money(value),
            style: const TextStyle(fontWeight: FontWeight.w800),
          ),
        ],
      ),
    );
  }
}

class _InfoGrid extends StatelessWidget {
  const _InfoGrid({required this.items, this.actionLabel, this.onAction});

  final Map<String, String> items;
  final String? actionLabel;
  final VoidCallback? onAction;

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Wrap(
          spacing: 12,
          runSpacing: 10,
          children: [
            for (final item in items.entries)
              SizedBox(
                width: 230,
                child: RichText(
                  text: TextSpan(
                    style: DefaultTextStyle.of(context).style,
                    children: [
                      TextSpan(
                        text: '${item.key}：',
                        style: const TextStyle(color: Color(0xff64748b)),
                      ),
                      TextSpan(text: item.value),
                    ],
                  ),
                ),
              ),
          ],
        ),
        if (actionLabel != null && onAction != null) ...[
          const SizedBox(height: 10),
          OutlinedButton.icon(
            onPressed: onAction,
            icon: const Icon(Icons.history_outlined),
            label: Text(actionLabel!),
          ),
        ],
      ],
    );
  }
}

class _OrderTypeBadge extends StatelessWidget {
  const _OrderTypeBadge({required this.order});

  final AdminOrder order;

  @override
  Widget build(BuildContext context) {
    final type = dash(order.orderType);
    final isDark = context.isDarkV21;
    final Color fg;
    final Color bg;
    final Color border;
    if (type.contains('外卖')) {
      fg = isDark ? const Color(0xFFFBBF24) : const Color(0xFFB45309);
      bg = isDark ? const Color(0x26F59E0B) : const Color(0xFFFFFBEB);
      border = isDark ? const Color(0x55F59E0B) : const Color(0xFFFDE68A);
    } else if (type.contains('打包') || type.contains('自提')) {
      fg = isDark ? const Color(0xFF60A5FA) : const Color(0xFF1D4ED8);
      bg = isDark ? const Color(0x263B82F6) : const Color(0xFFEFF6FF);
      border = isDark ? const Color(0x553B82F6) : const Color(0xFFBFDBFE);
    } else {
      fg = isDark ? const Color(0xFFCBD5E1) : const Color(0xFF334155);
      bg = isDark ? const Color(0x2664748B) : const Color(0xFFF1F5F9);
      border = isDark ? const Color(0x4464748B) : const Color(0xFFE2E8F0);
    }
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 3),
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(6),
        border: Border.all(color: border),
      ),
      child: Text(
        type,
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
        style: TextStyle(
          color: fg,
          fontSize: 11.5,
          fontWeight: FontWeight.w600,
        ),
      ),
    );
  }
}

class _PickupCodeBadge extends StatelessWidget {
  const _PickupCodeBadge({required this.order});

  final AdminOrder order;

  @override
  Widget build(BuildContext context) {
    final highlighted = order.needsPickupCodeHighlight;
    final isDark = context.isDarkV21;
    final fg = highlighted
        ? (isDark ? const Color(0xFFFDA4AF) : const Color(0xFFBE123C))
        : context.v21Ink2;
    final bg = highlighted
        ? (isDark ? const Color(0x29F43F5E) : const Color(0xFFFFF1F2))
        : context.v21Subtle;
    final border = highlighted
        ? (isDark ? const Color(0x55F43F5E) : const Color(0xFFFECDD3))
        : context.v21Border;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(6),
        border: Border.all(color: border),
      ),
      child: Text(
        '#${order.id}',
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
        style: TextStyle(
          fontFamily: 'monospace',
          color: fg,
          fontSize: 12.5,
          fontWeight: FontWeight.w700,
          fontFeatures: const [FontFeature.tabularFigures()],
        ),
      ),
    );
  }
}

class _StatusBadge extends StatelessWidget {
  const _StatusBadge({required this.text, required this.raw});

  final String text;
  final String raw;

  @override
  Widget build(BuildContext context) {
    final color = _statusColor(raw);
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.11),
        borderRadius: BorderRadius.circular(999),
        border: Border.all(color: color.withValues(alpha: 0.24)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(
            width: 6,
            height: 6,
            decoration: BoxDecoration(
              color: color,
              shape: BoxShape.circle,
            ),
          ),
          const SizedBox(width: 5),
          Text(
            text,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(
              color: color,
              fontSize: 11.5,
              fontWeight: FontWeight.w600,
            ),
          ),
        ],
      ),
    );
  }

  Color _statusColor(String status) {
    if (status.contains('cancel') ||
        status.contains('refund') ||
        status == '90') {
      return const Color(0xff64748b);
    }
    if (status.contains('complete') ||
        status.contains('done') ||
        status == '40' ||
        status == 'off_order') {
      return const Color(0xff16a34a);
    }
    if (status.contains('cook') ||
        status.contains('accept') ||
        status == '20' ||
        status == 'rec_order') {
      return const Color(0xfff97316);
    }
    return const Color(0xffdc2626);
  }
}

class _Pager extends StatelessWidget {
  const _Pager({
    required this.pageNum,
    required this.pageSize,
    required this.total,
    required this.onPrevious,
    required this.onNext,
  });

  final int pageNum;
  final int pageSize;
  final int total;
  final VoidCallback? onPrevious;
  final VoidCallback? onNext;

  @override
  Widget build(BuildContext context) {
    final hasNext = total == 0 ? false : pageNum * pageSize < total;
    return Row(
      mainAxisAlignment: MainAxisAlignment.end,
      children: [
        Text('第 $pageNum 页 · 每页 $pageSize 条 · 共 $total 条'),
        const SizedBox(width: 12),
        OutlinedButton(
          onPressed: pageNum <= 1 ? null : onPrevious,
          child: const Text('上一页'),
        ),
        const SizedBox(width: 8),
        FilledButton(
          onPressed: hasNext ? onNext : null,
          child: const Text('下一页'),
        ),
      ],
    );
  }
}

class _ErrorPanel extends StatelessWidget {
  const _ErrorPanel({required this.message, required this.onRetry});

  final String message;
  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('订单加载失败', style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 8),
            Text(
              message,
              style: TextStyle(color: Theme.of(context).colorScheme.error),
            ),
            const SizedBox(height: 12),
            FilledButton(onPressed: onRetry, child: const Text('重试')),
          ],
        ),
      ),
    );
  }
}

class _LoadingPanel extends StatelessWidget {
  const _LoadingPanel();

  @override
  Widget build(BuildContext context) {
    return const Card(
      child: Padding(
        padding: EdgeInsets.all(32),
        child: Center(child: CircularProgressIndicator()),
      ),
    );
  }
}

class _EmptyPanel extends StatelessWidget {
  const _EmptyPanel();

  @override
  Widget build(BuildContext context) {
    return const Card(
      child: Padding(
        padding: EdgeInsets.all(32),
        child: Center(child: Text('没有匹配订单，换个状态或关键词再试。')),
      ),
    );
  }
}

class _StatusFilter {
  const _StatusFilter({required this.label, required this.value});

  final String label;
  final String? value;
}

String _receivingLabel(String status) {
  return switch (status) {
    'mis_order' => '待接单',
    'rec_order' => '已接单',
    'off_order' => '已完成',
    'cancelled' => '已取消',
    _ => dash(status),
  };
}

String _payStatusLabel(String status) {
  return switch (status) {
    'unsettled' => '未结账',
    'success' => '已结账',
    'refunded' => '已退款',
    'cancelled' => '已取消',
    _ => dash(status),
  };
}

String _kdsLabel(String status) {
  return switch (status) {
    '10' => '待下发',
    '20' => '制作中',
    '30' => '部分完成',
    '40' => '已完成',
    '90' => '已取消',
    'cooking' => '制作中',
    'completed' => '已完成',
    'cancelled' => '已取消',
    _ => dash(status),
  };
}

String _lineStatusLabel(String status) {
  return switch (status) {
    '' => '正常',
    'normal' => '正常',
    'refunded' => '已退菜',
    'void' => '已作废',
    _ => dash(status),
  };
}

String _formatSpec(String raw) {
  if (raw.trim().isEmpty) return '-';
  try {
    final decoded = jsonDecode(raw);
    if (decoded is Map) {
      return decoded.entries
          .map((entry) => '${entry.key}:${entry.value}')
          .join(' / ');
    }
  } catch (_) {}
  return raw;
}


class _AuditMiniTag extends StatelessWidget {
  const _AuditMiniTag({
    required this.label,
    required this.color,
    required this.bgColor,
  });

  final String label;
  final Color color;
  final Color bgColor;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
      decoration: BoxDecoration(
        color: bgColor,
        borderRadius: BorderRadius.circular(4),
        border: Border.all(color: color.withValues(alpha: 0.35)),
      ),
      child: Text(
        label,
        style: TextStyle(
          fontSize: 10,
          fontWeight: FontWeight.w700,
          color: color,
        ),
      ),
    );
  }
}
