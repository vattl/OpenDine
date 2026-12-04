/// 小程序未付款订单收银端催付提醒状态（GET /api/v1/cashier/orders/{orderNo}/payment-reminder）。
class PaymentReminderStatus {
  const PaymentReminderStatus({
    required this.orderNo,
    this.eligible = false,
    this.isUnpaid = false,
    this.hasOpenid = false,
    this.isTestOrder = false,
    this.orderChannel = '',
    this.tableNumber = '',
    this.orderTime = '',
    this.payableAmount = 0,
    this.maskedPhone = '',
    this.fullPhone = '',
    this.customerName = '',
    this.templateConfigured = false,
    this.hasSubscribeQuota = false,
    this.sentCount = 0,
    this.maxCount = 3,
    this.cooldownSeconds = 300,
    this.cooldownRemainingSeconds = 0,
    this.lastSentAt = '',
    this.nextAllowedAt = '',
    this.lastOperator = '',
    this.canSend = false,
  });

  final String orderNo;
  final bool eligible;
  final bool isUnpaid;
  final bool hasOpenid;
  final bool isTestOrder;
  final String orderChannel;
  final String tableNumber;
  final String orderTime;
  final double payableAmount;
  final String maskedPhone;
  final String fullPhone;
  final String customerName;
  final bool templateConfigured;
  final bool hasSubscribeQuota;
  final int sentCount;
  final int maxCount;
  final int cooldownSeconds;
  final int cooldownRemainingSeconds;
  final String lastSentAt;
  final String nextAllowedAt;
  final String lastOperator;
  final bool canSend;

  bool get reachedMaxCount => maxCount > 0 && sentCount >= maxCount;
  bool get inCooldown => cooldownRemainingSeconds > 0;
  bool get hasPhone => fullPhone.trim().isNotEmpty || maskedPhone.trim().isNotEmpty;

  factory PaymentReminderStatus.fromJson(Map<String, Object?> json) {
    return PaymentReminderStatus(
      orderNo: _str(json['order_no'] ?? json['orderNo']),
      eligible: _bool(json['eligible']),
      isUnpaid: _bool(json['is_unpaid'] ?? json['isUnpaid']),
      hasOpenid: _bool(json['has_openid'] ?? json['hasOpenid']),
      isTestOrder: _bool(json['is_test_order'] ?? json['isTestOrder']),
      orderChannel: _str(json['order_channel'] ?? json['orderChannel']),
      tableNumber: _str(json['table_number'] ?? json['tableNumber']),
      orderTime: _str(json['order_time'] ?? json['orderTime']),
      payableAmount: _double(json['payable_amount'] ?? json['payableAmount']),
      maskedPhone: _str(json['masked_phone'] ?? json['maskedPhone']),
      fullPhone: _str(json['full_phone'] ?? json['fullPhone']),
      customerName: _str(json['customer_name'] ?? json['customerName']),
      templateConfigured: _bool(
        json['template_configured'] ?? json['templateConfigured'],
      ),
      hasSubscribeQuota: _bool(
        json['has_subscribe_quota'] ?? json['hasSubscribeQuota'],
      ),
      sentCount: _int(json['sent_count'] ?? json['sentCount']),
      maxCount: _int(json['max_count'] ?? json['maxCount'], fallback: 3),
      cooldownSeconds: _int(
        json['cooldown_seconds'] ?? json['cooldownSeconds'],
        fallback: 300,
      ),
      cooldownRemainingSeconds: _int(
        json['cooldown_remaining_seconds'] ?? json['cooldownRemainingSeconds'],
      ),
      lastSentAt: _str(json['last_sent_at'] ?? json['lastSentAt']),
      nextAllowedAt: _str(json['next_allowed_at'] ?? json['nextAllowedAt']),
      lastOperator: _str(json['last_operator'] ?? json['lastOperator']),
      canSend: _bool(json['can_send'] ?? json['canSend']),
    );
  }
}

class PaymentReminderSendResult {
  const PaymentReminderSendResult({
    required this.success,
    required this.message,
    this.reason = '',
    this.status,
  });

  final bool success;
  final String message;
  final String reason;
  final PaymentReminderStatus? status;
}

String _str(Object? v) => v == null ? '' : '$v'.trim();

bool _bool(Object? v) {
  if (v is bool) return v;
  if (v is num) return v != 0;
  final s = '$v'.trim().toLowerCase();
  return s == 'true' || s == '1';
}

int _int(Object? v, {int fallback = 0}) {
  if (v is int) return v;
  if (v is num) return v.toInt();
  return int.tryParse('${v ?? ''}'.trim()) ?? fallback;
}

double _double(Object? v) {
  if (v is num) return v.toDouble();
  return double.tryParse('${v ?? ''}'.trim()) ?? 0;
}
