package com.lanf.entity;

/**
 * 分页Model类
 */
public class PageBean {


    private int pageNum; // 第几页
    private int pageSize=10; // 每页记录数
    private int start;  // 起始页
    private String query; // 查询参数
    private String keyword; // 综合搜索关键词（订单号/手机号/桌号）
    private String orderNo; // 订单号搜索
    private String phone; // 手机号搜索
    private String transac_status; // 交易状态筛选
    private String tableNumber; // 桌号精确/模糊筛选
    private String paymentMethod; // 支付方式筛选：wechat/alipay/balance/cash/gift/mixed
    private String orderChannel; // 下单渠道筛选：mini_program/cashier/takeout/ai
    private String dineInOrTakeOut; // 用餐场景筛选：堂食/打包/外卖
    private Double minAmount; // 实付最低金额（元）
    private Double maxAmount; // 实付最高金额（元）
    private String auditFilter; // 财务审计过滤：refund/discount/revision
    private Boolean ignoreTimeRange; // 是否跨日全历史搜索
    private String startTime;
    private String endTime;
    private Integer shopId;
    private Boolean allShops;

    public PageBean() {
    }

    public PageBean(int pageNum, int pageSize, String query) {
        this.pageNum = pageNum;
        this.pageSize = pageSize;
        this.query = query;
    }

    public PageBean(int pageNum, int pageSize) {
        super();
        this.pageNum = pageNum;
        this.pageSize = pageSize;
    }

    public int getPageNum() {
        return pageNum;
    }

    public void setPageNum(int pageNum) {
        this.pageNum = pageNum;
    }

    public int getPageSize() {
        return pageSize;
    }

    public void setPageSize(int pageSize) {
        this.pageSize = pageSize;
    }

    public int getStart() {
        return (pageNum-1)*pageSize;
    }

    public String getQuery() {
        return query;
    }

    public void setQuery(String query) {
        this.query = query;
    }

    public String getStartTime() {
        return startTime;
    }

    public void setStartTime(String startTime) {
        this.startTime = startTime;
    }

    public String getEndTime() {
        return endTime;
    }

    public void setEndTime(String endTime) {
        this.endTime = endTime;
    }

    public Integer getShopId() {
        return shopId;
    }

    public void setShopId(Integer shopId) {
        this.shopId = shopId;
    }

    public Boolean getAllShops() {
        return allShops;
    }

    public void setAllShops(Boolean allShops) {
        this.allShops = allShops;
    }

    public String getKeyword() {
        return keyword;
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword;
    }

    public String getOrderNo() {
        return orderNo;
    }

    public void setOrderNo(String orderNo) {
        this.orderNo = orderNo;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getTransac_status() {
        return transac_status;
    }

    public void setTransac_status(String transac_status) {
        this.transac_status = transac_status;
    }

    public String getTableNumber() {
        return tableNumber;
    }

    public void setTableNumber(String tableNumber) {
        this.tableNumber = tableNumber;
    }

    public String getPaymentMethod() {
        return paymentMethod;
    }

    public void setPaymentMethod(String paymentMethod) {
        this.paymentMethod = paymentMethod;
    }

    public String getOrderChannel() {
        return orderChannel;
    }

    public void setOrderChannel(String orderChannel) {
        this.orderChannel = orderChannel;
    }

    public String getDineInOrTakeOut() {
        return dineInOrTakeOut;
    }

    public void setDineInOrTakeOut(String dineInOrTakeOut) {
        this.dineInOrTakeOut = dineInOrTakeOut;
    }

    public Double getMinAmount() {
        return minAmount;
    }

    public void setMinAmount(Double minAmount) {
        this.minAmount = minAmount;
    }

    public Double getMaxAmount() {
        return maxAmount;
    }

    public void setMaxAmount(Double maxAmount) {
        this.maxAmount = maxAmount;
    }

    public String getAuditFilter() {
        return auditFilter;
    }

    public void setAuditFilter(String auditFilter) {
        this.auditFilter = auditFilter;
    }

    public Boolean getIgnoreTimeRange() {
        return ignoreTimeRange;
    }

    public void setIgnoreTimeRange(Boolean ignoreTimeRange) {
        this.ignoreTimeRange = ignoreTimeRange;
    }
}
