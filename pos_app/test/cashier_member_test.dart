import 'dart:convert';

import 'package:pos_app/src/core/admin_api_client.dart';
import 'package:pos_app/src/features/cashier_member/data/cashier_member_repository.dart';
import 'package:pos_app/src/features/cashier_member/data/real_cashier_member_repository.dart';
import 'package:pos_app/src/features/cashier_member/domain/cashier_member.dart';
import 'package:pos_app/src/features/cashier_member/presentation/cashier_member_page.dart';
import 'package:pos_app/src/features/cashier_member/presentation/member_consumption_dialog.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fake_http_transport.dart';

void main() {
  group('CashierMember models', () {
    test('parses profile.user, metrics, and nested tags', () {
      final profile = CashierMemberProfile.fromJson({
        'profile': {
          'user': {
            'id': 7,
            'name': '王女士',
            'phone': '13800138000',
            'openid': 'wx-7',
            'user_type': 1,
            'birthday': '1990-01-02',
            'level': 2,
            'points': 88,
            'balance': 268.5,
          },
          'orderCount': 12,
          'totalAmount': 1234.56,
          'avgOrderValue': 102.88,
          'consume_amount': 2380.5,
          'last_consume_time': '2026-08-02 12:30:00',
          'invite_registered_count': 5,
          'available_coupon_count': 2,
          'basicTags': {'gender': '女', 'hasPhone': '是'},
          'behaviorTags': {'consumeFrequency': '每月2-3次'},
          'dishTags': {
            'preferredCategories': ['烤串类', '酒水饮料'],
          },
          'valueTier': '高价值会员（重点维护）',
        },
      });

      expect(profile.member.id, 7);
      expect(profile.member.level, 2);
      expect(profile.member.balance, 268.5);
      expect(profile.orderCount, 12);
      expect(profile.totalAmount, 1234.56);
      expect(profile.avgOrderValue, 102.88);
      expect(profile.consumeAmount, 2380.5);
      expect(profile.lastConsumeTime, '2026-08-02 12:30:00');
      expect(profile.inviteRegisteredCount, 5);
      expect(profile.availableCouponCount, 2);
      expect(
        profile.tags,
        containsAll(['女', '是', '每月2-3次', '烤串类', '高价值会员（重点维护）']),
      );
    });

    test('parses consumption and recharge record snake_case fields', () {
      final consumption = MemberConsumptionRecord.fromJson({
        'id': 2,
        'order_no': 'ORD-2',
        'sett_amount': 88.8,
        'pay_time': '2026-07-20 12:30:00',
        'table_number': 'A08',
        'payment_method': 'wechat',
        'dineInOrTakeOut': '堂食',
      });
      final recharge = MemberRechargeRecord.fromJson({
        'id': 3,
        'order_no': 'RCH-3',
        'recharge_amount': 100,
        'gift_amount': 10,
        'total_amount': 110,
        'channel': 'admin',
        'status': 'success',
        'created_at': '2026-07-20 13:00:00',
      });

      expect(consumption.orderNo, 'ORD-2');
      expect(consumption.amount, 88.8);
      expect(consumption.orderType, '堂食');
      expect(recharge.principalAmount, 100);
      expect(recharge.giftAmount, 10);
      expect(recharge.totalAmount, 110);
    });

    test('calculates historical net consumption from order amount fields', () {
      final consumption = MemberConsumptionRecord.fromJson({
        'id': 4,
        'order_no': 'ORD-4',
        'sett_amount': 100,
        'discount_amount': 10,
        'service_fee': 5,
        'refund_amount': 2,
        'pay_amount_gift': 3,
      });

      expect(consumption.amount, 90);
    });

    test('parses member row with level, balance and last consume time', () {
      final row = CashierMemberRow.fromJson({
        'id': 7,
        'name': '张晓雯',
        'phone': '13800138000',
        'level': 2,
        'user_type': 1,
        'points': 3200,
        'balance': 520.5,
        'consume_amount': 2380,
        'last_consume_time': '2026-08-02 12:30:00',
      });

      expect(row.id, 7);
      expect(row.name, '张晓雯');
      expect(row.level, 2);
      expect(row.points, 3200);
      expect(row.balance, 520.5);
      expect(row.consumeAmount, 2380);
      expect(row.lastConsumeTime, '2026-08-02 12:30:00');
    });

    test('parses member stats and coupon template', () {
      final stats = CashierMemberStats.fromJson({
        'memberCount': 1286,
        'todayNewCount': 12,
        'totalBalance': 86400,
        'totalPoints': 42860,
      });
      final coupon = CashierCoupon.fromJson({
        'id': 9,
        'coupon_name': '满100减20',
        'coupon_type': 'full_reduction',
        'discount_value': 20,
        'min_amount': 100,
        'end_time': '2026-09-30 23:59:59',
        'status': 1,
      });

      expect(stats.memberCount, 1286);
      expect(stats.todayNewCount, 12);
      expect(stats.totalBalance, 86400);
      expect(stats.totalPoints, 42860);
      expect(coupon.isUsable, isTrue);
      expect(coupon.summary, '满100减20');
    });

    test('masks phones and maps level labels to the design tiers', () {
      expect(maskedPhone('13800138000'), '138****8000');
      expect(maskedPhone('13800'), '13800');
      expect(memberLevelLabel(0), '普通会员');
      expect(memberLevelLabel(1), '白银会员');
      expect(memberLevelLabel(2), '黄金会员');
      expect(memberLevelLabel(3), '铂金会员');
      expect(memberLevelLabel(null), '—');
      expect(memberLevelLabel(99), '—');
    });
  });

  group('RealCashierMemberRepository', () {
    late FakeHttpTransport transport;
    late RealCashierMemberRepository repository;

    setUp(() {
      transport = FakeHttpTransport({
        'GET /admin/member/profile': jsonEncode({
          'code': 0,
          'profile': {
            'user': {
              'id': 7,
              'name': '王女士',
              'phone': '13800138000',
              'openid': 'wx-7',
              'level': 2,
              'points': 88,
              'balance': 268.5,
            },
            'orderCount': 12,
            'totalAmount': 1234.56,
            'avgOrderValue': 102.88,
            'valueTier': '高价值会员（重点维护）',
          },
        }),
        'GET /admin/member/consumption': jsonEncode({
          'code': 0,
          'list': [
            {
              'id': 2,
              'order_no': 'ORD-2',
              'sett_amount': 88.8,
              'dineInOrTakeOut': '堂食',
            },
          ],
        }),
        'GET /admin/orderDetail/list': jsonEncode({
          'code': 0,
          'data': {
            'orderDetailList': [
              {
                'id': 21,
                'name': '油边王',
                'quantity': '2',
                'unit': '份',
                'selectedSpicy': '微辣',
                'total_price': 30,
              },
            ],
          },
        }),
        'GET /admin/member/recharge/list': jsonEncode({
          'code': 0,
          'list': [
            {
              'id': 3,
              'order_no': 'RCH-3',
              'recharge_amount': 100,
              'gift_amount': 10,
              'total_amount': 110,
              'status': 'success',
            },
          ],
        }),
        'POST /admin/member/recharge': jsonEncode({
          'code': 0,
          'balance': 378.5,
        }),
        'POST /admin/order/reassignOpenidByPhone': jsonEncode({'code': 0}),
        'POST /admin/order/getUserInfo': jsonEncode({
          'code': 0,
          'user': [
            {
              'id': 7,
              'name': '张晓雯',
              'phone': '13800138000',
              'level': 2,
              'points': 3200,
              'balance': 520.5,
              'consume_amount': 2380,
              'last_consume_time': '2026-08-02 12:30:00',
            },
          ],
          'total': 25,
        }),
        'GET /admin/member/stats': jsonEncode({
          'code': 0,
          'memberCount': 1286,
          'todayNewCount': 12,
          'totalBalance': 86400,
          'totalPoints': 42860,
        }),
        'GET /admin/coupon/list': jsonEncode({
          'code': 0,
          'list': [
            {
              'id': 9,
              'coupon_name': '满100减20',
              'coupon_type': 'full_reduction',
              'discount_value': 20,
              'min_amount': 100,
              'end_time': '2026-09-30 23:59:59',
              'status': 1,
            },
          ],
          'total': 1,
        }),
        'POST /admin/coupon/batch-send': jsonEncode({
          'code': 0,
          'couponId': 9,
          'candidateUserCount': 1286,
          'openidReadyCount': 1200,
          'consumeMatchedCount': 1200,
          'targetUserCount': 1200,
          'grantedCount': 42,
        }),
      });
      repository = RealCashierMemberRepository(
        AdminApiClient(
          baseUrl: 'https://example.test',
          transport: transport,
          shopId: 9,
        ),
      );
    });

    test('loads profile and both histories using phone query', () async {
      final profile = await repository.loadProfile('13800138000');
      final consumption = await repository.loadConsumption('13800138000');
      final recharges = await repository.loadRecharges('13800138000');

      expect(profile.member.name, '王女士');
      expect(profile.member.level, 2);
      expect(consumption.single.orderNo, 'ORD-2');
      expect(recharges.single.orderNo, 'RCH-3');
      for (final request in transport.requests) {
        expect(request.uri.queryParameters['phone'], '13800138000');
        expect(request.uri.queryParameters, isNot(contains('openid')));
      }
    });

    test('loads the selected consumption order details by order id', () async {
      final record = (await repository.loadConsumption('13800138000')).single;

      final detail = await repository.loadConsumptionDetail(record);

      expect(detail.record.orderNo, 'ORD-2');
      expect(detail.lines.single.name, '油边王');
      expect(detail.lines.single.quantity, 2);
      expect(detail.lines.single.unitPrice, 15);
      final request = transport.requests.singleWhere(
        (item) => item.uri.path == '/admin/orderDetail/list',
      );
      expect(request.uri.queryParameters['id'], '2');
    });

    test('rejects principal below 50 without sending a request', () async {
      await expectLater(
        repository.recharge(phone: '13800138000', amount: 49.99, giftAmount: 0),
        throwsArgumentError,
      );

      expect(transport.requests, isEmpty);
    });

    test('posts exact recharge and order binding contract fields', () async {
      final result = await repository.recharge(
        phone: '13800138000',
        amount: 100,
        giftAmount: 10,
      );
      await repository.bindOrder(orderId: 42, phone: '13800138000');

      expect(result.newBalance, 378.5);
      expect(jsonDecode(transport.requests[0].body!), {
        'phone': '13800138000',
        'amount': 100.0,
        'gift_amount': 10.0,
      });
      expect(jsonDecode(transport.requests[1].body!), {
        'id': 42,
        'phone': '13800138000',
      });
    });

    test('loads paged member rows and total from getUserInfo', () async {
      final page = await repository.loadMembers(
        page: 1,
        pageSize: 20,
        query: '张',
      );

      expect(page.total, 25);
      expect(page.rows.single.name, '张晓雯');
      expect(page.rows.single.level, 2);
      expect(page.rows.single.lastConsumeTime, '2026-08-02 12:30:00');
      final request = transport.requests.single;
      expect(request.method, 'POST');
      expect(request.uri.path, '/admin/order/getUserInfo');
      expect(jsonDecode(request.body!), {
        'pageNum': 1,
        'pageSize': 20,
        'includeStats': false,
        'query': '张',
      });
    });

    test('loads member stats from /admin/member/stats', () async {
      final stats = await repository.loadStats();

      expect(stats.memberCount, 1286);
      expect(stats.todayNewCount, 12);
      expect(stats.totalBalance, 86400);
      expect(stats.totalPoints, 42860);
      final request = transport.requests.single;
      expect(request.method, 'GET');
      expect(request.uri.path, '/admin/member/stats');
    });

    test('loads coupons and batch-sends the selected coupon', () async {
      final coupons = await repository.loadCoupons();

      expect(coupons.single.id, 9);
      expect(coupons.single.name, '满100减20');
      expect(coupons.single.isUsable, isTrue);

      final granted = await repository.batchSendCoupon(couponId: 9);

      expect(granted, 42);
      final sendRequest = transport.requests.last;
      expect(sendRequest.method, 'POST');
      expect(sendRequest.uri.path, '/admin/coupon/batch-send');
      expect(jsonDecode(sendRequest.body!), {'couponId': 9});
    });
  });

  group('CashierMemberPage', () {
    testWidgets('initial state shows only lookup entry without global user list or stats', (
      tester,
    ) async {
      _useDesktopViewport(tester);
      final repository = _FakeMemberRepository();
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: CashierMemberPage(
              repository: repository,
              permissions: const {'coupon:manage', 'user:view'},
              canRecharge: true,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      // 未查询前不加载全量会员与统计，且顶部无冗余标题条栏
      expect(repository.loadMembersCalls, 0);
      expect(repository.loadStatsCalls, 0);
      expect(find.text('会员查询与服务'), findsNothing);
      expect(find.text('查询会员后开始操作'), findsOneWidget);
      expect(find.text('会员总数'), findsNothing);
      expect(find.text('张晓雯'), findsNothing);
      expect(find.text('李伟强'), findsNothing);
      expect(find.byKey(const Key('member-lookup-input')), findsOneWidget);
      expect(find.byKey(const Key('member-lookup-submit-btn')), findsOneWidget);
    });

    testWidgets('single match search unlocks member workspace with records and actions', (
      tester,
    ) async {
      _useDesktopViewport(tester);
      final repository = _FakeMemberRepository(singleMatch: true);
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: CashierMemberPage(
              repository: repository,
              permissions: const {'coupon:manage', 'user:view'},
              canRecharge: true,
              canBindOrder: true,
              currentOrderId: 42,
              currentOrderNo: 'ORD-42',
              currentTableNumber: 'A08',
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      await tester.enterText(
        find.byKey(const Key('member-lookup-input')),
        '13800138000',
      );
      await tester.tap(find.byKey(const Key('member-lookup-submit-btn')));
      await tester.pumpAndSettle();

      // 解锁会员信息卡与三大明细选项卡
      expect(find.text('王女士'), findsOneWidget);
      expect(find.text('黄金会员'), findsOneWidget);
      expect(find.text('¥268.50'), findsOneWidget);
      expect(find.text('消费记录 (1)'), findsOneWidget);
      expect(find.text('充值记录 (1)'), findsOneWidget);
      expect(find.text('持有优惠券 (1)'), findsOneWidget);
      expect(find.text('ORD-2'), findsOneWidget);

      // 切换至充值记录与持有优惠券 Tab
      await tester.tap(find.byKey(const Key('member-tab-recharge')));
      await tester.pumpAndSettle();
      expect(find.text('充值渠道'), findsOneWidget);
      expect(find.text('收银台'), findsOneWidget);
      expect(find.text('RCH-3'), findsOneWidget);

      await tester.tap(find.byKey(const Key('member-tab-coupons')));
      await tester.pumpAndSettle();
      expect(find.text('满100减20'), findsOneWidget);

      // 切换回消费记录并查看菜品明细
      await tester.tap(find.byKey(const Key('member-tab-consumption')));
      await tester.pumpAndSettle();
      await tester.tap(find.text('查看菜品明细'));
      await tester.pumpAndSettle();
      expect(repository.detailCalls, 1);
      expect(find.text('油边王'), findsOneWidget);
    });

    testWidgets('multi-match fuzzy search lets cashier pick one member then reset', (
      tester,
    ) async {
      _useDesktopViewport(tester);
      final repository = _FakeMemberRepository();
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: CashierMemberPage(
              repository: repository,
              permissions: const {'coupon:manage', 'user:view'},
              canRecharge: true,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      await tester.enterText(find.byKey(const Key('member-lookup-input')), '张');
      await tester.tap(find.byKey(const Key('member-lookup-submit-btn')));
      await tester.pumpAndSettle();

      expect(find.text('共匹配到 2 位会员，请选择要操作的一位：'), findsOneWidget);
      await tester.tap(find.text('张晓雯'));
      await tester.pumpAndSettle();

      expect(find.text('王女士'), findsOneWidget);

      // 清空返回查询入口
      await tester.tap(find.byKey(const Key('member-reset-lookup-btn')));
      await tester.pumpAndSettle();
      expect(find.text('查询会员后开始操作'), findsOneWidget);
      expect(find.text('王女士'), findsNothing);
    });

    testWidgets('recharges queried member and grants coupon to single member', (
      tester,
    ) async {
      _useDesktopViewport(tester);
      final repository = _FakeMemberRepository(singleMatch: true);
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: CashierMemberPage(
              repository: repository,
              permissions: const {'coupon:manage', 'user:view'},
              canRecharge: true,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      await tester.enterText(
        find.byKey(const Key('member-lookup-input')),
        '13800138000',
      );
      await tester.tap(find.byKey(const Key('member-lookup-submit-btn')));
      await tester.pumpAndSettle();

      // 办理会员充值
      await tester.tap(find.byKey(const Key('member-action-recharge-btn')));
      await tester.pumpAndSettle();
      await tester.enterText(find.byKey(const Key('member-recharge-amount')), '100');
      await tester.pump();
      await tester.tap(find.text('确认充值'));
      await tester.pumpAndSettle();
      expect(repository.lastRechargePhone, '13800138000');
      await tester.tap(find.text('完成'));
      await tester.pumpAndSettle();

      // 办理定向赠券（仅发给当前会员，不群发）
      await tester.tap(find.byKey(const Key('member-action-grant-coupon-btn')));
      await tester.pumpAndSettle();
      await tester.tap(find.text('确认发放给该会员'));
      await tester.pumpAndSettle();
      expect(repository.grantedCouponId, 9);
      expect(repository.grantedPhone, '13800138000');
      expect(repository.batchSentCouponId, isNull);
    });
  });
}


void _useDesktopViewport(WidgetTester tester) {
  tester.view.physicalSize = const Size(1280, 800);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
}

class _FakeMemberRepository implements CashierMemberRepository {

  @override
  Future<List<DuplicateMemberGroup>> loadDuplicates() async => const [];

  @override
  Future<MemberMergeResult> mergeMembers({
    required int primaryUserId,
    required int secondaryUserId,
    String reason = '管理员手动合并',
  }) async => throw UnsupportedError('Member merge is outside this fixture');

  @override
  Future<int> mergeAllDuplicates() async =>
      throw UnsupportedError('Batch member merge is outside this fixture');

  _FakeMemberRepository({
    this.missing = false,
    this.emptyConsumption = false,
    this.failConsumptionOnce = false,
    this.singleMatch = false,
  });

  final bool missing;
  final bool emptyConsumption;
  final bool failConsumptionOnce;
  final bool singleMatch;
  String? lastPhone;
  String? lastRechargePhone;
  String? lastMemberQuery;
  int? lastMemberPage;
  int? batchSentCouponId;
  int? grantedCouponId;
  String? grantedPhone;
  int loadMembersCalls = 0;
  int loadStatsCalls = 0;
  final Map<int, Duration> delayPages = {};
  int consumptionCalls = 0;
  int detailCalls = 0;
  int detailOpens = 0;

  @override
  Future<void> bindOrder({required int orderId, required String phone}) async {}

  @override
  Future<List<MemberConsumptionRecord>> loadConsumption(String phone) async {
    consumptionCalls++;
    if (failConsumptionOnce && consumptionCalls == 1) {
      throw StateError('网络错误');
    }
    if (emptyConsumption) return const [];
    return [
      const MemberConsumptionRecord(
        id: 2,
        orderNo: 'ORD-2',
        amount: 88.8,
        paidAt: '2026-07-20 12:30',
        tableNumber: 'A08',
        paymentMethod: '微信',
        orderType: '堂食',
      ),
    ];
  }

  @override
  Future<MemberConsumptionDetail> loadConsumptionDetail(
    MemberConsumptionRecord record,
  ) async {
    detailCalls++;
    return MemberConsumptionDetail(
      record: record,
      lines: const [
        MemberConsumptionLine(
          id: 21,
          name: '油边王',
          quantity: 2,
          unit: '份',
          specification: '{"辣度":"微辣","其他":"少盐"}',
          unitPrice: 15,
          totalPrice: 30,
        ),
      ],
    );
  }

  @override
  Future<CashierMemberProfile> loadProfile(String phone) async {
    lastPhone = phone;
    detailOpens++;
    if (missing) throw const MemberNotFoundException();
    return const CashierMemberProfile(
      member: CashierMember(
        id: 7,
        name: '王女士',
        phone: '13800138000',
        openid: 'wx-7',
        level: 2,
        points: 88,
        balance: 268.5,
      ),
      orderCount: 12,
      totalAmount: 1234.56,
      avgOrderValue: 102.88,
      consumeAmount: 2380.5,
      lastConsumeTime: '2026-08-02 12:30:00',
      inviteRegisteredCount: 5,
      availableCouponCount: 2,
      tags: ['高价值会员'],
    );
  }

  @override
  Future<List<MemberRechargeRecord>> loadRecharges(String phone) async {
    return const [
      MemberRechargeRecord(
        id: 3,
        orderNo: 'RCH-3',
        principalAmount: 100,
        giftAmount: 10,
        totalAmount: 110,
        channel: 'admin',
        status: 'success',
        createdAt: '2026-07-20 13:00',
      ),
    ];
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
    lastRechargePhone = phone;
    return const MemberRechargeResult(newBalance: 378.5);
  }

  @override
  Future<PagedCashierMembers> loadMembers({
    required int page,
    int pageSize = 20,
    String query = '',
    String phone = '',
  }) async {
    loadMembersCalls++;
    lastMemberPage = page;
    lastMemberQuery = query;
    final delay = delayPages[page];
    if (delay != null) await Future<void>.delayed(delay);
    if (singleMatch) {
      return const PagedCashierMembers(
        rows: [
          CashierMemberRow(
            id: 7,
            name: '王女士',
            phone: '13800138000',
            level: 2,
            points: 88,
            balance: 268.5,
            consumeAmount: 2380,
            lastConsumeTime: '2026-08-02 12:30:00',
          ),
        ],
        total: 1,
      );
    }
    return const PagedCashierMembers(
      rows: [
        CashierMemberRow(
          id: 7,
          name: '张晓雯',
          phone: '13800138000',
          level: 2,
          points: 3200,
          balance: 520.5,
          consumeAmount: 2380,
          lastConsumeTime: '2026-08-02 12:30:00',
        ),
        CashierMemberRow(
          id: 8,
          name: '李伟强',
          phone: '13900139000',
          level: 1,
          points: 580,
          balance: 200,
          consumeAmount: 860,
          lastConsumeTime: '2026-08-01 19:20:00',
        ),
      ],
      total: 25,
    );
  }

  @override
  Future<CashierMemberStats> loadStats() async {
    loadStatsCalls++;
    return const CashierMemberStats(
      memberCount: 1286,
      todayNewCount: 12,
      totalBalance: 86400,
      totalPoints: 42860,
    );
  }

  @override
  Future<PagedRechargeLogs> loadRechargeLogs({
    int page = 1,
    int pageSize = 20,
    String phone = '',
    String startTime = '',
    String endTime = '',
  }) async {
    return const PagedRechargeLogs(rows: [], total: 0);
  }

  @override
  Future<List<CashierCoupon>> loadCoupons() async => const [
    CashierCoupon(
      id: 9,
      name: '满100减20',
      type: 'full_reduction',
      discountValue: 20,
      minAmount: 100,
      endTime: '2026-09-30 23:59:59',
      status: 1,
    ),
  ];

  @override
  Future<int> batchSendCoupon({required int couponId}) async {
    batchSentCouponId = couponId;
    return 42;
  }

  @override
  Future<void> grantCouponToMember({
    required int couponId,
    required String phone,
    String? openid,
  }) async {
    grantedCouponId = couponId;
    grantedPhone = phone;
  }

  @override
  Future<List<CashierUserCoupon>> loadMemberCoupons({
    required String openid,
  }) async =>
      const [
        CashierUserCoupon(
          id: 1,
          couponId: 9,
          couponName: '满100减20',
          discountValue: 20,
          minAmount: 100,
          status: 0,
          getTime: '2026-11-10 10:00',
          expireTime: '2026-12-30 23:59',
        ),
      ];

  @override
  Future<List<CashierPersonaTag>> loadPersonaTags({
    String? phone,
    int? memberId,
  }) async {
    return const [];
  }
}
