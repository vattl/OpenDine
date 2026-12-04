class OrderQuery {
  const OrderQuery({
    this.pageNum = 1,
    this.pageSize = 20,
    this.status,
    this.keyword = '',
    this.tableNumber = '',
    this.paymentMethod,
    this.orderChannel,
    this.dineInOrTakeOut,
    this.minAmount,
    this.maxAmount,
    this.auditFilter,
    this.ignoreTimeRange = false,
    this.startTime,
    this.endTime,
  });

  final int pageNum;
  final int pageSize;
  final String? status;
  final String keyword;
  final String tableNumber;
  final String? paymentMethod;
  final String? orderChannel;
  final String? dineInOrTakeOut;
  final double? minAmount;
  final double? maxAmount;
  final String? auditFilter;
  final bool ignoreTimeRange;
  final String? startTime;
  final String? endTime;

  OrderQuery copyWith({
    int? pageNum,
    int? pageSize,
    Object? status = _sentinel,
    String? keyword,
    String? tableNumber,
    Object? paymentMethod = _sentinel,
    Object? orderChannel = _sentinel,
    Object? dineInOrTakeOut = _sentinel,
    Object? minAmount = _sentinel,
    Object? maxAmount = _sentinel,
    Object? auditFilter = _sentinel,
    bool? ignoreTimeRange,
    Object? startTime = _sentinel,
    Object? endTime = _sentinel,
  }) {
    return OrderQuery(
      pageNum: pageNum ?? this.pageNum,
      pageSize: pageSize ?? this.pageSize,
      status: identical(status, _sentinel) ? this.status : status as String?,
      keyword: keyword ?? this.keyword,
      tableNumber: tableNumber ?? this.tableNumber,
      paymentMethod: identical(paymentMethod, _sentinel)
          ? this.paymentMethod
          : paymentMethod as String?,
      orderChannel: identical(orderChannel, _sentinel)
          ? this.orderChannel
          : orderChannel as String?,
      dineInOrTakeOut: identical(dineInOrTakeOut, _sentinel)
          ? this.dineInOrTakeOut
          : dineInOrTakeOut as String?,
      minAmount: identical(minAmount, _sentinel)
          ? this.minAmount
          : minAmount as double?,
      maxAmount: identical(maxAmount, _sentinel)
          ? this.maxAmount
          : maxAmount as double?,
      auditFilter: identical(auditFilter, _sentinel)
          ? this.auditFilter
          : auditFilter as String?,
      ignoreTimeRange: ignoreTimeRange ?? this.ignoreTimeRange,
      startTime: identical(startTime, _sentinel)
          ? this.startTime
          : startTime as String?,
      endTime: identical(endTime, _sentinel)
          ? this.endTime
          : endTime as String?,
    );
  }

  Map<String, Object?> toRequestBody() {
    final offset = (pageNum - 1) * pageSize;
    final normalizedStatus = status?.trim() ?? '';
    final normalizedStart = startTime?.trim() ?? '';
    final normalizedEnd = endTime?.trim() ?? '';
    final normalizedTable = tableNumber.trim();
    final normalizedPay = paymentMethod?.trim() ?? '';
    final normalizedChannel = orderChannel?.trim() ?? '';
    final normalizedScene = dineInOrTakeOut?.trim() ?? '';
    final normalizedAudit = auditFilter?.trim() ?? '';
    return {
      'pageNum': pageNum,
      'pageSize': pageSize > 100 ? 100 : pageSize,
      'start': offset < 0 ? 0 : offset,
      'transac_status': normalizedStatus,
      'query': normalizedStatus,
      'keyword': keyword.trim(),
      if (normalizedTable.isNotEmpty) 'tableNumber': normalizedTable,
      if (normalizedPay.isNotEmpty) 'paymentMethod': normalizedPay,
      if (normalizedChannel.isNotEmpty) 'orderChannel': normalizedChannel,
      if (normalizedScene.isNotEmpty) 'dineInOrTakeOut': normalizedScene,
      if (minAmount != null) 'minAmount': minAmount,
      if (maxAmount != null) 'maxAmount': maxAmount,
      if (normalizedAudit.isNotEmpty) 'auditFilter': normalizedAudit,
      if (ignoreTimeRange) 'ignoreTimeRange': true,
      if (!ignoreTimeRange && normalizedStart.isNotEmpty)
        'startTime': normalizedStart,
      if (!ignoreTimeRange && normalizedEnd.isNotEmpty)
        'endTime': normalizedEnd,
    };
  }
}

const Object _sentinel = Object();
