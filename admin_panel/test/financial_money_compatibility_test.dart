import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/reports/domain/daily_report.dart';
import 'package:admin_panel_flutter/src/features/cashier_shift/domain/cashier_shift.dart';
import 'package:admin_panel_flutter/src/features/cashier_shift/presentation/cashier_shift_workbench.dart';
void main(){
 test('missing collections are not inferred from sales',(){
  expect(DailyReport.fromJson({'netRevenue':900}).totalCollections,isNull);
  expect(CommercialZReport.fromJson({'sales_summary':{'net_sales_fen':90000}}).actualCollections,isNull);
 });
 test('legacy recorded values remain visible despite nondefault merchant identity',(){
  final json=<String,Object?>{'merchant_key':'small_amount','status':'LEGACY_RECORDED','netRevenue':900,'total_collections_fen':12345,'financial_bridge':{'status':'NOT_RECORDED'},'receivable_summary':{'status':'LEGACY_RECORDED','charged_fen':900,'collected_fen':400,'writeoff_fen':100,'reversed_fen':50,'outstanding_fen':350}};
  expect(DailyReport.fromJson(json).totalCollections,123.45);
  final z=CommercialZReport.fromJson(json);expect(z.actualCollections,123.45);expect(z.receivables!.collectedAmount,4);
  expect(generateCommercialZReportCsv(z),contains('"实际收款合计 (已入账)","123.45"'));
 });
 test('explicit unavailable scope wins over fallback numbers but legacy is distinct',(){
  final z=CommercialZReport.fromJson({'total_collections_fen':0,'financial_bridge':{'status':'OBSERVED','ancillary_scope':'NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT'}});
  expect(z.actualCollections,isNull);
  expect(DailyReportReceivableSummary.fromJson({'status':'NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT','collected_fen':0}).collectedAmount,isNull);
 });
 test('existing financial formatter preserves unknown zero negative and positive without fake currency',(){
  expect(formatFinancialMoney(null,currency:true),'未提供');expect(formatFinancialMoney(0,currency:true),'¥ 0.00');expect(formatFinancialMoney(-2.5,currency:true),'¥ -2.50');expect(formatFinancialMoney(3.75),'3.75');
 });
}
