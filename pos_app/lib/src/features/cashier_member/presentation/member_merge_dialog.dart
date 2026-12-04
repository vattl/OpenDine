import 'package:flutter/material.dart';
import 'package:flutter/foundation.dart';
import '../../../core/admin_api_client.dart';
import '../../cashier_shell/presentation/cashier_tokens.dart';
import '../data/cashier_member_repository.dart';
import '../domain/cashier_member.dart';

class MemberMergeDialog extends StatefulWidget {
  const MemberMergeDialog({
    super.key,
    required this.group,
    required this.repository,
    this.onMerged,
    this.isAuthorized,
    this.authorizationChanges,
    this.onDenied,
    this.onSubmissionChanged,
  });
  final DuplicateMemberGroup group;
  final CashierMemberRepository repository;
  final VoidCallback? onMerged;
  final bool Function()? isAuthorized;
  final ValueListenable<int>? authorizationChanges;
  final VoidCallback? onDenied;
  final ValueChanged<bool>? onSubmissionChanged;
  @override
  State<MemberMergeDialog> createState() => _MemberMergeDialogState();
}

class _MemberMergeDialogState extends State<MemberMergeDialog> {
  int _primaryIndex = 0;
  int _secondaryIndex = 1;
  bool _submitting = false;
  bool _confirming = false;
  String? _error;
  DialogRoute<bool>? _confirmation;
  bool get _authorized => widget.isAuthorized?.call() ?? false;
  @override
  void initState() {
    super.initState();
    widget.authorizationChanges?.addListener(_authorizationChanged);
  }

  @override
  void dispose() {
    widget.authorizationChanges?.removeListener(_authorizationChanged);
    super.dispose();
  }

