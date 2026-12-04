import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:ui' as ui;
import 'dart:typed_data';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/data/real_cashier_member_repository.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/presentation/cashier_member_page.dart';
import 'package:admin_panel_flutter/src/features/cashier_shell/presentation/cashier_app_theme.dart';
import 'fake_http_transport.dart';

Map<String,Object?> account(int id,num balance,num principal,num gift,int points)=>{'id':id,'phone':'13800138000','name':'Synthetic $id','balance':balance,'principal_balance':principal,'gift_balance':gift,'points':points};
Map<String,Object?> group()=>{'phone':'13800138000','duplicateCount':2,'totalBalance':280,'totalPoints':340,'accounts':[account(101,180,160,20,240),account(102,100,80,20,100)]};
Map<String,Object?> result()=>{'primaryUserId':101,'secondaryUserId':102,'phone':'13800138000','mergedTotalBalance':280,'mergedPrincipalBalance':240,'mergedGiftBalance':40,'mergedPoints':340,'transferredCouponsCount':0,'transferredOrdersCount':0,'message':'会员合并成功'};
Map<String,Object> routes()=>{'GET /admin/member/duplicates':jsonEncode({'code':0,'data':[group()]}),'POST /admin/order/getUserInfo':jsonEncode({'code':0,'user':[],'total':0}),'GET /admin/member/stats':jsonEncode({'code':0,'memberCount':0}),'POST /admin/member/merge':jsonEncode({'code':0,'data':result()})};
class DeferredTransport extends FakeHttpTransport {
 DeferredTransport(super.routes);
 Completer<HttpResponseData>? pending;
 @override Future<HttpResponseData> send({required String method,required Uri uri,required Map<String,String> headers,String? body,List<int>? bodyBytes}) {
  if(uri.path=='/admin/member/duplicates' && pending!=null) return pending!.future;
  return super.send(method:method,uri:uri,headers:headers,body:body,bodyBytes:bodyBytes);
 }
}
void main(){
 RealCashierMemberRepository repo(FakeHttpTransport transport)=>RealCashierMemberRepository(AdminApiClient(baseUrl:'https://synthetic.test',transport:transport,shopId:9));
 Future<void> mount(WidgetTester tester,RealCashierMemberRepository repository,{bool hq=true,String account='synthetic-hq',Set<String> permissions=const {},ThemeData? theme,Size viewport=const Size(1366,900)}) async {
  tester.view.physicalSize=viewport;tester.view.devicePixelRatio=1;addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
  await tester.binding.setSurfaceSize(viewport);addTearDown(()=>tester.binding.setSurfaceSize(null));
  await tester.pumpWidget(RepaintBoundary(key:const Key('capture'),child:MaterialApp(debugShowCheckedModeBanner:false,theme:theme??CashierAppTheme.light(),home:Scaffold(body:CashierMemberPage(key:const Key('member-page'),repository:repository,isSuperAdmin:hq,currentAccount:account,permissions:permissions)))));
  await tester.pumpAndSettle();
 }
 setUpAll(()async{final loader=FontLoader('NotoSansSC')..addFont(rootBundle.load('assets/fonts/NotoSansSC-VF.ttf'));await loader.load();final icons=FontLoader('MaterialIcons')..addFont(rootBundle.load('fonts/MaterialIcons-Regular.otf'));await icons.load();final roboto=FontLoader('Roboto')..addFont(rootBundle.load('assets/fonts/roboto-regular.ttf'))..addFont(rootBundle.load('assets/fonts/roboto-medium.ttf'))..addFont(rootBundle.load('assets/fonts/roboto-bold.ttf'));await roboto.load();final mono=FontLoader('monospace')..addFont(Future.value(ByteData.sublistView(await File('C:/Windows/Fonts/consola.ttf').readAsBytes())));await mono.load();});
 test('real repository preserves actual principal gift and exact merge result',()async{
  final r=repo(FakeHttpTransport(routes()));final groups=await r.loadDuplicates();
  expect(groups.single.accounts.first.principalBalance,160);expect(groups.single.accounts.first.giftBalance,20);
  final merged=await r.mergeMembers(primaryUserId:101,secondaryUserId:102);
  expect(merged.mergedTotalBalance,280);expect(merged.mergedPrincipalBalance,240);expect(merged.mergedGiftBalance,40);expect(merged.primaryUserId,101);
 });
 test('invalid splits totals identifiers and batch counts fail closed',()async{
  for(final change in ['split','total','duplicate-id','nan','batch-negative','merge-id']){
   final data=routes();final g=group();final accounts=g['accounts'] as List;
   if(change=='split')(accounts[0] as Map)['principal_balance']=159;
   if(change=='total')g['totalBalance']=281;
   if(change=='duplicate-id')(accounts[1] as Map)['id']=101;
   if(change=='nan')(accounts[0] as Map)['points']='invalid';
   data['GET /admin/member/duplicates']=jsonEncode({'code':0,'data':[g]});
   if(change=='batch-negative')data['POST /admin/member/merge-all-duplicates']=jsonEncode({'code':0,'mergedGroupsCount':-1});
   if(change=='merge-id'){final invalid=result();invalid['secondaryUserId']=999;data['POST /admin/member/merge']=jsonEncode({'code':0,'data':invalid});}
   final r=repo(FakeHttpTransport(data));
   await expectLater(change=='batch-negative'?r.mergeAllDuplicates():change=='merge-id'?r.mergeMembers(primaryUserId:101,secondaryUserId:102):r.loadDuplicates(),throwsA(anything),reason:change);
  }
 });
 testWidgets('HQ no explicit member permission still queries under real super exemption',(tester)async{
  final transport=FakeHttpTransport(routes());await mount(tester,repo(transport));
  expect(find.text('处理重复账号'),findsOneWidget);expect(transport.requests.where((r)=>r.uri.path=='/admin/member/duplicates').length,1);
  await tester.pumpWidget(const SizedBox.shrink());
 });
 testWidgets('pending HQ query discarded after role loss',(tester)async{
  final transport=DeferredTransport(routes())..pending=Completer<HttpResponseData>();final r=repo(transport);
  await mount(tester,r);expect(find.text('正在查询重复账号…'),findsOneWidget);
  await mount(tester,r,hq:false);transport.pending!.complete(HttpResponseData(statusCode:200,body:jsonEncode({'code':0,'data':[group()]})));
  await tester.pumpAndSettle();expect(find.byKey(const Key('member-governance-status')),findsNothing);
  expect(find.text('处理重复账号'),findsNothing);await tester.pumpWidget(const SizedBox.shrink());
 });
 testWidgets('role loss closes owned merge and nested confirmation without posting',(tester)async{
  final transport=FakeHttpTransport(routes());final r=repo(transport);await mount(tester,r);
  await tester.tap(find.text('处理重复账号'));await tester.pumpAndSettle();
  await tester.tap(find.text('确认合并'));await tester.pumpAndSettle();expect(find.text('确认提交'),findsOneWidget);
  await mount(tester,r,hq:false);await tester.pumpAndSettle();
  expect(find.byKey(const Key('member-governance-dialog')),findsNothing);expect(find.text('确认提交'),findsNothing);
  expect(transport.requests.where((r)=>r.uri.path=='/admin/member/merge'),isEmpty);await tester.pumpWidget(const SizedBox.shrink());
 });
 testWidgets('same-role account change removes stale dialog',(tester)async{
  final transport=FakeHttpTransport(routes());final r=repo(transport);await mount(tester,r);
  await tester.tap(find.text('处理重复账号'));await tester.pumpAndSettle();
  await mount(tester,r,account:'another-hq');expect(find.byKey(const Key('member-governance-dialog')),findsNothing);
  await tester.pumpWidget(const SizedBox.shrink());
 });
 testWidgets('query denial differs from true empty and error retry',(tester)async{
  for(final code in [4003,500,0]){
   final data=routes();data['GET /admin/member/duplicates']=jsonEncode({'code':code,'msg':'synthetic failure','data':[]});
   await mount(tester,repo(FakeHttpTransport(data)));
   expect(find.text(code==4003?'会员治理权限已失效':code==500?'会员治理加载失败':'总部会员治理：当前未发现重复手机号账号。'),findsOneWidget);
   expect(find.text('重新加载'),code==500?findsOneWidget:findsNothing);
   await tester.pumpWidget(const SizedBox.shrink());
  }
 });
 testWidgets('successful merge posts only once then uses actual result',(tester)async{
  final transport=FakeHttpTransport(routes());await mount(tester,repo(transport));
  await tester.tap(find.text('处理重复账号'));await tester.pumpAndSettle();await tester.tap(find.text('确认合并'));await tester.pumpAndSettle();
  await tester.tap(find.text('确认提交'));await tester.pumpAndSettle();
  expect(transport.requests.where((r)=>r.uri.path=='/admin/member/merge').length,1);
  expect(find.textContaining('合并成功，主账号余额 ¥280.00'),findsOneWidget);await tester.pumpWidget(const SizedBox.shrink());
 });
 for(final profile in {'desktop':const Size(1366,900),'tablet-l':const Size(1024,768),'tablet-p':const Size(768,1024)}.entries){
  for(final dark in [false,true]){
   testWidgets('production render ${profile.key} dark=$dark',(tester)async{
    tester.view.physicalSize=profile.value;tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    final theme=dark?CashierAppTheme.dark():CashierAppTheme.light();
    final previous=FlutterError.onError;FlutterError.onError=(details){debugPrint(details.toString());previous?.call(details);};addTearDown(()=>FlutterError.onError=previous);
    final transport=FakeHttpTransport(routes());final repository=repo(transport);
    await mount(tester,repository,theme:theme,viewport:profile.value);
    await tester.tap(find.text('处理重复账号'));await tester.pumpAndSettle();
    final dialog=find.byKey(const Key('member-governance-dialog'));expect(dialog,findsOneWidget);
    expect(tester.getSize(find.byTooltip('关闭合并弹窗')).width,greaterThanOrEqualTo(44));
    expect(tester.getSize(find.byTooltip('关闭合并弹窗')).height,greaterThanOrEqualTo(44));
    final bounds=tester.getRect(find.descendant(of:dialog,matching:find.byType(Material)).first);expect(bounds.width,lessThanOrEqualTo(720));expect(bounds.left,greaterThanOrEqualTo(16));
    expect(tester.getRect(find.text('确认合并')).bottom,lessThan(profile.value.height));expect(tester.takeException(),isNull);
    final boundary=tester.renderObject<RenderRepaintBoundary>(find.byKey(const Key('capture')));
    await tester.runAsync(()async{final image=await boundary.toImage(pixelRatio:1);final bytes=await image.toByteData(format:ui.ImageByteFormat.png);final out=Directory('../docs/work-items/WI-104/ui/evidence/production/admin_panel_flutter');await out.create(recursive:true);
      final name='${profile.key}-${dark?'dark':'light'}';await File('${out.path}/$name.png').writeAsBytes(bytes!.buffer.asUint8List());
      await File('${out.path}/$name.json').writeAsString(jsonEncode({'viewport':[profile.value.width,profile.value.height],'dialog':[bounds.left,bounds.top,bounds.width,bounds.height],'theme':dark?'dark':'light','source':'actual production CashierMemberPage/MemberMergeDialog, synthetic HTTP only'}));image.dispose();});
    await tester.tap(find.text('交换'),kind:profile.key=='desktop'?ui.PointerDeviceKind.mouse:ui.PointerDeviceKind.touch);await tester.pumpAndSettle();
    expect(tester.getTopLeft(find.text('ID 101')).dx,greaterThan(tester.getTopLeft(find.text('ID 102')).dx));
    await tester.sendKeyEvent(LogicalKeyboardKey.escape);await tester.pumpAndSettle();expect(find.byKey(const Key('member-governance-dialog')),findsNothing);
    // Each required profile exercises all four promised operations, not only geometry.
    final shopTransport=FakeHttpTransport(routes());
    await mount(tester,repo(shopTransport),hq:false,theme:theme,viewport:profile.value);
    expect(shopTransport.requests.where((r)=>r.uri.path=='/admin/member/duplicates'),isEmpty);
    expect(find.byKey(const Key('member-governance-status')),findsNothing);
    final failedRoutes=routes();failedRoutes['GET /admin/member/duplicates']=jsonEncode({'code':500,'msg':'synthetic query failure'});
    final retryTransport=FakeHttpTransport(failedRoutes);final retryRepository=repo(retryTransport);
    await mount(tester,retryRepository,theme:theme,viewport:profile.value);
    expect(find.text('会员治理加载失败'),findsOneWidget);
    retryTransport.routes['GET /admin/member/duplicates']=routes()['GET /admin/member/duplicates']!;
    await tester.tap(find.text('重新加载'));await tester.pumpAndSettle();expect(find.text('处理重复账号'),findsOneWidget);
    await tester.tap(find.text('处理重复账号'));await tester.pumpAndSettle();
    await tester.tap(find.text('确认合并'));await tester.pumpAndSettle();await tester.tap(find.text('确认提交'));await tester.pumpAndSettle();
    expect(retryTransport.requests.where((r)=>r.uri.path=='/admin/member/merge').length,1);
    expect(find.textContaining('合并成功，主账号余额 ¥280.00'),findsOneWidget);
    await tester.tap(find.text('处理重复账号'));await tester.pumpAndSettle();await tester.tap(find.text('确认合并'));await tester.pumpAndSettle();
    await mount(tester,retryRepository,hq:false,theme:theme,viewport:profile.value);
    expect(find.text('确认提交'),findsNothing);expect(find.byKey(const Key('member-governance-dialog')),findsNothing);
    expect(retryTransport.requests.where((r)=>r.uri.path=='/admin/member/merge').length,1);
    final pendingTransport=DeferredTransport(routes())..pending=Completer<HttpResponseData>();final pendingRepository=repo(pendingTransport);
    await mount(tester,pendingRepository,theme:theme,viewport:profile.value);expect(find.text('正在查询重复账号…'),findsOneWidget);
    await mount(tester,pendingRepository,hq:false,theme:theme,viewport:profile.value);
    pendingTransport.pending!.complete(HttpResponseData(statusCode:200,body:jsonEncode({'code':0,'data':[group()]})));
    await tester.pumpAndSettle();expect(find.byKey(const Key('member-governance-status')),findsNothing);
    expect(tester.takeException(),isNull);
    await tester.runAsync(()async{final out=Directory('../docs/work-items/WI-104/ui/evidence/production/admin_panel_flutter');
      await File('${out.path}/${profile.key}-${dark?'dark':'light'}-operations.json').writeAsString(jsonEncode({'profile':profile.key,'dark':dark,'verified':['OP-01-shop-zero-global-request','OP-02-query-error-retry-ready','OP-03-exact-merge-once','OP-04-pending-and-nested-revocation','mouse-or-touch-swap','keyboard-escape'],'mergePosts':1,'syntheticHTTP':true,'hardwareCertification':false}));});
    await tester.pumpWidget(const SizedBox.shrink());
   });
  }
 }
}
