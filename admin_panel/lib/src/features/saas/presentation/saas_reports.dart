import 'package:flutter/material.dart';

import '../data/saas_api.dart';
import 'saas_widgets.dart';

class SaasReportsPane extends StatefulWidget {
  const SaasReportsPane(this.api, this.tenant, this.store, {super.key});

  final SaasApi api;
  final SaasTenant tenant;
  final SaasStore store;

  @override
  State<SaasReportsPane> createState() => _SaasReportsPaneState();
}

class _SaasReportsPaneState extends State<SaasReportsPane>
    with SaasOperations<SaasReportsPane> {
  static const weekdays = ['一', '二', '三', '四', '五', '六', '日'];
  static const reportKinds = {'DAILY': '日报', 'WEEKLY': '周报'};
  static const reportActions = {
    'CHECK_SALES_MIX': '核对销售构成',
    'CHECK_ORDER_VOLUME': '核对订单量',
    'REVIEW_REFUND_WORKFLOW': '检查退款流程',
  };
  static const metricLabels = {'netReceiptsFen': '净实收', 'orders': '有效订单'};
  SaasRow? settings;
  List<SaasRow>? rows;
  int? nextAfterId;
  String? kind;
  String get path => widget.api.scoped(widget.store, 'scheduled-reports');

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) => _load());
  }

  Future<void> _load({int? afterId}) => runOperation(() async {
    final page = await widget.api.get(
      path,
      query: {
        'afterId': afterId ?? 0,
        'limit': 25,
        if (kind != null) 'kind': kind,
      },
    );
    if (!mounted) return null;
    setState(() {
      final items = saasRows(page['rows']);
      rows = afterId == null ? items : [...?rows, ...items];
      nextAfterId = saasId(page['nextAfterId']);
    });
    if (afterId == null && widget.tenant.owner) {
      final value = await widget.api.get('$path/settings');
      if (mounted) setState(() => settings = value);
    }
    return null;
  });

  Future<void> _configure() async {
    final current = settings!;
    final values = await saasForm(
      context,
      '自动经营报告设置',
      [
        SaasInput(
          'daily',
          '每日生成',
          initial: '${current['dailyEnabled']}',
          options: const {'true': '开启日报', 'false': '关闭日报'},
        ),
        SaasInput(
          'weekly',
          '每周生成',
          initial: '${current['weeklyEnabled']}',
          options: const {'true': '开启周报', 'false': '关闭周报'},
        ),
        SaasInput(
          'week',
          '每周起始日',
          initial: '${current['weekStartsOn']}',
          options: {for (var i = 0; i < 7; i++) '${i + 1}': '周${weekdays[i]}'},
        ),
        SaasInput(
          'delay',
          '营业日结束后等待（分钟）',
          initial: '${current['delayMinutes']}',
          number: true,
          maxLength: 3,
        ),
      ],
      description:
          '门店时区 ${widget.store.timezone}，营业日切换 ${widget.store.settleTime}。等待范围为 30–180 分钟。',
    );
    if (values == null || !mounted) return;
    final delay = int.parse(values['delay']!);
    if (delay < 30 || delay > 180) {
      setState(() {
        feedback = '等待时间须在 30–180 分钟之间。';
        failed = true;
      });
      return;
    }
    await runOperation(() async {
      final value = await widget.api.command(
        'PUT',
        '$path/settings',
        body: {
          'dailyEnabled': values['daily'] == 'true',
          'weeklyEnabled': values['weekly'] == 'true',
          'weekStartsOn': int.parse(values['week']!),
          'delayMinutes': delay,
        },
      );
      if (mounted) setState(() => settings = value);
      return '自动报告设置已保存。';
    });
  }

  Future<void> _detail(int id) => runOperation(() async {
    final report = await widget.api.get('$path/$id');
    if (!mounted) return null;
    final evidence = saasRow(report['evidence']);
    final showCost = widget.tenant.allows('COST');
    await showDialog<void>(
      context: context,
      builder: (context) => AlertDialog(
        scrollable: true,
        title: Text(
          '${reportKinds[report['kind']] ?? '报告'} · ${saasStatus(report['status'])}',
        ),
        content: SizedBox(
          width: 545,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Text(
                '${saasText(report['from'])} 至 ${saasText(report['through'])}',
              ),
              const SizedBox(height: 12),
              const Text('本期'),
              SaasMetricGrid(saasRow(evidence['current']), showCost: showCost),
              const SizedBox(height: 12),
              const Text('对照期'),
              SaasMetricGrid(saasRow(evidence['baseline']), showCost: showCost),
              for (final change in saasRows(evidence['changes']))
                SaasLine(
                  metricLabels[change['metric']] ?? saasText(change['metric']),
                  description:
                      '本期 ${saasText(change['current'], '缺数')} · 对照 ${saasText(change['baseline'], '缺数')} · 变化 ${saasText(change['delta'], '缺数')}',
                ),
              if (saasRows(evidence['actions']).isNotEmpty) const Text('建议核对'),
              for (final entry in saasRows(evidence['actions']))
                Text(
                  reportActions[entry['action']] ?? saasText(entry['action']),
                ),
            ],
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
    return null;
  });

  @override
  Widget build(BuildContext context) {
    final current = settings;
    return ListView(
      children: [
        operationStatus(context),
        if (widget.tenant.owner)
          SaasSection(
            title: '自动生成',
            children: [
              if (current != null) ...[
                SaasLine(
                  '日报 ${current['dailyEnabled'] == true ? '已开启' : '已关闭'}',
                  description: '下次生成 ${saasTime(current['nextDailyAtMs'])}',
                ),
                SaasLine(
                  '周报 ${current['weeklyEnabled'] == true ? '已开启' : '已关闭'}',
                  description: '下次生成 ${saasTime(current['nextWeeklyAtMs'])}',
                ),
              ],
              saasActions([
                OutlinedButton(
                  onPressed: busy || current == null ? null : _configure,
                  child: const Text('编辑报告计划'),
                ),
                TextButton(
                  onPressed: busy ? null : () => _load(),
                  child: const Text('刷新'),
                ),
              ]),
            ],
          ),
        SaasSection(
          title: '历史日报与周报',
          children: [
            saasActions([
              for (final filter in <String?, String>{
                null: '全部',
                ...reportKinds,
              }.entries)
                FilterChip(
                  label: Text(filter.value),
                  selected: kind == filter.key,
                  onSelected: busy
                      ? null
                      : (_) {
                          setState(() {
                            kind = filter.key;
                            rows = null;
                            nextAfterId = null;
                          });
                          _load();
                        },
                ),
              if (!widget.tenant.owner)
                TextButton(
                  onPressed: busy ? null : () => _load(),
                  child: const Text('刷新'),
                ),
            ]),
            if (rows?.isEmpty == true) const Text('暂无已生成的报告。'),
            for (final report in rows ?? const <SaasRow>[])
              SaasLine(
                '${reportKinds[report['kind']] ?? '报告'} · ${saasStatus(report['status'])}',
                description:
                    '${saasText(report['from'])} 至 ${saasText(report['through'])}',
                actions: [
                  if (saasId(report['id']) case final id?)
                    TextButton(
                      onPressed: busy ? null : () => _detail(id),
                      child: const Text('查看报告'),
                    ),
                ],
              ),
            if (nextAfterId case final cursor?)
              TextButton(
                onPressed: busy ? null : () => _load(afterId: cursor),
                child: const Text('加载更多报告'),
              ),
          ],
        ),
      ],
    );
  }
}