  void _authorizationChanged() {
    if (_authorized) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      final navigator = Navigator.of(context);
      final confirmation = _confirmation;
      if (confirmation != null && confirmation.isActive)
        navigator.removeRoute(confirmation, false);
      final own = ModalRoute.of(context);
      if (own != null && own.isActive) navigator.removeRoute(own);
    });
  }

  void _cancelIfIdle() {
    if (_submitting) return;
    Navigator.of(context).pop();
  }

  bool _denied(Object error) =>
      error is ApiException &&
      ([401, 403, 4003].contains(error.code) ||
          [401, 403].contains(error.statusCode));
  Future<void> _handleMerge() async {
    if (!_authorized ||
        _submitting ||
        _confirming ||
        widget.group.accounts.length < 2)
      return;
    final primary = widget.group.accounts[_primaryIndex];
    final secondary = widget.group.accounts[_secondaryIndex];
    if (primary.id == secondary.id) return;
    setState(() {
      _confirming = true;
      _error = null;
    });
    final route = DialogRoute<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('确认合并会员账号？'),
        content: Text(
          '请确认主账号 ID ${primary.id} 与次账号 ID ${secondary.id}。此操作不可一键撤销。',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(context).pop(true),
            child: const Text('确认提交'),
          ),
        ],
      ),
    );
    _confirmation = route;
    final confirmed = await Navigator.of(context).push(route);
    _confirmation = null;
    if (!mounted) return;
    setState(() => _confirming = false);
    if (confirmed != true || !_authorized) return;
    setState(() => _submitting = true);
    widget.onSubmissionChanged?.call(true);
    try {
      final result = await widget.repository.mergeMembers(
        primaryUserId: primary.id,
        secondaryUserId: secondary.id,
        reason: '总部会员账号治理',
      );
      if (!mounted || !_authorized) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            '合并成功，主账号余额 ¥${result.mergedTotalBalance.toStringAsFixed(2)}，积分 ${result.mergedPoints}',
          ),
        ),
      );
      Navigator.of(context).pop(true);
      widget.onMerged?.call();
    } catch (error) {
      if (!mounted || !_authorized) return;
      if (_denied(error)) {
        widget.onDenied?.call();
        _authorizationChanged();
        return;
      }
      setState(() => _error = '合并失败，请确认后台结果后重试。');
    } finally {
      widget.onSubmissionChanged?.call(false);
      if (mounted) setState(() => _submitting = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final colors = context.cashier;
    final dark = Theme.of(context).brightness == Brightness.dark;
    final warning = dark ? const Color(0xfffcd34d) : const Color(0xff92400e);
    final warningBackground = dark
        ? const Color(0xff302510)
        : const Color(0xfffffbeb);
    final accounts = widget.group.accounts;
    if (accounts.length < 2)
      return const AlertDialog(
        title: Text('数据异常'),
        content: Text('该手机号未检测到多条账号数据'),
      );
    final style = TextStyle(
      fontFamily: 'NotoSansSC',
      fontSize: 15,
      height: 1.5,
      color: colors.ink,
    );
    final buttonStyle = OutlinedButton.styleFrom(
      minimumSize: const Size(0, 44),
      foregroundColor: colors.ink,
      side: BorderSide(color: colors.border),
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 9),
      textStyle: style.copyWith(fontWeight: FontWeight.w600),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
    );
    return PopScope<bool>(
      canPop: !_submitting,
      child: Dialog(
        key: const Key('member-governance-dialog'),
        insetPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 20),
        backgroundColor: colors.surface,
        surfaceTintColor: Colors.transparent,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(18),
          side: BorderSide(color: colors.border),
        ),
        child: ConstrainedBox(
          constraints: BoxConstraints(
            maxWidth: 720,
            maxHeight: MediaQuery.sizeOf(context).height - 40,
          ),
          child: DefaultTextStyle(
            style: style,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Padding(
                  padding: const EdgeInsets.fromLTRB(24, 24, 24, 16),
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              '核对会员账号合并',
                              style: style.copyWith(
                                fontSize: 21,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                            Text(
                              '总部治理 · 手机号 ${maskedPhone(widget.group.phone)}',
                              style: style.copyWith(
                                fontSize: 13,
                                color: colors.inkMuted,
                              ),
                            ),
                          ],
                        ),
                      ),
                      IconButton(
                        tooltip: '关闭合并弹窗',
                        constraints: const BoxConstraints(
                          minWidth: 44,
                          minHeight: 44,
                        ),
                        onPressed: _submitting ? null : _cancelIfIdle,
                        icon: const Icon(Icons.close, size: 24),
                      ),
                    ],
                  ),
                ),
                Flexible(
                  child: SingleChildScrollView(
                    child: Padding(
                      padding: const EdgeInsets.fromLTRB(24, 0, 24, 20),
                      child: Column(
                        children: [
                          Row(
                            crossAxisAlignment: CrossAxisAlignment.center,
                            children: [
                              Expanded(
                                child: _account(
                                  accounts[_primaryIndex],
                                  true,
                                  style,
                                ),
                              ),
                              Padding(
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 12,
                                ),
                                child: OutlinedButton(
                                  style: buttonStyle,
                                  onPressed:
                                      _submitting || _confirming || !_authorized
                                      ? null
                                      : () => setState(() {
                                          final previous = _primaryIndex;
                                          _primaryIndex = _secondaryIndex;
                                          _secondaryIndex = previous;
                                        }),
                                  child: const Text('交换'),
                                ),
                              ),
                              Expanded(
                                child: _account(
                                  accounts[_secondaryIndex],
                                  false,
                                  style,
                                ),
                              ),
                            ],
                          ),
                          Container(
                            margin: const EdgeInsets.only(top: 18),
                            padding: const EdgeInsets.all(14),
                            decoration: BoxDecoration(
                              color: warningBackground,
                              borderRadius: BorderRadius.circular(8),
                            ),
                            child: Text(
                              '确认后，次账号的储值本金、赠送金、积分、门店钱包、优惠券及历史归属将按现有合并规则转入主账号；次账号资产清空并释放手机号。请核对主次账号，此操作不可一键撤销。',
                              style: style.copyWith(
                                fontSize: 13,
                                color: warning,
                              ),
                            ),
                          ),
                          if (_error != null)
                            Container(
                              margin: const EdgeInsets.only(top: 14),
                              padding: const EdgeInsets.all(12),
                              decoration: BoxDecoration(
                                border: Border.all(color: colors.danger),
                                borderRadius: BorderRadius.circular(8),
                              ),
                              child: Text(
                                _error!,
                                style: style.copyWith(
                                  fontSize: 13,
                                  color: colors.danger,
                                ),
                              ),
                            ),
                        ],
                      ),
                    ),
                  ),
                ),
                Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 24,
                    vertical: 16,
                  ),
                  decoration: BoxDecoration(
                    border: Border(top: BorderSide(color: colors.border)),
                  ),
                  child: Row(
                    mainAxisAlignment: MainAxisAlignment.end,
                    children: [
                      OutlinedButton(
                        style: buttonStyle,
                        onPressed: _submitting ? null : _cancelIfIdle,
                        child: const Text('取消'),
                      ),
                      const SizedBox(width: 12),
                      FilledButton(
                        style: FilledButton.styleFrom(
                          minimumSize: const Size(0, 44),
                          backgroundColor: colors.ink,
                          foregroundColor: colors.surface,
                          padding: const EdgeInsets.symmetric(
                            horizontal: 16,
                            vertical: 9,
                          ),
                          textStyle: style.copyWith(
                            fontWeight: FontWeight.w600,
                          ),
                          shape: RoundedRectangleBorder(
                            borderRadius: BorderRadius.circular(8),
                          ),
                        ),
                        onPressed: _submitting || _confirming || !_authorized
                            ? null
                            : _handleMerge,
                        child: Text(_submitting ? '合并中…' : '确认合并'),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _account(
    DuplicateMemberAccount account,
    bool primary,
    TextStyle style,
  ) {
    final colors = context.cashier;
    return Container(
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        border: Border.all(color: colors.border),
        borderRadius: BorderRadius.circular(10),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        mainAxisSize: MainAxisSize.min,
        children: [
          Wrap(
            spacing: 8,
            runSpacing: 4,
            children: [
              Text(
                primary ? '保留的主账号' : '转入的次账号',
                style: style.copyWith(fontWeight: FontWeight.w700),
              ),
              Text(
                'ID ${account.id}',
                style: style.copyWith(fontSize: 12, color: colors.inkMuted),
              ),
            ],
          ),
          const SizedBox(height: 12),
          Text(
            '储值总余额',
            style: style.copyWith(fontSize: 13, color: colors.inkMuted),
          ),
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 12),
            child: Text(
              '¥ ${account.balance.toStringAsFixed(2)}',
              style: style.copyWith(fontSize: 21, fontWeight: FontWeight.w700),
            ),
          ),
          Text(
            '本金 ¥ ${account.principalBalance?.toStringAsFixed(2) ?? '未提供'} · 赠送 ¥ ${account.giftBalance?.toStringAsFixed(2) ?? '未提供'}',
            style: style.copyWith(fontSize: 13),
          ),
          const SizedBox(height: 6),
          Text('积分 ${account.points}', style: style.copyWith(fontSize: 13)),
        ],
      ),
    );
  }
}
