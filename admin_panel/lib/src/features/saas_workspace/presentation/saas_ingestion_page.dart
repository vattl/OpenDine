import 'package:flutter/material.dart';

import '../data/saas_workspace_repository.dart';

const _mutedColor = Color(0xff6b7280);
const _dangerColor = Color(0xffdc2626);

/// T2-05 Web 运营后台：CSV 历史订单导入、POS 规范投影、批次撤销与多日趋势预览。
class SaasIngestionPage extends StatefulWidget {
  const SaasIngestionPage({
    super.key,
    required this.repository,
    this.currentShopId,
  });

  final SaasWorkspaceRepository repository;
  final int? currentShopId;

  @override
  State<SaasIngestionPage> createState() => _SaasIngestionPageState();
}

class _SaasIngestionPageState extends State<SaasIngestionPage> {
  final _fileNameController = TextEditingController(text: 'orders_import.csv');
  final _csvController = TextEditingController();
  String _provider = 'MEITUAN';

  bool _loading = true;
  bool _submitting = false;
  String? _error;
  String? _trendsLockedMessage;

  Map<String, dynamic> _health = const {};
  List<Map<String, dynamic>> _batches = const [];
  Map<String, dynamic> _trends = const {};

  @override
  void initState() {
    super.initState();
    _loadAll();
  }

  @override
  void dispose() {
    _fileNameController.dispose();
    _csvController.dispose();
    super.dispose();
  }

