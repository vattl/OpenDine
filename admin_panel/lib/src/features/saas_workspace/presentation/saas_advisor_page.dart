import 'dart:convert';

import 'package:flutter/material.dart';

import '../data/saas_workspace_repository.dart';

const _muted = Color(0xff6b7280);
const _danger = Color(0xffdc2626);

/// T3-05 AI 经营参谋：诊断触发、结论/假设/建议动作卡片与商家反馈。
class SaasAdvisorPage extends StatefulWidget {
  const SaasAdvisorPage({
    super.key,
    required this.repository,
    this.currentShopId,
  });

  final SaasWorkspaceRepository repository;
  final int? currentShopId;

  @override
  State<SaasAdvisorPage> createState() => _SaasAdvisorPageState();
}

class _SaasAdvisorPageState extends State<SaasAdvisorPage> {
  bool _loading = true;
  bool _running = false;
  String? _error;
  List<Map<String, dynamic>> _reports = const [];
  Map<String, dynamic>? _latestPayload;
  int? _latestReportId;

  @override
  void initState() {
    super.initState();
    _loadReports();
  }

  Future<void> _loadReports() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final list = await widget.repository.loadAiReports();
      Map<String, dynamic>? latest;
      int? latestId;
      if (list.isNotEmpty) {
        latestId = (list.first['id'] as num?)?.toInt();
        final rawJson = list.first['reportJson']?.toString();
        if (rawJson != null && rawJson.isNotEmpty) {
          final decoded = jsonDecode(rawJson);
          if (decoded is Map<String, dynamic>) {
            latest = decoded;
          }
        }
      }
      if (!mounted) return;
      setState(() {
        _reports = list;
        _latestPayload = latest;
        _latestReportId = latestId;
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = e.toString();
        _loading = false;
      });
    }
  }

  Future<void> _runDiagnosis() async {
    setState(() => _running = true);
    try {
      final res = await widget.repository.runAiDiagnosis();
      if (!mounted) return;
      final cached = res['cached'] == true;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(cached ? '命中同源指纹缓存（未重复扣减 AI 额度）' : '已完成 AI 经营诊断'),
        ),
      );
      await _loadReports();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('诊断未执行：$e')),
      );
    } finally {
      if (mounted) setState(() => _running = false);
    }
  }

  Future<void> _feedback(int reportId, String status) async {
    try {
      await widget.repository.submitAiFeedback(
        reportId: reportId,
        feedbackStatus: status,
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已记录反馈：$status')),
      );
      await _loadReports();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('反馈失败：$e')),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    if (_loading) {
      return const Center(child: CircularProgressIndicator());
    }
    if (_error != null) {
      return Center(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Text('加载失败：$_error', style: const TextStyle(color: _danger)),
            const SizedBox(height: 12),
            ElevatedButton(onPressed: _loadReports, child: const Text('重试')),
          ],
        ),
      );
    }

    final findings = (_latestPayload?['findings'] as List?) ?? const [];

    return SingleChildScrollView(
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      'AI 经营参谋工作台',
                      style: TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
                    ),
                    SizedBox(height: 4),
                    Text(
                      '基于规范事实指标执行 4 类异常规则检测，严格区分事实、假设归因与可执行动作。',
                      style: TextStyle(color: _muted, fontSize: 13),
                    ),
                  ],
                ),
              ),
              ElevatedButton.icon(
                onPressed: _running ? null : _runDiagnosis,
                icon: const Icon(Icons.auto_awesome),
                label: Text(_running ? '诊断中...' : '立即执行 AI 诊断'),
              ),
            ],
          ),
          const SizedBox(height: 16),
          if (_latestPayload != null)
            Card(
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Expanded(
                          child: Text(
                            _latestPayload!['headline']?.toString() ?? '最新诊断报告',
                            style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
                          ),
                        ),
                        if (_latestReportId != null) ...[
                          TextButton.icon(
                            onPressed: () => _feedback(_latestReportId!, 'HELPFUL'),
                            icon: const Icon(Icons.thumb_up_outlined, size: 16),
                            label: const Text('有帮助'),
                          ),
                          TextButton.icon(
                            onPressed: () => _feedback(_latestReportId!, 'NOT_HELPFUL'),
                            icon: const Icon(Icons.thumb_down_outlined, size: 16),
                            label: const Text('需改进'),
                          ),
                        ],
                      ],
                    ),
                    const SizedBox(height: 12),
                    if (findings.isEmpty)
                      const Text('当前未命中异常规则或数据不足。', style: TextStyle(color: _muted))
                    else
                      for (final raw in findings)
                        if (raw is Map)
                          Container(
                            margin: const EdgeInsets.only(bottom: 10),
                            padding: const EdgeInsets.all(12),
                            decoration: BoxDecoration(
                              border: Border.all(color: const Color(0xffe5e7eb)),
                              borderRadius: BorderRadius.circular(8),
                            ),
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  '[${raw['severity'] ?? ''}] ${raw['ruleCode'] ?? ''} · 指标 ${raw['metricId'] ?? ''}',
                                  style: const TextStyle(fontWeight: FontWeight.w600),
                                ),
                                const SizedBox(height: 4),
                                Text('事实：${raw['fact'] ?? ''}'),
                                Text('假设归因：${raw['hypothesis'] ?? ''}', style: const TextStyle(color: _muted)),
                                Text('建议动作：${raw['recommendedAction'] ?? ''}'),
                              ],
                            ),
                          ),
                  ],
                ),
              ),
            ),
          const SizedBox(height: 16),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text('历史诊断记录', style: TextStyle(fontSize: 16, fontWeight: FontWeight.w600)),
                  const SizedBox(height: 8),
                  if (_reports.isEmpty)
                    const Text('暂无诊断记录，点击右上角「立即执行 AI 诊断」生成首份报告。', style: TextStyle(color: _muted))
                  else
                    for (final r in _reports)
                      ListTile(
                        dense: true,
                        title: Text('#${r['id']}  ${r['reportType'] ?? ''}  [${r['status'] ?? ''}]'),
                        subtitle: Text('命中规则 ${r['findingsCount'] ?? 0} 项 · 反馈：${r['feedbackStatus'] ?? 'NONE'}'),
                      ),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }
}
