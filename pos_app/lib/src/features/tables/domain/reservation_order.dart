class ReservationOrderItem {
  const ReservationOrderItem({
    required this.name,
    required this.quantity,
    required this.totalPrice,
  });

  final String name;
  final int quantity;
  final double totalPrice;

  factory ReservationOrderItem.fromJson(Map<String, dynamic> json) {
    final rawQty = json['quantity'];
    int parsedQty = 1;
    if (rawQty is num) {
      parsedQty = rawQty.toInt();
    } else if (rawQty != null) {
      final m = RegExp(r'\d+').firstMatch(rawQty.toString());
      if (m != null) parsedQty = int.tryParse(m.group(0)!) ?? 1;
    }
    return ReservationOrderItem(
      name: (json['name'] ?? json['goods_name'] ?? '').toString().trim(),
      quantity: parsedQty > 0 ? parsedQty : 1,
      totalPrice: _toDouble(json['total_price'] ?? json['totalPrice'] ?? 0),
    );
  }
}

class ReservationOrder {
  const ReservationOrder({
    required this.id,
    required this.orderNo,
    required this.reservationTime,
    required this.contactName,
    required this.contactPhone,
    required this.diners,
    required this.tableNumber,
    required this.paidAmount,
    required this.paymentMethod,
    required this.orderReceiving,
    required this.stockLocked,
    required this.remark,
    required this.items,
  });

  final int id;
  final String orderNo;
  final DateTime? reservationTime;
  final String contactName;
  final String contactPhone;
  final int diners;
  final String tableNumber;
  final double paidAmount;
  final String paymentMethod;
  final String orderReceiving;
  final bool stockLocked;
  final String remark;
  final List<ReservationOrderItem> items;

  bool get isAccepted =>
      orderReceiving == '已接单' || orderReceiving == 'rec_order';

  bool get isPending => !isAccepted;

  bool get isUpcoming {
    final dt = reservationTime;
    if (dt == null || !isPending) return false;
    final diff = dt.difference(DateTime.now());
    return diff.inMinutes <= 180 && diff.inMinutes >= -60;
  }

  String get formattedTimeLabel {
    final dt = reservationTime;
    if (dt == null) return '未指定时间';
    final now = DateTime.now();
    final today = DateTime(now.year, now.month, now.day);
    final target = DateTime(dt.year, dt.month, dt.day);
    final dayDiff = target.difference(today).inDays;
    final hh = dt.hour.toString().padLeft(2, '0');
    final mm = dt.minute.toString().padLeft(2, '0');
    if (dayDiff == 0) return '今天 $hh:$mm';
    if (dayDiff == 1) return '明天 $hh:$mm';
    if (dayDiff == 2) return '后天 $hh:$mm';
    final mStr = dt.month.toString().padLeft(2, '0');
    final dStr = dt.day.toString().padLeft(2, '0');
    return '$mStr-$dStr $hh:$mm';
  }

  factory ReservationOrder.fromJson(Map<String, dynamic> json) {
    final rawItems = json['goods_list'] ?? json['goodsList'];
    final items = rawItems is List
        ? rawItems
            .whereType<Map>()
            .map((e) => ReservationOrderItem.fromJson(Map<String, dynamic>.from(e)))
            .toList(growable: false)
        : const <ReservationOrderItem>[];

    final sett = _toDouble(json['sett_amount'] ?? json['settAmount'] ?? 0);
    final fee = _toDouble(json['service_fee'] ?? json['serviceFee'] ?? 0);
    final disc = _toDouble(json['discount_amount'] ?? json['discountAmount'] ?? 0);
    final computedPaid = (sett + fee - disc).clamp(0.0, double.infinity);

    final rawDiners = json['number_of_diners'] ?? json['numberOfDiners'];
    int parsedDiners = 0;
    if (rawDiners is num) {
      parsedDiners = rawDiners.toInt();
    } else if (rawDiners != null) {
      final m = RegExp(r'\d+').firstMatch(rawDiners.toString());
      if (m != null) parsedDiners = int.tryParse(m.group(0)!) ?? 0;
    }

    final rawLock = json['reservation_stock_locked'] ?? json['reservationStockLocked'];
    final locked = rawLock == 1 || rawLock == true || rawLock == '1';

    return ReservationOrder(
      id: _toInt(json['id']),
      orderNo: (json['order_no'] ?? json['orderNo'] ?? '').toString().trim(),
      reservationTime: _parseDateTime(
        json['reservation_time'] ?? json['reservationTime'],
      ),
      contactName: (json['reservation_contact_name'] ??
              json['reservationContactName'] ??
              '')
          .toString()
          .trim(),
      contactPhone: (json['reservation_contact_phone'] ??
              json['reservationContactPhone'] ??
              '')
          .toString()
          .trim(),
      diners: parsedDiners,
      tableNumber:
          (json['table_number'] ?? json['tableNumber'] ?? '').toString().trim(),
      paidAmount: computedPaid,
      paymentMethod:
          (json['payment_method'] ?? json['paymentMethod'] ?? '在线支付')
              .toString()
              .trim(),
      orderReceiving:
          (json['order_receiving'] ?? json['orderReceiving'] ?? '待接单')
              .toString()
              .trim(),
      stockLocked: locked,
      remark: (json['remark'] ?? '').toString().trim(),
      items: items,
    );
  }
}

class ReservationOverview {
  const ReservationOverview({
    required this.orders,
    required this.pendingCount,
    required this.acceptedCount,
  });

  final List<ReservationOrder> orders;
  final int pendingCount;
  final int acceptedCount;
}

int _toInt(Object? raw) {
  if (raw is int) return raw;
  if (raw is num) return raw.toInt();
  return int.tryParse(raw?.toString() ?? '') ?? 0;
}

double _toDouble(Object? raw) {
  if (raw is double) return raw;
  if (raw is num) return raw.toDouble();
  return double.tryParse(raw?.toString() ?? '') ?? 0.0;
}

DateTime? _parseDateTime(Object? raw) {
  if (raw == null) return null;
  if (raw is int) return DateTime.fromMillisecondsSinceEpoch(raw);
  final s = raw.toString().trim();
  if (s.isEmpty) return null;
  return DateTime.tryParse(s.replaceFirst(' ', 'T'));
}
