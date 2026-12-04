import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/data/real_cashier_member_repository.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/presentation/cashier_member_page.dart';
import 'fake_http_transport.dart';

void main() {
  RealCashierMemberRepository repository(Map<String,Object> routes) => RealCashierMemberRepository(AdminApiClient(baseUrl:'https://synthetic.test',transport:FakeHttpTransport(routes),shopId:9));
  test('denial during duplicate query is never true empty',() async {
    final repo=repository({'GET /admin/member/duplicates':jsonEncode({'code':4003,'msg':'该操作仅限总部管理员'})});
    await expectLater(repo.loadDuplicates(),throwsA(isA<ApiException>()));
  });
  test('batch denial is never zero successful merges',() async {
    final repo=repository({'POST /admin/member/merge-all-duplicates':jsonEncode({'code':4003,'msg':'该操作仅限总部管理员'})});
    await expectLater(repo.mergeAllDuplicates(),throwsA(isA<ApiException>()));
  });
  test('missing merge response cannot fabricate success',() async {
    final repo=repository({'POST /admin/member/merge':jsonEncode({'code':0,'data':null})});
    await expectLater(repo.mergeMembers(primaryUserId:1,secondaryUserId:2),throwsA(anything));
  });
  test('malformed duplicate accounts cannot fabricate empty assets',() async {
    final repo=repository({'GET /admin/member/duplicates':jsonEncode({'code':0,'data':[{'phone':'13800138000','duplicateCount':2,'totalBalance':10,'totalPoints':1,'accounts':[{'id':1,'balance':10,'points':1},{'id':2,'balance':0,'points':0}]}]})});
    await expectLater(repo.loadDuplicates(),throwsA(anything));
  });
  test('valid duplicate empty result remains empty',() async {
    expect(await repository({'GET /admin/member/duplicates':jsonEncode({'code':0,'data':[]})}).loadDuplicates(),isEmpty);
  });
  testWidgets('shop page never requests global duplicates even with member permissions',(tester) async {
    tester.view.physicalSize=const Size(1366,900);tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    final transport=FakeHttpTransport({'POST /admin/order/getUserInfo':jsonEncode({'code':0,'user':[],'total':0}),'GET /admin/member/stats':jsonEncode({'code':0,'memberCount':0}),'GET /admin/member/duplicates':jsonEncode({'code':0,'data':[]})});
    final repo=RealCashierMemberRepository(AdminApiClient(baseUrl:'https://synthetic.test',transport:transport,shopId:9));
    await tester.pumpWidget(MaterialApp(home:Scaffold(body:CashierMemberPage(repository:repo,permissions:const {'member:view','member:operate'},isSuperAdmin:false))));
    await tester.pumpAndSettle();
    expect(transport.requests.where((r)=>r.uri.path=='/admin/member/duplicates'),isEmpty,reason:'GOVERNANCE_BOUNDARY: shop must not request global data');
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
