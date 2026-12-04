import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/data/real_cashier_member_repository.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/presentation/cashier_member_page.dart';
import 'package:admin_panel_flutter/src/features/cashier_shell/presentation/cashier_app_theme.dart';
import 'fake_http_transport.dart';
import 'member_governance_lifecycle_test.dart' as fixture;
void main(){
 setUpAll(()async{final font=FontLoader('NotoSansSC')..addFont(rootBundle.load('assets/fonts/NotoSansSC-VF.ttf'));await font.load();});
 test('inconsistent successful merge totals are rejected',()async{
  final routes=fixture.routes();final data=fixture.result();data['mergedGiftBalance']=50;
  routes['POST /admin/member/merge']=jsonEncode({'code':0,'data':data});
  final repo=RealCashierMemberRepository(AdminApiClient(baseUrl:'https://synthetic.test',transport:FakeHttpTransport(routes),shopId:9));
  await expectLater(repo.mergeMembers(primaryUserId:101,secondaryUserId:102),throwsA(isA<FormatException>()));
 });
 testWidgets('removing member page closes its sensitive dialog without removing Navigator',(tester)async{
  tester.view.physicalSize=const Size(1366,900);tester.view.devicePixelRatio=1;
  await tester.binding.setSurfaceSize(const Size(1366,900));addTearDown(()=>tester.binding.setSurfaceSize(null));
  addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
  final visible=ValueNotifier<bool>(true);addTearDown(visible.dispose);
  final transport=FakeHttpTransport(fixture.routes());
  final repo=RealCashierMemberRepository(AdminApiClient(baseUrl:'https://synthetic.test',transport:transport,shopId:9));
  await tester.pumpWidget(MaterialApp(theme:CashierAppTheme.light(),home:Scaffold(body:ValueListenableBuilder<bool>(valueListenable:visible,builder:(context,show,child)=>show?CashierMemberPage(repository:repo,isSuperAdmin:true,currentAccount:'synthetic-hq'):const Text('Member workspace closed')))));
  await tester.pumpAndSettle();await tester.tap(find.text('处理重复账号'));await tester.pumpAndSettle();
  expect(find.byKey(const Key('member-governance-dialog')),findsOneWidget);
  visible.value=false;await tester.pumpAndSettle();
  expect(find.byKey(const Key('member-governance-dialog')),findsNothing,reason:'Sensitive governance data must close when its owner is disposed');
  expect(transport.requests.where((r)=>r.uri.path=='/admin/member/merge'),isEmpty);
  await tester.pumpWidget(const SizedBox.shrink());
 });
}
