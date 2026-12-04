/// B 端收银统一实时通知领域模型
class UnifiedCashierNotification {
  UnifiedCashierNotification({
    required this.messageId,
    required this.seqId,
    required this.businessType,
    required this.eventType,
    required this.priority,
    required this.requireAck,
    required this.payload,
    this.displayStrategy = const {},
    this.timestamp,
    this.isRead = false,
  });

  final String messageId;
  final int seqId;
  final String businessType;
  final String eventType;
  final String priority;
  final bool requireAck;
  final Map<String, dynamic> payload;
  final Map<String, dynamic> displayStrategy;
  final DateTime? timestamp;
  bool isRead;

  static const Set<String> _silentSyncEventTypes = {
    'KDS_DELIVERY_AVAILABLE',
    'TABLE_ORDER_CHANGED',
    'DISH_CATALOG_CHANGED',
    'SHOP_BUSINESS_CHANGED',
    'TAKEOUT_DISPATCH_CHANGED',
    'ACTIVITY_POPUP_CHANGED',
    'ALERT_DISMISSED',
  };

  String get uiType =>
      (displayStrategy['ui_type'] ?? displayStrategy['uiType'] ?? '')
          .toString()
          .trim()
          .toUpperCase();

  /// 是否为仅供终端静默刷新缓存的信号帧（不应展示在人工通知中心或计入红点未读）。
  bool get isSilentSync =>
      uiType == 'SILENT_INVALIDATE' ||
      uiType == 'MODAL_POPUP_OR_INVALIDATE' ||
      _silentSyncEventTypes.contains(eventType);

  String get title {
    switch (eventType) {
      case 'ORDER_PREP_TIMEOUT':
        final table = payload['table_number']?.toString();
        final orderNo = payload['order_no']?.toString() ?? '';
        final location = (table != null && table.isNotEmpty)
            ? '桌号 $table'
            : (orderNo.isNotEmpty ? '订单 $orderNo' : '门店订单');
        return '$location 出餐超时告警';
      case 'NEW_ORDER_PAID':
        final table = payload['table_number']?.toString();
        final location =
            (table != null && table.isNotEmpty) ? '桌号 $table' : '新订单';
        return '$location 支付成功';
      case 'REFUND_REQUESTED':
        return '顾客申请退款待审核';
      case 'MEAL_PICKUP_READY':
        final pickup = payload['pickup_code']?.toString() ??
            payload['table_number']?.toString() ??
            '';
        return pickup.isNotEmpty ? '餐品已出餐 · $pickup' : '餐品已制作完成';
      case 'TAKEOUT_DISPATCH_ALERT':
        return '外卖配送异常告警';
      case 'SHOP_ANNOUNCEMENT_CHANGED':
        return '门店公告已更新';
      case 'ORDER_REFUND_PROCESSED':
        return '订单退款结果通知';
      default:
        return '门店实时提醒 ($eventType)';
    }
  }

  String get summary {
    final tts = displayStrategy['tts_text']?.toString().trim() ??
        displayStrategy['ttsText']?.toString().trim() ??
        '';
    switch (eventType) {
      case 'ORDER_PREP_TIMEOUT':
        final elapsed = payload['elapsed_minutes'] ?? 0;
        final threshold = payload['timeout_threshold_minutes'] ?? 15;
        return '已超出出餐时长 $elapsed 分钟（阈值 $threshold 分钟），请及时催促后厨或核查订单。';
      case 'NEW_ORDER_PAID':
        final amount = payload['paid_amount'] ?? 0.0;
        final diners = payload['dine_in_or_take_out'] ?? '堂食';
        final orderNo = payload['order_no']?.toString() ?? '';
        return '$diners 实付 ¥$amount${orderNo.isNotEmpty ? ' · 单号 $orderNo' : ''}';
      case 'REFUND_REQUESTED':
        final reason = payload['reason']?.toString().trim() ?? '顾客申请退款';
        final amount = payload['refund_amount'];
        return '$reason${amount != null ? '（退款金额 ¥$amount）' : ''}，请及时审核处理。';
      case 'MEAL_PICKUP_READY':
        if (tts.isNotEmpty) return tts;
        final orderNo = payload['order_no']?.toString() ?? '';
        return orderNo.isNotEmpty ? '订单 $orderNo 已出餐，请提醒顾客取餐。' : '后厨已完成出餐，请通知取餐。';
      case 'TAKEOUT_DISPATCH_ALERT':
        final msg = payload['message']?.toString().trim() ??
            payload['reason']?.toString().trim() ??
            '';
        return msg.isNotEmpty ? msg : (tts.isNotEmpty ? tts : '外卖运力或配送状态异常，请立即查看外卖订单。');
      default:
        if (tts.isNotEmpty) return tts;
        return payload['message']?.toString() ??
            payload['content']?.toString() ??
            '请注意查看最新业务状态。';
    }
  }

  String get ttsText =>
      displayStrategy['tts_text']?.toString() ??
      displayStrategy['ttsText']?.toString() ??
      summary;

  String get formattedTime {
    final dt = timestamp;
    if (dt == null) return '';
    final now = DateTime.now();
    final hh = dt.hour.toString().padLeft(2, '0');
    final mm = dt.minute.toString().padLeft(2, '0');
    if (dt.year == now.year && dt.month == now.month && dt.day == now.day) {
      return '今天 $hh:$mm';
    }
    final mo = dt.month.toString().padLeft(2, '0');
    final dd = dt.day.toString().padLeft(2, '0');
    return '$mo-$dd $hh:$mm';
  }

  factory UnifiedCashierNotification.fromJson(Map<String, dynamic> json) {
    final payloadRaw = json['payload'];
    final displayRaw = json['display_strategy'] ?? json['displayStrategy'];
    DateTime? parsedTs;
    final rawTs = json['timestamp'] ?? json['created_at'] ?? json['createdAt'];
    if (rawTs is num && rawTs > 0) {
      parsedTs = DateTime.fromMillisecondsSinceEpoch(rawTs.toInt());
    } else if (rawTs is String && rawTs.trim().isNotEmpty) {
      final asInt = int.tryParse(rawTs.trim());
      if (asInt != null && asInt > 0) {
        parsedTs = DateTime.fromMillisecondsSinceEpoch(asInt);
      } else {
        parsedTs = DateTime.tryParse(rawTs.trim());
      }
    }

    return UnifiedCashierNotification(
      messageId: json['message_id']?.toString() ?? json['messageId']?.toString() ?? '',
      seqId: (json['seq_id'] as num?)?.toInt() ?? (json['seqId'] as num?)?.toInt() ?? 0,
      businessType: json['business_type']?.toString() ?? json['businessType']?.toString() ?? 'SYSTEM',
      eventType: json['event_type']?.toString() ?? json['eventType']?.toString() ?? 'UNKNOWN',
      priority: json['priority']?.toString() ?? 'P2',
      requireAck: json['require_ack'] == true || json['requireAck'] == true,
      payload: payloadRaw is Map ? payloadRaw.cast<String, dynamic>() : {},
      displayStrategy: displayRaw is Map ? displayRaw.cast<String, dynamic>() : {},
      timestamp: parsedTs,
      isRead: json['read_status'] == 1 || json['readStatus'] == 1,
    );
  }
}
