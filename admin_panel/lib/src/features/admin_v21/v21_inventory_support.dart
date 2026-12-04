import 'dart:math';

import 'admin_v21_theme.dart';

/// 原材料台账领域模型（对应 /admin/material/list）。
class V21MaterialItem {
  const V21MaterialItem({
    required this.id,
    required this.name,
    required this.unit,
    required this.stock,
    required this.alertThreshold,
    required this.unitCost,
    required this.raw,
  });

  final int id;
  final String name;
  final String unit;
  final double stock;
  final double alertThreshold;
  final double unitCost;
  final Map<String, dynamic> raw;

  bool get isLowStock => alertThreshold > 0 && stock <= alertThreshold;
  double get valuation => stock * unitCost;

  factory V21MaterialItem.fromJson(Map<String, dynamic> json) {
    return V21MaterialItem(
      id: v21Int(json['id']),
      name: v21Str(json['name'], '-'),
      unit: v21Str(json['unit'], '份'),
      stock: v21Double(json['currentStock'] ?? json['current_stock'] ?? json['stock']),
      alertThreshold: v21Double(
        json['alert_threshold'] ??
            json['alertThreshold'] ??
            json['safeStock'] ??
            json['safe_stock'],
      ),
      unitCost: v21Double(
        json['unit_cost'] ?? json['unitCost'] ?? json['unitPrice'],
      ),
      raw: json,
    );
  }
}

/// 合并出入库流水模型（对应 /admin/material/ledger）。
class V21LedgerEntry {
  const V21LedgerEntry({
    required this.id,
    required this.type,
    required this.materialId,
    required this.materialName,
    required this.unit,
    required this.quantity,
    required this.price,
    required this.reason,
    required this.remark,
    required this.createdAt,
  });

  final int id;
  final String type; // IN | OUT
  final int materialId;
  final String materialName;
  final String unit;
  final double quantity;
  final double? price;
  final String reason;
  final String remark;
  final String createdAt;

  bool get isInbound => type.toUpperCase() == 'IN';

  factory V21LedgerEntry.fromJson(Map<String, dynamic> json) {
    final rawPrice = json['price'];
    return V21LedgerEntry(
      id: v21Int(json['id']),
      type: v21Str(json['type'], 'IN').toUpperCase(),
      materialId: v21Int(json['materialId'] ?? json['material_id']),
      materialName: v21Str(json['materialName'] ?? json['material_name'], '-'),
      unit: v21Str(json['unit'], ''),
      quantity: v21Double(json['quantity']),
      price: rawPrice == null ? null : v21Double(rawPrice),
      reason: v21Str(json['reason'], ''),
      remark: v21Str(json['remark'], ''),
      createdAt: _formatTimestamp(json['createdAt'] ?? json['created_at']),
    );
  }
}

class V21SupplierItem {
  const V21SupplierItem({
    required this.id,
    required this.name,
    required this.contactName,
    required this.contactPhone,
    required this.supplyScope,
    required this.settlementInfo,
    required this.status,
  });

  final int id;
  final String name;
  final String contactName;
  final String contactPhone;
  final String supplyScope;
  final String? settlementInfo;
  final String status;

  bool get isEnabled => status == 'ENABLED';

  factory V21SupplierItem.fromJson(Map<String, dynamic> json) {
    final rawSettlement = json['settlementInfo'] ?? json['settlement_info'];
    return V21SupplierItem(
      id: v21Int(json['id']),
      name: v21Str(json['name'], '-'),
      contactName: v21Str(json['contactName'] ?? json['contact_name'], ''),
      contactPhone: v21Str(json['contactPhone'] ?? json['contact_phone'], ''),
      supplyScope: v21Str(json['supplyScope'] ?? json['supply_scope'], ''),
      settlementInfo: rawSettlement == null ? null : v21Str(rawSettlement),
      status: v21Str(json['status'], 'ENABLED'),
    );
  }
}

class V21WarehouseItem {
  const V21WarehouseItem({
    required this.id,
    required this.name,
    required this.legalEntity,
    required this.address,
    required this.status,
  });

