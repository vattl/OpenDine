import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:math';

import 'package:flutter/foundation.dart';
import 'package:path/path.dart' as p;

import '../../../core/admin_api_client.dart';
import '../../../core/api_contract.dart';

/// KDS-CA-2.0 收银端离线容灾订单管理器：
/// 1. 云端不可达时暂存离线建单至本地 JSON 文件（带全局唯一 client_order_uuid / client_line_uuid）；
/// 2. 生成显式 degraded_mode=true 的 KDS V2 容灾明细供局域网 17026 广播与 bootstrap 叠加；
/// 3. 云端恢复后自动调用 POST /cashier/offline/sync-orders 幂等补录并记录正式 ID 映射。
class CashierOfflineFailoverManager {
  CashierOfflineFailoverManager._();

  static final CashierOfflineFailoverManager instance =
      CashierOfflineFailoverManager._();

  final List<Map<String, dynamic>> _orders = [];
  final ValueNotifier<int> pendingCount = ValueNotifier<int>(0);
  bool _loaded = false;
  bool _syncing = false;
  Timer? _syncTimer;

  /// 当新离线单落盘时触发（由 CashierKdsLanServer 订阅并广播至局域网 KDS）。
  void Function(int shopId, Map<String, dynamic> offlineOrder)?
      onOfflineOrderEnqueued;

  /// 当离线单成功补录至云端时触发（通知局域网 KDS 重放离线划菜并刷新 bootstrap）。
  void Function(int shopId, Map<String, dynamic> syncSummary)?
      onOfflineOrdersSynced;

  File _storeFile() {
    final localAppData = Platform.environment['LOCALAPPDATA'] ??
        Directory.systemTemp.path;
    final dir = Directory(p.join(localAppData, 'LaofeiCashier'));
    if (!dir.existsSync()) {
      dir.createSync(recursive: true);
    }
    return File(p.join(dir.path, 'offline_failover_orders.json'));
  }

  void ensureLoaded() {
    if (_loaded) return;
    _loaded = true;
    if (kIsWeb) return;
    try {
      final f = _storeFile();
      if (f.existsSync()) {
        final raw = jsonDecode(f.readAsStringSync());
        if (raw is List) {
          _orders
            ..clear()
            ..addAll(raw.whereType<Map>().map(
                  (e) => Map<String, dynamic>.from(e),
                ));
        }
      }
    } catch (_) {}
    _refreshPendingCount();
  }

  void _persist() {
    if (kIsWeb) return;
    try {
      final f = _storeFile();
      final tmp = File('${f.path}.tmp');
      tmp.writeAsStringSync(jsonEncode(_orders));
      tmp.renameSync(f.path);
    } catch (_) {}
    _refreshPendingCount();
  }

  void _refreshPendingCount() {
    pendingCount.value =
        _orders.where((o) => o['sync_status'] == 'PENDING').length;
  }

  File _cacheFile(String name) {
    final localAppData = Platform.environment['LOCALAPPDATA'] ??
        Directory.systemTemp.path;
    final dir = Directory(p.join(localAppData, 'LaofeiCashier'));
    if (!dir.existsSync()) {
      dir.createSync(recursive: true);
    }
    return File(p.join(dir.path, name));
  }

  void saveMenuSnapshot(int shopId, Map<String, dynamic> snapshot) {
    if (kIsWeb || shopId <= 0) return;
    try {
      final f = _cacheFile('pos_menu_cache_shop_$shopId.json');
      final tmp = File('${f.path}.tmp');
      tmp.writeAsStringSync(jsonEncode(snapshot));
      tmp.renameSync(f.path);
    } catch (_) {}
  }

  Map<String, dynamic>? loadMenuSnapshot(int shopId) {
    if (kIsWeb || shopId <= 0) return null;
    try {
      final f = _cacheFile('pos_menu_cache_shop_$shopId.json');
      if (!f.existsSync()) return null;
      final decoded = jsonDecode(f.readAsStringSync());
      return decoded is Map ? Map<String, dynamic>.from(decoded) : null;
    } catch (_) {
      return null;
    }
  }

  void saveTableSnapshot(int shopId, List<Map<String, Object?>> rows) {
    if (kIsWeb || shopId <= 0) return;
    try {
      final f = _cacheFile('pos_tables_cache_shop_$shopId.json');
      final tmp = File('${f.path}.tmp');
      tmp.writeAsStringSync(jsonEncode(rows));
      tmp.renameSync(f.path);
    } catch (_) {}
  }

