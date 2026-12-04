import 'dart:math';

import '../../../core/admin_api_client.dart';
import '../../../core/api_contract.dart';
import '../../../core/cashier_operation_audit.dart';
import '../domain/cashier_member.dart';
import 'cashier_member_repository.dart';

class RealCashierMemberRepository implements CashierMemberRepository {
  const RealCashierMemberRepository(this.client);

  final AdminApiClient client;

  @override
  Future<CashierMemberProfile> loadProfile(String phone) async {
    try {
      final data = await client.get(
        memberProfileEndpoint,
        query: {'phone': phone},
      );
      if (data is! Map) throw const MemberNotFoundException();
      return CashierMemberProfile.fromJson(data.cast<String, Object?>());
    } on ApiException catch (error) {
      if (_looksMissing(error.message))
        throw MemberNotFoundException(error.message);
      rethrow;
    } on FormatException {
      throw const MemberNotFoundException();
    }
  }

  @override
  Future<List<MemberConsumptionRecord>> loadConsumption(String phone) async {
    final data = await client.get(
      memberConsumptionEndpoint,
      query: {'phone': phone},
    );
    return objectList(
      data,
    ).map(MemberConsumptionRecord.fromJson).toList(growable: false);
  }

  @override
  Future<MemberConsumptionDetail> loadConsumptionDetail(
    MemberConsumptionRecord record,
  ) async {
    final data = await client.get(
      orderDetailEndpoint,
      query: {'id': record.id},
    );
    final lines = objectList(
      data,
    ).map(MemberConsumptionLine.fromJson).toList(growable: false);
    return MemberConsumptionDetail(record: record, lines: lines);
  }

  @override
  Future<List<MemberRechargeRecord>> loadRecharges(String phone) async {
    final data = await client.get(
      memberRechargeListEndpoint,
      query: {'phone': phone, 'page': 1, 'pageSize': 100},
    );
    return objectList(
      data,
    ).map(MemberRechargeRecord.fromJson).toList(growable: false);
  }

  @override
  Future<MemberRechargeResult> recharge({
    required String phone,
    required double amount,
    required double giftAmount,
    String paymentMethod = 'CASH',
    String? idempotencyKey,
    String? remark,
    String? approvalToken,
  }) async {
    if (!amount.isFinite || amount < 50 || amount > 50000) {
      throw ArgumentError.value(amount, 'amount', '充值本金须在 50～50000 元之间');
    }
    if (!giftAmount.isFinite || giftAmount < 0 || giftAmount > 50000) {
      throw ArgumentError.value(
        giftAmount,
        'giftAmount',
        '赠送金额须在 0～50000 元之间',
      );
    }
    const allowedMethods = {'CASH', 'WECHAT', 'ALIPAY', 'CARD', 'OTHER'};
    final normalizedMethod = paymentMethod.trim().toUpperCase();
    final safeMethod = allowedMethods.contains(normalizedMethod)
        ? normalizedMethod
        : 'CASH';
    final rawKey = idempotencyKey?.trim();
    final effectiveKey = (rawKey != null && rawKey.isNotEmpty)
        ? (rawKey.length > 64 ? rawKey.substring(0, 64) : rawKey)
        : 'pos-rch-${DateTime.now().microsecondsSinceEpoch}-${Random().nextInt(999999).toString().padLeft(6, '0')}';
    final trimmedRemark = remark?.trim();
    final trimmedApproval = approvalToken?.trim();
    final data = await client.post(
      memberRechargeCreateEndpoint,
      body: {
        'phone': phone,
        'amount': amount,
        'gift_amount': giftAmount,
        'payment_method': safeMethod,
        'idempotency_key': effectiveKey,
        if (trimmedRemark != null && trimmedRemark.isNotEmpty)
          'remark': trimmedRemark,
        if (trimmedApproval != null && trimmedApproval.isNotEmpty)
          'approvalToken': trimmedApproval,
      },
    );
    final result = MemberRechargeResult.fromJson(data);
    CashierOperationAuditStore.instance.record(
      CashierOperationAuditDraft(
        module: 'member',
        action: 'recharge',
        result: 'success',
        targetType: 'member',
        targetId: phone,
        amountFen: ((amount + giftAmount) * 100).round(),
        detail: {
          'amount': amount,
          'gift_amount': giftAmount,
          'payment_method': safeMethod,
          'idempotency_key': effectiveKey,
        },
      ),
    );
    return result;
  }

  @override
  Future<void> bindOrder({required int orderId, required String phone}) async {
    await client.post(
      orderReassignOpenidByPhoneEndpoint,
      body: {'id': orderId, 'phone': phone},
    );
    CashierOperationAuditStore.instance.record(
      CashierOperationAuditDraft(
        module: 'member',
        action: 'bind',
        result: 'success',
        targetType: 'order',
        targetId: '$orderId',
        detail: {'phone': phone},
      ),
    );
  }

