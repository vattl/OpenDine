
class DailyCloseContext {
  const DailyCloseContext({
    required this.statDate,
    required this.isSettled,
    required this.grossSales,
    required this.netSales,
    required this.discountAmount,
    required this.refundAmount,
    required this.variance,
    required this.orderCount,
    required this.channels,
    required this.blockers,
    required this.warnings,
    required this.canSettle,
    this.precheckToken,
    this.bomCost,
    this.grossProfitRate,
    this.settledAt,
    this.snapshotNo,
    this.closeState,
    this.isReopened = false,
    this.reopenedAt,
    this.reopenedByName,
    this.reopenReason,
    this.reopenedSnapshotNo,
    this.operatorName,
    this.totalCollections,
    this.paymentLedgerNet = 0.0,
    this.walletPrincipalTender = 0.0,
    this.walletGiftTender = 0.0,
    this.rechargeCount = 0,
    this.rechargePrincipal = 0.0,
    this.rechargeGift = 0.0,
    this.receivableCharged = 0.0,
    this.receivableCollected = 0.0,
    this.receivableOutstanding = 0.0,
    this.drawerSessionCount = 0,
    this.openingFloat = 0.0,
    this.countedCash = 0.0,
    this.verification,
  });

  final String statDate;
  final bool isSettled;
  final double grossSales;
  final double netSales;
  final double discountAmount;
  final double refundAmount;
  final double variance;
  final int orderCount;
  final List<DailyChannelDetail> channels;
  final List<DailyBlocker> blockers;
  final List<String> warnings;
  final bool canSettle;
  final String? precheckToken;
  final double? bomCost;
  final double? grossProfitRate;
  final String? settledAt;
  final String? snapshotNo;
  final String? closeState;
  final bool isReopened;
  final String? reopenedAt;
  final String? reopenedByName;
  final String? reopenReason;
  final String? reopenedSnapshotNo;
  final String? operatorName;

  // Complete financial & drawer metrics
  final double? totalCollections;
  final double paymentLedgerNet;
  final double walletPrincipalTender;
  final double walletGiftTender;
  final int rechargeCount;
  final double rechargePrincipal;
  final double rechargeGift;
  final double receivableCharged;
  final double receivableCollected;
  final double receivableOutstanding;
  final int drawerSessionCount;
  final double openingFloat;
  final double countedCash;
  final DailyVerificationSummary? verification;

  bool get hasVariance => variance.abs() > 0.001;

  double get channelNetSum =>
      channels.fold<double>(0.0, (sum, ch) => sum + ch.netAmount);

  double get channelReceivableSum =>
      channels.fold<double>(0.0, (sum, ch) => sum + ch.receivableAmount);

  double get channelRefundSum =>
      channels.fold<double>(0.0, (sum, ch) => sum + ch.refundAmount);

  int get channelCountSum =>
      channels.fold<int>(0, (sum, ch) => sum + ch.count);

  double get channelVsNetSalesDiff => channelNetSum - netSales;

  double get effectiveTotalCollections =>
      totalCollections ??
      (channelNetSum + rechargePrincipal + receivableCollected);

  bool get allChecksPassed =>
      (verification?.allPassed ?? (channelVsNetSalesDiff.abs() <= 0.009)) &&
      !hasVariance;

  double get averageTicket =>
      orderCount > 0 ? (netSales / orderCount) : 0.0;

