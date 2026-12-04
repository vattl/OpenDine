import 'dart:async';

import 'package:flutter/material.dart';

import '../../cashier_member/data/cashier_member_repository.dart';
import '../../cashier_member/domain/cashier_member.dart';
import '../../cashier_shell/presentation/cashier_components.dart';
import '../../cashier_shell/presentation/cashier_tokens.dart';

Future<bool?> showPosBindMemberDialog(
  BuildContext context, {
  required int orderId,
  required String orderNo,
  required String tableNumber,
  required CashierMemberRepository repository,
  String? currentPhone,
}) {
  return showDialog<bool>(
    context: context,
    barrierDismissible: false,
    builder: (context) => PosBindMemberDialog(
      orderId: orderId,
      orderNo: orderNo,
      tableNumber: tableNumber,
      repository: repository,
      currentPhone: currentPhone,
    ),
  );
}

class PosBindMemberDialog extends StatefulWidget {
  const PosBindMemberDialog({
    super.key,
    required this.orderId,
    required this.orderNo,
    required this.tableNumber,
    required this.repository,
    this.currentPhone,
  });

  final int orderId;
  final String orderNo;
  final String tableNumber;
  final CashierMemberRepository repository;
  final String? currentPhone;

  @override
  State<PosBindMemberDialog> createState() => _PosBindMemberDialogState();
}

class _PosBindMemberDialogState extends State<PosBindMemberDialog> {
  late final TextEditingController _phoneController;
  bool _busy = false;
  String? _error;
  CashierMemberProfile? _previewProfile;
  bool _loadingProfile = false;
  Timer? _debounceTimer;

  @override
  void initState() {
    super.initState();
    _phoneController = TextEditingController(text: widget.currentPhone ?? '');
    if (_phoneController.text.trim().length == 11) {
      _checkPhoneProfile(_phoneController.text.trim());
    }
  }

  @override
  void dispose() {
    _debounceTimer?.cancel();
    _phoneController.dispose();
    super.dispose();
  }

  void _onPhoneChanged(String val) {
    if (_error != null) {
      setState(() => _error = null);
    }
    _debounceTimer?.cancel();
    final clean = val.trim();
    if (clean.length == 11 && RegExp(r'^1\d{10}$').hasMatch(clean)) {
      _debounceTimer = Timer(const Duration(milliseconds: 300), () {
        _checkPhoneProfile(clean);
      });
    } else {
      if (_previewProfile != null) {
        setState(() => _previewProfile = null);
      }
    }
  }

  Future<void> _checkPhoneProfile(String phone) async {
    if (!mounted) return;
    setState(() => _loadingProfile = true);
    try {
      final profile = await widget.repository.loadProfile(phone);
      if (mounted) {
        setState(() {
          _previewProfile = profile;
          _loadingProfile = false;
        });
      }
    } catch (_) {
      if (mounted) {
        setState(() {
          _previewProfile = null;
          _loadingProfile = false;
        });
      }
    }
  }

