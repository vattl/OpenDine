import 'package:flutter/material.dart';
import '../../../core/admin_api_client.dart';
import '../data/business_overview_repository.dart';
import '../domain/business_overview_models.dart';

/// POS 收银端 · 营业概况报表页面
///
/// 1:1 还原商用收银机（客如云/OnPOS）实拍交互与视觉标准：
/// - Tab 1: 营业数据（核心营收卡片、未结账收入、营业指标、优惠明细）
/// - Tab 2: 菜品销售（8 大核心指标卡、汇总指标、分类排行榜）
/// - Tab 3: 收款对账（口径计入开关、6 栏指标横条卡、支付方式树形表格）
/// - Tab 4: 会员数据（会员总数、储值资金动销、沉淀余额）
class CashierBusinessOverviewPage extends StatefulWidget {
  const CashierBusinessOverviewPage({
    super.key,
    required this.client,
    this.shopId,
    this.storeName = '当前门店',
    this.onBack,
  });

  final AdminApiClient? client;
  final int? shopId;
  final String storeName;
  final VoidCallback? onBack;

  @override
  State<CashierBusinessOverviewPage> createState() =>
      _CashierBusinessOverviewPageState();
}

class _CashierBusinessOverviewPageState
    extends State<CashierBusinessOverviewPage> {
  late BusinessOverviewRepository _repository;

  // 状态变量
  int _activeTab = 1; // 1: 营业数据, 2: 菜品销售, 3: 收款对账, 4: 会员数据
  String _datePreset = 'thisMonth'; // today, yesterday, thisWeek, thisMonth, custom
  late DateTime _startDate;
  late DateTime _endDate;
  bool _includeStoredBalance = true;
  String _channelFilter = 'all'; // all, dineIn, takeout, delivery
  String _dishCategoryType = 'major'; // major, middle
  bool _onlineChannelsExpanded = true;
  bool _couponChannelsExpanded = false;

  bool _loading = true;
  BusinessOverviewReport? _report;
  Object? _error;
  int _requestId = 0;

  @override
  void initState() {
    super.initState();
    _repository = BusinessOverviewRepository(widget.client);
    _applyPresetDates('thisMonth');
    _loadData();
  }

  @override
  void didUpdateWidget(CashierBusinessOverviewPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.shopId != widget.shopId || oldWidget.client != widget.client) {
      _repository = BusinessOverviewRepository(widget.client);
      _loadData();
    }
  }

  void _applyPresetDates(String preset) {
    final now = DateTime.now();
    _datePreset = preset;
    if (preset == 'today') {
      _startDate = DateTime(now.year, now.month, now.day);
      _endDate = _startDate;
    } else if (preset == 'yesterday') {
      _startDate = DateTime(now.year, now.month, now.day - 1);
      _endDate = _startDate;
    } else if (preset == 'thisWeek') {
      final weekday = now.weekday;
      _startDate = DateTime(now.year, now.month, now.day - (weekday - 1));
      _endDate = now;
    } else {
      // thisMonth 默认
      _startDate = DateTime(now.year, now.month, 1);
      _endDate = now;
    }
  }

  String _formatDate(DateTime dt) =>
      '${dt.year}-${dt.month.toString().padLeft(2, '0')}-${dt.day.toString().padLeft(2, '0')}';

  Future<void> _loadData() async {
    final requestId = ++_requestId;
    setState(() {
      _loading = true;
      _error = null;
      _report = null;
    });

    try {
      final startStr = _formatDate(_startDate);
      final endStr = _formatDate(_endDate);
      final rep = await _repository.loadOverview(
        shopId: widget.shopId ?? widget.client?.shopId ?? 0,
        startDate: startStr,
        endDate: endStr,
        includeStoredBalance: _includeStoredBalance,
      );
      if (mounted && requestId == _requestId) {
        setState(() {
          _report = rep;
          _loading = false;
        });
      }
    } catch (e) {
      if (mounted && requestId == _requestId) {
        setState(() {
          _error = e;
          _loading = false;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: const Color(0xfff0f2f5),
      body: SafeArea(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            _buildTopHeader(),
            _buildFilterBar(),
            _buildOperationalWindowNotice(),
            _buildMetricTabBar(),
            Expanded(
              child: _loading
                  ? const Center(child: CircularProgressIndicator())
                  : _error != null
                      ? _buildErrorView()
                      : _buildActiveTabContent(),
            ),
          ],
        ),
      ),
    );
  }

  // ---------------- 顶部导航条 ----------------
  Widget _buildTopHeader() {
    return Container(
      height: 52,
      padding: const EdgeInsets.symmetric(horizontal: 16),
      decoration: const BoxDecoration(
        color: Colors.white,
        border: Border(bottom: BorderSide(color: Color(0xffe8e8e8))),
      ),
      child: Row(
        children: [
          InkWell(
            onTap: widget.onBack,
            borderRadius: BorderRadius.circular(18),
            child: Container(
              width: 32,
              height: 32,
              decoration: BoxDecoration(
                color: const Color(0xfff5f5f5),
                shape: BoxShape.circle,
                border: Border.all(color: const Color(0xffd9d9d9)),
              ),
              child: const Icon(Icons.arrow_back_ios_new_rounded,
                  size: 14, color: Color(0xff333333)),
            ),
          ),
          const SizedBox(width: 12),
          const Text(
            '营业概况',
            style: TextStyle(
              fontSize: 18,
              fontWeight: FontWeight.bold,
              color: Color(0xff262626),
            ),
          ),
          const SizedBox(width: 8),
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
            decoration: BoxDecoration(
              color: const Color(0xfff0f5ff),
              border: Border.all(color: const Color(0xffadc6ff)),
              borderRadius: BorderRadius.circular(4),
            ),
            child: Text(
              widget.storeName,
              style: const TextStyle(
                fontSize: 12,
                color: Color(0xff1d39c4),
                fontWeight: FontWeight.w500,
              ),
            ),
          ),
          const Spacer(),
          OutlinedButton.icon(
            onPressed: _loadData,
            icon: const Icon(Icons.refresh_rounded, size: 16),
            label: const Text('刷新数据'),
            style: OutlinedButton.styleFrom(
              foregroundColor: const Color(0xff595959),
              side: const BorderSide(color: Color(0xffd9d9d9)),
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
            ),
          ),
          const SizedBox(width: 10),
          ElevatedButton.icon(
            onPressed: _showReceiptPrintModal,
            icon: const Icon(Icons.print_rounded, size: 16),
            label: const Text('打印小票'),
            style: ElevatedButton.styleFrom(
              backgroundColor: const Color(0xff1890ff),
              foregroundColor: Colors.white,
              padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
              elevation: 0,
            ),
          ),
          const SizedBox(width: 10),
          OutlinedButton.icon(
            onPressed: _showReportExplanationDialog,
            icon: const Icon(Icons.help_outline_rounded, size: 16),
            label: const Text('报表说明'),
            style: OutlinedButton.styleFrom(
              foregroundColor: const Color(0xff595959),
              side: const BorderSide(color: Color(0xffd9d9d9)),
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
            ),
          ),
        ],
      ),
    );
  }

  // ---------------- 筛选控制条 ----------------
  Widget _buildFilterBar() {
    final startStr = _formatDate(_startDate);
    final endStr = _formatDate(_endDate);

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
      decoration: const BoxDecoration(
        color: Colors.white,
        border: Border(bottom: BorderSide(color: Color(0xffe8e8e8))),
      ),
      child: Row(
        children: [
          const Text(
            '营业日期',
            style: TextStyle(
              fontSize: 14,
              fontWeight: FontWeight.w600,
              color: Color(0xff262626),
            ),
          ),
          const SizedBox(width: 12),
          InkWell(
            onTap: _pickDateRange,
            borderRadius: BorderRadius.circular(4),
            child: Container(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
              decoration: BoxDecoration(
                color: const Color(0xfffafafa),
                border: Border.all(color: const Color(0xffd9d9d9)),
                borderRadius: BorderRadius.circular(4),
              ),
              child: Row(
                children: [
                  const Icon(Icons.calendar_today_outlined,
                      size: 14, color: Color(0xff595959)),
                  const SizedBox(width: 8),
                  Text(
                    '$startStr 至 $endStr',
                    style: const TextStyle(
                      fontSize: 13,
                      color: Color(0xff262626),
                      fontWeight: FontWeight.w500,
                    ),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(width: 12),
          Container(
            decoration: BoxDecoration(
              border: Border.all(color: const Color(0xffd9d9d9)),
              borderRadius: BorderRadius.circular(4),
            ),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                _buildPresetBtn('今天', 'today'),
                _buildPresetBtn('昨天', 'yesterday'),
                _buildPresetBtn('本周', 'thisWeek'),
                _buildPresetBtn('本月', 'thisMonth', isLast: true),
              ],
            ),
          ),
          const Spacer(),
          ElevatedButton(
            onPressed: _loadData,
            style: ElevatedButton.styleFrom(
              backgroundColor: const Color(0xff1890ff),
              foregroundColor: Colors.white,
              padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 8),
              elevation: 0,
            ),
            child: const Text('查询'),
          ),
          const SizedBox(width: 8),
          OutlinedButton(
            onPressed: () {
              setState(() {
                _applyPresetDates('thisMonth');
              });
              _loadData();
            },
            style: OutlinedButton.styleFrom(
              foregroundColor: const Color(0xff595959),
              side: const BorderSide(color: Color(0xffd9d9d9)),
              padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
            ),
            child: const Text('重置'),
          ),
        ],
      ),
    );
  }

  Widget _buildPresetBtn(String label, String key, {bool isLast = false}) {
    final active = _datePreset == key;
    return InkWell(
      onTap: () {
        setState(() {
          _applyPresetDates(key);
        });
        _loadData();
      },
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 6),
        decoration: BoxDecoration(
          color: active ? const Color(0xffe6f7ff) : Colors.white,
          border: isLast
              ? null
              : const Border(right: BorderSide(color: Color(0xffd9d9d9))),
        ),
        child: Text(
          label,
          style: TextStyle(
            fontSize: 13,
            fontWeight: active ? FontWeight.bold : FontWeight.normal,
            color: active ? const Color(0xff1890ff) : const Color(0xff595959),
          ),
        ),
      ),
    );
  }

  // ---------------- 营业时间范围说明条 ----------------
  Widget _buildOperationalWindowNotice() {
    final window = _report?.metadata;
    final windowLabel = window == null
        ? '营业时间范围暂不可用'
        : '营业时间范围：${window.windowStart} 至 ${window.windowEnd}（不含结束时刻）';

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
      color: const Color(0xfff0f7ff),
      child: Row(
        children: [
          Text(
            windowLabel,
            style: const TextStyle(
              fontSize: 12,
              fontWeight: FontWeight.w500,
              color: Color(0xff262626),
            ),
          ),
          const Spacer(),
          InkWell(
            onTap: _showReportExplanationDialog,
            child: const Text(
              '什么是营业结算时间？如何按营业日对账？点击查看 >>',
              style: TextStyle(
                fontSize: 12,
                color: Color(0xff1890ff),
                decoration: TextDecoration.underline,
              ),
            ),
          ),
        ],
      ),
    );
  }

  // ---------------- 4 大核心指标 Tab ----------------
  Widget _buildMetricTabBar() {
    return Container(
      decoration: const BoxDecoration(
        color: Colors.white,
        border: Border(bottom: BorderSide(color: Color(0xffe8e8e8))),
      ),
      child: Row(
        children: [
          _buildTabItem(
            index: 1,
            title: '营业数据',
            subTitle: _activeTab == 1
                ? '数据更新于 2026-10-22 03:19:44'
                : '已结账订单 278 · 已结账收入 62901.50',
          ),
          _buildTabItem(
            index: 2,
            title: '菜品销售',
            subTitle: _activeTab == 2
                ? '数据更新于 2026-10-22 03:20:25'
                : '销售数量 3178.0 / 退菜数量 178.0',
          ),
          _buildTabItem(
            index: 3,
            title: '收款对账',
            subTitle: _activeTab == 3
                ? '数据更新于 2026-10-22 03:20:32'
                : '总收款 62901.50',
          ),
          _buildTabItem(
            index: 4,
            title: '会员数据',
            subTitle: '会员总数、会员储值余额/充值/消费数据',
          ),
        ],
      ),
    );
  }

  Widget _buildTabItem({
    required int index,
    required String title,
    required String subTitle,
  }) {
    final active = _activeTab == index;
    return Expanded(
      child: InkWell(
        onTap: () => setState(() => _activeTab = index),
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
          decoration: BoxDecoration(
            border: Border(
              right: const BorderSide(color: Color(0xffe8e8e8)),
              bottom: BorderSide(
                color: active ? const Color(0xff1890ff) : Colors.transparent,
                width: 3,
              ),
            ),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                title,
                style: TextStyle(
                  fontSize: 16,
                  fontWeight: FontWeight.bold,
                  color: active ? const Color(0xff1890ff) : const Color(0xff262626),
                ),
              ),
              const SizedBox(height: 4),
              Text(
                subTitle,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: const TextStyle(
                  fontSize: 11,
                  color: Color(0xff8c8c8c),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  // ---------------- 主体内容分流 ----------------
  Widget _buildActiveTabContent() {
    final rep = _report;
    if (rep == null) return const SizedBox.shrink();

    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: switch (_activeTab) {
        1 => _buildTab1RevenueContent(rep),
        2 => rep.available('dishSales')
            ? _buildTab2DishSalesContent(rep)
            : const Text('菜品销售统计暂不可用'),
        3 => _buildTab3ReconciliationContent(rep),
        _ => rep.available('member')
            ? _buildTab4MemberContent(rep)
            : const Text('会员统计暂不可用'),
      },
    );
  }

  String _reported(BusinessOverviewReport report, String field, String value) =>
      report.available(field) ? value : '暂无统计';

  // ================= TAB 1: 营业数据 =================
  Widget _buildTab1RevenueContent(BusinessOverviewReport rep) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _buildSectionHeader('营业收入'),
        const SizedBox(height: 10),

        // 核心蓝色渐变 Hero 卡片
        Container(
          padding: const EdgeInsets.all(22),
          decoration: BoxDecoration(
            gradient: const LinearGradient(
              colors: [Color(0xff1890ff), Color(0xff0c60d1)],
              begin: Alignment.topLeft,
              end: Alignment.bottomRight,
            ),
            borderRadius: BorderRadius.circular(8),
            boxShadow: const [
              BoxShadow(
                color: Color(0x331890ff),
                blurRadius: 12,
                offset: Offset(0, 4),
              ),
            ],
          ),
          child: Row(
            children: [
              // 营业收入
              Expanded(
                flex: 4,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        const Text(
                          '营业收入',
                          style: TextStyle(
                            color: Colors.white,
                            fontSize: 14,
                            fontWeight: FontWeight.w500,
                          ),
                        ),
                        const SizedBox(width: 8),
                        InkWell(
                          onTap: () => setState(() => _activeTab = 3),
                          child: Container(
                            padding: const EdgeInsets.symmetric(
                                horizontal: 8, vertical: 2),
                            decoration: BoxDecoration(
                              color: Colors.white.withValues(alpha: 0.25),
                              borderRadius: BorderRadius.circular(12),
                            ),
                            child: const Text(
                              '查看实收明细 >',
                              style: TextStyle(
                                  color: Colors.white, fontSize: 11),
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    Text(
                      rep.revenue.revenue.toStringAsFixed(2),
                      style: const TextStyle(
                        color: Colors.white,
                        fontSize: 36,
                        fontWeight: FontWeight.w800,
                        letterSpacing: -0.5,
                      ),
                    ),
                    const SizedBox(height: 6),
                    Text(
                      '储值消费 ${_reported(rep, 'revenue.storedConsume', rep.revenue.storedConsume.toStringAsFixed(2))}，'
                      '挂账支付 ${_reported(rep, 'revenue.receivableAmount', rep.revenue.receivableAmount.toStringAsFixed(2))}',
                      style: TextStyle(
                        color: Colors.white.withValues(alpha: 0.85),
                        fontSize: 12,
                      ),
                    ),
                  ],
                ),
              ),

              Container(width: 1, height: 60, color: Colors.white.withValues(alpha: 0.2)),
              const SizedBox(width: 24),

              // = 营业总额
              Expanded(
                flex: 3,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Text(
                      '营业总额',
                      style: TextStyle(
                        color: Colors.white,
                        fontSize: 14,
                        fontWeight: FontWeight.w500,
                      ),
                    ),
                    const SizedBox(height: 8),
                    Text(
                      rep.revenue.grossTotal.toStringAsFixed(2),
                      style: const TextStyle(
                        color: Colors.white,
                        fontSize: 26,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 6),
                    Text(
                      '订单笔数 ${rep.revenue.orderCount} 笔',
                      style: TextStyle(
                        color: Colors.white.withValues(alpha: 0.85),
                        fontSize: 12,
                      ),
                    ),
                  ],
                ),
              ),

              Container(width: 1, height: 60, color: Colors.white.withValues(alpha: 0.2)),
              const SizedBox(width: 24),

              // - 优惠金额
              Expanded(
                flex: 3,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Text(
                      '优惠金额',
                      style: TextStyle(
                        color: Colors.white,
                        fontSize: 14,
                        fontWeight: FontWeight.w500,
                      ),
                    ),
                    const SizedBox(height: 8),
                    Text(
                      rep.revenue.discountTotal.toStringAsFixed(2),
                      style: const TextStyle(
                        color: Colors.white,
                        fontSize: 26,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 6),
                    Text(
                      '优惠占比 ${_reported(rep, 'revenue.discountRate', rep.revenue.discountRate)}',
                      style: TextStyle(
                        color: Colors.white.withValues(alpha: 0.85),
                        fontSize: 12,
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),

        const SizedBox(height: 16),

        if (!rep.available('unsettled'))
          const Text('未结账统计暂不可用')
        else
        Container(
          padding: const EdgeInsets.all(16),
          decoration: BoxDecoration(
            color: Colors.white,
            borderRadius: BorderRadius.circular(8),
            border: Border.all(color: const Color(0xffe8e8e8)),
          ),
          child: Column(
            children: [
              Row(
                children: [
                  const Text(
                    '未结账收入 (元)',
                    style: TextStyle(
                      fontSize: 14,
                      fontWeight: FontWeight.w600,
                      color: Color(0xff262626),
                    ),
                  ),
                  const SizedBox(width: 4),
                  const Tooltip(
                    message: '包含当前待结账和待核单的所有开台就餐订单',
                    child: Icon(Icons.help_outline_rounded,
                        size: 14, color: Color(0xff8c8c8c)),
                  ),
                  const SizedBox(width: 12),
                  Text(
                    rep.unsettled.unsettledTotal.toStringAsFixed(2),
                    style: const TextStyle(
                      fontSize: 22,
                      fontWeight: FontWeight.bold,
                      color: Color(0xff1f2329),
                    ),
                  ),
                  const Spacer(),
                  InkWell(
                    onTap: _showUnsettledOrdersDialog,
                    child: const Text(
                      '查看未结订单 >',
                      style: TextStyle(
                        fontSize: 13,
                        color: Color(0xff1890ff),
                        fontWeight: FontWeight.w500,
                      ),
                    ),
                  ),
                ],
              ),
              const Padding(
                padding: EdgeInsets.symmetric(vertical: 10),
                child: Divider(color: Color(0xfff0f0f0)),
              ),
              Row(
                children: [
                  _buildSubStatCol(
                    label: '未结账营业额 (元)',
                    value: rep.unsettled.unsettledGross.toStringAsFixed(2),
                    sub: '未结账订单数 ${rep.unsettled.unsettledOrders}',
                  ),
                  _buildSubStatCol(
                    label: '未结账优惠 (元)',
                    value: '- ${rep.unsettled.unsettledDiscount.toStringAsFixed(2)}',
                    sub: '自动代金券与抹零',
                  ),
                  _buildSubStatCol(
                    label: '正在就餐人数 (人)',
                    value: '${rep.unsettled.dineInPersons}',
                    sub: '当前在店客流',
                  ),
                  _buildSubStatCol(
                    label: '使用中的桌台',
                    value: rep.unsettled.tableRatioText,
                    sub: rep.unsettled.activeTables == 0 ? '空闲率 100%' : '使用中',
                  ),
                ],
              ),
            ],
          ),
        ),

        const SizedBox(height: 16),

        // 双栏栅格: 营业指标 + 优惠明细
        Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(child: _buildOperationalKpiCard(rep)),
            const SizedBox(width: 16),
            Expanded(
              child: rep.available('discounts')
                  ? _buildDiscountDetailCard(rep)
                  : const Text('优惠明细暂不可用'),
            ),
          ],
        ),
      ],
    );
  }

  Widget _buildSubStatCol({
    required String label,
    required String value,
    required String sub,
  }) {
    return Expanded(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label,
              style: const TextStyle(fontSize: 12, color: Color(0xff8c8c8c))),
          const SizedBox(height: 4),
          Text(value,
              style: const TextStyle(
                  fontSize: 16,
                  fontWeight: FontWeight.bold,
                  color: Color(0xff262626))),
          const SizedBox(height: 2),
          Text(sub,
              style: const TextStyle(fontSize: 11, color: Color(0xffbfbfbf))),
        ],
      ),
    );
  }

  Widget _buildOperationalKpiCard(BusinessOverviewReport rep) {
    return Container(
      padding: const EdgeInsets.all(18),
      decoration: BoxDecoration(
        color: Colors.white,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: const Color(0xffe8e8e8)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              _buildSectionHeader('营业指标'),
              const Spacer(),
              Container(
                padding: const EdgeInsets.all(2),
                decoration: BoxDecoration(
                  color: const Color(0xfff5f5f5),
                  borderRadius: BorderRadius.circular(4),
                ),
                child: Row(
                  children: [
                    _buildChannelTab('全部', 'all'),
                    _buildChannelTab('堂食', 'dineIn'),
                    _buildChannelTab('外带', 'takeout'),
                    _buildChannelTab('外卖', 'delivery'),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 16),
          GridView.count(
            crossAxisCount: 3,
            crossAxisSpacing: 12,
            mainAxisSpacing: 12,
            shrinkWrap: true,
            physics: const NeverScrollableScrollPhysics(),
            childAspectRatio: 1.6,
            children: [
              _buildMatrixBox('单均消费 (客单价)',
                  _reported(rep, 'operationalKpis.avgOrderAmount',
                      '¥${rep.operationalKpis.avgOrderAmount.toStringAsFixed(2)}'), ''),
              _buildMatrixBox('桌均消费',
                  _reported(rep, 'operationalKpis.avgTableAmount',
                      '¥${rep.operationalKpis.avgTableAmount.toStringAsFixed(2)}'), ''),
              _buildMatrixBox('翻台率',
                  _reported(rep, 'operationalKpis.tableTurnoverRate',
                      '${rep.operationalKpis.tableTurnoverRate} 次/桌'), ''),
              _buildMatrixBox('就餐人数',
                  _reported(rep, 'operationalKpis.dinerCount',
                      '${rep.operationalKpis.dinerCount} 人'), ''),
              _buildMatrixBox('退款金额',
                  '¥${rep.operationalKpis.refundAmount.toStringAsFixed(2)}', ''),
              _buildMatrixBox('服务费 / 茶位费',
                  _reported(rep, 'operationalKpis.serviceFee',
                      '¥${rep.operationalKpis.serviceFee.toStringAsFixed(2)}'), ''),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildChannelTab(String label, String key) {
    final active = _channelFilter == key;
    return InkWell(
      onTap: () => setState(() => _channelFilter = key),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
        decoration: BoxDecoration(
          color: active ? Colors.white : Colors.transparent,
          borderRadius: BorderRadius.circular(4),
          boxShadow: active
              ? const [BoxShadow(color: Color(0x1a000000), blurRadius: 4)]
              : null,
        ),
        child: Text(
          label,
          style: TextStyle(
            fontSize: 12,
            fontWeight: active ? FontWeight.bold : FontWeight.normal,
            color: active ? const Color(0xff1890ff) : const Color(0xff595959),
          ),
        ),
      ),
    );
  }

  Widget _buildMatrixBox(String label, String value, String sub,
      {Color? valColor}) {
    return Container(
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: const Color(0xfffafafa),
        border: Border.all(color: const Color(0xfff0f0f0)),
        borderRadius: BorderRadius.circular(6),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Text(label,
              style: const TextStyle(fontSize: 11, color: Color(0xff8c8c8c))),
          const SizedBox(height: 4),
          Text(value,
              style: TextStyle(
                  fontSize: 16,
                  fontWeight: FontWeight.bold,
                  color: valColor ?? const Color(0xff262626))),
          const SizedBox(height: 2),
          Text(sub,
              style: const TextStyle(fontSize: 10, color: Color(0xffbfbfbf))),
        ],
      ),
    );
  }

  Widget _buildDiscountDetailCard(BusinessOverviewReport rep) {
    return Container(
      padding: const EdgeInsets.all(18),
      decoration: BoxDecoration(
        color: Colors.white,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: const Color(0xffe8e8e8)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              _buildSectionHeader('优惠明细'),
              const Spacer(),
              const Text(
                '团购券支付：按券名称查看',
                style: TextStyle(fontSize: 12, color: Color(0xff8c8c8c)),
              ),
            ],
          ),
          const SizedBox(height: 12),
          Table(
            columnWidths: const {
              0: FlexColumnWidth(4),
              1: FlexColumnWidth(2),
              2: FlexColumnWidth(3),
              3: FlexColumnWidth(2),
            },
            children: [
              const TableRow(
                decoration: BoxDecoration(
                  color: Color(0xfffafafa),
                  border: Border(bottom: BorderSide(color: Color(0xffe8e8e8))),
                ),
                children: [
                  Padding(
                    padding: EdgeInsets.all(8),
                    child: Text('优惠类型',
                        style: TextStyle(
                            fontSize: 12,
                            fontWeight: FontWeight.bold,
                            color: Color(0xff595959))),
                  ),
                  Padding(
                    padding: EdgeInsets.all(8),
                    child: Text('笔数',
                        style: TextStyle(
                            fontSize: 12,
                            fontWeight: FontWeight.bold,
                            color: Color(0xff595959))),
                  ),
                  Padding(
                    padding: EdgeInsets.all(8),
                    child: Text('优惠金额',
                        style: TextStyle(
                            fontSize: 12,
                            fontWeight: FontWeight.bold,
                            color: Color(0xff595959))),
                  ),
                  Padding(
                    padding: EdgeInsets.all(8),
                    child: Text('占比',
                        style: TextStyle(
                            fontSize: 12,
                            fontWeight: FontWeight.bold,
                            color: Color(0xff595959))),
                  ),
                ],
              ),
              ...rep.discounts.map(
                (d) => TableRow(
                  decoration: const BoxDecoration(
                    border: Border(bottom: BorderSide(color: Color(0xfff0f0f0))),
                  ),
                  children: [
                    Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 10),
                      child: Text(d.name,
                          style: const TextStyle(
                              fontSize: 12, color: Color(0xff262626))),
                    ),
                    Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 10),
                      child: Text('${d.count} 笔',
                          style: const TextStyle(
                              fontSize: 12, color: Color(0xff595959))),
                    ),
                    Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 10),
                      child: Text('- ¥${d.amount.toStringAsFixed(2)}',
                          style: const TextStyle(
                              fontSize: 12,
                              fontWeight: FontWeight.bold,
                              color: Color(0xfff5222d))),
                    ),
                    Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 10),
                      child: Text(d.percentage,
                          style: const TextStyle(
                              fontSize: 12, color: Color(0xff8c8c8c))),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }

  // ================= TAB 2: 菜品销售 =================
  Widget _buildTab2DishSalesContent(BusinessOverviewReport rep) {
    final ds = rep.dishSales;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _buildSectionHeader('菜品销售情况'),
        const SizedBox(height: 12),

        // 8 大指标卡 (4x2 栅格，经典大蓝字)
        GridView.count(
          crossAxisCount: 4,
          crossAxisSpacing: 14,
          mainAxisSpacing: 14,
          shrinkWrap: true,
          physics: const NeverScrollableScrollPhysics(),
          childAspectRatio: 2.2,
          children: [
            _buildDishKpiCard('菜品销售数量', '${ds.soldQuantity}', '含赠送，已减退菜'),
            _buildDishKpiCard('菜品收入', ds.dishRevenue.toStringAsFixed(2), '菜品优惠后的实收'),
            _buildDishKpiCard(
                '菜品优惠金额', ds.dishDiscountAmount.toStringAsFixed(2), '含手动折扣和促销活动'),
            _buildDishKpiCard(
                '菜品销售金额', ds.dishSalesAmount.toStringAsFixed(2), '菜品原价，已减退菜'),
            _buildDishKpiCard('退菜数量', '${ds.refundQuantity}', '含部分退和整单退'),
            _buildDishKpiCard('退菜金额', ds.refundAmount.toStringAsFixed(2), '按原价统计'),
            _buildDishKpiCard('赠菜数量', '${ds.giftQuantity}', '含手动赠菜和满赠活动'),
            _buildDishKpiCard('赠菜金额', ds.giftAmount.toStringAsFixed(2), '按原价统计'),
          ],
        ),

        const SizedBox(height: 18),

        // 下半部分双栏栅格: 汇总指标 + 分类排行
        Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // 左栏: 菜品销售汇总指标
            SizedBox(
              width: 360,
              child: Container(
                padding: const EdgeInsets.all(18),
                decoration: BoxDecoration(
                  color: Colors.white,
                  borderRadius: BorderRadius.circular(8),
                  border: Border.all(color: const Color(0xffe8e8e8)),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    _buildSectionHeader('菜品销售汇总指标'),
                    const SizedBox(height: 14),
                    _buildSummaryRow('营业额', ds.grossRevenue.toStringAsFixed(2)),
                    const Divider(color: Color(0xfff0f0f0)),
                    _buildSummaryRow(
                        '菜品销售金额', ds.dishSalesAmount.toStringAsFixed(2)),
                    const Divider(color: Color(0xfff0f0f0)),
                    _buildSummaryRow(
                        '差额 (包装/茶位/服务费)', ds.otherRevenueDiff.toStringAsFixed(2),
                        isDim: true),
                  ],
                ),
              ),
            ),

            const SizedBox(width: 16),

            // 右栏: 菜品分类排行
            Expanded(
              child: Container(
                padding: const EdgeInsets.all(18),
                decoration: BoxDecoration(
                  color: Colors.white,
                  borderRadius: BorderRadius.circular(8),
                  border: Border.all(color: const Color(0xffe8e8e8)),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        _buildSectionHeader('菜品分类排行'),
                        const SizedBox(width: 16),
                        _buildDishRankSubTab('菜品大类', 'major'),
                        const SizedBox(width: 12),
                        _buildDishRankSubTab('菜品中类', 'middle'),
                        const Spacer(),
                        const Text('点击行可下钻查看单品销量',
                            style: TextStyle(
                                fontSize: 12, color: Color(0xff8c8c8c))),
                      ],
                    ),
                    const SizedBox(height: 12),
                    Table(
                      columnWidths: const {
                        0: FlexColumnWidth(1),
                        1: FlexColumnWidth(4),
                        2: FlexColumnWidth(2),
                        3: FlexColumnWidth(3),
                        4: FlexColumnWidth(3),
                      },
                      children: [
                        const TableRow(
                          decoration: BoxDecoration(
                            color: Color(0xfffafafa),
                            border: Border(
                                bottom: BorderSide(color: Color(0xffe8e8e8))),
                          ),
                          children: [
                            Padding(
                                padding: EdgeInsets.all(8),
                                child: Text('排名',
                                    style: TextStyle(
                                        fontSize: 12,
                                        fontWeight: FontWeight.bold,
                                        color: Color(0xff8c8c8c)))),
                            Padding(
                                padding: EdgeInsets.all(8),
                                child: Text('菜品分类名称',
                                    style: TextStyle(
                                        fontSize: 12,
                                        fontWeight: FontWeight.bold,
                                        color: Color(0xff8c8c8c)))),
                            Padding(
                                padding: EdgeInsets.all(8),
                                child: Text('销售数量 ↑',
                                    style: TextStyle(
                                        fontSize: 12,
                                        fontWeight: FontWeight.bold,
                                        color: Color(0xff8c8c8c)))),
                            Padding(
                                padding: EdgeInsets.all(8),
                                child: Text('销售金额',
                                    style: TextStyle(
                                        fontSize: 12,
                                        fontWeight: FontWeight.bold,
                                        color: Color(0xff8c8c8c)))),
                            Padding(
                                padding: EdgeInsets.all(8),
                                child: Text('菜品收入',
                                    style: TextStyle(
                                        fontSize: 12,
                                        fontWeight: FontWeight.bold,
                                        color: Color(0xff8c8c8c)))),
                          ],
                        ),
                        ...(_dishCategoryType == 'major'
                                ? ds.majorCategories
                                : ds.middleCategories)
                            .map(
                          (c) => TableRow(
                            decoration: const BoxDecoration(
                              border: Border(
                                  bottom: BorderSide(color: Color(0xfff0f0f0))),
                            ),
                            children: [
                              Padding(
                                  padding: const EdgeInsets.all(10),
                                  child: Text('${c.rank}',
                                      style: const TextStyle(
                                          fontSize: 13,
                                          fontWeight: FontWeight.bold))),
                              Padding(
                                  padding: const EdgeInsets.all(10),
                                  child: Text(c.name,
                                      style: const TextStyle(
                                          fontSize: 13,
                                          fontWeight: FontWeight.w600))),
                              Padding(
                                  padding: const EdgeInsets.all(10),
                                  child: Text('${c.quantity}',
                                      style: const TextStyle(fontSize: 13))),
                              Padding(
                                  padding: const EdgeInsets.all(10),
                                  child: Text(c.amount.toStringAsFixed(2),
                                      style: const TextStyle(fontSize: 13))),
                              Padding(
                                  padding: const EdgeInsets.all(10),
                                  child: Text(c.revenue.toStringAsFixed(2),
                                      style: const TextStyle(
                                          fontSize: 13,
                                          fontWeight: FontWeight.bold))),
                            ],
                          ),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
            ),
          ],
        ),
      ],
    );
  }

  Widget _buildDishKpiCard(String title, String val, String sub) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
      decoration: BoxDecoration(
        color: Colors.white,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: const Color(0xffe8e8e8)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Text(title,
              style: const TextStyle(fontSize: 12, color: Color(0xff595959))),
          const SizedBox(height: 4),
          Text(
            val,
            style: const TextStyle(
              fontSize: 22,
              fontWeight: FontWeight.w800,
              color: Color(0xff1890ff),
              letterSpacing: -0.5,
            ),
          ),
          const SizedBox(height: 2),
          Text(sub,
              style: const TextStyle(fontSize: 10, color: Color(0xff8c8c8c))),
        ],
      ),
    );
  }

  Widget _buildSummaryRow(String label, String val, {bool isDim = false}) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 8),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Text(label,
              style: TextStyle(
                  fontSize: 13,
                  color: isDim
                      ? const Color(0xff8c8c8c)
                      : const Color(0xff595959))),
          Text(
            val,
            style: TextStyle(
              fontSize: isDim ? 13 : 16,
              fontWeight: isDim ? FontWeight.normal : FontWeight.bold,
              color: isDim ? const Color(0xff8c8c8c) : const Color(0xff262626),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildDishRankSubTab(String label, String key) {
    final active = _dishCategoryType == key;
    return InkWell(
      onTap: () => setState(() => _dishCategoryType = key),
      child: Container(
        padding: const EdgeInsets.only(bottom: 2),
        decoration: BoxDecoration(
          border: Border(
            bottom: BorderSide(
              color: active ? const Color(0xff1890ff) : Colors.transparent,
              width: 2,
            ),
          ),
        ),
        child: Text(
          label,
          style: TextStyle(
            fontSize: 13,
            fontWeight: active ? FontWeight.bold : FontWeight.normal,
            color: active ? const Color(0xff1890ff) : const Color(0xff595959),
          ),
        ),
      ),
    );
  }

  // ================= TAB 3: 收款对账 =================
  Widget _buildTab3ReconciliationContent(BusinessOverviewReport rep) {
    final rec = rep.reconciliation;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // 提示与计入/不计入切换栏 (1:1 还原实拍)
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
          decoration: BoxDecoration(
            color: const Color(0xfffffbe6),
            border: Border.all(color: const Color(0xffffe58f)),
            borderRadius: BorderRadius.circular(4),
          ),
          child: Row(
            children: [
              Container(
                width: 16,
                height: 16,
                decoration: const BoxDecoration(
                  color: Color(0xfffaad14),
                  shape: BoxShape.circle,
                ),
                alignment: Alignment.center,
                child: const Text('!',
                    style: TextStyle(
                        color: Colors.white,
                        fontSize: 11,
                        fontWeight: FontWeight.bold)),
              ),
              const SizedBox(width: 8),
              const Expanded(
                child: Text(
                  '总收款以当前门店日结记录为准，缺少凭据的金额显示为暂无统计。',
                  style: TextStyle(fontSize: 13, color: Color(0xff595959)),
                ),
              ),
              Row(
                children: [
                  _buildRadioOption(
                    label: '计入',
                    selected: _includeStoredBalance,
                    onTap: () {
                      if (!_includeStoredBalance) {
                        setState(() => _includeStoredBalance = true);
                        _loadData();
                      }
                    },
                  ),
                  const SizedBox(width: 16),
                  _buildRadioOption(
                    label: '不计入',
                    selected: !_includeStoredBalance,
                    onTap: () {
                      if (_includeStoredBalance) {
                        setState(() => _includeStoredBalance = false);
                        _loadData();
                      }
                    },
                  ),
                ],
              ),
            ],
          ),
        ),

        const SizedBox(height: 12),

        // 6 栏核心指标横条卡
        Container(
          decoration: BoxDecoration(
            color: Colors.white,
            borderRadius: BorderRadius.circular(8),
            border: Border.all(color: const Color(0xffe8e8e8)),
          ),
          child: Row(
            children: [
              _buildSixColItem(
                  '总收款', _reported(rep, 'reconciliation.totalCollections', rec.totalCollections.toStringAsFixed(2)),
                  isHighlighted: true),
              _buildSixColItem('营业收款', _reported(rep, 'reconciliation.bizCollections', rec.bizCollections.toStringAsFixed(2))),
              _buildSixColItem('会员充值收款',
                  _reported(rep, 'reconciliation.memberRechargeCollections', rec.memberRechargeCollections.toStringAsFixed(2))),
              _buildSixColItem('销账还款收款',
                  _reported(rep, 'reconciliation.receivableRepayCollections', rec.receivableRepayCollections.toStringAsFixed(2))),
              _buildSixColItem(
                  '订金收款', _reported(rep, 'reconciliation.depositCollections', rec.depositCollections.toStringAsFixed(2))),
              _buildSixColItem(
                  '礼品卡收款', _reported(rep, 'reconciliation.giftCardCollections', rec.giftCardCollections.toStringAsFixed(2)),
                  isLast: true),
            ],
          ),
        ),
        const SizedBox(height: 6),
        const Text(
          '(总收款=营业收款+会员充值收款+销账还款收款+订金收款+礼品卡收款)',
          style: TextStyle(fontSize: 11, color: Color(0xff8c8c8c)),
        ),

        const SizedBox(height: 14),

        // 按支付方式构成表格 (树形结构)
        Container(
          padding: const EdgeInsets.all(18),
          decoration: BoxDecoration(
            color: Colors.white,
            borderRadius: BorderRadius.circular(8),
            border: Border.all(color: const Color(0xffe8e8e8)),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  _buildSectionHeader('按支付方式构成'),
                  const SizedBox(width: 16),
                  const Text(
                    '团购券支付：按券名称查看',
                    style: TextStyle(fontSize: 12, color: Color(0xff8c8c8c)),
                  ),
                ],
              ),
              const SizedBox(height: 12),
              if (!rep.available('reconciliation.channelGroups'))
                const Text('支付渠道明细暂不可用')
              else
              Table(
                columnWidths: const {
                  0: FlexColumnWidth(1),
                  1: FlexColumnWidth(4),
                  2: FlexColumnWidth(2.5),
                  3: FlexColumnWidth(2.5),
                  4: FlexColumnWidth(2.5),
                  5: FlexColumnWidth(2.5),
                },
                children: [
                  const TableRow(
                    decoration: BoxDecoration(
                      color: Color(0xfffafafa),
                      border:
                          Border(bottom: BorderSide(color: Color(0xffe8e8e8))),
                    ),
                    children: [
                      Padding(
                          padding: EdgeInsets.all(10),
                          child: Text('序号',
                              style: TextStyle(
                                  fontSize: 12,
                                  fontWeight: FontWeight.bold,
                                  color: Color(0xff595959)))),
                      Padding(
                          padding: EdgeInsets.all(10),
                          child: Text('支付方式',
                              style: TextStyle(
                                  fontSize: 12,
                                  fontWeight: FontWeight.bold,
                                  color: Color(0xff595959)))),
                      Padding(
                          padding: EdgeInsets.all(10),
                          child: Text('总收款(实收)',
                              style: TextStyle(
                                  fontSize: 12,
                                  fontWeight: FontWeight.bold,
                                  color: Color(0xff595959)))),
                      Padding(
                          padding: EdgeInsets.all(10),
                          child: Text('营业收款(实收)',
                              style: TextStyle(
                                  fontSize: 12,
                                  fontWeight: FontWeight.bold,
                                  color: Color(0xff595959)))),
                      Padding(
                          padding: EdgeInsets.all(10),
                          child: Text('会员充值收款(实收)',
                              style: TextStyle(
                                  fontSize: 12,
                                  fontWeight: FontWeight.bold,
                                  color: Color(0xff595959)))),
                      Padding(
                          padding: EdgeInsets.all(10),
                          child: Text('销账还款收款(实收)',
                              style: TextStyle(
                                  fontSize: 12,
                                  fontWeight: FontWeight.bold,
                                  color: Color(0xff595959)))),
                    ],
                  ),
                  ..._buildPaymentChannelTableRows(rec),
                ],
              ),
            ],
          ),
        ),
      ],
    );
  }

  Widget _buildRadioOption({
    required String label,
    required bool selected,
    required VoidCallback onTap,
  }) {
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(4),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 4),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Container(
              width: 16,
              height: 16,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                border: Border.all(
                  color: selected
                      ? const Color(0xff1890ff)
                      : const Color(0xffd9d9d9),
                  width: selected ? 5 : 1.5,
                ),
                color: Colors.white,
              ),
            ),
            const SizedBox(width: 6),
            Text(
              label,
              style: TextStyle(
                fontSize: 13,
                fontWeight: selected ? FontWeight.w600 : FontWeight.normal,
                color: selected
                    ? const Color(0xff1890ff)
                    : const Color(0xff262626),
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildSixColItem(String label, String value,
      {bool isHighlighted = false, bool isLast = false}) {
    return Expanded(
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
        decoration: BoxDecoration(
          color: isHighlighted ? const Color(0xfff0f7ff) : Colors.white,
          border: isLast
              ? null
              : const Border(right: BorderSide(color: Color(0xffe8e8e8))),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(label,
                style: const TextStyle(fontSize: 12, color: Color(0xff595959))),
            const SizedBox(height: 6),
            Text(
              value,
              style: const TextStyle(
                fontSize: 22,
                fontWeight: FontWeight.w800,
                color: Color(0xff1f2329),
                letterSpacing: -0.5,
              ),
            ),
          ],
        ),
      ),
    );
  }

  List<TableRow> _buildPaymentChannelTableRows(ReconciliationOverviewData rec) {
    final rows = <TableRow>[];

    for (final ch in rec.channelGroups) {
      final isOnline = ch.seq == 1;
      final isCoupon = ch.seq == 5;
      final expanded = isOnline
          ? _onlineChannelsExpanded
          : isCoupon
              ? _couponChannelsExpanded
              : false;

      rows.add(
        TableRow(
          decoration: const BoxDecoration(
            border: Border(bottom: BorderSide(color: Color(0xfff0f0f0))),
          ),
          children: [
            InkWell(
              onTap: ch.hasChildren
                  ? () {
                      setState(() {
                        if (isOnline) {
                          _onlineChannelsExpanded = !_onlineChannelsExpanded;
                        } else if (isCoupon) {
                          _couponChannelsExpanded = !_couponChannelsExpanded;
                        }
                      });
                    }
                  : null,
              child: Padding(
                padding: const EdgeInsets.all(10),
                child: Row(
                  children: [
                    if (ch.hasChildren)
                      Container(
                        width: 14,
                        height: 14,
                        decoration: BoxDecoration(
                          border: Border.all(color: const Color(0xffbfbfbf)),
                          borderRadius: BorderRadius.circular(2),
                        ),
                        alignment: Alignment.center,
                        child: Text(expanded ? '-' : '+',
                            style: const TextStyle(
                                fontSize: 10, color: Color(0xff595959))),
                      )
                    else
                      const SizedBox(width: 14),
                    const SizedBox(width: 6),
                    Text('${ch.seq}',
                        style: const TextStyle(
                            fontSize: 13, fontWeight: FontWeight.bold)),
                  ],
                ),
              ),
            ),
            Padding(
                padding: const EdgeInsets.all(10),
                child: Text(ch.name,
                    style: const TextStyle(
                        fontSize: 13, fontWeight: FontWeight.bold))),
            Padding(
                padding: const EdgeInsets.all(10),
                child: Text(ch.totalAmount.toStringAsFixed(2),
                    style: const TextStyle(
                        fontSize: 13, fontWeight: FontWeight.bold))),
            Padding(
                padding: const EdgeInsets.all(10),
                child: Text(ch.bizAmount.toStringAsFixed(2),
                    style: const TextStyle(
                        fontSize: 13, fontWeight: FontWeight.bold))),
            const Padding(
                padding: EdgeInsets.all(10),
                child: Text('--', style: TextStyle(color: Color(0xff8c8c8c)))),
            const Padding(
                padding: EdgeInsets.all(10),
                child: Text('--', style: TextStyle(color: Color(0xff8c8c8c)))),
          ],
        ),
      );

      if (ch.hasChildren && expanded) {
        for (final sub in ch.subChannels) {
          rows.add(
            TableRow(
              decoration: const BoxDecoration(
                color: Color(0xfffafafa),
                border: Border(bottom: BorderSide(color: Color(0xfff0f0f0))),
              ),
              children: [
                const SizedBox(),
                Padding(
                  padding: const EdgeInsets.only(left: 28, top: 8, bottom: 8),
                  child: Text(sub.name,
                      style: const TextStyle(
                          fontSize: 12, color: Color(0xff595959))),
                ),
                Padding(
                  padding: const EdgeInsets.all(8),
                  child: Text(sub.amount.toStringAsFixed(2),
                      style: const TextStyle(fontSize: 12)),
                ),
                Padding(
                  padding: const EdgeInsets.all(8),
                  child: Text(sub.bizAmount.toStringAsFixed(2),
                      style: const TextStyle(fontSize: 12)),
                ),
                const Padding(
                    padding: EdgeInsets.all(8),
                    child:
                        Text('--', style: TextStyle(color: Color(0xffbfbfbf)))),
                const Padding(
                    padding: EdgeInsets.all(8),
                    child:
                        Text('--', style: TextStyle(color: Color(0xffbfbfbf)))),
              ],
            ),
          );
        }
      }
    }

    return rows;
  }

  // ================= TAB 4: 会员数据 =================
  Widget _buildTab4MemberContent(BusinessOverviewReport rep) {
    final m = rep.member;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _buildSectionHeader('会员运营概况'),
        const SizedBox(height: 12),
        Row(
          children: [
            Expanded(
              child: _buildMemberBox(
                '会员总数',
                '${m.totalMembers} 人',
                '本期新增 +${m.newMembers} 人',
                subColor: const Color(0xff52c41a),
              ),
            ),
            const SizedBox(width: 14),
            Expanded(
              child: _buildMemberBox(
                '本期储值总额 (充值)',
                '¥${m.rechargeTotal.toStringAsFixed(2)}',
                '本金 ¥${m.rechargePrincipal.toStringAsFixed(2)} · 赠送 ¥${m.rechargeGift.toStringAsFixed(2)}',
              ),
            ),
            const SizedBox(width: 14),
            Expanded(
              child: _buildMemberBox(
                '会员消费扣减',
                '¥${m.memberConsumption.toStringAsFixed(2)}',
                '储值消费渗透率 1.7%',
              ),
            ),
            const SizedBox(width: 14),
            Expanded(
              child: _buildMemberBox(
                '会员储值沉淀总余额',
                '¥${m.storedBalancePool.toStringAsFixed(2)}',
                '有余额会员 ${m.activeBalanceMembers} 人',
                valColor: const Color(0xff1890ff),
              ),
            ),
          ],
        ),
      ],
    );
  }

  Widget _buildMemberBox(String label, String value, String sub,
      {Color? valColor, Color? subColor}) {
    return Container(
      padding: const EdgeInsets.all(18),
      decoration: BoxDecoration(
        color: Colors.white,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: const Color(0xffe8e8e8)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label,
              style: const TextStyle(fontSize: 12, color: Color(0xff8c8c8c))),
          const SizedBox(height: 6),
          Text(
            value,
            style: TextStyle(
              fontSize: 22,
              fontWeight: FontWeight.bold,
              color: valColor ?? const Color(0xff262626),
            ),
          ),
          const SizedBox(height: 4),
          Text(
            sub,
            style: TextStyle(
              fontSize: 11,
              color: subColor ?? const Color(0xffbfbfbf),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildSectionHeader(String title) {
    return Row(
      children: [
        Container(
          width: 4,
          height: 14,
          decoration: BoxDecoration(
            color: const Color(0xff1890ff),
            borderRadius: BorderRadius.circular(2),
          ),
        ),
        const SizedBox(width: 8),
        Text(
          title,
          style: const TextStyle(
            fontSize: 15,
            fontWeight: FontWeight.bold,
            color: Color(0xff1f2329),
          ),
        ),
      ],
    );
  }

  Widget _buildErrorView() {
    return Center(
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          const Icon(Icons.error_outline_rounded,
              size: 48, color: Color(0xfff5222d)),
          const SizedBox(height: 12),
          Text('加载报表数据失败: $_error',
              style: const TextStyle(color: Color(0xff595959))),
          const SizedBox(height: 16),
          ElevatedButton(
            onPressed: _loadData,
            style: ElevatedButton.styleFrom(
              backgroundColor: const Color(0xff1890ff),
              foregroundColor: Colors.white,
            ),
            child: const Text('重新加载'),
          ),
        ],
      ),
    );
  }

  // ---------------- 模态框与对话框 ----------------
  Future<void> _pickDateRange() async {
    final picked = await showDateRangePicker(
      context: context,
      firstDate: DateTime(2020),
      lastDate: DateTime.now().add(const Duration(days: 30)),
      initialDateRange: DateTimeRange(start: _startDate, end: _endDate),
      builder: (ctx, child) {
        return Theme(
          data: ThemeData.light().copyWith(
            colorScheme: const ColorScheme.light(
              primary: Color(0xff1890ff),
            ),
          ),
          child: child!,
        );
      },
    );
    if (picked != null) {
      setState(() {
        _startDate = picked.start;
        _endDate = picked.end;
        _datePreset = 'custom';
      });
      _loadData();
    }
  }

  void _showReceiptPrintModal() {
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('当前营业概况暂未提供可打印的小票')),
    );
  }

  void _showReportExplanationDialog() {
    showDialog(
      context: context,
      builder: (ctx) => AlertDialog(
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
        title: const Text('❓ 营业概况与对账口径说明'),
        content: const SizedBox(
          width: 520,
          child: SingleChildScrollView(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  '1. 什么是营业结算时间？',
                  style: TextStyle(
                      fontWeight: FontWeight.bold, color: Color(0xff1890ff)),
                ),
                SizedBox(height: 4),
                Text(
                  '以当前门店的财务结算时间作为营业日切换点，报表时间窗包含开始时刻，不包含结束时刻。',
                  style: TextStyle(fontSize: 13, height: 1.5),
                ),
                SizedBox(height: 12),
                Text(
                  '2. 核心营收等式',
                  style: TextStyle(
                      fontWeight: FontWeight.bold, color: Color(0xff1890ff)),
                ),
                SizedBox(height: 4),
                Text(
                  '销售净额扣除折扣、退款和赠送金。\n单日已封账时读取封账快照，多日显示成功订单实时汇总。',
                  style: TextStyle(
                      fontSize: 13, height: 1.5, fontWeight: FontWeight.bold),
                ),
                SizedBox(height: 12),
                Text(
                  '3. 储值与挂账对账原则',
                  style: TextStyle(
                      fontWeight: FontWeight.bold, color: Color(0xff1890ff)),
                ),
                SizedBox(height: 4),
                Text(
                  '总收款来自单日资金记录。缺少可靠余额拆分时，选择不计入储值将显示暂无统计。',
                  style: TextStyle(fontSize: 13, height: 1.5),
                ),
              ],
            ),
          ),
        ),
        actions: [
          ElevatedButton(
            onPressed: () => Navigator.pop(ctx),
            style: ElevatedButton.styleFrom(
              backgroundColor: const Color(0xff1890ff),
              foregroundColor: Colors.white,
            ),
            child: const Text('我知道了'),
          ),
        ],
      ),
    );
  }

  void _showUnsettledOrdersDialog() {
    showDialog(
      context: context,
      builder: (ctx) => AlertDialog(
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
        title: const Text('未结订单查询'),
        content: const Text('营业概况暂未提供未结订单明细。'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('确定'),
          ),
        ],
      ),
    );
  }
}
