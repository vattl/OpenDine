import 'dart:typed_data';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';

import '../../../core/admin_api_client.dart';
import '../data/saas_api.dart';
import 'saas_widgets.dart';

class SaasAnalysisPane extends StatefulWidget {
  const SaasAnalysisPane(this.api, this.tenant, this.store, {super.key});

  final SaasApi api;
  final SaasTenant tenant;
  final SaasStore store;

  @override
  State<SaasAnalysisPane> createState() => _SaasAnalysisPaneState();
}

class _SaasAnalysisPaneState extends State<SaasAnalysisPane>
    with SaasOperations<SaasAnalysisPane> {
  late DateTimeRange dates;
  SaasRow? metrics;
  SaasRow? diagnosis;
  SaasRow? binding;

  static const _maxUpload = 1024 * 1024;
  String get path => widget.api.scoped(widget.store, 'analytics');
  SaasRow get period => {
    'from': saasDate(dates.start),
    'through': saasDate(dates.end),
  };

  @override
  void initState() {
    super.initState();
    final end = DateUtils.dateOnly(
      DateTime.now().subtract(const Duration(days: 2)),
    );
    dates = DateTimeRange(
      start: end.subtract(const Duration(days: 6)),
      end: end,
    );
    if (widget.tenant.owner) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) {
          runOperation(() async {
            await _loadBinding();
            return null;
          });
        }
      });
    }
  }

  Future<void> _loadBinding() async {
    final value = await widget.api.get('$path/pos-binding');
    if (mounted) setState(() => binding = value);
  }

  Future<void> _datePicker() async {
    final range = await showDateRangePicker(
      context: context,
      firstDate: DateTime(2000),
      lastDate: DateTime.now(),
      initialDateRange: dates,
      helpText: '选择已结束的营业日区间',
      saveText: '使用此区间',
    );
    if (range == null || !mounted) return;
    setState(() {
      dates = range;
      metrics = null;
      diagnosis = null;
    });
  }

  Future<void> _importFile(bool excel) => runOperation(() async {
    final extension = excel ? 'xlsx' : 'csv';
    final picked = await FilePicker.platform.pickFiles(
      type: FileType.custom,
      allowedExtensions: [extension],
      withReadStream: true,
    );
    if (picked == null) return null;
    final file = picked.files.single;
    if (file.size == 0 || file.size > _maxUpload) {
      throw const ApiException('请选择不超过 1 MiB 的非空文件。');
    }
    final stream = file.readStream;
    Uint8List? bytes = file.bytes;
    if (bytes == null && stream != null) {
      final contents = BytesBuilder(copy: false);
      await for (final chunk in stream) {
        if (contents.length + chunk.length > _maxUpload) {
          throw const ApiException('文件超过 1 MiB 上限。');
        }
        contents.add(chunk);
      }
      bytes = contents.takeBytes();
    }
    if (bytes == null || bytes.isEmpty || bytes.length > _maxUpload) {
      throw const ApiException('无法读取所选文件，请重新选择。');
    }
    if (!mounted) return null;
    final receipt = await widget.api.command(
      'POST',
      '$path/imports${excel ? '/excel' : ''}',
      query: period,
      bytes: bytes,
      contentType: excel ? SaasApi.excelType : 'text/csv;charset=utf-8',
    );
    return _importReceipt(receipt);
  });

  String? _importReceipt(SaasRow receipt) {
    if (!mounted) return null;
    final id = saasId(receipt['id']);
    if (id == null) throw const ApiException('服务未返回已保存的批次编号。');
    setState(() {
      metrics = null;
      diagnosis = null;
    });
    final action = receipt['replayed'] == true ? '已存在' : '已导入';
    return '批次 #$id $action，共 ${saasText(receipt['rowCount'])} 条记录。';
  }

  Future<void> _bind() => runOperation(() async {
    final value = await showDialog<int>(
      context: context,
      builder: (_) => _SaasLegacyShopPicker(widget.api),
    );
    if (value == null || !mounted) return null;
    final response = await widget.api.command(
      'PUT',
      '$path/pos-binding',
      body: {'legacyShopId': value},
    );
    if (mounted) setState(() => binding = response);
    return '历史 POS 门店已绑定。';
  });

  Future<void> _unbind() => runOperation(() async {
    if (!await saasConfirm(
      context,
      '撤销历史 POS 绑定',
      '撤销后，此分析门店将停止从该 POS 门店导入。已导入的批次仍可查询。',
      '撤销绑定',
    )) {
      return null;
    }
    if (!mounted) return null;
    await widget.api.command('DELETE', '$path/pos-binding');
    await _loadBinding();
    return '绑定已撤销。';
  });

  Future<void> _posImport() => runOperation(() async {
    final rows = dates.duration.inDays + 1;
    if (rows > 31) {
      throw const ApiException('单次 POS 导入最多覆盖 31 个营业日。');
    }
    if (!await saasConfirm(
      context,
      '导入历史 POS 数据',
      '导入 ${period['from']} 至 ${period['through']} 的已结日记录。',
      '导入',
    )) {
      return null;
    }
    if (!mounted) return null;
    return _importReceipt(
      await widget.api.post('$path/imports/pos', const {}, query: period),
    );
  });

  Future<void> _fetchMetrics() => runOperation(() async {
    final value = await widget.api.get('$path/metrics', query: period);
    if (mounted) setState(() => metrics = value);
    return null;
  });

  Future<void> _diagnose() => runOperation(() async {
    final value = await widget.api.post('$path/diagnoses', period);
    if (mounted) setState(() => diagnosis = value);
    return null;
  });

  Future<void> _readDiagnosis(int id) => runOperation(() async {
    final value = await widget.api.get('$path/diagnoses/$id');
    if (mounted) setState(() => diagnosis = value);
    return null;
  });

  Future<void> _lookupDiagnosis() async {
    final entry = await saasForm(context, '查询历史诊断', const [
      SaasInput('id', '诊断编号', number: true),
    ], confirmLabel: '查询');
    if (entry == null || !mounted) return;
    await _readDiagnosis(int.parse(entry['id']!));
  }

  @override
  Widget build(BuildContext context) {
    final tenant = widget.tenant;
    if (!tenant.active) {
      return const SaasSection(
        title: '租户已停用',
        children: [Text('恢复租户后可继续查询或导入经营数据。')],
      );
    }
    final current = metrics;
    final report = diagnosis;
    final canRead = tenant.allows('ANALYTICS');
    final canImport = tenant.allows('IMPORT');
    final canReadCost = tenant.allows('COST');
    return ListView(
      children: [
        operationStatus(context),
        SaasSection(
          title: '营业日范围',
          children: [
            Text(
              '${widget.store.timezone} · 每天 ${widget.store.settleTime} 开始营业日',
            ),
            saasActions([
              OutlinedButton.icon(
                onPressed: busy ? null : _datePicker,
                icon: const Icon(Icons.date_range_outlined),
                label: Text('${period['from']} 至 ${period['through']}'),
              ),
              if (canRead)
                FilledButton(
                  onPressed: busy ? null : _fetchMetrics,
                  child: const Text('查询指标'),
                ),
              if (canRead)
                OutlinedButton(
                  onPressed: busy ? null : _diagnose,
                  child: const Text('生成 AI 诊断'),
                ),
              if (canRead)
                TextButton(
                  onPressed: busy ? null : _lookupDiagnosis,
                  child: const Text('查询历史诊断'),
                ),
            ]),
            if (!canRead && !canImport) const Text('当前账号没有此门店的分析或导入权限。'),
          ],
        ),
        if (current != null) ...[
          SaasMetricGrid(current, showCost: canReadCost),
          const SizedBox(height: 12),
          SaasSection(
            title: '数据来源',
            children: [
              Text(
                '营业日覆盖 ${saasText(current['coveredDays'])} / ${saasText(current['expectedDays'])}'
                '${canReadCost ? ' · 成本覆盖 ${saasStatus(current['costCoverage'])}' : ''}',
              ),
              for (final source in saasRows(current['sources']))
                SaasLine(
                  '${saasText(source['sourceType'], '导入批次')} · #${saasText(source['id'])}',
                  description:
                      '${saasText(source['from'])} 至 ${saasText(source['through'])}',
                ),
            ],
          ),
        ],
        if (report != null)
          SaasSection(
            title: 'AI 诊断 · ${saasStatus(report['status'])}',
            children: [
              if (saasId(report['id']) case final id?)
                SelectableText('诊断编号 $id'),
              if (report['status'] == 'UNKNOWN')
                const Text('可比营业日、订单数量或成本信息不足。'),
              for (final action in saasRows(report['actions']))
                SaasLine(
                  _actionLabels[action['action']] ?? saasText(action['action']),
                  description:
                      '依据：${_evidenceLabels[action['evidence']] ?? saasText(action['evidence'])}',
                ),
              if (saasId(report['id']) case final int reportId)
                Align(
                  alignment: Alignment.centerLeft,
                  child: OutlinedButton(
                    onPressed: busy ? null : () => _readDiagnosis(reportId),
                    child: const Text('刷新诊断报告'),
                  ),
                ),
            ],
          ),
        if (canImport || tenant.owner)
          SaasSection(
            title: '数据导入',
            children: [
              const Text('文件须采用订单模板。请选择与文件一致的营业日期间。'),
              const SelectableText(
                '列顺序 externalOrderId、completedAt、paidFen、refundedFen、costFen。'
                '完成时间需带时区，金额以分为单位，成本可留空。',
              ),
              saasActions([
                if (canImport)
                  OutlinedButton(
                    onPressed: busy ? null : () => _importFile(false),
                    child: const Text('导入 CSV'),
                  ),
                if (canImport)
                  OutlinedButton(
                    onPressed: busy ? null : () => _importFile(true),
                    child: const Text('导入 Excel'),
                  ),
                if (tenant.owner)
                  OutlinedButton(
                    onPressed: busy || binding?['active'] != true
                        ? null
                        : _posImport,
                    child: const Text('导入历史 POS'),
                  ),
              ]),
              if (tenant.owner)
                SaasLine(
                  binding?['active'] == true
                      ? '已绑定 POS 门店 #${saasText(binding?['legacyShopId'])}'
                      : binding?['bound'] == true
                      ? '已绑定，当前无对应 POS 门店权限'
                      : '历史 POS 门店未绑定',
                  actions: [
                    OutlinedButton(
                      onPressed: busy ? null : _bind,
                      child: const Text('绑定 POS 门店'),
                    ),
                    if (binding?['bound'] == true)
                      TextButton(
                        onPressed: busy ? null : _unbind,
                        child: const Text('撤销绑定'),
                      ),
                  ],
                ),
            ],
          ),
      ],
    );
  }
}

