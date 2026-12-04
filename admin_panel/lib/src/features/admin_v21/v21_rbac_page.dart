import 'dart:convert';

import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import '../cashier_payment/data/real_cashier_payment_repository.dart';
import '../cashier_settings/data/real_cashier_settings_repository.dart';
import '../cashier_settings/presentation/cashier_settings_detail_pages.dart';
import '../cashier_settings/presentation/cashier_settings_shared.dart';
import 'admin_v21_theme.dart';
import 'v21_time_range_bar.dart';

/// 8. 员工与权限（独立板块）
/// L2：员工与账号 / 角色精细权限矩阵（真实 t_permission）/ 动态限额策略与实时试算（t_access_policy + /admin/access/evaluate）
class V21RbacPage extends StatefulWidget {
  const V21RbacPage({
    super.key,
    required this.appState,
    required this.client,
  });

  final AppState appState;
  final AdminApiClient client;

  @override
  State<V21RbacPage> createState() => _V21RbacPageState();
}

class _V21RbacPageState extends State<V21RbacPage> {
  int _tab = 0;

  // Tab 1: 角色精细权限矩阵
  bool _loadingRbac = false;
  String? _rbacError;
  List<Map<String, dynamic>> _roles = const [];
  List<Map<String, dynamic>> _allPermissions = const [];
  int? _selectedRoleId;
  Set<int> _rolePermIds = {};
  bool _savingRolePerms = false;

  // Tab 2: 动态限额策略 & 试算器
  bool _loadingPolicies = false;
  String? _policyError;
  List<Map<String, dynamic>> _policies = const [];
  List<Map<String, dynamic>> _employees = const [];

  int? _simEmployeeId;
  String _simPermission = 'order:operate';
  final TextEditingController _simDiscountCtrl = TextEditingController(text: '0.75');
  final TextEditingController _simAmountCtrl = TextEditingController(text: '320');
  bool _evaluating = false;
  Map<String, dynamic>? _evalResult;

  // Tab 3: 现场审批记录（默认近 7 天）
  late V21TimeRangeValue _approvalRange =
      V21TimeRangeValue.fromPreset(V21TimePreset.days7);
  String _approvalStatusFilter = '';
  bool _loadingApprovals = false;
  String? _approvalError;
  List<Map<String, dynamic>> _approvals = const [];

  @override
  void initState() {
    super.initState();
    _simEmployeeId = widget.appState.currentAdminId > 0
        ? widget.appState.currentAdminId
        : 1;
  }

  @override
  void dispose() {
    _simDiscountCtrl.dispose();
    _simAmountCtrl.dispose();
    super.dispose();
  }

  Future<void> _loadRbacMatrix() async {
    setState(() {
      _loadingRbac = true;
      _rbacError = null;
    });
    try {
      final rolesRaw = await widget.client.get(adminAccessRolesListEndpoint);
      final permsRaw = await widget.client.get(adminRbacPermissionsListEndpoint);
      final roles = v21List(rolesRaw);
      final perms = v21List(permsRaw);
      if (!mounted) return;
      int? selId = _selectedRoleId;
      if (selId == null && roles.isNotEmpty) {
        selId = v21Int(roles.first['id']);
      }
      setState(() {
        _roles = roles;
        _allPermissions = perms;
        _selectedRoleId = selId;
        _syncSelectedRoleIds();
        _loadingRbac = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _rbacError = e.toString();
        _loadingRbac = false;
      });
    }
  }

  void _syncSelectedRoleIds() {
    final role =
        _roles.where((r) => v21Int(r['id']) == _selectedRoleId).firstOrNull;
    final codeToId = <String, int>{};
    for (final p in _allPermissions) {
      final pid = v21Int(p['id']);
      final code = v21Str(p['permissionCode'] ?? p['permission_code']);
      if (pid > 0 && code.isNotEmpty) codeToId[code] = pid;
    }

    final ids = <int>{};
    final rawIds = role?['permissionIds'] ?? role?['permission_ids'];
    if (rawIds is List) {
      for (final item in rawIds) {
        final pid = v21Int(item);
        if (pid > 0) ids.add(pid);
      }
    }
    final rawPerms = role?['permissions'] ?? role?['permissionCodes'];
    if (rawPerms is List) {
      for (final item in rawPerms) {
        if (item is int && item > 0) {
          ids.add(item);
        } else if (item is String && codeToId.containsKey(item)) {
          ids.add(codeToId[item]!);
        } else if (item is Map) {
          final pid = v21Int(item['id'] ?? item['permissionId']);
          if (pid > 0) {
            ids.add(pid);
          } else {
            final c = v21Str(
              item['permissionCode'] ?? item['permission_code'] ?? item['code'],
            );
            if (codeToId.containsKey(c)) ids.add(codeToId[c]!);
          }
        }
      }
    }
    _rolePermIds = ids;
  }