  Future<void> _loadAll() async {
    setState(() {
      _loading = true;
      _error = null;
      _trendsLockedMessage = null;
    });
    try {
      final results = await Future.wait([
        widget.repository.loadImportHealth(),
        widget.repository.loadImportBatches(),
      ]);
      Map<String, dynamic> trends = const {};
      String? lockedMsg;
      try {
        trends = await widget.repository.loadAnalyticsTrends();
      } catch (e) {
        lockedMsg = e.toString();
      }
      if (!mounted) return;
      setState(() {
        _health = results[0] as Map<String, dynamic>;
        _batches = results[1] as List<Map<String, dynamic>>;
        _trends = trends;
        _trendsLockedMessage = lockedMsg;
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

  Future<void> _submitCsv() async {
    final csv = _csvController.text.trim();
    if (csv.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('请先粘贴 CSV 内容或点击填充示例')),
      );
      return;
    }
    setState(() => _submitting = true);
    try {
      final res = await widget.repository.importCsvOrders(
        fileName: _fileNameController.text.trim().isEmpty
            ? 'orders_import.csv'
            : _fileNameController.text.trim(),
        externalProvider: _provider,
        csvContent: csv,
      );
      if (!mounted) return;
      final replay = res['idempotentReplay'] == true;
      final batch = (res['batch'] as Map?) ?? const {};
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            replay
                ? '命中 SHA-256 幂等重放（批次 #${batch['id'] ?? ''}）'
                : '导入完成：有效 ${batch['validRows'] ?? 0} 行，错误 ${batch['errorRows'] ?? 0} 行，去重 ${batch['duplicateRows'] ?? 0} 行',
          ),
        ),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('导入失败：$e')),
      );
    } finally {
      if (mounted) setState(() => _submitting = false);
    }
  }

  Future<void> _syncPos() async {
    setState(() => _submitting = true);
    try {
      final res = await widget.repository.syncPosToFacts();
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            'POS 投影完成：新增 ${res['syncedCount'] ?? 0} 笔，跳过已存在 ${res['skippedCount'] ?? 0} 笔',
          ),
        ),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('POS 投影失败：$e')),
      );
    } finally {
      if (mounted) setState(() => _submitting = false);
    }
  }

  Future<void> _rollback(int batchId) async {
    setState(() => _submitting = true);
    try {
      await widget.repository.rollbackImportBatch(batchId);
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已撤销批次 #$batchId 并清理对应事实订单')),
      );
      await _loadAll();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('撤销失败：$e')),
      );
    } finally {
      if (mounted) setState(() => _submitting = false);
    }
  }

  String _fenToYuan(Object? fenObj) {
    final fen = fenObj is num ? fenObj.toDouble() : double.tryParse('$fenObj') ?? 0;
    return '¥${(fen / 100.0).toStringAsFixed(2)}';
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
            Text('加载失败：$_error', style: const TextStyle(color: _dangerColor)),
            const SizedBox(height: 12),
            ElevatedButton(onPressed: _loadAll, child: const Text('重试')),
          ],
        ),
      );
    }

    final sources = (_health['sources'] as List?) ?? const [];
    final summary = (_trends['summary'] as Map?) ?? const {};
    final dq = (_trends['dataQuality'] as Map?) ?? const {};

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
                      '数据接入与规范事实中心',
                      style: TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
                    ),
                    SizedBox(height: 4),
                    Text(
                      '统一接收内部 POS 投影与第三方 CSV 账单，支持 SHA-256 幂等防重传与批次可追溯撤销。',
                      style: TextStyle(color: _mutedColor, fontSize: 13),
                    ),
                  ],
                ),
              ),
              OutlinedButton.icon(
                onPressed: _submitting ? null : _syncPos,
                icon: const Icon(Icons.sync, size: 18),
                label: const Text('同步内部 POS 订单'),
              ),
              const SizedBox(width: 8),
              IconButton(onPressed: _loadAll, icon: const Icon(Icons.refresh)),
            ],
          ),
          const SizedBox(height: 16),
          Wrap(
            spacing: 12,
            runSpacing: 12,
            children: [
              _kpiCard('已接入数据源', '${sources.length} 个'),
              _kpiCard('规范事实订单数', '${_health['factOrderCount'] ?? 0} 笔'),
              _kpiCard('累计实收净额', _fenToYuan(_health['totalNetAmountFen'])),
              _kpiCard('累计退款总额', _fenToYuan(_health['totalRefundAmountFen'])),
            ],
          ),
          const SizedBox(height: 20),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text(
                    'CSV 历史/外部订单导入',
                    style: TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
                  ),
                  const SizedBox(height: 12),
                  Row(
                    children: [
                      SizedBox(
                        width: 180,
                        child: DropdownButtonFormField<String>(
                          initialValue: _provider,
                          decoration: const InputDecoration(labelText: '外部来源'),
                          items: const [
                            DropdownMenuItem(value: 'MEITUAN', child: Text('美团外卖/POS')),
                            DropdownMenuItem(value: 'ELEME', child: Text('饿了么')),
                            DropdownMenuItem(value: 'GENERIC_CSV', child: Text('通用 CSV')),
                          ],
                          onChanged: (v) {
                            if (v != null) setState(() => _provider = v);
                          },
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: TextField(
                          controller: _fileNameController,
                          decoration: const InputDecoration(labelText: '文件名'),
                        ),
                      ),
                      const SizedBox(width: 12),
                      TextButton(
                        onPressed: () {
                          _csvController.text =
                              '订单号,下单时间,渠道,应收金额,优惠金额,实收金额,件数\n'
                              'MT20261115001,2026-11-15 11:30:00,MEITUAN,88.00,8.00,80.00,2\n'
                              'MT20261115002,2026-11-15 12:10:00,MEITUAN,45.00,0,45.00,1';
                        },
                        child: const Text('填充示例 CSV'),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  TextField(
                    controller: _csvController,
                    maxLines: 5,
                    decoration: const InputDecoration(
                      labelText: 'CSV 内容（支持中英文表头：订单号/下单时间/应收金额/优惠金额/实收金额）',
                      alignLabelWithHint: true,
                    ),
                  ),
                  const SizedBox(height: 12),
                  ElevatedButton.icon(
                    onPressed: _submitting ? null : _submitCsv,
                    icon: const Icon(Icons.upload_file),
                    label: Text(_submitting ? '处理中...' : '提交导入并投影至事实表'),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 20),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text(
                    '导入批次历史与撤销（幂等防重传）',
                    style: TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
                  ),
                  const SizedBox(height: 12),
                  if (_batches.isEmpty)
                    const Text('暂无导入批次记录', style: TextStyle(color: _mutedColor))
                  else
                    for (final b in _batches)
                      ListTile(
                        dense: true,
                        title: Text('#${b['id']}  ${b['fileName'] ?? ''}  [${b['status'] ?? ''}]'),
                        subtitle: Text(
                          '覆盖 ${b['coverFrom'] ?? '-'} ~ ${b['coverTo'] ?? '-'} · '
                          '有效 ${b['validRows'] ?? 0} / 错误 ${b['errorRows'] ?? 0} / 去重 ${b['duplicateRows'] ?? 0}',
                        ),
                        trailing: b['status'] == 'ROLLED_BACK'
                            ? const Text('已撤销', style: TextStyle(color: _mutedColor))
                            : TextButton(
                                onPressed: _submitting
                                    ? null
                                    : () => _rollback((b['id'] as num).toInt()),
                                child: const Text('撤销批次'),
                              ),
                      ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 20),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text(
                    '专业版多日趋势与数据质量（Metric Engine v1）',
                    style: TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
                  ),
                  const SizedBox(height: 8),
                  if (_trendsLockedMessage != null)
                    Text(
                      '未解锁或暂不可用：$_trendsLockedMessage',
                      style: const TextStyle(color: _mutedColor),
                    )
                  else
                    Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          '口径版本：${_trends['metricVersion'] ?? '-'} · 覆盖天数：${dq['coverageDays'] ?? 0} 天 · '
                          '总实收：${_fenToYuan(summary['netAmountFen'])} · 退款率：${summary['refundRatePct'] ?? 0}%',
                        ),
                        const SizedBox(height: 4),
                        Text(
                          '成本状态：${dq['costDataStatus'] ?? 'UNKNOWN'}（成本不足时不估算净利润）',
                          style: const TextStyle(color: _mutedColor, fontSize: 12),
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

  Widget _kpiCard(String label, String value) {
    return SizedBox(
      width: 210,
      child: Card(
        child: Padding(
          padding: const EdgeInsets.all(14),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(label, style: const TextStyle(fontSize: 12, color: _mutedColor)),
              const SizedBox(height: 6),
              Text(value, style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w700)),
            ],
          ),
        ),
      ),
    );
  }
}