  final int id;
  final String name;
  final String legalEntity;
  final String address;
  final String status;

  bool get isEnabled => status == 'ENABLED';

  factory V21WarehouseItem.fromJson(Map<String, dynamic> json) {
    return V21WarehouseItem(
      id: v21Int(json['id']),
      name: v21Str(json['name'], '仓库 #${json['id']}'),
      legalEntity: v21Str(json['legalEntity'] ?? json['legal_entity'], ''),
      address: v21Str(json['address'], ''),
      status: v21Str(json['status'], 'ENABLED'),
    );
  }
}

class V21BomLine {
  const V21BomLine({
    required this.materialId,
    required this.qty,
    required this.unit,
    required this.alternates,
  });

  final int materialId;
  final double qty;
  final String unit;
  final List<int> alternates;

  factory V21BomLine.fromJson(Map<String, dynamic> json) {
    final rawAlt = json['alternates'];
    final alts = <int>[];
    if (rawAlt is List) {
      for (final e in rawAlt) {
        final id = v21Int(e);
        if (id > 0) alts.add(id);
      }
    }
    return V21BomLine(
      materialId: v21Int(json['materialId'] ?? json['material_id']),
      qty: v21Double(json['qty'] ?? json['quantity']),
      unit: v21Str(json['unit'], ''),
      alternates: alts,
    );
  }

  Map<String, dynamic> toJson() => {
        'materialId': materialId,
        'qty': qty,
        if (unit.isNotEmpty) 'unit': unit,
        if (alternates.isNotEmpty) 'alternates': alternates,
      };
}

class V21BomVersion {
  const V21BomVersion({
    required this.id,
    required this.dishId,
    required this.versionNo,
    required this.status,
    required this.effectiveFrom,
    required this.items,
  });

  final int id;
  final int dishId;
  final int versionNo;
  final String status; // ACTIVE | HISTORY
  final String effectiveFrom;
  final List<V21BomLine> items;

  bool get isActive => status == 'ACTIVE';

  factory V21BomVersion.fromJson(Map<String, dynamic> json) {
    final rawItems = json['items'];
    final lines = <V21BomLine>[];
    if (rawItems is List) {
      for (final item in rawItems) {
        if (item is Map) {
          lines.add(V21BomLine.fromJson(v21Map(item)));
        }
      }
    }
    return V21BomVersion(
      id: v21Int(json['id']),
      dishId: v21Int(json['dishId'] ?? json['dish_id']),
      versionNo: v21Int(json['versionNo'] ?? json['version_no'], 1),
      status: v21Str(json['status'], 'HISTORY'),
      effectiveFrom: _formatTimestamp(json['effectiveFrom'] ?? json['effective_from']),
      items: lines,
    );
  }
}

class V21PurchaseLine {
  const V21PurchaseLine({
    required this.materialId,
    required this.qty,
    required this.unit,
    required this.price,
    required this.remark,
  });

  final int materialId;
  final double qty;
  final String unit;
  final double? price;
  final String remark;

  double get lineAmount => qty * (price ?? 0);

  factory V21PurchaseLine.fromJson(Map<String, dynamic> json) {
    return V21PurchaseLine(
      materialId: v21Int(json['materialId'] ?? json['material_id']),
      qty: v21Double(json['qty'] ?? json['quantity']),
      unit: v21Str(json['unit'], ''),
      price: json['price'] == null ? null : v21Double(json['price']),
      remark: v21Str(json['remark'], ''),
    );
  }
}

class V21PurchaseOrder {
  const V21PurchaseOrder({
    required this.id,
    required this.supplierId,
    required this.warehouseId,
    required this.status,
    required this.totalAmount,
    required this.items,
    required this.audit,
    required this.createdAt,
    required this.updatedAt,
  });

  final int id;
  final int supplierId;
  final int warehouseId;
  final String status;
  final double totalAmount;
  final List<V21PurchaseLine> items;
  final List<Map<String, dynamic>> audit;
  final String createdAt;
  final String updatedAt;