  List<Map<String, Object?>>? loadTableSnapshot(int shopId) {
    if (kIsWeb || shopId <= 0) return null;
    try {
      final f = _cacheFile('pos_tables_cache_shop_$shopId.json');
      if (!f.existsSync()) return null;
      final decoded = jsonDecode(f.readAsStringSync());
      if (decoded is! List) return null;
      return decoded
          .whereType<Map>()
          .map((e) => Map<String, Object?>.from(e))
          .toList(growable: false);
    } catch (_) {
      return null;
    }
  }

  /// 判断错误是否属于云端不可达（网络断开 / 超时 / 502-504）。
  static bool isCloudUnreachableError(Object error) {
    final msg = error.toString().toLowerCase();
    return error is SocketException ||
        error is TimeoutException ||
        msg.contains('socketexception') ||
        msg.contains('failed host lookup') ||
        msg.contains('connection refused') ||
        msg.contains('timed out') ||
        msg.contains('network is unreachable') ||
        msg.contains('http 502') ||
        msg.contains('http 503') ||
        msg.contains('http 504');
  }

  /// 创建本地离线容灾单并通知局域网 KDS。
  Map<String, dynamic> enqueueOfflineOrder({
    required int shopId,
    required String tableNumber,
    required String diningType,
    required int diners,
    required String remark,
    required List<Map<String, dynamic>> goodsList,
  }) {
    ensureLoaded();
    final now = DateTime.now();
    final nowMs = now.millisecondsSinceEpoch;
    final rand = Random().nextInt(90000) + 10000;
    final seqSuffix = Random().nextInt(1000).toString().padLeft(3, '0');
    final ts =
        '${now.year.toString().padLeft(4, '0')}'
        '${now.month.toString().padLeft(2, '0')}'
        '${now.day.toString().padLeft(2, '0')}'
        '${now.hour.toString().padLeft(2, '0')}'
        '${now.minute.toString().padLeft(2, '0')}'
        '${now.second.toString().padLeft(2, '0')}';
    final localOrderId = 900000000 + (nowMs % 90000000);
    final clientOrderUuid = 'off-ord-$nowMs-$rand';
    // 与云端 OrderNumberGenerator ("ORD" + yyyyMMddHHmmss + 3位序号，共20位) 等长同算法，前缀 OFF 标识离线单
    final orderNo = 'OFF$ts$seqSuffix';

    final normalizedLines = <Map<String, dynamic>>[];
    for (var i = 0; i < goodsList.length; i++) {
      final g = goodsList[i];
      final localDetailId = 910000000 + ((nowMs + i) % 80000000);
      final clientLineUuid = 'off-line-$nowMs-$rand-$i';
      final qty = int.tryParse('${g['quantity'] ?? 1}') ?? 1;
      normalizedLines.add({
        'client_line_uuid': clientLineUuid,
        'local_detail_id': localDetailId,
        'dish_id': g['dish_id'] ?? g['mId'] ?? 1,
        'name': '${g['name'] ?? '离线菜品'}',
        'quantity': qty > 0 ? qty : 1,
        'unit': '${g['unit'] ?? '份'}',
        'total_price': g['total_price'] ?? 0.0,
        'specification': '${g['selectedSpicy'] ?? ''}',
        'remark': '${g['remark'] ?? ''}',
        'serving_duration_minutes': g['serving_duration_minutes'] ?? 15,
      });
    }

    final record = <String, dynamic>{
      'shop_id': shopId,
      'client_order_uuid': clientOrderUuid,
      'local_order_id': localOrderId,
      'order_no': orderNo,
      'table_number': tableNumber,
      'dine_in_or_take_out': diningType,
      'number_of_diners': diners,
      'remark': remark,
      'created_at_ms': nowMs,
      'sync_status': 'PENDING',
      'lines': normalizedLines,
    };

    _orders.add(record);
    _persist();
    onOfflineOrderEnqueued?.call(shopId, record);
    return record;
  }

  /// 返回指定门店所有待同步的离线容灾原始订单。
  List<Map<String, dynamic>> pendingOfflineOrdersForShop(int shopId) {
    ensureLoaded();
    return _orders
        .where((o) => o['shop_id'] == shopId && o['sync_status'] == 'PENDING')
        .map((o) => Map<String, dynamic>.from(o))
        .toList(growable: false);
  }

  /// 返回指定门店、指定桌号的待同步离线容灾订单。
  List<Map<String, dynamic>> pendingOfflineOrdersForTable(
    int shopId,
    String tableNumber,
  ) {
    final normalized = tableNumber.trim();
    if (normalized.isEmpty) return const [];
    return pendingOfflineOrdersForShop(shopId)
        .where((o) => '${o['table_number'] ?? ''}'.trim() == normalized)
        .toList(growable: false);
  }