  factory DailyCloseContext.fromMap(Map<String, dynamic> map, {String? defaultDate}) {
    final statDate = (map['stat_date'] ?? map['business_day'] ?? defaultDate ?? '').toString();
    final isSettled = map['is_already_settled'] == true ||
        map['settled'] == true ||
        map['state'] == 'CLOSED';

    final summaryRaw = map['summary'] as Map<String, dynamic>? ?? {};
    final rawGross = summaryRaw['gross_sales'] ?? map['gross_sales'] ?? summaryRaw['total_sales'];
    final grossSales = rawGross != null
        ? _asDouble(rawGross)
        : (summaryRaw['gross_sales_fen'] != null
            ? _asDouble(summaryRaw['gross_sales_fen']) / 100.0
            : (map['gross_sales_fen'] != null ? _asDouble(map['gross_sales_fen']) / 100.0 : 0.0));
    final rawNet = summaryRaw['total_amount'] ?? map['total_amount'] ?? summaryRaw['net_sales'] ?? summaryRaw['net_revenue'];
    final netSales = rawNet != null
        ? _asDouble(rawNet)
        : (summaryRaw['net_sales_fen'] != null
            ? _asDouble(summaryRaw['net_sales_fen']) / 100.0
            : (map['net_sales_fen'] != null ? _asDouble(map['net_sales_fen']) / 100.0 : 0.0));
    final rawDiscount = summaryRaw['discount_amount'] ?? map['discount_amount'];
    final discountAmount = rawDiscount != null
        ? _asDouble(rawDiscount)
        : (summaryRaw['discount_amount_fen'] != null ? _asDouble(summaryRaw['discount_amount_fen']) / 100.0 : 0.0);
    final rawRefund = summaryRaw['refund_amount'] ?? map['refund_amount'];
    final refundAmount = rawRefund != null
        ? _asDouble(rawRefund)
        : (summaryRaw['refund_amount_fen'] != null ? _asDouble(summaryRaw['refund_amount_fen']) / 100.0 : 0.0);
    final variance = _asDouble(summaryRaw['variance'] ?? summaryRaw['total_cash_variance'] ?? map['variance'] ?? 0);
    final orderCount = _asInt(summaryRaw['order_count'] ?? summaryRaw['completed_order_count'] ?? map['order_count'] ?? 0);

    // Channels
    final List<DailyChannelDetail> channelList = [];
    final rawDetails = map['channel_details'] as List?;
    final rawChannels = map['channels'] as Map?;

    if (rawDetails != null && rawDetails.isNotEmpty) {
      for (final item in rawDetails) {
        if (item is Map) {
          channelList.add(DailyChannelDetail.fromMap(item.cast<String, dynamic>()));
        }
      }
    } else if (rawChannels != null && rawChannels.isNotEmpty) {
      rawChannels.forEach((key, val) {
        final chName = key.toString();
        final amount = _asDouble(val);
        channelList.add(DailyChannelDetail(
          channel: chName,
          channelName: _resolveChannelLabel(chName),
          count: 0,
          receivableAmount: amount,
          refundAmount: 0,
          netAmount: amount,
          variance: 0,
        ));
      });
    }

    if (channelList.isEmpty) {
      // Default canonical channels if backend returns aggregated total only
      channelList.addAll(_buildFallbackChannels(netSales, refundAmount));
    }

    // Blockers & Warnings
    final List<DailyBlocker> blockerList = [];
    final rawBlockers = map['blockers'] as List?;
    if (rawBlockers != null) {
      for (final b in rawBlockers) {
        if (b is Map) {
          blockerList.add(DailyBlocker.fromMap(b.cast<String, dynamic>()));
        }
      }
    }

    final List<String> warningList = [];
    final rawWarnings = map['warnings'] as List?;
    if (rawWarnings != null) {
      for (final w in rawWarnings) {
        if (w is String) {
          warningList.add(w);
        } else if (w is Map && w['message'] != null) {
          warningList.add(w['message'].toString());
        }
      }
    }

    final canSettle = map['can_settle'] == true || (blockerList.isEmpty && !isSettled);
    final precheckToken = map['precheck_token']?.toString();
    final bomCost = _asNullableDouble(map['bom_cost'] ?? summaryRaw['bom_cost']);
    final grossProfitRate = _asNullableDouble(map['gross_profit_rate'] ?? summaryRaw['gross_profit_rate'] ?? summaryRaw['margin_rate']);
    final settledAt = map['settled_at']?.toString() ??
        map['closed_at']?.toString() ??
        summaryRaw['settled_at']?.toString() ??
        map['close_time']?.toString();
    final snapshotNo = (map['existing_snapshot_no'] ?? map['snapshot_no'])?.toString();
    final closeState = map['close_state']?.toString() ?? (isSettled ? 'CLOSED' : 'PENDING');
    final isReopened = map['is_reopened'] == true || closeState == 'REOPENED';
    final reopenedAt = map['reopened_at']?.toString();
    final reopenedByName = (map['reopened_by_name'] ?? map['reopened_by'])?.toString();
    final reopenReason = map['reopen_reason']?.toString();
    final reopenedSnapshotNo = map['reopened_snapshot_no']?.toString();
    final operatorName = (map['operator_name'] ?? map['operator'])?.toString();

    final bridgeRaw = (map['financial_bridge'] ?? summaryRaw['financial_bridge']) is Map
        ? ((map['financial_bridge'] ?? summaryRaw['financial_bridge']) as Map).cast<String, dynamic>()
        : const <String, dynamic>{};
    final rechargeRaw = (summaryRaw['member_recharge_summary'] ?? map['member_recharge_summary']) is Map
        ? ((summaryRaw['member_recharge_summary'] ?? map['member_recharge_summary']) as Map).cast<String, dynamic>()
        : const <String, dynamic>{};
    final receivableRaw = (summaryRaw['receivable_summary'] ?? map['receivable_summary']) is Map
        ? ((summaryRaw['receivable_summary'] ?? map['receivable_summary']) as Map).cast<String, dynamic>()
        : const <String, dynamic>{};
    final drawerRaw = (map['drawer_summary'] ?? summaryRaw['drawer_summary']) is Map
        ? ((map['drawer_summary'] ?? summaryRaw['drawer_summary']) as Map).cast<String, dynamic>()
        : const <String, dynamic>{};

    final rawTotalCollFen = summaryRaw['total_collections_fen'] ?? map['total_collections_fen'];
    final totalCollections = rawTotalCollFen != null
        ? _asDouble(rawTotalCollFen) / 100.0
        : _asNullableDouble(summaryRaw['total_collections'] ?? map['total_collections']);

    final paymentLedgerNet = bridgeRaw['payment_ledger_net_fen'] != null
        ? _asDouble(bridgeRaw['payment_ledger_net_fen']) / 100.0
        : channelList.fold<double>(0.0, (s, c) => s + c.netAmount);
    final walletPrincipalTender = bridgeRaw['wallet_principal_tender_fen'] != null
        ? _asDouble(bridgeRaw['wallet_principal_tender_fen']) / 100.0
        : 0.0;
    final walletGiftTender = bridgeRaw['wallet_gift_tender_fen'] != null
        ? _asDouble(bridgeRaw['wallet_gift_tender_fen']) / 100.0
        : 0.0;
    final rechargeCount = _asInt(rechargeRaw['success_count'] ?? rechargeRaw['count'] ?? 0);
    final rechargePrincipal = rechargeRaw['principal_fen'] != null
        ? _asDouble(rechargeRaw['principal_fen']) / 100.0
        : _asDouble(rechargeRaw['principal'] ?? 0);
    final rechargeGift = rechargeRaw['gift_fen'] != null
        ? _asDouble(rechargeRaw['gift_fen']) / 100.0
        : _asDouble(rechargeRaw['gift'] ?? 0);
    final receivableCharged = receivableRaw['charged_fen'] != null
        ? _asDouble(receivableRaw['charged_fen']) / 100.0
        : (bridgeRaw['eligible_receivable_sales_fen'] != null
            ? _asDouble(bridgeRaw['eligible_receivable_sales_fen']) / 100.0
            : 0.0);
    final receivableCollected = receivableRaw['collected_fen'] != null
        ? _asDouble(receivableRaw['collected_fen']) / 100.0
        : 0.0;
    final receivableOutstanding = receivableRaw['outstanding_fen'] != null
        ? _asDouble(receivableRaw['outstanding_fen']) / 100.0
        : 0.0;
    final drawerSessionCount = _asInt(
      drawerRaw['sessions_count'] ?? summaryRaw['drawer_session_count'] ?? map['drawer_session_count'] ?? 0,
    );
    final openingFloat = drawerRaw['opening_float_fen'] != null
        ? _asDouble(drawerRaw['opening_float_fen']) / 100.0
        : 0.0;
    final countedCash = drawerRaw['counted_cash_fen'] != null
        ? _asDouble(drawerRaw['counted_cash_fen']) / 100.0
        : 0.0;

    final effectiveGross = grossSales > 0 ? grossSales : (netSales + discountAmount + refundAmount);
    final rawVerify = map['verification'] ?? summaryRaw['verification'];
    final verification = rawVerify is Map
        ? DailyVerificationSummary.fromMap(rawVerify.cast<String, dynamic>())
        : DailyVerificationSummary.buildClientFallback(
            grossSales: effectiveGross,
            discountAmount: discountAmount,
            refundAmount: refundAmount,
            netSales: netSales,
            channelSum: channelList.fold<double>(0.0, (s, c) => s + c.netAmount),
            cashVariance: variance,
            totalCollections: totalCollections,
            paymentLedgerNet: paymentLedgerNet,
            rechargePrincipal: rechargePrincipal,
            receivableCollected: receivableCollected,
            receivableCharged: receivableCharged,
            bridgeRaw: bridgeRaw,
          );

    return DailyCloseContext(
      statDate: statDate,
      isSettled: isSettled,
      grossSales: effectiveGross,
      netSales: netSales,
      discountAmount: discountAmount,
      refundAmount: refundAmount,
      variance: variance,
      orderCount: orderCount,
      channels: channelList,
      blockers: blockerList,
      warnings: warningList,
      canSettle: canSettle,
      precheckToken: precheckToken,
      bomCost: bomCost,
      grossProfitRate: grossProfitRate,
      settledAt: settledAt,
      snapshotNo: snapshotNo,
      closeState: closeState,
      isReopened: isReopened,
      reopenedAt: reopenedAt,
      reopenedByName: reopenedByName,
      reopenReason: reopenReason,
      reopenedSnapshotNo: reopenedSnapshotNo,
      operatorName: operatorName,
      totalCollections: totalCollections,
      paymentLedgerNet: paymentLedgerNet,
      walletPrincipalTender: walletPrincipalTender,
      walletGiftTender: walletGiftTender,
      rechargeCount: rechargeCount,
      rechargePrincipal: rechargePrincipal,
      rechargeGift: rechargeGift,
      receivableCharged: receivableCharged,
      receivableCollected: receivableCollected,
      receivableOutstanding: receivableOutstanding,
      drawerSessionCount: drawerSessionCount,
      openingFloat: openingFloat,
      countedCash: countedCash,
      verification: verification,
    );
  }