  Future<void> _saveRolePermissions() async {
    final roleId = _selectedRoleId;
    if (roleId == null) return;
    final role = _roles.where((r) => v21Int(r['id']) == roleId).firstOrNull;
    if (role != null && v21Int(role['editable'], 1) == 0) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('该角色为系统受保护只读角色，禁止修改权限')),
      );
      return;
    }
    setState(() => _savingRolePerms = true);
    try {
      await widget.client.put(
        adminAccessRoleUpdateEndpoint.withPathParams({'id': '$roleId'}),
        body: {
          'roleName': v21Str(role?['roleName'] ?? role?['role_name'], '角色'),
          'version': v21Int(role?['version'], 1),
          'permissionIds': _rolePermIds.toList(),
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已保存角色权限配置（${_rolePermIds.length} 项）')),
      );
      await _loadRbacMatrix();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('保存失败：$e')),
      );
    } finally {
      if (mounted) setState(() => _savingRolePerms = false);
    }
  }

  Future<void> _loadPolicies() async {
    setState(() {
      _loadingPolicies = true;
      _policyError = null;
    });
    try {
      final polRaw = await widget.client.get(adminAccessPoliciesListEndpoint);
      final empRaw = await widget.client.get(adminAccessEmployeesListEndpoint);
      final rolesRaw = await widget.client.get(adminAccessRolesListEndpoint);
      if (!mounted) return;
      final emps = v21List(empRaw);
      setState(() {
        _policies = v21List(polRaw);
        _employees = emps;
        if (_roles.isEmpty) _roles = v21List(rolesRaw);
        if (emps.isNotEmpty &&
            !emps.any((e) => v21Int(e['id'] ?? e['adminId']) == _simEmployeeId)) {
          _simEmployeeId = v21Int(emps.first['id'] ?? emps.first['adminId'], 1);
        }
        _loadingPolicies = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _policyError = e.toString();
        _loadingPolicies = false;
      });
    }
  }

  Future<void> _openCreatePolicyDialog() async {
    final nameCtrl = TextEditingController(text: '店长折扣不得低于8折');
    final codeCtrl = TextEditingController(
      text: 'POLICY_${DateTime.now().millisecondsSinceEpoch % 100000}',
    );
    String permCode = 'order:operate';
    String policyType = 'MIN_DISCOUNT_RATE';
    final thresholdCtrl = TextEditingController(text: '0.80');
    String exceedAction = 'REQUIRE_APPROVAL';
    String approverPerm = 'admin:manage';

    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setModal) => AlertDialog(
          title: const Text('新增动态权限限额策略'),
          content: SizedBox(
            width: 460,
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  TextField(
                    controller: nameCtrl,
                    decoration: const InputDecoration(
                      labelText: '策略名称 *',
                      hintText: '例如：店长最低8折，超限需超管授权',
                    ),
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: codeCtrl,
                    decoration: const InputDecoration(labelText: '策略编码 *'),
                  ),
                  const SizedBox(height: 10),
                  DropdownButtonFormField<String>(
                    isExpanded: true,
initialValue: permCode,
                    decoration: const InputDecoration(labelText: '受控权限码'),
                    items: const [
                      DropdownMenuItem(value: 'order:operate', child: Text('订单操作 / 折扣加菜 (order:operate)')),
                      DropdownMenuItem(value: 'cashier:operate', child: Text('收银台操作 (cashier:operate)')),
                      DropdownMenuItem(value: 'order:refund', child: Text('订单退款 (order:refund)')),
                      DropdownMenuItem(value: 'user:points', child: Text('会员储值扣减 (user:points)')),
                    ],
                    onChanged: (v) {
                      if (v != null) setModal(() => permCode = v);
                    },
                  ),
                  const SizedBox(height: 10),
                  DropdownButtonFormField<String>(
                    isExpanded: true,
                    initialValue: policyType,
                    decoration: const InputDecoration(
                      labelText: '限额维度类型（已注册服务端执行器）',
                    ),
                    items: const [
                      DropdownMenuItem(
                        value: 'MIN_DISCOUNT_RATE',
                        child: Text('最低折扣率 (如 0.80 = 8折，超限需审批)'),
                      ),
                      DropdownMenuItem(
                        value: 'MAX_AMOUNT',
                        child: Text('单笔最高操作/加菜/退款金额 (元，超限需审批)'),
                      ),
                    ],
                    onChanged: (v) {
                      if (v != null) {
                        setModal(() {
                          policyType = v;
                          thresholdCtrl.text =
                              v == 'MIN_DISCOUNT_RATE' ? '0.80' : '200';
                        });
                      }
                    },
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: thresholdCtrl,
                    keyboardType: TextInputType.number,
                    decoration: InputDecoration(
                      labelText: policyType == 'MIN_DISCOUNT_RATE'
                          ? '阈值（0.80 表示最低 8 折）*'
                          : '单笔最高金额阈值（元）*',
                    ),
                  ),
                  const SizedBox(height: 10),
                  DropdownButtonFormField<String>(
                    isExpanded: true,
                    initialValue: approverPerm,
                    decoration: const InputDecoration(
                      labelText: '超限审批人权限（超限触发 REQUIRE_APPROVAL）',
                    ),
                    items: const [
                      DropdownMenuItem(
                        value: 'admin:manage',
                        child: Text('超级管理员授权 (admin:manage)'),
                      ),
                      DropdownMenuItem(
                        value: 'access:manage',
                        child: Text('店长/权限主管授权 (access:manage)'),
                      ),
                    ],
                    onChanged: (v) {
                      if (v != null) setModal(() => approverPerm = v);
                    },
                  ),
                ],
              ),
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('保存策略'),
            ),
          ],
        ),
      ),
    );
    if (ok != true || nameCtrl.text.trim().isEmpty) return;
    final val = double.tryParse(thresholdCtrl.text.trim()) ?? 0.8;
    final cfg = <String, Object?>{
      if (policyType == 'MIN_DISCOUNT_RATE') 'minDiscountRate': val,
      if (policyType == 'MAX_AMOUNT') 'maxAmount': val,
      'exceedAction': exceedAction,
      'approvalPermission': approverPerm,
    };
    try {
      await widget.client.post(
        adminAccessPoliciesCreateEndpoint,
        body: {
          'policy_code': codeCtrl.text.trim(),
          'policy_name': nameCtrl.text.trim(),
          'permission_code': permCode,
          'policy_type': policyType,
          'effect': exceedAction == 'DENY' ? 'DENY' : 'ALLOW',
          'priority': 100,
          'enabled': 1,
          'config_json': jsonEncode(cfg),
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已创建动态策略：${nameCtrl.text.trim()}')),
      );
      await _loadPolicies();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('创建策略失败：$e')),
      );
    }
  }

  Future<void> _openAssignPolicyDialog(Map<String, dynamic> policy) async {
    if (_roles.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('暂无可绑定的角色，请先在角色矩阵中刷新角色列表')),
      );
      return;
    }
    int roleId = v21Int(_roles.first['id']);
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setModal) => AlertDialog(
          title: Text('将策略绑定至角色 · ${v21Str(policy['policy_name'] ?? policy['policyName'])}'),
          content: DropdownButtonFormField<int>(
            isExpanded: true,
initialValue: roleId,
            decoration: const InputDecoration(labelText: '选择目标角色'),
            items: [
              for (final r in _roles)
                DropdownMenuItem(
                  value: v21Int(r['id']),
                  child: Text(v21Str(r['roleName'] ?? r['role_name'], '角色 #${r['id']}')),
                ),
            ],
            onChanged: (v) {
              if (v != null) setModal(() => roleId = v);
            },
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('确认绑定'),
            ),
          ],
        ),
      ),
    );
    if (ok != true) return;
    try {
      await widget.client.post(
        adminAccessPoliciesAssignEndpoint,
        body: {
          'roleId': roleId,
          'policyId': v21Int(policy['id']),
          if (widget.appState.currentShopId != null)
            'shopId': widget.appState.currentShopId,
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('策略绑定至角色成功')),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('绑定失败：$e')),
      );
    }
  }

  Future<void> _deletePolicy(Map<String, dynamic> policy) async {
    try {
      await widget.client.delete(
        adminAccessPoliciesDeleteEndpoint
            .withPathParams({'id': '${policy['id']}'}),
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('策略已删除')),
      );
      await _loadPolicies();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('删除失败：$e')),
      );
    }
  }

  Future<void> _runEvaluate() async {
    setState(() {
      _evaluating = true;
      _evalResult = null;
    });
    try {
      final raw = await widget.client.post(
        adminAccessEvaluateEndpoint,
        body: {
          'userId': _simEmployeeId ?? 1,
          if (widget.appState.currentShopId != null)
            'shopId': widget.appState.currentShopId,
          'permission': _simPermission,
          'context': {
            'discountRate': double.tryParse(_simDiscountCtrl.text.trim()) ?? 0.8,
            'amount': double.tryParse(_simAmountCtrl.text.trim()) ?? 100,
          },
        },
      );
      if (!mounted) return;
      final root = v21Map(raw);
      setState(() {
        _evalResult = root['data'] is Map ? v21Map(root['data']) : root;
        _evaluating = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _evalResult = {'outcome': 'ERROR', 'explanation': e.toString()};
        _evaluating = false;
      });
    }
  }

  Future<void> _loadApprovals() async {
    setState(() {
      _loadingApprovals = true;
      _approvalError = null;
    });
    try {
      final raw = await widget.client.get(
        adminAccessApprovalsEndpoint,
        query: {
          if (widget.appState.currentShopId != null)
            'shopId': widget.appState.currentShopId,
          if (_approvalStatusFilter.isNotEmpty) 'status': _approvalStatusFilter,
          'page': 1,
          'pageSize': 100,
        },
      );
      if (!mounted) return;
      final all = v21List(raw);
      final startBound = _approvalRange.startIso;
      final endBound = _approvalRange.endIso;
      final filtered = all.where((item) {
        final ts = v21Str(
          item['createdAt'] ??
              item['created_at'] ??
              item['approvedAt'] ??
              item['approved_at'] ??
              item['requestTime'],
        );
        if (ts.length < 10) return true;
        final dayIso = ts.substring(0, 10);
        return dayIso.compareTo(startBound) >= 0 &&
            dayIso.compareTo(endBound) <= 0;
      }).toList(growable: false);

      setState(() {
        _approvals = filtered;
        _loadingApprovals = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _approvalError = e.toString();
        _loadingApprovals = false;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    return Column(
      children: [
        V21L2TabBar(
          tabs: const [
            '员工与账号管理',
            '角色精细权限矩阵',
            '动态限额策略与实时试算',
            '现场审批记录',
          ],
          selectedIndex: _tab,
          onSelect: (idx) {
            setState(() => _tab = idx);
            if (idx == 1 && _roles.isEmpty) _loadRbacMatrix();
            if (idx == 2) _loadPolicies();
            if (idx == 3) _loadApprovals();
          },
        ),
        Expanded(
          child: switch (_tab) {
            0 => Padding(
                padding: const EdgeInsets.all(14),
                child: SettingsDetailPage(
                  key: ValueKey('v21-emp-${widget.appState.currentShopId}'),
                  destination: SettingsDestination.employee,
                  showBack: false,
                  repository: RealCashierSettingsRepository(widget.client),
                  paymentRepository: RealCashierPaymentRepository(widget.client),
                  storeName: widget.appState.currentShop?.name ?? '',
                  onBack: () {},
                  client: widget.client,
                  permissions: widget.appState.permissions,
                  isSuperAdmin: widget.appState.isSuperAdmin,
                  currentShopId: widget.appState.currentShopId,
                ),
              ),
            1 => _buildMatrixTab(context),
            2 => _buildPoliciesTab(context),
            _ => _buildApprovalsTab(context),
          },
        ),
      ],
    );
  }

  Widget _buildApprovalsTab(BuildContext context) {
    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 36),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              V21TimeRangeBar(
                value: _approvalRange,
                todayLabel: '当天',
                presets: const [
                  V21TimePreset.today,
                  V21TimePreset.days7,
                  V21TimePreset.days30,
                ],
                onChanged: (next) {
                  setState(() => _approvalRange = next);
                  _loadApprovals();
                },
                onRefresh: _loadApprovals,
                loading: _loadingApprovals,
              ),
              const SizedBox(height: 14),
              if (_approvalError != null) ...[
                V21ErrorBanner(
                  message: _approvalError!,
                  onRetry: _loadApprovals,
                ),
                const SizedBox(height: 12),
              ],
              V21Card(
                title: '敏感操作现场审批记录（GET /admin/access/approvals）',
                subtitle:
                    '按时间范围 ${_approvalRange.startIso} ~ ${_approvalRange.endIso} 审计折扣超限、退菜退款、删单等店长授权记录',
                trailing: Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  children: [
                    for (final opt in const [
                      ('', '全部'),
                      ('APPROVED', '已授权'),
                      ('CONSUMED', '已核销'),
                      ('PENDING', '待审批'),
                      ('REJECTED', '已驳回'),
                    ])
                      ChoiceChip(
                        label: Text(opt.$2),
                        selected: _approvalStatusFilter == opt.$1,
                        onSelected: (_) {
                          setState(() => _approvalStatusFilter = opt.$1);
                          _loadApprovals();
                        },
                      ),
                  ],
                ),
                child: _loadingApprovals
                    ? const Padding(
                        padding: EdgeInsets.all(24),
                        child: Center(child: CircularProgressIndicator()),
                      )
                    : _approvals.isEmpty
                        ? const V21EmptyBox(
                            title: '所选时间范围暂无现场审批记录',
                            subtitle: '收银端触发超限操作并经店长现场/扫码授权后将自动归档至此',
                          )
                        : SingleChildScrollView(
                            scrollDirection: Axis.horizontal,
                            child: DataTable(
                              columns: const [
                                DataColumn(label: Text('审批编号')),
                                DataColumn(label: Text('业务类型')),
                                DataColumn(label: Text('操作人')),
                                DataColumn(label: Text('审批人')),
                                DataColumn(label: Text('原因 / 备注')),
                                DataColumn(label: Text('状态')),
                                DataColumn(label: Text('申请时间')),
                              ],
                              rows: [
                                for (final a in _approvals)
                                  DataRow(
                                    cells: [
                                      DataCell(
                                        Text(
                                          v21Str(
                                            a['approvalNo'] ??
                                                a['approval_no'] ??
                                                a['approvalCode'] ??
                                                a['approval_code'],
                                            '#${a['id'] ?? '-'}',
                                          ),
                                        ),
                                      ),
                                      DataCell(
                                        Text(
                                          v21Str(
                                            a['bizType'] ?? a['biz_type'],
                                            '-',
                                          ),
                                        ),
                                      ),
                                      DataCell(
                                        Text(_formatApprovalPerson(a, isOperator: true)),
                                      ),
                                      DataCell(
                                        Text(_formatApprovalPerson(a, isOperator: false)),
                                      ),
                                      DataCell(
                                        Text(
                                          v21Str(
                                            a['reason'] ?? a['rejectReason'],
                                            '-',
                                          ),
                                        ),
                                      ),
                                      DataCell(
                                        V21Badge(
                                          v21Str(a['status'], 'PENDING'),
                                          tone: const {'APPROVED', 'CONSUMED'}
                                                  .contains(
                                                    v21Str(a['status'])
                                                        .toUpperCase(),
                                                  )
                                              ? V21Tone.ok
                                              : (v21Str(a['status'])
                                                          .toUpperCase() ==
                                                      'REJECTED'
                                                  ? V21Tone.danger
                                                  : V21Tone.warn),
                                        ),
                                      ),
                                      DataCell(
                                        Text(
                                          v21Str(
                                            a['createdAt'] ?? a['created_at'],
                                            '-',
                                          ),
                                        ),
                                      ),
                                    ],
                                  ),
                              ],
                            ),
                          ),
              ),
            ],
          ),
    );
  }

  String _formatApprovalPerson(
    Map<String, dynamic> a, {
    required bool isOperator,
  }) {
    final rawName = isOperator
        ? (a['operatorName'] ??
            a['operator_name'] ??
            a['requesterName'] ??
            a['requester_name'] ??
            a['applicantName'])
        : (a['authorizerName'] ??
            a['authorizer_name'] ??
            a['approverName'] ??
            a['approver_name']);
    final rawWorkNo = isOperator
        ? (a['operatorWorkNo'] ?? a['operator_work_no'])
        : (a['authorizerWorkNo'] ?? a['authorizer_work_no']);
    final rawId = isOperator
        ? (a['operatorId'] ?? a['operator_id'] ?? a['requesterId'])
        : (a['authorizerId'] ?? a['authorizer_id'] ?? a['approverId']);

    final name = v21Str(rawName, '').trim();
    final workNo = v21Str(rawWorkNo, '').trim();
    if (name.isNotEmpty) {
      if (workNo.isNotEmpty && workNo != name) {
        return '$name（$workNo）';
      }
      return name;
    }
    if (workNo.isNotEmpty) {
      return workNo;
    }
    final idNum = int.tryParse(v21Str(rawId, ''));
    if (idNum != null && idNum > 0) {
      return '#$idNum';
    }
    return '-';
  }

  Widget _buildMatrixTab(BuildContext context) {
    // 按 module 字段分组展示真实 t_permission
    final grouped = <String, List<Map<String, dynamic>>>{};
    for (final p in _allPermissions) {
      final mod = v21Str(p['module'], '其他权限');
      grouped.putIfAbsent(mod, () => []).add(p);
    }

    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (_rbacError != null) ...[
                V21ErrorBanner(message: _rbacError!, onRetry: _loadRbacMatrix),
                const SizedBox(height: 12),
              ],
              V21Card(
                title: '角色精细权限矩阵（直连后端 /admin/access/roles）',
                subtitle:
                    '展示全部 ${_allPermissions.length} 项后端真实权限点，按模块勾选并即时生效',
                trailing: Wrap(
                  spacing: 8,
                  children: [
                    OutlinedButton.icon(
                      onPressed: _loadingRbac ? null : _loadRbacMatrix,
                      icon: const Icon(Icons.refresh, size: 15),
                      label: const Text('刷新'),
                    ),
                    FilledButton.icon(
                      onPressed:
                          _savingRolePerms ? null : _saveRolePermissions,
                      icon: const Icon(Icons.save_outlined, size: 15),
                      label: Text(_savingRolePerms ? '保存中...' : '保存当前角色权限'),
                    ),
                  ],
                ),
                child: _loadingRbac
                    ? const Padding(
                        padding: EdgeInsets.all(24),
                        child: Center(child: CircularProgressIndicator()),
                      )
                    : Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Wrap(
                            spacing: 8,
                            runSpacing: 8,
                            children: [
                              for (final r in _roles)
                                ChoiceChip(
                                  label: Text(
                                    '${v21Str(r['roleName'] ?? r['role_name'], '角色 #${r['id']}')}${v21Int(r['editable'], 1) == 0 ? ' (只读)' : ''}',
                                  ),
                                  selected: v21Int(r['id']) == _selectedRoleId,
                                  onSelected: (_) {
                                    setState(() {
                                      _selectedRoleId = v21Int(r['id']);
                                      _syncSelectedRoleIds();
                                    });
                                  },
                                ),
                            ],
                          ),
                          const SizedBox(height: 14),
                          for (final entry in grouped.entries) ...[
                            Padding(
                              padding: const EdgeInsets.only(top: 10, bottom: 6),
                              child: Text(
                                '${entry.key}（${entry.value.length}）',
                                style: TextStyle(
                                  fontWeight: FontWeight.w700,
                                  fontSize: 12.5,
                                  color: context.v21Ink,
                                ),
                              ),
                            ),
                            Wrap(
                              spacing: 8,
                              runSpacing: 6,
                              children: [
                                for (final p in entry.value)
                                  () {
                                    final pid = v21Int(p['id']);
                                    final code = v21Str(p['permissionCode'] ??
                                        p['permission_code']);
                                    final label = v21Str(
                                        p['permissionName'] ??
                                            p['permission_name'],
                                        code);
                                    final checked = _rolePermIds.contains(pid);
                                    final selectedRole = _roles
                                        .where((r) =>
                                            v21Int(r['id']) == _selectedRoleId)
                                        .firstOrNull;
                                    final roleReadOnly = selectedRole != null &&
                                        v21Int(selectedRole['editable'], 1) == 0;
                                    return FilterChip(
                                      label: Text('$label ($code)',
                                          style: const TextStyle(fontSize: 11.5)),
                                      selected: checked,
                                      onSelected: (pid <= 0 || roleReadOnly)
                                          ? null
                                          : (v) {
                                              setState(() {
                                                if (v) {
                                                  _rolePermIds.add(pid);
                                                } else {
                                                  _rolePermIds.remove(pid);
                                                }
                                              });
                                            },
                                    );
                                  }(),
                              ],
                            ),
                          ],
                        ],
                      ),
              ),
            ],
          ),
    );
  }

  Widget _buildPoliciesTab(BuildContext context) {
    final outcome = v21Str(_evalResult?['outcome']);
    final outcomeTone = switch (outcome) {
      'ALLOW' => V21Tone.ok,
      'REQUIRE_APPROVAL' => V21Tone.warn,
      'DENY' => V21Tone.danger,
      _ => V21Tone.neutral,
    };

    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (_policyError != null) ...[
                V21ErrorBanner(message: _policyError!, onRetry: _loadPolicies),
                const SizedBox(height: 12),
              ],
              LayoutBuilder(
                builder: (context, constraints) {
                  final wide = constraints.maxWidth >= 900;
                  final policiesCard = V21Card(
                    title: '动态权限限额策略库（t_access_policy）',
                    subtitle: '精确管控加菜/折扣/退款上限：例如“店长最低8折，超限需超管授权”',
                    trailing: Wrap(
                      spacing: 8,
                      children: [
                        OutlinedButton.icon(
                          onPressed: _loadingPolicies ? null : _loadPolicies,
                          icon: const Icon(Icons.refresh, size: 15),
                          label: const Text('刷新'),
                        ),
                        FilledButton.icon(
                          onPressed: _openCreatePolicyDialog,
                          icon: const Icon(Icons.add, size: 15),
                          label: const Text('新增限额策略'),
                        ),
                      ],
                    ),
                    child: _loadingPolicies
                        ? const Padding(
                            padding: EdgeInsets.all(24),
                            child: Center(child: CircularProgressIndicator()),
                          )
                        : _policies.isEmpty
                            ? const V21EmptyBox(
                                title: '暂未配置动态限额策略',
                                subtitle: '点击“新增限额策略”添加折扣下限、单笔金额上限等动态审批规则',
                              )
                            : Column(
                                children: [
                                  for (final p in _policies)
                                    Container(
                                      margin: const EdgeInsets.only(bottom: 8),
                                      padding: const EdgeInsets.all(11),
                                      decoration: BoxDecoration(
                                        color: context.v21Subtle,
                                        borderRadius: BorderRadius.circular(8),
                                        border: Border.all(
                                            color: context.v21Border),
                                      ),
                                      child: Row(
                                        children: [
                                          Expanded(
                                            child: Column(
                                              crossAxisAlignment:
                                                  CrossAxisAlignment.start,
                                              children: [
                                                Row(
                                                  children: [
                                                    Text(
                                                      v21Str(
                                                          p['policy_name'] ??
                                                              p['policyName'],
                                                          '策略 #${p['id']}'),
                                                      style: const TextStyle(
                                                        fontWeight:
                                                            FontWeight.w700,
                                                        fontSize: 13,
                                                      ),
                                                    ),
                                                    const SizedBox(width: 8),
                                                    V21Badge(
                                                      v21Str(p['policy_type'] ??
                                                          p['policyType']),
                                                      tone: V21Tone.info,
                                                    ),
                                                  ],
                                                ),
                                                const SizedBox(height: 4),
                                                Text(
                                                  '权限码：${v21Str(p['permission_code'] ?? p['permissionCode'])} · 规则：${v21Str(p['config_json'] ?? p['configJson'], '-')}',
                                                  style: TextStyle(
                                                    fontSize: 11.5,
                                                    color: context.v21Ink2,
                                                  ),
                                                ),
                                              ],
                                            ),
                                          ),
                                          TextButton(
                                            onPressed: () =>
                                                _openAssignPolicyDialog(p),
                                            child: const Text('绑定角色'),
                                          ),
                                          TextButton(
                                            onPressed: () => _deletePolicy(p),
                                            child: Text(
                                              '删除',
                                              style: TextStyle(
                                                color: context.v21Danger,
                                              ),
                                            ),
                                          ),
                                        ],
                                      ),
                                    ),
                                ],
                              ),
                  );

                  final simCard = V21Card(
                    title: '实时动态策略试算器',
                    subtitle: '直连后端 POST /admin/access/evaluate 实时判定是否放行或需上级授权',
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        if (_employees.isNotEmpty)
                          DropdownButtonFormField<int>(
                            isExpanded: true,
initialValue: _simEmployeeId,
                            decoration: const InputDecoration(labelText: '模拟操作员工'),
                            items: [
                              for (final e in _employees)
                                DropdownMenuItem(
                                  value: v21Int(e['id'] ?? e['adminId']),
                                  child: Text(
                                    '${v21Str(e['realName'] ?? e['userName'], '员工')} (#${e['id'] ?? e['adminId']})',
                                  ),
                                ),
                            ],
                            onChanged: (v) => setState(() => _simEmployeeId = v),
                          )
                        else
                          V21Badge(
                            '当前试算员工 ID：${_simEmployeeId ?? 1}',
                            tone: V21Tone.info,
                          ),
                        const SizedBox(height: 10),
                        DropdownButtonFormField<String>(
                          isExpanded: true,
initialValue: _simPermission,
                          decoration: const InputDecoration(labelText: '测试操作权限'),
                          items: const [
                            DropdownMenuItem(
                                value: 'order:operate',
                                child: Text('订单操作 / 折扣加菜 (order:operate)')),
                            DropdownMenuItem(
                                value: 'cashier:operate',
                                child: Text('收银台操作 (cashier:operate)')),
                            DropdownMenuItem(
                                value: 'user:points',
                                child: Text('会员余额操作 (user:points)')),
                          ],
                          onChanged: (v) {
                            if (v != null) setState(() => _simPermission = v);
                          },
                        ),
                        const SizedBox(height: 10),
                        Row(
                          children: [
                            Expanded(
                              child: TextField(
                                controller: _simDiscountCtrl,
                                keyboardType: TextInputType.number,
                                decoration: const InputDecoration(
                                  labelText: '模拟折扣率 (0.75=7.5折)',
                                ),
                              ),
                            ),
                            const SizedBox(width: 10),
                            Expanded(
                              child: TextField(
                                controller: _simAmountCtrl,
                                keyboardType: TextInputType.number,
                                decoration: const InputDecoration(
                                  labelText: '模拟操作金额 (元)',
                                ),
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 12),
                        FilledButton.icon(
                          onPressed: _evaluating ? null : _runEvaluate,
                          icon: const Icon(Icons.play_arrow_rounded, size: 17),
                          label: Text(_evaluating ? '实时判定中...' : '执行服务端策略试算'),
                        ),
                        if (_evalResult != null) ...[
                          const SizedBox(height: 12),
                          Container(
                            padding: const EdgeInsets.all(12),
                            decoration: BoxDecoration(
                              color: context.v21Subtle,
                              borderRadius: BorderRadius.circular(8),
                              border: Border.all(color: context.v21Border),
                            ),
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Row(
                                  children: [
                                    const Text(
                                      '服务端判定结论：',
                                      style: TextStyle(
                                          fontWeight: FontWeight.w700,
                                          fontSize: 12),
                                    ),
                                    V21Badge(
                                      outcome.isEmpty ? 'UNKNOWN' : outcome,
                                      tone: outcomeTone,
                                    ),
                                  ],
                                ),
                                const SizedBox(height: 6),
                                Text(
                                  v21Str(_evalResult?['explanation'], '-'),
                                  style: TextStyle(
                                    fontSize: 12,
                                    color: context.v21Ink,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ],
                    ),
                  );

                  if (!wide) {
                    return Column(
                      children: [
                        policiesCard,
                        const SizedBox(height: 14),
                        simCard,
                      ],
                    );
                  }
                  return Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Expanded(flex: 6, child: policiesCard),
                      const SizedBox(width: 14),
                      Expanded(flex: 4, child: simCard),
                    ],
                  );
                },
              ),
            ],
          ),
    );
  }
}
