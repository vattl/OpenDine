/// 账单作废与关联数据一致性治理领域模型 (WI-091)

class BillVoidChannelPreview {
  const BillVoidChannelPreview({
    required this.channel,
    required this.channelName,
    required this.originalPaidAmount,
    required this.alreadyRefundedAmount,
    required this.remainingRefundAmount,
    this.isOnline = false,
    this.principalAmount = 0.0,
    this.giftAmount = 0.0,
  });

  factory BillVoidChannelPreview.fromJson(Map<String, dynamic> json) {
    return BillVoidChannelPreview(
      channel: (json['channel'] ?? '').toString(),
      channelName: (json['channelName'] ?? json['channel'] ?? '').toString(),
      originalPaidAmount: (json['originalPaidAmount'] as num?)?.toDouble() ?? 0.0,
      alreadyRefundedAmount: (json['alreadyRefundedAmount'] as num?)?.toDouble() ?? 0.0,
      remainingRefundAmount: (json['remainingRefundAmount'] as num?)?.toDouble() ?? 0.0,
      isOnline: json['isOnline'] == true,
      principalAmount: (json['principalAmount'] as num?)?.toDouble() ?? 0.0,
      giftAmount: (json['giftAmount'] as num?)?.toDouble() ?? 0.0,
    );
  }

  final String channel;
  final String channelName;
  final double originalPaidAmount;
  final double alreadyRefundedAmount;
  final double remainingRefundAmount;
  final bool isOnline;
  final double principalAmount;
  final double giftAmount;
}

class BillVoidReceivablePreview {
  const BillVoidReceivablePreview({
    this.chargedAmount = 0.0,
    this.collectedAmount = 0.0,
    this.outstandingAmount = 0.0,
    this.refundFromCollectedAmount = 0.0,
    this.revokeOutstandingAmount = 0.0,
  });

  factory BillVoidReceivablePreview.fromJson(Map<String, dynamic> json) {
    return BillVoidReceivablePreview(
      chargedAmount: (json['chargedAmount'] as num?)?.toDouble() ?? 0.0,
      collectedAmount: (json['collectedAmount'] as num?)?.toDouble() ?? 0.0,
      outstandingAmount: (json['outstandingAmount'] as num?)?.toDouble() ?? 0.0,
      refundFromCollectedAmount: (json['refundFromCollectedAmount'] as num?)?.toDouble() ?? 0.0,
      revokeOutstandingAmount: (json['revokeOutstandingAmount'] as num?)?.toDouble() ?? 0.0,
    );
  }

  final double chargedAmount;
  final double collectedAmount;
  final double outstandingAmount;
  final double refundFromCollectedAmount;
  final double revokeOutstandingAmount;
}

class BillVoidPreviewResult {
  const BillVoidPreviewResult({
    required this.orderNo,
    this.orderId,
    this.shopId,
    this.orderVersion = 0,
    this.tableNumber = '',
    this.transacStatus = '',
    this.originalPaidAmount = 0.0,
    this.alreadyRefundedAmount = 0.0,
    this.remainingRefundAmount = 0.0,
    this.canVoid = true,
    this.directVoidWithoutRefund = false,
    this.hasActiveDrawer = true,
    this.currentDrawerSessionId,
    this.isDailyClosed = false,
    this.statDate = '',
    this.blockers = const [],
    this.requireOfflineConfirm = false,
    this.channelRefunds = const [],
    this.receivableDetail,
  });

  factory BillVoidPreviewResult.fromJson(Map<String, dynamic> json) {
    return BillVoidPreviewResult(
      orderNo: (json['orderNo'] ?? '').toString(),
      orderId: (json['orderId'] as num?)?.toInt(),
      shopId: (json['shopId'] as num?)?.toInt(),
      orderVersion: (json['orderVersion'] as num?)?.toInt() ?? 0,
      tableNumber: (json['tableNumber'] ?? '').toString(),
      transacStatus: (json['transacStatus'] ?? '').toString(),
      originalPaidAmount: (json['originalPaidAmount'] as num?)?.toDouble() ?? 0.0,
      alreadyRefundedAmount: (json['alreadyRefundedAmount'] as num?)?.toDouble() ?? 0.0,
      remainingRefundAmount: (json['remainingRefundAmount'] as num?)?.toDouble() ?? 0.0,
      canVoid: json['canVoid'] != false,
      directVoidWithoutRefund: json['directVoidWithoutRefund'] == true,
      hasActiveDrawer: json['hasActiveDrawer'] != false,
      currentDrawerSessionId: (json['currentDrawerSessionId'] as num?)?.toInt(),
      isDailyClosed: json['isDailyClosed'] == true,
      statDate: (json['statDate'] ?? '').toString(),
      blockers: (json['blockers'] as List<dynamic>?)?.map((e) => e.toString()).toList() ?? const [],
      requireOfflineConfirm: json['requireOfflineConfirm'] == true,
      channelRefunds: (json['channelRefunds'] as List<dynamic>?)
              ?.map((e) => BillVoidChannelPreview.fromJson(e as Map<String, dynamic>))
              .toList() ??
          const [],
      receivableDetail: json['receivableDetail'] != null
          ? BillVoidReceivablePreview.fromJson(json['receivableDetail'] as Map<String, dynamic>)
          : null,
    );
  }

