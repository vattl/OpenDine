package com.lanf.payment.channel.wechat;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.MemberRecharge;
import com.lanf.entity.Order;
import com.lanf.entity.R;
import com.lanf.payment.service.PaymentMerchantConfigService;
import com.lanf.payment.service.PaymentRefundLedger;
import com.lanf.payment.support.OrderPaymentBridge;
import com.lanf.payment.support.PaymentMerchantReadiness;
import com.lanf.payment.support.PaymentOrderNoUtil;
import com.lanf.payment.support.PaymentMerchantNoUtil;
import com.lanf.payment.support.PaymentOrderNoUtil;
import com.lanf.service.IMemberRechargeService;
import com.lanf.service.IOrderService;
import com.lanf.util.SafeLogValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 微信 JSAPI 统一下单（从 {@code OrderController#executeWxJsapiPrepay} 迁入，语义不变）。
 */
@Component
public class WechatJsapiChannel {

    private static final Logger log = LoggerFactory.getLogger(WechatJsapiChannel.class);

    @Autowired
    private WechatMerchantKeyStore merchantKeyStore;
    @Autowired
    private IOrderService orderService;
    @Autowired
    private IMemberRechargeService memberRechargeService;
    @Autowired
    private OrderPaymentBridge orderPaymentBridge;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private RestTemplate restTemplate;
    @Autowired
    private PaymentMerchantConfigService paymentMerchantConfigService;
    @Autowired
    private PaymentRefundLedger paymentRefundLedger;

    public R createPrepay(Order order, String orderNo, String openid, String takeOut,
                          double paidYuan, String merchantIdInput, String wxDescription) {
        return createPrepay(order, null, orderNo, openid, takeOut, paidYuan, merchantIdInput, wxDescription);
    }

    /**
     * 充值等无订单场景：order 为 null 时须传入 rechargeShopId（与前置校验同源），
     * 否则门店级商户配置会因回退到全店模板（shop_id=0）而解析失败。
     */
    public R createPrepay(Order order, Integer rechargeShopId, String orderNo, String openid, String takeOut,
                          double paidYuan, String merchantIdInput, String wxDescription) {
        String merchantId = StringUtils.hasText(merchantIdInput) ? merchantIdInput : "1";
        Integer shopId = order != null ? order.getShop_id() : rechargeShopId;
        WechatMerchantKeyStore.ResolvedMerchant m = null;
        try {
            
            int totalAmount = com.lanf.util.UserWalletSplitUtil.yuanToFen(paidYuan);
            m = merchantKeyStore.resolveForPay(shopId, merchantId, null);
            if (m.privateKey == null && !StringUtils.hasText(m.mchId)) {
                return R.error(PaymentMerchantReadiness.ENABLE_WECHAT_PAY_HINT);
            }
            if (m.privateKey == null) {
                return R.error("微信支付商户私钥未配置或加载失败，请在运营端检查商户私钥路径与文件权限");
            }
            if (!StringUtils.hasText(m.serialNo) || !StringUtils.hasText(m.mchId)) {
                return R.error("微信支付商户号或 API 证书序列号未配置，请在运营端完善商户配置");
            }
            if (!StringUtils.hasText(m.notifyUrl)) {
                return R.error("微信支付通知地址未配置，请在运营端支付商户中填写 notifyUrl，"
                        + "或配置 app.public-base-url（当前推荐："
                        + paymentMerchantConfigService.defaultWechatPayNotifyUrl() + "）");
            }
            if (!StringUtils.hasText(m.appId)) {
                return R.error("微信支付 appId 未配置，请在运营端支付商户中填写 appId（小程序 appid）");
            }
            if (m.payAuthAudit != null) {
                m.payAuthAudit.orderNo = orderNo;
                log.info("[wx-pay] 统一下单前审计 {}", m.payAuthAudit.toLogLine());
            } else {
                log.info("[wx-pay] 统一下单 shopId={} merchantKey={} mchId={} serialNo={} privateKeyRef={}",
                        shopId, m.merchantKey, m.mchId, m.serialNo, m.privateKeyRefUsed);
            }

            if (order != null) {
                if (m.dbConfigId == null || m.dbConfigVersion == null) {
                    return R.error("微信支付商户配置缺少可绑定版本");
                }
                order.setMerchantId(merchantId);
                order.setMerchant_config_id(m.dbConfigId);
                order.setMerchant_key(m.merchantKey);
                order.setMerchant_config_version(m.dbConfigVersion);
                if (!orderService.updateById(order)) return R.error("保存订单支付商户绑定失败，请重试");
            }

            String outTradeNo = PaymentOrderNoUtil.buildOutTradeNo(orderNo);
            Map<String, Object> requestData = new HashMap<>();
            requestData.put("appid", m.appId);
            requestData.put("mchid", m.mchId);
            requestData.put("description", wxDescription != null ? wxDescription : "OpenDine 餐饮点单");
            requestData.put("out_trade_no", outTradeNo);
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX");
            Calendar calendar = Calendar.getInstance();
            calendar.add(Calendar.MINUTE, 2);
            requestData.put("time_expire", sdf.format(calendar.getTime()));
            requestData.put("notify_url", m.notifyUrl);
            Map<String, Object> amount = new HashMap<>();
            amount.put("total", totalAmount);
            amount.put("currency", "CNY");
            requestData.put("amount", amount);
            Map<String, Object> payer = new HashMap<>();
            payer.put("openid", openid);
            requestData.put("payer", payer);
            requestData.put("support_fapiao", true);

            String nonceStr = WechatPayV3Crypto.generateNonceStr();
            String timestamp = String.valueOf(System.currentTimeMillis() / 1000);
            String bodyJson = objectMapper.writeValueAsString(requestData);
            String urlPath = "/v3/pay/transactions/jsapi";
            String signature = WechatPayV3Crypto.signApiRequest(
                    "POST", urlPath, timestamp, nonceStr, bodyJson, m.privateKey);
            String url = "https://api.mch.weixin.qq.com" + urlPath;
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("Accept", "application/json");
            headers.set("Authorization", String.format(
                    "WECHATPAY2-SHA256-RSA2048 mchid=\"%s\",nonce_str=\"%s\",timestamp=\"%s\",signature=\"%s\",serial_no=\"%s\"",
                    m.mchId, nonceStr, timestamp, signature, m.serialNo));
            headers.set("Wechatpay-Serial", m.platformPubKeyId);
            HttpEntity<String> requestEntity = new HttpEntity<>(bodyJson, headers);
            String response = restTemplate.postForObject(url, requestEntity, String.class);
            @SuppressWarnings("unchecked")
            Map<String, Object> responseMap = objectMapper.readValue(response, Map.class);
            log.info("处理订单支付，订单号: {}，商户ID: {}", orderNo, merchantId);
            if (responseMap.containsKey("prepay_id")) {
                String prepayId = (String) responseMap.get("prepay_id");
                Map<String, String> payParams = WechatPayV3Crypto.buildMiniProgramPayParams(
                        prepayId, m.appId, m.signer, m.privateKey);
                return R.ok().put("prepay_id", prepayId).put("payParams", payParams);
            }
            return R.error("支付失败: " + response);
        } catch (HttpClientErrorException e) {
            String body = resolveWechatErrorBody(e);
            if (body != null && body.contains("参数与首次请求时不一致")) {
                log.warn("获取prepay_id 请求重入参数不一致，换新单号返回前端，原单号={} bodySummary={}",
                        orderNo, SafeLogValue.summarize(body));
                if (orderNo != null && !orderNo.isEmpty()) {
                    if (order == null) {
                        if (!PaymentMerchantNoUtil.isWxRechargeMerchantNo(orderNo)) {
                            return R.error("请稍后再支付");
                        }
                        MemberRecharge row = memberRechargeService.getOne(
                                new QueryWrapper<MemberRecharge>()
                                        .eq("order_no", orderNo)
                                        .eq("channel", "wechat")
                                        .last("LIMIT 1"));
                        if (row != null) {
                            String newNo = orderPaymentBridge.generateRechargeOrderNo();
                            memberRechargeService.updateOrderNo(orderNo, newNo);
                            log.info("微信充值单换号: {} -> {}, rechargeId={}", orderNo, newNo, row.getId());
                            return R.ok()
                                    .put("newOrderNo", newNo)
                                    .put("orderId", row.getId())
                                    .put("message", "请使用新订单号重新发起支付");
                        }
                        return R.error("请稍后再支付");
                    }
                    Order orderForClose = orderService.getOne(new QueryWrapper<Order>().eq("order_no", orderNo));
                    if (orderForClose != null) {
                        String newOrderNo = orderPaymentBridge.generateOrderNo();
                        Order updated = orderService.replaceOrderNo(orderNo, newOrderNo);
                        if (updated != null) {
                            log.info("已换新订单号: {} -> {}, orderId={}", orderNo, newOrderNo, updated.getId());
                            return R.ok()
                                    .put("newOrderNo", newOrderNo)
                                    .put("orderId", updated.getId())
                                    .put("message", "请使用新订单号重新发起支付");
                        }
                        log.warn("换新订单号失败，订单不存在: {}", orderNo);
                        return R.error("请稍后再支付");
                    }
                }
                return R.error("请稍后再支付");
            }
            logWechatHttpError(orderNo, shopId, merchantId, m, e, body);
            if (e.getStatusCode() != null && e.getStatusCode().value() == 401) {
                String hint = build401Hint(m, body);
                return R.error("微信支付鉴权失败(401)：" + hint);
            }
            return R.error("支付失败: " + (body != null ? body : e.getMessage()));
        } catch (Exception e) {
            log.error("获取prepay_id异常", e);
            return R.error("支付异常: " + e.getMessage());
        }
    }

    private static String resolveWechatErrorBody(HttpClientErrorException e) {
        String body = e.getResponseBodyAsString();
        if (StringUtils.hasText(body)) {
            return body;
        }
        byte[] bytes = e.getResponseBodyAsByteArray();
        if (bytes != null && bytes.length > 0) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        return body;
    }

    private void logWechatHttpError(String orderNo, Integer shopId, String merchantId,
                                    WechatMerchantKeyStore.ResolvedMerchant m,
                                    HttpClientErrorException e, String body) {
        HttpStatus status = e.getStatusCode();
        log.error("[wx-pay] 统一下单失败 orderNo={} shopId={} routeMerchantId={} httpStatus={} responseSummary={}",
                orderNo, shopId, merchantId, status, SafeLogValue.summarize(body));
        if (e.getResponseHeaders() != null && !e.getResponseHeaders().isEmpty()) {
            log.error("[wx-pay] 微信响应头 orderNo={} headerCount={}", orderNo, e.getResponseHeaders().size());
        }
        if (m != null && m.payAuthAudit != null) {
            m.payAuthAudit.orderNo = orderNo;
            log.error("[wx-pay] 鉴权配置审计 orderNo={} {}", orderNo, m.payAuthAudit.toLogLine());
            if (!m.payAuthAudit.issues.isEmpty()) {
                log.error("[wx-pay] 401可能原因 orderNo={} issues={}", orderNo, m.payAuthAudit.issues);
            } else if (Boolean.TRUE.equals(m.payAuthAudit.serialMatchesCert)) {
                log.error("[wx-pay] 401 本地 serial 与 PEM 一致但微信仍拒绝，常见：证书已在商户平台作废/未启用、"
                        + "mchId/appId 与证书所属商户不一致、或平台返回 SIGN_ERROR；responseSummary={}",
                        SafeLogValue.summarize(body));
            }
        }
    }

    /**
     * 微信 V3 境内退款（运营后台 {@code OrderController#refund} 使用，密钥来自 DB 商户配置）。
     */
    public R domesticRefund(Order order,int refundFen,int totalFen,String reason,String idempotencyKey) {
        if(order==null||order.getId()==null||order.getShop_id()==null||order.getShop_id()<=0
                ||!StringUtils.hasText(order.getOrder_no())||!StringUtils.hasText(idempotencyKey)||refundFen<=0||totalFen<=0)
            return R.error("退款参数或原支付上下文无效");
        PaymentRefundLedger.Entry reserved=null;
        try {
            PaymentRefundLedger.Entry prior=paymentRefundLedger.findByIdempotencyKey(order.getShop_id(),idempotencyKey.trim());
            String transaction=prior!=null?prior.expectedTransactionId:order.getTransaction_id();
            PaymentRefundLedger.OriginalPayment original=paymentRefundLedger.originalPayment(order.getShop_id(),order.getOrder_no(),transaction);
            if(!original.orderId.equals(order.getId().longValue()))return R.error("退款订单归属与原支付不一致");
            WechatMerchantKeyStore.ResolvedMerchant merchant=refundMerchant(original.configId,original.version,order.getShop_id(),original.mchId);
            if(!StringUtils.hasText(merchant.refundNotifyUrl))return R.error("原支付商户未配置退款通知地址，禁止发起退款");
            String out=prior!=null?prior.outRefundNo:PaymentOrderNoUtil.buildOutRefundNo(order.getOrder_no(),idempotencyKey.trim());
            reserved=paymentRefundLedger.reserve(order.getShop_id(),order.getOrder_no(),idempotencyKey.trim(),out,refundFen,
                    original.configId,original.version,original.transactionId,original.mchId);
            if(reserved.isRejected())return R.error(40912,"该退款申请已终止，禁止复用原幂等键重新发起");
            if(reserved.isSuccessful())return R.ok().put("idempotent",true).put("out_refund_no",reserved.outRefundNo).put("refund_amount",reserved.appliedFen/100d);
            if(reserved.needsAuthenticatedReplay())
                return pendingRefund(reserved,"旧退款失败标签尚无已验签终态，保留预算并通过原申请查单，不重新发起");
            paymentRefundLedger.requireTransportBudget(reserved);
            Map<String,Object> request=new HashMap<>(),amount=new HashMap<>();
            request.put("transaction_id",reserved.expectedTransactionId);request.put("out_refund_no",reserved.outRefundNo);
            amount.put("refund",reserved.requestedFen);amount.put("total",reserved.totalFen);amount.put("currency","CNY");request.put("amount",amount);
            if(StringUtils.hasText(reason))request.put("reason",reason.trim());request.put("notify_url",merchant.refundNotifyUrl);
            String body=objectMapper.writeValueAsString(request),path="/v3/refund/domestic/refunds";
            org.springframework.http.ResponseEntity<byte[]> response=refundExchange(HttpMethod.POST,path,body,merchant);
            String verified=verifiedRefundBody(response,merchant);
            @SuppressWarnings("unchecked") Map<String,Object> evidence=objectMapper.readValue(verified,Map.class);
            PaymentRefundLedger.Entry observed=paymentRefundLedger.observeProvider(reserved.outRefundNo,evidence,merchant.mchId);
            if(observed.isRejected())return R.error(40912,"已核实微信退款关闭，该幂等键已终止").put("out_refund_no",observed.outRefundNo);
            return pendingRefund(reserved,"微信退款已受理，等待回调或自动查单完成本地入账");
        } catch(Exception uncertain) {
            if(reserved!=null) {
                log.warn("微信退款结果待确认，保留资金预约 outRefundNo={} type={}",reserved.outRefundNo,uncertain.getClass().getSimpleName());
                return pendingRefund(reserved,"微信退款结果待确认，已保留原申请；自动查单将继续核实，请勿更换幂等键重复退款");
            }
            log.warn("原微信退款凭证校验失败: {}",uncertain.getMessage());
            return R.error(40912,"退款原支付凭证或额度无法核实："+uncertain.getMessage());
        }
    }

    /** Read-only request identity lookup; actual replay still validates original authority in domesticRefund. */
    public Integer recordedRefundAmountFen(Order order, String key) {
        if (order == null || !StringUtils.hasText(key)) return null;
        PaymentRefundLedger.Entry entry = paymentRefundLedger.findByIdempotencyKey(order.getShop_id(), key.trim());
        if (entry == null) return null;
        if (!order.getOrder_no().equals(entry.orderNo)) {
            throw new com.lanf.common.ApiException(409, "REFUND_REQUEST_CONFLICT", "退款幂等键已被其他退款请求占用");
        }
        return entry.requestedFen;
    }

    /** Existing requests use immutable source authority before new-capacity validation. */
    public R replayRecordedRefund(Order order, int requestedFen, String reason, String key) {
        if (recordedRefundAmountFen(order, key) == null) return null;
        PaymentRefundLedger.Entry prior = paymentRefundLedger.findByIdempotencyKey(order.getShop_id(), key.trim());
        PaymentRefundLedger.OriginalPayment original = paymentRefundLedger.originalPayment(
                order.getShop_id(), order.getOrder_no(), prior.expectedTransactionId);
        return domesticRefund(order, requestedFen, original.totalFen, reason, key);
    }

    private R pendingRefund(PaymentRefundLedger.Entry entry,String message) {
        return R.ok().put("order_no",entry.orderNo).put("out_refund_no",entry.outRefundNo)
                .put("refund_status","PENDING").put("pending",true).put("refund_amount",entry.requestedFen/100d).put("message",message);
    }

    private WechatMerchantKeyStore.ResolvedMerchant refundMerchant(Long configId,Integer version,int shopId,String mchId) {
        if(configId==null||version==null)throw new IllegalStateException("原支付商户凭据版本缺失");
        WechatMerchantKeyStore.ResolvedMerchant m=merchantKeyStore.resolveBound(configId,version,shopId);
        if(m==null||!configId.equals(m.dbConfigId)||!version.equals(m.dbConfigVersion)||m.privateKey==null||m.wechatPublicKey==null||!StringUtils.hasText(m.serialNo)
                ||!StringUtils.hasText(m.platformPubKeyId)||!mchId.equals(m.mchId))
            throw new IllegalStateException("原支付商户凭据不可用或商户号不一致，须核实");
        return m;
    }

    private HttpHeaders refundHeaders(String method,String path,String body,WechatMerchantKeyStore.ResolvedMerchant m) throws Exception {
        String nonce=WechatPayV3Crypto.generateNonceStr(),timestamp=String.valueOf(System.currentTimeMillis()/1000);
        String signature=WechatPayV3Crypto.signApiRequest(method,path,timestamp,nonce,body,m.privateKey);
        HttpHeaders headers=new HttpHeaders();headers.setContentType(MediaType.APPLICATION_JSON);headers.set("Accept","application/json");
        headers.set("Authorization",String.format("WECHATPAY2-SHA256-RSA2048 mchid=\"%s\",nonce_str=\"%s\",timestamp=\"%s\",signature=\"%s\",serial_no=\"%s\"",m.mchId,nonce,timestamp,signature,m.serialNo));
        headers.set("Wechatpay-Serial",m.platformPubKeyId);return headers;
    }

    /** Read original bytes without changing the shared production bean's converter/timeout contracts. */
    private org.springframework.http.ResponseEntity<byte[]> refundExchange(HttpMethod method,String path,String body,
            WechatMerchantKeyStore.ResolvedMerchant merchant) throws Exception {
        HttpHeaders headers=refundHeaders(method.name(),path,body,merchant);
        HttpEntity<String> entity=method==HttpMethod.GET?new HttpEntity<String>(headers):new HttpEntity<>(body,headers);
        return restTemplate.execute("https://api.mch.weixin.qq.com"+path,method,restTemplate.httpEntityCallback(entity),
                response->new org.springframework.http.ResponseEntity<>(org.springframework.util.StreamUtils.copyToByteArray(response.getBody()),response.getHeaders(),response.getStatusCode()));
    }

    private String verifiedRefundBody(org.springframework.http.ResponseEntity<byte[]> response,WechatMerchantKeyStore.ResolvedMerchant m) throws Exception {
        if(response==null||response.getBody()==null||response.getBody().length==0)throw new SecurityException("微信退款响应为空");
        byte[] raw=response.getBody();String body=new String(raw,StandardCharsets.UTF_8);
        if(!java.util.Arrays.equals(raw,body.getBytes(StandardCharsets.UTF_8)))throw new SecurityException("微信退款响应不是有效原始UTF8");
        HttpHeaders headers=response.getHeaders();String timestamp=headers.getFirst("Wechatpay-Timestamp"),nonce=headers.getFirst("Wechatpay-Nonce"),signature=headers.getFirst("Wechatpay-Signature");
        if(!m.platformPubKeyId.equals(headers.getFirst("Wechatpay-Serial"))||!StringUtils.hasText(timestamp)||!StringUtils.hasText(nonce)||!StringUtils.hasText(signature))
            throw new SecurityException("微信退款响应签名头不完整");
        long epoch=Long.parseLong(timestamp),now=System.currentTimeMillis()/1000;
        if(epoch<now-300||epoch>now+300||!WechatPayV3Crypto.verifyNotifySignature(body,timestamp,nonce,signature,m.wechatPublicKey))
            throw new SecurityException("微信退款响应签名或时间无效");
        return body;
    }

    /** Compatibility entry resolves the request first, never the mutable order merchant/transaction. */
    public R queryDomesticRefund(Order order,String outRefundNo) {
        PaymentRefundLedger.Entry e=paymentRefundLedger.findByOutRefundNo(outRefundNo);
        if(e==null||order==null||!e.orderNo.equals(order.getOrder_no())||!Integer.valueOf(e.shopId).equals(order.getShop_id()))return R.error("退款查询归属无效");
        return queryDomesticRefund(e);
    }

    public R queryDomesticRefund(PaymentRefundLedger.Entry e) {
        try {
            // Upgrade legacy proof only from independently persisted successful original evidence.
            PaymentRefundLedger.OriginalPayment proof=paymentRefundLedger.originalPayment(e.shopId,e.orderNo,e.expectedTransactionId);
            e=paymentRefundLedger.reserve(e.shopId,e.orderNo,e.idempotencyKey,e.outRefundNo,e.requestedFen,proof.configId,proof.version,proof.transactionId,proof.mchId);
            WechatMerchantKeyStore.ResolvedMerchant m=refundMerchant(e.merchantConfigId,e.merchantConfigVersion,e.shopId,e.expectedMchId);
            String path="/v3/refund/domestic/refunds/"+e.outRefundNo;
            org.springframework.http.ResponseEntity<byte[]> response=refundExchange(HttpMethod.GET,path,"",m);
            @SuppressWarnings("unchecked") Map<String,Object> evidence=objectMapper.readValue(verifiedRefundBody(response,m),Map.class);
            paymentRefundLedger.observeProvider(e.outRefundNo,evidence,m.mchId);
            return R.ok().put("status",evidence.get("status")).put("provider_evidence",evidence).put("verified_mchid",m.mchId);
        } catch(HttpClientErrorException missing) {
            // Only a signed, explicit REFUND_NOT_EXIST authorizes automatic replay of the SAME immutable request.
            try {
                WechatMerchantKeyStore.ResolvedMerchant m=refundMerchant(e.merchantConfigId,e.merchantConfigVersion,e.shopId,e.expectedMchId);
                String body=verifiedRefundBody(new org.springframework.http.ResponseEntity<>(missing.getResponseBodyAsByteArray(),missing.getResponseHeaders(),missing.getStatusCode()),m);
                @SuppressWarnings("unchecked") Map<String,Object> error=objectMapper.readValue(body,Map.class);
                if("REFUND_NOT_EXIST".equals(error.get("code"))) {
                    paymentRefundLedger.observeAuthenticatedNotFound(e.outRefundNo);
                    return R.ok().put("not_found",true);
                }
            } catch(Exception unverifiable) {log.warn("退款未找到响应无法核实，保留预约 outRefundNo={}",e.outRefundNo);}
            return R.error("退款查询结果无法确认，保留原申请等待重试");
        } catch(Exception failure) {
            log.warn("退款查询待核实 outRefundNo={} reason={}",e.outRefundNo,failure.getMessage());
            return R.error("退款查询结果无法确认，保留原申请等待重试");
        }
    }

    public R retryDomesticRefund(PaymentRefundLedger.Entry e) {
        PaymentRefundLedger.OriginalPayment original=paymentRefundLedger.originalPayment(e.shopId,e.orderNo,e.expectedTransactionId);
        Order binding=new Order();binding.setId(Math.toIntExact(original.orderId));binding.setShop_id(e.shopId);binding.setOrder_no(e.orderNo);binding.setTransaction_id(e.expectedTransactionId);
        return domesticRefund(binding,e.requestedFen,e.totalFen,"原申请自动恢复",e.idempotencyKey);
    }

    private WechatMerchantKeyStore.ResolvedMerchant resolveOrderMerchant(Order order, String merchantId) {
        if (order.getMerchant_config_id() != null && order.getMerchant_config_version() != null) {
            return merchantKeyStore.resolveBound(
                    order.getMerchant_config_id(), order.getMerchant_config_version(), order.getShop_id());
        }
        return merchantKeyStore.resolveForPay(order.getShop_id(), merchantId, null);
    }

    private static String build401Hint(WechatMerchantKeyStore.ResolvedMerchant m, String wxBody) {
        if (StringUtils.hasText(wxBody)) {
            return "微信返回：" + wxBody.trim();
        }
        if (m != null && m.payAuthAudit != null && !m.payAuthAudit.issues.isEmpty()) {
            return String.join("；", m.payAuthAudit.issues)
                    + "。请核对 t_payment_merchant_config 的 serial_no 与 private_key_ref 为同一套 API 证书";
        }
        if (m != null && m.payAuthAudit != null && Boolean.TRUE.equals(m.payAuthAudit.serialMatchesCert)) {
            return "本地私钥与 serial_no 文件自检一致，但微信商户平台可能已作废该证书或未绑定 appId="
                    + m.appId + "、mchId=" + m.mchId
                    + "。请登录 pay.weixin.qq.com → 账户中心 → API安全 核对证书状态并重新下载 apiclient_key/cert；"
                    + "详见日志 [wx-pay] wxBody";
        }
        return "商户 API 证书序列号(serialNo)须与私钥成对，且 mchId/appId 与商户平台一致；详见日志 [wx-pay]";
    }
}
