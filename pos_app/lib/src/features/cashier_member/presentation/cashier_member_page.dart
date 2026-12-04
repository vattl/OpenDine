import 'package:flutter/material.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import '../../../core/admin_api_client.dart';
import '../../../core/cashier_operation_audit.dart';
import '../../auth/data/access_approval_repository.dart';
import '../../cashier_shell/presentation/cashier_approval_dialog.dart';
import '../../cashier_shell/presentation/cashier_components.dart';
import '../../cashier_shell/presentation/cashier_tokens.dart';
import '../../pos/presentation/pos_notice_dialog.dart';
import '../data/cashier_member_repository.dart';
import '../domain/cashier_member.dart';
import 'member_consumption_order_detail_dialog.dart';
import 'member_merge_dialog.dart';

/// POS 收银端 · 会员查询与服务工作台。
///
/// 遵循收银端隐私与极简操作规范：
/// 1. 不加载、不展示全店会员列表、月度经营统计；只有总部管理员能处理重复账户；
/// 2. 初始仅提供「查询会员」入口（支持手机号 / 姓名 / 会员号）；
/// 3. 只有查询并选中具体会员后，才解锁用户信息、消费记录、充值记录、
///    持有优惠券查看，以及会员充值、定向赠券、绑定当前订单等操作。
class CashierMemberPage extends StatefulWidget {
  const CashierMemberPage({
    super.key,
    required this.repository,
    this.approvalRepository,
    this.permissions = const {},
    this.canRecharge = false,
    this.canBindOrder = false,
    this.currentOrderId,
    this.currentOrderNo,
    this.currentTableNumber,
    this.currentOrderStatus,
    this.currentAccount,
    this.isSuperAdmin = false,
  });

  final CashierMemberRepository repository;
  final AccessApprovalRepository? approvalRepository;
  final Set<String> permissions;
  final bool canRecharge;
  final bool canBindOrder;
  final int? currentOrderId;
  final String? currentOrderNo;
  final String? currentTableNumber;
  final String? currentOrderStatus;
  final String? currentAccount;
  final bool isSuperAdmin;

  @override
  State<CashierMemberPage> createState() => _CashierMemberPageState();
}

enum _DetailTab { consumption, recharge, coupons }

class _CashierMemberPageState extends State<CashierMemberPage> {
  final _queryController = TextEditingController();
  final _queryFocusNode = FocusNode();

  // 查询状态
  bool _searching = false;
  bool _hasSearched = false;
  String? _searchError;
  List<CashierMemberRow> _searchMatches = const [];

  // 已解锁的当前会员状态
  CashierMemberProfile? _profile;
  List<MemberConsumptionRecord> _consumption = const [];
  List<MemberRechargeRecord> _recharges = const [];
  List<CashierUserCoupon> _memberCoupons = const [];
  List<CashierPersonaTag> _personaTags = const [];
  bool _detailLoading = false;
  String? _detailError;
  _DetailTab _activeTab = _DetailTab.consumption;

  List<DuplicateMemberGroup> _duplicates = [];
  int _governanceGeneration = 0;
  final _governanceChanges = ValueNotifier<int>(0);
  bool _duplicatesLoading = false;
  bool _governanceDenied = false;
  bool _governanceDialogOpen = false;
  // The in-flight lease follows the request, including forced dialog closure.
  bool _governanceMergeInFlight = false;
  String? _duplicatesError;
  Set<String> _permissionSnapshot = {};

  // The server currently grants HQ only to super_admin, including its existing
  // effective-permission exemption. No client permission string promotes a shop.
  bool get _canGovern => widget.isSuperAdmin && !_governanceDenied;

  bool _isGovernanceDenial(Object error) => error is ApiException &&
      ([401, 403, 4003].contains(error.code) || [401, 403].contains(error.statusCode));

  void _denyGovernance() {
    if (!mounted) return;
    setState(() {
      _governanceGeneration++;
      _duplicates = [];
      _duplicatesLoading = false;
      _duplicatesError = null;
      _governanceDenied = true;
    });
    _governanceChanges.value++;
  }

