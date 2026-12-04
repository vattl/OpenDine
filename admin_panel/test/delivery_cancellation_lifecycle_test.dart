import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'package:admin_panel_flutter/src/features/tables/data/real_table_repository.dart';
import 'package:admin_panel_flutter/src/features/tables/domain/takeout_delivery.dart';
import 'delivery_cancellation_intent_test.dart' as intent;
import 'delivery_cancellation_viewport_test.dart' as fixtures;
Map<String,Object?> payload(int attempt,String state,{String op='op',int refund=0,String? fee})=>{'order':{'refund_amount':refund},'delivery':{'zsq_dispatch_attempts':attempt,'zsq_open_order_id':100+attempt,'dispatch_status':'delivering','zsq_dispatch_status':'dispatched','zsq_phase':'TO_USER',if(state.isNotEmpty)'cancellation':{'operationId':op,'cancellationState':state,'canRedispatch':state=='CONFIRMED',if(fee!=null)'liabilityFeeYuan':fee}}};
class BatchTransport implements HttpTransport {
 Map<String,Object?> data=payload(1,'UNKNOWN');
 Map<String,Object?>? postData;
 int posts=0;
 Completer<HttpResponseData>? hold;
 Completer<HttpResponseData>? holdPost;
 @override Future<HttpResponseData> send({required String method,required Uri uri,required Map<String,String> headers,String? body,List<int>? bodyBytes})async{
  if(uri.path.contains('tracking'))return HttpResponseData(statusCode:503,body:'{}');
  if(method=='POST'){posts++;if(holdPost!=null)return holdPost!.future;if(postData==null)throw TimeoutException('lost');return HttpResponseData(statusCode:200,body:jsonEncode({'code':0,...postData!}));}
  if(hold!=null){final pending=hold!;hold=null;return pending.future;}
  return HttpResponseData(statusCode:200,body:jsonEncode({'code':0,...data}));
 }
}
class FailedRepository extends intent.IntentRepository{
 FailedRepository():super('ACTIVE');
 @override TakeoutDeliverySnapshot snapshot()=>TakeoutDeliverySnapshot.fromJson({'delivery':{'dispatch_status':'dispatch_failed','zsq_dispatch_status':'failed','zsq_phase':'WAITING_RIDER','zsq_open_order_id':0}});
}
void main(){
 for(final list in [false,true]){
 testWidgets('${list?'list':'detail'} stale initial refuses fresh active delivery',(t)async{
 final r=intent.IntentRepository('NONE');await intent.open(t,r,list:list);r.currentState='ACTIVE';await t.tap(intent.dispatchButton(list));await intent.settleCommand(t);expect(r.modes,isEmpty);await t.pumpWidget(const SizedBox.shrink());});
 testWidgets('${list?'list':'detail'} initial failure retry preserves initial endpoint',(t)async{
 final r=FailedRepository();await intent.open(t,r,list:list);await t.tap(intent.dispatchButton(list));await intent.settleCommand(t);expect(r.modes,[false]);await t.pumpWidget(const SizedBox.shrink());});
 }
 testWidgets('list disposed during fresh read does not mutate',(t)async{
 final r=intent.IntentRepository('NONE');await intent.open(t,r,list:true);r.holdNext=true;await t.tap(intent.dispatchButton(true));await t.pump();await t.pumpWidget(const SizedBox.shrink());r.held!.complete(r.heldValue);await t.pumpAndSettle();expect(r.modes,isEmpty);expect(t.takeException(),isNull);});
 test('repository retains current batch against old confirmed and clears on new batch',()async{
 final tr=BatchTransport();final client=AdminApiClient(baseUrl:' http://batch-cycle.test/ ',shopId:2,token:'a',transport:tr);final r=RealTableRepository(client);
 tr.data=payload(2,'UNKNOWN',op:'new');await r.loadTakeoutDelivery(fixtures.order);
 tr.data=payload(1,'CONFIRMED',op:'old');final old=await r.loadTakeoutDelivery(fixtures.order);expect(old!.cancellation!.state,'UNKNOWN');expect(old.delivery.dispatchAttempts,2);
 tr.data=payload(2,'');final rebound=RealTableRepository(client.copyWith(token:'b'));expect((await rebound.loadTakeoutDelivery(fixtures.order))!.cancellation!.operationId,'new');
 tr.data=payload(3,'');final next=await rebound.loadTakeoutDelivery(fixtures.order);expect(next!.cancellation,isNull);expect(next.canCancel,isTrue);
 });
 test('actual concurrent old confirmed cannot unlock a newer batch',()async{
 final tr=BatchTransport();final r=RealTableRepository(AdminApiClient(baseUrl:'http://concurrent-batches.test',shopId:2,transport:tr));
 final delayed=Completer<HttpResponseData>();tr.hold=delayed;final older=r.loadTakeoutDelivery(fixtures.order);await Future<void>.delayed(Duration.zero);
 tr.data=payload(2,'UNKNOWN',op:'new');await r.loadTakeoutDelivery(fixtures.order);
 delayed.complete(HttpResponseData(statusCode:200,body:jsonEncode({'code':0,...payload(1,'CONFIRMED',op:'old')})));
 final result=await older;expect(result!.delivery.dispatchAttempts,2);expect(result.cancellation!.operationId,'new');expect(result.canRedispatch,isFalse);
 });
 test('late dispatch acknowledgment cannot clear newer pending batch',()async{
 final tr=BatchTransport()..data=payload(1,'');final r=RealTableRepository(AdminApiClient(baseUrl:'http://late-ack.test',shopId:2,transport:tr));await r.loadTakeoutDelivery(fixtures.order);
 final delayed=Completer<HttpResponseData>();tr.holdPost=delayed;final write=r.dispatchTakeoutRider(fixtures.order);await Future<void>.delayed(Duration.zero);
 tr.data=payload(2,'UNKNOWN',op:'new');await r.loadTakeoutDelivery(fixtures.order);
 delayed.complete(HttpResponseData(statusCode:200,body:jsonEncode({'code':0,...payload(1,'')})));
 final result=await write;expect(result.delivery.dispatchAttempts,2);expect(result.cancellation!.operationId,'new');
 });
 test('late authorization rejection cannot erase observed newer pending',()async{
 final tr=BatchTransport()..data=payload(1,'');final r=RealTableRepository(AdminApiClient(baseUrl:'http://late-denial.test',shopId:2,transport:tr));await r.loadTakeoutDelivery(fixtures.order);
 final delayed=Completer<HttpResponseData>();tr.holdPost=delayed;final write=r.cancelTakeoutDelivery(fixtures.order);final failure=expectLater(write,throwsA(isA<ApiException>()));await Future<void>.delayed(Duration.zero);
 tr.data=payload(2,'UNKNOWN',op:'new');await r.loadTakeoutDelivery(fixtures.order);
 delayed.complete(HttpResponseData(statusCode:403,body:jsonEncode({'code':403})));await failure;
 tr.data=payload(2,'');expect((await r.loadTakeoutDelivery(fixtures.order))!.cancellation!.operationId,'new');
 });
 test('same operation confirmed is monotonic and independent facts refresh',()async{
 final tr=BatchTransport();final r=RealTableRepository(AdminApiClient(baseUrl:'http://batch-facts.test',shopId:2,transport:tr));
 tr.data=payload(1,'UNKNOWN',fee:'2.50');await r.loadTakeoutDelivery(fixtures.order);
 tr.data=payload(1,'',refund:10);final missing=await r.loadTakeoutDelivery(fixtures.order);expect(missing!.cancellation!.transportUncertain,isFalse);expect(missing.cancellation!.liabilityFeeYuan,'2.50');expect(missing.orderFacts!.refundLabel,contains('10'));
 tr.data=payload(1,'CONFIRMED',fee:'3.00');await r.loadTakeoutDelivery(fixtures.order);
 tr.data=payload(1,'REQUESTED');final late=await r.loadTakeoutDelivery(fixtures.order);expect(late!.cancellation!.state,'CONFIRMED');expect(late.cancellation!.liabilityFeeYuan,'3.00');
 });
 test('successful pending cancel is retained across actual repo reconstruction',()async{
 final tr=BatchTransport()..data=payload(1,'')..postData=payload(1,'REQUESTED',op:'write-op');final c=AdminApiClient(baseUrl:'http://batch-write.test',shopId:2,transport:tr);final r=RealTableRepository(c);await r.loadTakeoutDelivery(fixtures.order);await r.cancelTakeoutDelivery(fixtures.order);final replacement=RealTableRepository(c.copyWith(token:'b'));final s=await replacement.loadTakeoutDelivery(fixtures.order);expect(s!.cancellation!.operationId,'write-op');await replacement.cancelTakeoutDelivery(fixtures.order);expect(tr.posts,1);
 });
}
