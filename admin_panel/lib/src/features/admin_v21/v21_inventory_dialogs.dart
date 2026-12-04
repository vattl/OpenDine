import 'package:flutter/material.dart';

import 'admin_v21_theme.dart';
import 'v21_inventory_support.dart';

/// 新增/编辑原材料弹窗（支持参考单价 unit_cost 与安全线）。
Future<Map<String, dynamic>?> showV21MaterialDialog(
  BuildContext context, {
  V21MaterialItem? existing,
}) async {
  final isEdit = existing != null;
  final nameCtrl = TextEditingController(text: existing?.name ?? '');
  final unitCtrl = TextEditingController(text: existing?.unit ?? 'kg');
  final safeCtrl = TextEditingController(
    text: existing != null ? existing.alertThreshold.toStringAsFixed(2) : '10',
  );
  final costCtrl = TextEditingController(
    text: existing != null ? existing.unitCost.toStringAsFixed(2) : '0',
  );

  final ok = await showDialog<bool>(
    context: context,
    builder: (ctx) => AlertDialog(
      title: Text(isEdit ? '编辑原材料档案' : '新增原材料档案'),
      content: SizedBox(
        width: 420,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            TextField(
              controller: nameCtrl,
              decoration: const InputDecoration(labelText: '原材料名称 *'),
            ),
            const SizedBox(height: 10),
            Row(
              children: [
                Expanded(
                  child: TextField(
                    controller: unitCtrl,
                    decoration: const InputDecoration(labelText: '计量单位 *'),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: TextField(
                    controller: safeCtrl,
                    keyboardType: const TextInputType.numberWithOptions(decimal: true),
                    decoration: const InputDecoration(labelText: '安全库存预警线'),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 10),
            TextField(
              controller: costCtrl,
              keyboardType: const TextInputType.numberWithOptions(decimal: true),
              decoration: const InputDecoration(
                labelText: '参考/移动均价 (元，入库后自动加权更新)',
              ),
            ),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.pop(ctx, false),
          child: const Text('取消'),
        ),
        FilledButton(
          onPressed: () => Navigator.pop(ctx, true),
          child: Text(isEdit ? '保存修改' : '保存原料'),
        ),
      ],
    ),
  );
  if (ok != true || nameCtrl.text.trim().isEmpty) return null;
  final alertThreshold = double.tryParse(safeCtrl.text.trim()) ?? 0;
  final unitCost = (double.tryParse(costCtrl.text.trim()) ?? 0).clamp(0.0, 9999999.0);
  return {
    if (isEdit) 'id': existing.id,
    'name': nameCtrl.text.trim(),
    'unit': unitCtrl.text.trim().isEmpty ? 'kg' : unitCtrl.text.trim(),
    'alert_threshold': alertThreshold,
    'unit_cost': unitCost,
    'stock': isEdit ? existing.stock : 0,
  };
}

/// 原材料入库 / 出库弹窗（出库展示当前可用库存并校验防负库存）。
Future<Map<String, dynamic>?> showV21StockMoveDialog(
  BuildContext context, {
  required V21MaterialItem material,
  required bool inbound,
}) async {
  final qtyCtrl = TextEditingController(text: '10');
  final costCtrl = TextEditingController(
    text: material.unitCost > 0 ? material.unitCost.toStringAsFixed(2) : '',
  );
  final reasonCtrl = TextEditingController(
    text: inbound ? '日常采购入库' : '厨房领用出库',
  );
  String? errorText;

  final ok = await showDialog<bool>(
    context: context,
    builder: (ctx) => StatefulBuilder(
      builder: (ctx, setLocal) => AlertDialog(
        title: Text('${inbound ? '原材料入库' : '原材料出库'} · ${material.name}'),
        content: SizedBox(
          width: 400,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
                decoration: BoxDecoration(
                  color: ctx.v21Subtle,
                  borderRadius: BorderRadius.circular(7),
                  border: Border.all(color: ctx.v21Border),
                ),
                child: Text(
                  '当前库存：${material.stock.toStringAsFixed(2)} ${material.unit}  ·  当前均价：${v21Yuan(material.unitCost)}',
                  style: TextStyle(fontSize: 12, color: ctx.v21Ink2),
                ),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: qtyCtrl,
                keyboardType: const TextInputType.numberWithOptions(decimal: true),
                decoration: InputDecoration(
                  labelText: '${inbound ? '入库' : '出库'}数量 (${material.unit}) *',
                  errorText: errorText,
                ),
              ),
              if (inbound) ...[
                const SizedBox(height: 10),
                TextField(
                  controller: costCtrl,
                  keyboardType: const TextInputType.numberWithOptions(decimal: true),
                  decoration: const InputDecoration(
                    labelText: '本次入库单价 (元，留空则沿用均价)',
                  ),
                ),
              ],
              const SizedBox(height: 10),
              TextField(
                controller: reasonCtrl,
                decoration: const InputDecoration(labelText: '原因 / 备注'),
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () {
              final qty = double.tryParse(qtyCtrl.text.trim()) ?? 0;
              if (qty <= 0) {
                setLocal(() => errorText = '数量必须大于 0');
                return;
              }
              if (!inbound && qty > material.stock + 0.0001) {
                setLocal(
                  () => errorText =
                      '超出可用库存（当前 ${material.stock.toStringAsFixed(2)} ${material.unit}）',
                );
                return;
              }
              Navigator.pop(ctx, true);
            },
            child: Text(inbound ? '确认入库' : '确认出库'),
          ),
        ],
      ),
    ),
  );
  if (ok != true) return null;
  final qty = double.tryParse(qtyCtrl.text.trim()) ?? 0;
  final price = double.tryParse(costCtrl.text.trim());
  return {
    'material_id': material.id,
    'quantity': qty,
    if (inbound && price != null) 'price': price,
    if (inbound && price != null)
      'total_amount': double.parse((price * qty).toStringAsFixed(2)),
    'remark': reasonCtrl.text.trim(),
    'reason': reasonCtrl.text.trim(),
  };
}

/// 库存盘点校核弹窗。
Future<Map<String, dynamic>?> showV21StocktakeDialog(
  BuildContext context, {
  required List<V21MaterialItem> materials,
  V21MaterialItem? initial,
}) async {
  if (materials.isEmpty) return null;
  var selected = initial ?? materials.first;
  final actualCtrl = TextEditingController(text: selected.stock.toStringAsFixed(2));
  final remarkCtrl = TextEditingController(text: '日常盘点校核');
  String? errorText;

  final ok = await showDialog<bool>(
    context: context,
    builder: (ctx) => StatefulBuilder(
      builder: (ctx, setLocal) {
        final actual = double.tryParse(actualCtrl.text.trim());
        final delta = actual == null ? 0.0 : actual - selected.stock;
        return AlertDialog(
          title: const Text('库存盘点校核'),
          content: SizedBox(
            width: 420,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                DropdownButtonFormField<int>(
                  initialValue: selected.id,
                  decoration: const InputDecoration(labelText: '选择原材料'),
                  items: [
                    for (final m in materials)
                      DropdownMenuItem(
                        value: m.id,
                        child: Text(
                          '${m.name}（账面 ${m.stock.toStringAsFixed(2)} ${m.unit}）',
                        ),
                      ),
                  ],
                  onChanged: (id) {
                    final found = materials.firstWhere(
                      (m) => m.id == id,
                      orElse: () => selected,
                    );
                    setLocal(() {
                      selected = found;
                      actualCtrl.text = found.stock.toStringAsFixed(2);
                      errorText = null;
                    });
                  },
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: actualCtrl,
                  keyboardType: const TextInputType.numberWithOptions(decimal: true),
                  onChanged: (_) => setLocal(() => errorText = null),
                  decoration: InputDecoration(
                    labelText: '实盘库存 (${selected.unit}) *',
                    errorText: errorText,
                  ),
                ),
                const SizedBox(height: 8),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
                  decoration: BoxDecoration(
                    color: delta == 0
                        ? ctx.v21Subtle
                        : (delta > 0 ? ctx.v21SuccessBg : ctx.v21WarnBg),
                    borderRadius: BorderRadius.circular(7),
                  ),
                  child: Text(
                    delta == 0
                        ? '盘点差异：0（账实相符）'
                        : (delta > 0
                            ? '盘点差异：+${delta.toStringAsFixed(2)} ${selected.unit}（将自动生成盘盈入库流水）'
                            : '盘点差异：${delta.toStringAsFixed(2)} ${selected.unit}（将自动生成盘亏出库流水）'),
                    style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                      color: delta == 0
                          ? ctx.v21Ink2
                          : (delta > 0 ? ctx.v21Success : ctx.v21Warn),
                    ),
                  ),
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: remarkCtrl,
                  decoration: const InputDecoration(labelText: '盘点备注'),
                ),
              ],
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () {
                final val = double.tryParse(actualCtrl.text.trim());
                if (val == null || val < 0) {
                  setLocal(() => errorText = '实盘数量必须为非负数');
                  return;
                }
                Navigator.pop(ctx, true);
              },
              child: const Text('确认提交盘点'),
            ),
          ],
        );
      },
    ),
  );
  if (ok != true) return null;
  return {
    'material_id': selected.id,
    'actual_stock': double.parse(actualCtrl.text.trim()),
    'remark': remarkCtrl.text.trim(),
  };
}

