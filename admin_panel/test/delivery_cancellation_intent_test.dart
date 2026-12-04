import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/features/tables/data/real_table_repository.dart';
import 'package:admin_panel_flutter/src/features/tables/domain/dining_table.dart';
import 'package:admin_panel_flutter/src/features/tables/domain/takeout_delivery.dart';
import 'package:admin_panel_flutter/src/features/tables/domain/takeout_dispatch_alert.dart';
import 'package:admin_panel_flutter/src/features/tables/presentation/fulfillment_order_detail_dialog.dart';
import 'delivery_cancellation_viewport_test.dart' as fixtures;
import 'delivery_cancellation_safety_test.dart' as safety;

class IntentRepository extends fixtures.CancellationRepository {
  IntentRepository(this.currentState, {this.allowRedispatch=true}) : super(currentState);
  String currentState;
  bool allowRedispatch;
  bool holdNext=false;
  Completer<TakeoutDeliverySnapshot?>? held;
  TakeoutDeliverySnapshot? heldValue;
  final List<bool> modes=[];
  int cancels=0;
  FulfillmentOrder get projection => FulfillmentOrder(id:28,type:FulfillmentType.takeout,
    status:currentState=='NONE'?FulfillmentStatus.waiting:FulfillmentStatus.delivering,
    pickupCode:'A028',orderNo:'ORDER28',receivingStatus:'rec_order',
    dispatchStatus:currentState=='NONE'?'submitted':'delivering');
  TakeoutDeliverySnapshot snapshot() => TakeoutDeliverySnapshot.fromJson({'delivery':{
    'dispatch_status':currentState=='NONE'?'submitted':'delivering',
    'zsq_dispatch_status':currentState=='NONE'?'':'dispatched',
    'zsq_phase':currentState=='NONE'?'':'TO_USER',
    'zsq_open_order_id':currentState=='NONE'?0:101,
    if(currentState!='NONE' && currentState!='ACTIVE') 'cancellation':{
      'operationId':'intent-op-28','cancellationState':currentState,'canRedispatch':allowRedispatch && currentState=='CONFIRMED'},
  }});
  @override
  Future<TableOverview> loadTableOverview() async => TableOverview(tables:const[],takeoutOrders:[projection]);
  @override
  Future<FulfillmentOrderDetail> loadFulfillmentOrderDetail(FulfillmentOrder _) async => FulfillmentOrderDetail(order:projection,lines:const[]);
  @override
  Future<TakeoutDeliverySnapshot?> loadTakeoutDelivery(FulfillmentOrder _) {
    loads++;
    if(holdNext) { holdNext=false; heldValue=snapshot(); held=Completer<TakeoutDeliverySnapshot?>(); return held!.future; }
    return Future.value(snapshot());
  }
  @override
  Future<TakeoutDeliverySnapshot> dispatchTakeoutRider(FulfillmentOrder _,{bool redispatch=false}) async {
    modes.add(redispatch);mutations++; currentState='ACTIVE'; return snapshot();
  }
  @override
  Future<TakeoutDeliverySnapshot> cancelTakeoutDelivery(FulfillmentOrder _) async {
    cancels++; currentState='UNKNOWN'; return snapshot();
  }
}
Future<void> open(WidgetTester tester,IntentRepository repo,{required bool list,bool canUpdate=true,Stream<TakeoutDispatchAlert>? alerts}) async {
  tester.view.physicalSize=const Size(1280,900);tester.view.devicePixelRatio=1;
  addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
  await tester.pumpWidget(MaterialApp(home:Scaffold(body:Builder(builder:(context)=>TextButton(
    onPressed:()=>list?showFulfillmentDispatchDialog(context:context,repository:repo,canUpdate:canUpdate,dispatchAlerts:alerts)
      :showFulfillmentOrderDetail(context:context,repository:repo,order:repo.projection,canUpdate:canUpdate,dispatchAlerts:alerts), child:const Text('open'))))));
  await tester.tap(find.text('open'));await tester.pumpAndSettle();
}
Future<void> settleCommand(WidgetTester tester) async {
  await tester.pump(const Duration(milliseconds:300));
  await tester.pump(const Duration(milliseconds:300));
  if(find.byKey(const Key('pos-notice-dialog')).evaluate().isNotEmpty){
    await tester.tap(find.byKey(const Key('pos-notice-primary')));
  }
  await tester.pumpAndSettle();
}
Finder dispatchButton(bool list)=>find.byKey(Key(list?'btn-dispatch-rider-28':'takeout-dispatch-rider-button'));
void main(){
  for(final list in [false,true]){
    for(final allowed in [false,true]){
      testWidgets('${list?'list':'detail'} old initial intent cannot turn into confirmed redispatch $allowed',(tester) async {
        final repo=IntentRepository('NONE');await open(tester,repo,list:list);
        repo.currentState='CONFIRMED';repo.allowRedispatch=allowed;
        await tester.tap(dispatchButton(list));await settleCommand(tester);
        expect(repo.modes,isEmpty);
        if(allowed){
          await tester.tap(dispatchButton(list));await settleCommand(tester);
          expect(repo.modes,[true]);
        }
        await tester.pumpWidget(const SizedBox.shrink());
      });
    }
    testWidgets('${list?'list':'detail'} explicit redispatch never falls back to initial',(tester) async {
      final repo=IntentRepository('CONFIRMED');await open(tester,repo,list:list);
      repo.currentState='NONE';
      await tester.tap(dispatchButton(list));await settleCommand(tester);
      expect(repo.modes,isEmpty);
      await tester.tap(dispatchButton(list));await settleCommand(tester);
      expect(repo.modes,[false]);
      await tester.pumpWidget(const SizedBox.shrink());
    });
    testWidgets('${list?'list':'detail'} late active read cannot erase known UNKNOWN before cancel',(tester) async {
      final repo=IntentRepository('ACTIVE');final events=StreamController<TakeoutDispatchAlert>.broadcast();addTearDown(events.close);
      await open(tester,repo,list:list,alerts:events.stream);
      await tester.tap(find.byKey(Key(list?'btn-cancel-delivery-28':'takeout-cancel-delivery-button')));await tester.pumpAndSettle();
      repo.holdNext=true;
      await tester.tap(find.byKey(const Key('pos-notice-primary')));await tester.pumpAndSettle();
      expect(repo.held,isNotNull);
      repo.currentState='UNKNOWN';
      if(list){ await tester.tap(find.byTooltip('刷新订单')); }
      else{ events.add(const TakeoutDispatchAlert(eventType:'takeout_dispatch_changed',alertType:'',orderId:28,shopId:2)); }
      await tester.pump();await tester.pump();
      repo.held!.complete(repo.heldValue);await tester.pumpAndSettle();
      expect(repo.cancels,0);expect(find.text('取消结果待确认'),findsWidgets);
      await tester.pumpWidget(const SizedBox.shrink());
    });
  }
  testWidgets('read-only eligible batch control is disabled',(tester) async {
    final repo=IntentRepository('NONE');await open(tester,repo,list:true,canUpdate:false);
    final button=find.ancestor(of:find.textContaining('一键呼叫待配骑手'),matching:find.byType(FilledButton));
    expect(button,findsOneWidget);expect(tester.widget<FilledButton>(button).onPressed,isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  test('pending transport guard survives actual token and repository replacement',( ) async {
    final transport=safety.LostResponseTransport();
    final oldClient=AdminApiClient(baseUrl:'http://retoken.test',transport:transport,token:'expired-token',shopId:2);
    final original=RealTableRepository(oldClient);
    final uncertain=await original.cancelTakeoutDelivery(fixtures.order);expect(uncertain.canCancel,isFalse);
    final replacement=RealTableRepository(oldClient.copyWith(token:'renewed-token'));
    transport.denyRead=true;
    await replacement.cancelTakeoutDelivery(fixtures.order);
    transport.denyRead=false;
    final fresh=await replacement.loadTakeoutDelivery(fixtures.order);
    expect(fresh!.canCancel,isFalse);
    await replacement.cancelTakeoutDelivery(fixtures.order);expect(transport.posts,1);
    transport.state='CONFIRMED';
    expect((await replacement.loadTakeoutDelivery(fixtures.order))!.delivery.cancellation!.isConfirmed,isTrue);
    transport.state='';
    final otherShop=RealTableRepository(oldClient.copyWith(token:'another-token',shopId:3));
    expect((await otherShop.loadTakeoutDelivery(fixtures.order))!.canCancel,isTrue);
  });
  test('known pending read remains guarded after repository replacement and metadata-free read',() async {
    final transport=safety.LostResponseTransport()..state='UNKNOWN';
    final client=AdminApiClient(baseUrl:'http://pending-session.test',transport:transport,token:'old',shopId:2);
    final repo=RealTableRepository(client);expect((await repo.loadTakeoutDelivery(fixtures.order))!.canCancel,isFalse);
    transport.state='';
    final replacement=RealTableRepository(client.copyWith(token:'new'));
    expect((await replacement.loadTakeoutDelivery(fixtures.order))!.canCancel,isFalse);
    transport.state='CONFIRMED';await replacement.loadTakeoutDelivery(fixtures.order);
  });
}
