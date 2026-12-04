import 'package:flutter/foundation.dart';
import 'daily_report.dart';

/// POS 营业概况 · 领域模型集合
/// 严格对应客如云/OnPOS 实拍口径与商业等式守恒
/// 真实后端数据直出，零 mock 数据

double _d(Object? v, [double def = 0.0]) =>
    v is num ? v.toDouble() : double.tryParse('$v') ?? def;
int _i(Object? v, [int def = 0]) =>
    v is num ? v.toInt() : int.tryParse('$v') ?? def;
String _s(Object? v, [String def = '']) => v != null ? '$v' : def;

@immutable
class BusinessOverviewReport {
  const BusinessOverviewReport({
    required this.metadata,
    required this.revenue,
    required this.unsettled,
    required this.operationalKpis,
    required this.discounts,
    required this.dishSales,
    required this.reconciliation,
    required this.member,
    this.rawPrintableText,
    this.unavailable = const {},
  });

  final DailyReportMetadata metadata;
  final RevenueCardData revenue;
  final UnsettledRevenueData unsettled;
  final OperationalKpisData operationalKpis;
  final List<DiscountDetailItem> discounts;
  final DishSalesOverviewData dishSales;
  final ReconciliationOverviewData reconciliation;
  final MemberOverviewData member;
  final String? rawPrintableText;
  final Set<String> unavailable;

  bool available(String field) => !unavailable.contains(field);

  factory BusinessOverviewReport.fromJson(Map<String, dynamic> json) {
    final data = json['overview'] is Map
        ? (json['overview'] as Map).cast<String, dynamic>()
        : (json['data'] is Map
            ? (json['data'] as Map).cast<String, dynamic>()
            : json);
    final meta = data['metadata'] is Map
        ? (data['metadata'] as Map).cast<String, dynamic>()
        : <String, dynamic>{};
    final revenue = data['revenue'];
    final kpis = data['operationalKpis'];
    final reconciliation = data['reconciliation'];
    final blocked = data['unavailable'];
    final unavailable = <String>{
      if (blocked is List) ...blocked.whereType<String>(),
      for (final field in ['unsettled', 'discounts', 'dishSales', 'member', 'printableText'])
        if (data[field] == null) field,
      if (revenue is! Map || revenue['storedConsume'] == null) 'revenue.storedConsume',
      if (revenue is! Map || revenue['receivableAmount'] == null) 'revenue.receivableAmount',
      if (revenue is! Map || revenue['discountRate'] == null) 'revenue.discountRate',
      if (kpis is! Map || kpis['avgOrderAmount'] == null) 'operationalKpis.avgOrderAmount',
      if (kpis is! Map || kpis['avgTableAmount'] == null) 'operationalKpis.avgTableAmount',
      if (kpis is! Map || kpis['tableTurnoverRate'] == null) 'operationalKpis.tableTurnoverRate',
      if (kpis is! Map || kpis['dinerCount'] == null) 'operationalKpis.dinerCount',
      if (kpis is! Map || kpis['serviceFee'] == null) 'operationalKpis.serviceFee',
      for (final field in ['totalCollections', 'bizCollections', 'memberRechargeCollections',
        'receivableRepayCollections', 'depositCollections', 'giftCardCollections', 'channelGroups'])
        if (reconciliation is! Map || reconciliation[field] == null) 'reconciliation.$field',
    };
    return BusinessOverviewReport(
      metadata: DailyReportMetadata.fromJson(meta),
      unavailable: Set.unmodifiable(unavailable),
      revenue: RevenueCardData.fromJson(
        (data['revenue'] as Map?)?.cast<String, dynamic>() ?? const {},
      ),
      unsettled: UnsettledRevenueData.fromJson(
        (data['unsettled'] as Map?)?.cast<String, dynamic>() ?? const {},
      ),
      operationalKpis: OperationalKpisData.fromJson(
        (data['operationalKpis'] as Map?)?.cast<String, dynamic>() ?? const {},
      ),
      discounts: (data['discounts'] as List?)
              ?.whereType<Map>()
              .map((e) => DiscountDetailItem.fromJson(e.cast<String, dynamic>()))
              .toList() ??
          const [],
      dishSales: DishSalesOverviewData.fromJson(
        (data['dishSales'] as Map?)?.cast<String, dynamic>() ?? const {},
      ),
      reconciliation: ReconciliationOverviewData.fromJson(
        (data['reconciliation'] as Map?)?.cast<String, dynamic>() ?? const {},
      ),
      member: MemberOverviewData.fromJson(
        (data['member'] as Map?)?.cast<String, dynamic>() ?? const {},
      ),
      rawPrintableText: data['printableText'] as String?,
    );
  }
}