  @override
  void didUpdateWidget(covariant CashierMemberPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.repository != widget.repository || oldWidget.currentAccount != widget.currentAccount ||
        oldWidget.isSuperAdmin != widget.isSuperAdmin || !setEquals(_permissionSnapshot, widget.permissions)) {
      _permissionSnapshot = Set.of(widget.permissions);
      _governanceGeneration++;
      _duplicates = [];
      _duplicatesError = null;
      _duplicatesLoading = false;
      _governanceDenied = false;
      _governanceChanges.value++;
      if (_canGovern) _loadDuplicates();
    }
  }

  Future<void> _loadDuplicates({bool supersede = false}) async {
    if (!_canGovern || (_duplicatesLoading && !supersede)) return;
    final generation = ++_governanceGeneration;
    final repository = widget.repository;
    setState(() { _duplicatesLoading = true; _duplicatesError = null; _duplicates = []; });
    try {
      final list = await repository.loadDuplicates();
      if (!mounted || generation != _governanceGeneration || !_canGovern || repository != widget.repository) return;
      setState(() { _duplicates = list; _duplicatesLoading = false; });
    } catch (error) {
      if (!mounted || generation != _governanceGeneration || !_canGovern) return;
      if (_isGovernanceDenial(error)) { _denyGovernance(); return; }
      final detail = error is ApiException
          ? error.message.trim()
          : error is FormatException
          ? error.message.trim()
          : '';
      final msg = detail.isEmpty
          ? '暂时无法获取重复账号，请稍后重试。'
          : '暂时无法获取重复账号，请稍后重试（$detail）。';
      setState(() { _duplicates = []; _duplicatesLoading = false; _duplicatesError = msg; });
    }
  }

  bool _isCurrentGovernance(int generation) =>
      mounted && _canGovern && generation == _governanceGeneration;

  // The page owns request completion even after its dialog has been removed.
  void _governanceSubmissionChanged(bool pending) {
    if (!mounted) return;
    setState(() => _governanceMergeInFlight = pending);
    if (!pending && _canGovern) {
      _loadDuplicates(supersede: true);
      _resetToLookup();
    }
  }

  Future<void> _openGovernanceDialog() async {
    if (!_canGovern || _duplicates.isEmpty || _duplicatesLoading || _governanceDialogOpen || _governanceMergeInFlight) return;
    final generation = _governanceGeneration;
    final group = _duplicates.first;
    final repository = widget.repository;
    _governanceDialogOpen = true;
    try {
      await showDialog<bool>(context: context, builder: (context) => MemberMergeDialog(
        group: group, repository: repository,
        authorizationChanges: _governanceChanges,
        isAuthorized: () => _isCurrentGovernance(generation),
        onDenied: _denyGovernance,
        onSubmissionChanged: _governanceSubmissionChanged,
      ));
    } finally { _governanceDialogOpen = false; }
  }

  @override
  void initState() {
    super.initState();
    _permissionSnapshot = Set.of(widget.permissions);
    _loadDuplicates();
  }

  // 手机号脱敏状态（按会员手机号记录已解锁明文集合）
  final Set<String> _unmaskedPhones = <String>{};

  @override
  void dispose() {
    _governanceGeneration++;
    _governanceChanges.value++;
    _governanceChanges.dispose();
    _queryController.dispose();
    _queryFocusNode.dispose();
    super.dispose();
  }

  bool get _hasDirectPhoneViewPermission =>
      widget.isSuperAdmin ||
      widget.permissions.contains('user:phone:view') ||
      widget.permissions.contains('user:view') ||
      widget.permissions.contains('admin:super') ||
      widget.permissions.contains('admin:manage');

  bool get _canGrantCoupon =>
      widget.isSuperAdmin ||
      widget.permissions.contains('coupon:manage') ||
      widget.permissions.contains('cashier:operate');

  bool _isPhoneUnmasked(String phone) => _unmaskedPhones.contains(phone);

  String _maskPhone(String phone) {
    final trimmed = phone.trim();
    if (trimmed.length >= 7) {
      return '${trimmed.substring(0, 3)}****${trimmed.substring(trimmed.length - 4)}';
    }
    return trimmed;
  }

  Future<void> _togglePhoneMask(String phone) async {
    final trimmed = phone.trim();
    if (trimmed.isEmpty) return;
    if (_isPhoneUnmasked(trimmed)) {
      setState(() => _unmaskedPhones.remove(trimmed));
      return;
    }
    if (!_hasDirectPhoneViewPermission && widget.approvalRepository != null) {
      final grant = await showCashierApprovalDialog(
        context,
        repository: widget.approvalRepository!,
        currentAccount: widget.currentAccount,
        request: CashierApprovalRequest(
          title: '查看会员隐私信息审批',
          permission: 'user:phone:view',
          permissionLabel: '查看会员完整手机号',
          bizType: 'member_phone_unmask',
          bizId: _maskPhone(trimmed),
        ),
      );
      if (grant == null || !mounted) return;
    }
    setState(() => _unmaskedPhones.add(trimmed));
    CashierOperationAuditStore.instance.record(
      CashierOperationAuditDraft(
        module: 'member',
        action: 'unmask_phone',
        result: 'success',
        targetType: 'member',
        targetId: _maskPhone(trimmed),
      ),
    );
  }

  Future<void> _copyPhone(String phone) async {
    final trimmed = phone.trim();
    if (trimmed.isEmpty) return;
    if (!_isPhoneUnmasked(trimmed) && !_hasDirectPhoneViewPermission) {
      if (widget.approvalRepository != null) {
        final grant = await showCashierApprovalDialog(
          context,
          repository: widget.approvalRepository!,
          currentAccount: widget.currentAccount,
          request: CashierApprovalRequest(
            title: '查看会员隐私信息审批',
            permission: 'user:phone:view',
            permissionLabel: '复制会员完整手机号',
            bizType: 'member_phone_copy',
            bizId: _maskPhone(trimmed),
          ),
        );
        if (grant == null || !mounted) return;
      }
      if (mounted) {
        setState(() => _unmaskedPhones.add(trimmed));
      }
    }
    await Clipboard.setData(ClipboardData(text: trimmed));
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(
        content: Text('手机号已复制到剪贴板'),
        duration: Duration(seconds: 2),
      ),
    );
  }

  Future<void> _searchMember() async {
    final raw = _queryController.text.trim();
    if (raw.isEmpty) {
      setState(() {
        _searchError = '请输入会员手机号、姓名或会员号后再查询';
        _hasSearched = false;
        _searchMatches = const [];
      });
      return;
    }

    setState(() {
      _searching = true;
      _hasSearched = true;
      _searchError = null;
    });

    try {
      final isExactPhone = RegExp(r'^1\d{10}$').hasMatch(raw);
      final paged = await widget.repository.loadMembers(
        page: 1,
        pageSize: 20,
        query: raw,
        phone: isExactPhone ? raw : '',
      );
      if (!mounted) return;

      if (paged.rows.isEmpty) {
        if (isExactPhone) {
          // 精确手机号兜底查 profile
          try {
            await _loadMemberWorkspace(raw);
            if (mounted) {
              setState(() => _searching = false);
            }
            return;
          } catch (_) {}
        }
        setState(() {
          _searching = false;
          _searchMatches = const [];
          _searchError = '未找到匹配的会员，请核对手机号或姓名后重试';
        });
        return;
      }

      if (paged.rows.length == 1) {
        final target = paged.rows.first;
        setState(() {
          _searching = false;
          _searchMatches = const [];
        });
        await _loadMemberWorkspace(target.phone);
        return;
      }

      setState(() {
        _searching = false;
        _searchMatches = paged.rows;
        _profile = null;
      });
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _searching = false;
        _searchMatches = const [];
        _searchError = _message(error);
      });
    }
  }

  Future<void> _loadMemberWorkspace(String phone) async {
    final cleanPhone = phone.trim();
    if (cleanPhone.isEmpty) {
      setState(() => _detailError = '该会员未绑定手机号，无法加载完整档案');
      return;
    }
    setState(() {
      _detailLoading = true;
      _detailError = null;
      _searchMatches = const [];
    });

    try {
      final profileFuture = widget.repository.loadProfile(cleanPhone);
      final consumptionFuture = widget.repository.loadConsumption(cleanPhone);
      final rechargeFuture = widget.repository.loadRecharges(cleanPhone);

      final profile = await profileFuture;
      final consumption = await consumptionFuture;
      final recharges = await rechargeFuture;

      List<CashierPersonaTag> tags = const [];
      try {
        tags = await widget.repository.loadPersonaTags(
          phone: cleanPhone,
          memberId: profile.member.id,
        );
      } catch (_) {}

      List<CashierUserCoupon> coupons = const [];
      if (profile.member.hasOpenid) {
        try {
          coupons = await widget.repository.loadMemberCoupons(
            openid: profile.member.openid!,
          );
        } catch (_) {}
      }

      if (!mounted) return;
      setState(() {
        _profile = profile;
        _consumption = consumption;
        _recharges = recharges;
        _personaTags = tags;
        _memberCoupons = coupons;
        _detailLoading = false;
      });
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _detailLoading = false;
        _detailError = _message(error);
      });
    }
  }

  void _resetToLookup() {
    setState(() {
      _queryController.clear();
      _searching = false;
      _hasSearched = false;
      _searchError = null;
      _searchMatches = const [];
      _profile = null;
      _consumption = const [];
      _recharges = const [];
      _memberCoupons = const [];
      _personaTags = const [];
      _detailLoading = false;
      _detailError = null;
      _activeTab = _DetailTab.consumption;
    });
    _queryFocusNode.requestFocus();
  }

  Future<void> _openRecharge() async {
    final profile = _profile;
    if (profile == null) return;
    String? approvalToken;
    if (!widget.canRecharge) {
      if (widget.approvalRepository == null) {
        await showPosNotice(
          context,
          title: '权限不足',
          message: '当前账号无会员充值权限（user:points）',
        );
        return;
      }
      final grant = await showCashierApprovalDialog(
        context,
        repository: widget.approvalRepository!,
        currentAccount: widget.currentAccount,
        request: CashierApprovalRequest(
          title: '会员充值权限审批',
          permission: 'user:points',
          permissionLabel: '为会员 ${profile.member.name} 办理储值充值',
          bizType: 'member_recharge',
          bizId: _maskPhone(profile.member.phone),
        ),
      );
      if (grant == null || !mounted) return;
      approvalToken = grant.approvalToken;
    }

    final ok = await showDialog<bool>(
      context: context,
      barrierDismissible: false,
      builder: (context) => _RechargeDialog(
        repository: widget.repository,
        member: profile.member,
        approvalToken: approvalToken,
      ),
    );
    if (ok == true && mounted) {
      await _loadMemberWorkspace(profile.member.phone);
    }
  }

  Future<void> _openTargetedCouponGrant() async {
    final profile = _profile;
    if (profile == null) return;
    if (!_canGrantCoupon) {
      await showPosNotice(
        context,
        title: '权限不足',
        message: '当前账号无赠券权限（coupon:manage）',
      );
      return;
    }

    final granted = await showDialog<bool>(
      context: context,
      barrierDismissible: false,
      builder: (context) => _TargetedCouponGrantDialog(
        repository: widget.repository,
        member: profile.member,
      ),
    );
    if (granted == true && mounted) {
      await _loadMemberWorkspace(profile.member.phone);
    }
  }

  Future<void> _openBindOrder() async {
    final profile = _profile;
    final orderId = widget.currentOrderId;
    if (profile == null || orderId == null) return;

    final bound = await showDialog<bool>(
      context: context,
      barrierDismissible: false,
      builder: (context) => _BindOrderDialog(
        repository: widget.repository,
        member: profile.member,
        orderId: orderId,
        orderNo: widget.currentOrderNo ?? '#$orderId',
        tableNumber: widget.currentTableNumber ?? '',
      ),
    );
    if (bound == true && mounted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已将 ${profile.member.name} 绑定至当前订单')),
      );
      await _loadMemberWorkspace(profile.member.phone);
    }
  }

  Future<void> _openConsumptionDetail(MemberConsumptionRecord record) async {
    await showDialog<void>(
      context: context,
      builder: (context) => MemberConsumptionOrderDetailDialog(
        repository: widget.repository,
        record: record,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final theme = context.cashier;
    return Container(
      color: theme.canvas,
      padding: const EdgeInsets.all(20),
      child: _profile != null || _detailLoading
          ? _buildWorkspaceStage(theme)
          : _buildLookupStage(theme),
    );
  }

  Widget _buildDuplicateWarningBanner() {
    final colors = context.cashier;
    final dark = Theme.of(context).brightness == Brightness.dark;
    final warning = dark ? const Color(0xfffcd34d) : const Color(0xff92400e);
    final warningBackground = dark ? const Color(0xff302510) : const Color(0xfffffbeb);
    final failed = _governanceDenied || _duplicatesError != null;
    final empty = !_duplicatesLoading && !failed && _duplicates.isEmpty;
    final foreground = failed ? colors.danger : empty ? colors.inkMuted : warning;
    final message = _governanceDenied ? '当前账号无会员治理权限，请联系总部管理员。'
        : _duplicatesError ?? (_duplicatesLoading ? '正在查询重复账号…'
        : empty ? '总部会员治理：当前未发现重复手机号账号。' : '发现 ${_duplicates.length} 组重复手机号账号，请核对后处理。');
    return Container(
      key: const Key('member-governance-status'),
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
      decoration: BoxDecoration(color: failed ? colors.dangerBackground : empty ? colors.surface : warningBackground,
        borderRadius: BorderRadius.circular(8), border: Border.all(color: empty ? colors.border : failed ? foreground : const Color(0xffd6aa54))),
      child: LayoutBuilder(builder: (context, constraints) {
        final text = Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          if (!empty) Text(_governanceDenied ? '会员治理权限已失效' : failed ? '会员治理加载失败' : '重复账号治理 · 总部',
            style: TextStyle(fontSize: 15, height: 1.5, fontWeight: FontWeight.w600, color: foreground)),
          Text(message, style: TextStyle(fontSize: 13, height: 1.5, color: foreground)),
        ]);
        final action = _canGovern && !_duplicatesLoading && !empty
            ? OutlinedButton(onPressed: _governanceMergeInFlight ? null : failed ? _loadDuplicates : _openGovernanceDialog,
              style: OutlinedButton.styleFrom(foregroundColor: foreground, minimumSize: const Size(0,44),
                side: BorderSide(color:foreground), shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
                padding: const EdgeInsets.symmetric(horizontal:16,vertical:9)),
              child: Text(failed ? '重新加载' : '处理重复账号')) : null;
        if (constraints.maxWidth < 650) return Column(crossAxisAlignment: CrossAxisAlignment.start,
          children:[text, if(action!=null) ...[const SizedBox(height:12),action]]);
        return Row(children:[Expanded(child:text),if(action!=null) ...[const SizedBox(width:16),action]]);
      }),
    );
  }

  Widget _buildLookupStage(CashierTokens theme) {
    return Center(
      child: SingleChildScrollView(
        child: Container(
          width: 680,
          padding: const EdgeInsets.all(36),
          decoration: BoxDecoration(
            color: theme.surface,
            borderRadius: BorderRadius.circular(16),
            border: Border.all(color: theme.border),
            boxShadow: [
              BoxShadow(
                color: Colors.black.withValues(alpha: 0.04),
                blurRadius: 20,
                offset: const Offset(0, 6),
              ),
            ],
          ),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              if (widget.isSuperAdmin) ...[
                _buildDuplicateWarningBanner(),
                const SizedBox(height: 16),
              ],
              Container(
                width: 64,
                height: 64,
                decoration: BoxDecoration(
                  color: theme.selectedBackground,
                  borderRadius: BorderRadius.circular(16),
                ),
                child: Icon(Icons.person_search, size: 32, color: theme.selected),
              ),
              const SizedBox(height: 16),
              Text(
                '查询会员后开始操作',
                style: TextStyle(
                  fontSize: 22,
                  fontWeight: FontWeight.w700,
                  color: theme.ink,
                ),
              ),
              const SizedBox(height: 8),
              Text(
                '为保护门店会员数据隐私，收银端不展示全量用户列表与经营统计。\n请输入会员手机号、姓名或会员号查询，查到后即可办理充值、赠券、查看流水等业务。',
                textAlign: TextAlign.center,
                style: TextStyle(
                  fontSize: 13,
                  height: 1.6,
                  color: theme.inkMuted,
                ),
              ),
              const SizedBox(height: 24),
              Row(
                children: [
                  Expanded(
                    child: TextField(
                      key: const Key('member-lookup-input'),
                      controller: _queryController,
                      focusNode: _queryFocusNode,
                      textInputAction: TextInputAction.search,
                      onSubmitted: (_) => _searchMember(),
                      decoration: InputDecoration(
                        hintText: '请输入会员手机号、姓名或会员号',
                        prefixIcon: const Icon(Icons.search),
                        suffixIcon: _queryController.text.isNotEmpty
                            ? IconButton(
                                icon: const Icon(Icons.clear),
                                onPressed: () {
                                  _queryController.clear();
                                  setState(() {
                                    _searchError = null;
                                    _searchMatches = const [];
                                    _hasSearched = false;
                                  });
                                },
                              )
                            : null,
                        border: OutlineInputBorder(
                          borderRadius: BorderRadius.circular(10),
                        ),
                        contentPadding: const EdgeInsets.symmetric(
                          horizontal: 16,
                          vertical: 14,
                        ),
                      ),
                      onChanged: (_) => setState(() {}),
                    ),
                  ),
                  const SizedBox(width: 12),
                  SizedBox(
                    height: 48,
                    child: ElevatedButton.icon(
                      key: const Key('member-lookup-submit-btn'),
                      onPressed: _searching ? null : _searchMember,
                      icon: _searching
                          ? const SizedBox(
                              width: 16,
                              height: 16,
                              child: CircularProgressIndicator(
                                strokeWidth: 2,
                                color: Colors.white,
                              ),
                            )
                          : const Icon(Icons.search),
                      label: Text(_searching ? '查询中...' : '查询会员'),
                      style: ElevatedButton.styleFrom(
                        backgroundColor: theme.selected,
                        foregroundColor: Colors.white,
                        padding: const EdgeInsets.symmetric(horizontal: 24),
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(10),
                        ),
                      ),
                    ),
                  ),
                ],
              ),
              if (_searchError != null) ...[
                const SizedBox(height: 14),
                Container(
                  padding:
                      const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                  decoration: BoxDecoration(
                    color: theme.warningBackground,
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(
                      color: theme.warning.withValues(alpha: 0.3),
                    ),
                  ),
                  child: Row(
                    children: [
                      Icon(Icons.info_outline, size: 18, color: theme.warning),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          _searchError!,
                          style: TextStyle(fontSize: 13, color: theme.warning),
                        ),
                      ),
                    ],
                  ),
                ),
              ],
              if (_searchMatches.isNotEmpty) ...[
                const SizedBox(height: 18),
                Container(
                  decoration: BoxDecoration(
                    border: Border.all(color: theme.border),
                    borderRadius: BorderRadius.circular(10),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      Container(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 14,
                          vertical: 10,
                        ),
                        decoration: BoxDecoration(
                          color: theme.canvas,
                          borderRadius: const BorderRadius.vertical(
                            top: Radius.circular(10),
                          ),
                        ),
                        child: Text(
                          '共匹配到 ${_searchMatches.length} 位会员，请选择要操作的一位：',
                          style: TextStyle(
                            fontSize: 12,
                            fontWeight: FontWeight.w600,
                            color: theme.inkMuted,
                          ),
                        ),
                      ),
                      ConstrainedBox(
                        constraints: const BoxConstraints(maxHeight: 240),
                        child: ListView.separated(
                          shrinkWrap: true,
                          itemCount: _searchMatches.length,
                          separatorBuilder: (_, __) =>
                              Divider(height: 1, color: theme.border),
                          itemBuilder: (context, index) {
                            final row = _searchMatches[index];
                            return ListTile(
                              onTap: () => _loadMemberWorkspace(row.phone),
                              leading: _AvatarBadge(name: row.name, size: 36),
                              title: Row(
                                children: [
                                  Text(
                                    row.name,
                                    style: const TextStyle(
                                      fontWeight: FontWeight.w600,
                                    ),
                                  ),
                                  const SizedBox(width: 8),
                                  _LevelBadge(level: row.level),
                                ],
                              ),
                              subtitle: Text(
                                '手机号：${_maskPhone(row.phone)} · 积分 ${row.points}',
                                style: TextStyle(
                                  fontSize: 12,
                                  color: theme.inkMuted,
                                ),
                              ),
                              trailing: Row(
                                mainAxisSize: MainAxisSize.min,
                                children: [
                                  Text(
                                    '余额 ${_money(row.balance)}',
                                    style: TextStyle(
                                      fontWeight: FontWeight.w700,
                                      color: theme.selected,
                                    ),
                                  ),
                                  const SizedBox(width: 6),
                                  Icon(Icons.chevron_right,
                                      color: theme.inkMuted),
                                ],
                              ),
                            );
                          },
                        ),
                      ),
                    ],
                  ),
                ),
              ],
              if (!_hasSearched || _searchMatches.isEmpty) ...[
                const SizedBox(height: 24),
                Divider(height: 1, color: theme.border),
                const SizedBox(height: 20),
                Row(
                  children: [
                    _LockedCapabilityTile(
                      icon: Icons.badge_outlined,
                      title: '用户信息',
                      subtitle: '查后解锁资料与标签',
                      theme: theme,
                    ),
                    const SizedBox(width: 10),
                    _LockedCapabilityTile(
                      icon: Icons.receipt_long_outlined,
                      title: '消费与充值记录',
                      subtitle: '查后解锁历史流水',
                      theme: theme,
                    ),
                    const SizedBox(width: 10),
                    _LockedCapabilityTile(
                      icon: Icons.account_balance_wallet_outlined,
                      title: '会员充值',
                      subtitle: '查后解锁储值办理',
                      theme: theme,
                    ),
                    const SizedBox(width: 10),
                    _LockedCapabilityTile(
                      icon: Icons.confirmation_number_outlined,
                      title: '定向赠券',
                      subtitle: '查后解锁单人发券',
                      theme: theme,
                    ),
                  ],
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildWorkspaceStage(CashierTokens theme) {
    if (_detailLoading) {
      return const Center(child: CircularProgressIndicator());
    }
    if (_detailError != null) {
      return Center(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(Icons.error_outline, size: 48, color: theme.danger),
            const SizedBox(height: 12),
            Text(_detailError!, style: TextStyle(color: theme.danger)),
            const SizedBox(height: 16),
            ElevatedButton(
              onPressed: _resetToLookup,
              child: const Text('返回重新查询'),
            ),
          ],
        ),
      );
    }

    final profile = _profile!;
    final member = profile.member;
    final unmasked = _isPhoneUnmasked(member.phone);
    final displayPhone = unmasked ? member.phone : _maskPhone(member.phone);
    final mergedTags = <String>{
      ...profile.tags,
      ..._personaTags.map((t) => t.label),
    }.where((e) => e.trim().isNotEmpty).toList(growable: false);

    final usableCouponCount = profile.availableCouponCount ??
        _memberCoupons.where((c) => c.status == 0).length;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // 顶部快捷切换栏
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
          decoration: BoxDecoration(
            color: theme.surface,
            borderRadius: BorderRadius.circular(10),
            border: Border.all(color: theme.border),
          ),
          child: Row(
            children: [
              Expanded(
                child: TextField(
                  key: const Key('member-workspace-search-input'),
                  controller: _queryController,
                  onSubmitted: (_) => _searchMember(),
                  decoration: InputDecoration(
                    hintText: '输入新手机号或姓名切换会员',
                    prefixIcon: const Icon(Icons.search, size: 20),
                    isDense: true,
                    border: OutlineInputBorder(
                      borderRadius: BorderRadius.circular(8),
                    ),
                  ),
                ),
              ),
              const SizedBox(width: 10),
              ElevatedButton(
                onPressed: _searching ? null : _searchMember,
                style: ElevatedButton.styleFrom(
                  backgroundColor: theme.selected,
                  foregroundColor: Colors.white,
                  minimumSize: const Size(96, 40),
                ),
                child: const Text('重新查询'),
              ),
              const SizedBox(width: 8),
              OutlinedButton.icon(
                key: const Key('member-reset-lookup-btn'),
                onPressed: _resetToLookup,
                icon: const Icon(Icons.close, size: 16),
                label: const Text('清空返回查询入口'),
                style: OutlinedButton.styleFrom(
                  minimumSize: const Size(140, 40),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 14),

        // 会员核心信息卡片
        Container(
          padding: const EdgeInsets.all(20),
          decoration: BoxDecoration(
            color: theme.surface,
            borderRadius: BorderRadius.circular(12),
            border: Border.all(color: theme.border),
          ),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              Expanded(
                flex: 5,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        _AvatarBadge(name: member.name, size: 52),
                        const SizedBox(width: 14),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Row(
                                children: [
                                  Text(
                                    member.name,
                                    style: TextStyle(
                                      fontSize: 20,
                                      fontWeight: FontWeight.w700,
                                      color: theme.ink,
                                    ),
                                  ),
                                  const SizedBox(width: 8),
                                  _LevelBadge(level: member.level),
                                  const SizedBox(width: 8),
                                  Container(
                                    padding: const EdgeInsets.symmetric(
                                      horizontal: 8,
                                      vertical: 2,
                                    ),
                                    decoration: BoxDecoration(
                                      color: member.hasOpenid
                                          ? theme.successBackground
                                          : theme.canvas,
                                      borderRadius: BorderRadius.circular(6),
                                    ),
                                    child: Text(
                                      member.hasOpenid ? '已绑定微信' : '未绑定微信',
                                      style: TextStyle(
                                        fontSize: 11,
                                        color: member.hasOpenid
                                            ? theme.success
                                            : theme.inkMuted,
                                      ),
                                    ),
                                  ),
                                ],
                              ),
                              const SizedBox(height: 6),
                              Row(
                                children: [
                                  Text(
                                    displayPhone,
                                    key: const Key('member-detail-phone-text'),
                                    style: TextStyle(
                                      fontSize: 14,
                                      color: theme.inkMuted,
                                      fontWeight: FontWeight.w500,
                                    ),
                                  ),
                                  const SizedBox(width: 4),
                                  IconButton(
                                    key: const Key(
                                      'member-detail-toggle-phone-mask-btn',
                                    ),
                                    tooltip: unmasked ? '隐藏手机号' : '查看完整手机号',
                                    icon: Icon(
                                      unmasked
                                          ? Icons.visibility_outlined
                                          : Icons.visibility_off_outlined,
                                      size: 18,
                                      color: theme.selected,
                                    ),
                                    constraints: const BoxConstraints(),
                                    padding: const EdgeInsets.all(4),
                                    onPressed: () =>
                                        _togglePhoneMask(member.phone),
                                  ),
                                  IconButton(
                                    key: const Key(
                                      'member-detail-copy-phone-btn',
                                    ),
                                    tooltip: '复制手机号',
                                    icon: Icon(
                                      Icons.copy_outlined,
                                      size: 16,
                                      color: theme.inkMuted,
                                    ),
                                    constraints: const BoxConstraints(),
                                    padding: const EdgeInsets.all(4),
                                    onPressed: () => _copyPhone(member.phone),
                                  ),
                                  if (member.birthday?.isNotEmpty == true) ...[
                                    const SizedBox(width: 10),
                                    Text(
                                      '生日 ${member.birthday}',
                                      style: TextStyle(
                                        fontSize: 12,
                                        color: theme.inkMuted,
                                      ),
                                    ),
                                  ],
                                ],
                              ),
                            ],
                          ),
                        ),
                      ],
                    ),
                    if (mergedTags.isNotEmpty) ...[
                      const SizedBox(height: 12),
                      Wrap(
                        spacing: 6,
                        runSpacing: 6,
                        children: [
                          for (final tag in mergedTags.take(6))
                            Container(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 10,
                                vertical: 4,
                              ),
                              decoration: BoxDecoration(
                                color: theme.selectedBackground,
                                borderRadius: BorderRadius.circular(6),
                              ),
                              child: Text(
                                tag,
                                style: TextStyle(
                                  fontSize: 12,
                                  color: theme.selected,
                                  fontWeight: FontWeight.w500,
                                ),
                              ),
                            ),
                        ],
                      ),
                    ],
                  ],
                ),
              ),
              const SizedBox(width: 20),
              Expanded(
                flex: 7,
                child: Row(
                  children: [
                    _KpiCard(
                      label: '储值余额',
                      value: _money(member.balance),
                      sub: '账户可用储值',
                      highlight: true,
                      theme: theme,
                    ),
                    const SizedBox(width: 10),
                    _KpiCard(
                      label: '可用积分',
                      value: '${member.points}',
                      sub: 'ID #${member.id}',
                      theme: theme,
                    ),
                    const SizedBox(width: 10),
                    _KpiCard(
                      label: '可用优惠券',
                      value: '$usableCouponCount 张',
                      sub: member.hasOpenid ? '可查看明细' : '未绑微信',
                      theme: theme,
                    ),
                    const SizedBox(width: 10),
                    _KpiCard(
                      label: '累计消费',
                      value: _money(profile.consumeAmount ?? profile.totalAmount),
                      sub:
                          '${profile.orderCount} 笔 · 均价 ${_money(profile.avgOrderValue)}',
                      theme: theme,
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 12),

        // 下一步操作区
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 12),
          decoration: BoxDecoration(
            color: theme.surface,
            borderRadius: BorderRadius.circular(10),
            border: Border.all(color: theme.border),
          ),
          child: Row(
            children: [
              Text(
                '当前会员可执行操作：',
                style: TextStyle(
                  fontSize: 13,
                  fontWeight: FontWeight.w600,
                  color: theme.inkMuted,
                ),
              ),
              const Spacer(),
              ElevatedButton.icon(
                key: const Key('member-action-recharge-btn'),
                onPressed: _openRecharge,
                icon: const Icon(Icons.account_balance_wallet, size: 18),
                label: const Text('会员充值'),
                style: ElevatedButton.styleFrom(
                  backgroundColor: theme.selected,
                  foregroundColor: Colors.white,
                  minimumSize: const Size(116, 40),
                ),
              ),
              const SizedBox(width: 10),
              ElevatedButton.icon(
                key: const Key('member-action-grant-coupon-btn'),
                onPressed: _openTargetedCouponGrant,
                icon: const Icon(Icons.confirmation_number, size: 18),
                label: const Text('定向赠券'),
                style: ElevatedButton.styleFrom(
                  backgroundColor: theme.success,
                  foregroundColor: Colors.white,
                  minimumSize: const Size(116, 40),
                ),
              ),
              if (widget.canBindOrder && widget.currentOrderId != null) ...[
                const SizedBox(width: 10),
                OutlinedButton.icon(
                  key: const Key('member-action-bind-order-btn'),
                  onPressed: _openBindOrder,
                  icon: const Icon(Icons.link, size: 18),
                  label: Text(
                    '绑定订单 (${widget.currentTableNumber?.isNotEmpty == true ? widget.currentTableNumber : widget.currentOrderNo ?? '#${widget.currentOrderId}'})',
                  ),
                  style: OutlinedButton.styleFrom(
                    minimumSize: const Size(130, 40),
                  ),
                ),
              ],
              const SizedBox(width: 10),
              OutlinedButton.icon(
                onPressed: () => _loadMemberWorkspace(member.phone),
                icon: const Icon(Icons.refresh, size: 18),
                label: const Text('刷新数据'),
                style: OutlinedButton.styleFrom(
                  minimumSize: const Size(100, 40),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 12),

        // 明细选项卡
        Expanded(
          child: Container(
            decoration: BoxDecoration(
              color: theme.surface,
              borderRadius: BorderRadius.circular(12),
              border: Border.all(color: theme.border),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 16),
                  decoration: BoxDecoration(
                    color: theme.canvas,
                    borderRadius: const BorderRadius.vertical(
                      top: Radius.circular(12),
                    ),
                    border: Border(bottom: BorderSide(color: theme.border)),
                  ),
                  child: Row(
                    children: [
                      _TabButton(
                        key: const Key('member-tab-consumption'),
                        label: '消费记录 (${_consumption.length})',
                        active: _activeTab == _DetailTab.consumption,
                        theme: theme,
                        onTap: () =>
                            setState(() => _activeTab = _DetailTab.consumption),
                      ),
                      _TabButton(
                        key: const Key('member-tab-recharge'),
                        label: '充值记录 (${_recharges.length})',
                        active: _activeTab == _DetailTab.recharge,
                        theme: theme,
                        onTap: () =>
                            setState(() => _activeTab = _DetailTab.recharge),
                      ),
                      _TabButton(
                        key: const Key('member-tab-coupons'),
                        label: '持有优惠券 (${_memberCoupons.length})',
                        active: _activeTab == _DetailTab.coupons,
                        theme: theme,
                        onTap: () =>
                            setState(() => _activeTab = _DetailTab.coupons),
                      ),
                    ],
                  ),
                ),
                Expanded(child: _buildActiveTabBody(theme, member)),
              ],
            ),
          ),
        ),
      ],
    );
  }

  Widget _buildActiveTabBody(CashierTokens theme, CashierMember member) {
    switch (_activeTab) {
      case _DetailTab.consumption:
        if (_consumption.isEmpty) {
          return _EmptyRecords(message: '该会员暂无消费记录', theme: theme);
        }
        return Column(
          children: [
            _RecordHeaderRow(
              theme: theme,
              columns: const [
                ('订单号', 3),
                ('消费时间', 3),
                ('桌台 / 类型', 2),
                ('支付方式', 2),
                ('实付金额', 2),
                ('操作', 2),
              ],
            ),
            Expanded(
              child: ListView.separated(
                itemCount: _consumption.length,
                separatorBuilder: (_, __) =>
                    Divider(height: 1, color: theme.border),
                itemBuilder: (context, index) {
                  final rec = _consumption[index];
                  return Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 16,
                      vertical: 12,
                    ),
                    child: Row(
                      children: [
                        Expanded(
                          flex: 3,
                          child: Text(
                            rec.orderNo,
                            style: const TextStyle(fontWeight: FontWeight.w500),
                          ),
                        ),
                        Expanded(
                          flex: 3,
                          child: Text(
                            rec.paidAt,
                            style: TextStyle(color: theme.inkMuted),
                          ),
                        ),
                        Expanded(
                          flex: 2,
                          child: Text(
                            rec.tableNumber.isNotEmpty
                                ? '${rec.tableNumber}${rec.orderType.isNotEmpty ? '（${rec.orderType}）' : ''}'
                                : (rec.orderType.isNotEmpty
                                    ? rec.orderType
                                    : '-'),
                          ),
                        ),
                        Expanded(
                          flex: 2,
                          child: Text(rec.paymentMethod),
                        ),
                        Expanded(
                          flex: 2,
                          child: Text(
                            _money(rec.amount),
                            style: const TextStyle(fontWeight: FontWeight.w700),
                          ),
                        ),
                        Expanded(
                          flex: 2,
                          child: Align(
                            alignment: Alignment.centerLeft,
                            child: TextButton(
                              onPressed: () => _openConsumptionDetail(rec),
                              child: const Text('查看菜品明细'),
                            ),
                          ),
                        ),
                      ],
                    ),
                  );
                },
              ),
            ),
          ],
        );

      case _DetailTab.recharge:
        if (_recharges.isEmpty) {
          return _EmptyRecords(message: '该会员暂无充值记录', theme: theme);
        }
        return Column(
          children: [
            _RecordHeaderRow(
              theme: theme,
              columns: const [
                ('充值时间', 3),
                ('充值单号', 3),
                ('充值渠道', 2),
                ('充值本金', 2),
                ('赠送金额', 2),
                ('合计到账', 2),
                ('状态', 2),
              ],
            ),
            Expanded(
              child: ListView.separated(
                itemCount: _recharges.length,
                separatorBuilder: (_, __) =>
                    Divider(height: 1, color: theme.border),
                itemBuilder: (context, index) {
                  final rec = _recharges[index];
                  final isDeduct = rec.isDeduct;
                  final statusInfo = _localizedRechargeStatus(rec.status, theme);
                  final channelText = isDeduct
                      ? '余额扣减'
                      : _rechargeChannelWithMethod(
                          rec.channel,
                          rec.paymentMethod,
                        );
                  return Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 16,
                      vertical: 12,
                    ),
                    child: Row(
                      children: [
                        Expanded(flex: 3, child: Text(rec.createdAt)),
                        Expanded(
                          flex: 3,
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Text(
                                rec.orderNo.isEmpty ? '-' : rec.orderNo,
                                style: TextStyle(color: theme.inkMuted),
                              ),
                              if (rec.remark.isNotEmpty)
                                Text(
                                  rec.remark,
                                  style: TextStyle(
                                    fontSize: 12,
                                    color: isDeduct
                                        ? theme.danger
                                        : theme.inkMuted,
                                  ),
                                  overflow: TextOverflow.ellipsis,
                                ),
                            ],
                          ),
                        ),
                        Expanded(
                          flex: 2,
                          child: Text(
                            channelText,
                            style: isDeduct
                                ? TextStyle(
                                    color: theme.danger,
                                    fontWeight: FontWeight.w700,
                                  )
                                : null,
                          ),
                        ),
                        Expanded(
                          flex: 2,
                          child: Text(
                            isDeduct
                                ? '-${_money(rec.principalAmount.abs())}'
                                : _money(rec.principalAmount),
                            style: isDeduct
                                ? TextStyle(color: theme.danger)
                                : null,
                          ),
                        ),
                        Expanded(
                          flex: 2,
                          child: Text(_money(rec.giftAmount)),
                        ),
                        Expanded(
                          flex: 2,
                          child: Text(
                            isDeduct
                                ? '-${_money(rec.totalAmount.abs())}'
                                : _money(rec.totalAmount),
                            style: TextStyle(
                              fontWeight: FontWeight.w700,
                              color: isDeduct ? theme.danger : null,
                            ),
                          ),
                        ),
                        Expanded(
                          flex: 2,
                          child: Align(
                            alignment: Alignment.centerLeft,
                            child: Container(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 8,
                                vertical: 3,
                              ),
                              decoration: BoxDecoration(
                                color: statusInfo.$2,
                                borderRadius: BorderRadius.circular(6),
                              ),
                              child: Text(
                                statusInfo.$1,
                                style: TextStyle(
                                  fontSize: 12,
                                  color: statusInfo.$3,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                            ),
                          ),
                        ),
                      ],
                    ),
                  );
                },
              ),
            ),
          ],
        );

      case _DetailTab.coupons:
        if (!member.hasOpenid) {
          return _EmptyRecords(
            message: '该会员未绑定微信 OpenID，暂无法查询微信卡券明细',
            theme: theme,
          );
        }
        if (_memberCoupons.isEmpty) {
          return _EmptyRecords(message: '该会员暂无优惠券记录', theme: theme);
        }
        return Column(
          children: [
            _RecordHeaderRow(
              theme: theme,
              columns: const [
                ('优惠券名称', 3),
                ('优惠/门槛', 3),
                ('领取时间', 2),
                ('有效期至', 2),
                ('状态', 2),
              ],
            ),
            Expanded(
              child: ListView.separated(
                itemCount: _memberCoupons.length,
                separatorBuilder: (_, __) =>
                    Divider(height: 1, color: theme.border),
                itemBuilder: (context, index) {
                  final c = _memberCoupons[index];
                  final isUnused = c.status == 0;
                  return Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 16,
                      vertical: 12,
                    ),
                    child: Row(
                      children: [
                        Expanded(
                          flex: 3,
                          child: Text(
                            c.couponName,
                            style: const TextStyle(fontWeight: FontWeight.w600),
                          ),
                        ),
                        Expanded(
                          flex: 3,
                          child: Text(
                            c.minAmount > 0
                                ? '满${c.minAmount.toStringAsFixed(0)}可用 / 面值${c.discountValue}'
                                : '面值 ${c.discountValue}',
                          ),
                        ),
                        Expanded(
                          flex: 2,
                          child: Text(
                            c.getTime.isEmpty ? '-' : c.getTime,
                            style: TextStyle(color: theme.inkMuted),
                          ),
                        ),
                        Expanded(
                          flex: 2,
                          child: Text(
                            c.expireTime.isEmpty ? '-' : c.expireTime,
                            style: TextStyle(color: theme.inkMuted),
                          ),
                        ),
                        Expanded(
                          flex: 2,
                          child: Align(
                            alignment: Alignment.centerLeft,
                            child: Container(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 8,
                                vertical: 3,
                              ),
                              decoration: BoxDecoration(
                                color: isUnused
                                    ? theme.successBackground
                                    : theme.canvas,
                                borderRadius: BorderRadius.circular(6),
                              ),
                              child: Text(
                                c.statusLabel,
                                style: TextStyle(
                                  fontSize: 12,
                                  color: isUnused
                                      ? theme.success
                                      : theme.inkMuted,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                            ),
                          ),
                        ),
                      ],
                    ),
                  );
                },
              ),
            ),
          ],
        );
    }
  }
}

