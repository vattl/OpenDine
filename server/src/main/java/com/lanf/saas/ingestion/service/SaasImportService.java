package com.lanf.saas.ingestion.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.saas.ingestion.entity.SaasDataSource;
import com.lanf.saas.ingestion.entity.SaasFactOrder;
import com.lanf.saas.ingestion.entity.SaasImportBatch;
import com.lanf.saas.ingestion.entity.SaasImportRowError;
import com.lanf.saas.ingestion.mapper.SaasDataSourceMapper;
import com.lanf.saas.ingestion.mapper.SaasFactOrderMapper;
import com.lanf.saas.ingestion.mapper.SaasImportBatchMapper;
import com.lanf.saas.ingestion.mapper.SaasImportRowErrorMapper;
import com.lanf.saas.tenant.service.SaasBusinessCalendar;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * T2-01/T2-02 数据接入、CSV 导入幂等批次、行级校验与规范订单事实投影服务。
 */
@Service
@RequiredArgsConstructor
public class SaasImportService {

    private static final int MAX_CSV_BYTES = 20 * 1024 * 1024;
    private static final int MAX_CSV_ROWS = 50000;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SaasDataSourceMapper dataSourceMapper;
    private final SaasImportBatchMapper importBatchMapper;
    private final SaasImportRowErrorMapper rowErrorMapper;
    private final SaasFactOrderMapper factOrderMapper;
    private final SaasBusinessCalendar calendar;