/// Tab 1: 核心营收卡片数据
@immutable
class RevenueCardData {
  const RevenueCardData({
    required this.revenue,
    required this.grossTotal,
    required this.discountTotal,
    required this.discountRate,
    required this.orderCount,
    required this.storedConsume,
    required this.receivableAmount,
  });

  /// 营业收入（实收净额）
  final double revenue;

  /// 营业总额（流水/应收）
  final double grossTotal;

  /// 优惠金额（总抵扣）
  final double discountTotal;

  /// 优惠占比（百分比字符串，如 "5.74%"）
  final String discountRate;

  /// 订单笔数
  final int orderCount;

  /// 其中：储值消费金额
  final double storedConsume;

  /// 其中：企业挂账金额
  final double receivableAmount;

  factory RevenueCardData.fromJson(Map<String, dynamic> json) {
    return RevenueCardData(
      revenue: _d(json['revenue']),
      grossTotal: _d(json['grossTotal']),
      discountTotal: _d(json['discountTotal']),
      discountRate: _s(json['discountRate'], '0.00%'),
      orderCount: _i(json['orderCount']),
      storedConsume: _d(json['storedConsume']),
      receivableAmount: _d(json['receivableAmount']),
    );
  }
}

/// Tab 1: 未结账收入卡片数据
@immutable
class UnsettledRevenueData {
  const UnsettledRevenueData({
    required this.unsettledTotal,
    required this.unsettledGross,
    required this.unsettledDiscount,
    required this.unsettledOrders,
    required this.dineInPersons,
    required this.activeTables,
    required this.totalTables,
  });

  final double unsettledTotal;
  final double unsettledGross;
  final double unsettledDiscount;
  final int unsettledOrders;
  final int dineInPersons;
  final int activeTables;
  final int totalTables;

  String get tableRatioText => '$activeTables / $totalTables';

  factory UnsettledRevenueData.fromJson(Map<String, dynamic> json) {
    return UnsettledRevenueData(
      unsettledTotal: _d(json['unsettledTotal']),
      unsettledGross: _d(json['unsettledGross']),
      unsettledDiscount: _d(json['unsettledDiscount']),
      unsettledOrders: _i(json['unsettledOrders']),
      dineInPersons: _i(json['dineInPersons']),
      activeTables: _i(json['activeTables']),
      totalTables: _i(json['totalTables']),
    );
  }
}

/// Tab 1: 营业指标数据（支持堂食/外带/外卖）
@immutable
class OperationalKpisData {
  const OperationalKpisData({
    required this.avgOrderAmount,
    required this.avgTableAmount,
    required this.tableTurnoverRate,
    required this.dinerCount,
    required this.refundAmount,
    required this.serviceFee,
  });

  final double avgOrderAmount;
  final double avgTableAmount;
  final double tableTurnoverRate;
  final int dinerCount;
  final double refundAmount;
  final double serviceFee;

  factory OperationalKpisData.fromJson(Map<String, dynamic> json) {
    return OperationalKpisData(
      avgOrderAmount: _d(json['avgOrderAmount']),
      avgTableAmount: _d(json['avgTableAmount']),
      tableTurnoverRate: _d(json['tableTurnoverRate']),
      dinerCount: _i(json['dinerCount']),
      refundAmount: _d(json['refundAmount']),
      serviceFee: _d(json['serviceFee']),
    );
  }
}

/// Tab 1: 优惠明细项
@immutable
class DiscountDetailItem {
  const DiscountDetailItem({
    required this.name,
    required this.count,
    required this.amount,
    required this.percentage,
  });

  final String name;
  final int count;
  final double amount;
  final String percentage;

