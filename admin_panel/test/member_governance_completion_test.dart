import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/data/real_cashier_member_repository.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/presentation/cashier_member_page.dart';
import 'package:admin_panel_flutter/src/features/cashier_shell/presentation/cashier_app_theme.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'member_governance_lifecycle_test.dart' as fixture;
import 'member_governance_submission_test.dart' show PendingMergeTransport;
class DelayedQueryTransport extends PendingMergeTransport {
 final oldQuery=Completer<HttpResponseData>();int duplicateGets=0;
 @override Future<HttpResponseData> send({required String method,required Uri uri,required Map<String,String> headers,String? body,List<int>? bodyBytes}) {
  if(uri.path=='/admin/member/duplicates') {duplicateGets++;if(duplicateGets==2)return oldQuery.future;}
  return super.send(method:method,uri:uri,headers:headers,body:body,bodyBytes:bodyBytes);
 }
 void finishOld(){if(!oldQuery.isCompleted)oldQuery.complete(HttpResponseData(statusCode:200,body:fixture.routes()['GET /admin/member/duplicates'].toString()));}
}
void main(){
 setUpAll(()async{final font=FontLoader('NotoSansSC')..addFont(rootBundle.load('assets/fonts/NotoSansSC-VF.ttf'));await font.load();});
 testWidgets('completion refreshes authoritative duplicates after no-frame Escape',(tester)async{
  tester.view.physicalSize=const Size(1366,900);tester.view.devicePixelRatio=1;await tester.binding.setSurfaceSize(const Size(1366,900));
  addTearDown(()=>tester.binding.setSurfaceSize(null));addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
  final transport=PendingMergeTransport();addTearDown(()async{transport.complete();await tester.pumpAndSettle();await tester.pumpWidget(const SizedBox.shrink());});
  final repo=RealCashierMemberRepository(AdminApiClient(baseUrl:'https://synthetic.test',transport:transport,shopId:7));
  await tester.pumpWidget(MaterialApp(theme:CashierAppTheme.light(),home:Scaffold(body:CashierMemberPage(repository:repo,isSuperAdmin:true,currentAccount:'LOCAL-SYNTHETIC-HQ'))));await tester.pumpAndSettle();
  await tester.tap(find.text('处理重复账号'));await tester.pumpAndSettle();await tester.tap(find.text('确认合并'));await tester.pumpAndSettle();
  await tester.tap(find.text('确认提交'));await tester.idle();
  expect(transport.mergePosts,1);
  // Drain key events before any widget rebuild updates PopScope's old frame.
  await tester.sendKeyEvent(LogicalKeyboardKey.escape);await tester.pumpAndSettle();
  print('OBSERVED_NO_FRAME_ESCAPE_DIALOG_CLOSED=${find.byKey(const Key('member-governance-dialog')).evaluate().isEmpty}');
  transport.routes['GET /admin/member/duplicates']=jsonEncode({'code':0,'data':[]});transport.complete();await tester.pumpAndSettle();
  expect(find.text('总部会员治理：当前未发现重复手机号账号。'),findsOneWidget,reason:'COMPLETION_REFRESH: request completion must refresh current authoritative duplicates independently of a dismissed dialog');
  expect(transport.requests.where((r)=>r.uri.path=='/admin/member/duplicates').length,greaterThanOrEqualTo(2));expect(transport.mergePosts,1);
  await tester.pumpWidget(const SizedBox.shrink());
 }); testWidgets('completion supersedes older query after authority regrant',(tester)async{
  tester.view.physicalSize=const Size(1366,900);tester.view.devicePixelRatio=1;await tester.binding.setSurfaceSize(const Size(1366,900));
  addTearDown(()=>tester.binding.setSurfaceSize(null));addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
  final transport=DelayedQueryTransport();addTearDown(()async{transport.complete();transport.finishOld();await tester.pumpAndSettle();await tester.pumpWidget(const SizedBox.shrink());});
  final repo=RealCashierMemberRepository(AdminApiClient(baseUrl:'https://synthetic.test',transport:transport,shopId:7));
  await tester.pumpWidget(MaterialApp(theme:CashierAppTheme.light(),home:Scaffold(body:CashierMemberPage(repository:repo,isSuperAdmin:true,currentAccount:'LOCAL-SYNTHETIC-HQ'))));await tester.pumpAndSettle();
  await tester.tap(find.text('处理重复账号'));await tester.pumpAndSettle();await tester.tap(find.text('确认合并'));await tester.pumpAndSettle();
  await tester.tap(find.text('确认提交'));await tester.idle();
  expect(transport.mergePosts,1);
  await tester.pumpAndSettle();
  Future<void> remount(bool hq)async{await tester.pumpWidget(MaterialApp(theme:CashierAppTheme.light(),home:Scaffold(body:CashierMemberPage(repository:repo,isSuperAdmin:hq,currentAccount:'LOCAL-SYNTHETIC-HQ'))));await tester.pumpAndSettle();}
  await remount(false);await remount(true);expect(transport.duplicateGets,2);
  transport.routes['GET /admin/member/duplicates']=jsonEncode({'code':0,'data':[]});transport.complete();await tester.pumpAndSettle();
  expect(transport.duplicateGets,3,reason:'COMPLETION_SUPERSEDES: replace pre-completion query');transport.finishOld();await tester.pumpAndSettle();
  expect(find.text('总部会员治理：当前未发现重复手机号账号。'),findsOneWidget,reason:'COMPLETION_REFRESH: request completion must refresh current authoritative duplicates independently of a dismissed dialog');
  expect(transport.requests.where((r)=>r.uri.path=='/admin/member/duplicates').length,greaterThanOrEqualTo(2));expect(transport.mergePosts,1);
  await tester.pumpWidget(const SizedBox.shrink());
 });
}