  /// 返回指定门店待同步的离线单（格式化为 KDS V2 容灾明细行，degraded_mode=true）。
  List<Map<String, dynamic>> degradedKdsLinesForShop(int shopId) {
    ensureLoaded();
    final out = <Map<String, dynamic>>[];
    for (final o in _orders) {
      if (o['shop_id'] != shopId || o['sync_status'] != 'PENDING') continue;
      out.addAll(toKdsV2Lines(o));
    }
    return out;
  }

  /// 将单笔离线容灾单转换为符合 KDS V2 规范的明细列表（带 degraded_mode 与 client_line_uuid）。
  static List<Map<String, dynamic>> toKdsV2Lines(Map<String, dynamic> order) {
    final lines = order['lines'] as List? ?? const [];
    final bucket = order['dine_in_or_take_out'] == '打包'
        ? 'pack'
        : (order['dine_in_or_take_out'] == '外卖' ? 'takeout' : 'dine_in');
    final result = <Map<String, dynamic>>[];
    for (final raw in lines) {
      if (raw is! Map) continue;
      final qty = (raw['quantity'] is num)
          ? (raw['quantity'] as num).toInt()
          : (int.tryParse('${raw['quantity']}') ?? 1);
      final safeQty = qty > 0 ? qty : 1;
      result.add({
        'detail_id': raw['local_detail_id'],
        'order_id': order['local_order_id'],
        'dish_id': (raw['dish_id'] is num && (raw['dish_id'] as num) > 0)
            ? (raw['dish_id'] as num).toInt()
            : 1,
        'dish_name': '${raw['name'] ?? raw['dish_name'] ?? '离线菜品'}',
        'workflow_queue': 'pending_cook',
        'line_quantity': safeQty,
        'refunded_quantity': 0,
        'prep_remaining': 0,
        'cook_remaining': safeQty,
        'ready_remaining': safeQty,
        'local_revision': 1,
        'order_revision': 1,
        'fulfillment_bucket': bucket,
        'table_number': '${order['table_number'] ?? ''}',
        'order_no': '${order['order_no'] ?? ''}',
        'specification': '${raw['specification'] ?? ''}',
        'unit': '${raw['unit'] ?? '份'}',
        'remark': '${raw['remark'] ?? ''}',
        'created_at_ms': order['created_at_ms'],
        'held': false,
        'rushed': false,
        'lacked': false,
        'removed': false,
        'serving_duration_minutes': raw['serving_duration_minutes'] ?? 15,
        'degraded_mode': true,
        'client_order_uuid': order['client_order_uuid'],
        'client_line_uuid': raw['client_line_uuid'],
      });
    }
    return result;
  }

  /// 启动周期自动恢复同步（每 15 秒检查一次待补录离线单）。
  void startAutoRecovery({
    required AdminApiClient Function() getClient,
    required int? Function() getShopId,
  }) {
    ensureLoaded();
    _syncTimer?.cancel();
    _syncTimer = Timer.periodic(const Duration(seconds: 15), (_) {
      final sid = getShopId();
      if (sid != null && sid > 0 && pendingCount.value > 0) {
        unawaited(syncPendingToCloud(getClient(), sid));
      }
    });
  }

  /// 将门店全部 PENDING 离线单批量幂等补录至云端。
  Future<int> syncPendingToCloud(AdminApiClient client, int shopId) async {
    ensureLoaded();
    if (_syncing) return 0;
    final pending = _orders
        .where((o) => o['shop_id'] == shopId && o['sync_status'] == 'PENDING')
        .toList();
    if (pending.isEmpty) return 0;

    _syncing = true;
    try {
      final raw = await client.post(
        cashierOfflineSyncOrdersEndpoint,
        body: {'orders': pending},
      );
      final map = raw is Map ? Map<String, dynamic>.from(raw) : <String, dynamic>{};
      final data = map['data'] is Map
          ? Map<String, dynamic>.from(map['data'] as Map)
          : map;
      final results = data['results'] is List ? data['results'] as List : const [];
      var syncedCount = 0;
      for (final item in results) {
        if (item is! Map) continue;
        final uuid = '${item['client_order_uuid'] ?? ''}';
        final idx = _orders.indexWhere(
          (o) => o['shop_id'] == shopId && o['client_order_uuid'] == uuid,
        );
        if (idx >= 0) {
          _orders[idx]['sync_status'] = 'SYNCED';
          _orders[idx]['cloud_order_id'] = item['cloud_order_id'];
          _orders[idx]['cloud_order_no'] = item['order_no'];
          _orders[idx]['line_mappings'] = item['line_mappings'];
          syncedCount++;
        }
      }
      if (syncedCount > 0) {
        _persist();
        onOfflineOrdersSynced?.call(shopId, data);
      }
      return syncedCount;
    } catch (_) {
      return 0;
    } finally {
      _syncing = false;
    }
  }
}
