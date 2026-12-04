import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/reports/domain/daily_report.dart';
import 'package:admin_panel_flutter/src/features/cashier_shift/domain/cashier_shift.dart';
void main(){
 test('explicit invalid/null fen or contradictory unit fields cannot be replaced by another amount',(){
  for(final pair in <(Object?,Object?)>[(null,8.0),(0.5,8.0),('NaN',8.0),(123,8.0),(123,null)]){
   final fields=<String,Object?>{'total_collections_fen':pair.$1,'total_collections':pair.$2};
   expect(DailyReport.fromJson(fields).totalCollections,isNull);
   expect(CommercialZReport.fromJson(fields).actualCollections,isNull);
  }
 });
 test('consistent known fen/yuan and a provided single measure retain signed money',(){
  for(final fen in [0,-250,375]){
   final fields=<String,Object?>{'total_collections_fen':fen,'total_collections':fen/100};
   expect(DailyReport.fromJson(fields).totalCollections,fen/100);expect(CommercialZReport.fromJson(fields).actualCollections,fen/100);
  }
  expect(DailyReport.fromJson({'totalCollections':8.0}).totalCollections,8.0);
 });
}
