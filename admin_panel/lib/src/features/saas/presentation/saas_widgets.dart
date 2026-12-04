import 'package:flutter/material.dart';

import '../../../core/admin_api_client.dart';
import '../data/saas_api.dart';

const saasRoleLabels = {
  'OWNER': '所有者',
  'MANAGER': '店长',
  'ANALYST': '分析员',
  'CASHIER': '收银员',
  'MEMBER': '普通成员',
};

const saasPermissionLabels = {
  'VIEW': '查看门店',
  'ANALYTICS': '查看经营分析',
  'IMPORT': '导入经营数据',
  'COST': '查看成本及毛利',
};

String saasStatus(Object? value) => switch (value) {
  'ACTIVE' => '已生效',
  'SUSPENDED' => '已停用',
  'PENDING' => '待确认',
  'PENDING_PAYMENT' => '待付款',
  'PAID' => '已付款',
  'FREE' => '未订阅',
  'EXPIRED' => '已到期',
  'COMPLETED' => '已生成',
  'COMPLETE' => '完整',
  'RUNNING' => '生成中',
  'UNKNOWN' => '资料不足',
  'NO_MATERIAL_CHANGE' => '暂无显著变化',
  'FAILED' => '处理失败',
  'ACCEPTED' => '已接受',
  'DECLINED' => '已拒绝',
  'REVOKED' => '已撤销',
  'DISABLED' => '已停用',
  'CANCELED' => '已取消',
  'REFUND_REQUESTED' => '已申请退款',
  'REFUNDING' => '退款处理中',
  'REFUNDED' => '已退款',
  'REFUND_FAILED' => '退款未完成',
  'REFUND_REJECTED' => '退款申请已拒绝',
  'DELETED' => '已删除',
  _ => saasText(value),
};

String saasDate(DateTime date) =>
    '${date.year.toString().padLeft(4, '0')}-'
    '${date.month.toString().padLeft(2, '0')}-'
    '${date.day.toString().padLeft(2, '0')}';

String saasTime(Object? value) {
  final date = value is num
      ? DateTime.fromMillisecondsSinceEpoch(value.toInt(), isUtc: true)
      : DateTime.tryParse('${value ?? ''}');
  if (date == null) return '—';
  final local = date.toLocal();
  return '${saasDate(local)} ${local.hour.toString().padLeft(2, '0')}:'
      '${local.minute.toString().padLeft(2, '0')}';
}

String saasMoney(Object? value) =>
    value is num ? '¥ ${(value / 100).toStringAsFixed(2)}' : '缺数';

class SaasSection extends StatelessWidget {
  const SaasSection({required this.title, required this.children, super.key});

  final String title;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) => Card(
    margin: const EdgeInsets.only(bottom: 12),
    child: Padding(
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(title, style: Theme.of(context).textTheme.titleMedium),
          const SizedBox(height: 12),
          for (final child in children)
            Padding(padding: const EdgeInsets.only(bottom: 8), child: child),
        ],
      ),
    ),
  );
}

class SaasLine extends StatelessWidget {
  const SaasLine(
    this.title, {
    this.description,
    this.actions = const [],
    super.key,
  });

  final String title;
  final String? description;
  final List<Widget> actions;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 4),
    child: LayoutBuilder(
      builder: (context, box) => Flex(
        direction: box.maxWidth < 580 ? Axis.vertical : Axis.horizontal,
        crossAxisAlignment: box.maxWidth < 580
            ? CrossAxisAlignment.start
            : CrossAxisAlignment.center,
        children: [
          if (box.maxWidth < 580)
            _label(context)
          else
            Expanded(child: _label(context)),
          if (actions.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(top: 4),
              child: Wrap(spacing: 8, runSpacing: 6, children: actions),
            ),
        ],
      ),
    ),
  );

  Widget _label(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(title, style: Theme.of(context).textTheme.titleSmall),
      if (description != null) Text(description!),
    ],
  );
}