  @override
  Future<PagedCashierMembers> loadMembers({
    required int page,
    int pageSize = 20,
    String query = '',
    String phone = '',
  }) async {
    final data = await client.post(
      getUserInfoEndpoint,
      body: {
        'pageNum': page,
        'pageSize': pageSize,
        'includeStats': false,
        if (query.trim().isNotEmpty) 'query': query.trim(),
        if (phone.trim().isNotEmpty) 'phone': phone.trim(),
      },
    );
    final rows = objectList(
      data,
    ).map(CashierMemberRow.fromJson).toList(growable: false);
    final total = totalFrom(data, rows.length);
    return PagedCashierMembers(rows: rows, total: total);
  }

  @override
  Future<CashierMemberStats> loadStats() async {
    final data = await client.get(memberStatsEndpoint);
    if (data is! Map) return const CashierMemberStats();
    return CashierMemberStats.fromJson(data.cast<String, Object?>());
  }

  @override
  Future<PagedRechargeLogs> loadRechargeLogs({
    int page = 1,
    int pageSize = 20,
    String phone = '',
    String startTime = '',
    String endTime = '',
  }) async {
    final query = <String, Object?>{
      'page': page,
      'pageSize': pageSize,
      if (phone.trim().isNotEmpty) 'phone': phone.trim(),
      if (startTime.trim().isNotEmpty) 'createdStart': startTime.trim(),
      if (endTime.trim().isNotEmpty) 'createdEnd': endTime.trim(),
    };
    final data = await client.get(memberRechargeListEndpoint, query: query);
    final rows = objectList(
      data,
    ).map(RechargeLogRow.fromJson).toList(growable: false);
    final total = totalFrom(data, rows.length);
    return PagedRechargeLogs(rows: rows, total: total);
  }

  @override
  Future<List<CashierCoupon>> loadCoupons() async {
    final data = await client.get(couponListEndpoint);
    return objectList(data).map(CashierCoupon.fromJson).toList(growable: false);
  }

  @override
  Future<int> batchSendCoupon({required int couponId}) async {
    final data = await client.post(
      couponBatchSendEndpoint,
      body: {'couponId': couponId},
    );
    if (data is! Map) return 0;
    final granted = data['grantedCount'] ?? data['granted_count'] ?? 0;
    return granted is num
        ? granted.toInt()
        : int.tryParse(granted.toString()) ?? 0;
  }

  @override
  Future<void> grantCouponToMember({
    required int couponId,
    required String phone,
    String? openid,
  }) async {
    await client.post(
      couponUserCouponGrantEndpoint,
      body: {
        'couponId': couponId,
        if (phone.trim().isNotEmpty) 'phone': phone.trim(),
        if (openid != null && openid.trim().isNotEmpty) 'openid': openid.trim(),
      },
    );
    CashierOperationAuditStore.instance.record(CashierOperationAuditDraft(
      module: 'member',
      action: 'grant_coupon',
      result: 'success',
      targetType: 'member',
      targetId: phone.trim().isNotEmpty ? phone.trim() : (openid ?? ''),
      detail: {'couponId': couponId},
    ));
  }

  @override
  Future<List<CashierUserCoupon>> loadMemberCoupons({
    required String openid,
  }) async {
    final cleanOpenid = openid.trim();
    if (cleanOpenid.isEmpty) return const [];
    final data = await client.get(
      couponUserCouponListEndpoint,
      query: {'openid': cleanOpenid, 'page': 1, 'pageSize': 100},
    );
    return objectList(data)
        .map(CashierUserCoupon.fromJson)
        .toList(growable: false);
  }

  @override
  Future<List<CashierPersonaTag>> loadPersonaTags({
    String? phone,
    int? memberId,
  }) async {
    final query = <String, Object?>{
      if (phone != null && phone.trim().isNotEmpty) 'phone': phone.trim(),
      if (memberId != null) 'memberId': memberId,
    };
    try {
      final response = await client.get(
        memberPersonaTagsEndpoint,
        query: query,
      );
      if (response is Map) {
        final data = response['data'] is Map
            ? response['data'] as Map
            : response;
        final rawTags = data['tags'];
        if (rawTags is Iterable) {
          return rawTags
              .whereType<Map>()
              .map((t) => CashierPersonaTag.fromJson(t.cast<String, Object?>()))
              .toList(growable: false);
        }
      }
    } catch (_) {}
    return const [];
  }