    @Transactional(rollbackFor = Exception.class)
    public SaasDataSource ensureDataSource(Long tenantId,
                                           Long saasStoreId,
                                           String sourceType,
                                           String externalProvider,
                                           String sourceName) {
        String normType = StringUtils.hasText(sourceType) ? sourceType.trim().toUpperCase(Locale.ROOT) : "CSV_IMPORT";
        String normProvider = StringUtils.hasText(externalProvider) ? externalProvider.trim().toUpperCase(Locale.ROOT) : "GENERIC_CSV";
        SaasDataSource existing = dataSourceMapper.selectOne(new QueryWrapper<SaasDataSource>()
                .eq("saas_store_id", saasStoreId)
                .eq("source_type", normType)
                .eq("external_provider", normProvider)
                .last("LIMIT 1"));
        if (existing != null) {
            return existing;
        }
        SaasDataSource ds = new SaasDataSource();
        ds.setTenantId(tenantId);
        ds.setSaasStoreId(saasStoreId);
        ds.setSourceType(normType);
        ds.setExternalProvider(normProvider);
        ds.setSourceName(StringUtils.hasText(sourceName) ? sourceName.trim() : normProvider + " CSV");
        ds.setScope("ORDERS");
        ds.setAuthorizationStatus("ACTIVE");
        ds.setCreatedAt(new Date());
        ds.setUpdatedAt(new Date());
        dataSourceMapper.insert(ds);
        return ds;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> importCsvOrders(Long tenantId,
                                               Long saasStoreId,
                                               Long operatorMemberId,
                                               String fileName,
                                               String externalProvider,
                                               String csvContent,
                                               Map<String, String> customMapping) {
        if (!StringUtils.hasText(csvContent)) {
            throw new IllegalArgumentException("csvContent is required");
        }
        byte[] bytes = csvContent.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_CSV_BYTES) {
            throw new IllegalArgumentException("CSV file exceeds 20MB limit");
        }
        return importRows(tenantId, saasStoreId, operatorMemberId, fileName, externalProvider,
                bytes, customMapping, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> importXlsxOrders(Long tenantId, Long saasStoreId, Long operatorMemberId,
                                                String fileName, String externalProvider, byte[] workbook) {
        if (workbook == null || workbook.length == 0) {
            throw new IllegalArgumentException("XLSX workbook is required");
        }
        return importRows(tenantId, saasStoreId, operatorMemberId, fileName, externalProvider,
                workbook, null, true);
    }

    private Map<String, Object> importRows(Long tenantId, Long saasStoreId, Long operatorMemberId,
                                           String fileName, String externalProvider, byte[] bytes,
                                           Map<String, String> customMapping, boolean workbook) {
        String sha256 = sha256Hex(bytes);

        SaasImportBatch existingBatch = importBatchMapper.selectOne(new QueryWrapper<SaasImportBatch>()
                .eq("saas_store_id", saasStoreId)
                .eq("file_sha256", sha256)
                .last("LIMIT 1"));
        if (existingBatch != null && !"ROLLED_BACK".equals(existingBatch.getStatus())) {
            Map<String, Object> replay = new LinkedHashMap<>();
            replay.put("idempotentReplay", true);
            replay.put("batch", existingBatch);
            replay.put("rowErrors", listRowErrors(existingBatch.getId()));
            return replay;
        }

        SaasDataSource source = ensureDataSource(tenantId, saasStoreId, "CSV_IMPORT", externalProvider, null);
        List<List<String>> rows = workbook ? SaasOrderWorkbook.rows(bytes)
                : parseCsvRows(stripBom(new String(bytes, StandardCharsets.UTF_8)));
        if (rows.size() < 2) {
            throw new IllegalArgumentException("CSV must contain header row and at least one data row");
        }
        if (rows.size() - 1 > MAX_CSV_ROWS) {
            throw new IllegalArgumentException("CSV exceeds 50000 data rows limit");
        }

        List<String> headers = rows.get(0);
        Map<String, Integer> colIndex = resolveColumnIndexes(headers, customMapping);
        if (!colIndex.containsKey("order_no")) {
            throw new IllegalArgumentException("Missing required order_no column mapping");
        }

        SaasImportBatch batch = existingBatch != null ? existingBatch : new SaasImportBatch();
        batch.setTenantId(tenantId);
        batch.setSaasStoreId(saasStoreId);
        batch.setSourceId(source.getId());
        batch.setMappingVersion(1);
        batch.setFileName(StringUtils.hasText(fileName) ? fileName.trim() : (workbook ? "import.xlsx" : "import.csv"));
        batch.setFileSha256(sha256);
        batch.setStatus("PARSING");
        batch.setTotalRows(rows.size() - 1);
        batch.setValidRows(0);
        batch.setErrorRows(0);
        batch.setDuplicateRows(0);
        batch.setCreatedBy(operatorMemberId);
        if (batch.getId() == null) {
            batch.setCreatedAt(new Date());
            importBatchMapper.insert(batch);
        } else {
            batch.setErrorSummary(null);
            importBatchMapper.updateById(batch);
            rowErrorMapper.delete(new QueryWrapper<SaasImportRowError>()
                    .eq("batch_id", batch.getId()));
        }

        SaasBusinessCalendar.Window window = calendar.forStore(tenantId, saasStoreId);
        Set<String> seenInFile = new HashSet<>();
        int validRows = 0;
        List<SaasImportRowError> errors = new ArrayList<>();
        int duplicateRows = 0;
        String coverFrom = null;
        String coverTo = null;

        List<Integer> orderRows = new ArrayList<>();
        List<Integer> refundRows = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) {
            String kind = cell(rows.get(i), colIndex.get("record_type"));
            ("REFUND".equalsIgnoreCase(kind) ? refundRows : orderRows).add(i);
        }
        orderRows.addAll(refundRows);
        for (int i : orderRows) {
            int rowNum = i + 1;
            List<String> cols = rows.get(i);
            Map<String, String> rawMap = toRawMap(headers, cols);
            try {
                String kind = normalizeUpper(cell(cols, colIndex.get("record_type")), "ORDER");
                SaasFactOrder fact;
                if ("REFUND".equals(kind)) {
                    fact = refundEvent(tenantId, saasStoreId, source, batch, window, cols, colIndex, workbook);
                } else if ("ORDER".equals(kind)) {
                    if (StringUtils.hasText(cell(cols, colIndex.get("refund_id")))
                            || StringUtils.hasText(cell(cols, colIndex.get("refund_at")))) {
                        throw new RowValidationException("REFUND_MODE_CONFLICT", "Use a separate REFUND row for each refund event");
                    }
                    fact = orderFact(tenantId, saasStoreId, source, batch, window, cols, colIndex, workbook);
                } else {
                    throw new RowValidationException("INVALID_RECORD_TYPE", "Expected ORDER or REFUND");
                }
                if (fact == null || !seenInFile.add(kind + ":" + fact.getSourceRecordId())) {
                    duplicateRows++;
                    continue;
                }
                factOrderMapper.insert(fact);
                validRows++;
                String businessDate = fact.getBusinessDate();
                if (coverFrom == null || businessDate.compareTo(coverFrom) < 0) {
                    coverFrom = businessDate;
                }
                if (coverTo == null || businessDate.compareTo(coverTo) > 0) {
                    coverTo = businessDate;
                }
            } catch (RowValidationException ex) {
                SaasImportRowError err = new SaasImportRowError();
                err.setBatchId(batch.getId());
                err.setTenantId(tenantId);
                err.setRowNum(rowNum);
                err.setErrorCode(ex.code);
                err.setErrorMessage(ex.getMessage());
                err.setRawRowJson(toJsonSafe(rawMap));
                err.setCreatedAt(new Date());
                errors.add(err);
            }
        }

        for (SaasImportRowError err : errors) {
            rowErrorMapper.insert(err);
        }

        batch.setCoverFrom(coverFrom);
        batch.setCoverTo(coverTo);
        batch.setValidRows(validRows);
        batch.setErrorRows(errors.size());
        batch.setDuplicateRows(duplicateRows);
        if (validRows == 0 && !errors.isEmpty()) {
            batch.setStatus("FAILED");
            batch.setErrorSummary("All rows failed validation (" + errors.size() + " errors)");
        } else {
            batch.setStatus("COMMITTED");
            batch.setCommittedAt(new Date());
        }
        importBatchMapper.updateById(batch);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("idempotentReplay", false);
        result.put("batch", batch);
        result.put("rowErrors", errors);
        return result;
    }

    private SaasFactOrder orderFact(Long tenantId, Long saasStoreId, SaasDataSource source, SaasImportBatch batch,
                                    SaasBusinessCalendar.Window window, List<String> cols,
                                    Map<String, Integer> colIndex, boolean workbook) {
        String orderNo = cell(cols, colIndex.get("order_no"));
        if (!StringUtils.hasText(orderNo)) {
            throw new RowValidationException("MISSING_FIELD", "order_no is empty");
        }
        SaasFactOrder existingOrder = factOrderMapper.selectOne(new QueryWrapper<SaasFactOrder>()
                .eq("saas_store_id", saasStoreId)
                .eq("source_id", source.getId())
                .eq("record_kind", "ORDER")
                .eq("source_record_id", orderNo)
                .last("LIMIT 1"));
        if (existingOrder != null) {
            String repeatRefund = cell(cols, colIndex.get("refund_amount"));
            if (StringUtils.hasText(repeatRefund)
                    && parseAmountFen(repeatRefund, "refund_amount", true) > 0
                    && existingOrder.getId() != null
                    && !factOrderMapper.selectList(new QueryWrapper<SaasFactOrder>()
                            .eq("parent_order_id", existingOrder.getId()).last("LIMIT 1 FOR UPDATE")).isEmpty()) {
                throw new RowValidationException("REFUND_MODE_CONFLICT", "Original order already has refund events");
            }
            return null;
        }

        String orderedAtRaw = cell(cols, colIndex.get("ordered_at"));
        Date orderedAt = parseDateTime(orderedAtRaw, window);
        String businessDate = cell(cols, colIndex.get("business_date"));
        if (!StringUtils.hasText(businessDate)) {
            businessDate = window.businessDay(orderedAt.toInstant()).toString();
        } else if (!businessDate.matches("\\d{4}-\\d{2}-\\d{2}")) {
            throw new RowValidationException("INVALID_DATE", "Invalid business_date: " + businessDate);
        }

        long grossFen = parseAmountFen(cell(cols, colIndex.get("gross_amount")), "gross_amount", false);
        long discountFen = parseAmountFen(cell(cols, colIndex.get("discount_amount")), "discount_amount", true);
        String netRaw = cell(cols, colIndex.get("net_amount"));
        if (!StringUtils.hasText(netRaw)) {
            throw new RowValidationException("MISSING_PAYMENT_EVIDENCE", "缺少实收金额，无法计入营收");
        }
        long netFen = parseAmountFen(netRaw, "net_amount", false);
        long refundFen = parseAmountFen(cell(cols, colIndex.get("refund_amount")), "refund_amount", true);
        String costRaw = cell(cols, colIndex.get("cost_amount"));
        Long costFen = StringUtils.hasText(costRaw) ? parseAmountFen(costRaw, "cost_amount", false) : null;
        int itemCount = parsePositiveInt(cell(cols, colIndex.get("item_count")), 1);
        String channel = normalizeUpper(cell(cols, colIndex.get("channel")), source.getExternalProvider());
        String orderStatus = normalizeUpper(cell(cols, colIndex.get("order_status")), refundFen > 0 ? "REFUNDED" : "PAID");

        if (!Arrays.asList("PAID", "COMPLETED", "SETTLED", "SUCCESS", "REFUNDED", "PARTIALLY_REFUNDED", "已支付", "已完成", "已退款", "部分退款").contains(orderStatus)) {
            throw new RowValidationException("UNSETTLED_ORDER", "仅已结算订单可计入营收");
        }
        if (refundFen > netFen) {
            throw new RowValidationException("INVALID_AMOUNT", "退款金额超过实收金额");
        }
        SaasFactOrder fact = new SaasFactOrder();
        fact.setTenantId(tenantId);
        fact.setSaasStoreId(saasStoreId);
        fact.setSourceId(source.getId());
        fact.setBatchId(batch.getId());
        fact.setSourceRecordId(orderNo);
        fact.setExternalOrderNo(orderNo);
        fact.setBusinessDate(businessDate);
        fact.setOrderedAt(orderedAt);
        fact.setChannel(channel);
        fact.setOrderStatus(orderStatus);
        fact.setGrossAmountFen(grossFen);
        fact.setDiscountAmountFen(discountFen);
        fact.setNetAmountFen(netFen);
        fact.setRefundAmountFen(refundFen);
        fact.setCostAmountFen(costFen);
        fact.setItemCount(itemCount);
        fact.setSourceVersion(workbook ? "xlsx-v2" : "csv-v2");
        fact.setIngestedAt(new Date());
        fact.setRecordKind("ORDER");
        return fact;
    }

    private SaasFactOrder refundEvent(Long tenantId, Long storeId, SaasDataSource source, SaasImportBatch batch,
                                      SaasBusinessCalendar.Window window, List<String> cols,
                                      Map<String, Integer> idx, boolean workbook) {
        String refundId = cell(cols, idx.get("refund_id"));
        String orderNo = cell(cols, idx.get("order_no"));
        if (!StringUtils.hasText(refundId) || refundId.length() > 128 || !StringUtils.hasText(orderNo)) {
            throw new RowValidationException("MISSING_REFUND_REFERENCE", "A REFUND row requires order_no and refund_id");
        }
        for (String field : Arrays.asList("gross_amount", "discount_amount", "net_amount", "cost_amount")) {
            String value = cell(cols, idx.get(field));
            if (StringUtils.hasText(value) && parseAmountFen(value, field, true) != 0) {
                throw new RowValidationException("REFUND_MODE_CONFLICT", "A REFUND row cannot carry order sales or cost");
            }
        }
        String status = normalizeUpper(cell(cols, idx.get("order_status")), "REFUNDED");
        if (!Arrays.asList("REFUNDED", "PARTIAL_REFUND", "PARTIALLY_REFUNDED", "SETTLED", "SUCCESS",
                "SUCCEEDED", "已退款", "部分退款").contains(status)) {
            throw new RowValidationException("UNSETTLED_REFUND", "Refund event must be settled");
        }
        String time = cell(cols, idx.get("refund_at"));
        if (!StringUtils.hasText(time) || !time.matches(".*[T ][0-9]{2}:[0-9]{2}:[0-9]{2}.*")) {
            throw new RowValidationException("INVALID_REFUND_TIME", "refund_at must include the actual refund time");
        }
        Date occurred;
        try {
            occurred = Date.from(java.time.OffsetDateTime.parse(time).toInstant());
        } catch (java.time.format.DateTimeParseException ex) {
            occurred = parseDateTime(time, window);
        }
        String day = window.businessDay(occurred.toInstant()).toString();
        String suppliedDay = cell(cols, idx.get("business_date"));
        if (StringUtils.hasText(suppliedDay) && !day.equals(suppliedDay)) {
            throw new RowValidationException("INVALID_DATE", "business_date differs from the actual refund business day");
        }
        long amount = parseAmountFen(cell(cols, idx.get("refund_amount")), "refund_amount", false);
        if (amount <= 0) {
            throw new RowValidationException("INVALID_AMOUNT", "Refund amount must be positive");
        }
        SaasFactOrder parent = factOrderMapper.selectOne(new QueryWrapper<SaasFactOrder>()
                .eq("tenant_id", tenantId).eq("saas_store_id", storeId).eq("source_id", source.getId())
                .eq("record_kind", "ORDER").eq("source_record_id", orderNo).last("LIMIT 1 FOR UPDATE"));
        if (parent == null || !Arrays.asList("csv-v2", "xlsx-v2").contains(parent.getSourceVersion())) {
            throw new RowValidationException("REFUND_ORDER_NOT_FOUND", "No verified order with this source and order number");
        }
        if (parent.getRefundAmountFen() != null && parent.getRefundAmountFen() != 0) {
            throw new RowValidationException("REFUND_MODE_CONFLICT", "Original order already includes snapshot refunds");
        }
        if (occurred.before(parent.getOrderedAt())) {
            throw new RowValidationException("INVALID_REFUND_TIME", "Refund precedes the original sale");
        }
        SaasFactOrder existing = factOrderMapper.selectOne(new QueryWrapper<SaasFactOrder>()
                .eq("tenant_id", tenantId).eq("saas_store_id", storeId).eq("source_id", source.getId())
                .eq("record_kind", "REFUND").eq("source_record_id", refundId).last("LIMIT 1 FOR UPDATE"));
        if (existing != null) {
            if (parent.getId().equals(existing.getParentOrderId()) && existing.getRefundAmountFen() == amount
                    && existing.getOrderedAt().getTime() == occurred.getTime()) {
                return null;
            }
            throw new RowValidationException("REFUND_ID_CONFLICT", "Refund ID already belongs to different evidence");
        }
        long available = parent.getNetAmountFen();
        for (SaasFactOrder other : factOrderMapper.selectList(new QueryWrapper<SaasFactOrder>()
                .select("refund_amount_fen").eq("parent_order_id", parent.getId()).last("FOR UPDATE"))) {
            available -= other.getRefundAmountFen();
        }
        if (amount > available) {
            throw new RowValidationException("EXCESS_REFUND", "Cumulative refund exceeds actual receipts");
        }
        SaasFactOrder event = new SaasFactOrder();
        event.setTenantId(tenantId);
        event.setSaasStoreId(storeId);
        event.setSourceId(source.getId());
        event.setBatchId(batch.getId());
        event.setSourceRecordId(refundId);
        event.setParentOrderId(parent.getId());
        event.setExternalOrderNo(orderNo);
        event.setRecordKind("REFUND");
        event.setSourceVersion(workbook ? "xlsx-refund-v2" : "csv-refund-v2");
        event.setBusinessDate(day);
        event.setOrderedAt(occurred);
        event.setChannel(parent.getChannel());
        event.setOrderStatus("REFUNDED");
        event.setObservedOrderCount(0);
        event.setItemCount(0);
        event.setGrossAmountFen(0L);
        event.setDiscountAmountFen(0L);
        event.setNetAmountFen(0L);
        event.setRefundAmountFen(amount);
        event.setIngestedAt(new Date());
        return event;
    }

    public List<SaasImportBatch> listBatches(Long tenantId, Long saasStoreId) {
        QueryWrapper<SaasImportBatch> wrapper = new QueryWrapper<SaasImportBatch>()
                .eq("tenant_id", tenantId)
                .orderByDesc("id")
                .last("LIMIT 50");
        if (saasStoreId != null) {
            wrapper.eq("saas_store_id", saasStoreId);
        }
        return importBatchMapper.selectList(wrapper);
    }

    public Map<String, Object> getBatchDetail(Long tenantId, List<Long> allowedStoreIds, Long batchId) {
        if (allowedStoreIds.isEmpty()) {
            throw new IllegalArgumentException("Import batch not found");
        }
        SaasImportBatch batch = importBatchMapper.selectOne(new QueryWrapper<SaasImportBatch>()
                .eq("id", batchId)
                .eq("tenant_id", tenantId)
                .in("saas_store_id", allowedStoreIds)
                .last("LIMIT 1"));
        if (batch == null) {
            throw new IllegalArgumentException("Import batch not found");
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("batch", batch);
        detail.put("rowErrors", listRowErrors(batchId));
        return detail;
    }

    @Transactional(rollbackFor = Exception.class)
    public SaasImportBatch rollbackBatch(Long tenantId, List<Long> allowedStoreIds, Long batchId) {
        if (allowedStoreIds.isEmpty()) {
            throw new IllegalArgumentException("Import batch not found");
        }
        SaasImportBatch batch = importBatchMapper.selectOne(new QueryWrapper<SaasImportBatch>()
                .eq("id", batchId)
                .eq("tenant_id", tenantId)
                .in("saas_store_id", allowedStoreIds)
                .last("LIMIT 1"));
        if (batch == null) {
            throw new IllegalArgumentException("Import batch not found");
        }
        if ("ROLLED_BACK".equals(batch.getStatus())) {
            return batch;
        }
        List<SaasFactOrder> parentRows = new ArrayList<>();
        boolean hasEvents = false;
        for (SaasFactOrder row : factOrderMapper.selectList(new QueryWrapper<SaasFactOrder>()
                .select("id", "record_kind").eq("tenant_id", tenantId).eq("batch_id", batchId)
                .orderByAsc("id").last("FOR UPDATE"))) {
            if ("REFUND".equals(row.getRecordKind())) {
                hasEvents = true;
            } else {
                parentRows.add(row);
            }
        }
        for (int start = 0; start < parentRows.size(); start += 500) {
            List<Long> ids = new ArrayList<>();
            for (SaasFactOrder parent : parentRows.subList(start, Math.min(start + 500, parentRows.size()))) {
                ids.add(parent.getId());
            }
            if (!factOrderMapper.selectList(new QueryWrapper<SaasFactOrder>().select("id")
                    .in("parent_order_id", ids).ne("batch_id", batchId).last("LIMIT 1 FOR UPDATE")).isEmpty()) {
                throw new com.lanf.common.ApiException(409, "REFUND_BATCH_DEPENDENCY", "请先撤回包含关联退款的批次");
            }
        }
        if (hasEvents) {
            factOrderMapper.delete(new QueryWrapper<SaasFactOrder>()
                    .eq("tenant_id", tenantId).eq("batch_id", batchId).eq("record_kind", "REFUND"));
        }
        factOrderMapper.delete(new QueryWrapper<SaasFactOrder>()
                .eq("tenant_id", tenantId)
                .eq("batch_id", batchId)
                .eq("saas_store_id", batch.getSaasStoreId()));
        batch.setStatus("ROLLED_BACK");
        importBatchMapper.updateById(batch);
        return batch;
    }

    public Map<String, Object> getIngestionHealth(Long tenantId, Long saasStoreId) {
        List<SaasDataSource> sources = dataSourceMapper.selectList(new QueryWrapper<SaasDataSource>()
                .eq("tenant_id", tenantId)
                .eq(saasStoreId != null, "saas_store_id", saasStoreId));
        List<SaasFactOrder> orders = factOrderMapper.selectList(SaasReportFacts.liveCloses(new QueryWrapper<SaasFactOrder>()
                .eq("tenant_id", tenantId)
                .eq(saasStoreId != null, "saas_store_id", saasStoreId)));
        SaasReportFacts report = new SaasReportFacts(orders);
        int count = 0;

        long totalNetFen = 0L;
        long totalRefundFen = 0L;
        for (SaasFactOrder order : report.included) {
            count += SaasReportFacts.orderCount(order);
            totalNetFen += order.getNetAmountFen() != null ? order.getNetAmountFen() : 0L;
            totalRefundFen += order.getRefundAmountFen() != null ? order.getRefundAmountFen() : 0L;
        }

        Map<String, Object> health = new LinkedHashMap<>();
        health.put("sources", sources);
        health.put("recentBatches", listBatches(tenantId, saasStoreId));
        health.put("factOrderCount", count);
        health.put("legacyCsvRowsRequiringReview", report.legacyCsvRows);
        health.put("legacyPosRowsRequiringReview", report.legacyPosRows);
        health.put("importRowsCoveredByPos", report.coveredImportRows);
        health.put("totalNetAmountFen", totalNetFen);
        health.put("totalRefundAmountFen", totalRefundFen);
        return health;
    }

    private List<SaasImportRowError> listRowErrors(Long batchId) {
        return rowErrorMapper.selectList(new QueryWrapper<SaasImportRowError>()
                .eq("batch_id", batchId)
                .orderByAsc("row_num")
                .last("LIMIT 100"));
    }

    static Map<String, Integer> resolveColumnIndexes(List<String> headers, Map<String, String> customMapping) {
        Map<String, Integer> headerToIndex = new HashMap<>();
        for (int i = 0; i < headers.size(); i++) {
            headerToIndex.put(headers.get(i).trim().toLowerCase(Locale.ROOT), i);
        }
        Map<String, List<String>> aliases = new LinkedHashMap<>();
        aliases.put("order_no", Arrays.asList("order_no", "orderno", "external_order_no", "订单号", "订单编号"));
        aliases.put("ordered_at", Arrays.asList("ordered_at", "order_time", "created_at", "下单时间", "交易时间", "日期"));
        aliases.put("business_date", Arrays.asList("business_date", "bdate", "营业日", "结算日"));
        aliases.put("channel", Arrays.asList("channel", "source_channel", "渠道", "订单渠道"));
        aliases.put("order_status", Arrays.asList("order_status", "status", "状态", "订单状态"));
        aliases.put("gross_amount", Arrays.asList("gross_amount", "gross_yuan", "total_amount", "应收金额", "订单金额"));
        aliases.put("discount_amount", Arrays.asList("discount_amount", "discount_yuan", "优惠金额", "折扣金额"));
        aliases.put("net_amount", Arrays.asList("net_amount", "net_yuan", "paid_amount", "实收金额", "净收金额"));
        aliases.put("refund_amount", Arrays.asList("refund_amount", "refund_yuan", "退款金额"));
        aliases.put("record_type", Arrays.asList("record_type", "记录类型"));
        aliases.put("refund_id", Arrays.asList("refund_id", "refund_no", "退款流水号"));
        aliases.put("refund_at", Arrays.asList("refund_at", "refund_time", "退款时间"));
        aliases.put("cost_amount", Arrays.asList("cost_amount", "cost_yuan", "订单成本", "成本金额"));
        aliases.put("item_count", Arrays.asList("item_count", "qty", "quantity", "菜品数", "件数"));

        Map<String, Integer> resolved = new HashMap<>();
        for (Map.Entry<String, List<String>> entry : aliases.entrySet()) {
            String canonical = entry.getKey();
            if (customMapping != null && StringUtils.hasText(customMapping.get(canonical))) {
                Integer idx = headerToIndex.get(customMapping.get(canonical).trim().toLowerCase(Locale.ROOT));
                if (idx != null) {
                    resolved.put(canonical, idx);
                    continue;
                }
            }
            for (String candidate : entry.getValue()) {
                Integer idx = headerToIndex.get(candidate.toLowerCase(Locale.ROOT));
                if (idx != null) {
                    resolved.put(canonical, idx);
                    break;
                }
            }
        }
        return resolved;
    }

    private static List<List<String>> parseCsvRows(String content) {
        List<List<String>> rows = new ArrayList<>();
        String[] lines = content.replace("\r\n", "\n").replace("\r", "\n").split("\n");
        for (String line : lines) {
            if (!StringUtils.hasText(line)) {
                continue;
            }
            rows.add(parseCsvLine(line));
        }
        return rows;
    }

    private static List<String> parseCsvLine(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (ch == ',' && !inQuotes) {
                cells.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        cells.add(current.toString().trim());
        return cells;
    }

    private static Date parseDateTime(String raw, SaasBusinessCalendar.Window window) {
        if (!StringUtils.hasText(raw)) {
            throw new RowValidationException("INVALID_DATE", "ordered_at is empty");
        }
        String trimmed = raw.trim();
        for (String pattern : new String[]{"yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyy-MM-dd", "yyyy/MM/dd"}) {
            try {
                SimpleDateFormat fmt = new SimpleDateFormat(pattern);
                fmt.setLenient(false);
                fmt.setTimeZone(java.util.TimeZone.getTimeZone(window.getZone()));
                java.text.ParsePosition cursor = new java.text.ParsePosition(0);
                Date parsed = fmt.parse(trimmed, cursor);
                if (parsed != null && cursor.getIndex() == trimmed.length()) {
                    return parsed;
                }
            } catch (Exception ignored) {
            }
        }
        throw new RowValidationException("INVALID_DATE", "Unrecognized date format: " + trimmed);
    }

    private static long parseAmountFen(String raw, String field, boolean optionalZero) {
        if (!StringUtils.hasText(raw)) {
            if (optionalZero) {
                return 0L;
            }
            throw new RowValidationException("MISSING_FIELD", field + " is empty");
        }
        try {
            BigDecimal yuan = new BigDecimal(raw.trim().replace(",", ""));
            if (yuan.compareTo(new BigDecimal("9999999999.99")) > 0) {
                throw new RowValidationException("INVALID_AMOUNT", field + " exceeds order amount limit");
            }
            if (yuan.compareTo(BigDecimal.ZERO) < 0) {
                throw new RowValidationException("INVALID_AMOUNT", field + " must be >= 0");
            }
            return yuan.movePointRight(2).longValueExact();
        } catch (RowValidationException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new RowValidationException("INVALID_AMOUNT", "Invalid " + field + ": " + raw);
        }
    }

    private static int parsePositiveInt(String raw, int defaultValue) {
        if (!StringUtils.hasText(raw)) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            return parsed > 0 ? parsed : defaultValue;
        } catch (Exception ex) {
            return defaultValue;
        }
    }

    private static String normalizeUpper(String raw, String fallback) {
        return StringUtils.hasText(raw) ? raw.trim().toUpperCase(Locale.ROOT) : fallback;
    }

    private static String cell(List<String> cols, Integer idx) {
        if (idx == null || idx < 0 || idx >= cols.size()) {
            return "";
        }
        return cols.get(idx);
    }

    private static Map<String, String> toRawMap(List<String> headers, List<String> cols) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < headers.size(); i++) {
            map.put(headers.get(i), i < cols.size() ? cols.get(i) : "");
        }
        return map;
    }

    private static String toJsonSafe(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private static String stripBom(String text) {
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static class RowValidationException extends RuntimeException {
        final String code;

        RowValidationException(String code, String message) {
            super(message);
            this.code = code;
        }
    }
}
