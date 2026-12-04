package com.lanf.service;

import com.lanf.entity.ChannelStatementBatch;
import com.lanf.entity.ReconciliationCase;

import java.util.List;
import java.util.Map;

/**
 * 渠道对账与三层差异处理服务接口 (POS-SDC-401 & POS-SDC-402)
 */
public interface IReconciliationService {

    /**
     * 导入渠道对账单（支持微信/支付宝 CSV 及标准 JSON）
     * 具备 SHA-256 防重、格式校验、错误行报告与明细持久化
     */
    ChannelStatementBatch importStatement(Integer shopId, Integer adminId, String channel, String fileName, String contentText);

    /**
     * 获取指定营业日的三层对账全景概览
     */
    Map<String, Object> getReconciliationOverview(Integer shopId, String statDate);

    /**
     * 获取指定营业日区间 [startDate, endDate]（或单日 statDate）的三层对账全景概览
     */
    default Map<String, Object> getReconciliationOverview(Integer shopId, String statDate, String startDate, String endDate) {
        String fallback = (statDate != null && !statDate.trim().isEmpty()) ? statDate : startDate;
        return getReconciliationOverview(shopId, fallback);
    }

    /**
     * 查询渠道账单导入批次列表
     */
    List<ChannelStatementBatch> getBatches(Integer shopId, String statDate, String channel);

    /**
     * 按营业日区间查询渠道账单导入批次列表
     */
    default List<ChannelStatementBatch> getBatches(Integer shopId, String statDate, String startDate, String endDate, String channel) {
        String fallback = (statDate != null && !statDate.trim().isEmpty()) ? statDate : startDate;
        return getBatches(shopId, fallback, channel);
    }

    /**
     * 查询对账差异处理单列表
     */
    List<ReconciliationCase> getCases(Integer shopId, String statDate, String status, String discrepancyType);

    /**
     * 按营业日区间查询对账差异处理单列表
     */
    default List<ReconciliationCase> getCases(Integer shopId, String statDate, String startDate, String endDate,
                                              String status, String discrepancyType) {
        String fallback = (statDate != null && !statDate.trim().isEmpty()) ? statDate : startDate;
        return getCases(shopId, fallback, status, discrepancyType);
    }

    /**
     * 处理/解决对账差异单
     */
    ReconciliationCase resolveCase(Integer shopId, Integer adminId, Long caseId, String status, String resolutionNote, String responsiblePerson);
}
