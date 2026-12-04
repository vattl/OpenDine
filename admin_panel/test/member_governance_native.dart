// LOCAL SYNTHETIC ONLY: separate test entry, never imported by product main.
import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:admin_panel_flutter/src/core/admin_api_client.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/data/real_cashier_member_repository.dart';
import 'package:admin_panel_flutter/src/features/cashier_member/presentation/cashier_member_page.dart';
import 'package:admin_panel_flutter/src/features/cashier_shell/presentation/cashier_app_theme.dart';
import 'fake_http_transport.dart';
void main(){
 WidgetsFlutterBinding.ensureInitialized();
 final transport=FakeHttpTransport({'GET /admin/member/duplicates':jsonEncode({'code':0,'data':[{'phone':'13800138000','duplicateCount':2,'totalBalance':280,'totalPoints':340,'accounts':[{'id':101,'balance':180,'principal_balance':160,'gift_balance':20,'points':240},{'id':102,'balance':100,'principal_balance':80,'gift_balance':20,'points':100}]}]}),'POST /admin/order/getUserInfo':jsonEncode({'code':0,'user':[],'total':0}),'GET /admin/member/stats':jsonEncode({'code':0,'memberCount':0})});
 final repository=RealCashierMemberRepository(AdminApiClient(baseUrl:'https://synthetic.test',transport:transport,shopId:9));
 runApp(MaterialApp(debugShowCheckedModeBanner:false,theme:CashierAppTheme.light(),home:Scaffold(body:CashierMemberPage(repository:repository,isSuperAdmin:true,currentAccount:'LOCAL-SYNTHETIC-HQ'))));
 Timer.periodic(const Duration(milliseconds:200),(timer){
  bool opened=false;
  void visit(Element e){final w=e.widget;if(w is OutlinedButton && w.child is Text && (w.child as Text).data=='处理重复账号' && w.onPressed!=null){w.onPressed!();opened=true;return;}if(!opened)e.visitChildren(visit);}
  final root=WidgetsBinding.instance.rootElement;if(root!=null)visit(root);
  if(opened || timer.tick>50)timer.cancel();
 });
}