  factory DiscountDetailItem.fromJson(Map<String, dynamic> json) {
    return DiscountDetailItem(
      name: _s(json['name'], '优惠明细'),
      count: _i(json['count']),
      amount: _d(json['amount']),
      percentage: _s(json['percentage'], '0.0%'),
    );
  }
}

/// Tab 2: 菜品销售概况
@immutable
class DishSalesOverviewData {
  const DishSalesOverviewData({
    required this.soldQuantity,
    required this.dishRevenue,
    required this.dishDiscountAmount,
    required this.dishSalesAmount,
    required this.refundQuantity,
    required this.refundAmount,
    required this.giftQuantity,
    required this.giftAmount,
    required this.grossRevenue,
    required this.otherRevenueDiff,
    required this.majorCategories,
    required this.middleCategories,
  });

  /// 菜品销售数量（含赠送，已减退菜）
  final int soldQuantity;

  /// 菜品收入（菜品优惠后的实收）
  final double dishRevenue;

  /// 菜品优惠金额（含手动折扣和促销活动）
  final double dishDiscountAmount;

  /// 菜品销售金额（菜品原价，已减退菜）
  final double dishSalesAmount;

  /// 退菜数量
  final int refundQuantity;

  /// 退菜金额（按原价统计）
  final double refundAmount;

  /// 赠菜数量
  final int giftQuantity;

  /// 赠菜金额（按原价统计）
  final double giftAmount;

  /// 汇总指标：营业额
  final double grossRevenue;

  /// 差额（包装/茶位/服务费等）
  final double otherRevenueDiff;

  /// 菜品大类排行榜
  final List<CategoryRankItem> majorCategories;

  /// 菜品中类排行榜
  final List<CategoryRankItem> middleCategories;

  factory DishSalesOverviewData.fromJson(Map<String, dynamic> json) {
    final majors = (json['majorCategories'] as List?)
            ?.whereType<Map>()
            .map((e) => CategoryRankItem.fromJson(e.cast<String, dynamic>()))
            .toList() ??
        const [];
    final middles = (json['middleCategories'] as List?)
            ?.whereType<Map>()
            .map((e) => CategoryRankItem.fromJson(e.cast<String, dynamic>()))
            .toList() ??
        const [];
    return DishSalesOverviewData(
      soldQuantity: _i(json['soldQuantity']),
      dishRevenue: _d(json['dishRevenue']),
      dishDiscountAmount: _d(json['dishDiscountAmount']),
      dishSalesAmount: _d(json['dishSalesAmount']),
      refundQuantity: _i(json['refundQuantity']),
      refundAmount: _d(json['refundAmount']),
      giftQuantity: _i(json['giftQuantity']),
      giftAmount: _d(json['giftAmount']),
      grossRevenue: _d(json['grossRevenue']),
      otherRevenueDiff: _d(json['otherRevenueDiff']),
      majorCategories: majors,
      middleCategories: middles,
    );
  }
}

/// Tab 2: 菜品分类排行单项
@immutable
class CategoryRankItem {
  const CategoryRankItem({
    required this.rank,
    required this.name,
    required this.quantity,
    required this.amount,
    required this.revenue,
  });

  final int rank;
  final String name;
  final int quantity;
  final double amount;
  final double revenue;

  factory CategoryRankItem.fromJson(Map<String, dynamic> json) {
    return CategoryRankItem(
      rank: _i(json['rank'], 1),
      name: _s(json['name'], '其它'),
      quantity: _i(json['quantity']),
      amount: _d(json['amount']),
      revenue: _d(json['revenue']),
    );
  }
}

/// Tab 3: 收款对账概况
@immutable
class ReconciliationOverviewData {
  const ReconciliationOverviewData({
    required this.totalCollections,
    required this.bizCollections,
    required this.memberRechargeCollections,
    required this.receivableRepayCollections,
    required this.depositCollections,
    required this.giftCardCollections,
    required this.includeStoredBalance,
    required this.hasAnomaly,
    required this.channelGroups,
  });

  /// 总收款 (总收款=营业收款+会员充值收款+销账还款收款+订金收款+礼品卡收款)
  final double totalCollections;
  final double bizCollections;
  final double memberRechargeCollections;
  final double receivableRepayCollections;
  final double depositCollections;
  final double giftCardCollections;

