import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/reports/domain/daily_report.dart';
void main(){
 test('nested collection summary also preserves unavailable finite zero and signed money',(){
  for(final value in <Object?>[null,'bad','NaN','Infinity',double.nan,double.infinity]){
   expect(DailyReport.fromJson({'netRevenue':900,'summary':{'totalCollections':value}}).summary.totalCollections,isNull);
  }
  for(final value in [0.0,-2.5,3.75]){expect(DailyReport.fromJson({'summary':{'totalCollections':value}}).summary.totalCollections,value);}
 });
 test('nested unavailable attribution status cannot claim a numeric collection',(){
  expect(DailyReport.fromJson({'summary':{'status':'NOT_ATTRIBUTABLE_TO_PAYMENT_MERCHANT','totalCollections':0}}).summary.totalCollections,isNull);
 });
}
