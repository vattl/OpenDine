import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/cashier_shift/domain/cashier_shift.dart';
import 'package:admin_panel_flutter/src/features/cashier_shift/presentation/cashier_shift_workbench.dart';
void main(){
 for(final width in [390.0,1440.0]){
  for(final entry in <(Object?,String,bool)>[(null,'未提供',false),(0,'¥ 0.00',false),(-250,'¥ -2.50',false),(375,'¥ 3.75',false),(12345,'¥ 123.45',true)]){
   testWidgets('existing collection cell $width ${entry.$1} legacy ${entry.$3}',(tester)async{
    await tester.binding.setSurfaceSize(Size(width,1200));addTearDown(()=>tester.binding.setSurfaceSize(null));
    final report=CommercialZReport.fromJson({'shop_name':'synthetic','sales_summary':{'net_sales':900.0},'total_collections_fen':entry.$1,'financial_bridge':{'status':entry.$3?'NOT_RECORDED':'OBSERVED','ancillary_scope':entry.$1==null?'NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT':'SHOP_MERCHANT_1_NOT_PAYMENT_MERCHANT_ATTRIBUTION'},'receivable_summary':{'status':entry.$3?'LEGACY_RECORDED':entry.$1==null?'NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT':'OBSERVED_SHOP_SCOPE','charged_fen':entry.$1==null?null:0,'collected_fen':entry.$1,'writeoff_fen':entry.$1==null?null:0,'reversed_fen':entry.$1==null?null:0,'outstanding_fen':entry.$1==null?null:0}});
    await tester.pumpWidget(MaterialApp(home:Scaffold(body:CashierZReportPage(report:report,onPrint:(){}))));await tester.pumpAndSettle();
    final cells=find.ancestor(of:find.text('实际收款合计 (已入账)'),matching:find.byType(Column));expect(cells,findsWidgets);final row=cells.first;
    expect(find.descendant(of:row,matching:find.text(entry.$2)),findsOneWidget);
    expect(find.text('¥ 未提供'),findsNothing);
    expect(tester.takeException(),isNull);
   });
  }
 }
}
