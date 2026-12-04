import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/core/http_transport.dart';
import 'package:admin_panel_flutter/src/features/tables/data/real_table_repository.dart';
import 'package:admin_panel_flutter/src/features/tables/domain/dining_table.dart';
import 'package:admin_panel_flutter/src/features/tables/domain/takeout_delivery.dart';
import 'package:admin_panel_flutter/src/features/tables/domain/takeout_dispatch_alert.dart';
import 'package:admin_panel_flutter/src/features/tables/presentation/fulfillment_order_detail_dialog.dart';
import 'delivery_cancellation_viewport_test.dart' as fixtures;

const waitingOrder = FulfillmentOrder(id: 28, type: FulfillmentType.takeout,
  status: FulfillmentStatus.waiting, pickupCode: 'A028', orderNo: 'ORDER28',
  receivingStatus: 'rec_order', dispatchStatus: 'cancelled', amount: 68);
class SafetyRepository extends fixtures.CancellationRepository {
  SafetyRepository(this.currentState, {this.waiting = false, this.loseResponse = false, this.noCourierYet = false}) : super(currentState);
  String currentState;
  final bool waiting;
  final bool loseResponse;
  final bool noCourierYet;
  int cancels = 0;
  @override
  Future<TableOverview> loadTableOverview() async => TableOverview(tables: const [], takeoutOrders: [waiting ? waitingOrder : fixtures.order]);
  @override
  Future<TakeoutDeliverySnapshot?> loadTakeoutDelivery(FulfillmentOrder _) async {
    loads++;
    return TakeoutDeliverySnapshot.fromJson({'delivery': {
      'dispatch_status': waiting && noCourierYet && currentState.isEmpty ? 'submitted' : 'delivering', 'zsq_dispatch_status': waiting && noCourierYet && currentState.isEmpty ? '' : 'dispatched',
      'zsq_phase': waiting && noCourierYet && currentState.isEmpty ? '' : 'TO_USER', 'zsq_open_order_id': noCourierYet ? 0 : 101,
      if (currentState.isNotEmpty) 'cancellation': {'operationId': 'op', 'cancellationState': currentState, 'canRedispatch': currentState == 'CONFIRMED'},
    }});
  }
  @override
  Future<TakeoutDeliverySnapshot> cancelTakeoutDelivery(FulfillmentOrder _) async {
    cancels++;
    if (loseResponse) throw TimeoutException('response lost');
    return (await loadTakeoutDelivery(fixtures.order))!;
  }
}
class LostResponseTransport implements HttpTransport {
  int posts = 0;
  int reads = 0;
  bool denyRead = false;
  bool denyWrite = false;
  String state = '';
  @override
  Future<HttpResponseData> send({required String method, required Uri uri,
    required Map<String,String> headers, String? body, List<int>? bodyBytes}) async {
    if (method == 'POST') {
      posts++;
      if (denyWrite) return HttpResponseData(statusCode: 403, body: jsonEncode({'code':403,'msg':'forbidden'}));
      throw TimeoutException('cancel response lost after submission');
    }
    reads++;
    if (denyRead) return HttpResponseData(statusCode:403, body: jsonEncode({'code':403,'msg':'forbidden'}));
    return HttpResponseData(statusCode:200, body: jsonEncode({'code':0,'delivery': {
      'zsq_open_order_id': 101, 'dispatch_status':'delivering', 'zsq_dispatch_status':'dispatched','zsq_phase':'TO_USER',
      if (state.isNotEmpty) 'cancellation': {'operationId':'op','cancellationState':state,'canRedispatch':false},
    }}));
  }
}
Future<void> open(WidgetTester tester, SafetyRepository repo, {bool list=false, bool canUpdate=true, Stream<TakeoutDispatchAlert>? alerts}) async {
  tester.view.physicalSize = const Size(1280,900); tester.view.devicePixelRatio=1;
  addTearDown(tester.view.resetPhysicalSize); addTearDown(tester.view.resetDevicePixelRatio);
  await tester.pumpWidget(MaterialApp(home: Scaffold(body: Builder(builder:(context)=> TextButton(
    onPressed:()=> list ? showFulfillmentDispatchDialog(context:context, repository:repo,canUpdate:canUpdate)
      : showFulfillmentOrderDetail(context:context,repository:repo,order:fixtures.order,canUpdate:canUpdate,dispatchAlerts:alerts), child:const Text('open'))))));
  await tester.tap(find.text('open')); await tester.pumpAndSettle();
}
void main() {
  for (final state in ['REQUESTED','UNKNOWN']) {
    testWidgets('batch normal entry excludes $state cancellation', (tester) async {
      final repo=SafetyRepository(state,waiting:true); await open(tester,repo,list:true);
      final batch=find.textContaining('一键呼叫待配骑手');
      if (batch.evaluate().isNotEmpty) { await tester.tap(batch); await tester.pumpAndSettle(); }
      expect(repo.mutations,0);
      await tester.pumpWidget(const SizedBox.shrink());
    });
  }
  testWidgets('batch rereads eligibility immediately before each command', (tester) async {
    final repo=SafetyRepository('',waiting:true,noCourierYet:true); await open(tester,repo,list:true);
    repo.currentState='REQUESTED';
    await tester.tap(find.textContaining('一键呼叫待配骑手')); await tester.pumpAndSettle();
    expect(repo.mutations,0);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('confirmation rechecks a pending state received while modal is open', (tester) async {
    final repo=SafetyRepository(''); final events=StreamController<TakeoutDispatchAlert>.broadcast(); addTearDown(events.close);
    await open(tester,repo,alerts:events.stream);
    await tester.tap(find.byKey(const Key('takeout-cancel-delivery-button'))); await tester.pumpAndSettle();
    repo.currentState='UNKNOWN';
    events.add(const TakeoutDispatchAlert(eventType:'takeout_dispatch_changed',alertType:'',orderId:28,shopId:2));
    await tester.pump(); await tester.pump();
    await tester.tap(find.text('确认取消')); await tester.pumpAndSettle();
    expect(repo.cancels,0);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('lost cancel response makes detail query-only immediately', (tester) async {
    final repo=SafetyRepository('',loseResponse:true); await open(tester,repo);
    await tester.tap(find.byKey(const Key('takeout-cancel-delivery-button'))); await tester.pumpAndSettle();
    await tester.tap(find.text('确认取消')); await tester.pumpAndSettle();
    if(find.text('确定').evaluate().isNotEmpty) { await tester.tap(find.text('确定')); await tester.pumpAndSettle(); }
    expect(repo.cancels,1);
    expect(find.byKey(const Key('takeout-cancel-delivery-button')),findsNothing);
    expect(find.text('刷新配送状态'),findsOneWidget);
    await tester.tap(find.text('刷新配送状态')); await tester.pumpAndSettle();
    expect(find.byKey(const Key('takeout-cancel-delivery-button')),findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('read-only detail can query while unable to dispatch', (tester) async {
    final repo=SafetyRepository('CONFIRMED'); await open(tester,repo,canUpdate:false);
    expect(find.text('刷新配送状态'),findsOneWidget);
    await tester.tap(find.text('刷新配送状态')); await tester.pumpAndSettle(); expect(repo.mutations,0);
    expect(find.byKey(const Key('takeout-dispatch-rider-button')),findsNothing);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('read-only list does not grant server-eligible redispatch', (tester) async {
    final repo=SafetyRepository('CONFIRMED'); await open(tester,repo,list:true,canUpdate:false);
    expect(tester.widget<OutlinedButton>(find.byKey(const Key('btn-dispatch-rider-28'))).onPressed,isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  test('real repository queries after lost response and never blindly replays after reauthorization', () async {
    final transport=LostResponseTransport();
    final repo=RealTableRepository(AdminApiClient(baseUrl:'http://api.test',transport:transport,token:'t',shopId:2));
    TakeoutDeliverySnapshot? snapshot;
    try { snapshot=await repo.cancelTakeoutDelivery(fixtures.order); } catch (_) {}
    expect(snapshot,isNotNull); expect(transport.reads,greaterThan(0));
    expect(snapshot!.canCancel,isFalse); expect(snapshot.canRedispatch,isFalse);
    transport.denyRead=true;
    try { await repo.cancelTakeoutDelivery(fixtures.order); } catch (_) {}
    transport.denyRead=false;
    final after=await repo.cancelTakeoutDelivery(fixtures.order);
    expect(after.canCancel,isFalse); expect(transport.posts,1);
    transport.state='REQUESTED';
    expect((await repo.loadTakeoutDelivery(fixtures.order))!.canCancel,isFalse);
  });  test('explicit permission rejection is not treated as a lost-response acknowledgment', () async {
    final transport=LostResponseTransport()..denyWrite=true;
    final repo=RealTableRepository(AdminApiClient(baseUrl:'http://explicit-denial.test',transport:transport,token:'t',shopId:2));
    Object? failure;
    try { await repo.cancelTakeoutDelivery(fixtures.order); } catch(error) { failure=error; }
    expect(failure,isA<ApiException>()); expect(transport.posts,1); expect(transport.reads,0);
    transport.denyWrite=false; transport.state='REQUESTED';
    final result=await repo.cancelTakeoutDelivery(fixtures.order);
    expect(result.canCancel,isFalse); expect(transport.posts,2);
  });

}
