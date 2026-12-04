import 'dart:io';

import 'package:flutter/material.dart';

import '../../../core/admin_api_client.dart';
import '../../admin_v21/admin_v21_theme.dart';
import '../../admin_v21/v21_time_range_bar.dart';
import '../data/daily_close_repository.dart';
import '../domain/daily_close_models.dart';

/// 管理端「日结记录」只读历史封账浏览器（对齐 WI-144 prototype.html & MEASURED_UI_SPEC.md §6）
///
/// 核心原则：
/// 1. 管理端纯只读查阅，绝不暴露任何「执行日结封账 / 运行预检 / 重开日结」操作按钮；
/// 2. 顶部接入全局 `V21TimeRangeBar`（默认近 30 天，支持双月日历），通过 `GET /admin/daily/z-reports`
///    拉取历史不可变封账快照列表，今日未日结绝不阻断查看历史已封账记录；
/// 3. 左右主从分栏（420px 历史快照列表 + 右侧选中快照详情与各渠道核对表 + Excel 导出）。
class DailyCloseRecordPage extends StatefulWidget {
  const DailyCloseRecordPage({
    super.key,
    required this.client,
    this.currentShopId,
    this.initialStatDate,
    this.permissions = const {},
    this.isSuperAdmin = false,
  });

  final AdminApiClient client;
  final int? currentShopId;
  final String? initialStatDate;
  final Set<String> permissions;
  final bool isSuperAdmin;

  @override
  State<DailyCloseRecordPage> createState() => _DailyCloseRecordPageState();
}

/// 兼容历史命名的别名类
class DailyReconciliationPage extends DailyCloseRecordPage {
  const DailyReconciliationPage({
    super.key,
    required super.client,
    super.currentShopId,
    super.initialStatDate,
    super.permissions = const {},
    super.isSuperAdmin = false,
  });
}

class _DailyCloseRecordPageState extends State<DailyCloseRecordPage> {
  static const Color _brandBlue = Color(0xff1890ff);

  late DailyCloseRepository _repository = DailyCloseRepository(widget.client);

  late V21TimeRangeValue _range;
  late String _statDate;
  String _merchantKey = 'ALL';
  bool _userChangedRange = false;

  bool _loading = false;
  bool _loadingDetail = false;
  String? _errorMessage;
  int _loadSeq = 0;

  String? _currentBusinessDay;
  List<DailyZReportSummaryItem> _archivedSnapshots = const [];
  DailyCloseContext? _contextData;

  bool get _canSelectMerchant =>
      widget.isSuperAdmin || widget.permissions.contains('admin:super');

  @override
  void initState() {
    super.initState();
    final initDt = widget.initialStatDate != null
        ? DateTime.tryParse(widget.initialStatDate!)
        : null;
    if (initDt != null) {
      _statDate = _formatDate(initDt);
      _range = V21TimeRangeValue(
        preset: V21TimePreset.days30,
        startDate: initDt.subtract(const Duration(days: 29)),
        endDate: initDt,
      );
    } else {
      _range = V21TimeRangeValue.fromPreset(V21TimePreset.days30);
      _statDate = _range.endIso;
    }
    _loadData();
  }

