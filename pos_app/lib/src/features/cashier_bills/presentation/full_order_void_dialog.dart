import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../cashier_shell/presentation/cashier_tokens.dart';
import '../../pos/domain/pos_models.dart';
import '../domain/bill_void_models.dart';

/// 全单退单弹窗确认结果（统一用于桌台订单页与账单详情页，WI-156）。
class FullOrderVoidDialogResult {
  const FullOrderVoidDialogResult({
    required this.reason,
    required this.stockAction,
    required this.offlineRefundConfirmed,
  });

  final String reason;
  final PosRefundStockAction stockAction;
  final bool offlineRefundConfirmed;
}

/// 统一全单退单确认弹窗：
/// - 未结账订单：一键退回整单全部菜品、作废后厨 KDS 工单并释放桌台；
/// - 已结账订单：展示全渠道资金守恒退款预览、跨日结提示、线下现金核销强确认；
/// - 支持三选一菜品库存处理策略与快捷原因标签。
class FullOrderVoidDialog extends StatefulWidget {
  const FullOrderVoidDialog({
    super.key,
    required this.preview,
    this.tableLabel = '',
    this.activeItemCount,
  });

  final BillVoidPreviewResult preview;
  final String tableLabel;
  final int? activeItemCount;

  @override
  State<FullOrderVoidDialog> createState() => _FullOrderVoidDialogState();
}

class _FullOrderVoidDialogState extends State<FullOrderVoidDialog> {
  static const _reasonPresets = [
    '顾客临时取消',
    '等待时间太长',
    '点错单/重复下单',
    '菜品质量问题',
    '食材缺货',
  ];

  final _reasonController = TextEditingController();
  late PosRefundStockAction _stockAction;
  String? _selectedPreset;
  bool _offlineConfirmed = false;

  bool get _isSettled =>
      !widget.preview.directVoidWithoutRefund &&
      (widget.preview.transacStatus.toLowerCase() == 'success' ||
          widget.preview.originalPaidAmount > 0.001 ||
          widget.preview.remainingRefundAmount > 0.001);

  double get _offlineRefundAmount => widget.preview.channelRefunds
      .where(
        (c) =>
            !c.isOnline &&
            (c.channel.toLowerCase().contains('cash') ||
                c.channel.toLowerCase().contains('offline')),
      )
      .fold(0.0, (sum, c) => sum + c.remainingRefundAmount);

  bool get _needsOfflineConfirm =>
      widget.preview.requireOfflineConfirm && _offlineRefundAmount > 0.001;

  bool get _canSubmit =>
      _reasonController.text.trim().isNotEmpty &&
      (!_needsOfflineConfirm || _offlineConfirmed);

  String get _effectiveTableLabel {
    if (widget.preview.tableNumber.trim().isNotEmpty) {
      return '${widget.preview.tableNumber.trim()} 桌';
    }
    if (widget.tableLabel.trim().isNotEmpty) {
      return widget.tableLabel.trim();
    }
    return '外带/无桌号';
  }

  @override
  void initState() {
    super.initState();
    _stockAction = _isSettled
        ? PosRefundStockAction.noRestore
        : PosRefundStockAction.restore;
  }

  @override
  void dispose() {
    _reasonController.dispose();
    super.dispose();
  }

  void _selectStockAction(PosRefundStockAction action) {
    setState(() {
      _stockAction = action;
      if (action == PosRefundStockAction.outOfStock &&
          _reasonController.text.trim().isEmpty) {
        _selectedPreset = '食材缺货';
        _reasonController.text = '食材缺货';
      }
    });
  }

  void _selectPreset(String preset) {
    setState(() {
      if (_selectedPreset == preset) {
        _selectedPreset = null;
        _reasonController.clear();
      } else {
        _selectedPreset = preset;
        _reasonController.text = preset;
      }
    });
  }