/// 新增/编辑供应商弹窗。
Future<Map<String, dynamic>?> showV21SupplierDialog(
  BuildContext context, {
  V21SupplierItem? existing,
  required bool canManageSettlement,
}) async {
  final isEdit = existing != null;
  final nameCtrl = TextEditingController(text: existing?.name ?? '');
  final contactCtrl = TextEditingController(text: existing?.contactName ?? '');
  final phoneCtrl = TextEditingController(text: existing?.contactPhone ?? '');
  final scopeCtrl = TextEditingController(text: existing?.supplyScope ?? '');
  final settlementCtrl = TextEditingController(text: existing?.settlementInfo ?? '');
  var status = existing?.status ?? 'ENABLED';

  final ok = await showDialog<bool>(
    context: context,
    builder: (ctx) => StatefulBuilder(
      builder: (ctx, setLocal) => AlertDialog(
        title: Text(isEdit ? '编辑供应商' : '新增供应商'),
        content: SizedBox(
          width: 440,
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                TextField(
                  controller: nameCtrl,
                  decoration: const InputDecoration(labelText: '供应商名称 *'),
                ),
                const SizedBox(height: 10),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        controller: contactCtrl,
                        decoration: const InputDecoration(labelText: '联系人'),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: TextField(
                        controller: phoneCtrl,
                        decoration: const InputDecoration(labelText: '联系电话'),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: scopeCtrl,
                  decoration: const InputDecoration(labelText: '供货范围'),
                ),
                if (canManageSettlement) ...[
                  const SizedBox(height: 10),
                  TextField(
                    controller: settlementCtrl,
                    decoration: const InputDecoration(
                      labelText: '结算信息（仅 inventory:manage 可见）',
                    ),
                  ),
                ],
                const SizedBox(height: 10),
                DropdownButtonFormField<String>(
                  initialValue: status,
                  decoration: const InputDecoration(labelText: '状态'),
                  items: const [
                    DropdownMenuItem(value: 'ENABLED', child: Text('启用 (ENABLED)')),
                    DropdownMenuItem(value: 'DISABLED', child: Text('停用 (DISABLED)')),
                  ],
                  onChanged: (v) {
                    if (v != null) setLocal(() => status = v);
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
            child: const Text('保存供应商'),
          ),
        ],
      ),
    ),
  );
  if (ok != true || nameCtrl.text.trim().isEmpty) return null;
  return {
    if (isEdit) 'id': existing.id,
    'name': nameCtrl.text.trim(),
    'contactName': contactCtrl.text.trim(),
    'contactPhone': phoneCtrl.text.trim(),
    'supplyScope': scopeCtrl.text.trim(),
    if (canManageSettlement) 'settlementInfo': settlementCtrl.text.trim(),
    'status': status,
  };
}

/// 新建采购单弹窗（自动生成幂等 commandKey，支持低库存/备货缺口预填）。
Future<Map<String, dynamic>?> showV21PurchaseCreateDialog(
  BuildContext context, {
  required List<V21SupplierItem> suppliers,
  required List<V21WarehouseItem> warehouses,
  required List<V21MaterialItem> materials,
  List<Map<String, dynamic>>? prefillLines,
}) async {
  final enabledSuppliers = suppliers.where((s) => s.isEnabled).toList();
  final enabledWarehouses = warehouses.where((w) => w.isEnabled).toList();
  if (enabledSuppliers.isEmpty || enabledWarehouses.isEmpty || materials.isEmpty) {
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(
        content: Text('请先确保至少存在 1 个启用供应商、1 个启用仓库和 1 种原材料'),
      ),
    );
    return null;
  }

  var supplierId = enabledSuppliers.first.id;
  var warehouseId = enabledWarehouses.first.id;
  final remarkCtrl = TextEditingController();
  final commandKey = generatePurchaseCommandKey();

  final rows = <_PurchaseDraftRow>[];
  if (prefillLines != null && prefillLines.isNotEmpty) {
    for (final pre in prefillLines) {
      final mid = v21Int(pre['materialId']);
      final mat = materials.firstWhere(
        (m) => m.id == mid,
        orElse: () => materials.first,
      );
      rows.add(
        _PurchaseDraftRow(
          materialId: mat.id,
          qtyCtrl: TextEditingController(
            text: v21Double(pre['qty'], 10).toStringAsFixed(2),
          ),
          priceCtrl: TextEditingController(
            text: (pre['price'] != null ? v21Double(pre['price']) : mat.unitCost)
                .toStringAsFixed(2),
          ),
        ),
      );
    }
  } else {
    rows.add(
      _PurchaseDraftRow(
        materialId: materials.first.id,
        qtyCtrl: TextEditingController(text: '10'),
        priceCtrl: TextEditingController(
          text: materials.first.unitCost.toStringAsFixed(2),
        ),
      ),
    );
  }

  final ok = await showDialog<bool>(
    context: context,
    barrierDismissible: false,
    builder: (ctx) => StatefulBuilder(
      builder: (ctx, setLocal) {
        double estTotal = 0;
        for (final r in rows) {
          final q = double.tryParse(r.qtyCtrl.text.trim()) ?? 0;
          final p = double.tryParse(r.priceCtrl.text.trim()) ?? 0;
          estTotal += q * p;
        }
        return AlertDialog(
          title: const Text('新建采购单（进入审核流）'),
          content: SizedBox(
            width: 560,
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Row(
                    children: [
                      Expanded(
                        child: DropdownButtonFormField<int>(
                          initialValue: supplierId,
                          decoration: const InputDecoration(labelText: '供应商 *'),
                          items: [
                            for (final s in enabledSuppliers)
                              DropdownMenuItem(value: s.id, child: Text(s.name)),
                          ],
                          onChanged: (v) {
                            if (v != null) setLocal(() => supplierId = v);
                          },
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: DropdownButtonFormField<int>(
                          initialValue: warehouseId,
                          decoration: const InputDecoration(labelText: '收货仓库 *'),
                          items: [
                            for (final w in enabledWarehouses)
                              DropdownMenuItem(value: w.id, child: Text(w.name)),
                          ],
                          onChanged: (v) {
                            if (v != null) setLocal(() => warehouseId = v);
                          },
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  Row(
                    mainAxisAlignment: MainAxisAlignment.spaceBetween,
                    children: [
                      const Text(
                        '采购明细行',
                        style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700),
                      ),
                      TextButton.icon(
                        onPressed: () {
                          setLocal(() {
                            rows.add(
                              _PurchaseDraftRow(
                                materialId: materials.first.id,
                                qtyCtrl: TextEditingController(text: '10'),
                                priceCtrl: TextEditingController(
                                  text: materials.first.unitCost.toStringAsFixed(2),
                                ),
                              ),
                            );
                          });
                        },
                        icon: const Icon(Icons.add, size: 15),
                        label: const Text('添加原料行'),
                      ),
                    ],
                  ),
                  for (var i = 0; i < rows.length; i++) ...[
                    Padding(
                      padding: const EdgeInsets.only(bottom: 8),
                      child: Row(
                        children: [
                          Expanded(
                            flex: 4,
                            child: DropdownButtonFormField<int>(
                              initialValue: rows[i].materialId,
                              decoration: const InputDecoration(labelText: '原材料'),
                              items: [
                                for (final m in materials)
                                  DropdownMenuItem(
                                    value: m.id,
                                    child: Text('${m.name} (${m.unit})'),
                                  ),
                              ],
                              onChanged: (v) {
                                if (v == null) return;
                                final m = materials.firstWhere((x) => x.id == v);
                                setLocal(() {
                                  rows[i].materialId = v;
                                  if (m.unitCost > 0) {
                                    rows[i].priceCtrl.text =
                                        m.unitCost.toStringAsFixed(2);
                                  }
                                });
                              },
                            ),
                          ),
                          const SizedBox(width: 8),
                          Expanded(
                            flex: 2,
                            child: TextField(
                              controller: rows[i].qtyCtrl,
                              keyboardType:
                                  const TextInputType.numberWithOptions(decimal: true),
                              onChanged: (_) => setLocal(() {}),
                              decoration: const InputDecoration(labelText: '数量'),
                            ),
                          ),
                          const SizedBox(width: 8),
                          Expanded(
                            flex: 2,
                            child: TextField(
                              controller: rows[i].priceCtrl,
                              keyboardType:
                                  const TextInputType.numberWithOptions(decimal: true),
                              onChanged: (_) => setLocal(() {}),
                              decoration: const InputDecoration(labelText: '单价(元)'),
                            ),
                          ),
                          if (rows.length > 1)
                            IconButton(
                              onPressed: () => setLocal(() => rows.removeAt(i)),
                              icon: Icon(
                                Icons.delete_outline,
                                size: 18,
                                color: ctx.v21Danger,
                              ),
                            ),
                        ],
                      ),
                    ),
                  ],
                  const SizedBox(height: 6),
                  TextField(
                    controller: remarkCtrl,
                    decoration: const InputDecoration(labelText: '采购备注'),
                  ),
                  const SizedBox(height: 10),
                  Container(
                    padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                    decoration: BoxDecoration(
                      color: ctx.v21Subtle,
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(color: ctx.v21Border),
                    ),
                    child: Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Text(
                          '预计采购总额：${v21Yuan(estTotal)}',
                          style: const TextStyle(fontWeight: FontWeight.w700),
                        ),
                        const V21Badge('提交后进入待审核', tone: V21Tone.warn),
                      ],
                    ),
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
              child: const Text('提交采购单'),
            ),
          ],
        );
      },
    ),
  );
  if (ok != true) return null;

  final items = <Map<String, dynamic>>[];
  for (final r in rows) {
    final qty = double.tryParse(r.qtyCtrl.text.trim()) ?? 0;
    if (qty <= 0) continue;
    final mat = materials.firstWhere((m) => m.id == r.materialId);
    final price = double.tryParse(r.priceCtrl.text.trim());
    items.add({
      'materialId': mat.id,
      'qty': qty,
      'unit': mat.unit,
      if (price != null && price >= 0) 'price': price,
    });
  }
  if (items.isEmpty) return null;
  return {
    'supplierId': supplierId,
    'warehouseId': warehouseId,
    'commandKey': commandKey,
    'remark': remarkCtrl.text.trim(),
    'items': items,
  };
}

class _PurchaseDraftRow {
  _PurchaseDraftRow({
    required this.materialId,
    required this.qtyCtrl,
    required this.priceCtrl,
  });
  int materialId;
  final TextEditingController qtyCtrl;
  final TextEditingController priceCtrl;
}

/// 查看采购单审核轨迹弹窗。
Future<void> showV21PurchaseAuditDialog(
  BuildContext context, {
  required V21PurchaseOrder purchase,
}) {
  return showDialog<void>(
    context: context,
    builder: (ctx) => AlertDialog(
      title: Text('采购单 #${purchase.id} 审核轨迹'),
      content: SizedBox(
        width: 440,
        child: purchase.audit.isEmpty
            ? const Text('暂无审计记录')
            : Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  for (final entry in purchase.audit)
                    ListTile(
                      dense: true,
                      contentPadding: EdgeInsets.zero,
                      leading: const Icon(Icons.history, size: 18),
                      title: Text(
                        '${v21Str(entry['action'], '-')} · ${v21Str(entry['fromStatus'], '新建')} → ${v21Str(entry['toStatus'], '-')}',
                        style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600),
                      ),
                      subtitle: Text(
                        '操作员 #${entry['adminId'] ?? '-'} · ${v21Str(entry['at'], '-')}'
                        '${v21Str(entry['reason']).isNotEmpty ? ' · ${entry['reason']}' : ''}',
                        style: const TextStyle(fontSize: 11.5),
                      ),
                    ),
                ],
              ),
      ),
      actions: [
        FilledButton(
          onPressed: () => Navigator.pop(ctx),
          child: const Text('关闭'),
        ),
      ],
    ),
  );
}

