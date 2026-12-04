import 'package:flutter/material.dart';

import '../data/table_repository.dart';
import '../domain/dining_table.dart';
import '../domain/reservation_order.dart';

Future<void> showReservationOrderDialog({
  required BuildContext context,
  required TableRepository repository,
  required bool canAccept,
  Future<void> Function()? onAccepted,
}) {
  return showDialog<void>(
    context: context,
    barrierDismissible: true,
    builder: (dialogContext) => ReservationOrderDialog(
      repository: repository,
      canAccept: canAccept,
      onAccepted: onAccepted,
    ),
  );
}

class ReservationOrderDialog extends StatefulWidget {
  const ReservationOrderDialog({
    super.key,
    required this.repository,
    required this.canAccept,
    this.onAccepted,
  });

  final TableRepository repository;
  final bool canAccept;
  final Future<void> Function()? onAccepted;

  @override
  State<ReservationOrderDialog> createState() => _ReservationOrderDialogState();
}

class _ReservationOrderDialogState extends State<ReservationOrderDialog> {
  String _statusFilter = 'pending';
  String _dayFilter = 'all';
  bool _loading = true;
  String? _error;
  ReservationOverview _overview = const ReservationOverview(
    orders: [],
    pendingCount: 0,
    acceptedCount: 0,
  );
  List<DiningTable> _freeTables = const [];
  final Map<int, String> _selectedTableByOrder = {};
  final Set<int> _submittingOrderIds = {};

  @override
  void initState() {
    super.initState();
    _loadData();
  }

