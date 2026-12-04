package com.lanf.service.payment;

import com.lanf.service.payment.model.BillVoidDetailResponse;
import com.lanf.service.payment.model.BillVoidPreviewResponse;
import com.lanf.service.payment.model.BillVoidSubmitRequest;
import com.lanf.service.payment.model.BillVoidSubmitResponse;

/**
 * 账单作废核心编排服务接口 (POS-VOID-101)
 */
public interface BillVoidService {

    /**
     * 作废预检查与预览
     *
     * @param shopId 门店ID
     * @param adminId 操作人ID
     * @param orderNo 目标订单号
     * @return 作废计算与影响预览
     */
    BillVoidPreviewResponse preview(Integer shopId, Integer adminId, String orderNo);

    /**
     * 提交账单作废
     *
     * @param shopId 门店ID
     * @param adminId 操作人ID
     * @param request 提交请求参数
     * @return 作废工单与执行结果
     */
    BillVoidSubmitResponse submitVoid(Integer shopId, Integer adminId, BillVoidSubmitRequest request);

    /**
     * 查询作废详情与执行状态
     *
     * @param shopId 门店ID
     * @param voidNo 作废业务编号
     * @return 作废详情及步骤
     */
    BillVoidDetailResponse getVoidDetail(Integer shopId, String voidNo);

    /**
     * 线上退款入账成功回调（微信支付等异步入账）
     *
     * @param orderNo 订单号
     * @param channel 渠道
     * @param refundedFen 实退金额(分)
     */
    void onPaymentRefundSettled(String orderNo, String channel, long refundedFen);

    /**
     * 线上退款明确失败回调（微信退款终态异常）
     *
     * @param orderNo 订单号
     * @param channel 渠道
     * @param errorMessage 错误原因
     */
    @Deprecated
    void onPaymentRefundFailed(String orderNo, String channel, String errorMessage);

    /** Finalize only the persisted step originating this authenticated CLOSED refund request. */
    void onProviderRefundFailed(String outRefundNo, String errorMessage);
}