/// 发起调拨弹窗（校验同经营主体 legalEntity + FEFO 非最早到期批次原因必填）。
Future<Map<String, dynamic>?> showV21TransferCreateDialog(
  BuildContext context, {
  required List<V21WarehouseItem> warehouses,
  required List<V21BatchItem> batches,
  required Map<int, V21MaterialItem> materialsById,
  required Map<int, int> fefoRanks,
}) async {
  final enabled = warehouses.where((w) => w.isEnabled).toList();
  if (enabled.length < 2) {
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('调拨至少需要 2 个已启用的同经营主体仓库')),
    );
    return null;
  }

  var fromId = enabled.first.id;
  var toId = enabled[1].id;
  int? selectedBatchId;
  final qtyCtrl = TextEditingController(text: '1');
  final fefoReasonCtrl = TextEditingController();
  String? errorText;

  List<V21BatchItem> sourceBatchesFor(int wid) {
    final list = batches.where((b) => b.warehouseId == wid && b.qty > 0).toList();
    list.sort((a, b) => (fefoRanks[a.id] ?? 999).compareTo(fefoRanks[b.id] ?? 999));
    return list;
  }

  final initBatches = sourceBatchesFor(fromId);
  if (initBatches.isNotEmpty) selectedBatchId = initBatches.first.id;

  final ok = await showDialog<bool>(
    context: context,
    barrierDismissible: false,
    builder: (ctx) => StatefulBuilder(
      builder: (ctx, setLocal) {
        final fromWh = enabled.firstWhere((w) => w.id == fromId);
        final toWh = enabled.firstWhere((w) => w.id == toId);
        final sameEntity = fromWh.legalEntity == toWh.legalEntity;
        final srcBatches = sourceBatchesFor(fromId);
        final currentBatch = srcBatches.where((b) => b.id == selectedBatchId).isNotEmpty
            ? srcBatches.firstWhere((b) => b.id == selectedBatchId)
            : (srcBatches.isNotEmpty ? srcBatches.first : null);
        if (currentBatch != null && selectedBatchId != currentBatch.id) {
          selectedBatchId = currentBatch.id;
        }
        final isNonEarliest = currentBatch != null &&
            (fefoRanks[currentBatch.id] ?? 1) > 1;

        return AlertDialog(
          title: const Text('发起门店调拨（FEFO 校验）'),
          content: SizedBox(
            width: 500,
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Row(
                    children: [
                      Expanded(
                        child: DropdownButtonFormField<int>(
                          initialValue: fromId,
                          decoration: const InputDecoration(labelText: '源仓库 *'),
                          items: [
                            for (final w in enabled)
                              DropdownMenuItem(
                                value: w.id,
                                child: Text('${w.name} (${w.legalEntity})'),
                              ),
                          ],
                          onChanged: (v) {
                            if (v == null) return;
                            final nextBatches = sourceBatchesFor(v);
                            setLocal(() {
                              fromId = v;
                              selectedBatchId =
                                  nextBatches.isNotEmpty ? nextBatches.first.id : null;
                              errorText = null;
                            });
                          },
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: DropdownButtonFormField<int>(
                          initialValue: toId,
                          decoration: const InputDecoration(labelText: '目标仓库 *'),
                          items: [
                            for (final w in enabled)
                              DropdownMenuItem(
                                value: w.id,
                                child: Text('${w.name} (${w.legalEntity})'),
                              ),
                          ],
                          onChanged: (v) {
                            if (v != null) setLocal(() => toId = v);
                          },
                        ),
                      ),
                    ],
                  ),
                  if (!sameEntity) ...[
                    const SizedBox(height: 8),
                    V21ErrorBanner(
                      message:
                          '跨经营主体禁止调拨：${fromWh.legalEntity} → ${toWh.legalEntity}',
                    ),
                  ],
                  const SizedBox(height: 10),
                  if (srcBatches.isEmpty)
                    const V21EmptyBox(title: '源仓库暂无可用批次库存')
                  else ...[
                    DropdownButtonFormField<int>(
                      initialValue: currentBatch?.id,
                      decoration: const InputDecoration(
                        labelText: '选择调拨批次（按 FEFO 到期日升序）*',
                      ),
                      items: [
                        for (final b in srcBatches)
                          DropdownMenuItem(
                            value: b.id,
                            child: Text(
                              '[FEFO #${fefoRanks[b.id] ?? '-'}] ${b.batchNo} · '
                              '${materialsById[b.materialId]?.name ?? '原料#${b.materialId}'} · '
                              '余 ${b.qty.toStringAsFixed(2)}'
                              '${b.expiryDate != null ? ' · 效期 ${b.expiryDate}' : ''}',
                              overflow: TextOverflow.ellipsis,
                            ),
                          ),
                      ],
                      onChanged: (v) => setLocal(() {
                        selectedBatchId = v;
                        errorText = null;
                      }),
                    ),
                    const SizedBox(height: 10),
                    TextField(
                      controller: qtyCtrl,
                      keyboardType: const TextInputType.numberWithOptions(decimal: true),
                      decoration: InputDecoration(
                        labelText:
                            '调拨数量 *（可用 ${currentBatch?.qty.toStringAsFixed(2) ?? '0'}）',
                        errorText: errorText,
                      ),
                    ),
                    if (isNonEarliest) ...[
                      const SizedBox(height: 10),
                      TextField(
                        controller: fefoReasonCtrl,
                        decoration: InputDecoration(
                          labelText: 'FEFO 跳过覆盖原因 *（当前所选非最早到期批次）',
                          labelStyle: TextStyle(color: ctx.v21Warn),
                        ),
                      ),
                    ],
                  ],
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
              onPressed: (!sameEntity || fromId == toId || currentBatch == null)
                  ? null
                  : () {
                      final q = double.tryParse(qtyCtrl.text.trim()) ?? 0;
                      if (q <= 0 || q > currentBatch.qty + 0.0001) {
                        setLocal(() => errorText = '调拨数量必须大于 0 且不超过批次可用量');
                        return;
                      }
                      if (isNonEarliest && fefoReasonCtrl.text.trim().isEmpty) {
                        setLocal(() => errorText = '跳过最早到期批次必须填写 FEFO 覆盖原因');
                        return;
                      }
                      Navigator.pop(ctx, true);
                    },
              child: const Text('发起调拨'),
            ),
          ],
        );
      },
    ),
  );
  if (ok != true || selectedBatchId == null) return null;
  final batch = batches.firstWhere((b) => b.id == selectedBatchId);
  return {
    'fromWarehouseId': fromId,
    'toWarehouseId': toId,
    'items': [
      {
        'batchId': batch.id,
        'materialId': batch.materialId,
        'qty': double.parse(qtyCtrl.text.trim()),
        if (fefoReasonCtrl.text.trim().isNotEmpty)
          'fefoOverrideReason': fefoReasonCtrl.text.trim(),
      },
    ],
  };
}