  static double _asDouble(dynamic val) {
    if (val == null) return 0.0;
    if (val is num) return val.toDouble();
    return double.tryParse(val.toString()) ?? 0.0;
  }

  static double? _asNullableDouble(dynamic val) {
    if (val == null) return null;
    if (val is num) return val.toDouble();
    return double.tryParse(val.toString());
  }

  static int _asInt(dynamic val) {
    if (val == null) return 0;
    if (val is num) return val.toInt();
    return int.tryParse(val.toString()) ?? 0;
  }

  static String _resolveChannelLabel(String channel) {
    final lower = channel.toLowerCase();
    if (lower.contains('wechat') || lower.contains('wx') || lower.contains('微信')) {
      return '微信支付 (直连/刷卡)';
    }
    if (lower.contains('alipay') || lower.contains('ali') || lower.contains('支付宝')) {
      return '支付宝支付 (主扫/被扫)';
    }
    if (lower.contains('balance') || lower.contains('member') || lower.contains('余额') || lower.contains('会员')) {
      return '会员储值余额扣款';
    }
    if (lower.contains('cash') || lower.contains('现金')) {
      return '现金收款 (钱箱实点核对)';
    }
    if (lower.contains('receivable') || lower.contains('claim') || lower.contains('挂账')) {
      return '企业协议挂账 (应收账款)';
    }
    return channel;
  }