class _LockedCapabilityTile extends StatelessWidget {
  const _LockedCapabilityTile({
    required this.icon,
    required this.title,
    required this.subtitle,
    required this.theme,
  });

  final IconData icon;
  final String title;
  final String subtitle;
  final CashierTokens theme;

  @override
  Widget build(BuildContext context) {
    return Expanded(
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 14),
        decoration: BoxDecoration(
          color: theme.canvas,
          borderRadius: BorderRadius.circular(10),
        ),
        child: Column(
          children: [
            Icon(icon, size: 22, color: theme.inkMuted),
            const SizedBox(height: 6),
            Text(
              title,
              style: TextStyle(
                fontSize: 13,
                fontWeight: FontWeight.w600,
                color: theme.ink,
              ),
            ),
            const SizedBox(height: 2),
            Text(
              subtitle,
              style: TextStyle(fontSize: 11, color: theme.inkMuted),
            ),
          ],
        ),
      ),
    );
  }
}

class _KpiCard extends StatelessWidget {
  const _KpiCard({
    required this.label,
    required this.value,
    required this.sub,
    required this.theme,
    this.highlight = false,
  });

  final String label;
  final String value;
  final String sub;
  final CashierTokens theme;
  final bool highlight;

  @override
  Widget build(BuildContext context) {
    return Expanded(
      child: Container(
        padding: const EdgeInsets.all(14),
        decoration: BoxDecoration(
          color: highlight ? theme.selectedBackground : theme.canvas,
          borderRadius: BorderRadius.circular(10),
          border: Border.all(
            color: highlight ? theme.selected.withValues(alpha: 0.3) : theme.border,
          ),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(label, style: TextStyle(fontSize: 12, color: theme.inkMuted)),
            const SizedBox(height: 6),
            Text(
              value,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(
                fontSize: 20,
                fontWeight: FontWeight.w700,
                color: highlight ? theme.selected : theme.ink,
              ),
            ),
            const SizedBox(height: 4),
            Text(
              sub,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(fontSize: 11, color: theme.inkMuted),
            ),
          ],
        ),
      ),
    );
  }
}