  /// 是否计入会员卡储值消费/挂账等
  final bool includeStoredBalance;

  /// 是否有收款异常
  final bool hasAnomaly;

  /// 支付方式树形构成
  final List<PaymentChannelRow> channelGroups;

  factory ReconciliationOverviewData.fromJson(Map<String, dynamic> json) {
    final channels = (json['channelGroups'] as List?)
            ?.whereType<Map>()
            .map((e) => PaymentChannelRow.fromJson(e.cast<String, dynamic>()))
            .toList() ??
        const [];
    return ReconciliationOverviewData(
      totalCollections: _d(json['totalCollections']),
      bizCollections: _d(json['bizCollections']),
      memberRechargeCollections: _d(json['memberRechargeCollections']),
      receivableRepayCollections: _d(json['receivableRepayCollections']),
      depositCollections: _d(json['depositCollections']),
      giftCardCollections: _d(json['giftCardCollections']),
      includeStoredBalance: json['includeStoredBalance'] != false,
      hasAnomaly: json['hasAnomaly'] == true,
      channelGroups: channels,
    );
  }
}

/// Tab 3: 支付方式构成行
@immutable
class PaymentChannelRow {
  const PaymentChannelRow({
    required this.seq,
    required this.name,
    required this.totalAmount,
    required this.bizAmount,
    this.rechargeAmount,
    this.repayAmount,
    this.subChannels = const [],
  });

  final int seq;
  final String name;
  final double totalAmount;
  final double bizAmount;
  final double? rechargeAmount;
  final double? repayAmount;
  final List<PaymentChannelSubRow> subChannels;

  bool get hasChildren => subChannels.isNotEmpty;

  factory PaymentChannelRow.fromJson(Map<String, dynamic> json) {
    final subs = (json['subChannels'] as List?)
            ?.whereType<Map>()
            .map((e) => PaymentChannelSubRow.fromJson(e.cast<String, dynamic>()))
            .toList() ??
        const [];
    return PaymentChannelRow(
      seq: _i(json['seq'], 1),
      name: _s(json['name']),
      totalAmount: _d(json['totalAmount']),
      bizAmount: _d(json['bizAmount']),
      rechargeAmount: json['rechargeAmount'] != null ? _d(json['rechargeAmount']) : null,
      repayAmount: json['repayAmount'] != null ? _d(json['repayAmount']) : null,
      subChannels: subs,
    );
  }
}

@immutable
class PaymentChannelSubRow {
  const PaymentChannelSubRow({
    required this.name,
    required this.amount,
    required this.bizAmount,
    this.orderCount,
  });

  final String name;
  final double amount;
  final double bizAmount;
  final int? orderCount;

  factory PaymentChannelSubRow.fromJson(Map<String, dynamic> json) {
    return PaymentChannelSubRow(
      name: _s(json['name']),
      amount: _d(json['amount']),
      bizAmount: _d(json['bizAmount']),
      orderCount: json['orderCount'] != null ? _i(json['orderCount']) : null,
    );
  }
}

/// Tab 4: 会员数据概况
@immutable
class MemberOverviewData {
  const MemberOverviewData({
    required this.totalMembers,
    required this.newMembers,
    required this.rechargeTotal,
    required this.rechargePrincipal,
    required this.rechargeGift,
    required this.memberConsumption,
    required this.storedBalancePool,
    required this.activeBalanceMembers,
  });

  final int totalMembers;
  final int newMembers;
  final double rechargeTotal;
  final double rechargePrincipal;
  final double rechargeGift;
  final double memberConsumption;
  final double storedBalancePool;
  final int activeBalanceMembers;

  factory MemberOverviewData.fromJson(Map<String, dynamic> json) {
    return MemberOverviewData(
      totalMembers: _i(json['totalMembers']),
      newMembers: _i(json['newMembers']),
      rechargeTotal: _d(json['rechargeTotal']),
      rechargePrincipal: _d(json['rechargePrincipal']),
      rechargeGift: _d(json['rechargeGift']),
      memberConsumption: _d(json['memberConsumption']),
      storedBalancePool: _d(json['storedBalancePool']),
      activeBalanceMembers: _i(json['activeBalanceMembers']),
    );
  }
}
