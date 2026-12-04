package com.lanf.service;

import com.lanf.dto.TestDataIsolateDTO;
import com.lanf.dto.TestDataOperationRequest;
import com.lanf.dto.TestDataPreviewDTO;
import com.lanf.entity.TestDataIsolationLog;

import java.util.List;

/**
 * 测试数据一键隔离与日结/交班财务排除服务接口 (WI-093)
 */
public interface ITestDataIsolationService {

    /**
     * 预检候选测试订单及其对财务（营业额、交班钱箱、会员资产）的影响
     *
     * @param shopId 门店ID
     * @param request 筛选条件
     * @return 预检统计及订单清单
     */
    TestDataPreviewDTO previewCandidates(Integer shopId, TestDataOperationRequest request);

    /**
     * 批量财务隔离测试订单
     * 将关联订单、支付明细、现金流水打标 is_test = 1，并原子回滚会员储值/积分
     *
     * @param shopId 门店ID
     * @param request 隔离参数
     * @param operatorId 操作人ID
     * @param operatorName 操作人名称
     * @return 隔离结果
     */
    TestDataIsolateDTO isolateTestData(Integer shopId, TestDataOperationRequest request, Integer operatorId, String operatorName);

    /**
     * 批量恢复已隔离的测试订单至正常状态 (is_test = 0)
     *
     * @param shopId 门店ID
     * @param request 恢复参数
     * @param operatorId 操作人ID
     * @param operatorName 操作人名称
     * @return 恢复结果
     */
    TestDataIsolateDTO restoreTestData(Integer shopId, TestDataOperationRequest request, Integer operatorId, String operatorName);

    /**
     * 单笔订单测试标记切换（用于收银端/后台单笔精准纠偏）
     *
     * @param shopId 门店ID
     * @param request 单笔操作参数
     * @param operatorId 操作人ID
     * @param operatorName 操作人名称
     * @return 操作结果
     */
    TestDataIsolateDTO markSingleOrder(Integer shopId, TestDataOperationRequest request, Integer operatorId, String operatorName);

    /**
     * 查询测试数据隔离与恢复审计日志
     *
     * @param shopId 门店ID
     * @param limit 返回条数
     * @return 审计日志列表
     */
    List<TestDataIsolationLog> listIsolationLogs(Integer shopId, Integer limit);
}