  Future<void> _loadData() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final results = await Future.wait<Object?>([
        widget.repository.loadReservationOrders(
          status: _statusFilter,
          day: _dayFilter,
        ),
        widget.repository.loadTableOverview(),
      ]);
      if (!mounted) return;
      final overview = results[0]! as ReservationOverview;
      final tableOverview = results[1]! as TableOverview;
      final freeTables = tableOverview.tables
          .where((t) => t.status == TableStatus.empty)
          .toList(growable: false);
      final freeNumbers = freeTables.map((t) => t.number).toSet();
      _selectedTableByOrder.removeWhere(
        (_, tableNo) => tableNo.isNotEmpty && !freeNumbers.contains(tableNo),
      );
      setState(() {
        _overview = overview;
        _freeTables = freeTables;
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = '加载堂食预定单失败: $e';
        _loading = false;
      });
    }
  }

  Future<void> _handleAccept(ReservationOrder order) async {
    if (!widget.canAccept || _submittingOrderIds.contains(order.id)) return;
    setState(() => _submittingOrderIds.add(order.id));
    try {
      final chosenTable = _selectedTableByOrder[order.id];
      await widget.repository.acceptReservationOrder(
        orderId: order.id,
        tableNumber:
            (chosenTable != null && chosenTable.isNotEmpty) ? chosenTable : null,
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            '预定单 ${order.orderNo} 已确认接单并触发后厨出票与 KDS 推送',
          ),
          behavior: SnackBarBehavior.floating,
        ),
      );
      if (widget.onAccepted != null) {
        await widget.onAccepted!();
      }
      await _loadData();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text('确认接单失败: $e'),
          backgroundColor: const Color(0xFFDC2626),
          behavior: SnackBarBehavior.floating,
        ),
      );
    } finally {
      if (mounted) {
        setState(() => _submittingOrderIds.remove(order.id));
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final surface = isDark ? const Color(0xFF111827) : Colors.white;
    final subtle = isDark ? const Color(0xFF1E293B) : const Color(0xFFF8FAFC);
    final border = isDark ? const Color(0xFF334155) : const Color(0xFFE2E8F0);
    final ink = isDark ? const Color(0xFFF8FAFC) : const Color(0xFF0F172A);
    final muted = isDark ? const Color(0xFF94A3B8) : const Color(0xFF64748B);

    return Dialog(
      backgroundColor: surface,
      insetPadding: const EdgeInsets.symmetric(horizontal: 20, vertical: 24),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(14),
        side: BorderSide(color: border),
      ),
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 920, maxHeight: 740),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            // Header
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 16),
              decoration: BoxDecoration(
                border: Border(bottom: BorderSide(color: border)),
              ),
              child: Wrap(
                spacing: 12,
                runSpacing: 10,
                alignment: WrapAlignment.spaceBetween,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      const Icon(
                        Icons.event_available_rounded,
                        color: Color(0xFFD97706),
                        size: 22,
                      ),
                      const SizedBox(width: 8),
                      Text(
                        '堂食预定单管理',
                        style: TextStyle(
                          fontSize: 18,
                          fontWeight: FontWeight.w800,
                          color: ink,
                        ),
                      ),
                    ],
                  ),
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      _KpiChip(
                        label: '待到店接单：${_overview.pendingCount} 笔',
                        bg: isDark
                            ? const Color(0xFF2E2008)
                            : const Color(0xFFFFFBEB),
                        borderColor: isDark
                            ? const Color(0xFF78350F)
                            : const Color(0xFFFDE68A),
                        fg: const Color(0xFFD97706),
                      ),
                      _KpiChip(
                        label: '已接单：${_overview.acceptedCount} 笔',
                        bg: isDark
                            ? const Color(0xFF052E16)
                            : const Color(0xFFF0FDF4),
                        borderColor: isDark
                            ? const Color(0xFF14532D)
                            : const Color(0xFFBBF7D0),
                        fg: const Color(0xFF16A34A),
                      ),
                      IconButton(
                        tooltip: '刷新预定单',
                        onPressed: _loadData,
                        icon: Icon(Icons.refresh_rounded, color: muted),
                      ),
                      IconButton(
                        tooltip: '关闭',
                        onPressed: () => Navigator.of(context).pop(),
                        icon: Icon(Icons.close_rounded, color: muted),
                      ),
                    ],
                  ),
                ],
              ),
            ),

            // Filter Toolbar
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 12),
              decoration: BoxDecoration(
                color: subtle,
                border: Border(bottom: BorderSide(color: border)),
              ),
              child: Wrap(
                spacing: 12,
                runSpacing: 8,
                alignment: WrapAlignment.spaceBetween,
                children: [
                  Wrap(
                    spacing: 8,
                    children: [
                      _FilterTab(
                        key: const Key('reservation-tab-pending'),
                        label: '待接单 (${_overview.pendingCount})',
                        active: _statusFilter == 'pending',
                        onTap: () {
                          _statusFilter = 'pending';
                          _loadData();
                        },
                      ),
                      _FilterTab(
                        key: const Key('reservation-tab-accepted'),
                        label: '已接单 (${_overview.acceptedCount})',
                        active: _statusFilter == 'accepted',
                        onTap: () {
                          _statusFilter = 'accepted';
                          _loadData();
                        },
                      ),
                      _FilterTab(
                        key: const Key('reservation-tab-all'),
                        label:
                            '全部 (${_overview.pendingCount + _overview.acceptedCount})',
                        active: _statusFilter == 'all',
                        onTap: () {
                          _statusFilter = 'all';
                          _loadData();
                        },
                      ),
                    ],
                  ),
                  Wrap(
                    spacing: 8,
                    children: [
                      _FilterTab(
                        key: const Key('reservation-day-all'),
                        label: '全部日期',
                        active: _dayFilter == 'all',
                        onTap: () {
                          _dayFilter = 'all';
                          _loadData();
                        },
                      ),
                      _FilterTab(
                        key: const Key('reservation-day-today'),
                        label: '今天',
                        active: _dayFilter == 'today',
                        onTap: () {
                          _dayFilter = 'today';
                          _loadData();
                        },
                      ),
                      _FilterTab(
                        key: const Key('reservation-day-future'),
                        label: '未来 1~7 天',
                        active: _dayFilter == 'future',
                        onTap: () {
                          _dayFilter = 'future';
                          _loadData();
                        },
                      ),
                    ],
                  ),
                ],
              ),
            ),

            // List Content
            Expanded(
              child: _loading
                  ? const Center(child: CircularProgressIndicator())
                  : _error != null
                      ? Center(
                          child: Text(
                            _error!,
                            style: const TextStyle(color: Color(0xFFDC2626)),
                          ),
                        )
                      : _overview.orders.isEmpty
                          ? Center(
                              child: Text(
                                '当前筛选下暂无堂食预定单',
                                style: TextStyle(color: muted, fontSize: 14),
                              ),
                            )
                          : ListView.separated(
                              padding: const EdgeInsets.all(16),
                              itemCount: _overview.orders.length,
                              separatorBuilder: (_, __) =>
                                  const SizedBox(height: 12),
                              itemBuilder: (context, index) => _buildCard(
                                _overview.orders[index],
                                surface: surface,
                                subtle: subtle,
                                border: border,
                                ink: ink,
                                muted: muted,
                                isDark: isDark,
                              ),
                            ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildCard(
    ReservationOrder order, {
    required Color surface,
    required Color subtle,
    required Color border,
    required Color ink,
    required Color muted,
    required bool isDark,
  }) {
    final accent =
        order.isPending ? const Color(0xFFD97706) : const Color(0xFF16A34A);
    final submitting = _submittingOrderIds.contains(order.id);
    final freeTableNumbers = _freeTables.map((t) => t.number).toSet();
    final rawSelectedTable = _selectedTableByOrder[order.id] ?? '';
    final selectedTable =
        freeTableNumbers.contains(rawSelectedTable) ? rawSelectedTable : '';

    return Container(
      decoration: BoxDecoration(
        color: surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: border),
      ),
      clipBehavior: Clip.antiAlias,
      child: IntrinsicHeight(
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Container(width: 4, color: accent),
            Expanded(
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    // Top Row
                    Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      alignment: WrapAlignment.spaceBetween,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        Wrap(
                          spacing: 8,
                          runSpacing: 6,
                          crossAxisAlignment: WrapCrossAlignment.center,
                          children: [
                            Text(
                              order.formattedTimeLabel,
                              style: TextStyle(
                                fontSize: 17,
                                fontWeight: FontWeight.w800,
                                color: ink,
                              ),
                            ),
                            if (order.isUpcoming)
                              _StatusPill(
                                label: '即将到店',
                                bg: isDark
                                    ? const Color(0xFF2E2008)
                                    : const Color(0xFFFFFBEB),
                                borderColor: const Color(0xFFFDE68A),
                                fg: const Color(0xFFD97706),
                              ),
                            _StatusPill(
                              label: order.isPending
                                  ? '待到店接单 · 库存已锁 · 未出票'
                                  : '已接单${order.tableNumber.isNotEmpty ? ' · 桌号 ${order.tableNumber}' : ''} · 已推 KDS',
                              bg: order.isPending
                                  ? (isDark
                                      ? const Color(0xFF2E2008)
                                      : const Color(0xFFFFFBEB))
                                  : (isDark
                                      ? const Color(0xFF052E16)
                                      : const Color(0xFFF0FDF4)),
                              borderColor: order.isPending
                                  ? const Color(0xFFFDE68A)
                                  : const Color(0xFFBBF7D0),
                              fg: accent,
                            ),
                          ],
                        ),
                        Text(
                          '${order.paymentMethod} ¥${order.paidAmount.toStringAsFixed(2)}',
                          style: TextStyle(
                            fontSize: 15,
                            fontWeight: FontWeight.w800,
                            color: ink,
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 10),
                    // Meta row
                    Wrap(
                      spacing: 16,
                      runSpacing: 6,
                      children: [
                        Text('单号：${order.orderNo}',
                            style: TextStyle(fontSize: 13, color: muted)),
                        if (order.diners > 0)
                          Text('人数：${order.diners} 人',
                              style: TextStyle(fontSize: 13, color: muted)),
                        if (order.contactName.isNotEmpty ||
                            order.contactPhone.isNotEmpty)
                          Text(
                            '联系人：${order.contactName}${order.contactPhone.isNotEmpty ? ' (${order.contactPhone})' : ''}',
                            style: TextStyle(fontSize: 13, color: muted),
                          ),
                        if (order.remark.isNotEmpty)
                          Text('备注：${order.remark}',
                              style: TextStyle(fontSize: 13, color: muted)),
                      ],
                    ),
                    if (order.items.isNotEmpty) ...[
                      const SizedBox(height: 10),
                      Container(
                        width: double.infinity,
                        padding: const EdgeInsets.symmetric(
                          horizontal: 12,
                          vertical: 10,
                        ),
                        decoration: BoxDecoration(
                          color: subtle,
                          borderRadius: BorderRadius.circular(9),
                          border: Border.all(color: border),
                        ),
                        child: Wrap(
                          spacing: 16,
                          runSpacing: 6,
                          children: order.items
                              .map(
                                (item) => Text(
                                  '• ${item.name} ×${item.quantity}',
                                  style: TextStyle(fontSize: 13, color: ink),
                                ),
                              )
                              .toList(growable: false),
                        ),
                      ),
                    ],
                    if (order.isPending && widget.canAccept) ...[
                      const SizedBox(height: 12),
                      Divider(height: 1, color: border),
                      const SizedBox(height: 12),
                      Wrap(
                        spacing: 12,
                        runSpacing: 10,
                        alignment: WrapAlignment.spaceBetween,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Text(
                                '到店绑定桌号：',
                                style: TextStyle(
                                  fontSize: 13,
                                  fontWeight: FontWeight.w600,
                                  color: muted,
                                ),
                              ),
                              const SizedBox(width: 8),
                              SizedBox(
                                height: 40,
                                child: DropdownButtonHideUnderline(
                                  child: Container(
                                    padding: const EdgeInsets.symmetric(
                                      horizontal: 10,
                                    ),
                                    decoration: BoxDecoration(
                                      color: surface,
                                      borderRadius: BorderRadius.circular(8),
                                      border: Border.all(color: border),
                                    ),
                                    child: DropdownButton<String>(
                                      key: Key(
                                          'reservation-table-select-${order.id}'),
                                      value: selectedTable,
                                      items: [
                                        const DropdownMenuItem<String>(
                                          value: '',
                                          child: Text('暂不指定（直接接单）'),
                                        ),
                                        ..._freeTables.map(
                                          (t) => DropdownMenuItem<String>(
                                            value: t.number,
                                            child: Text(
                                              '${t.number} (${t.people}人空闲)',
                                            ),
                                          ),
                                        ),
                                      ],
                                      onChanged: submitting
                                          ? null
                                          : (v) => setState(
                                                () => _selectedTableByOrder[
                                                    order.id] = v ?? '',
                                              ),
                                    ),
                                  ),
                                ),
                              ),
                            ],
                          ),
                          SizedBox(
                            height: 40,
                            child: ElevatedButton.icon(
                              key: Key('reservation-accept-btn-${order.id}'),
                              style: ElevatedButton.styleFrom(
                                backgroundColor: const Color(0xFF16A34A),
                                foregroundColor: Colors.white,
                                shape: RoundedRectangleBorder(
                                  borderRadius: BorderRadius.circular(8),
                                ),
                              ),
                              onPressed: submitting
                                  ? null
                                  : () => _handleAccept(order),
                              icon: submitting
                                  ? const SizedBox(
                                      width: 14,
                                      height: 14,
                                      child: CircularProgressIndicator(
                                        strokeWidth: 2,
                                        color: Colors.white,
                                      ),
                                    )
                                  : const Icon(Icons.check_rounded, size: 18),
                              label: const Text(
                                '客户已到 · 确认接单并出票',
                                style: TextStyle(fontWeight: FontWeight.w700),
                              ),
                            ),
                          ),
                        ],
                      ),
                    ],
                  ],
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _KpiChip extends StatelessWidget {
  const _KpiChip({
    required this.label,
    required this.bg,
    required this.borderColor,
    required this.fg,
  });

  final String label;
  final Color bg;
  final Color borderColor;
  final Color fg;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: borderColor),
      ),
      child: Text(
        label,
        style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: fg),
      ),
    );
  }
}