  static List<DailyChannelDetail> _buildFallbackChannels(double netSales, double refundAmount) {
    if (netSales <= 0) return const [];
    return [
      DailyChannelDetail(
        channel: 'wechat',
        channelName: '微信支付 (直连/刷卡)',
        count: 0,
        receivableAmount: netSales + refundAmount,
        refundAmount: refundAmount,
        netAmount: netSales,
        variance: 0,
      ),
    ];
  }
}

class DailyChannelDetail {
  const DailyChannelDetail({
    required this.channel,
    required this.channelName,
    required this.count,
    required this.receivableAmount,
    required this.refundAmount,
    required this.netAmount,
    required this.variance,
  });

  final String channel;
  final String channelName;
  final int count;
  final double receivableAmount;
  final double refundAmount;
  final double netAmount;
  final double variance;

  bool get hasVariance => variance.abs() > 0.001;

  factory DailyChannelDetail.fromMap(Map<String, dynamic> map) {
    final channel = (map['channel'] ?? map['code'] ?? map['method'] ?? map['channel_code'] ?? '').toString();
    final name = (map['channel_name'] ?? map['label'] ?? map['name'] ?? DailyCloseContext._resolveChannelLabel(channel)).toString();
    final count = DailyCloseContext._asInt(
      map['count'] ?? map['order_count'] ?? map['transaction_count'] ?? map['success_count'] ?? 0,
    );
    final rawRefund = map['refund_amount'];
    final refundAmount = rawRefund != null
        ? DailyCloseContext._asDouble(rawRefund)
        : (map['refund_amount_fen'] != null
            ? DailyCloseContext._asDouble(map['refund_amount_fen']) / 100.0
            : 0.0);
    final rawNet = map['net_amount'];
    final hasNetFen = map['net_amount_fen'] != null;
    final rawReceivable = map['receivable_amount'] ?? map['gross_amount'] ?? map['amount'];
    final hasGrossFen = map['gross_amount_fen'] != null;

    double netAmount;
    if (rawNet != null) {
      netAmount = DailyCloseContext._asDouble(rawNet);
    } else if (hasNetFen) {
      netAmount = DailyCloseContext._asDouble(map['net_amount_fen']) / 100.0;
    } else if (rawReceivable != null) {
      netAmount = DailyCloseContext._asDouble(rawReceivable) - refundAmount;
    } else if (hasGrossFen) {
      netAmount = (DailyCloseContext._asDouble(map['gross_amount_fen']) / 100.0) - refundAmount;
    } else {
      netAmount = 0.0;
    }

    double receivableAmount;
    if (rawReceivable != null) {
      receivableAmount = DailyCloseContext._asDouble(rawReceivable);
    } else if (hasGrossFen) {
      receivableAmount = DailyCloseContext._asDouble(map['gross_amount_fen']) / 100.0;
    } else {
      receivableAmount = netAmount + refundAmount;
    }

    final rawVariance = map['variance'] ?? map['cash_variance'];
    final variance = rawVariance != null
        ? DailyCloseContext._asDouble(rawVariance)
        : (map['variance_fen'] != null
            ? DailyCloseContext._asDouble(map['variance_fen']) / 100.0
            : 0.0);

    return DailyChannelDetail(
      channel: channel,
      channelName: name,
      count: count,
      receivableAmount: receivableAmount,
      refundAmount: refundAmount,
      netAmount: netAmount,
      variance: variance,
    );
  }
}