/// 新建/编辑 BOM 配方弹窗。
Future<Map<String, dynamic>?> showV21BomDialog(
  BuildContext context, {
  required List<V21DishRef> dishes,
  required List<V21MaterialItem> materials,
  V21BomVersion? existing,
}) async {
  if (materials.isEmpty) {
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('请先创建原材料后再配置 BOM 配方')),
    );
    return null;
  }
  final isEdit = existing != null;
  var dishId = existing?.dishId ?? (dishes.isNotEmpty ? dishes.first.id : 0);
  final dishIdCtrl = TextEditingController(text: dishId > 0 ? '$dishId' : '');
  final effectiveCtrl = TextEditingController(
    text: existing != null && existing.effectiveFrom.length >= 10
        ? existing.effectiveFrom.substring(0, 10)
        : v21DateIso(DateTime.now()),
  );
  final rows = <_BomDraftRow>[];
  if (existing != null && existing.items.isNotEmpty) {
    for (final line in existing.items) {
      rows.add(
        _BomDraftRow(
          materialId: line.materialId,
          qtyCtrl: TextEditingController(text: line.qty.toString()),
        ),
      );
    }
  } else {
    rows.add(
      _BomDraftRow(
        materialId: materials.first.id,
        qtyCtrl: TextEditingController(text: '0.25'),
      ),
    );
  }

  final ok = await showDialog<bool>(
    context: context,
    barrierDismissible: false,
    builder: (ctx) => StatefulBuilder(
      builder: (ctx, setLocal) => AlertDialog(
        title: Text(isEdit ? '编辑 BOM 配方 (v${existing.versionNo})' : '新建菜品 BOM 版本'),
        content: SizedBox(
          width: 520,
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                if (!isEdit) ...[
                  if (dishes.isNotEmpty)
                    DropdownButtonFormField<int>(
                      initialValue: dishId,
                      decoration: const InputDecoration(labelText: '选择菜品 *'),
                      items: [
                        for (final d in dishes)
                          DropdownMenuItem(
                            value: d.id,
                            child: Text('${d.name} (${v21Yuan(d.price)})'),
                          ),
                      ],
                      onChanged: (v) {
                        if (v != null) setLocal(() => dishId = v);
                      },
                    )
                  else
                    TextField(
                      controller: dishIdCtrl,
                      keyboardType: TextInputType.number,
                      decoration: const InputDecoration(labelText: '菜品 ID *'),
                    ),
                  const SizedBox(height: 10),
                ],
                TextField(
                  controller: effectiveCtrl,
                  decoration: const InputDecoration(labelText: '生效日期 (yyyy-MM-dd)'),
                ),
                const SizedBox(height: 12),
                Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    const Text(
                      '配方消耗明细',
                      style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700),
                    ),
                    TextButton.icon(
                      onPressed: () => setLocal(
                        () => rows.add(
                          _BomDraftRow(
                            materialId: materials.first.id,
                            qtyCtrl: TextEditingController(text: '0.10'),
                          ),
                        ),
                      ),
                      icon: const Icon(Icons.add, size: 15),
                      label: const Text('添加原料'),
                    ),
                  ],
                ),
                for (var i = 0; i < rows.length; i++)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 8),
                    child: Row(
                      children: [
                        Expanded(
                          flex: 4,
                          child: DropdownButtonFormField<int>(
                            initialValue: materials.any((m) => m.id == rows[i].materialId)
                                ? rows[i].materialId
                                : materials.first.id,
                            decoration: const InputDecoration(labelText: '原材料'),
                            items: [
                              for (final m in materials)
                                DropdownMenuItem(
                                  value: m.id,
                                  child: Text('${m.name} (${m.unit})'),
                                ),
                            ],
                            onChanged: (v) {
                              if (v != null) setLocal(() => rows[i].materialId = v);
                            },
                          ),
                        ),
                        const SizedBox(width: 8),
                        Expanded(
                          flex: 2,
                          child: TextField(
                            controller: rows[i].qtyCtrl,
                            keyboardType:
                                const TextInputType.numberWithOptions(decimal: true),
                            decoration: const InputDecoration(labelText: '单份用量'),
                          ),
                        ),
                        if (rows.length > 1)
                          IconButton(
                            onPressed: () => setLocal(() => rows.removeAt(i)),
                            icon: Icon(
                              Icons.delete_outline,
                              size: 18,
                              color: ctx.v21Danger,
                            ),
                          ),
                      ],
                    ),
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
            child: const Text('保存 BOM'),
          ),
        ],
      ),
    ),
  );
  if (ok != true) return null;
  final resolvedDishId =
      dishId > 0 ? dishId : (int.tryParse(dishIdCtrl.text.trim()) ?? 0);
  if (!isEdit && resolvedDishId <= 0) return null;

  final items = <Map<String, dynamic>>[];
  for (final r in rows) {
    final q = double.tryParse(r.qtyCtrl.text.trim()) ?? 0;
    if (q <= 0) continue;
    final mat = materials.firstWhere(
      (m) => m.id == r.materialId,
      orElse: () => materials.first,
    );
    items.add({
      'materialId': mat.id,
      'qty': q,
      'unit': mat.unit,
      'alternates': const <int>[],
    });
  }
  if (items.isEmpty) return null;
  return {
    if (isEdit) 'id': existing.id else 'dishId': resolvedDishId,
    if (effectiveCtrl.text.trim().isNotEmpty)
      'effectiveFrom': effectiveCtrl.text.trim(),
    'items': items,
  };
}