  Future<void> _submit() async {
    final phone = _phoneController.text.trim();
    if (!RegExp(r'^1\d{10}$').hasMatch(phone)) {
      setState(() => _error = '请输入 11 位有效手机号');
      return;
    }
    if (_busy) return;
    setState(() {
      _busy = true;
      _error = null;
    });

    try {
      await widget.repository.bindOrder(
        orderId: widget.orderId,
        phone: phone,
      );
      if (mounted) {
        Navigator.of(context).pop(true);
      }
    } catch (e) {
      if (mounted) {
        setState(() {
          _busy = false;
          _error = '$e';
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    return CashierDialogFrame(
      title: '绑定桌台会员',
      width: 520,
      busy: _busy,
      onClose: () => Navigator.of(context).pop(false),
      actions: [
        CashierActionButton(
          label: '取消',
          variant: CashierActionButtonVariant.secondary,
          onPressed: _busy ? null : () => Navigator.of(context).pop(false),
        ),
        CashierActionButton(
          key: const Key('pos-bind-member-confirm-button'),
          label: '确认绑定',
          onPressed: _submit,
          busy: _busy,
        ),
      ],
      body: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // 桌台订单上下文卡片
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
            decoration: BoxDecoration(
              color: isDark ? context.cashier.row : const Color(0xfff8fafc),
              borderRadius: BorderRadius.circular(10),
              border: Border.all(
                color: isDark ? context.cashier.border : const Color(0xffe2e8f0),
              ),
            ),
            child: Row(
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        '桌号',
                        style: TextStyle(
                          fontSize: 12,
                          color: context.cashier.inkMuted,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        widget.tableNumber.isNotEmpty ? '${widget.tableNumber} 桌' : '—',
                        style: TextStyle(
                          fontSize: 16,
                          fontWeight: FontWeight.w800,
                          color: context.cashier.ink,
                        ),
                      ),
                    ],
                  ),
                ),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        '订单编号',
                        style: TextStyle(
                          fontSize: 12,
                          color: context.cashier.inkMuted,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        widget.orderNo.isNotEmpty ? widget.orderNo : '—',
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w600,
                          color: context.cashier.ink,
                        ),
                        overflow: TextOverflow.ellipsis,
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 16),

          // 手机号输入框
          TextField(
            key: const Key('pos-bind-member-phone-input'),
            controller: _phoneController,
            keyboardType: TextInputType.phone,
            maxLength: 11,
            autofocus: true,
            style: TextStyle(
              fontSize: 18,
              fontWeight: FontWeight.w700,
              letterSpacing: 1.2,
              color: context.cashier.ink,
            ),
            decoration: InputDecoration(
              labelText: '会员手机号',
              hintText: '请输入 11 位会员手机号',
              errorText: _error,
              prefixIcon: const Icon(Icons.phone_iphone_rounded),
              suffixIcon: _loadingProfile
                  ? const Padding(
                      padding: EdgeInsets.all(12),
                      child: SizedBox(
                        width: 18,
                        height: 18,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      ),
                    )
                  : (_phoneController.text.isNotEmpty
                      ? IconButton(
                          icon: const Icon(Icons.clear_rounded, size: 18),
                          onPressed: () {
                            _phoneController.clear();
                            _onPhoneChanged('');
                          },
                        )
                      : null),
              border: OutlineInputBorder(
                borderRadius: BorderRadius.circular(10),
              ),
            ),
            onChanged: _onPhoneChanged,
            onSubmitted: (_) => _submit(),
          ),

          // 会员匹配预览卡片
          if (_previewProfile != null) ...[
            const SizedBox(height: 10),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
              decoration: BoxDecoration(
                color: isDark
                    ? const Color(0xff451a03).withValues(alpha: 0.3)
                    : const Color(0xfffef3c7),
                borderRadius: BorderRadius.circular(10),
                border: Border.all(
                  color: isDark
                      ? const Color(0xffb45309).withValues(alpha: 0.5)
                      : const Color(0xfffde68a),
                ),
              ),
              child: Row(
                children: [
                  Container(
                    padding: const EdgeInsets.all(8),
                    decoration: BoxDecoration(
                      color: const Color(0xffd97706),
                      borderRadius: BorderRadius.circular(8),
                    ),
                    child: const Icon(
                      Icons.card_membership_rounded,
                      size: 20,
                      color: Colors.white,
                    ),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          _previewProfile!.member.name,
                          style: TextStyle(
                            fontSize: 15,
                            fontWeight: FontWeight.w800,
                            color: isDark ? const Color(0xfffde68a) : const Color(0xff92400e),
                          ),
                        ),
                        const SizedBox(height: 2),
                        Text(
                          '积分: ${_previewProfile!.member.points}',
                          style: TextStyle(
                            fontSize: 12,
                            color: isDark ? const Color(0xffd4d4d8) : const Color(0xff78350f),
                          ),
                        ),
                      ],
                    ),
                  ),
                  Column(
                    crossAxisAlignment: CrossAxisAlignment.end,
                    children: [
                      Text(
                        '储值可用余额',
                        style: TextStyle(
                          fontSize: 11,
                          color: isDark ? const Color(0xffd4d4d8) : const Color(0xff78350f),
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        '¥${_previewProfile!.member.balance.toStringAsFixed(2)}',
                        style: const TextStyle(
                          fontSize: 18,
                          fontWeight: FontWeight.w900,
                          color: Color(0xffd97706),
                        ),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ],

          const SizedBox(height: 12),
          Text(
            '绑定会员后，桌台订单将享受会员价格与折扣，并开启右侧【会员余额】支付结账渠道。',
            style: TextStyle(
              fontSize: 12,
              color: context.cashier.inkMuted,
              height: 1.4,
            ),
          ),
        ],
      ),
    );
  }
}