class DailyBlocker {
  const DailyBlocker({
    required this.code,
    required this.message,
    this.count = 1,
  });

  final String code;
  final String message;
  final int count;

  factory DailyBlocker.fromMap(Map<String, dynamic> map) {
    return DailyBlocker(
      code: (map['code'] ?? '').toString(),
      message: (map['message'] ?? '未完成结算阻断项').toString(),
      count: DailyCloseContext._asInt(map['count'] ?? 1),
    );
  }
}

class DailyVerificationCheck {
  const DailyVerificationCheck({
    required this.code,
    required this.title,
    required this.formula,
    required this.leftYuan,
    required this.rightYuan,
    required this.diffYuan,
    required this.passed,
    required this.detail,
  });

  final String code;
  final String title;
  final String formula;
  final double leftYuan;
  final double rightYuan;
  final double diffYuan;
  final bool passed;
  final String detail;

  factory DailyVerificationCheck.fromMap(Map<String, dynamic> map) {
    return DailyVerificationCheck(
      code: (map['code'] ?? '').toString(),
      title: (map['title'] ?? '').toString(),
      formula: (map['formula'] ?? '').toString(),
      leftYuan: DailyCloseContext._asDouble(map['left_fen'] ?? 0) / 100.0,
      rightYuan: DailyCloseContext._asDouble(map['right_fen'] ?? 0) / 100.0,
      diffYuan: DailyCloseContext._asDouble(map['diff_fen'] ?? 0) / 100.0,
      passed: map['passed'] == true,
      detail: (map['detail'] ?? '').toString(),
    );
  }
}

