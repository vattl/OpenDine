import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import 'admin_v21_theme.dart';
import 'v21_inventory_dialogs.dart';
import 'v21_inventory_support.dart';

/// 5. 库存与供应链中心（WI-157 重构版，对齐锁定原型 prototype.html）
/// 5大工作台：原材料与出入库 / 采购与供应商 / 调拨与批次 FEFO / BOM 配方与毛利 / 仓库与智能备货
class V21InventoryPage extends StatefulWidget {
  const V21InventoryPage({
    super.key,
    required this.appState,
    required this.client,
  });

  final AppState appState;
  final AdminApiClient client;

  @override
  State<V21InventoryPage> createState() => _V21InventoryPageState();
}

class _V21InventoryPageState extends State<V21InventoryPage> {
  int _tab = 0;
  bool _loading = true;
  String? _error;

  // 领域状态
  List<V21MaterialItem> _materials = const [];
  List<V21MaterialItem> _alerts = const [];
  List<V21LedgerEntry> _ledger = const [];
  List<V21SupplierItem> _suppliers = const [];
  List<V21WarehouseItem> _warehouses = const [];
  List<V21BomVersion> _boms = const [];
  List<V21PurchaseOrder> _purchases = const [];
  List<V21TransferOrder> _transfers = const [];
  List<V21BatchItem> _batches = const [];
  Map<int, List<int>> _serverFefoOrder = const {};
  List<V21DishRef> _dishes = const [];
  List<Map<String, dynamic>> _prepPlans = const [];
  Map<String, dynamic> _prepConfig = const {};
  Map<String, dynamic> _latestForecast = const {};

  // 交互筛选状态
  int? _selectedMaterialId;
  String _materialKeyword = '';
  bool _onlyLowStock = false;
  String _ledgerTypeFilter = 'ALL'; // ALL | IN | OUT
  int _supplySubTab = 0; // 0: 采购单, 1: 供应商
  String _purchaseStatusFilter = 'ALL';
  int? _batchWarehouseFilter;
  final Set<int> _selectedPrepPlanIds = <int>{};
  final Map<int, TextEditingController> _prepQtyCtrls = <int, TextEditingController>{};

  bool get _canManageInventory =>
      widget.appState.hasPermission('inventory:manage|admin:manage');

  Map<int, V21MaterialItem> get _materialsById => {
        for (final m in _materials) m.id: m,
      };
  Map<int, V21SupplierItem> get _suppliersById => {
        for (final s in _suppliers) s.id: s,
      };
  Map<int, V21WarehouseItem> get _warehousesById => {
        for (final w in _warehouses) w.id: w,
      };
  Map<int, V21DishRef> get _dishesById => {
        for (final d in _dishes) d.id: d,
      };
  Map<int, int> get _fefoRanks => buildFefoRankMap(_batches, _serverFefoOrder);

  @override
  void initState() {
    super.initState();
    _loadTab(0);
  }

  @override
  void dispose() {
    for (final c in _prepQtyCtrls.values) {
      c.dispose();
    }
    super.dispose();
  }

