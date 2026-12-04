import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter/material.dart';

import '../../../core/admin_api_client.dart';
import '../data/saas_api.dart';
import '../data/saas_files.dart';
import 'saas_widgets.dart';

class SaasSettingsPane extends StatefulWidget {
  const SaasSettingsPane(
    this.api,
    this.tenant,
    this.onRosterChanged, {
    super.key,
  });
  final SaasApi api;
  final SaasTenant tenant;
  final VoidCallback onRosterChanged;

  @override
  State<SaasSettingsPane> createState() => _SaasSettingsPaneState();
}

class _SaasSettingsPaneState extends State<SaasSettingsPane>
    with SaasOperations<SaasSettingsPane> {
  static const lifecycle = '/lifecycle';
  static const collectionLabels = {
    'tenant': '租户资料',
    'stores': '门店资料',
    'members': '成员与权限',
    'invitations': '邀请',
    'audit': '操作记录',
    'analytics-batches': '分析导入批次',
    'analytics-sales': '导入销售记录',
    'analytics-reports': '经营诊断',
    'analytics-pos-bindings': '历史 POS 绑定',
    'analytics-pos-days': '已导入的 POS 营业日',
    'scheduled-reports': '自动经营报告',
    'scheduled-report-settings': '自动经营报告计划',
    'billing-orders': '订阅账单',
    'custom-roles': '自定义角色',
  };
  SaasTenant get tenant => widget.tenant;

  Future<List<SaasRow>> _readCollection(String collection) async {
    final rows = <SaasRow>[];
    var after = 0;
    do {
      final page = await widget.api.get(
        '$lifecycle/export',
        query: {
          'tenantId': tenant.id,
          'collection': collection,
          'afterId': after,
          'limit': 25,
        },
      );
      if (saasId(page['tenantId']) != tenant.id ||
          page['collection'] != collection ||
          page['rows'] is! List) {
        throw const ApiException('导出范围校验失败，请刷新后重试。');
      }
      rows.addAll(saasRows(page['rows']));
      final next = saasId(page['nextAfterId']);
      if (next == null) return rows;
      if (next <= after) throw const ApiException('导出分页异常，请重试。');
      after = next;
    } while (mounted);
    return rows;
  }

  Future<void> _export() => runOperation(() async {
    final collections = await _readCollection('collections');
    if (!mounted) return null;
    final options = <String, String>{'all': '全部可导出数据'};
    for (final row in collections) {
      final code = saasText(row['collection'], '');
      if (code.isNotEmpty) options[code] = collectionLabels[code] ?? code;
    }
    if (options.length == 1) throw const ApiException('当前没有可导出的数据集合。');
    final values = await saasForm(
      context,
      '导出租户数据',
      [SaasInput('collection', '数据范围', initial: 'all', options: options)],
      description: '租户「${tenant.name}」 · 编号 ${tenant.id}',
      confirmLabel: '下载 JSON',
    );
    if (values == null || !mounted) return null;
    final selection = values['collection']!;
    final selected = selection == 'all' ? options.keys.skip(1) : [selection];
    final data = <String, List<SaasRow>>{};
    for (final collection in selected) {
      data[collection] = await _readCollection(collection);
      if (!mounted) return null;
    }
    final json = const JsonEncoder.withIndent(
      '  ',
    ).convert({'tenantId': tenant.id, 'collections': data});
    final name =
        'opendine-tenant-${tenant.id}-${saasDate(DateTime.now())}.json';
    if (!await saveSaasFile(name, Uint8List.fromList(utf8.encode(json)))) {
      return null;
    }
    return '已生成租户数据导出文件。';
  });

  Future<void> _change(String action) async {
    final labels = {
      'suspend': ('停用分析租户', '停用后将暂停分析租户的使用。之后可以恢复或导出。'),
      'resume': ('恢复分析租户', '恢复后，已授权成员可重新访问门店。'),
      'leave': ('退出租户', '退出后，你在租户内的门店访问权限会被撤销。'),
    };
    final (title, instructions) = labels[action]!;
    if (!await saasConfirm(
          context,
          title,
          '租户「${tenant.name}」\n$instructions',
          title,
        ) ||
        !mounted)
      return;
    await runOperation(() async {
      final result = await widget.api.post('$lifecycle/$action', {
        'tenantId': tenant.id,
      });
      if (action != 'leave' &&
          result['status'] != (action == 'suspend' ? 'SUSPENDED' : 'ACTIVE')) {
        throw const ApiException('尚未收到租户状态确认，请刷新后核对。');
      }
      if (mounted) widget.onRosterChanged();
      return '$title已完成。';
    });
  }

  Future<void> _delete() async {
    final phrase = 'DELETE ${tenant.id}';
    final values = await saasForm(
      context,
      '永久删除租户',
      [SaasInput('confirm', '输入 $phrase', maxLength: phrase.length)],
      description:
          '租户「${tenant.name}」· 编号 ${tenant.id}。删除将清理分析数据及成员授权，无法撤销。请先保存需要的数据。',
      confirmLabel: '确认删除',
    );
    if (values == null || !mounted) return;
    if (values['confirm'] != phrase) {
      setState(() {
        feedback = '确认文本必须为 $phrase。';
        failed = true;
      });
      return;
    }
    await runOperation(() async {
      final result = await widget.api.post('$lifecycle/delete', {
        'tenantId': tenant.id,
        'confirmation': phrase,
      });
      if (result['status'] != 'DELETED') {
        throw const ApiException('尚未收到删除确认，请刷新后核对。');
      }
      if (mounted) widget.onRosterChanged();
      return '租户已删除。';
    });
  }

  @override
  Widget build(BuildContext context) => ListView(
    children: [
      operationStatus(context),
      SaasSection(
        title: '租户资料',
        children: [
          SaasLine(
            tenant.name,
            description:
                '租户编号 ${tenant.id} · ${saasStatus(tenant.row['status'])}',
          ),
          if (tenant.owner)
            SaasLine(
              '数据导出',
              description: '按可用的数据集合下载 JSON 文件。',
              actions: [
                OutlinedButton(
                  onPressed: busy ? null : _export,
                  child: const Text('导出数据'),
                ),
              ],
            ),
          if (tenant.owner)
            SaasLine(
              '租户状态',
              actions: [
                OutlinedButton(
                  onPressed: busy
                      ? null
                      : () => _change(tenant.active ? 'suspend' : 'resume'),
                  child: Text(tenant.active ? '停用租户' : '恢复租户'),
                ),
              ],
            ),
          if (!tenant.owner)
            SaasLine(
              '退出租户',
              actions: [
                OutlinedButton(
                  onPressed: busy ? null : () => _change('leave'),
                  child: const Text('退出租户'),
                ),
              ],
            ),
        ],
      ),
      if (tenant.owner)
        SaasSection(
          title: '删除租户',
          children: [
            SaasLine(
              '永久删除',
              description: tenant.active ? '请先停用租户。' : '删除前请导出需要保留的数据。',
              actions: [
                OutlinedButton(
                  onPressed: busy || tenant.active ? null : _delete,
                  style: OutlinedButton.styleFrom(
                    foregroundColor: Theme.of(context).colorScheme.error,
                  ),
                  child: const Text('删除租户'),
                ),
              ],
            ),
          ],
        ),
    ],
  );
}