class _BomDraftRow {
  _BomDraftRow({required this.materialId, required this.qtyCtrl});
  int materialId;
  final TextEditingController qtyCtrl;
}

/// 新增/编辑仓库弹窗。
Future<Map<String, dynamic>?> showV21WarehouseDialog(
  BuildContext context, {
  V21WarehouseItem? existing,
}) async {
  final isEdit = existing != null;
  final nameCtrl = TextEditingController(text: existing?.name ?? '');
  final entityCtrl = TextEditingController(text: existing?.legalEntity ?? 'DEFAULT_ENTITY');
  final addrCtrl = TextEditingController(text: existing?.address ?? '');
  var status = existing?.status ?? 'ENABLED';

  final ok = await showDialog<bool>(
    context: context,
    builder: (ctx) => StatefulBuilder(
      builder: (ctx, setLocal) => AlertDialog(
        title: Text(isEdit ? '编辑仓库档案' : '新增仓库档案'),
        content: SizedBox(
          width: 420,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(
                controller: nameCtrl,
                decoration: const InputDecoration(labelText: '仓库名称 *'),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: entityCtrl,
                decoration: const InputDecoration(
                  labelText: '经营主体 (legalEntity，同主体才可调拨) *',
                ),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: addrCtrl,
                decoration: const InputDecoration(labelText: '仓库位置 / 地址'),
              ),
              const SizedBox(height: 10),
              DropdownButtonFormField<String>(
                initialValue: status,
                decoration: const InputDecoration(labelText: '状态'),
                items: const [
                  DropdownMenuItem(value: 'ENABLED', child: Text('启用 (ENABLED)')),
                  DropdownMenuItem(value: 'DISABLED', child: Text('停用 (DISABLED)')),
                ],
                onChanged: (v) {
                  if (v != null) setLocal(() => status = v);
                },
              ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('保存仓库'),
          ),
        ],
      ),
    ),
  );
  if (ok != true ||
      nameCtrl.text.trim().isEmpty ||
      entityCtrl.text.trim().isEmpty) {
    return null;
  }
  return {
    if (isEdit) 'id': existing.id,
    'name': nameCtrl.text.trim(),
    'legalEntity': entityCtrl.text.trim(),
    'address': addrCtrl.text.trim(),
    'status': status,
  };
}