class _TabButton extends StatelessWidget {
  const _TabButton({
    super.key,
    required this.label,
    required this.active,
    required this.theme,
    required this.onTap,
  });

  final String label;
  final bool active;
  final CashierTokens theme;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return InkWell(
      onTap: onTap,
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 14),
        decoration: BoxDecoration(
          color: active ? theme.surface : Colors.transparent,
          border: Border(
            bottom: BorderSide(
              color: active ? theme.selected : Colors.transparent,
              width: 2.5,
            ),
          ),
        ),
        child: Text(
          label,
          style: TextStyle(
            fontSize: 14,
            fontWeight: FontWeight.w600,
            color: active ? theme.selected : theme.inkMuted,
          ),
        ),
      ),
    );
  }
}

class _RecordHeaderRow extends StatelessWidget {
  const _RecordHeaderRow({required this.theme, required this.columns});

  final CashierTokens theme;
  final List<(String, int)> columns;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
      decoration: BoxDecoration(
        color: theme.canvas,
        border: Border(bottom: BorderSide(color: theme.border)),
      ),
      child: Row(
        children: [
          for (final (title, flex) in columns)
            Expanded(
              flex: flex,
              child: Text(
                title,
                style: TextStyle(
                  fontSize: 12,
                  fontWeight: FontWeight.w600,
                  color: theme.inkMuted,
                ),
              ),
            ),
        ],
      ),
    );
  }
}