class _StatusPill extends StatelessWidget {
  const _StatusPill({
    required this.label,
    required this.bg,
    required this.borderColor,
    required this.fg,
  });

  final String label;
  final Color bg;
  final Color borderColor;
  final Color fg;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 3),
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(999),
        border: Border.all(color: borderColor),
      ),
      child: Text(
        label,
        style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: fg),
      ),
    );
  }
}

class _FilterTab extends StatelessWidget {
  const _FilterTab({
    super.key,
    required this.label,
    required this.active,
    required this.onTap,
  });

  final String label;
  final bool active;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(8),
      child: Container(
        height: 36,
        padding: const EdgeInsets.symmetric(horizontal: 14),
        decoration: BoxDecoration(
          color: active
              ? const Color(0xFF2563EB)
              : (isDark ? const Color(0xFF111827) : Colors.white),
          borderRadius: BorderRadius.circular(8),
          border: Border.all(
            color: active
                ? const Color(0xFF2563EB)
                : (isDark ? const Color(0xFF334155) : const Color(0xFFE2E8F0)),
          ),
        ),
        child: Center(
          widthFactor: 1,
          child: Text(
            label,
            style: TextStyle(
              fontSize: 13,
              fontWeight: FontWeight.w700,
              color: active
                  ? Colors.white
                  : (isDark
                      ? const Color(0xFF94A3B8)
                      : const Color(0xFF64748B)),
            ),
          ),
        ),
      ),
    );
  }
}
