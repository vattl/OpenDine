import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/reports/domain/daily_report.dart';
import 'package:admin_panel_flutter/src/features/cashier_shift/domain/cashier_shift.dart';
import 'package:admin_panel_flutter/src/features/cashier_shift/presentation/cashier_shift_workbench.dart';
void main() {
 test('explicit unknown collection never becomes zero or net sales', () {
  final r=DailyReport.fromJson({'netRevenue':900,'total_collections_fen':null,'receivable_summary':{'status':'NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT','collected_fen':null}});
  expect(r.totalCollections,isNull);expect(r.receivableSummary!.collectedAmount,isNull);
  final z=CommercialZReport.fromJson({'sales_summary':{'net_sales_fen':90000},'total_collections_fen':null,'daily_detail':{'totalCollections':800}});
  expect(z.actualCollections,isNull);
 });
 test('zero and signed refund collections remain their actual values', () {
  for(final fen in [0,-250,375]){
   expect(DailyReport.fromJson({'netRevenue':900,'total_collections_fen':fen}).totalCollections,fen/100);
   expect(CommercialZReport.fromJson({'total_collections_fen':fen}).actualCollections,fen/100);
  }
 });
 test('unavailable recharge amounts and counts are not invented zeros', () {
  final r=MemberRechargeSummary.fromJson({'status':'NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT','principal_fen':null,'gift_fen':null,'success_count':null});
  expect(r.principal,isNull);expect(r.gift,isNull);expect(r.successCount,isNull);expect(r.creditedTotal,isNull);
 });
 test('CSV preserves unknown separately from actual zero and negative funds', () {
  final unknown=generateCommercialZReportCsv(CommercialZReport.fromJson({'total_collections_fen':null,'receivable_summary':{'status':'NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT','collected_fen':null}}));
  expect(unknown,contains('"实际收款合计 (已入账)","未提供"'));
  expect(unknown,contains('"当期应收回款 (Collected)","未提供"'));
  for(final fen in [0,-250,375]){
   final csv=generateCommercialZReportCsv(CommercialZReport.fromJson({'total_collections_fen':fen}));
   expect(csv,contains('"实际收款合计 (已入账)","${(fen/100).toStringAsFixed(2)}"'));
  }
 });
}