class _EmptyRecords extends StatelessWidget {
  const _EmptyRecords({required this.message, required this.theme});

  final String message;
  final CashierTokens theme;

  @override
  Widget build(BuildContext context) {
    return Center(
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(Icons.inbox_outlined, size: 42, color: theme.inkMuted),
          const SizedBox(height: 10),
          Text(message, style: TextStyle(color: theme.inkMuted, fontSize: 14)),
        ],
      ),
    );
  }
}

class _AvatarBadge extends StatelessWidget {
  const _AvatarBadge({required this.name, this.size = 44});

  final String name;
  final double size;

  @override
  Widget build(BuildContext context) {
    final ch = name.trim().isNotEmpty ? name.trim().substring(0, 1) : '会';
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        color: context.cashier.selected,
        borderRadius: BorderRadius.circular(12),
      ),
      alignment: Alignment.center,
      child: Text(
        ch,
        style: TextStyle(
          color: Colors.white,
          fontSize: size * 0.42,
          fontWeight: FontWeight.w700,
        ),
      ),
    );
  }
}

class _LevelBadge extends StatelessWidget {
  const _LevelBadge({required this.level});

  final int? level;

  String get _label {
    switch (level) {
      case 1:
        return '白银会员';
      case 2:
        return '黄金会员';
      case 3:
        return '铂金会员';
      default:
        return '普通会员';
    }
  }

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: const Color(0xFFFEF3C7),
        borderRadius: BorderRadius.circular(999),
      ),
      child: Text(
        _label,
        style: const TextStyle(
          fontSize: 11,
          fontWeight: FontWeight.w600,
          color: Color(0xFFB45309),
        ),
      ),
    );
  }
}

