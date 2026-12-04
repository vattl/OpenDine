package com.lanf.payment.service;
import com.lanf.entity.*;
import com.lanf.mapper.*;
import com.lanf.service.*;
import com.lanf.service.impl.DrawerSessionServiceImpl;
import java.lang.reflect.*;
import static com.lanf.payment.service.ProviderRefundProtocolMySqlTest.*;
/** Real mapper/store wiring, with explicit row-zero fault injection only. No guessed successful money. */
final class ProviderUncheckoutFixture {
 boolean zeroCashInsert,zeroCouponUpdate;static boolean created;
 DrawerSessionService drawer;UserCouponMapper coupons;
 static ProviderUncheckoutFixture install(CashierCheckoutService cashier){
  ProviderUncheckoutFixture f=new ProviderUncheckoutFixture();
  if(!created){for(String table:new String[]{"t_cash_movement","t_drawer_session","t_user_coupon","t_shift"})db.execute("DROP TABLE IF EXISTS "+table);entityTable(CashMovement.class,"t_cash_movement");entityTable(DrawerSession.class,"t_drawer_session");entityTable(UserCoupon.class,"t_user_coupon");entityTable(Shift.class,"t_shift");created=true;}
  for(String table:new String[]{"t_cash_movement","t_drawer_session","t_user_coupon","t_shift"})db.update("DELETE FROM "+table);
  for(Class<?> mapper:new Class[]{CashMovementMapper.class,DrawerSessionMapper.class,UserCouponMapper.class})if(!ss.getConfiguration().hasMapper(mapper))ss.getConfiguration().addMapper(mapper);
  db.update("INSERT INTO t_drawer_session(id,session_no,shop_id,terminal_id,drawer_code,state,opened_by,opening_float_fen) VALUES(1,'SYNTHETIC-DEFAULT',7,'POS-01','DEFAULT','OPEN',77,1000)");db.update("UPDATE t_drawer_session SET business_day=? WHERE id=1",java.time.LocalDate.now().toString());
  db.update("INSERT INTO t_cash_movement(id,movement_no,drawer_session_id,shop_id,movement_type,amount_fen,current_balance_fen,operator_id) VALUES(1,'OPEN-1',1,7,'OPENING_FLOAT',1000,1000,77)");
  CashMovementMapper realCash=ss.getMapper(CashMovementMapper.class);
  CashMovementMapper cash=(CashMovementMapper)Proxy.newProxyInstance(CashMovementMapper.class.getClassLoader(),new Class[]{CashMovementMapper.class},(o,m,args)->{if(f.zeroCashInsert&&m.getName().equals("insert"))return 0;try{return m.invoke(realCash,args);}catch(InvocationTargetException e){throw e.getCause();}});
  UserCouponMapper realCoupon=ss.getMapper(UserCouponMapper.class);
  f.coupons=(UserCouponMapper)Proxy.newProxyInstance(UserCouponMapper.class.getClassLoader(),new Class[]{UserCouponMapper.class},(o,m,args)->{if(f.zeroCouponUpdate&&m.getName().startsWith("update"))return 0;try{return m.invoke(realCoupon,args);}catch(InvocationTargetException e){throw e.getCause();}});
  DrawerSessionServiceImpl drawer=new DrawerSessionServiceImpl();field(drawer,"baseMapper",ss.getMapper(DrawerSessionMapper.class));field(drawer,"cashMovementMapper",cash);f.drawer=proxy(drawer);field(cashier,"drawerSessionService",f.drawer);field(cashier,"userCouponMapper",f.coupons);return f;
 }
 static void seedCoupon(){db.update("INSERT INTO t_user_coupon(id,user_openid,order_no,status,use_time) VALUES(1,'original','ORD-1',1,'2026-11-15 12:00:00')");}
}