class DailyUnlinkedLedgerFact {
  const DailyUnlinkedLedgerFact({
    required this.ledgerNo,
    required this.orderNo,
    required this.amountYuan,
    required this.reason,
  });

  final String ledgerNo;
  final String orderNo;
  final double amountYuan;
  final String reason;

  factory DailyUnlinkedLedgerFact.fromMap(Map<String, dynamic> map) {
    return DailyUnlinkedLedgerFact(
      ledgerNo: (map['ledger_no'] ?? map['ledger_id'] ?? '--').toString(),
      orderNo: (map['order_no'] ?? '--').toString(),
      amountYuan: DailyCloseContext._asDouble(map['amount_fen'] ?? 0) / 100.0,
      reason: (map['reason'] ?? 'NOT_IN_ELIGIBLE_SALES_WINDOW').toString(),
    );
  }
}

class DailyVerificationSummary {
  const DailyVerificationSummary({
    required this.allPassed,
    required this.passedCount,
    required this.failedCount,
    required this.channelSumYuan,
    required this.channelVsNetSalesDiffYuan,
    required this.unlinkedPaymentNetYuan,
    required this.checks,
    required this.unlinkedFacts,
  });

  final bool allPassed;
  final int passedCount;
  final int failedCount;
  final double channelSumYuan;
  final double channelVsNetSalesDiffYuan;
  final double unlinkedPaymentNetYuan;
  final List<DailyVerificationCheck> checks;
  final List<DailyUnlinkedLedgerFact> unlinkedFacts;

  factory DailyVerificationSummary.fromMap(Map<String, dynamic> map) {
    final checks = (map['checks'] is List)
        ? (map['checks'] as List)
            .whereType<Map>()
            .map((e) => DailyVerificationCheck.fromMap(e.cast<String, dynamic>()))
            .toList(growable: false)
        : const <DailyVerificationCheck>[];
    final facts = (map['unlinked_payment_facts'] is List)
        ? (map['unlinked_payment_facts'] as List)
            .whereType<Map>()
            .map((e) => DailyUnlinkedLedgerFact.fromMap(e.cast<String, dynamic>()))
            .toList(growable: false)
        : const <DailyUnlinkedLedgerFact>[];
    final passedCount = DailyCloseContext._asInt(
      map['passed_count'] ?? checks.where((c) => c.passed).length,
    );
    final failedCount = DailyCloseContext._asInt(
      map['failed_count'] ?? checks.where((c) => !c.passed).length,
    );
    return DailyVerificationSummary(
      allPassed: map['all_passed'] == true && failedCount == 0,
      passedCount: passedCount,
      failedCount: failedCount,
      channelSumYuan: DailyCloseContext._asDouble(map['channel_sum_fen'] ?? 0) / 100.0,
      channelVsNetSalesDiffYuan:
          DailyCloseContext._asDouble(map['channel_vs_net_sales_diff_fen'] ?? 0) / 100.0,
      unlinkedPaymentNetYuan:
          DailyCloseContext._asDouble(map['unlinked_payment_net_fen'] ?? 0) / 100.0,
      checks: checks,
      unlinkedFacts: facts,
    );
  }