  @override
  void didUpdateWidget(covariant V21InventoryPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId) {
      _selectedMaterialId = null;
      _materials = const [];
      _warehouses = const [];
      _suppliers = const [];
      _dishes = const [];
      _boms = const [];
      _loadTab(_tab);
    }
  }

  Future<void> _loadTab(int tab) async {
    switch (tab) {
      case 0:
        await _loadMaterialsWorkspace();
        break;
      case 1:
        await _loadPurchaseAndSuppliers();
        break;
      case 2:
        await _loadTransfersAndBatches();
        break;
      case 3:
        await _loadBomsWorkspace();
        break;
      default:
        await _loadWarehousesAndPrep();
        break;
    }
  }

  Future<void> _ensureBaseRefs() async {
    if (_materials.isEmpty) {
      try {
        final raw = await widget.client.get(materialListEndpoint);
        _materials = v21List(raw).map(V21MaterialItem.fromJson).toList();
      } catch (_) {}
    }
    if (_warehouses.isEmpty) {
      try {
        final raw = await widget.client.get(
          adminInventoryWarehousesListEndpoint,
          query: {'page': 1, 'pageSize': 200},
        );
        _warehouses = v21List(raw).map(V21WarehouseItem.fromJson).toList();
      } catch (_) {}
    }
    if (_suppliers.isEmpty) {
      try {
        final raw = await widget.client.get(
          adminInventorySuppliersListEndpoint,
          query: {'page': 1, 'pageSize': 200},
        );
        _suppliers = v21List(raw).map(V21SupplierItem.fromJson).toList();
      } catch (_) {}
    }
  }

  Future<void> _loadMaterialsWorkspace() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final listRaw = await widget.client.get(materialListEndpoint);
      final alertRaw = await widget.client.get(materialAlertEndpoint);
      final mats = v21List(listRaw).map(V21MaterialItem.fromJson).toList();
      final alerts = v21List(alertRaw).map(V21MaterialItem.fromJson).toList();
      final selId = (_selectedMaterialId != null &&
              mats.any((m) => m.id == _selectedMaterialId))
          ? _selectedMaterialId
          : (mats.isNotEmpty ? mats.first.id : null);

      List<V21LedgerEntry> ledger = const [];
      try {
        final ledgerRaw = await widget.client.get(
          materialLedgerEndpoint,
          query: {
            if (selId != null) 'materialId': selId,
            if (_ledgerTypeFilter != 'ALL') 'type': _ledgerTypeFilter,
            'limit': 40,
          },
        );
        ledger = v21List(ledgerRaw).map(V21LedgerEntry.fromJson).toList();
      } catch (_) {}

      if (!mounted) return;
      setState(() {
        _materials = mats;
        _alerts = alerts;
        _selectedMaterialId = selId;
        _ledger = ledger;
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

  Future<void> _loadLedgerOnly(int? materialId) async {
    try {
      final ledgerRaw = await widget.client.get(
        materialLedgerEndpoint,
        query: {
          if (materialId != null) 'materialId': materialId,
          if (_ledgerTypeFilter != 'ALL') 'type': _ledgerTypeFilter,
          'limit': 40,
        },
      );
      if (!mounted) return;
      setState(() {
        _ledger = v21List(ledgerRaw).map(V21LedgerEntry.fromJson).toList();
      });
    } catch (_) {}
  }

  Future<void> _loadPurchaseAndSuppliers() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      await _ensureBaseRefs();
      final pRaw = await widget.client.get(
        adminInventoryPurchasesListEndpoint,
        query: {'page': 1, 'pageSize': 200},
      );
      final sRaw = await widget.client.get(
        adminInventorySuppliersListEndpoint,
        query: {'page': 1, 'pageSize': 200},
      );
      final wRaw = await widget.client.get(
        adminInventoryWarehousesListEndpoint,
        query: {'page': 1, 'pageSize': 200},
      );
      if (!mounted) return;
      setState(() {
        _purchases = v21List(pRaw).map(V21PurchaseOrder.fromJson).toList();
        _suppliers = v21List(sRaw).map(V21SupplierItem.fromJson).toList();
        _warehouses = v21List(wRaw).map(V21WarehouseItem.fromJson).toList();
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

  Future<void> _loadTransfersAndBatches() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      await _ensureBaseRefs();
      final tRaw = await widget.client.get(
        adminInventoryTransfersListEndpoint,
        query: {'page': 1, 'pageSize': 200},
      );
      final bRaw = await widget.client.get(
        adminInventoryBatchesListEndpoint,
        query: {
          'page': 1,
          'pageSize': 200,
          if (_batchWarehouseFilter != null)
            'warehouseId': _batchWarehouseFilter,
        },
      );
      final bMap = v21Map(bRaw);
      final fefoMap = <int, List<int>>{};
      final matsSummary = bMap['materials'];
      if (matsSummary is List) {
        for (final entry in matsSummary) {
          if (entry is Map) {
            final mid = v21Int(entry['materialId']);
            final order = entry['fefoOrder'];
            if (mid > 0 && order is List) {
              fefoMap[mid] = order.map(v21Int).where((id) => id > 0).toList();
            }
          }
        }
      }
      if (!mounted) return;
      setState(() {
        _transfers = v21List(tRaw).map(V21TransferOrder.fromJson).toList();
        _batches = v21List(bRaw).map(V21BatchItem.fromJson).toList();
        _serverFefoOrder = fefoMap;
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

  Future<void> _loadBomsWorkspace() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      await _ensureBaseRefs();
      final bRaw = await widget.client.get(
        adminInventoryBomsListEndpoint,
        query: {'page': 1, 'pageSize': 200},
      );
      List<V21DishRef> dishes = _dishes;
      if (dishes.isEmpty) {
        try {
          final dRaw = await widget.client.post(
            dishListEndpoint,
            body: {'pageNum': 1, 'pageSize': 200},
          );
          dishes = v21List(dRaw).map(V21DishRef.fromJson).toList();
        } catch (_) {}
      }
      if (!mounted) return;
      setState(() {
        _boms = v21List(bRaw).map(V21BomVersion.fromJson).toList();
        _dishes = dishes;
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

  Future<void> _loadWarehousesAndPrep() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      await _ensureBaseRefs();
      final wRaw = await widget.client.get(
        adminInventoryWarehousesListEndpoint,
        query: {'page': 1, 'pageSize': 200},
      );
      final pRaw = await widget.client.get(stockPrepPlanEndpoint);
      Map<String, dynamic> cfg = const {};
      try {
        final cfgRaw = await widget.client.get(stockPrepConfigEndpoint);
        final m = v21Map(cfgRaw);
        cfg = m['config'] is Map ? v21Map(m['config']) : m;
      } catch (_) {}
      Map<String, dynamic> forecast = const {};
      try {
        final fRaw = await widget.client.get(reportStockPrepForecastLatestEndpoint);
        final fm = v21Map(fRaw);
        forecast = fm['forecast'] is Map ? v21Map(fm['forecast']) : fm;
      } catch (_) {}
      if (!mounted) return;
      setState(() {
        _warehouses = v21List(wRaw).map(V21WarehouseItem.fromJson).toList();
        _prepPlans = v21List(pRaw);
        _prepConfig = cfg;
        _latestForecast = forecast;
        _selectedPrepPlanIds.clear();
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

  void _snack(String msg) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(msg)));
  }

  // ==================== 业务写操作 ====================

  Future<void> _saveMaterial({V21MaterialItem? existing}) async {
    final payload = await showV21MaterialDialog(context, existing: existing);
    if (payload == null) return;
    try {
      await widget.client.post(materialSaveEndpoint, body: payload);
      _snack('已保存原材料：${payload['name']}');
      await _loadMaterialsWorkspace();
    } catch (e) {
      _snack('保存原材料失败：$e');
    }
  }

  Future<void> _deleteMaterial(V21MaterialItem mat) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('确认删除原材料'),
        content: Text('确定删除原材料「${mat.name}」吗？删除后不可恢复。'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(backgroundColor: ctx.v21Danger),
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('确认删除'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;
    try {
      await widget.client.get(materialDeleteEndpoint, query: {'id': mat.id});
      _snack('已删除原材料：${mat.name}');
      await _loadMaterialsWorkspace();
    } catch (e) {
      _snack('删除失败：$e');
    }
  }

  Future<void> _stockMove(V21MaterialItem mat, {required bool inbound}) async {
    final payload = await showV21StockMoveDialog(
      context,
      material: mat,
      inbound: inbound,
    );
    if (payload == null) return;
    try {
      await widget.client.post(
        inbound ? materialInboundEndpoint : materialOutboundEndpoint,
        body: payload,
      );
      _snack('${inbound ? '入库' : '出库'}成功：${mat.name} × ${payload['quantity']}');
      await _loadMaterialsWorkspace();
    } catch (e) {
      _snack('库存变更失败：$e');
    }
  }

  Future<void> _runStocktake({V21MaterialItem? initial}) async {
    final payload = await showV21StocktakeDialog(
      context,
      materials: _materials,
      initial: initial,
    );
    if (payload == null) return;
    try {
      await widget.client.post(materialStocktakeEndpoint, body: payload);
      _snack('盘点校核已完成并写入流水');
      await _loadMaterialsWorkspace();
    } catch (e) {
      _snack('盘点提交失败：$e');
    }
  }

  Future<void> _createPurchase({List<Map<String, dynamic>>? prefillLines}) async {
    await _ensureBaseRefs();
    if (!mounted) return;
    final payload = await showV21PurchaseCreateDialog(
      context,
      suppliers: _suppliers,
      warehouses: _warehouses,
      materials: _materials,
      prefillLines: prefillLines,
    );
    if (payload == null) return;
    try {
      await widget.client.post(settingsInventoryPurchaseSaveEndpoint, body: payload);
      _snack('采购单已创建并提交审核');
      if (_tab != 1) {
        setState(() {
          _tab = 1;
          _supplySubTab = 0;
        });
      }
      await _loadPurchaseAndSuppliers();
    } catch (e) {
      _snack('创建采购单失败：$e');
    }
  }

  Future<void> _purchaseAction(V21PurchaseOrder po, String action, String label) async {
    String reason = '';
    if (action == 'reject') {
      final ctrl = TextEditingController();
      final ok = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: Text('驳回采购单 #${po.id}'),
          content: TextField(
            controller: ctrl,
            decoration: const InputDecoration(labelText: '驳回原因 *'),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消'),
            ),
            FilledButton(
              style: FilledButton.styleFrom(backgroundColor: ctx.v21Danger),
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('确认驳回'),
            ),
          ],
        ),
      );
      if (ok != true || ctrl.text.trim().isEmpty) return;
      reason = ctrl.text.trim();
    } else {
      final ok = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: Text('$label采购单 #${po.id}'),
          content: Text(
            action == 'receive'
                ? '确认收货后将自动生成目标仓批次、递增原材料库存并更新移动加权均价，操作不可撤销。'
                : '确认对采购单 #${po.id} 执行「$label」？',
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: Text(label),
            ),
          ],
        ),
      );
      if (ok != true) return;
    }
    try {
      await widget.client.put(
        settingsInventoryPurchaseUpdateEndpoint,
        body: {
          'id': po.id,
          'action': action,
          if (reason.isNotEmpty) 'reason': reason,
        },
      );
      _snack('采购单 #${po.id} 已$label');
      await _loadPurchaseAndSuppliers();
    } catch (e) {
      _snack('操作失败：$e');
    }
  }

  Future<void> _saveSupplier({V21SupplierItem? existing}) async {
    final payload = await showV21SupplierDialog(
      context,
      existing: existing,
      canManageSettlement: _canManageInventory,
    );
    if (payload == null) return;
    try {
      if (existing == null) {
        await widget.client.post(settingsInventorySupplierSaveEndpoint, body: payload);
      } else {
        await widget.client.put(settingsInventorySupplierUpdateEndpoint, body: payload);
      }
      _snack('已保存供应商：${payload['name']}');
      await _loadPurchaseAndSuppliers();
    } catch (e) {
      _snack('保存供应商失败：$e');
    }
  }

  Future<void> _deleteSupplier(V21SupplierItem sup) async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('确认删除供应商'),
        content: Text('确定删除供应商「${sup.name}」吗？'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(backgroundColor: ctx.v21Danger),
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('确认删除'),
          ),
        ],
      ),
    );
    if (ok != true) return;
    try {
      await widget.client.delete(
        settingsInventorySupplierDeleteEndpoint,
        query: {'id': sup.id},
      );
      _snack('已删除供应商：${sup.name}');
      await _loadPurchaseAndSuppliers();
    } catch (e) {
      _snack('删除供应商失败：$e');
    }
  }

  Future<void> _createTransfer() async {
    await _ensureBaseRefs();
    if (!mounted) return;
    final payload = await showV21TransferCreateDialog(
      context,
      warehouses: _warehouses,
      batches: _batches,
      materialsById: _materialsById,
      fefoRanks: _fefoRanks,
    );
    if (payload == null) return;
    try {
      await widget.client.post(settingsInventoryTransferSaveEndpoint, body: payload);
      _snack('调拨单已发起，状态：在途');
      await _loadTransfersAndBatches();
    } catch (e) {
      _snack('发起调拨失败：$e');
    }
  }

  Future<void> _receiveTransfer(V21TransferOrder trf) async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('确认调拨收货 #${trf.id}'),
        content: const Text('确认收货后目标仓库将按源批次号与效期生成对应库存批次。'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('确认收货'),
          ),
        ],
      ),
    );
    if (ok != true) return;
    try {
      await widget.client.put(settingsInventoryTransferReceiveEndpoint(trf.id));
      _snack('调拨单 #${trf.id} 已收货入目标仓');
      await _loadTransfersAndBatches();
    } catch (e) {
      _snack('调拨收货失败：$e');
    }
  }

  Future<void> _saveBom({V21BomVersion? existing}) async {
    final payload = await showV21BomDialog(
      context,
      dishes: _dishes,
      materials: _materials,
      existing: existing,
    );
    if (payload == null) return;
    try {
      if (existing == null) {
        await widget.client.post(settingsInventoryBomSaveEndpoint, body: payload);
      } else {
        await widget.client.put(settingsInventoryBomUpdateEndpoint, body: payload);
      }
      _snack(existing == null ? '已创建新 BOM 版本' : '已更新 BOM 配方');
      await _loadBomsWorkspace();
    } catch (e) {
      _snack('保存 BOM 失败：$e');
    }
  }

  Future<void> _activateBom(V21BomVersion bom) async {
    try {
      await widget.client.put(settingsInventoryBomActivateEndpoint(bom.id));
      _snack('已激活 BOM v${bom.versionNo} 为生效版本');
      await _loadBomsWorkspace();
    } catch (e) {
      _snack('激活版本失败：$e');
    }
  }

  Future<void> _saveWarehouse({V21WarehouseItem? existing}) async {
    final payload = await showV21WarehouseDialog(context, existing: existing);
    if (payload == null) return;
    try {
      if (existing == null) {
        await widget.client.post(settingsInventoryWarehouseSaveEndpoint, body: payload);
      } else {
        await widget.client.put(settingsInventoryWarehouseUpdateEndpoint, body: payload);
      }
      _snack('已保存仓库：${payload['name']}');
      await _loadWarehousesAndPrep();
    } catch (e) {
      _snack('保存仓库失败：$e');
    }
  }

  Future<void> _editPrepConfig() async {
    final payload = await showV21PrepConfigDialog(
      context,
      currentConfig: _prepConfig,
    );
    if (payload == null) return;
    try {
      await widget.client.post(stockPrepConfigSaveEndpoint, body: payload);
      _snack('智能备货规则已保存');
      await _loadWarehousesAndPrep();
    } catch (e) {
      _snack('保存规则失败：$e');
    }
  }

  Future<void> _runForecastAndGeneratePlan() async {
    setState(() => _loading = true);
    try {
      final fRaw = await widget.client.get(
        reportStockPrepForecastEndpoint,
        query: {'persist': 'true'},
      );
      final fm = v21Map(fRaw);
      final forecast = fm['forecast'] is Map ? v21Map(fm['forecast']) : fm;
      final runId = v21Int(
        forecast['runId'] ?? forecast['run_id'] ?? forecast['id'],
      );
      if (runId > 0) {
        await widget.client.post(
          stockPrepPlanGenerateEndpoint,
          query: {'runId': runId},
        );
        _snack('已生成销量预测 Run #$runId 并产出次日备货计划');
      } else {
        _snack('预测已执行，但未返回可生成计划的 runId');
      }
      await _loadWarehousesAndPrep();
    } catch (e) {
      if (mounted) setState(() => _loading = false);
      _snack('触发预测或生成计划失败：$e');
    }
  }

  Future<void> _confirmPrepPlan(Map<String, dynamic> plan) async {
    final id = v21Int(plan['id']);
    if (id <= 0) return;
    final ctrl = _prepQtyCtrls[id];
    final finalQty = double.tryParse(ctrl?.text.trim() ?? '') ??
        v21Double(plan['final_qty'] ?? plan['suggested_qty'] ?? plan['suggestedQty']);
    try {
      await widget.client.post(
        stockPrepPlanUpdateEndpoint,
        body: {
          'id': id,
          'final_qty': finalQty,
          'status': 1,
          'skip_adjust_ratio_check': true,
        },
      );
      _snack('已确认备货计划 #$id（最终量 ${finalQty.toStringAsFixed(2)}）');
      await _loadWarehousesAndPrep();
    } catch (e) {
      _snack('确认备货计划失败：$e');
    }
  }

  Future<void> _batchConfirmPrepPlans() async {
    if (_selectedPrepPlanIds.isEmpty) return;
    try {
      await widget.client.post(
        stockPrepPlanBatchStatusEndpoint,
        body: {'ids': _selectedPrepPlanIds.toList(), 'status': 1},
      );
      _snack('已批量确认 ${_selectedPrepPlanIds.length} 条备货计划');
      await _loadWarehousesAndPrep();
    } catch (e) {
      _snack('批量确认失败：$e');
    }
  }

  // ==================== BUILD ====================

  @override
  Widget build(BuildContext context) {
    final lowCount = _alerts.length;
    final pendingPo =
        _purchases.where((p) => p.status == 'PENDING_REVIEW').length;
    final tabs = [
      lowCount > 0 ? '原材料与出入库 ($lowCount预警)' : '原材料与出入库',
      pendingPo > 0 ? '采购与供应商 ($pendingPo待审)' : '采购与供应商',
      '调拨与批次 FEFO',
      'BOM 配方与毛利',
      '仓库与智能备货',
    ];

    return Column(
      children: [
        V21L2TabBar(
          tabs: tabs,
          selectedIndex: _tab,
          onSelect: (idx) {
            setState(() => _tab = idx);
            _loadTab(idx);
          },
          trailing: OutlinedButton.icon(
            onPressed: _loading ? null : () => _loadTab(_tab),
            icon: const Icon(Icons.refresh, size: 14),
            label: const Text('刷新'),
          ),
        ),
        Expanded(
          child: switch (_tab) {
            0 => _buildMaterialsTab(context),
            1 => _buildPurchaseSupplierTab(context),
            2 => _buildTransferBatchTab(context),
            3 => _buildBomsTab(context),
            _ => _buildWarehousePrepTab(context),
          },
        ),
      ],
    );
  }

  Widget _wrapPage(BuildContext context, List<Widget> children) {
    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (_error != null) ...[
            V21ErrorBanner(
              message: _error!,
              onRetry: () => _loadTab(_tab),
            ),
            const SizedBox(height: 12),
          ],
          ...children,
        ],
      ),
    );
  }

  Widget _buildKpiRow(List<Widget> tiles) {
    return LayoutBuilder(
      builder: (context, constraints) {
        final cols = constraints.maxWidth >= 880
            ? tiles.length.clamp(1, 4)
            : (constraints.maxWidth >= 520 ? 2 : 1);
        final w = (constraints.maxWidth - (cols - 1) * 12) / cols;
        return Wrap(
          spacing: 12,
          runSpacing: 12,
          children: [
            for (final tile in tiles) SizedBox(width: w, child: tile),
          ],
        );
      },
    );
  }

  Widget _fullWidthTable(Widget table) {
    return LayoutBuilder(
      builder: (context, constraints) {
        return SingleChildScrollView(
          scrollDirection: Axis.horizontal,
          child: ConstrainedBox(
            constraints: BoxConstraints(minWidth: constraints.maxWidth),
            child: table,
          ),
        );
      },
    );
  }

  Widget _responsiveSplit({
    required Widget left,
    required Widget right,
    int leftFlex = 15,
    int rightFlex = 10,
  }) {
    return LayoutBuilder(
      builder: (context, constraints) {
        if (constraints.maxWidth >= 1060) {
          return Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Expanded(flex: leftFlex, child: left),
              const SizedBox(width: 14),
              Expanded(flex: rightFlex, child: right),
            ],
          );
        }
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            left,
            const SizedBox(height: 14),
            right,
          ],
        );
      },
    );
  }

  // ==================== TAB 0: 原材料与出入库 ====================

  Widget _buildMaterialsTab(BuildContext context) {
    final totalValuation = calculateTotalValuation(_materials);
    final filtered = _materials.where((m) {
      if (_onlyLowStock && !m.isLowStock) return false;
      if (_materialKeyword.isNotEmpty &&
          !m.name.toLowerCase().contains(_materialKeyword.toLowerCase())) {
        return false;
      }
      return true;
    }).toList();

    final selectedMat = _materialsById[_selectedMaterialId];

    final leftCard = V21Card(
      title: '原材料库存台账（移动均价 / 安全线 / 出入库与盘点）',
      subtitle: '点击行在右侧查看该原料出入库与盘点流水；出库严格防负库存',
      trailing: Wrap(
        spacing: 8,
        runSpacing: 6,
        children: [
          if (_alerts.isNotEmpty && _canManageInventory)
            OutlinedButton.icon(
              onPressed: () {
                final prefill = _alerts
                    .map(
                      (m) => {
                        'materialId': m.id,
                        'qty': (m.alertThreshold * 2 - m.stock).clamp(1.0, 9999.0),
                        'price': m.unitCost,
                      },
                    )
                    .toList();
                _createPurchase(prefillLines: prefill);
              },
              icon: const Icon(Icons.shopping_cart_checkout, size: 15),
              label: const Text('低库存一键补货'),
            ),
          OutlinedButton.icon(
            onPressed: _materials.isEmpty
                ? null
                : () => _runStocktake(initial: selectedMat),
            icon: const Icon(Icons.fact_check_outlined, size: 15),
            label: const Text('快速盘点'),
          ),
          FilledButton.icon(
            onPressed: () => _saveMaterial(),
            icon: const Icon(Icons.add, size: 16),
            label: const Text('新增原材料'),
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Wrap(
            spacing: 8,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              SizedBox(
                width: 220,
                child: TextField(
                  decoration: const InputDecoration(
                    hintText: '搜索原材料名称...',
                    prefixIcon: Icon(Icons.search, size: 16),
                  ),
                  onChanged: (v) => setState(() => _materialKeyword = v.trim()),
                ),
              ),
              ChoiceChip(
                label: Text('全部 (${_materials.length})'),
                selected: !_onlyLowStock,
                onSelected: (_) => setState(() => _onlyLowStock = false),
              ),
              ChoiceChip(
                label: Text('低库存预警 (${_alerts.length})'),
                selected: _onlyLowStock,
                onSelected: (_) => setState(() => _onlyLowStock = true),
              ),
            ],
          ),
          const SizedBox(height: 12),
          if (_loading)
            const Padding(
              padding: EdgeInsets.all(24),
              child: Center(child: CircularProgressIndicator()),
            )
          else if (filtered.isEmpty)
            const V21EmptyBox(
              title: '暂无匹配原材料记录',
              subtitle: '点击右上角“新增原材料”建立进销存与成本台账',
            )
          else
            _fullWidthTable(DataTable(
                showCheckboxColumn: false,
                columns: const [
                  DataColumn(label: Text('原材料')),
                  DataColumn(label: Text('单位')),
                  DataColumn(label: Text('当前库存'), numeric: true),
                  DataColumn(label: Text('安全线'), numeric: true),
                  DataColumn(label: Text('移动均价'), numeric: true),
                  DataColumn(label: Text('库存货值'), numeric: true),
                  DataColumn(label: Text('状态')),
                  DataColumn(label: Text('操作')),
                ],
                rows: [
                  for (final m in filtered)
                    DataRow(
                      selected: m.id == _selectedMaterialId,
                      onSelectChanged: (_) {
                        setState(() => _selectedMaterialId = m.id);
                        _loadLedgerOnly(m.id);
                      },
                      cells: [
                        DataCell(Text(
                          m.name,
                          style: const TextStyle(fontWeight: FontWeight.w600),
                        )),
                        DataCell(Text(m.unit)),
                        DataCell(Text(
                          m.stock.toStringAsFixed(2),
                          style: TextStyle(
                            fontWeight: FontWeight.w700,
                            color: m.isLowStock ? context.v21Danger : null,
                          ),
                        )),
                        DataCell(Text(m.alertThreshold.toStringAsFixed(2))),
                        DataCell(Text(v21Yuan(m.unitCost))),
                        DataCell(Text(v21Yuan(m.valuation))),
                        DataCell(V21Badge(
                          m.isLowStock ? '低库存预警' : '正常',
                          tone: m.isLowStock ? V21Tone.danger : V21Tone.ok,
                        )),
                        DataCell(Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            TextButton(
                              onPressed: () => _stockMove(m, inbound: true),
                              child: const Text('入库'),
                            ),
                            TextButton(
                              onPressed: () => _stockMove(m, inbound: false),
                              child: Text(
                                '出库',
                                style: TextStyle(color: context.v21Warn),
                              ),
                            ),
                            TextButton(
                              onPressed: () => _saveMaterial(existing: m),
                              child: const Text('编辑'),
                            ),
                            TextButton(
                              style: TextButton.styleFrom(
                                foregroundColor: context.v21Danger,
                              ),
                              onPressed: () => _deleteMaterial(m),
                              child: const Text('删除'),
                            ),
                          ],
                        )),
                      ],
                    ),
                ],
              ),
            ),
        ],
      ),
    );

    final rightCard = V21Card(
      title: selectedMat != null
          ? '出入库流水 · ${selectedMat.name}'
          : '出入库与盘点流水',
      subtitle: '合并展示采购入库、手工入库、厨房领用与盘点差异',
      trailing: Wrap(
        spacing: 4,
        children: [
          for (final opt in const [('ALL', '全部'), ('IN', '入库'), ('OUT', '出库')])
            ChoiceChip(
              label: Text(opt.$2, style: const TextStyle(fontSize: 11)),
              selected: _ledgerTypeFilter == opt.$1,
              onSelected: (_) {
                setState(() => _ledgerTypeFilter = opt.$1);
                _loadLedgerOnly(_selectedMaterialId);
              },
            ),
        ],
      ),
      child: _ledger.isEmpty
          ? const V21EmptyBox(
              title: '暂无出入库流水',
              subtitle: '执行入库、出库、盘点或采购收货后将实时记录在此',
            )
          : Column(
              children: [
                for (final item in _ledger.take(20))
                  Container(
                    margin: const EdgeInsets.only(bottom: 8),
                    padding: const EdgeInsets.all(10),
                    decoration: BoxDecoration(
                      color: context.v21Subtle,
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(color: context.v21Border),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          mainAxisAlignment: MainAxisAlignment.spaceBetween,
                          children: [
                            V21Badge(
                              '${item.isInbound ? '入库 +' : '出库 -'}${item.quantity.toStringAsFixed(2)} ${item.unit}',
                              tone: item.isInbound ? V21Tone.ok : V21Tone.warn,
                            ),
                            if (item.price != null && item.price! > 0)
                              Text(
                                '单价 ${v21Yuan(item.price)}',
                                style: TextStyle(
                                  fontSize: 11.5,
                                  color: context.v21Ink2,
                                ),
                              ),
                          ],
                        ),
                        const SizedBox(height: 4),
                        Text(
                          item.remark.isNotEmpty
                              ? item.remark
                              : (item.reason.isNotEmpty ? item.reason : item.materialName),
                          style: const TextStyle(
                            fontSize: 12.5,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                        const SizedBox(height: 2),
                        Text(
                          '${item.materialName} · ${item.createdAt}',
                          style: TextStyle(fontSize: 11, color: context.v21Ink3),
                        ),
                      ],
                    ),
                  ),
              ],
            ),
    );

    return _wrapPage(context, [
      _buildKpiRow([
        V21KpiTile(
          label: '在库原材料 SKU',
          value: '${_materials.length} 种',
          sub: '支持入库/出库/盘点闭环',
        ),
        V21KpiTile(
          label: '库存原料总估值',
          value: v21Yuan(totalValuation),
          sub: '按移动加权平均成本实时核算',
          valueColor: context.v21Accent,
        ),
        V21KpiTile(
          label: '低库存预警数',
          value: '${_alerts.length} 项',
          sub: _alerts.isEmpty ? '库存健康充足' : '建议及时发起采购补货',
          valueColor:
              _alerts.isNotEmpty ? context.v21Danger : context.v21Success,
        ),
        V21KpiTile(
          label: '当前原料流水笔数',
          value: '${_ledger.length} 笔',
          sub: selectedMat?.name ?? '全店合并台账',
          valueColor: context.v21Success,
        ),
      ]),
      const SizedBox(height: 14),
      _responsiveSplit(left: leftCard, right: rightCard),
    ]);
  }

  // ==================== TAB 1: 采购与供应商 ====================

  Widget _buildPurchaseSupplierTab(BuildContext context) {
    final filteredPos = _purchases.where((p) {
      if (_purchaseStatusFilter == 'ALL') return true;
      return p.status == _purchaseStatusFilter;
    }).toList();

    return _wrapPage(context, [
      V21Card(
        title: _supplySubTab == 0
            ? '采购单审核流（${_purchases.length}）'
            : '供应商档案（${_suppliers.length}）',
        subtitle: _supplySubTab == 0
            ? '待审核 → 审核通过 → 确认收货（自动生成批次并同步原料库存与移动均价）'
            : '结算信息按 inventory:manage 权限受控展示，只读视角自动脱敏',
        trailing: Wrap(
          spacing: 8,
          runSpacing: 6,
          children: [
            SegmentedButton<int>(
              segments: [
                ButtonSegment(value: 0, label: Text('采购单 (${_purchases.length})')),
                ButtonSegment(value: 1, label: Text('供应商 (${_suppliers.length})')),
              ],
              selected: {_supplySubTab},
              onSelectionChanged: (s) => setState(() => _supplySubTab = s.first),
            ),
            if (_canManageInventory)
              OutlinedButton.icon(
                onPressed: () => _saveSupplier(),
                icon: const Icon(Icons.storefront_outlined, size: 15),
                label: const Text('新增供应商'),
              ),
            if (_canManageInventory)
              FilledButton.icon(
                onPressed: () => _createPurchase(),
                icon: const Icon(Icons.add, size: 16),
                label: const Text('新建采购单'),
              ),
          ],
        ),
        child: _loading
            ? const Padding(
                padding: EdgeInsets.all(24),
                child: Center(child: CircularProgressIndicator()),
              )
            : _supplySubTab == 0
                ? _buildPurchaseTable(context, filteredPos)
                : _buildSupplierTable(context),
      ),
    ]);
  }

  Widget _buildPurchaseTable(BuildContext context, List<V21PurchaseOrder> list) {
    const statusLabels = {
      'ALL': '全部',
      'PENDING_REVIEW': '待审核',
      'APPROVED': '已审核',
      'RECEIVED': '已收货',
      'REJECTED': '已驳回',
    };

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Wrap(
          spacing: 8,
          runSpacing: 6,
          children: [
            for (final entry in statusLabels.entries)
              ChoiceChip(
                label: Text(entry.value),
                selected: _purchaseStatusFilter == entry.key,
                onSelected: (_) =>
                    setState(() => _purchaseStatusFilter = entry.key),
              ),
          ],
        ),
        const SizedBox(height: 12),
        if (list.isEmpty)
          const V21EmptyBox(
            title: '暂无采购单',
            subtitle: '点击右上角“新建采购单”发起采购并进入审核流',
          )
        else
          _fullWidthTable(DataTable(
              columns: const [
                DataColumn(label: Text('采购单号')),
                DataColumn(label: Text('供应商')),
                DataColumn(label: Text('目标仓库')),
                DataColumn(label: Text('采购明细')),
                DataColumn(label: Text('采购总额'), numeric: true),
                DataColumn(label: Text('状态')),
                DataColumn(label: Text('更新时间')),
                DataColumn(label: Text('操作')),
              ],
              rows: [
                for (final po in list)
                  DataRow(
                    cells: [
                      DataCell(Text(
                        'PO-${po.id}',
                        style: const TextStyle(fontWeight: FontWeight.w700),
                      )),
                      DataCell(Text(
                        _suppliersById[po.supplierId]?.name ??
                            '供应商 #${po.supplierId}',
                      )),
                      DataCell(Text(
                        _warehousesById[po.warehouseId]?.name ??
                            '仓库 #${po.warehouseId}',
                      )),
                      DataCell(Text(
                        po.items
                            .map((i) {
                              final mat = _materialsById[i.materialId];
                              final name = mat?.name ?? '原料#${i.materialId}';
                              final unit = i.unit.isNotEmpty
                                  ? i.unit
                                  : (mat?.unit ?? '');
                              return '$name × ${i.qty}$unit';
                            })
                            .join(' · '),
                      )),
                      DataCell(Text(
                        v21Yuan(po.totalAmount),
                        style: const TextStyle(fontWeight: FontWeight.w600),
                      )),
                      DataCell(_purchaseStatusBadge(po.status)),
                      DataCell(Text(po.updatedAt.isNotEmpty ? po.updatedAt : po.createdAt)),
                      DataCell(Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          if (_canManageInventory && po.status == 'PENDING_REVIEW') ...[
                            FilledButton(
                              onPressed: () =>
                                  _purchaseAction(po, 'approve', '审核通过'),
                              child: const Text('审核通过'),
                            ),
                            const SizedBox(width: 6),
                            OutlinedButton(
                              style: OutlinedButton.styleFrom(
                                foregroundColor: context.v21Danger,
                              ),
                              onPressed: () => _purchaseAction(po, 'reject', '驳回'),
                              child: const Text('驳回'),
                            ),
                          ] else if (_canManageInventory &&
                              po.status == 'APPROVED') ...[
                            FilledButton(
                              onPressed: () =>
                                  _purchaseAction(po, 'receive', '确认收货'),
                              child: const Text('确认收货入库'),
                            ),
                          ],
                          TextButton(
                            onPressed: () => showV21PurchaseAuditDialog(
                              context,
                              purchase: po,
                            ),
                            child: const Text('轨迹'),
                          ),
                        ],
                      )),
                    ],
                  ),
              ],
            ),
          ),
      ],
    );
  }

  Widget _purchaseStatusBadge(String status) {
    return switch (status) {
      'PENDING_REVIEW' => const V21Badge('待审核', tone: V21Tone.warn),
      'APPROVED' => const V21Badge('已审核', tone: V21Tone.info),
      'RECEIVED' => const V21Badge('已收货', tone: V21Tone.ok),
      'REJECTED' => const V21Badge('已驳回', tone: V21Tone.danger),
      _ => V21Badge(status),
    };
  }

  Widget _buildSupplierTable(BuildContext context) {
    if (_suppliers.isEmpty) {
      return const V21EmptyBox(
        title: '暂无供应商档案',
        subtitle: '新增供应商后即可创建采购单并关联账期结算',
      );
    }
    return _fullWidthTable(DataTable(
        columns: const [
          DataColumn(label: Text('供应商名称')),
          DataColumn(label: Text('联系人')),
          DataColumn(label: Text('联系电话')),
          DataColumn(label: Text('供货范围')),
          DataColumn(label: Text('结算信息')),
          DataColumn(label: Text('状态')),
          DataColumn(label: Text('操作')),
        ],
        rows: [
          for (final s in _suppliers)
            DataRow(cells: [
              DataCell(Text(
                s.name,
                style: const TextStyle(fontWeight: FontWeight.w600),
              )),
              DataCell(Text(s.contactName.isEmpty ? '-' : s.contactName)),
              DataCell(Text(s.contactPhone.isEmpty ? '-' : s.contactPhone)),
              DataCell(Text(s.supplyScope.isEmpty ? '-' : s.supplyScope)),
              DataCell(Text(
                _canManageInventory
                    ? (s.settlementInfo?.isNotEmpty == true ? s.settlementInfo! : '-')
                    : '受权限脱敏隐藏',
                style: TextStyle(
                  color: _canManageInventory ? null : context.v21Ink3,
                ),
              )),
              DataCell(V21Badge(
                s.isEnabled ? '启用' : '停用',
                tone: s.isEnabled ? V21Tone.ok : V21Tone.neutral,
              )),
              DataCell(_canManageInventory
                  ? Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        TextButton(
                          onPressed: () => _saveSupplier(existing: s),
                          child: const Text('编辑'),
                        ),
                        TextButton(
                          style: TextButton.styleFrom(
                            foregroundColor: context.v21Danger,
                          ),
                          onPressed: () => _deleteSupplier(s),
                          child: const Text('删除'),
                        ),
                      ],
                    )
                  : const Text('-')),
            ]),
        ],
      ),
    );
  }

  // ==================== TAB 2: 调拨与批次 FEFO ====================

  Widget _buildTransferBatchTab(BuildContext context) {
    final ranks = _fefoRanks;
    final leftCard = V21Card(
      title: '门店调拨单（${_transfers.length}）',
      subtitle: '同经营主体约束 + FEFO 到期优先校验',
      trailing: _canManageInventory
          ? FilledButton.icon(
              onPressed: _createTransfer,
              icon: const Icon(Icons.swap_horiz, size: 16),
              label: const Text('发起调拨'),
            )
          : null,
      child: _loading
          ? const Padding(
              padding: EdgeInsets.all(24),
              child: Center(child: CircularProgressIndicator()),
            )
          : _transfers.isEmpty
              ? const V21EmptyBox(
                  title: '暂无调拨单',
                  subtitle: '可在同经营主体仓库之间按批次发起调拨',
                )
              : _fullWidthTable(DataTable(
                    columns: const [
                      DataColumn(label: Text('调拨单号')),
                      DataColumn(label: Text('源仓 → 目标仓')),
                      DataColumn(label: Text('明细')),
                      DataColumn(label: Text('状态')),
                      DataColumn(label: Text('操作')),
                    ],
                    rows: [
                      for (final t in _transfers)
                        DataRow(cells: [
                          DataCell(Text(
                            'TRF-${t.id}',
                            style: const TextStyle(fontWeight: FontWeight.w700),
                          )),
                          DataCell(Text(
                            '${_warehousesById[t.fromWarehouseId]?.name ?? '仓#${t.fromWarehouseId}'}'
                            ' → ${_warehousesById[t.toWarehouseId]?.name ?? '仓#${t.toWarehouseId}'}',
                          )),
                          DataCell(Text(
                            t.items.map((item) {
                              final mid = v21Int(item['materialId']);
                              final name = _materialsById[mid]?.name ?? '原料#$mid';
                              return '$name × ${item['qty']}';
                            }).join(' · '),
                          )),
                          DataCell(V21Badge(
                            t.status == 'IN_TRANSIT'
                                ? '在途'
                                : (t.status == 'RECEIVED' ? '已收货' : t.status),
                            tone: t.status == 'RECEIVED'
                                ? V21Tone.ok
                                : V21Tone.warn,
                          )),
                          DataCell(
                            _canManageInventory && t.status == 'IN_TRANSIT'
                                ? FilledButton(
                                    onPressed: () => _receiveTransfer(t),
                                    child: const Text('确认收货'),
                                  )
                                : Text(
                                    t.status == 'RECEIVED' ? '已入目标仓' : '-',
                                    style: TextStyle(color: context.v21Ink3),
                                  ),
                          ),
                        ]),
                    ],
                  ),
                ),
    );

    final rightCard = V21Card(
      title: '批次库存与 FEFO 建议（${_batches.length}）',
      subtitle: '按到期日升序排序，标示优先出库序号与 7 日临期预警',
      trailing: SizedBox(
        width: 170,
        child: DropdownButtonFormField<int?>(
          initialValue: _batchWarehouseFilter,
          decoration: const InputDecoration(labelText: '按仓库筛选'),
          items: [
            const DropdownMenuItem<int?>(value: null, child: Text('全部仓库')),
            for (final w in _warehouses)
              DropdownMenuItem<int?>(value: w.id, child: Text(w.name)),
          ],
          onChanged: (v) {
            setState(() => _batchWarehouseFilter = v);
            _loadTransfersAndBatches();
          },
        ),
      ),
      child: _batches.isEmpty
          ? const V21EmptyBox(
              title: '暂无批次库存',
              subtitle: '采购收货或调拨收货后将自动生成可追踪批次',
            )
          : _fullWidthTable(DataTable(
                columns: const [
                  DataColumn(label: Text('FEFO')),
                  DataColumn(label: Text('批次号 / 原料')),
                  DataColumn(label: Text('仓库')),
                  DataColumn(label: Text('余量'), numeric: true),
                  DataColumn(label: Text('效期')),
                ],
                rows: [
                  for (final b in _batches)
                    () {
                      final rank = ranks[b.id];
                      final (expStatus, daysLeft) =
                          classifyBatchExpiry(b.expiryDate);
                      final expBadge = switch (expStatus) {
                        V21ExpiryStatus.expired =>
                          V21Badge('已过期 (${b.expiryDate})', tone: V21Tone.danger),
                        V21ExpiryStatus.expiringSoon => V21Badge(
                            '${b.expiryDate} ($daysLeft天临期)',
                            tone: V21Tone.warn,
                          ),
                        V21ExpiryStatus.normal =>
                          V21Badge('${b.expiryDate}', tone: V21Tone.ok),
                        V21ExpiryStatus.none =>
                          const V21Badge('未设效期', tone: V21Tone.neutral),
                      };
                      final mat = _materialsById[b.materialId];
                      return DataRow(cells: [
                        DataCell(
                          rank != null
                              ? V21Badge(
                                  rank == 1 ? '#1 优先' : '#$rank',
                                  tone: rank == 1 ? V21Tone.danger : V21Tone.info,
                                )
                              : const Text('-'),
                        ),
                        DataCell(Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          mainAxisAlignment: MainAxisAlignment.center,
                          children: [
                            Text(
                              b.batchNo,
                              style: const TextStyle(
                                fontSize: 11.5,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                            Text(
                              mat?.name ?? '原料 #${b.materialId}',
                              style: TextStyle(
                                fontSize: 11.5,
                                color: context.v21Ink2,
                              ),
                            ),
                          ],
                        )),
                        DataCell(Text(
                          _warehousesById[b.warehouseId]?.name ??
                              '仓 #${b.warehouseId}',
                        )),
                        DataCell(Text(
                          '${b.qty.toStringAsFixed(2)} ${mat?.unit ?? ''}',
                          style: const TextStyle(fontWeight: FontWeight.w600),
                        )),
                        DataCell(expBadge),
                      ]);
                    }(),
                ],
              ),
            ),
    );

    return _wrapPage(context, [
      _responsiveSplit(left: leftCard, right: rightCard, leftFlex: 12, rightFlex: 12),
    ]);
  }

  // ==================== TAB 3: BOM 配方与毛利 ====================

  Widget _buildBomsTab(BuildContext context) {
    final activeBoms = _boms.where((b) => b.isActive).toList();
    final margins = <double>[];
    int lowMarginCount = 0;
    for (final b in activeBoms) {
      final cost = calculateBomCost(b, _materialsById);
      final dish = _dishesById[b.dishId];
      if (dish != null && dish.price > 0) {
        final pct = calculateGrossMarginPct(dish.price, cost);
        if (pct != null) {
          margins.add(pct);
          if (pct < 55) lowMarginCount++;
        }
      }
    }
    final avgMargin = margins.isEmpty
        ? null
        : margins.reduce((a, b) => a + b) / margins.length;

    return _wrapPage(context, [
      _buildKpiRow([
        V21KpiTile(
          label: '已配置生效 BOM 菜品',
          value: '${activeBoms.length} 道',
          sub: '同菜品仅 1 个 ACTIVE 版本',
        ),
        V21KpiTile(
          label: '平均理论毛利率',
          value: avgMargin != null ? '${avgMargin.toStringAsFixed(1)}%' : '-',
          sub: '基于生效 BOM × 原料移动均价',
          valueColor: context.v21Success,
        ),
        V21KpiTile(
          label: '低毛利预警 (<55%)',
          value: '$lowMarginCount 道',
          sub: lowMarginCount > 0 ? '建议核查原料成本或调价' : '毛利结构健康',
          valueColor:
              lowMarginCount > 0 ? context.v21Warn : context.v21Success,
        ),
        V21KpiTile(
          label: 'BOM 历史版本',
          value: '${_boms.length - activeBoms.length} 个',
          sub: '支持一键切换激活版本',
        ),
      ]),
      const SizedBox(height: 14),
      V21Card(
        title: '菜品 BOM 成本配方与理论毛利（${_boms.length}）',
        subtitle: '按版本管理配方明细，实时联动原料移动均价与菜品售价核算理论毛利率',
        trailing: _canManageInventory
            ? FilledButton.icon(
                onPressed: () => _saveBom(),
                icon: const Icon(Icons.add, size: 16),
                label: const Text('新建 BOM 版本'),
              )
            : null,
        child: _loading
            ? const Padding(
                padding: EdgeInsets.all(24),
                child: Center(child: CircularProgressIndicator()),
              )
            : _boms.isEmpty
                ? const V21EmptyBox(
                    title: '暂无 BOM 配方记录',
                    subtitle: '为菜品配置原料消耗配比后自动核算理论成本与毛利率',
                  )
                : _fullWidthTable(DataTable(
                      columns: const [
                        DataColumn(label: Text('菜品')),
                        DataColumn(label: Text('版本')),
                        DataColumn(label: Text('状态')),
                        DataColumn(label: Text('配方消耗明细')),
                        DataColumn(label: Text('理论成本'), numeric: true),
                        DataColumn(label: Text('售价'), numeric: true),
                        DataColumn(label: Text('理论毛利率'), numeric: true),
                        DataColumn(label: Text('操作')),
                      ],
                      rows: [
                        for (final b in _boms)
                          () {
                            final dish = _dishesById[b.dishId];
                            final cost = calculateBomCost(b, _materialsById);
                            final pct = dish != null
                                ? calculateGrossMarginPct(dish.price, cost)
                                : null;
                            final detailStr = b.items.map((line) {
                              final mat = _materialsById[line.materialId];
                              final name = mat?.name ?? '原料#${line.materialId}';
                              final unit = line.unit.isNotEmpty
                                  ? line.unit
                                  : (mat?.unit ?? '');
                              return '$name × ${line.qty}$unit';
                            }).join(' · ');

                            return DataRow(cells: [
                              DataCell(Text(
                                dish?.name ?? '菜品 #${b.dishId}',
                                style: const TextStyle(fontWeight: FontWeight.w600),
                              )),
                              DataCell(Text('v${b.versionNo}')),
                              DataCell(V21Badge(
                                b.isActive ? '生效中' : '历史版本',
                                tone: b.isActive ? V21Tone.ok : V21Tone.neutral,
                              )),
                              DataCell(Text(detailStr.isEmpty ? '-' : detailStr)),
                              DataCell(Text(v21Yuan(cost))),
                              DataCell(
                                Text(dish != null ? v21Yuan(dish.price) : '-'),
                              ),
                              DataCell(
                                pct != null
                                    ? V21Badge(
                                        '${pct.toStringAsFixed(1)}%',
                                        tone: pct >= 60
                                            ? V21Tone.ok
                                            : (pct >= 50
                                                ? V21Tone.warn
                                                : V21Tone.danger),
                                      )
                                    : const Text('-'),
                              ),
                              DataCell(_canManageInventory
                                  ? Row(
                                      mainAxisSize: MainAxisSize.min,
                                      children: [
                                        TextButton(
                                          onPressed: () => _saveBom(existing: b),
                                          child: const Text('编辑'),
                                        ),
                                        if (!b.isActive)
                                          TextButton(
                                            onPressed: () => _activateBom(b),
                                            child: const Text('激活'),
                                          ),
                                      ],
                                    )
                                  : const Text('-')),
                            ]);
                          }(),
                      ],
                    ),
                  ),
      ),
    ]);
  }

  // ==================== TAB 4: 仓库与智能备货 ====================

  Widget _buildWarehousePrepTab(BuildContext context) {
    final runId = v21Int(
      _latestForecast['runId'] ??
          _latestForecast['run_id'] ??
          _latestForecast['id'],
    );

    final leftCard = V21Card(
      title: '智能备货工作台（${_prepPlans.length}）',
      subtitle: '结合历史销量预测与菜品 BOM 生成次日备货清单，支持微调、批量确认与缺口转采购',
      trailing: Wrap(
        spacing: 8,
        runSpacing: 6,
        children: [
          OutlinedButton.icon(
            onPressed: _editPrepConfig,
            icon: const Icon(Icons.tune, size: 15),
            label: const Text('备货规则配置'),
          ),
          FilledButton.icon(
            onPressed: _loading ? null : _runForecastAndGeneratePlan,
            icon: const Icon(Icons.auto_awesome, size: 15),
            label: const Text('运行预测并生成计划'),
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
            decoration: BoxDecoration(
              color: context.v21Subtle,
              borderRadius: BorderRadius.circular(8),
              border: Border.all(color: context.v21Border),
            ),
            child: Wrap(
              spacing: 12,
              runSpacing: 8,
              alignment: WrapAlignment.spaceBetween,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Text(
                  runId > 0
                      ? '最新预测批次：Run #$runId · 安全系数 ${v21Str(_prepConfig['safety_factor'] ?? _prepConfig['safetyFactor'], '1.15')}'
                      : '当前暂无落库预测批次，点击右上角「运行预测并生成计划」',
                  style: TextStyle(fontSize: 12, color: context.v21Ink2),
                ),
                Wrap(
                  spacing: 8,
                  children: [
                    if (_selectedPrepPlanIds.isNotEmpty)
                      OutlinedButton(
                        onPressed: _batchConfirmPrepPlans,
                        child: Text('批量确认 (${_selectedPrepPlanIds.length})'),
                      ),
                    if (_prepPlans.isNotEmpty && _canManageInventory)
                      FilledButton(
                        onPressed: () {
                          final prefill = <Map<String, dynamic>>[];
                          for (final p in _prepPlans) {
                            final mid = v21Int(p['material_id'] ?? p['materialId']);
                            final qty = v21Double(
                              p['final_qty'] ??
                                  p['suggested_qty'] ??
                                  p['suggestedQty'],
                            );
                            final mat = _materialsById[mid];
                            final shortage = mat != null ? qty - mat.stock : qty;
                            if (mid > 0 && shortage > 0) {
                              prefill.add({
                                'materialId': mid,
                                'qty': shortage,
                                'price': mat?.unitCost ?? 0,
                              });
                            }
                          }
                          if (prefill.isEmpty) {
                            _snack('当前库存已覆盖全部备货建议，无缺口需采购');
                            return;
                          }
                          _createPurchase(prefillLines: prefill);
                        },
                        child: const Text('缺口转采购单'),
                      ),
                  ],
                ),
              ],
            ),
          ),
          const SizedBox(height: 12),
          if (_loading)
            const Padding(
              padding: EdgeInsets.all(24),
              child: Center(child: CircularProgressIndicator()),
            )
          else if (_prepPlans.isEmpty)
            const V21EmptyBox(
              title: '暂无已生成的智能备货计划',
              subtitle: '请先配置菜品 BOM 并运行销量预测生成次日备货计划',
            )
          else
            _fullWidthTable(DataTable(
                columns: const [
                  DataColumn(label: Text('备货日期')),
                  DataColumn(label: Text('原材料')),
                  DataColumn(label: Text('建议量'), numeric: true),
                  DataColumn(label: Text('当前库存'), numeric: true),
                  DataColumn(label: Text('最终确认量')),
                  DataColumn(label: Text('状态')),
                  DataColumn(label: Text('操作')),
                ],
                rows: [
                  for (final p in _prepPlans)
                    () {
                      final id = v21Int(p['id']);
                      final mid = v21Int(p['material_id'] ?? p['materialId']);
                      final mat = _materialsById[mid];
                      final suggested = v21Double(
                        p['suggested_qty'] ?? p['suggestedQty'] ?? p['quantity'],
                      );
                      final finalVal = v21Double(
                        p['final_qty'] ?? p['finalQty'],
                        suggested,
                      );
                      final status = v21Int(p['status']);
                      final ctrl = _prepQtyCtrls.putIfAbsent(
                        id,
                        () => TextEditingController(
                          text: finalVal.toStringAsFixed(2),
                        ),
                      );
                      final confirmed = status >= 1;
                      return DataRow(
                        selected: _selectedPrepPlanIds.contains(id),
                        onSelectChanged: confirmed
                            ? null
                            : (checked) {
                                setState(() {
                                  if (checked == true) {
                                    _selectedPrepPlanIds.add(id);
                                  } else {
                                    _selectedPrepPlanIds.remove(id);
                                  }
                                });
                              },
                        cells: [
                          DataCell(Text(v21Str(
                            p['prepare_date'] ?? p['planDate'],
                            '-',
                          ))),
                          DataCell(Text(
                            mat?.name ??
                                v21Str(p['materialName'], '原料 #$mid'),
                            style: const TextStyle(fontWeight: FontWeight.w600),
                          )),
                          DataCell(Text(suggested.toStringAsFixed(2))),
                          DataCell(Text(
                            mat != null ? mat.stock.toStringAsFixed(2) : '-',
                            style: TextStyle(
                              color: (mat != null && mat.stock < suggested)
                                  ? context.v21Danger
                                  : null,
                            ),
                          )),
                          DataCell(
                            confirmed
                                ? Text(finalVal.toStringAsFixed(2))
                                : SizedBox(
                                    width: 82,
                                    child: TextField(
                                      controller: ctrl,
                                      keyboardType:
                                          const TextInputType.numberWithOptions(
                                        decimal: true,
                                      ),
                                    ),
                                  ),
                          ),
                          DataCell(V21Badge(
                            confirmed ? '已确认' : '待确认',
                            tone: confirmed ? V21Tone.ok : V21Tone.warn,
                          )),
                          DataCell(
                            confirmed
                                ? Text(
                                    '已完成',
                                    style: TextStyle(color: context.v21Ink3),
                                  )
                                : TextButton(
                                    onPressed: () => _confirmPrepPlan(p),
                                    child: const Text('确认'),
                                  ),
                          ),
                        ],
                      );
                    }(),
                ],
              ),
            ),
        ],
      ),
    );

    final rightCard = V21Card(
      title: '仓库与经营主体档案（${_warehouses.length}）',
      subtitle: '有库存或未完成调拨时锁定经营主体变更',
      trailing: _canManageInventory
          ? FilledButton.icon(
              onPressed: () => _saveWarehouse(),
              icon: const Icon(Icons.add, size: 15),
              label: const Text('新增仓库'),
            )
          : null,
      child: _warehouses.isEmpty
          ? const V21EmptyBox(
              title: '暂无自定义仓库',
              subtitle: '点击右上角“新增仓库”配置门店仓库与经营主体',
            )
          : Column(
              children: [
                for (final w in _warehouses)
                  Container(
                    margin: const EdgeInsets.only(bottom: 10),
                    padding: const EdgeInsets.all(11),
                    decoration: BoxDecoration(
                      color: context.v21Subtle,
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(color: context.v21Border),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          mainAxisAlignment: MainAxisAlignment.spaceBetween,
                          children: [
                            Text(
                              w.name,
                              style: const TextStyle(
                                fontSize: 13.5,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                            V21Badge(
                              w.isEnabled ? '启用' : '停用',
                              tone: w.isEnabled ? V21Tone.ok : V21Tone.neutral,
                            ),
                          ],
                        ),
                        const SizedBox(height: 4),
                        Text(
                          '经营主体：${w.legalEntity.isEmpty ? '-' : w.legalEntity}'
                          '${w.address.isNotEmpty ? ' · ${w.address}' : ''}',
                          style: TextStyle(fontSize: 11.5, color: context.v21Ink2),
                        ),
                        if (_canManageInventory) ...[
                          const SizedBox(height: 6),
                          Align(
                            alignment: Alignment.centerRight,
                            child: TextButton(
                              onPressed: () => _saveWarehouse(existing: w),
                              child: const Text('编辑仓库'),
                            ),
                          ),
                        ],
                      ],
                    ),
                  ),
              ],
            ),
    );

    return _wrapPage(context, [
      _responsiveSplit(left: leftCard, right: rightCard, leftFlex: 16, rightFlex: 9),
    ]);
  }
}