  @override
  void didUpdateWidget(covariant DailyCloseRecordPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.currentShopId != widget.currentShopId ||
        oldWidget.client != widget.client) {
      _repository = DailyCloseRepository(widget.client);
      _loadData();
    }
  }

  static String _formatDate(DateTime dt) {
    final y = dt.year.toString().padLeft(4, '0');
    final m = dt.month.toString().padLeft(2, '0');
    final d = dt.day.toString().padLeft(2, '0');
    return '$y-$m-$d';
  }

  Future<void> _loadData() async {
    final seq = ++_loadSeq;
    final requestedRange = _range;
    final requestedStatDate = _statDate;
    final userChangedAtStart = _userChangedRange;
    setState(() {
      _loading = true;
      _loadingDetail = false;
      _errorMessage = null;
    });

    List<DailyZReportSummaryItem> archived = const [];
    String? curBizDay;
    bool zReportsSupported = false;

    // 1. 拉取区间内历史 Z-Reports 列表（若 404 则平滑降级至单日 context 查询）
    try {
      var listRes = await _repository.fetchZReports(
        dateFrom: requestedRange.startIso,
        dateTo: requestedRange.endIso,
        limit: 100,
        shopId: widget.currentShopId,
      );
      if (!mounted || seq != _loadSeq) return;
      zReportsSupported = true;
      curBizDay = listRes.currentBusinessDay;
      archived = listRes.items
          .where((item) => item.isArchived)
          .toList(growable: false);

      // 若默认首次进入时近 30 天内尚无封账快照，自动向历史回溯最近 100 天快照（不阻断用户查阅历史归档）
      if (archived.isEmpty &&
          widget.initialStatDate == null &&
          !userChangedAtStart) {
        final wider = await _repository.fetchZReports(
          limit: 100,
          shopId: widget.currentShopId,
        );
        if (!mounted || seq != _loadSeq) return;
        curBizDay = wider.currentBusinessDay ?? curBizDay;
        archived = wider.items
            .where((item) => item.isArchived)
            .toList(growable: false);
      }
    } on ApiException catch (e) {
      if (e.statusCode != 404) {
        // 非 404 异常继续尝试按选中日拉取 context，若 context 也失败再呈现错误页
      }
    } catch (_) {}

    if (!mounted || seq != _loadSeq) return;

    // 若服务端支持历史 Z-Reports 且区间内无已封账快照、未显式指定单日，直接展示只读空态而非请求未日结日期触发 409
    if (zReportsSupported &&
        archived.isEmpty &&
        widget.initialStatDate == null) {
      setState(() {
        _currentBusinessDay = curBizDay;
        _archivedSnapshots = const [];
        _contextData = null;
        _errorMessage = null;
        _loading = false;
      });
      return;
    }

    // 2. 若未显式锁定 initialStatDate 且存在已归档历史快照，优先自动选中最新一条已封账营业日
    String targetDate = requestedStatDate;
    if (archived.isNotEmpty && widget.initialStatDate == null) {
      final hasSelectedInList =
          archived.any((item) => item.businessDay == targetDate);
      if (!hasSelectedInList) {
        targetDate = archived.first.businessDay;
      }
    }

    final effectiveMerchantKey = _canSelectMerchant ? _merchantKey : 'ALL';
    try {
      final detail = await _repository.fetchDailyContext(
        statDate: targetDate,
        merchantKey: effectiveMerchantKey,
        shopId: widget.currentShopId,
      );
      if (!mounted || seq != _loadSeq) return;
      setState(() {
        _currentBusinessDay = curBizDay;
        _archivedSnapshots = archived;
        _statDate = targetDate;
        _contextData = detail;
        _loading = false;
      });
    } on ApiException catch (e) {
      if (!mounted || seq != _loadSeq) return;
      // 管理端只读查看历史日结记录：遇到未按序日结 409 不阻断页面，平滑展示只读提示态
      if (e.statusCode == 409) {
        setState(() {
          _currentBusinessDay = curBizDay;
          _archivedSnapshots = archived;
          _statDate = targetDate;
          _contextData = null;
          _errorMessage = null;
          _loading = false;
        });
        return;
      }
      setState(() {
        _currentBusinessDay = curBizDay;
        _archivedSnapshots = archived;
        _errorMessage = e.toString().replaceFirst('Exception: ', '');
        _loading = false;
      });
    } catch (e) {
      if (!mounted || seq != _loadSeq) return;
      setState(() {
        _currentBusinessDay = curBizDay;
        _archivedSnapshots = archived;
        _errorMessage = e.toString().replaceFirst('Exception: ', '');
        _loading = false;
      });
    }
  }

  Future<void> _selectSnapshotDay(String businessDay) async {
    if (businessDay == _statDate && _contextData != null) return;
    final seq = ++_loadSeq;
    setState(() {
      _statDate = businessDay;
      _loadingDetail = true;
      _errorMessage = null;
    });
    final effectiveMerchantKey = _canSelectMerchant ? _merchantKey : 'ALL';
    try {
      final detail = await _repository.fetchDailyContext(
        statDate: businessDay,
        merchantKey: effectiveMerchantKey,
        shopId: widget.currentShopId,
      );
      if (!mounted || seq != _loadSeq) return;
      setState(() {
        _contextData = detail;
        _loadingDetail = false;
      });
    } on ApiException catch (e) {
      if (!mounted || seq != _loadSeq) return;
      if (e.statusCode == 409) {
        setState(() {
          _contextData = null;
          _errorMessage = null;
          _loadingDetail = false;
        });
        return;
      }
      setState(() {
        _errorMessage = e.toString().replaceFirst('Exception: ', '');
        _loadingDetail = false;
      });
    } catch (e) {
      if (!mounted || seq != _loadSeq) return;
      setState(() {
        _errorMessage = e.toString().replaceFirst('Exception: ', '');
        _loadingDetail = false;
      });
    }
  }

  void _onRangeChanged(V21TimeRangeValue next) {
    setState(() {
      _userChangedRange = true;
      _range = next;
      _statDate = next.endIso;
    });
    _loadData();
  }

  Future<void> _exportReport() async {
    final data = _contextData;
    if (data == null || !data.isSettled) return;
    try {
      final v = data.verification;
      final buf = StringBuffer('\uFEFF')
        ..writeln(
          '营业日,快照编号,理论销售总额(元),商家折扣(元),退款金额(元),订单净销售额(元),有效订单数,客单价(元),'
          '当日资金总收款(元),支付台账净额(元),各渠道实收合计(元),渠道与订单净销差额(元),'
          '会员储值本金消费(元),会员储值赠金抵扣(元),会员充值笔数,会员充值本金(元),会员充值赠金(元),'
          '企业挂账新增(元),企业挂账回款(元),企业挂账未结(元),'
          '钱箱交班次数,期初备用金(元),实点现金(元),钱箱平账差异(元),BOM理论成本(元),BOM理论毛利率,交叉核验结论',
        )
        ..writeln(
          '${data.statDate},${data.snapshotNo ?? ''},'
          '${data.grossSales.toStringAsFixed(2)},'
          '${data.discountAmount.toStringAsFixed(2)},'
          '${data.refundAmount.toStringAsFixed(2)},'
          '${data.netSales.toStringAsFixed(2)},'
          '${data.orderCount},'
          '${data.averageTicket.toStringAsFixed(2)},'
          '${data.effectiveTotalCollections.toStringAsFixed(2)},'
          '${data.paymentLedgerNet.toStringAsFixed(2)},'
          '${data.channelNetSum.toStringAsFixed(2)},'
          '${data.channelVsNetSalesDiff.toStringAsFixed(2)},'
          '${data.walletPrincipalTender.toStringAsFixed(2)},'
          '${data.walletGiftTender.toStringAsFixed(2)},'
          '${data.rechargeCount},'
          '${data.rechargePrincipal.toStringAsFixed(2)},'
          '${data.rechargeGift.toStringAsFixed(2)},'
          '${data.receivableCharged.toStringAsFixed(2)},'
          '${data.receivableCollected.toStringAsFixed(2)},'
          '${data.receivableOutstanding.toStringAsFixed(2)},'
          '${data.drawerSessionCount},'
          '${data.openingFloat.toStringAsFixed(2)},'
          '${data.countedCash.toStringAsFixed(2)},'
          '${data.variance.toStringAsFixed(2)},'
          '${data.bomCost != null ? data.bomCost!.toStringAsFixed(2) : '--'},'
          '${data.grossProfitRate != null ? '${data.grossProfitRate!.toStringAsFixed(1)}%' : '--'},'
          '${data.allChecksPassed ? 'PASS' : 'DISCREPANCY'}',
        )
        ..writeln()
        ..writeln('支付渠道,笔数,应收金额(元),退款金额(元),实收净额(元)');
      for (final ch in data.channels) {
        buf.writeln(
          '${ch.channelName},${ch.count},${ch.receivableAmount.toStringAsFixed(2)},'
          '${ch.refundAmount.toStringAsFixed(2)},${ch.netAmount.toStringAsFixed(2)}',
        );
      }
      buf.writeln(
        '合计,${data.channelCountSum},${data.channelReceivableSum.toStringAsFixed(2)},'
        '${data.channelRefundSum.toStringAsFixed(2)},${data.channelNetSum.toStringAsFixed(2)}',
      );
      if (v != null && v.checks.isNotEmpty) {
        buf
          ..writeln()
          ..writeln('交叉核验项,恒等公式,左值(元),右值(元),差额(元),结论,说明');
        for (final check in v.checks) {
          buf.writeln(
            '${check.title},${check.formula},${check.leftYuan.toStringAsFixed(2)},'
            '${check.rightYuan.toStringAsFixed(2)},${check.diffYuan.toStringAsFixed(2)},'
            '${check.passed ? '通过' : '异常'},${check.detail}',
          );
        }
      }
      final safeDate = data.statDate.replaceAll(RegExp(r'[^0-9A-Za-z_-]'), '_');
      final file = File(
        '${Directory.systemTemp.path}${Platform.pathSeparator}opendine_daily_close_$safeDate.csv',
      );
      await file.writeAsString(buf.toString());
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已导出日结审计对账单：${file.path}')),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('导出日结对账单失败：$e')),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    final data = _contextData;
    final todayLabel = _currentBusinessDay ?? _formatDate(DateTime.now());

    return Scaffold(
      backgroundColor: context.v21Canvas,
      body: SingleChildScrollView(
        padding: const EdgeInsets.fromLTRB(20, 14, 20, 36),
        child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                V21TimeRangeBar(
                  value: _range,
                  presets: const [
                    V21TimePreset.days7,
                    V21TimePreset.days30,
                    V21TimePreset.days90,
                    V21TimePreset.thisMonth,
                  ],
                  onChanged: _onRangeChanged,
                  onRefresh: _loadData,
                  loading: _loading,
                  trailing: Wrap(
                    spacing: 10,
                    runSpacing: 6,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      if (_canSelectMerchant) ...[
                        const Text(
                          '商户维度：',
                          style: TextStyle(
                            fontWeight: FontWeight.w600,
                            fontSize: 12.5,
                          ),
                        ),
                        DropdownButton<String>(
                          value: _merchantKey,
                          isDense: true,
                          underline: const SizedBox(),
                          style: TextStyle(
                            fontWeight: FontWeight.w600,
                            fontSize: 12.5,
                            color: context.v21Ink,
                          ),
                          items: const [
                            DropdownMenuItem(
                              value: 'ALL',
                              child: Text('全部商户 (默认合并视图)'),
                            ),
                            DropdownMenuItem(
                              value: 'MCH_WECHAT_01',
                              child: Text('微信直连主商户'),
                            ),
                            DropdownMenuItem(
                              value: 'MCH_SUB_BRANCH',
                              child: Text('特约子商户分账'),
                            ),
                            DropdownMenuItem(
                              value: 'MCH_ALIPAY_01',
                              child: Text('支付宝商户'),
                            ),
                          ],
                          onChanged: (val) {
                            if (val != null && val != _merchantKey) {
                              setState(() => _merchantKey = val);
                              _loadData();
                            }
                          },
                        ),
                      ],
                      if (data != null) _buildStatusBadge(data),
                      OutlinedButton.icon(
                        onPressed:
                            (data != null && data.isSettled) ? _exportReport : null,
                        icon: const Icon(Icons.download_outlined, size: 15),
                        label: const Text('导出日结单 (Excel)'),
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 12),

                // Non-blocking Operational Guidance Strip
                Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 14,
                    vertical: 9,
                  ),
                  decoration: BoxDecoration(
                    color: context.v21Subtle,
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(color: context.v21Border),
                  ),
                  child: Wrap(
                    spacing: 12,
                    runSpacing: 6,
                    alignment: WrapAlignment.spaceBetween,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          const Icon(
                            Icons.info_outline_rounded,
                            size: 16,
                            color: _brandBlue,
                          ),
                          const SizedBox(width: 8),
                          Flexible(
                            child: Text(
                              '今日营业日（$todayLabel）状态：营业进行中（待门店收银机交班日结）。管理端不执行日结操作，下方直接展示已归档的历史日结记录。',
                              style: TextStyle(
                                fontSize: 12,
                                color: context.v21Ink2,
                              ),
                            ),
                          ),
                        ],
                      ),
                      V21Badge(
                        '共 ${_archivedSnapshots.length} 份不可变封账快照',
                        tone: V21Tone.info,
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 14),

                if (_loading)
                  const Padding(
                    padding: EdgeInsets.symmetric(vertical: 48),
                    child: Center(child: CircularProgressIndicator()),
                  )
                else if (_errorMessage != null)
                  _buildErrorView()
                else
                  _buildMasterDetailBody(context),
              ],
            ),
      ),
    );
  }

  Widget _buildMasterDetailBody(BuildContext context) {
    final data = _contextData;
    // 若历史列表为空且当前选中的单日也未完成日结，直接展示清晰的只读空状态卡片
    if (_archivedSnapshots.isEmpty &&
        data != null &&
        !data.isSettled &&
        !data.isReopened) {
      return _buildEmptyRecordView(data);
    }

    if (_archivedSnapshots.isEmpty && data != null) {
      return _buildRightDetailCard(context, data);
    }

    return LayoutBuilder(
      builder: (context, constraints) {
        final wide = constraints.maxWidth >= 900;
        final leftListCard = _buildLeftSnapshotListCard(context);
        final rightDetail = _loadingDetail
            ? const V21Card(
                child: Padding(
                  padding: EdgeInsets.symmetric(vertical: 48),
                  child: Center(child: CircularProgressIndicator()),
                ),
              )
            : data == null
                ? const V21EmptyBox(title: '请从左侧选择一条历史日结快照')
                : (!data.isSettled && !data.isReopened)
                    ? _buildEmptyRecordView(data)
                    : _buildRightDetailCard(context, data);

        if (!wide) {
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              leftListCard,
              const SizedBox(height: 14),
              rightDetail,
            ],
          );
        }
        return Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            SizedBox(width: 420, child: leftListCard),
            const SizedBox(width: 14),
            Expanded(child: rightDetail),
          ],
        );
      },
    );
  }

  Widget _buildLeftSnapshotListCard(BuildContext context) {
    return V21Card(
      title: '历史日结封账记录列表',
      subtitle: '直连 GET /admin/daily/z-reports',
      child: _archivedSnapshots.isEmpty
          ? const V21EmptyBox(
              title: '所选区间暂无已封账快照',
              subtitle: '可切换近90天或通过双月日历查阅更早归档记录',
            )
          : ConstrainedBox(
              constraints: const BoxConstraints(maxHeight: 620),
              child: ListView.separated(
                shrinkWrap: true,
                itemCount: _archivedSnapshots.length,
                separatorBuilder: (_, _) => const SizedBox(height: 8),
                itemBuilder: (context, idx) {
                  final item = _archivedSnapshots[idx];
                  final active = item.businessDay == _statDate;
                  final isReopened = item.closeState == 'REOPENED';
                  return InkWell(
                    key: ValueKey('daily-snapshot-item-${item.businessDay}'),
                    onTap: () => _selectSnapshotDay(item.businessDay),
                    borderRadius: BorderRadius.circular(8),
                    child: Container(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 13,
                        vertical: 11,
                      ),
                      decoration: BoxDecoration(
                        color: active
                            ? (context.isDarkV21
                                ? context.v21AccentBg
                                : const Color(0xfff0f7ff))
                            : context.v21Surface,
                        borderRadius: BorderRadius.circular(8),
                        border: Border.all(
                          color: active ? _brandBlue : context.v21Border,
                          width: active ? 1.4 : 1.0,
                        ),
                      ),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Row(
                            mainAxisAlignment: MainAxisAlignment.spaceBetween,
                            children: [
                              Text(
                                '营业日 ${item.businessDay}',
                                style: TextStyle(
                                  fontSize: 13.5,
                                  fontWeight: FontWeight.w700,
                                  color: context.v21Ink,
                                ),
                              ),
                              V21Badge(
                                isReopened ? '已重开' : '✓ 已封账',
                                tone: isReopened ? V21Tone.warn : V21Tone.ok,
                              ),
                            ],
                          ),
                          const SizedBox(height: 6),
                          Row(
                            mainAxisAlignment: MainAxisAlignment.spaceBetween,
                            children: [
                              Text(
                                '实收净额：¥${item.netSalesYuan.toStringAsFixed(2)}（${item.orderCount} 笔）',
                                style: TextStyle(
                                  fontSize: 12.5,
                                  fontWeight: FontWeight.w600,
                                  color: context.v21Ink,
                                ),
                              ),
                              Text(
                                isReopened ? '待重结' : '平账归档',
                                style: TextStyle(
                                  fontSize: 11.5,
                                  fontWeight: FontWeight.w600,
                                  color: isReopened
                                      ? context.v21Warn
                                      : context.v21Success,
                                ),
                              ),
                            ],
                          ),
                          const SizedBox(height: 4),
                          Text(
                            '快照号：${item.snapshotNo ?? '--'} · ${item.operatorName ?? '门店收银'}',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                              fontSize: 11,
                              color: context.v21Ink3,
                            ),
                          ),
                        ],
                      ),
                    ),
                  );
                },
              ),
            ),
    );
  }

  Widget _buildRightDetailCard(BuildContext context, DailyCloseContext data) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (data.isReopened) ...[
          _buildReopenedBanner(data),
          const SizedBox(height: 14),
        ],
        if (data.isSettled) ...[
          _buildSnapshotMetadataHeader(context, data),
          const SizedBox(height: 14),
        ],
        if (!data.allChecksPassed) ...[
          _buildDiscrepancyAlertBanner(context, data),
          const SizedBox(height: 14),
        ],
        _buildKpiGrid(context, data),
        const SizedBox(height: 14),
        _buildCompleteMetricsCard(context, data),
        const SizedBox(height: 14),
        _buildCrossVerificationCard(context, data),
        const SizedBox(height: 14),
        _buildChannelReconciliationCard(context, data),
      ],
    );
  }

  Widget _buildStatusBadge(DailyCloseContext data) {
    if (data.isSettled) {
      return Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
        decoration: BoxDecoration(
          color: const Color(0xffecfdf5),
          border: Border.all(color: const Color(0xffa7f3d0)),
          borderRadius: BorderRadius.circular(16),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            const Icon(Icons.check_circle, size: 14, color: Color(0xff059669)),
            const SizedBox(width: 4),
            Text(
              data.settledAt != null
                  ? '已完成日结封账 (${data.settledAt})'
                  : '已完成日结封账',
              style: const TextStyle(
                color: Color(0xff047857),
                fontWeight: FontWeight.bold,
                fontSize: 12,
              ),
            ),
          ],
        ),
      );
    }

    if (data.isReopened) {
      return Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
        decoration: BoxDecoration(
          color: const Color(0xfffff7ed),
          border: Border.all(color: const Color(0xfffed7aa)),
          borderRadius: BorderRadius.circular(16),
        ),
        child: const Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(Icons.lock_open_rounded, size: 14, color: Color(0xffea580c)),
            SizedBox(width: 4),
            Text(
              '已重开 (待重新日结)',
              style: TextStyle(
                color: Color(0xffc2410c),
                fontWeight: FontWeight.bold,
                fontSize: 12,
              ),
            ),
          ],
        ),
      );
    }

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
      decoration: BoxDecoration(
        color: const Color(0xfff8fafc),
        border: Border.all(color: const Color(0xffe2e8f0)),
        borderRadius: BorderRadius.circular(16),
      ),
      child: const Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(Icons.remove_circle_outline, size: 14, color: Color(0xff94a3b8)),
          SizedBox(width: 4),
          Text(
            '未日结 / 无已完成记录',
            style: TextStyle(
              color: Color(0xff64748b),
              fontWeight: FontWeight.bold,
              fontSize: 12,
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildErrorView() {
    return V21Card(
      child: Padding(
        padding: const EdgeInsets.all(28),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            const Icon(Icons.error_outline, color: Color(0xffef4444), size: 44),
            const SizedBox(height: 14),
            Text(
              '日结记录加载失败',
              style: Theme.of(context)
                  .textTheme
                  .titleLarge
                  ?.copyWith(fontWeight: FontWeight.bold),
            ),
            const SizedBox(height: 8),
            Text(
              _errorMessage!,
              style: const TextStyle(color: Color(0xff64748b)),
            ),
            const SizedBox(height: 18),
            ElevatedButton.icon(
              onPressed: _loadData,
              icon: const Icon(Icons.refresh),
              label: const Text('重试'),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildEmptyRecordView(DailyCloseContext data) {
    return V21Card(
      padding: const EdgeInsets.symmetric(horizontal: 36, vertical: 32),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(
            width: 64,
            height: 64,
            decoration: const BoxDecoration(
              color: Color(0xfff1f5f9),
              shape: BoxShape.circle,
            ),
            child: const Icon(
              Icons.inbox_outlined,
              size: 32,
              color: Color(0xff94a3b8),
            ),
          ),
          const SizedBox(height: 16),
          Text(
            '无记录',
            key: const Key('daily-record-empty-title'),
            style: Theme.of(context).textTheme.titleLarge?.copyWith(
                  fontWeight: FontWeight.bold,
                  color: context.v21Ink,
                ),
          ),
          const SizedBox(height: 8),
          Text(
            '门店在营业日（$_statDate）暂无已完成的日结封账记录。',
            style: TextStyle(fontSize: 13.5, color: context.v21Ink2),
            textAlign: TextAlign.center,
          ),
          const SizedBox(height: 6),
          Text(
            '说明：管理端仅提供日结记录只读查看，不执行日结关账或重开。\n当收银端完成该营业日的日结封账后，权威财务快照及渠道对账数据将自动呈现。',
            style: TextStyle(
              fontSize: 12,
              color: context.v21Ink3,
              height: 1.5,
            ),
            textAlign: TextAlign.center,
          ),
          const SizedBox(height: 20),
          OutlinedButton.icon(
            onPressed: _loadData,
            icon: const Icon(Icons.refresh, size: 16),
            label: const Text('刷新状态'),
          ),
        ],
      ),
    );
  }

  Widget _buildReopenedBanner(DailyCloseContext data) {
    return Container(
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: const Color(0xfffff7ed),
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: const Color(0xfffed7aa)),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Icon(
            Icons.warning_amber_rounded,
            color: Color(0xffea580c),
            size: 22,
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  '该营业日日结记录处于重开状态',
                  style: TextStyle(
                    fontSize: 13.5,
                    fontWeight: FontWeight.bold,
                    color: Color(0xff9a3412),
                  ),
                ),
                const SizedBox(height: 4),
                Text(
                  '该营业日日结快照已于 ${data.reopenedAt ?? '--'} 由操作员「${data.reopenedByName ?? '店长/管理员'}」执行重开（原因：${data.reopenReason ?? '未注明'}）。\n'
                  '待收银端 POS 重新核对并完成重新日结后，将生成新版本不可变快照。管理端不执行日结或重开操作。',
                  style: const TextStyle(
                    fontSize: 12,
                    color: Color(0xffc2410c),
                    height: 1.5,
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildSnapshotMetadataHeader(
    BuildContext context,
    DailyCloseContext data,
  ) {
    return V21Card(
      title: '日结封账快照详情 · ${data.statDate.isNotEmpty ? data.statDate : _statDate}',
      trailing: OutlinedButton.icon(
        onPressed: _exportReport,
        icon: const Icon(Icons.download_outlined, size: 15),
        label: const Text('导出对账单 (Excel)'),
      ),
      child: Wrap(
        spacing: 24,
        runSpacing: 8,
        crossAxisAlignment: WrapCrossAlignment.center,
        children: [
          Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                '权威快照编号：',
                style: TextStyle(fontSize: 12, color: context.v21Ink3),
              ),
              Text(
                data.snapshotNo ?? '--',
                style: const TextStyle(
                  fontSize: 13,
                  fontWeight: FontWeight.bold,
                  fontFamily: 'monospace',
                ),
              ),
            ],
          ),
          Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                '封账完成时间：',
                style: TextStyle(fontSize: 12, color: context.v21Ink3),
              ),
              Text(
                data.settledAt ?? '--',
                style: const TextStyle(
                  fontSize: 13,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ],
          ),
          if (data.operatorName != null)
            Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  '封账操作员：',
                  style: TextStyle(fontSize: 12, color: context.v21Ink3),
                ),
                Text(
                  data.operatorName!,
                  style: const TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ],
            ),
        ],
      ),
    );
  }

  Widget _buildDiscrepancyAlertBanner(
    BuildContext context,
    DailyCloseContext data,
  ) {
    final v = data.verification;
    final diff = data.channelVsNetSalesDiff;
    final diffSign = diff > 0 ? '+' : '-';
    final headline = diff.abs() > 0.009
        ? '日结财务交叉核验异常：各渠道实收合计 ¥${data.channelNetSum.toStringAsFixed(2)} 与订单净销售额 ¥${data.netSales.toStringAsFixed(2)} 存在差额 $diffSign¥${diff.abs().toStringAsFixed(2)}'
        : '日结财务交叉核验异常：检测到 ${v?.failedCount ?? 1} 项指标未平账，请核查下方交叉核验明细';
    return Container(
      key: const Key('daily-close-discrepancy-banner'),
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: const Color(0xfffef2f2),
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: const Color(0xfffecaca)),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Icon(
            Icons.error_outline_rounded,
            color: Color(0xffdc2626),
            size: 22,
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  headline,
                  style: const TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.bold,
                    color: Color(0xff991b1b),
                  ),
                ),
                const SizedBox(height: 4),
                const Text(
                  '常见成因：营业窗口内存在未关联有效已结订单的支付流水（如测试单/撤销单/跨日流水），或物理钱箱长短款。新版本预检已阻断此类孤立流水封账，历史异常快照可通过收银端重开日结重新核对。',
                  style: TextStyle(
                    fontSize: 12,
                    color: Color(0xffb91c1c),
                    height: 1.45,
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildKpiGrid(BuildContext context, DailyCloseContext data) {
    final isCashClean = !data.hasVariance;
    final isAllClean = data.allChecksPassed;
    return LayoutBuilder(
      builder: (context, constraints) {
        final cols = constraints.maxWidth >= 680 ? 4 : 2;
        final w = (constraints.maxWidth - (cols - 1) * 12) / cols;
        return Wrap(
          spacing: 12,
          runSpacing: 12,
          children: [
            SizedBox(
              width: w,
              child: V21KpiTile(
                label: '订单净销售额 (已扣退款/折扣)',
                value: '¥${data.netSales.toStringAsFixed(2)}',
                sub:
                    '退款：-¥${data.refundAmount.toStringAsFixed(2)} · 折扣：-¥${data.discountAmount.toStringAsFixed(2)}',
                valueColor: const Color(0xff0f766e),
              ),
            ),
            SizedBox(
              width: w,
              child: V21KpiTile(
                label: '当日理论销售总额',
                value: '¥${data.grossSales.toStringAsFixed(2)}',
                sub:
                    '已结订单：${data.orderCount} 单 · 客单价：¥${data.averageTicket.toStringAsFixed(1)}',
              ),
            ),
            SizedBox(
              width: w,
              child: V21KpiTile(
                label: '收银平账差异 (Variance)',
                value: isCashClean
                    ? '¥0.00'
                    : (data.variance > 0
                        ? '+¥${data.variance.toStringAsFixed(2)}'
                        : '-¥${data.variance.abs().toStringAsFixed(2)}'),
                sub: !isCashClean
                    ? (data.variance > 0
                        ? '长款 (实际现金溢出)'
                        : '短款 (实际现金短缺)')
                    : (isAllClean
                        ? '钱箱现金与线上对账一致 (平账)'
                        : '钱箱平账，但交叉核验存在差额'),
                valueColor: isCashClean && isAllClean
                    ? const Color(0xff10b981)
                    : const Color(0xffef4444),
              ),
            ),
            SizedBox(
              width: w,
              child: V21KpiTile(
                label: 'BOM 理论毛利率',
                value: data.grossProfitRate != null
                    ? '${data.grossProfitRate!.toStringAsFixed(1)}%'
                    : '--',
                sub: data.bomCost != null
                    ? 'BOM 成本：¥${data.bomCost!.toStringAsFixed(2)}'
                    : '暂无 BOM 成本统计（有效订单 ${data.orderCount} 笔）',
              ),
            ),
          ],
        );
      },
    );
  }

  Widget _buildCompleteMetricsCard(
    BuildContext context,
    DailyCloseContext data,
  ) {
    final diff = data.channelVsNetSalesDiff;
    final diffText = diff.abs() <= 0.009
        ? '¥0.00 (一致)'
        : '${diff > 0 ? '+' : '-'}¥${diff.abs().toStringAsFixed(2)}';
    return V21Card(
      title: '完整日结财务指标总览',
      subtitle: '涵盖销售结构、资金总收款、会员储值与充值、企业挂账往来及物理钱箱盘点',
      child: LayoutBuilder(
        builder: (context, constraints) {
          final cols = constraints.maxWidth >= 780 ? 2 : 1;
          final w = (constraints.maxWidth - (cols - 1) * 12) / cols;
          return Wrap(
            spacing: 12,
            runSpacing: 12,
            children: [
              SizedBox(
                width: w,
                child: _buildMetricGroupBox(
                  context,
                  title: '销售与收款结构',
                  rows: [
                    ('理论销售总额 (Gross)', '¥${data.grossSales.toStringAsFixed(2)}', null),
                    ('商家优惠折扣', '-¥${data.discountAmount.toStringAsFixed(2)}', null),
                    ('订单退款总额', '-¥${data.refundAmount.toStringAsFixed(2)}', data.refundAmount > 0 ? const Color(0xffdc2626) : null),
                    ('订单净销售额 (Net)', '¥${data.netSales.toStringAsFixed(2)}', const Color(0xff0f766e)),
                    ('当日资金总收款', '¥${data.effectiveTotalCollections.toStringAsFixed(2)}', const Color(0xff2563eb)),
                    (
                      '各渠道实收合计 vs 订单净销',
                      '¥${data.channelNetSum.toStringAsFixed(2)} ($diffText)',
                      diff.abs() <= 0.009 ? const Color(0xff10b981) : const Color(0xffdc2626),
                    ),
                  ],
                ),
              ),
              SizedBox(
                width: w,
                child: _buildMetricGroupBox(
                  context,
                  title: '会员储值与充值指标',
                  rows: [
                    ('储值本金消费 (计入台账)', '¥${data.walletPrincipalTender.toStringAsFixed(2)}', null),
                    ('储值赠金抵扣 (不计现金流)', '¥${data.walletGiftTender.toStringAsFixed(2)}', null),
                    ('当日会员充值笔数', '${data.rechargeCount} 笔', null),
                    ('会员充值实收本金', '¥${data.rechargePrincipal.toStringAsFixed(2)}', null),
                    ('会员充值赠送金额', '¥${data.rechargeGift.toStringAsFixed(2)}', null),
                    ('支付台账净额 (Ledger)', '¥${data.paymentLedgerNet.toStringAsFixed(2)}', null),
                  ],
                ),
              ),
              SizedBox(
                width: w,
                child: _buildMetricGroupBox(
                  context,
                  title: '企业挂账往来 (应收账款)',
                  rows: [
                    ('当日新增挂账 (计入销售)', '¥${data.receivableCharged.toStringAsFixed(2)}', null),
                    ('当日挂账回款 (计入总收款)', '¥${data.receivableCollected.toStringAsFixed(2)}', null),
                    ('期末未结挂账余额', '¥${data.receivableOutstanding.toStringAsFixed(2)}', null),
                  ],
                ),
              ),
              SizedBox(
                width: w,
                child: _buildMetricGroupBox(
                  context,
                  title: '物理钱箱盘点与交班',
                  rows: [
                    ('钱箱交班班次', '${data.drawerSessionCount} 次', null),
                    ('期初备用金 (Float)', '¥${data.openingFloat.toStringAsFixed(2)}', null),
                    ('交班实点现金 (Counted)', '¥${data.countedCash.toStringAsFixed(2)}', null),
                    (
                      '钱箱长短款差异',
                      data.hasVariance
                          ? '${data.variance > 0 ? '+' : '-'}¥${data.variance.abs().toStringAsFixed(2)}'
                          : '¥0.00 (平账)',
                      data.hasVariance ? const Color(0xffdc2626) : const Color(0xff10b981),
                    ),
                  ],
                ),
              ),
            ],
          );
        },
      ),
    );
  }

  Widget _buildMetricGroupBox(
    BuildContext context, {
    required String title,
    required List<(String, String, Color?)> rows,
  }) {
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: context.v21Subtle,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: context.v21Border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            title,
            style: TextStyle(
              fontSize: 12.5,
              fontWeight: FontWeight.w700,
              color: context.v21Ink,
            ),
          ),
          const SizedBox(height: 8),
          for (final row in rows)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 3),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Flexible(
                    child: Text(
                      row.$1,
                      style: TextStyle(fontSize: 12, color: context.v21Ink2),
                    ),
                  ),
                  const SizedBox(width: 8),
                  Text(
                    row.$2,
                    style: TextStyle(
                      fontSize: 12.5,
                      fontWeight: FontWeight.w600,
                      color: row.$3 ?? context.v21Ink,
                    ),
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }

  Widget _buildCrossVerificationCard(
    BuildContext context,
    DailyCloseContext data,
  ) {
    final v = data.verification;
    if (v == null || v.checks.isEmpty) {
      return const SizedBox.shrink();
    }
    return V21Card(
      title: '财务交叉验证矩阵',
      subtitle: '自动核验销售恒等式、订单与台账互验、孤立流水检测、渠道合计与总收款/钱箱平账',
      trailing: V21Badge(
        v.allPassed
            ? '✓ 全部通过 (${v.passedCount}/${v.checks.length} 平账)'
            : '✗ 存在异常 (${v.failedCount} 项未平)',
        tone: v.allPassed ? V21Tone.ok : V21Tone.danger,
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            child: DataTable(
              headingRowHeight: 38,
              dataRowMinHeight: 44,
              dataRowMaxHeight: 54,
              columns: const [
                DataColumn(label: Text('核验项')),
                DataColumn(label: Text('恒等公式')),
                DataColumn(label: Text('左值 (元)')),
                DataColumn(label: Text('右值 (元)')),
                DataColumn(label: Text('差额 (元)')),
                DataColumn(label: Text('结论')),
              ],
              rows: v.checks.map((c) {
                final diffColor = c.passed
                    ? const Color(0xff10b981)
                    : const Color(0xffdc2626);
                final diffStr = c.diffYuan.abs() <= 0.009
                    ? '0.00'
                    : '${c.diffYuan > 0 ? '+' : '-'}${c.diffYuan.abs().toStringAsFixed(2)}';
                return DataRow(
                  cells: [
                    DataCell(
                      Text(
                        c.title,
                        style: const TextStyle(fontWeight: FontWeight.w600),
                      ),
                    ),
                    DataCell(
                      ConstrainedBox(
                        constraints: const BoxConstraints(maxWidth: 280),
                        child: Text(
                          c.formula,
                          style: TextStyle(fontSize: 12, color: context.v21Ink2),
                        ),
                      ),
                    ),
                    DataCell(Text(c.leftYuan.toStringAsFixed(2))),
                    DataCell(Text(c.rightYuan.toStringAsFixed(2))),
                    DataCell(
                      Text(
                        diffStr,
                        style: TextStyle(
                          fontWeight: FontWeight.bold,
                          color: diffColor,
                        ),
                      ),
                    ),
                    DataCell(
                      V21Badge(
                        c.passed ? '✓ 平账' : '✗ 异常',
                        tone: c.passed ? V21Tone.ok : V21Tone.danger,
                      ),
                    ),
                  ],
                );
              }).toList(growable: false),
            ),
          ),
          if (v.unlinkedFacts.isNotEmpty) ...[
            const SizedBox(height: 12),
            Container(
              padding: const EdgeInsets.all(12),
              decoration: BoxDecoration(
                color: const Color(0xfffef2f2),
                borderRadius: BorderRadius.circular(8),
                border: Border.all(color: const Color(0xfffecaca)),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    '发现 ${v.unlinkedFacts.length} 笔未关联有效订单的孤立支付流水（合计 ¥${v.unlinkedPaymentNetYuan.toStringAsFixed(2)}）',
                    style: const TextStyle(
                      fontSize: 12.5,
                      fontWeight: FontWeight.bold,
                      color: Color(0xff991b1b),
                    ),
                  ),
                  const SizedBox(height: 6),
                  for (final f in v.unlinkedFacts)
                    Padding(
                      padding: const EdgeInsets.symmetric(vertical: 2),
                      child: Text(
                        '· 流水号 ${f.ledgerNo} | 关联单号 ${f.orderNo} | 金额 ¥${f.amountYuan.toStringAsFixed(2)} | 原因：${f.reason}',
                        style: const TextStyle(
                          fontSize: 12,
                          color: Color(0xffb91c1c),
                        ),
                      ),
                    ),
                ],
              ),
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildChannelReconciliationCard(
    BuildContext context,
    DailyCloseContext data,
  ) {
    return V21Card(
      title: '各收款渠道结算与对账明细',
      subtitle: '按微信、支付宝、会员余额、现金及企业挂账分别核对权威入账与实收，底部自动汇总并与订单净销售额互验',
      child: SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        child: DataTable(
          headingRowHeight: 40,
          dataRowMinHeight: 46,
          dataRowMaxHeight: 48,
          columns: const [
            DataColumn(label: Text('支付渠道')),
            DataColumn(label: Text('笔数')),
            DataColumn(label: Text('应收金额 (元)')),
            DataColumn(label: Text('退款金额 (元)')),
            DataColumn(label: Text('实收净额 (元)')),
            DataColumn(label: Text('平账差异')),
          ],
          rows: _buildChannelRows(data),
        ),
      ),
    );
  }

  List<DataRow> _buildChannelRows(DailyCloseContext data) {
    if (data.channels.isEmpty) {
      return [
        DataRow(
          cells: [
            const DataCell(Text('综合对账')),
            DataCell(Text('${data.orderCount}')),
            DataCell(Text('¥${data.grossSales.toStringAsFixed(2)}')),
            DataCell(
              Text(
                '-¥${data.refundAmount.toStringAsFixed(2)}',
                style: const TextStyle(color: Color(0xffdc2626)),
              ),
            ),
            DataCell(Text('¥${data.netSales.toStringAsFixed(2)}')),
            const DataCell(
              Text(
                '平账',
                style: TextStyle(
                  color: Color(0xff10b981),
                  fontWeight: FontWeight.bold,
                ),
              ),
            ),
          ],
        ),
      ];
    }

    final rows = data.channels.map((ch) {
      final isClean = ch.variance.abs() < 0.001;
      return DataRow(
        cells: [
          DataCell(
            Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                _getChannelIcon(ch.channel),
                const SizedBox(width: 8),
                Text(
                  ch.channelName,
                  style: const TextStyle(fontWeight: FontWeight.w600),
                ),
              ],
            ),
          ),
          DataCell(Text(ch.count > 0 ? '${ch.count} 笔' : '--')),
          DataCell(Text(ch.receivableAmount.toStringAsFixed(2))),
          DataCell(
            Text(
              ch.refundAmount > 0
                  ? '-${ch.refundAmount.toStringAsFixed(2)}'
                  : '0.00',
              style: TextStyle(
                color: ch.refundAmount > 0 ? const Color(0xffdc2626) : null,
              ),
            ),
          ),
          DataCell(
            Text(
              ch.netAmount.toStringAsFixed(2),
              style: const TextStyle(fontWeight: FontWeight.bold),
            ),
          ),
          DataCell(
            isClean
                ? const Text(
                    '平账',
                    style: TextStyle(
                      color: Color(0xff10b981),
                      fontWeight: FontWeight.bold,
                    ),
                  )
                : Text(
                    ch.variance > 0
                        ? '长款 +¥${ch.variance.toStringAsFixed(2)}'
                        : '短款 -¥${ch.variance.abs().toStringAsFixed(2)}',
                    style: const TextStyle(
                      color: Color(0xffef4444),
                      fontWeight: FontWeight.bold,
                    ),
                  ),
          ),
        ],
      );
    }).toList();

    final diff = data.channelVsNetSalesDiff;
    final totalClean = diff.abs() <= 0.009;
    rows.add(
      DataRow(
        color: WidgetStateProperty.all(const Color(0x0f64748b)),
        cells: [
          const DataCell(
            Text(
              '合计',
              style: TextStyle(fontWeight: FontWeight.w800),
            ),
          ),
          DataCell(
            Text(
              '${data.channelCountSum} 笔',
              style: const TextStyle(fontWeight: FontWeight.w700),
            ),
          ),
          DataCell(
            Text(
              data.channelReceivableSum.toStringAsFixed(2),
              style: const TextStyle(fontWeight: FontWeight.w700),
            ),
          ),
          DataCell(
            Text(
              data.channelRefundSum > 0
                  ? '-${data.channelRefundSum.toStringAsFixed(2)}'
                  : '0.00',
              style: TextStyle(
                fontWeight: FontWeight.w700,
                color: data.channelRefundSum > 0 ? const Color(0xffdc2626) : null,
              ),
            ),
          ),
          DataCell(
            Text(
              data.channelNetSum.toStringAsFixed(2),
              style: const TextStyle(fontWeight: FontWeight.w800),
            ),
          ),
          DataCell(
            totalClean
                ? const Text(
                    '与订单净销一致',
                    style: TextStyle(
                      color: Color(0xff10b981),
                      fontWeight: FontWeight.bold,
                    ),
                  )
                : Text(
                    '较订单净销 ${diff > 0 ? '+' : '-'}¥${diff.abs().toStringAsFixed(2)}',
                    style: const TextStyle(
                      color: Color(0xffef4444),
                      fontWeight: FontWeight.bold,
                    ),
                  ),
          ),
        ],
      ),
    );
    return rows;
  }

  Widget _getChannelIcon(String channel) {
    final lower = channel.toLowerCase();
    if (lower.contains('wechat') ||
        lower.contains('wx') ||
        lower.contains('微信')) {
      return const Icon(Icons.wechat, color: Color(0xff07c160), size: 18);
    }
    if (lower.contains('alipay') ||
        lower.contains('ali') ||
        lower.contains('支付宝')) {
      return const Icon(Icons.payment, color: Color(0xff1677ff), size: 18);
    }
    if (lower.contains('balance') ||
        lower.contains('member') ||
        lower.contains('余额')) {
      return const Icon(
        Icons.card_membership,
        color: Color(0xff8b5cf6),
        size: 18,
      );
    }
    if (lower.contains('cash') || lower.contains('现金')) {
      return const Icon(Icons.attach_money, color: Color(0xffeab308), size: 18);
    }
    return const Icon(Icons.receipt_long, color: Color(0xff64748b), size: 18);
  }
}