class _BindOrderDialog extends StatefulWidget {
  const _BindOrderDialog({
    required this.repository,
    required this.member,
    required this.orderId,
    required this.orderNo,
    required this.tableNumber,
  });

  final CashierMemberRepository repository;
  final CashierMember member;
  final int orderId;
  final String orderNo;
  final String tableNumber;

  @override
  State<_BindOrderDialog> createState() => _BindOrderDialogState();
}

class _BindOrderDialogState extends State<_BindOrderDialog> {
  bool _busy = false;
  String? _error;

  Future<void> _submit() async {
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      await widget.repository.bindOrder(
        orderId: widget.orderId,
        phone: widget.member.phone,
      );
      if (mounted) Navigator.pop(context, true);
    } catch (error) {
      if (mounted) {
        setState(() {
          _busy = false;
          _error = _message(error);
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    return CashierDialogFrame(
      title: '绑定当前订单',
      width: 520,
      height: 360,
      busy: _busy,
      onClose: () => Navigator.pop(context, false),
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _DetailRow('会员姓名', widget.member.name),
          _DetailRow('会员手机', widget.member.phone),
          _DetailRow('当前订单', widget.orderNo),
          if (widget.tableNumber.isNotEmpty)
            _DetailRow('桌台号', widget.tableNumber),
          if (_error != null) ...[
            const SizedBox(height: 12),
            Text(_error!, style: TextStyle(color: context.cashier.danger)),
          ],
        ],
      ),
      actions: [
        CashierActionButton(
          label: '取消',
          variant: CashierActionButtonVariant.secondary,
          onPressed: _busy ? null : () => Navigator.pop(context, false),
        ),
        CashierActionButton(
          label: _busy ? '绑定中...' : '确认绑定',
          onPressed: _busy ? null : _submit,
        ),
      ],
    );
  }
}

class _RechargeDialog extends StatefulWidget {
  const _RechargeDialog({
    required this.repository,
    required this.member,
    this.approvalToken,
  });
  final CashierMemberRepository repository;
  final CashierMember member;
  final String? approvalToken;