/// 智能备货规则配置弹窗。
Future<Map<String, dynamic>?> showV21PrepConfigDialog(
  BuildContext context, {
  required Map<String, dynamic> currentConfig,
}) async {
  final safetyCtrl = TextEditingController(
    text: v21Str(
      currentConfig['safety_factor'] ?? currentConfig['safetyFactor'],
      '1.15',
    ),
  );
  final historyCtrl = TextEditingController(
    text: v21Str(
      currentConfig['history_days'] ?? currentConfig['historyDays'],
      '14',
    ),
  );
  final forecastCtrl = TextEditingController(
    text: v21Str(
      currentConfig['forecast_days'] ?? currentConfig['forecastDays'],
      '3',
    ),
  );
  final ratioCtrl = TextEditingController(
    text: v21Str(
      currentConfig['max_manual_adjust_ratio'] ??
          currentConfig['maxManualAdjustRatio'],
      '0.30',
    ),
  );

  final ok = await showDialog<bool>(
    context: context,
    builder: (ctx) => AlertDialog(
      title: const Text('智能备货规则配置'),
      content: SizedBox(
        width: 400,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            TextField(
              controller: safetyCtrl,
              keyboardType: const TextInputType.numberWithOptions(decimal: true),
              decoration: const InputDecoration(labelText: '安全系数 (如 1.15)'),
            ),
            const SizedBox(height: 10),
            Row(
              children: [
                Expanded(
                  child: TextField(
                    controller: historyCtrl,
                    keyboardType: TextInputType.number,
                    decoration: const InputDecoration(labelText: '历史回看天数'),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: TextField(
                    controller: forecastCtrl,
                    keyboardType: TextInputType.number,
                    decoration: const InputDecoration(labelText: '预测天数'),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 10),
            TextField(
              controller: ratioCtrl,
              keyboardType: const TextInputType.numberWithOptions(decimal: true),
              decoration: const InputDecoration(labelText: '人工微调阈值比例 (如 0.30)'),
            ),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.pop(ctx, false),
          child: const Text('取消'),
        ),
        FilledButton(
          onPressed: () => Navigator.pop(ctx, true),
          child: const Text('保存规则'),
        ),
      ],
    ),
  );
  if (ok != true) return null;
  return {
    ...currentConfig,
    'safety_factor': double.tryParse(safetyCtrl.text.trim()) ?? 1.15,
    'history_days': int.tryParse(historyCtrl.text.trim()) ?? 14,
    'forecast_days': int.tryParse(forecastCtrl.text.trim()) ?? 3,
    'max_manual_adjust_ratio': double.tryParse(ratioCtrl.text.trim()) ?? 0.30,
  };
}
