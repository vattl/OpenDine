/// 门店营业日切日时间（`settle_time`，格式 `HH:mm`）全局运行时缓存。
///
/// 门店登录、切店或修改门店切日配置后同步写入本注册表，供所有日期快捷预设、
/// 账单时间筛选与口径说明统一消费；仅在尚未拉取门店配置时回退默认 `04:00`。
class ShopSettleTimeRegistry {
  ShopSettleTimeRegistry._();

  static final ShopSettleTimeRegistry instance = ShopSettleTimeRegistry._();

  static const String defaultSettleTime = '04:00';

  String _currentSettleTime = defaultSettleTime;

  String get currentSettleTime => _currentSettleTime;

  String get currentWindowLabel => '营业日 $_currentSettleTime 切日';

  void update(Object? raw) {
    _currentSettleTime = normalizeSettleTime(raw);
  }

  void reset() {
    _currentSettleTime = defaultSettleTime;
  }

  /// 将后端/文案中的切日时间标准化为 `HH:mm`，无法解析时回退 `fallback`。
  static String normalizeSettleTime(
    Object? raw, {
    String fallback = defaultSettleTime,
  }) {
    if (raw == null) return fallback;
    final text = raw.toString().trim();
    if (text.isEmpty) return fallback;
    final match = RegExp(r'(\d{1,2}):(\d{2})').firstMatch(text);
    if (match == null) return fallback;
    final h = int.tryParse(match.group(1)!);
    final m = int.tryParse(match.group(2)!);
    if (h == null || m == null || h < 0 || h > 23 || m < 0 || m > 59) {
      return fallback;
    }
    return '${h.toString().padLeft(2, '0')}:${m.toString().padLeft(2, '0')}';
  }

  /// 按当前门店切日时间解析给定时刻所属的营业日（返回当日 00:00:00）。
  static DateTime resolveBusinessAnchorDate({
    DateTime? now,
    String? settleTime,
  }) {
    final current = now ?? DateTime.now();
    final effective = (settleTime != null && settleTime.trim().isNotEmpty)
        ? normalizeSettleTime(settleTime)
        : instance.currentSettleTime;
    final parts = effective.split(':');
    final settleHour = int.parse(parts[0]);
    final settleMinute = int.parse(parts[1]);
    final cutoff = DateTime(
      current.year,
      current.month,
      current.day,
      settleHour,
      settleMinute,
    );
    final today = DateTime(current.year, current.month, current.day);
    return current.isBefore(cutoff)
        ? today.subtract(const Duration(days: 1))
        : today;
  }
}

/// 结算日与时间窗口工具函数。
///
/// 遵循 OpenAPI v1.2.245（统一时间窗口标准与严格无兜底校验，D031）：
/// - 实时数据接口以当前活动营业班次 24 小时周期为准：`[班次起始日 settle_time, 班次起始日+1天 settle_time)`；
/// - 已结算报表未传 date 时取最近已完成 24 小时周期：`[最近结算日-1天 settle_time, 最近结算日 settle_time)`；
/// - 客户端未传特定日期时交由后端按门店配置的权威 settle_time 自动解析，本函数仅供离线或初始未请求时的视觉占位兜底。
DateTime mostRecentCompletedSettlementDate({
  DateTime? now,
  int? settleHour,
  String? settleTime,
}) {
  final current = now ?? DateTime.now();
  if (settleHour != null && settleTime == null) {
    final cutoff = DateTime(current.year, current.month, current.day, settleHour);
    final date = current.isBefore(cutoff)
        ? DateTime(current.year, current.month, current.day - 1)
        : cutoff;
    return DateTime(date.year, date.month, date.day);
  }
  return ShopSettleTimeRegistry.resolveBusinessAnchorDate(
    now: current,
    settleTime: settleTime,
  );
}


/// Reads an operational/settlement date from an API window start without converting an
/// offset-bearing timestamp through the device time zone first.
String? settlementDateFromApiWindowStart(Object? windowStart) {
  if (windowStart is String) {
    final match = RegExp(r'^\s*(\d{4}-\d{2}-\d{2})').firstMatch(windowStart);
    return match?.group(1);
  }
  if (windowStart is num) {
    return formatSettlementDate(
      DateTime.fromMillisecondsSinceEpoch(windowStart.toInt()),
    );
  }
  return null;
}

/// Reads a settlement date from an API window end without converting an
/// offset-bearing timestamp through the device time zone first.
String? settlementDateFromApiWindowEnd(Object? windowEnd) {
  if (windowEnd is String) {
    final match = RegExp(r'^\s*(\d{4}-\d{2}-\d{2})').firstMatch(windowEnd);
    return match?.group(1);
  }
  if (windowEnd is num) {
    return formatSettlementDate(
      DateTime.fromMillisecondsSinceEpoch(windowEnd.toInt()),
    );
  }
  return null;
}

String formatSettlementDate(DateTime date) {
  String two(int value) => value.toString().padLeft(2, '0');
  return '${date.year}-${two(date.month)}-${two(date.day)}';
}
