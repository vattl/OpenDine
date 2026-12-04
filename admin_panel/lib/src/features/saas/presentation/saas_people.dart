import 'package:flutter/material.dart';

import '../data/saas_api.dart';
import 'saas_widgets.dart';

class SaasPeoplePane extends StatefulWidget {
  const SaasPeoplePane(
    this.api,
    this.tenant,
    this.stores,
    this.onRosterChanged, {
    super.key,
  });

  final SaasApi api;
  final SaasTenant? tenant;
  final List<SaasStore> stores;
  final VoidCallback onRosterChanged;

  @override
  State<SaasPeoplePane> createState() => _SaasPeoplePaneState();
}

class _SaasPeoplePaneState extends State<SaasPeoplePane>
    with SaasOperations<SaasPeoplePane> {
  static const lifecycle = '/lifecycle';
  final pages = <String, List<SaasRow>>{};
  final cursors = <String, int?>{};
  List<SaasRow>? roles;
  SaasTenant? get tenant => widget.tenant;
  bool get manages => tenant?.owner == true && tenant?.active == true;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) => _load());
  }

  Future<void> _readPage(String list, {int? after}) async {
    final response = await widget.api.get(
      list == 'inbox' ? '$lifecycle/invitations' : '$lifecycle/$list',
      query: {
        'afterId': after ?? 0,
        'limit': 25,
        if (list != 'inbox') 'tenantId': tenant!.id,
      },
    );
    if (!mounted) return;
    final page = saasRow(response['page']);
    setState(() {
      final rows = saasRows(page['rows']);
      pages[list] = after == null ? rows : [...?pages[list], ...rows];
      cursors[list] = saasId(page['nextAfterId']);
    });
  }

  Future<void> _readRoles() async {
    final response = await widget.api.get(
      '/roles',
      query: {'tenantId': tenant!.id},
    );
    if (mounted) setState(() => roles = saasRows(response['list']));
  }

  Future<void> _refresh() async => Future.wait([
    _readPage('inbox'),
    if (manages) ...[
      _readPage('members'),
      _readPage('invitations'),
      _readRoles(),
    ],
  ]);

  Future<void> _load() => runOperation(() async {
    await _refresh();
    return null;
  });

  Future<void> _mutate(
    String path,
    SaasRow body,
    String message, {
    bool refreshRoster = false,
  }) => runOperation(() async {
    await widget.api.post(path, body);
    if (!mounted) return null;
    if (refreshRoster) widget.onRosterChanged();
    await _refresh();
    return message;
  });

  Map<String, String> get storeOptions => {
    for (final store in widget.stores) '${store.id}': store.name,
  };

  Future<void> _invite() async {
    if (widget.stores.isEmpty) return;
    final values = await saasForm(
      context,
      '邀请成员',
      [
        const SaasInput('member', '已注册的后台账号 ID', number: true),
        SaasInput(
          'store',
          '首个授权门店',
          initial: storeOptions.keys.first,
          options: storeOptions,
        ),
        SaasInput(
          'role',
          '内置角色',
          initial: 'MEMBER',
          options: {
            for (final entry in saasRoleLabels.entries)
              if (entry.key != 'OWNER') entry.key: entry.value,
          },
        ),
      ],
      description: '受邀账号接受后获得所选门店权限。',
      confirmLabel: '发送邀请',
    );
    if (values == null || !mounted) return;
    await _mutate('$lifecycle/invite', {
      'tenantId': tenant!.id,
      'memberAdminId': int.parse(values['member']!),
      'storeId': int.parse(values['store']!),
      'roleCode': values['role'],
    }, '邀请已发送。');
  }

  Future<void> _invitation(SaasRow row, String operation, String label) async {
    if (!await saasConfirm(
          context,
          label,
          '${saasText(row['tenantName'])} · ${saasText(row['storeName'])}',
          label,
        ) ||
        !mounted)
      return;
    await _mutate(
      '$lifecycle/$operation',
      {'tenantId': saasId(row['tenantId']), 'invitationId': saasId(row['id'])},
      '$label已完成。',
      refreshRoster: operation == 'accept',
    );
  }

  Set<int> _grants(SaasRow member) {
    final raw = member['storeIds'];
    return raw is List ? raw.map(saasId).whereType<int>().toSet() : {};
  }

  Future<void> _manageGrant(SaasRow member, bool grant) async {
    final assigned = _grants(member);
    final stores = {
      for (final store in widget.stores)
        if (assigned.contains(store.id) != grant) '${store.id}': store.name,
    };
    if (stores.isEmpty) return;
    final label = grant ? '授予门店权限' : '撤销门店权限';
    final values = await saasForm(
      context,
      label,
      [SaasInput('store', '门店', initial: stores.keys.first, options: stores)],
      description: '账号 #${saasText(member['id'])}',
      confirmLabel: label,
    );
    if (values == null || !mounted) return;
    await _mutate('$lifecycle/${grant ? 'grant' : 'revoke'}', {
      'tenantId': tenant!.id,
      'memberAdminId': saasId(member['id']),
      'storeId': int.parse(values['store']!),
    }, '$label已完成。');
  }

  Future<void> _remove(SaasRow member) async {
    final label = '移除成员';
    if (!await saasConfirm(
          context,
          label,
          '移除账号 #${saasText(member['id'])} 将撤销其本租户全部门店权限。',
          label,
        ) ||
        !mounted)
      return;
    await _mutate('$lifecycle/remove', {
      'tenantId': tenant!.id,
      'memberAdminId': saasId(member['id']),
    }, '成员已移除。');
  }

  Future<void> _configureRole([SaasRow? role]) async {
    final permissions = role?['permissions'];
    final values = await saasForm(
      context,
      role == null ? '创建自定义角色' : '编辑自定义角色',
      [
        SaasInput(
          'name',
          '角色名称',
          initial: role == null ? '' : saasText(role['name']),
          maxLength: 80,
        ),
        for (final entry in saasPermissionLabels.entries)
          if (entry.key != 'VIEW')
            SaasInput(
              entry.key,
              entry.value,
              initial: permissions is List && permissions.contains(entry.key)
                  ? 'yes'
                  : 'no',
              options: const {'yes': '允许', 'no': '不允许'},
            ),
      ],
      description: '角色始终可以查看已经授权的门店。允许查看成本需同时开启经营分析。',
    );
    if (values == null || !mounted) return;
    if (values['COST'] == 'yes' && values['ANALYTICS'] != 'yes') {
      setState(() {
        failed = true;
        feedback = '查看成本及毛利需要查看经营分析权限。';
      });
      return;
    }
    await _mutate('/roles/save', {
      'tenantId': tenant!.id,
      if (role != null) 'roleId': saasId(role['id']),
      'name': values['name'],
      'permissions': [
        'VIEW',
        for (final key in saasPermissionLabels.keys)
          if (values[key] == 'yes') key,
      ],
    }, '角色已保存。');
  }

  Future<void> _assignRole(SaasRow member) async {
    final options = {
      'default': '恢复内置角色',
      for (final role in roles ?? const <SaasRow>[])
        if (role['status'] == 'ACTIVE' && saasId(role['id']) != null)
          '${role['id']}': saasText(role['name']),
    };
    final existing = '${member['customRoleId']}';
    final values = await saasForm(context, '设置成员角色', [
      SaasInput(
        'role',
        '生效角色',
        initial: options.containsKey(existing) ? existing : 'default',
        options: options,
      ),
    ], description: '权限应用于账号 #${saasText(member['id'])} 已授权的门店。');
    if (values == null || !mounted) return;
    await _mutate('/roles/assign', {
      'tenantId': tenant!.id,
      'memberAdminId': saasId(member['id']),
      'roleId': saasId(values['role']),
    }, '成员角色已更新。');
  }

  Future<void> _disableRole(SaasRow role) async {
    if (!await saasConfirm(
          context,
          '停用自定义角色',
          '停用「${saasText(role['name'])}」后，成员须由所有者重新指定角色。',
          '停用角色',
        ) ||
        !mounted)
      return;
    await _mutate('/roles/disable', {
      'tenantId': tenant!.id,
      'roleId': saasId(role['id']),
    }, '角色已停用。');
  }

  Widget _more(String list) => TextButton(
    onPressed: busy
        ? null
        : () => runOperation(() async {
            await _readPage(list, after: cursors[list]);
            return null;
          }),
    child: const Text('加载更多'),
  );

  @override
  Widget build(BuildContext context) => ListView(
    children: [
      operationStatus(context),
      SaasSection(
        title: '收到的邀请',
        children: [
          if (pages['inbox']?.isEmpty == true) const Text('暂无待处理邀请。'),
          for (final row in pages['inbox'] ?? const <SaasRow>[])
            SaasLine(
              '${saasText(row['tenantName'])} · ${saasText(row['storeName'])}',
              description:
                  '${saasRoleLabels[row['roleCode']] ?? saasText(row['roleCode'])} · 有效至 ${saasTime(row['expiresAtMs'])}',
              actions: [
                FilledButton(
                  onPressed: busy
                      ? null
                      : () => _invitation(row, 'accept', '接受邀请'),
                  child: const Text('接受'),
                ),
                OutlinedButton(
                  onPressed: busy
                      ? null
                      : () => _invitation(row, 'decline', '拒绝邀请'),
                  child: const Text('拒绝'),
                ),
              ],
            ),
          saasActions([
            TextButton(onPressed: busy ? null : _load, child: const Text('刷新')),
            if (cursors['inbox'] != null) _more('inbox'),
          ]),
        ],
      ),
      if (manages) ...[
        SaasSection(
          title: '租户成员',
          children: [
            Align(
              alignment: Alignment.centerLeft,
              child: FilledButton(
                onPressed: busy || widget.stores.isEmpty ? null : _invite,
                child: const Text('邀请成员'),
              ),
            ),
            for (final member in pages['members'] ?? const <SaasRow>[])
              SaasLine(
                '账号 #${saasText(member['id'])}',
                description:
                    '${saasRoleLabels[member['roleCode']] ?? saasText(member['roleCode'])} · ${saasStatus(member['status'])}'
                    '${member['customRoleId'] == null ? '' : ' · 自定义角色 #${member['customRoleId']}'}\n'
                    '${member['roleCode'] == 'OWNER' ? '全部门店' : _grants(member).map((id) => storeOptions['$id'] ?? '#$id').join('、')}',
                actions: [
                  if (member['roleCode'] != 'OWNER' &&
                      member['status'] == 'ACTIVE') ...[
                    TextButton(
                      onPressed:
                          busy ||
                              !widget.stores.any(
                                (store) => !_grants(member).contains(store.id),
                              )
                          ? null
                          : () => _manageGrant(member, true),
                      child: const Text('授权门店'),
                    ),
                    TextButton(
                      onPressed:
                          busy ||
                              !widget.stores.any(
                                (store) => _grants(member).contains(store.id),
                              )
                          ? null
                          : () => _manageGrant(member, false),
                      child: const Text('撤销授权'),
                    ),
                    TextButton(
                      onPressed: busy || roles == null
                          ? null
                          : () => _assignRole(member),
                      child: const Text('设置角色'),
                    ),
                    TextButton(
                      onPressed: busy ? null : () => _remove(member),
                      child: const Text('移除'),
                    ),
                  ],
                ],
              ),
            if (cursors['members'] != null) _more('members'),
          ],
        ),
        SaasSection(
          title: '已发送的邀请',
          children: [
            if (pages['invitations']?.isEmpty == true) const Text('暂无已发送的邀请。'),
            for (final row in pages['invitations'] ?? const <SaasRow>[])
              SaasLine(
                '账号 #${saasText(row['memberAdminId'])} · ${saasText(row['storeName'])}',
                description: saasStatus(row['status']),
                actions: [
                  if (row['status'] == 'PENDING')
                    TextButton(
                      onPressed: busy
                          ? null
                          : () => _invitation(row, 'revoke-invite', '撤回邀请'),
                      child: const Text('撤回'),
                    ),
                ],
              ),
            if (cursors['invitations'] != null) _more('invitations'),
          ],
        ),
        SaasSection(
          title: '自定义角色',
          children: [
            Align(
              alignment: Alignment.centerLeft,
              child: OutlinedButton(
                onPressed: busy || roles == null
                    ? null
                    : () => _configureRole(),
                child: const Text('创建角色'),
              ),
            ),
            for (final role in roles ?? const <SaasRow>[])
              SaasLine(
                saasText(role['name']),
                description:
                    '${saasStatus(role['status'])} · ${(role['permissions'] is List ? role['permissions'] as List : const []).map((permission) => saasPermissionLabels[permission] ?? saasText(permission)).join('、')}',
                actions: [
                  if (role['status'] == 'ACTIVE') ...[
                    TextButton(
                      onPressed: busy ? null : () => _configureRole(role),
                      child: const Text('编辑'),
                    ),
                    TextButton(
                      onPressed: busy ? null : () => _disableRole(role),
                      child: const Text('停用'),
                    ),
                  ],
                ],
              ),
          ],
        ),
      ],
    ],
  );
}