  factory V21PurchaseOrder.fromJson(Map<String, dynamic> json) {
    final rawItems = json['items'];
    final lines = <V21PurchaseLine>[];
    if (rawItems is List) {
      for (final item in rawItems) {
        if (item is Map) lines.add(V21PurchaseLine.fromJson(v21Map(item)));
      }
    }
    final rawAudit = json['audit'];
    final auditList = <Map<String, dynamic>>[];
    if (rawAudit is List) {
      for (final a in rawAudit) {
        if (a is Map) auditList.add(v21Map(a));
      }
    }
    final serverTotal = json['totalAmount'] != null
        ? v21Double(json['totalAmount'])
        : lines.fold<double>(0, (s, l) => s + l.lineAmount);
    return V21PurchaseOrder(
      id: v21Int(json['id']),
      supplierId: v21Int(json['supplierId'] ?? json['supplier_id']),
      warehouseId: v21Int(json['warehouseId'] ?? json['warehouse_id']),
      status: v21Str(json['status'], 'PENDING_REVIEW'),
      totalAmount: serverTotal,
      items: lines,
      audit: auditList,
      createdAt: _formatTimestamp(json['createdAt'] ?? json['created_at']),
      updatedAt: _formatTimestamp(json['updatedAt'] ?? json['updated_at']),
    );
  }
}

class V21TransferOrder {
  const V21TransferOrder({
    required this.id,
    required this.fromWarehouseId,
    required this.toWarehouseId,
    required this.status,
    required this.items,
    required this.createdAt,
    required this.updatedAt,
  });

  final int id;
  final int fromWarehouseId;
  final int toWarehouseId;
  final String status;
  final List<Map<String, dynamic>> items;
  final String createdAt;
  final String updatedAt;

  factory V21TransferOrder.fromJson(Map<String, dynamic> json) {
    final rawItems = json['items'];
    final lines = <Map<String, dynamic>>[];
    if (rawItems is List) {
      for (final e in rawItems) {
        if (e is Map) lines.add(v21Map(e));
      }
    }
    return V21TransferOrder(
      id: v21Int(json['id']),
      fromWarehouseId: v21Int(json['fromWarehouseId'] ?? json['from_warehouse_id']),
      toWarehouseId: v21Int(json['toWarehouseId'] ?? json['to_warehouse_id']),
      status: v21Str(json['status'], 'IN_TRANSIT'),
      items: lines,
      createdAt: _formatTimestamp(json['createdAt'] ?? json['created_at']),
      updatedAt: _formatTimestamp(json['updatedAt'] ?? json['updated_at']),
    );
  }
}

class V21BatchItem {
  const V21BatchItem({
    required this.id,
    required this.materialId,
    required this.warehouseId,
    required this.batchNo,
    required this.qty,
    required this.expiryDate,
  });

  final int id;
  final int materialId;
  final int warehouseId;
  final String batchNo;
  final double qty;
  final String? expiryDate;

  factory V21BatchItem.fromJson(Map<String, dynamic> json) {
    final exp = v21Str(json['expiryDate'] ?? json['expiry_date']);
    return V21BatchItem(
      id: v21Int(json['id']),
      materialId: v21Int(json['materialId'] ?? json['material_id']),
      warehouseId: v21Int(json['warehouseId'] ?? json['warehouse_id']),
      batchNo: v21Str(json['batchNo'] ?? json['batch_no'], '#${json['id']}'),
      qty: v21Double(json['qty'] ?? json['remainingQty'] ?? json['quantity']),
      expiryDate: exp.isEmpty ? null : exp,
    );
  }
}

class V21DishRef {
  const V21DishRef({
    required this.id,
    required this.name,
    required this.price,
  });

  final int id;
  final String name;
  final double price;

  factory V21DishRef.fromJson(Map<String, dynamic> json) {
    return V21DishRef(
      id: v21Int(json['id']),
      name: v21Str(json['name'] ?? json['dishName'], '菜品 #${json['id']}'),
      price: v21Double(
        json['unitprice'] ??
            json['unitPrice'] ??
            json['unit_price'] ??
            json['price'],
      ),
    );
  }
}

/// 批次效期分类。
enum V21ExpiryStatus { none, normal, expiringSoon, expired }