  final String orderNo;
  final int? orderId;
  final int? shopId;
  final int orderVersion;
  final String tableNumber;
  final String transacStatus;
  final double originalPaidAmount;
  final double alreadyRefundedAmount;
  final double remainingRefundAmount;
  final bool canVoid;
  final bool directVoidWithoutRefund;
  final bool hasActiveDrawer;
  final int? currentDrawerSessionId;
  final bool isDailyClosed;
  final String statDate;
  final List<String> blockers;
  final bool requireOfflineConfirm;
  final List<BillVoidChannelPreview> channelRefunds;
  final BillVoidReceivablePreview? receivableDetail;
}

class BillVoidSubmitResult {
  const BillVoidSubmitResult({
    required this.voidNo,
    required this.orderNo,
    required this.status,
    required this.message,
    this.totalRefundAmount = 0.0,
    this.completedSteps = const [],
    this.pendingSteps = const [],
    this.failedSteps = const [],
  });

  factory BillVoidSubmitResult.fromJson(Map<String, dynamic> json) {
    return BillVoidSubmitResult(
      voidNo: (json['voidNo'] ?? '').toString(),
      orderNo: (json['orderNo'] ?? '').toString(),
      status: (json['status'] ?? '').toString(),
      message: (json['message'] ?? '').toString(),
      totalRefundAmount: (json['totalRefundAmount'] as num?)?.toDouble() ?? 0.0,
      completedSteps: (json['completedSteps'] as List<dynamic>?)?.map((e) => e.toString()).toList() ?? const [],
      pendingSteps: (json['pendingSteps'] as List<dynamic>?)?.map((e) => e.toString()).toList() ?? const [],
      failedSteps: (json['failedSteps'] as List<dynamic>?)?.map((e) => e.toString()).toList() ?? const [],
    );
  }

  final String voidNo;
  final String orderNo;
  final String status;
  final String message;
  final double totalRefundAmount;
  final List<String> completedSteps;
  final List<String> pendingSteps;
  final List<String> failedSteps;

  bool get isCompleted => status.toUpperCase() == 'COMPLETED';
  bool get isProcessing => status.toUpperCase() == 'PROCESSING';
  bool get isManualIntervention => status.toUpperCase() == 'MANUAL_INTERVENTION';
}

class BillVoidStepDetail {
  const BillVoidStepDetail({
    required this.stepType,
    this.channel = '',
    this.amountFen = 0,
    this.status = '',
    this.errorMessage = '',
    this.gatewayTradeNo = '',
  });

  factory BillVoidStepDetail.fromJson(Map<String, dynamic> json) {
    return BillVoidStepDetail(
      stepType: (json['stepType'] ?? '').toString(),
      channel: (json['channel'] ?? '').toString(),
      amountFen: (json['amountFen'] as num?)?.toInt() ?? 0,
      status: (json['status'] ?? '').toString(),
      errorMessage: (json['errorMessage'] ?? '').toString(),
      gatewayTradeNo: (json['gatewayTradeNo'] ?? '').toString(),
    );
  }

  final String stepType;
  final String channel;
  final int amountFen;
  final String status;
  final String errorMessage;
  final String gatewayTradeNo;

  double get amountYuan => amountFen / 100.0;
}

class BillVoidDetailResult {
  const BillVoidDetailResult({
    required this.voidNo,
    required this.orderNo,
    this.orderId,
    this.shopId,
    required this.status,
    this.reason = '',
    this.operatorName = '',
    this.originalAmount = 0.0,
    this.refundAmount = 0.0,
    this.failureReason = '',
    this.steps = const [],
  });

  factory BillVoidDetailResult.fromJson(Map<String, dynamic> json) {
    return BillVoidDetailResult(
      voidNo: (json['voidNo'] ?? '').toString(),
      orderNo: (json['orderNo'] ?? '').toString(),
      orderId: (json['orderId'] as num?)?.toInt(),
      shopId: (json['shopId'] as num?)?.toInt(),
      status: (json['status'] ?? '').toString(),
      reason: (json['reason'] ?? '').toString(),
      operatorName: (json['operatorName'] ?? '').toString(),
      originalAmount: (json['originalAmount'] as num?)?.toDouble() ?? 0.0,
      refundAmount: (json['refundAmount'] as num?)?.toDouble() ?? 0.0,
      failureReason: (json['failureReason'] ?? '').toString(),
      steps: (json['steps'] as List<dynamic>?)
              ?.map((e) => BillVoidStepDetail.fromJson(e as Map<String, dynamic>))
              .toList() ??
          const [],
    );
  }

  final String voidNo;
  final String orderNo;
  final int? orderId;
  final int? shopId;
  final String status;
  final String reason;
  final String operatorName;
  final double originalAmount;
  final double refundAmount;
  final String failureReason;
  final List<BillVoidStepDetail> steps;

  bool get isCompleted => status.toUpperCase() == 'COMPLETED';
  bool get isProcessing => status.toUpperCase() == 'PROCESSING';
  bool get isManualIntervention => status.toUpperCase() == 'MANUAL_INTERVENTION';
}
