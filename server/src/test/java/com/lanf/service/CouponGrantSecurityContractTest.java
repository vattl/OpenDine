package com.lanf.service;

import com.lanf.controller.CouponController;
import com.lanf.controller.admin.AdminCouponController;
import com.lanf.dto.R;
import com.lanf.dto.ReceiveCouponDTO;
import com.lanf.entity.Coupon;
import com.lanf.filter.CachedBodyHttpServletRequest;
import com.lanf.interceptor.UserIdentityInterceptor;
import com.lanf.interceptor.SysInterceptor;
import com.lanf.mapper.CouponMapper;
import com.lanf.security.JwtTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.method.HandlerMethod;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Production interceptor/controller negative controls; no missing-auth assertion based on NoAuth. */
public class CouponGrantSecurityContractTest {
 static final JwtTokenService TOKENS=new JwtTokenService("wi130-synthetic-secret-at-least-32-bytes", "");
 static final JwtTokenService WRONG=new JwtTokenService("wi130-another-synthetic-secret-32-bytes", "");
 boolean token(String route,String supplied,String token) throws Exception {
  MockHttpServletRequest raw=new MockHttpServletRequest("POST",route);raw.setRequestURI(route);raw.setContentType("application/json");raw.setContent(("{\"openid\":\""+supplied+"\",\"coupon_id\":1}").getBytes(StandardCharsets.UTF_8));if(token!=null)raw.addHeader("X-User-Token",token);
  UserIdentityInterceptor i=new UserIdentityInterceptor();ReflectionTestUtils.setField(i,"jwtTokenService",TOKENS);
        com.lanf.mapper.UserMapper loginOrigins = org.mockito.Mockito.mock(com.lanf.mapper.UserMapper.class);
        org.mockito.Mockito.when(loginOrigins.validRawLogin("original")).thenReturn(1);
        org.mockito.Mockito.when(loginOrigins.activeIdentityEpoch("original")).thenReturn(1L);
        org.springframework.test.util.ReflectionTestUtils.setField(i, "loginOrigins", loginOrigins);
  CouponController c=new CouponController(mock(ICouponService.class),mock(IUserService.class));
  return i.preHandle(new CachedBodyHttpServletRequest(raw),new MockHttpServletResponse(),new HandlerMethod(c,CouponController.class.getMethod("receiveCoupon",ReceiveCouponDTO.class)));
 }
 @Test void customerReceiveMissingTokenRejected() throws Exception {assertFalse(token("/coupon/receive","original",null));}
 @Test void customerReceiveForgedTokenRejected() throws Exception {assertFalse(token("/coupon/receive","original",WRONG.createToken("original","user",60000,null)));}
 @Test void customerReceiveTokenBodyMismatchRejected() throws Exception {assertFalse(token("/coupon/receive","other",TOKENS.createToken("original","user",60000,null)));}
 @Test void customerReceiveVerifiedIdentityStillAllowed() throws Exception {assertTrue(token("/coupon/receive","original",TOKENS.createToken("original","user",60000,null)));}
 @Test void privateCouponReadRequiresOwnToken() throws Exception {assertFalse(token("/coupon/getUserCoupon","other",TOKENS.createToken("original","user",60000,null)));}
 @Test void redeemRequiresVerifiedAttributeInsteadOfHeaderFallback(){ICouponService s=mock(ICouponService.class);when(s.redeemForCustomer(anyString(),anyString())).thenReturn(R.success(new HashMap<>()));CouponController c=new CouponController(s,mock(IUserService.class));MockHttpServletRequest req=new MockHttpServletRequest();req.addHeader("X-Openid","other");req.addParameter("openid","other");R<?> result=c.redeemByCode(null,null,"one-use",req);assertNotEquals(Integer.valueOf(0),result.getCode(),"unverified header/query fallback is not trusted provenance");verifyNoInteractions(s);}
 @Test void redeemUsesVerifiedAttribute(){ICouponService s=mock(ICouponService.class);when(s.redeemForCustomer("original","one-use")).thenReturn(R.success(new HashMap<>()));IUserService users=mock(IUserService.class);
  CouponController c=new CouponController(s,users);
  com.lanf.security.MemberAssetAccess access=mock(com.lanf.security.MemberAssetAccess.class);
  ReflectionTestUtils.setField(c,"memberAssets",access);
  when(access.requireOwner("original")).thenReturn(1);
  com.lanf.entity.User owner=new com.lanf.entity.User();owner.setOpenid("original");
  when(users.getById(1)).thenReturn(owner);
  MockHttpServletRequest req=new MockHttpServletRequest();req.setAttribute(UserIdentityInterceptor.ATTR_USER_OPENID,"original");assertEquals(Integer.valueOf(0),c.redeemByCode(null,null,"one-use",req).getCode());verify(s).redeemForCustomer("original","one-use");}
 @Test void adminGrantRejectsTemplateOutsideResolvedShop(){AdminCouponController c=new AdminCouponController();CouponMapper m=mock(CouponMapper.class);ICouponService s=mock(ICouponService.class);MockHttpServletRequest req=new MockHttpServletRequest();req.setAttribute(SysInterceptor.ATTR_RESOLVED_SHOP_ID,2);ReflectionTestUtils.setField(c,"couponMapper",m);ReflectionTestUtils.setField(c,"couponService",s);ReflectionTestUtils.setField(c,"httpServletRequest",req);Coupon template=new Coupon();template.setId(1L);template.setApply_shop_ids("[1]");when(m.selectById(1L)).thenReturn(template);Map<String,Object> body=new HashMap<>();body.put("couponId",1L);body.put("openid","original");assertEquals(4003,c.userCouponGrant(body).get("code"));verifyNoInteractions(s);}
 @Test void publicAvailableCouponBrowseWithoutOpenidAllowed() throws Exception {
  MockHttpServletRequest raw=new MockHttpServletRequest("POST","/coupon/getAvailable");
  raw.setRequestURI("/coupon/getAvailable");
  raw.setContentType("application/json");
  raw.setContent("{\"shop_id\":3}".getBytes(StandardCharsets.UTF_8));
  UserIdentityInterceptor i=new UserIdentityInterceptor();
  ReflectionTestUtils.setField(i,"jwtTokenService",TOKENS);
  CouponController c=new CouponController(mock(ICouponService.class),mock(IUserService.class));
  assertTrue(i.preHandle(new CachedBodyHttpServletRequest(raw),new MockHttpServletResponse(),
          new HandlerMethod(c,CouponController.class.getMethod("getAvailableCoupons",Map.class,javax.servlet.http.HttpServletRequest.class))));
  assertFalse(token("/coupon/getAvailable","other",null));
 }
 @Test void adminCouponAddRejectsOutOfRangeDiscountValue(){
  AdminCouponController c=new AdminCouponController();
  Coupon invalid=new Coupon();
  invalid.setCoupon_name("错误9折券");
  invalid.setCoupon_type("discount");
  invalid.setDiscount_value(new java.math.BigDecimal("9"));
  assertNotEquals(0, c.add(invalid).get("code"));
 }
}