/// 纯函数：计算原材料总库存估值。
double calculateTotalValuation(List<V21MaterialItem> materials) {
  return materials.fold<double>(0, (sum, m) => sum + m.valuation);
}

/// 纯函数：按原料实时移动均价核算 BOM 理论原料成本。
double calculateBomCost(V21BomVersion bom, Map<int, V21MaterialItem> materialsById) {
  double total = 0;
  for (final line in bom.items) {
    final mat = materialsById[line.materialId];
    if (mat != null) {
      total += line.qty * mat.unitCost;
    }
  }
  return total;
}

/// 纯函数：核算单菜理论毛利率（%），售价 <= 0 返回 null。
double? calculateGrossMarginPct(double dishPrice, double bomCost) {
  if (dishPrice <= 0) return null;
  return ((dishPrice - bomCost) / dishPrice) * 100.0;
}

/// 纯函数：判断批次到期状态（默认 7 天内为临期）。
(V21ExpiryStatus, int?) classifyBatchExpiry(
  String? expiryDate, {
  DateTime? now,
  int soonDays = 7,
}) {
  if (expiryDate == null || expiryDate.trim().isEmpty) {
    return (V21ExpiryStatus.none, null);
  }
  final parsed = DateTime.tryParse(expiryDate.trim());
  if (parsed == null) return (V21ExpiryStatus.none, null);
  final ref = now ?? DateTime.now();
  final today = DateTime(ref.year, ref.month, ref.day);
  final target = DateTime(parsed.year, parsed.month, parsed.day);
  final days = target.difference(today).inDays;
  if (days < 0) return (V21ExpiryStatus.expired, days);
  if (days <= soonDays) return (V21ExpiryStatus.expiringSoon, days);
  return (V21ExpiryStatus.normal, days);
}

/// 纯函数：按批次列表和后端返回的 FEFO 顺序生成 batchId -> rank (1-based)。
Map<int, int> buildFefoRankMap(
  List<V21BatchItem> batches,
  Map<int, List<int>> serverFefoOrder,
) {
  final ranks = <int, int>{};
  for (final entry in serverFefoOrder.entries) {
    for (var i = 0; i < entry.value.length; i++) {
      ranks[entry.value[i]] = i + 1;
    }
  }
  if (ranks.isNotEmpty) return ranks;

  // Fallback: group by (warehouseId, materialId) sorted by expiryDate asc, id asc
  final grouped = <String, List<V21BatchItem>>{};
  for (final b in batches) {
    if (b.qty <= 0) continue;
    grouped.putIfAbsent('${b.warehouseId}_${b.materialId}', () => []).add(b);
  }
  for (final list in grouped.values) {
    list.sort((a, b) {
      if (a.expiryDate == null && b.expiryDate == null) return a.id.compareTo(b.id);
      if (a.expiryDate == null) return 1;
      if (b.expiryDate == null) return -1;
      final cmp = a.expiryDate!.compareTo(b.expiryDate!);
      return cmp != 0 ? cmp : a.id.compareTo(b.id);
    });
    for (var i = 0; i < list.length; i++) {
      ranks[list[i].id] = i + 1;
    }
  }
  return ranks;
}

/// 生成符合后端正则 `[A-Za-z0-9._:-]{1,100}` 的采购单幂等键。
String generatePurchaseCommandKey() {
  final ts = DateTime.now().millisecondsSinceEpoch;
  final rand = Random().nextInt(900000) + 100000;
  return 'po-$ts-$rand';
}

String _formatTimestamp(Object? raw) {
  if (raw == null) return '';
  if (raw is int) {
    final dt = DateTime.fromMillisecondsSinceEpoch(raw);
    return '${dt.year}-${dt.month.toString().padLeft(2, '0')}-${dt.day.toString().padLeft(2, '0')} '
        '${dt.hour.toString().padLeft(2, '0')}:${dt.minute.toString().padLeft(2, '0')}';
  }
  final s = raw.toString().trim();
  if (s.length >= 16 && s.contains('T')) {
    return s.substring(0, 16).replaceFirst('T', ' ');
  }
  return s;
}
