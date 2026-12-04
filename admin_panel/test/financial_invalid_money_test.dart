import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/reports/domain/daily_report.dart';
import 'package:admin_panel_flutter/src/features/cashier_shift/domain/cashier_shift.dart';
void main(){
 test('invalid nonfinite or fractional fen is unavailable and cannot fall through to sales/detail',(){
  for(final bad in <Object?>[0.5,-1.25,'bad','NaN','Infinity',double.nan,double.infinity,1e30]){
   expect(DailyReport.fromJson({'netRevenue':900,'total_collections_fen':bad}).totalCollections,isNull,reason:'invalid fen $bad');
   expect(CommercialZReport.fromJson({'total_collections_fen':bad,'daily_detail':{'totalCollections':800}}).actualCollections,isNull,reason:'invalid fen cannot use detail $bad');
   expect(DailyReportReceivableSummary.fromJson({'collected_fen':bad}).collectedAmount,isNull);
   final recharge=MemberRechargeSummary.fromJson({'principal_fen':bad,'success_count':bad});expect(recharge.principal,isNull);expect(recharge.successCount,isNull);
  }
 });
 test('explicit unavailable scope overrides contradictory numeric financial values',(){
  expect(DailyReport.fromJson({'status':'NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT','totalCollectionsFen':12345}).totalCollections,isNull);
  expect(MemberRechargeSummary.fromJson({'status':'NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT','principal_fen':12345,'success_count':2}).successCount,isNull);
 });
 test('nonfinite currency cells do not display fake zero',(){
  for(final bad in <Object?>['bad','NaN','Infinity',double.nan,double.infinity]){expect(formatFinancialMoney(bad,currency:true),'未提供');}
 });
}