  void _submit() {
    if (!_canSubmit) return;
    Navigator.of(context).pop(
      FullOrderVoidDialogResult(
        reason: _reasonController.text.trim(),
        stockAction: _stockAction,
        offlineRefundConfirmed: _offlineConfirmed,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final media = MediaQuery.sizeOf(context);
    final preview = widget.preview;

    return Dialog(
      backgroundColor: context.cashier.surface,
      surfaceTintColor: Colors.transparent,
      insetPadding: const EdgeInsets.all(20),
      elevation: 24,
      clipBehavior: Clip.antiAlias,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(22),
        side: BorderSide(color: context.cashier.border),
      ),
      child: SizedBox(
        key: const Key('full-order-void-dialog'),
        width: math.min(680, media.width - 40),
        child: ConstrainedBox(
          constraints: BoxConstraints(maxHeight: math.min(820, media.height - 40)),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              _buildHeader(context, isDark),
              Flexible(
                child: SingleChildScrollView(
                  padding: const EdgeInsets.fromLTRB(24, 18, 24, 16),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      _buildSummaryCard(context, isDark, preview),
                      if (preview.channelRefunds.isNotEmpty ||
                          preview.receivableDetail != null) ...[
                        const SizedBox(height: 14),
                        _buildChannelCard(context, isDark, preview),
                      ],
                      if (preview.isDailyClosed) ...[
                        const SizedBox(height: 12),
                        _buildWarningBanner(
                          title: '跨日结财务提示',
                          message:
                              '原账单所属营业日${preview.statDate.isNotEmpty ? '（${preview.statDate}）' : ''}已完成日结封账。本次全单退单将保留历史日结事实，在当前营业日自动生成负向跨期调整凭证。',
                        ),
                      ],
                      if (_needsOfflineConfirm) ...[
                        const SizedBox(height: 12),
                        _buildOfflineConfirmBox(context),
                      ],
                      const SizedBox(height: 16),
                      Text(
                        '菜品库存处理策略',
                        style: TextStyle(
                          fontSize: 13.5,
                          fontWeight: FontWeight.w700,
                          color: context.cashier.ink,
                        ),
                      ),
                      const SizedBox(height: 8),
                      for (final action in PosRefundStockAction.values) ...[
                        _buildStockOption(context, isDark, action),
                        if (action != PosRefundStockAction.values.last)
                          const SizedBox(height: 8),
                      ],
                      const SizedBox(height: 16),
                      Text(
                        '退单原因 *',
                        style: TextStyle(
                          fontSize: 13.5,
                          fontWeight: FontWeight.w700,
                          color: context.cashier.ink,
                        ),
                      ),
                      const SizedBox(height: 8),
                      Wrap(
                        spacing: 8,
                        runSpacing: 8,
                        children: [
                          for (final preset in _reasonPresets)
                            ChoiceChip(
                              label: Text(preset),
                              selected: _selectedPreset == preset,
                              selectedColor: const Color(0xFFFEE2E2),
                              labelStyle: TextStyle(
                                fontSize: 12.5,
                                fontWeight: _selectedPreset == preset
                                    ? FontWeight.w700
                                    : FontWeight.w500,
                                color: _selectedPreset == preset
                                    ? const Color(0xFFDC2626)
                                    : context.cashier.ink,
                              ),
                              onSelected: (_) => _selectPreset(preset),
                            ),
                        ],
                      ),
                      const SizedBox(height: 10),
                      TextField(
                        key: const Key('full-order-void-reason-input'),
                        controller: _reasonController,
                        maxLines: 2,
                        decoration: const InputDecoration(
                          hintText: '请输入全单退单原因（必填）',
                          border: OutlineInputBorder(),
                          contentPadding: EdgeInsets.all(12),
                        ),
                        onChanged: (_) => setState(() {}),
                      ),
                    ],
                  ),
                ),
              ),
              _buildFooter(context, isDark),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildHeader(BuildContext context, bool isDark) {
    return Container(
      padding: const EdgeInsets.fromLTRB(24, 18, 24, 16),
      decoration: BoxDecoration(
        border: Border(bottom: BorderSide(color: context.cashier.border)),
      ),
      child: Row(
        children: [
          Container(
            width: 40,
            height: 40,
            decoration: BoxDecoration(
              color: isDark
                  ? const Color(0xFF7F1D1D).withValues(alpha: 0.4)
                  : const Color(0xFFFEF2F2),
              borderRadius: BorderRadius.circular(12),
            ),
            child: const Icon(
              Icons.cancel_presentation_rounded,
              color: Color(0xFFDC2626),
              size: 22,
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '全单退单确认',
                  style: TextStyle(
                    fontSize: 17,
                    fontWeight: FontWeight.w800,
                    color: context.cashier.ink,
                  ),
                ),
                const SizedBox(height: 2),
                Text(
                  _isSettled
                      ? '终止账单清算，严格按渠道原路退回剩余款项并释放关联资源，不可恢复'
                      : '一键退回整单全部菜品、作废后厨 KDS 工单并释放桌台，不可恢复',
                  style: TextStyle(
                    fontSize: 12.5,
                    color: context.cashier.inkMuted,
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildSummaryCard(
    BuildContext context,
    bool isDark,
    BillVoidPreviewResult preview,
  ) {
    return Container(
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: isDark ? context.cashier.row : const Color(0xFFF8FAFC),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: context.cashier.border),
      ),
      child: Column(
        children: [
          Row(
            children: [
              Expanded(
                child: _metaItem(context, '订单号', preview.orderNo),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: _metaItem(context, '桌台', _effectiveTableLabel),
              ),
            ],
          ),
          const SizedBox(height: 8),
          Row(
            children: [
              Expanded(
                child: _metaItem(
                  context,
                  '当前状态',
                  _isSettled ? '已结账（全渠道退款）' : '未结账（免退款直退）',
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: _metaItem(
                  context,
                  _isSettled ? '本次应退金额' : '有效菜品',
                  _isSettled
                      ? '¥${preview.remainingRefundAmount.toStringAsFixed(2)}'
                      : (widget.activeItemCount != null
                          ? '${widget.activeItemCount} 道'
                          : '整单全部'),
                  valueColor: _isSettled ? const Color(0xFFDC2626) : null,
                ),
              ),
            ],
          ),
          if (_isSettled && preview.alreadyRefundedAmount > 0.001) ...[
            const SizedBox(height: 6),
            Align(
              alignment: Alignment.centerLeft,
              child: Text(
                '原实收 ¥${preview.originalPaidAmount.toStringAsFixed(2)} · 已退款 ¥${preview.alreadyRefundedAmount.toStringAsFixed(2)}',
                style: TextStyle(
                  fontSize: 12,
                  color: context.cashier.inkMuted,
                ),
              ),
            ),
          ],
        ],
      ),
    );
  }

  Widget _metaItem(
    BuildContext context,
    String label,
    String value, {
    Color? valueColor,
  }) {
    return Row(
      children: [
        Text(
          '$label：',
          style: TextStyle(fontSize: 12.5, color: context.cashier.inkMuted),
        ),
        Expanded(
          child: Text(
            value,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(
              fontSize: 13,
              fontWeight: FontWeight.w700,
              color: valueColor ?? context.cashier.ink,
            ),
          ),
        ),
      ],
    );
  }

  Widget _buildChannelCard(
    BuildContext context,
    bool isDark,
    BillVoidPreviewResult preview,
  ) {
    return Container(
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: isDark
            ? const Color(0xFF1E3A5F).withValues(alpha: 0.3)
            : const Color(0xFFEFF6FF),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(
          color: isDark ? const Color(0xFF1D4ED8) : const Color(0xFFBFDBFE),
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            '全渠道资金退回与撤销预览',
            style: TextStyle(
              fontSize: 13,
              fontWeight: FontWeight.w700,
              color: Color(0xFF1D4ED8),
            ),
          ),
          const SizedBox(height: 8),
          for (final ch in preview.channelRefunds) ...[
            Padding(
              padding: const EdgeInsets.only(bottom: 4),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Expanded(
                    child: Text(
                      ch.principalAmount > 0 || ch.giftAmount > 0
                          ? '${ch.channelName}（本金 ¥${ch.principalAmount.toStringAsFixed(2)} + 赠送金 ¥${ch.giftAmount.toStringAsFixed(2)}）'
                          : '${ch.channelName}${ch.isOnline ? '（自动原路退回）' : '（线下核销）'}',
                      style: TextStyle(
                        fontSize: 12.5,
                        color: context.cashier.ink,
                      ),
                    ),
                  ),
                  Text(
                    '¥${ch.remainingRefundAmount.toStringAsFixed(2)}',
                    style: TextStyle(
                      fontSize: 13,
                      fontWeight: FontWeight.w700,
                      color: ch.isOnline
                          ? const Color(0xFF047857)
                          : const Color(0xFFB45309),
                    ),
                  ),
                ],
              ),
            ),
          ],
          if (preview.receivableDetail != null &&
              preview.receivableDetail!.revokeOutstandingAmount > 0.001)
            Row(
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [
                Text(
                  '挂账应收撤销',
                  style: TextStyle(fontSize: 12.5, color: context.cashier.ink),
                ),
                Text(
                  '¥${preview.receivableDetail!.revokeOutstandingAmount.toStringAsFixed(2)}',
                  style: const TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.w700,
                    color: Color(0xFF1D4ED8),
                  ),
                ),
              ],
            ),
        ],
      ),
    );
  }

  Widget _buildWarningBanner({required String title, required String message}) {
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: const Color(0xFFFFFBEB),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: const Color(0xFFFDE68A)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            title,
            style: const TextStyle(
              fontSize: 12.5,
              fontWeight: FontWeight.w700,
              color: Color(0xFF92400E),
            ),
          ),
          const SizedBox(height: 4),
          Text(
            message,
            style: const TextStyle(
              fontSize: 12,
              color: Color(0xFFB45309),
              height: 1.45,
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildOfflineConfirmBox(BuildContext context) {
    return Container(
      padding: const EdgeInsets.fromLTRB(12, 10, 12, 6),
      decoration: BoxDecoration(
        color: const Color(0xFFFFFBEB),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: const Color(0xFFF59E0B)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            '线下现金/收款码退款核销确认',
            style: TextStyle(
              fontSize: 12.5,
              fontWeight: FontWeight.w700,
              color: Color(0xFF92400E),
            ),
          ),
          const SizedBox(height: 4),
          const Text(
            '系统无法通过接口自动退还现金或个人收款码款项，请先线下退还顾客后再勾选确认。',
            style: TextStyle(fontSize: 12, color: Color(0xFFB45309)),
          ),
          CheckboxListTile(
            key: const Key('full-order-void-offline-checkbox'),
            contentPadding: EdgeInsets.zero,
            dense: true,
            value: _offlineConfirmed,
            onChanged: (v) => setState(() => _offlineConfirmed = v == true),
            controlAffinity: ListTileControlAffinity.leading,
            title: Text(
              '我已线下全额退还顾客现金 ¥${_offlineRefundAmount.toStringAsFixed(2)} 并核对无误',
              style: const TextStyle(
                fontSize: 12.5,
                fontWeight: FontWeight.w700,
                color: Color(0xFF92400E),
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildStockOption(
    BuildContext context,
    bool isDark,
    PosRefundStockAction action,
  ) {
    final selected = _stockAction == action;
    return InkWell(
      key: Key('full-order-void-stock-${action.wireValue}'),
      onTap: () => _selectStockAction(action),
      borderRadius: BorderRadius.circular(12),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
        decoration: BoxDecoration(
          color: selected
              ? (isDark
                  ? const Color(0xFF0C4A6E).withValues(alpha: 0.35)
                  : const Color(0xFFF0F9FF))
              : context.cashier.surface,
          borderRadius: BorderRadius.circular(12),
          border: Border.all(
            color: selected
                ? const Color(0xFF0284C7)
                : context.cashier.border,
            width: selected ? 1.6 : 1,
          ),
        ),
        child: Row(
          children: [
            Icon(
              selected
                  ? Icons.radio_button_checked_rounded
                  : Icons.radio_button_off_rounded,
              size: 18,
              color: selected
                  ? const Color(0xFF0284C7)
                  : context.cashier.inkMuted,
            ),
            const SizedBox(width: 10),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    action.label,
                    style: TextStyle(
                      fontSize: 13.5,
                      fontWeight: FontWeight.w700,
                      color: context.cashier.ink,
                    ),
                  ),
                  const SizedBox(height: 2),
                  Text(
                    action.description,
                    style: TextStyle(
                      fontSize: 11.5,
                      color: context.cashier.inkMuted,
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildFooter(BuildContext context, bool isDark) {
    return Container(
      padding: const EdgeInsets.fromLTRB(24, 12, 24, 14),
      decoration: BoxDecoration(
        color: isDark ? context.cashier.row : const Color(0xFFF8FAFC),
        border: Border(top: BorderSide(color: context.cashier.border)),
      ),
      child: Row(
        children: [
          Expanded(
            child: Text(
              '无退款权限时将自动唤起店长现场审批',
              style: TextStyle(fontSize: 12, color: context.cashier.inkMuted),
            ),
          ),
          TextButton(
            onPressed: () => Navigator.of(context).pop(),
            child: const Text('取消'),
          ),
          const SizedBox(width: 10),
          ElevatedButton(
            key: const Key('full-order-void-submit-button'),
            style: ElevatedButton.styleFrom(
              backgroundColor: const Color(0xFFDC2626),
              foregroundColor: Colors.white,
              padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 12),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(10),
              ),
            ),
            onPressed: _canSubmit ? _submit : null,
            child: const Text(
              '确认全单退单',
              style: TextStyle(fontWeight: FontWeight.w700),
            ),
          ),
        ],
      ),
    );
  }
}