mixin SaasOperations<T extends StatefulWidget> on State<T> {
  bool busy = false;
  String? feedback;
  bool failed = false;

  Future<void> runOperation(Future<String?> Function() operation) async {
    if (busy || !mounted) return;
    setState(() {
      busy = true;
      failed = false;
      feedback = null;
    });
    try {
      final message = await operation();
      if (mounted) setState(() => feedback = message);
    } on ApiException catch (error) {
      if (mounted) {
        setState(() {
          failed = true;
          feedback = error.message;
        });
      }
    } catch (_) {
      if (mounted) {
        setState(() {
          failed = true;
          feedback = '操作未完成，请检查文件或网络后重试。';
        });
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Widget operationStatus(BuildContext context) {
    final text = feedback;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (busy) const LinearProgressIndicator(minHeight: 2),
        if (text != null)
          Semantics(
            liveRegion: true,
            child: Padding(
              padding: const EdgeInsets.all(8),
              child: Text(
                text,
                style: TextStyle(
                  color: failed ? Theme.of(context).colorScheme.error : null,
                ),
              ),
            ),
          ),
      ],
    );
  }
}

class SaasInput {
  const SaasInput(
    this.name,
    this.label, {
    this.initial = '',
    this.options = const {},
    this.number = false,
    this.hint,
    this.maxLength = 120,
  });
  final String name;
  final String label;
  final String initial;
  final Map<String, String> options;
  final bool number;
  final String? hint;
  final int maxLength;
}

Future<Map<String, String>?> saasForm(
  BuildContext context,
  String title,
  List<SaasInput> fields, {
  String? description,
  String confirmLabel = '保存',
}) => showDialog<Map<String, String>>(
  context: context,
  builder: (_) => _SaasForm(
    title: title,
    fields: fields,
    description: description,
    confirmLabel: confirmLabel,
  ),
);

class _SaasForm extends StatefulWidget {
  const _SaasForm({
    required this.title,
    required this.fields,
    required this.description,
    required this.confirmLabel,
  });
  final String title;
  final List<SaasInput> fields;
  final String? description;
  final String confirmLabel;

  @override
  State<_SaasForm> createState() => _SaasFormState();
}

class _SaasFormState extends State<_SaasForm> {
  final _form = GlobalKey<FormState>();
  late final Map<String, String> values = {
    for (final field in widget.fields) field.name: field.initial,
  };

  @override
  Widget build(BuildContext context) => AlertDialog(
    title: Text(widget.title),
    scrollable: true,
    content: Form(
      key: _form,
      child: SizedBox(
        width: 420,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            if (widget.description != null) Text(widget.description!),
            for (final field in widget.fields)
              Padding(
                padding: const EdgeInsets.only(top: 12),
                child: field.options.isEmpty
                    ? TextFormField(
                        initialValue: field.initial,
                        maxLength: field.maxLength,
                        keyboardType: field.number
                            ? TextInputType.number
                            : TextInputType.text,
                        decoration: InputDecoration(
                          labelText: field.label,
                          hintText: field.hint,
                          counterText: '',
                        ),
                        validator: (input) {
                          final value = input?.trim() ?? '';
                          if (value.isEmpty) return '请输入${field.label}';
                          if (field.number && saasId(value) == null) {
                            return '请输入正整数';
                          }
                          return null;
                        },
                        onSaved: (value) =>
                            values[field.name] = (value ?? '').trim(),
                      )
                    : DropdownButtonFormField<String>(
                        initialValue: field.options.containsKey(field.initial)
                            ? field.initial
                            : null,
                        isExpanded: true,
                        decoration: InputDecoration(labelText: field.label),
                        items: [
                          for (final entry in field.options.entries)
                            DropdownMenuItem(
                              value: entry.key,
                              child: Text(
                                entry.value,
                                overflow: TextOverflow.ellipsis,
                              ),
                            ),
                        ],
                        onChanged: (_) {},
                        onSaved: (value) => values[field.name] = value!,
                        validator: (value) =>
                            value == null ? '请选择${field.label}' : null,
                      ),
              ),
          ],
        ),
      ),
    ),
    actions: [
      TextButton(
        onPressed: () => Navigator.pop(context),
        child: const Text('取消'),
      ),
      FilledButton(
        onPressed: () {
          if (!_form.currentState!.validate()) return;
          _form.currentState!.save();
          Navigator.pop(context, values);
        },
        child: Text(widget.confirmLabel),
      ),
    ],
  );
}

Future<bool> saasConfirm(
  BuildContext context,
  String title,
  String description,
  String confirmLabel,
) async =>
    await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(title),
        content: Text(description),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: Text(confirmLabel),
          ),
        ],
      ),
    ) ??
    false;

Widget saasActions(List<Widget> children) =>
    Wrap(spacing: 8, runSpacing: 8, children: children);

class SaasMetricGrid extends StatelessWidget {
  const SaasMetricGrid(this.metrics, {this.showCost = true, super.key});
  final SaasRow metrics;
  final bool showCost;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      final columns = box.maxWidth < 490 || !showCost ? 2 : 3;
      final width = (box.maxWidth - (columns - 1) * 8) / columns;
      return Wrap(
        spacing: 8,
        runSpacing: 8,
        children: [
          for (final item in [
            ('净实收', saasMoney(metrics['netReceiptsFen'])),
            ('有效订单', saasText(metrics['orders'], '缺数')),
            if (showCost) ('毛利', saasMoney(metrics['grossMarginFen'])),
          ])
            SizedBox(
              width: width,
              child: Card(
                margin: EdgeInsets.zero,
                child: Padding(
                  padding: const EdgeInsets.all(14),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(item.$1),
                      Text(
                        item.$2,
                        style: Theme.of(context).textTheme.titleLarge,
                      ),
                    ],
                  ),
                ),
              ),
            ),
        ],
      );
    },
  );
}