  @override
  Future<List<DuplicateMemberGroup>> loadDuplicates() async {
    final response = await client.get(memberDuplicatesEndpoint);
    final data = response is Map ? response['data'] : response;
    if (data is! List) throw const FormatException('重复会员响应格式异常');
    return data
        .map((raw) {
          final group = _governanceMap(raw);
          _governanceNumber(group, 'duplicateCount', integer: true);
          _governanceNumber(group, 'totalBalance');
          _governanceNumber(group, 'totalPoints', integer: true);
          if (group['phone'] is! String ||
              (group['phone'] as String).isEmpty ||
              group['accounts'] is! List) {
            throw const FormatException('重复会员分组格式异常');
          }
          final accounts = group['accounts'] as List;
          if (accounts.length < 2 || group['duplicateCount'] != accounts.length)
            throw const FormatException('重复会员数量异常');
          final ids = <num>{};
          num balanceTotal = 0;
          num pointsTotal = 0;
          for (final rawAccount in accounts) {
            final account = _governanceMap(rawAccount);
            _validateGovernanceAccount(account, ids);
            final balance = account['balance'] as num;
            balanceTotal += balance;
            pointsTotal += account['points'] as num;
          }
          if ((balanceTotal - (group['totalBalance'] as num)).abs() > 0.005 ||
              pointsTotal != group['totalPoints'])
            throw const FormatException('重复会员汇总不一致');
          return DuplicateMemberGroup.fromJson(group);
        })
        .toList(growable: false);
  }

  @override
  Future<MemberMergeResult> mergeMembers({
    required int primaryUserId,
    required int secondaryUserId,
    String reason = '管理员手动合并',
  }) async {
    if (primaryUserId <= 0 ||
        secondaryUserId <= 0 ||
        primaryUserId == secondaryUserId)
      throw const FormatException('主次账号标识异常');
    final response = await client.post(
      memberMergeEndpoint,
      body: {
        'primaryUserId': primaryUserId,
        'secondaryUserId': secondaryUserId,
        'reason': reason,
      },
    );
    final data = _governanceMap(
      response is Map && response['data'] is Map ? response['data'] : response,
    );
    if (_governanceNumber(data, 'primaryUserId', integer: true) !=
            primaryUserId ||
        _governanceNumber(data, 'secondaryUserId', integer: true) !=
            secondaryUserId)
      throw const FormatException('合并结果账号不匹配');
    for (final key in [
      'mergedTotalBalance',
      'mergedPrincipalBalance',
      'mergedGiftBalance',
    ]) {
      _governanceNumber(data, key);
    }
    for (final key in [
      'mergedPoints',
      'transferredCouponsCount',
      'transferredOrdersCount',
    ]) {
      _governanceNumber(data, key, integer: true);
    }
    if (!_consistentGovernanceBalance(
      data['mergedTotalBalance'] as num,
      data['mergedPrincipalBalance'] as num,
      data['mergedGiftBalance'] as num,
    )) {
      throw const FormatException('合并结果分账金额不一致');
    }
    if (data['phone'] is! String ||
        data['message'] is! String ||
        (data['message'] as String).isEmpty)
      throw const FormatException('合并结果格式异常');
    return MemberMergeResult.fromJson(data);
  }

  @override
  Future<int> mergeAllDuplicates() async {
    final response = _governanceMap(
      await client.post(memberMergeAllDuplicatesEndpoint),
    );
    final data = response['data'] is Map
        ? _governanceMap(response['data'])
        : response;
    return _governanceNumber(data, 'mergedGroupsCount', integer: true).toInt();
  }
}

bool _looksMissing(String message) {
  final text = message.toLowerCase();
  return text.contains('不存在') ||
      text.contains('未找到') ||
      text.contains('not found');
}

Map<String, dynamic> _governanceMap(Object? value) {
  if (value is! Map) throw const FormatException('会员治理响应格式异常');
  return Map<String, dynamic>.from(value);
}

num _governanceNumber(
  Map<String, dynamic> data,
  String key, {
  bool integer = false,
}) {
  final value = data[key];
  if (value is! num ||
      !value.isFinite ||
      value < 0 ||
      (integer && value != value.roundToDouble())) {
    throw FormatException('会员治理字段异常: $key');
  }
  return value;
}

void _validateGovernanceAccount(Map<String, dynamic> account, Set<num> ids) {
  final id = _governanceNumber(account, 'id', integer: true);
  if (id <= 0 || !ids.add(id)) throw const FormatException('重复会员标识异常');
  _governanceNumber(account, 'balance');
  account['points'] ??= 0;
  _governanceNumber(account, 'points', integer: true);
  account['principal_balance'] ??= account['principalBalance'];
  account['gift_balance'] ??= account['giftBalance'];
  _governanceNumber(account, 'principal_balance');
  _governanceNumber(account, 'gift_balance');
  final balance = _governanceNumber(account, 'balance');
  if (!_consistentGovernanceBalance(
    balance,
    account['principal_balance'] as num,
    account['gift_balance'] as num,
  ))
    throw const FormatException('会员分账金额不一致');
}

// One rounding tolerance for duplicate-account and completed-merge splits.
bool _consistentGovernanceBalance(num total, num principal, num gift) =>
    (total - principal - gift).abs() <= 0.005;
