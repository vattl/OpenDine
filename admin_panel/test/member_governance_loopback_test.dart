import 'dart:convert';
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/http_transport_io.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/data/real_cashier_member_repository.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/presentation/cashier_member_page.dart';
import 'package:admin_panel_flutter/src/features/cashier_shell/presentation/cashier_app_theme.dart';
// Keep production IoHttpTransport and native TCP. Only restrict this test to
// loopback and bypass Flutter's default fake HttpClient (which returns 400).
final loopbackClients=<HttpClient>[];
class LoopbackOnly extends HttpOverrides {
 @override HttpClient createHttpClient(SecurityContext? context){final client=super.createHttpClient(context);client.idleTimeout=Duration.zero;client.findProxy=(uri){if(uri.host!='127.0.0.1')throw StateError('non-loopback forbidden');return 'DIRECT';};loopbackClients.add(client);return client;}
}
void main(){
 final configPath=Platform.environment['WI104_LOOPBACK_CONFIG'];
 if(configPath==null)throw StateError('Required local synthetic fixture config is missing');
 final config=jsonDecode(File(configPath).readAsStringSync()) as Map<String,dynamic>;
 final base=config['baseUrl'] as String;final parsed=Uri.parse(base);
 if(parsed.host!='127.0.0.1'||parsed.scheme!='http')throw StateError('Only ephemeral loopback fixture is allowed');
 final transport=HttpOverrides.runWithHttpOverrides(()=>IoHttpTransport(),LoopbackOnly());
 final control=HttpOverrides.runWithHttpOverrides(()=>HttpClient(),LoopbackOnly());
 Future<Map<String,dynamic>> request(String path)async{final req=await control.getUrl(Uri.parse('$base$path'));final response=await req.close();return jsonDecode(await utf8.decoder.bind(response).join()) as Map<String,dynamic>;}
 RealCashierMemberRepository repository(String identity)=>RealCashierMemberRepository(AdminApiClient(baseUrl:base,token:config[identity+'Token'] as String,shopId:7,transport:transport));
 setUpAll(()async{final font=FontLoader('NotoSansSC')..addFont(rootBundle.load('assets/fonts/NotoSansSC-VF.ttf'));await font.load();});
 tearDownAll(()=>control.close(force:true));
 test('actual TCP production client reaches HQ guard and all shop governance calls deny without side effects',()async{
  await request('/__test/reset');final hq=repository('hq');final shop=repository('shop');
  final groups=await hq.loadDuplicates();expect(groups.single.accounts.first.principalBalance,160);expect(groups.single.accounts.last.giftBalance,20);
  await expectLater(shop.loadDuplicates(),throwsA(predicate((e)=>e is ApiException&&e.code==4003)));
  await expectLater(shop.mergeMembers(primaryUserId:101,secondaryUserId:102),throwsA(predicate((e)=>e is ApiException&&e.code==4003)));
  await expectLater(shop.mergeAllDuplicates(),throwsA(predicate((e)=>e is ApiException&&e.code==4003)));
  final metrics=await request('/__test/metrics');expect(metrics['globalReads'],1);expect(metrics['mergeWrites'],0);
 });
 testWidgets('actual TCP session revocation closes real production governance dialog',(tester)async{
  tester.view.physicalSize=const Size(1366,900);tester.view.devicePixelRatio=1;
  await tester.binding.setSurfaceSize(const Size(1366,900));addTearDown(()=>tester.binding.setSurfaceSize(null));
  addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
  await tester.runAsync(()=>request('/__test/reset'));final hq=repository('hq');
  Widget app(bool enabled)=>MaterialApp(theme:CashierAppTheme.light(),home:Scaffold(body:CashierMemberPage(key:const Key('tcp-page'),repository:hq,isSuperAdmin:enabled,currentAccount:'LOCAL-SYNTHETIC-HQ')));
  await tester.pumpWidget(app(true));
  for(var i=0;i<50&&find.text('处理重复账号').evaluate().isEmpty;i++){await tester.runAsync(()=>Future<void>.delayed(const Duration(milliseconds:20)));await tester.pump();}
  expect(find.text('处理重复账号'),findsOneWidget);
  await tester.tap(find.text('处理重复账号'));await tester.pumpAndSettle();expect(find.byKey(const Key('member-governance-dialog')),findsOneWidget);
  await tester.runAsync(()=>request('/__test/revoke'));final session=await tester.runAsync(()=>request('/__test/session'));
  expect(session!['isSuperAdmin'],false);await tester.pumpWidget(app(session['isSuperAdmin'] as bool));await tester.pumpAndSettle();
  expect(find.byKey(const Key('member-governance-dialog')),findsNothing);expect(find.byKey(const Key('member-governance-status')),findsNothing);
  await tester.runAsync(()=>expectLater(hq.loadDuplicates(),throwsA(predicate((e)=>e is ApiException&&e.code==403))));
  final metrics=await tester.runAsync(()=>request('/__test/metrics'));expect(metrics!['globalReads'],1);expect(metrics['mergeWrites'],0);
  await tester.pumpWidget(const SizedBox.shrink());
  for(final client in loopbackClients){client.close(force:true);}
  await tester.pump();
 });
}
