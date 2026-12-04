import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/data/real_cashier_member_repository.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/presentation/cashier_member_page.dart';
import 'package:admin_panel_flutter/src/features/cashier_shell/presentation/cashier_app_theme.dart';
import 'fake_http_transport.dart';
import 'member_governance_lifecycle_test.dart' as fixture;
class PendingMergeTransport extends FakeHttpTransport {
 PendingMergeTransport():super(fixture.routes());
 final pending=Completer<HttpResponseData>();int mergePosts=0;
 @override Future<HttpResponseData> send({required String method,required Uri uri,required Map<String,String> headers,String? body,List<int>? bodyBytes}) {
  if(uri.path=='/admin/member/merge'){mergePosts++;return pending.future;}
  return super.send(method:method,uri:uri,headers:headers,body:body,bodyBytes:bodyBytes);
 }
 void complete(){if(!pending.isCompleted)pending.complete(HttpResponseData(statusCode:200,body:jsonEncode({'code':0,'data':fixture.result()})));}
}
void main(){
 setUpAll(()async{final font=FontLoader('NotoSansSC')..addFont(rootBundle.load('assets/fonts/NotoSansSC-VF.ttf'));await font.load();});
 Future<void> mount(WidgetTester tester,RealCashierMemberRepository repo,{bool hq=true})async{
  tester.view.physicalSize=const Size(1366,900);tester.view.devicePixelRatio=1;
  await tester.binding.setSurfaceSize(const Size(1366,900));addTearDown(()=>tester.binding.setSurfaceSize(null));addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
  await tester.pumpWidget(MaterialApp(theme:CashierAppTheme.light(),home:Scaffold(body:CashierMemberPage(key:const Key('submission-page'),repository:repo,isSuperAdmin:hq,currentAccount:'LOCAL-SYNTHETIC-HQ'))));
  await tester.pumpAndSettle();
 }
 Future<void> startMerge(WidgetTester tester)async{
  await tester.tap(find.text('处理重复账号'));await tester.pumpAndSettle();await tester.tap(find.text('确认合并'));await tester.pumpAndSettle();await tester.tap(find.text('确认提交'));await tester.pumpAndSettle();
 }
 for(final dismissal in ['escape','barrier','system-back']){
  testWidgets('pending merge blocks $dismissal dismissal and duplicate POST',(tester)async{
   final transport=PendingMergeTransport();addTearDown(()async{transport.complete();await tester.pumpAndSettle();await tester.pumpWidget(const SizedBox.shrink());});
   final repo=RealCashierMemberRepository(AdminApiClient(baseUrl:'https://synthetic.test',transport:transport,shopId:7));await mount(tester,repo);await startMerge(tester);expect(transport.mergePosts,1);
   if(dismissal=='escape')await tester.sendKeyEvent(LogicalKeyboardKey.escape);
   if(dismissal=='barrier')await tester.tapAt(const Offset(5,5));
   if(dismissal=='system-back')await tester.binding.handlePopRoute();
   await tester.pumpAndSettle();
   final dismissed=find.byKey(const Key('member-governance-dialog')).evaluate().isEmpty;
   if(dismissed)await startMerge(tester);
   expect(transport.mergePosts,1,reason:'SUBMISSION_REENTRY: an in-flight merge must not permit a second governance POST after $dismissal');
   expect(find.byKey(const Key('member-governance-dialog')),findsOneWidget);
   transport.complete();await tester.pumpAndSettle();expect(transport.mergePosts,1);await tester.pumpWidget(const SizedBox.shrink());
  });
 }
 testWidgets('revocation can close a pending merge and suppress stale success',(tester)async{
  final transport=PendingMergeTransport();addTearDown(()async{transport.complete();await tester.pumpAndSettle();await tester.pumpWidget(const SizedBox.shrink());});final repo=RealCashierMemberRepository(AdminApiClient(baseUrl:'https://synthetic.test',transport:transport,shopId:7));
  await mount(tester,repo);await startMerge(tester);await mount(tester,repo,hq:false);
  expect(find.byKey(const Key('member-governance-dialog')),findsNothing);
  await mount(tester,repo,hq:true);
  final action=tester.widget<OutlinedButton>(find.widgetWithText(OutlinedButton,'处理重复账号'));
  if(action.onPressed!=null)await startMerge(tester);
  expect(transport.mergePosts,1,reason:'SUBMISSION_REENTRY: re-granted context must retain the still-pending page submission lock');
  transport.complete();await tester.pumpAndSettle();expect(find.textContaining('合并成功，'),findsNothing);expect(transport.mergePosts,1);await tester.pumpWidget(const SizedBox.shrink());
 });
 testWidgets('idle Escape and explicit cancel remain available',(tester)async{
  final transport=PendingMergeTransport();addTearDown(()async{transport.complete();await tester.pumpAndSettle();await tester.pumpWidget(const SizedBox.shrink());});final repo=RealCashierMemberRepository(AdminApiClient(baseUrl:'https://synthetic.test',transport:transport,shopId:7));await mount(tester,repo);
  for(final cancel in ['escape','button']){
   await tester.tap(find.text('处理重复账号'));await tester.pumpAndSettle();
   if(cancel=='escape')await tester.sendKeyEvent(LogicalKeyboardKey.escape);else await tester.tap(find.text('取消'));
   await tester.pumpAndSettle();expect(find.byKey(const Key('member-governance-dialog')),findsNothing);
  }
  expect(transport.mergePosts,0);await tester.pumpWidget(const SizedBox.shrink());
 });
}