  @override
  State<_RechargeDialog> createState() => _RechargeDialogState();
}

class _RechargeDialogState extends State<_RechargeDialog> {
  final _amount = TextEditingController();
  final _gift = TextEditingController(text: '0');
  final _remark = TextEditingController();
  late final String _idempotencyKey =
      'pos-rch-${DateTime.now().microsecondsSinceEpoch}';
  String _paymentMethod = 'CASH';
  bool _busy = false;
  bool _success = false;
  String? _error;
  double? _newBalance;
  double? _principalBalance;
  double? _giftBalance;

  double get _principal => double.tryParse(_amount.text) ?? 0;
  double get _giftAmount => double.tryParse(_gift.text) ?? 0;
  bool get _valid =>
      _principal.isFinite &&
      _principal >= 50 &&
      _principal <= 50000 &&
      _giftAmount.isFinite &&
      _giftAmount >= 0 &&
      _giftAmount <= 50000;

  @override
  void dispose() {
    _amount.dispose();
    _gift.dispose();
    _remark.dispose();
    super.dispose();
  }

  Future<void> _submit() async {
    if (_busy || !_valid) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final result = await widget.repository.recharge(
        phone: widget.member.phone,
        amount: _principal,
        giftAmount: _giftAmount,
        paymentMethod: _paymentMethod,
        idempotencyKey: _idempotencyKey,
        remark: _remark.text.trim().isEmpty ? null : _remark.text.trim(),
        approvalToken: widget.approvalToken,
      );
      if (!mounted) return;
      setState(() {
        _busy = false;
        _success = true;
        _newBalance = result.newBalance;
        _principalBalance = result.principalBalance;
        _giftBalance = result.giftBalance;
      });
    } catch (error) {
      if (mounted) {
        setState(() {
          _busy = false;
          _error = _message(error);
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    if (_success) {
      return CashierDialogFrame(
        title: '充值成功',
        width: 580,
        height: 480,
        body: Column(
          children: [
            Icon(
              Icons.check_circle,
              size: 72,
              color: context.cashier.success,
            ),
            const SizedBox(height: 16),
            _DetailRow('充值本金', _money(_principal)),
            _DetailRow('赠送金额', _money(_giftAmount)),
            _DetailRow('到账合计', _money(_principal + _giftAmount)),
            if (_newBalance != null) _DetailRow('最新余额', _money(_newBalance!)),
            if (_principalBalance != null)
              _DetailRow('本金余额', _money(_principalBalance!)),
            if (_giftBalance != null)
              _DetailRow('赠金余额', _money(_giftBalance!)),
          ],
        ),
        actions: [
          CashierActionButton(
            label: '完成',
            onPressed: () => Navigator.pop(context, true),
          ),
        ],
      );
    }

    return CashierDialogFrame(
      title: '会员充值',
      width: 620,
      height: 600,
      busy: _busy,
      onClose: () => Navigator.pop(context, false),
      body: SingleChildScrollView(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(
              '${widget.member.name}  （当前余额 ${_money(widget.member.balance)}）',
              style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w700),
            ),
            if (widget.member.principalBalance != null ||
                widget.member.giftBalance != null)
              Padding(
                padding: const EdgeInsets.only(top: 4),
                child: Text(
                  '本金 ${_money(widget.member.principalBalance ?? 0)} · 赠金 ${_money(widget.member.giftBalance ?? 0)}',
                  style: TextStyle(fontSize: 13, color: context.cashier.inkMuted),
                ),
              ),
            const SizedBox(height: 14),
            TextField(
              key: const Key('member-recharge-amount'),
              controller: _amount,
              enabled: !_busy,
              keyboardType: const TextInputType.numberWithOptions(decimal: true),
              onChanged: (_) => setState(() {}),
              decoration: InputDecoration(
                labelText: '充值本金（50～50000 元）',
                errorText: _amount.text.isNotEmpty &&
                        (_principal < 50 || _principal > 50000)
                    ? '充值本金须在 ¥50.00～¥50000.00 之间'
                    : null,
                border: const OutlineInputBorder(),
              ),
            ),
            const SizedBox(height: 10),
            Wrap(
              spacing: 10,
              children: [
                for (final value in const [50, 100, 200, 500, 1000])
                  ActionChip(
                    label: Text('¥$value'),
                    onPressed: _busy
                        ? null
                        : () {
                            _amount.text = '$value';
                            setState(() {});
                          },
                  ),
              ],
            ),
            const SizedBox(height: 12),
            TextField(
              key: const Key('member-recharge-gift'),
              controller: _gift,
              enabled: !_busy,
              keyboardType: const TextInputType.numberWithOptions(decimal: true),
              onChanged: (_) => setState(() {}),
              decoration: InputDecoration(
                labelText: '赠送金额',
                errorText: (_giftAmount < 0 || _giftAmount > 50000)
                    ? '赠送金额须在 0～50000 元之间'
                    : null,
                border: const OutlineInputBorder(),
              ),
            ),
            const SizedBox(height: 12),
            DropdownButtonFormField<String>(
              key: const Key('member-recharge-payment-method'),
              isExpanded: true,
              initialValue: _paymentMethod,
              decoration: const InputDecoration(
                labelText: '收款方式',
                border: OutlineInputBorder(),
              ),
              items: const [
                DropdownMenuItem(value: 'CASH', child: Text('现金')),
                DropdownMenuItem(value: 'WECHAT', child: Text('微信')),
                DropdownMenuItem(value: 'ALIPAY', child: Text('支付宝')),
                DropdownMenuItem(value: 'CARD', child: Text('刷卡')),
                DropdownMenuItem(value: 'OTHER', child: Text('其他')),
              ],
              onChanged: _busy
                  ? null
                  : (v) {
                      if (v != null) setState(() => _paymentMethod = v);
                    },
            ),
            const SizedBox(height: 12),
            TextField(
              key: const Key('member-recharge-remark'),
              controller: _remark,
              enabled: !_busy,
              decoration: const InputDecoration(
                labelText: '备注（选填）',
                border: OutlineInputBorder(),
              ),
            ),
            if (_error != null) ...[
              const SizedBox(height: 10),
              Text(_error!, style: TextStyle(color: context.cashier.danger)),
            ],
          ],
        ),
      ),
      actions: [
        CashierActionButton(
          label: '取消',
          variant: CashierActionButtonVariant.secondary,
          onPressed: _busy ? null : () => Navigator.pop(context, false),
        ),
        CashierActionButton(
          label: _busy ? '提交中...' : '确认充值',
          onPressed: (_busy || !_valid) ? null : _submit,
        ),
      ],
    );
  }
}

class _TargetedCouponGrantDialog extends StatefulWidget {
  const _TargetedCouponGrantDialog({
    required this.repository,
    required this.member,
  });