  factory DailyVerificationSummary.buildClientFallback({
    required double grossSales,
    required double discountAmount,
    required double refundAmount,
    required double netSales,
    required double channelSum,
    required double cashVariance,
    required double? totalCollections,
    required double paymentLedgerNet,
    required double rechargePrincipal,
    required double receivableCollected,
    required double receivableCharged,
    required Map<String, dynamic> bridgeRaw,
  }) {
    final hasBridge = bridgeRaw.isNotEmpty &&
        bridgeRaw['status']?.toString() != 'NOT_RECORDED';
    final unlinkedNet = hasBridge
        ? DailyCloseContext._asDouble(bridgeRaw['unlinked_payment_net_fen'] ?? 0) / 100.0
        : (channelSum - netSales);
    final facts = (bridgeRaw['unlinked_payment_facts'] is List)
        ? (bridgeRaw['unlinked_payment_facts'] as List)
            .whereType<Map>()
            .map((e) => DailyUnlinkedLedgerFact.fromMap(e.cast<String, dynamic>()))
            .toList(growable: false)
        : const <DailyUnlinkedLedgerFact>[];

    final salesLeft = grossSales - discountAmount - refundAmount;
    final salesDiff = salesLeft - netSales;
    final chDiff = channelSum - (hasBridge ? (paymentLedgerNet + receivableCharged) : netSales);
    final expectedColl = paymentLedgerNet + rechargePrincipal + receivableCollected;
    final collDiff = totalCollections != null ? (totalCollections - expectedColl) : 0.0;

    final checks = <DailyVerificationCheck>[
      DailyVerificationCheck(
        code: 'SALES_IDENTITY',
        title: '销售恒等式',
        formula: '理论销售总额 - 商家折扣 - 退款金额 = 订单净销售额',
        leftYuan: salesLeft,
        rightYuan: netSales,
        diffYuan: salesDiff,
        passed: salesDiff.abs() <= 0.009,
        detail: salesDiff.abs() <= 0.009 ? '销售各项加减恒等' : '销售原额与净销售额存在差额',
      ),
      DailyVerificationCheck(
        code: 'CHANNELS_VS_NET_SALES',
        title: '渠道合计与订单净销互验',
        formula: '∑各渠道实收净额 = 订单净销售额（无孤立流水）',
        leftYuan: channelSum,
        rightYuan: netSales,
        diffYuan: channelSum - netSales,
        passed: (channelSum - netSales).abs() <= 0.009 && unlinkedNet.abs() <= 0.009,
        detail: (channelSum - netSales).abs() <= 0.009
            ? '渠道合计与订单净销售额一致'
            : '渠道合计与订单净销售额存在差额 ¥${(channelSum - netSales).toStringAsFixed(2)}',
      ),
      DailyVerificationCheck(
        code: 'COLLECTIONS_AND_DRAWER',
        title: '总收款与钱箱平账',
        formula: '当日总收款 = 支付台账 + 会员充值 + 挂账回款，钱箱差异 = 0',
        leftYuan: totalCollections ?? expectedColl,
        rightYuan: expectedColl,
        diffYuan: collDiff.abs() > 0.009 ? collDiff : cashVariance,
        passed: collDiff.abs() <= 0.009 && cashVariance.abs() <= 0.009 && chDiff.abs() <= 0.009,
        detail: cashVariance.abs() <= 0.009 ? '总收款与钱箱盘点平账' : '物理钱箱存在长短款差异',
      ),
    ];
    final passed = checks.where((c) => c.passed).length;
    final failed = checks.length - passed;
    return DailyVerificationSummary(
      allPassed: failed == 0,
      passedCount: passed,
      failedCount: failed,
      channelSumYuan: channelSum,
      channelVsNetSalesDiffYuan: channelSum - netSales,
      unlinkedPaymentNetYuan: unlinkedNet,
      checks: checks,
      unlinkedFacts: facts,
    );
  }
}