const _actionLabels = {
  'CHECK_SALES_MIX': '检查销售结构',
  'REVIEW_DISCOUNTS': '核对折扣使用情况',
  'REVIEW_REFUND_WORKFLOW': '复核退款流程',
};

const _evidenceLabels = {
  'NET_RECEIPTS': '净实收',
  'AVERAGE_ORDER': '客单价',
  'REFUNDS': '退款',
};

class _SaasLegacyShopPicker extends StatefulWidget {
  const _SaasLegacyShopPicker(this.api);
  final SaasApi api;

  @override
  State<_SaasLegacyShopPicker> createState() => _SaasLegacyShopPickerState();
}

class _SaasLegacyShopPickerState extends State<_SaasLegacyShopPicker> {
  int page = 1;
  late Future<SaasRow> response = widget.api.legacyShops(page);

  void _page(int value) => setState(() {
    page = value;
    response = widget.api.legacyShops(page);
  });

  @override
  Widget build(BuildContext context) => AlertDialog(
    title: const Text('选择有权限的 POS 门店'),
    content: SizedBox(
      width: 440,
      child: FutureBuilder<SaasRow>(
        future: response,
        builder: (context, snapshot) {
          if (snapshot.connectionState != ConnectionState.done) {
            return const LinearProgressIndicator();
          }
          if (snapshot.hasError) {
            final error = snapshot.error;
            return Text(error is ApiException ? error.message : '门店加载失败。');
          }
          final data = snapshot.requireData;
          final shops = saasRows(data['list']);
          final total = saasId(data['total']) ?? 0;
          return ListView(
            shrinkWrap: true,
            children: [
              if (shops.isEmpty) const Text('没有可选择的 POS 门店。'),
              for (final shop in shops)
                ListTile(
                  title: Text(saasText(shop['name'])),
                  subtitle: Text('#${saasText(shop['id'])}'),
                  onTap: () {
                    final id = saasId(shop['id']);
                    if (id != null) Navigator.pop(context, id);
                  },
                ),
              saasActions([
                if (page > 1)
                  TextButton(
                    onPressed: () => _page(page - 1),
                    child: const Text('上一页'),
                  ),
                if (page * 100 < total)
                  TextButton(
                    onPressed: () => _page(page + 1),
                    child: const Text('下一页'),
                  ),
              ]),
            ],
          );
        },
      ),
    ),
    actions: [
      TextButton(
        onPressed: () => Navigator.pop(context),
        child: const Text('取消'),
      ),
    ],
  );
}