  final CashierMemberRepository repository;
  final CashierMember member;

  @override
  State<_TargetedCouponGrantDialog> createState() =>
      _TargetedCouponGrantDialogState();
}

class _TargetedCouponGrantDialogState
    extends State<_TargetedCouponGrantDialog> {
  List<CashierCoupon> _coupons = const [];
  bool _loading = true;
  bool _busy = false;
  bool _done = false;
  String? _loadError;
  String? _error;
  int? _selectedId;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    setState(() {
      _loading = true;
      _loadError = null;
    });
    try {
      final coupons = await widget.repository.loadCoupons();
      final usable = coupons.where((c) => c.isUsable).toList(growable: false);
      if (!mounted) return;
      setState(() {
        _coupons = usable;
        _loading = false;
        if (_selectedId == null && usable.isNotEmpty) {
          _selectedId = usable.first.id;
        }
      });
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _loadError = _message(error);
      });
    }
  }

  Future<void> _grant() async {
    final id = _selectedId;
    if (id == null || _busy) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      await widget.repository.grantCouponToMember(
        couponId: id,
        phone: widget.member.phone,
        openid: widget.member.openid,
      );
      if (!mounted) return;
      setState(() {
        _busy = false;
        _done = true;
      });
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _busy = false;
        _error = _message(error);
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    if (_done) {
      return CashierDialogFrame(
        title: '定向赠券成功',
        width: 520,
        height: 360,
        body: Column(
          children: [
            Icon(
              Icons.check_circle,
              size: 72,
              color: context.cashier.success,
            ),
            const SizedBox(height: 16),
            Text(
              '已成功发放至 ${widget.member.name} 的会员账户',
              style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w700),
            ),
          ],
        ),
        actions: [
          CashierActionButton(
            label: '完成',
            onPressed: () => Navigator.pop(context, true),
          ),
        ],
      );
    }

    return CashierDialogFrame(
      title: '定向赠券 · ${widget.member.name}',
      width: 620,
      height: 520,
      busy: _busy,
      onClose: () => Navigator.pop(context, false),
      body: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            '仅发放给当前查询到的会员（不会群发其他客户）',
            style: TextStyle(fontSize: 13, color: context.cashier.inkMuted),
          ),
          const SizedBox(height: 12),
          if (_loading)
            const SizedBox(
              height: 240,
              child: Center(child: CircularProgressIndicator()),
            )
          else if (_loadError != null)
            SizedBox(
              height: 240,
              child: Center(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(_loadError!,
                        style: TextStyle(color: context.cashier.danger)),
                    const SizedBox(height: 10),
                    ElevatedButton(onPressed: _load, child: const Text('重试')),
                  ],
                ),
              ),
            )
          else if (_coupons.isEmpty)
            const SizedBox(
              height: 240,
              child: Center(child: Text('暂无可用优惠券模板')),
            )
          else
            SizedBox(
              height: 260,
              child: ListView.separated(
                itemCount: _coupons.length,
                separatorBuilder: (_, __) => const SizedBox(height: 8),
                itemBuilder: (context, index) {
                  final c = _coupons[index];
                  final selected = c.id == _selectedId;
                  return InkWell(
                    onTap: () => setState(() => _selectedId = c.id),
                    child: Container(
                      padding: const EdgeInsets.all(12),
                      decoration: BoxDecoration(
                        color: selected
                            ? context.cashier.selectedBackground
                            : context.cashier.canvas,
                        borderRadius: BorderRadius.circular(8),
                        border: Border.all(
                          color: selected
                              ? context.cashier.selected
                              : context.cashier.border,
                        ),
                      ),
                      child: Row(
                        children: [
                          Icon(
                            selected
                                ? Icons.radio_button_checked
                                : Icons.radio_button_off,
                            color: selected
                                ? context.cashier.selected
                                : context.cashier.inkMuted,
                          ),
                          const SizedBox(width: 10),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  c.name,
                                  style: const TextStyle(
                                    fontWeight: FontWeight.w600,
                                  ),
                                ),
                                if (c.summary.isNotEmpty)
                                  Text(
                                    c.summary,
                                    style: TextStyle(
                                      fontSize: 12,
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
                },
              ),
            ),
          if (_error != null) ...[
            const SizedBox(height: 8),
            Text(_error!, style: TextStyle(color: context.cashier.danger)),
          ],
        ],
      ),
      actions: [
        CashierActionButton(
          label: '取消',
          variant: CashierActionButtonVariant.secondary,
          onPressed: _busy ? null : () => Navigator.pop(context, false),
        ),
        CashierActionButton(
          label: _busy ? '发放中...' : '确认发放给该会员',
          onPressed: (_busy || _selectedId == null) ? null : _grant,
        ),
      ],
    );
  }
}

class _DetailRow extends StatelessWidget {
  const _DetailRow(this.label, this.value);

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Row(
        children: [
          SizedBox(
            width: 100,
            child: Text(
              label,
              style: TextStyle(color: context.cashier.inkMuted),
            ),
          ),
          Expanded(
            child: Text(
              value,
              style: const TextStyle(fontWeight: FontWeight.w600),
            ),
          ),
        ],
      ),
    );
  }
}

String _money(double value) => '¥${value.toStringAsFixed(2)}';

String _rechargeChannelLabel(String channel) {
  final raw = channel.trim();
  if (raw.isEmpty) return '-';
  switch (raw.toLowerCase()) {
    case 'admin':
      return '门店人工';
    case 'cashier':
    case 'pos':
      return '收银台';
    case 'wechat':
    case 'wx':
    case 'miniprogram':
      return '微信';
    case 'alipay':
      return '支付宝';
    case 'cash':
      return '现金';
    default:
      return raw;
  }
}

String _paymentMethodLabel(String paymentMethod) {
  switch (paymentMethod.trim().toUpperCase()) {
    case 'CASH':
      return '现金';
    case 'WECHAT':
      return '微信';
    case 'ALIPAY':
      return '支付宝';
    case 'CARD':
      return '刷卡';
    case 'OTHER':
      return '其他';
    default:
      return '';
  }
}

String _rechargeChannelWithMethod(String channel, String paymentMethod) {
  final base = _rechargeChannelLabel(channel);
  final pm = _paymentMethodLabel(paymentMethod);
  if (pm.isEmpty || base.contains(pm)) return base;
  return '$base · $pm';
}

(String, Color, Color) _localizedRechargeStatus(
  String rawStatus,
  CashierTokens theme,
) {
  switch (rawStatus.trim().toLowerCase()) {
    case 'success':
    case 'paid':
    case '':
      return ('已到账', theme.successBackground, theme.success);
    case 'pending':
      return ('待支付', theme.warningBackground, theme.warning);
    case 'cancelled':
    case 'canceled':
      return ('已取消', theme.row, theme.inkMuted);
    default:
      return (rawStatus, theme.row, theme.inkMuted);
  }
}

String _message(Object error) {
  if (error is ApiException) return error.message;
  if (error is MemberNotFoundException) return error.message;
  return error.toString();
}
