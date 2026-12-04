import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/cashier_shift/domain/cashier_shift.dart';
import 'package:admin_panel_flutter/src/features/cashier_shift/presentation/cashier_shift_workbench.dart';
void main(){
 for(final width in [390.0,1440.0]){
  for(final closed in [false,true]){
   testWidgets('readonly report header fits $width closed $closed without overflow',(tester)async{
    await tester.binding.setSurfaceSize(Size(width,1200));addTearDown(()=>tester.binding.setSurfaceSize(null));
    final report=CommercialZReport.fromJson({'is_closed':closed,'business_day':'2026-10-01','total_collections_fen':0});
    await tester.pumpWidget(MaterialApp(home:Scaffold(body:CashierZReportPage(report:report,onPrint:(){}))));await tester.pumpAndSettle();
    final layoutException=tester.takeException();
    expect(layoutException,isNull,reason:'existing readonly header title and full status badge must fit the required viewport');
    expect(find.text(closed?'CLOSED (已关账)':'PREVIEW (实时预览)'),findsOneWidget);
    expect(find.text(closed?'关账快照已锁定':'营业中实时预览 (未关账)'),findsOneWidget);
   });
  }
 }
}
