import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'admin_v21_theme.dart';
import 'ai_file_exporter.dart';

class AiChatMessage {
  const AiChatMessage({
    required this.id,
    required this.fromUser,
    required this.meta,
    required this.text,
    required this.timestamp,
    this.actionId,
    this.readResult,
    this.reactSteps = const [],
    this.reactMaxSteps,
    this.thinkingSteps = const [],
    this.attachments = const [],
  });

  final String id;
  final bool fromUser;
  final String meta;
  final String text;
  final DateTime timestamp;
  final String? actionId;
  final Map<String, dynamic>? readResult;
  final List<Map<String, dynamic>> reactSteps;
  final int? reactMaxSteps;
  final List<Map<String, dynamic>> thinkingSteps;
  final List<AiFileAttachment> attachments;

  AiChatMessage copyWith({
    List<AiFileAttachment>? attachments,
    List<Map<String, dynamic>>? thinkingSteps,
  }) {
    return AiChatMessage(
      id: id,
      fromUser: fromUser,
      meta: meta,
      text: text,
      timestamp: timestamp,
      actionId: actionId,
      readResult: readResult,
      reactSteps: reactSteps,
      reactMaxSteps: reactMaxSteps,
      thinkingSteps: thinkingSteps ?? this.thinkingSteps,
      attachments: attachments ?? this.attachments,
    );
  }

  /// 提取当前消息对应的首选结构化表格数据（优先服务端权威 `readResult`，其次 Markdown 表格）。
  AiTableData? resolvePrimaryTable() {
    if (actionId != null && readResult != null) {
      final t = AiFileExporter.extractTableFromReadResult(actionId!, readResult);
      if (t != null && !t.isEmpty) return t;
    }
    final cleanText = AiRichMessageView.sanitizeDisplayText(text);
    final mdTables = AiFileExporter.extractMarkdownTables(cleanText);
    return mdTables.isNotEmpty ? mdTables.first : null;
  }
}

class AiRichMessageView extends StatefulWidget {
  const AiRichMessageView({
    super.key,
    required this.message,
    required this.onExportXlsx,
    required this.onExportCsv,
    required this.onExportJson,
    required this.onOpenAttachment,
    required this.onRevealAttachment,
  });

  final AiChatMessage message;
  final Future<void> Function(AiChatMessage msg, AiTableData table) onExportXlsx;
  final Future<void> Function(AiChatMessage msg, AiTableData table) onExportCsv;
  final Future<void> Function(AiChatMessage msg) onExportJson;
  final Future<void> Function(AiFileAttachment att) onOpenAttachment;
  final Future<void> Function(AiFileAttachment att) onRevealAttachment;

  /// 客户端兜底文本净化器：彻底杜绝原始 JSON 壳、转义 `\n`、代码块围栏与英文工具名展示给用户。
  static String sanitizeDisplayText(String raw) {
    var t = raw.trim();
    if (t.isEmpty) return '';

    // 1. 剥离最外层代码块围栏
    if (t.startsWith('```')) {
      final nl = t.indexOf('\n');
      if (nl > 0) {
        t = t.substring(nl + 1).trim();
      }
      if (t.endsWith('```')) {
        t = t.substring(0, t.length - 3).trim();
      }
    }

    // 2. 递归解包意外泄露的 {"status":"ANSWER","reply":"..."} 等 JSON 壳（含截断场景）
    for (var depth = 0; depth < 3; depth++) {
      final trimmed = t.trim();
      if (!trimmed.startsWith('{')) break;
      String? unwrapped;
      try {
        final decoded = jsonDecode(trimmed);
        if (decoded is Map) {
          for (final key in const ['reply', 'content', 'answer', 'message']) {
            final v = decoded[key];
            if (v is String && v.trim().isNotEmpty) {
              unwrapped = v;
              break;
            }
          }
        }
      } catch (_) {
        final replyIdx = trimmed.indexOf('"reply"');
        if (replyIdx >= 0) {
          final colon = trimmed.indexOf(':', replyIdx + 7);
          final qStart = colon >= 0 ? trimmed.indexOf('"', colon + 1) : -1;
          if (qStart >= 0 && qStart + 1 < trimmed.length) {
            unwrapped = trimmed
                .substring(qStart + 1)
                .replaceFirst(RegExp(r'["}\s]+$'), '')
                .replaceAll(r'\n', '\n')
                .replaceAll(r'\r', '')
                .replaceAll(r'\t', '  ')
                .replaceAll(r'\"', '"');
          }
        }
      }
      if (unwrapped == null || unwrapped.trim().isEmpty) break;
      t = unwrapped.trim();
    }

    // 3. 若仍残留字面 \n 且缺少真实换行，自动还原为真实换行
    if (!t.contains('\n') && t.contains(r'\n')) {
      t = t
          .replaceAll(r'\n', '\n')
          .replaceAll(r'\t', '  ')
          .replaceAll(r'\"', '"');
    }

    // 4. 移除正文中所有 ```lang ... ``` 代码块（JSON 块直接剔除，普通块保留正文去围栏）
    t = t.replaceAllMapped(
      RegExp(r'```([a-zA-Z0-9_-]*)\s*\n?([\s\S]*?)```'),
      (m) {
        final lang = (m.group(1) ?? '').trim().toLowerCase();
        final body = (m.group(2) ?? '').trim();
        final looksJson = lang == 'json' ||
            (body.startsWith('{') && body.endsWith('}')) ||
            (body.startsWith('[') && body.endsWith(']'));
        return looksJson ? '' : '\n$body\n';
      },
    );
    t = t.replaceAll(RegExp(r'^```[a-zA-Z0-9_-]*\s*$', multiLine: true), '');

    // 5. 移除行内反引号并替换常见英文接口/字段标识
    const replacements = <String, String>{
      'skill.load.read': '经营技能指南',
      'inventory-demand-planning': '库存与需求预测指南',
      'dish.aiProfile.read': '菜品配餐画像查询',
      'dish.aiProfile.batchSet': '菜品配餐画像批量配置',
      'dish.catalog.search': '门店菜品目录查询',
      'store.profile.read': '门店基础配置查询',
      'prep.forecast.read': '智能备货预测',
      'inventory.stock.read': '原料库存查询',
      'weather.forecast.read': '实时天气预报',
      'report.overview.read': '营业概览查询',
      'report.topDishes.read': '热销菜排行查询',
      'daily.close.read': '日结对账查询',
      'order.recent.read': '近期订单查询',
      'member.summary.read': '会员概况查询',
      'table.live.read': '实时桌台客流查询',
      'map.poi.search': '周边商圈检索',
      'materialId': '原料编号',
      'warehouseId': '仓库编号',
      'supplierId': '供应商编号',
      'dishId': '菜品编号',
      'configuredCount': '已配置数量',
      'unconfiguredCount': '待配置数量',
      'incompleteProfileCount': '信息不完整数量',
      'spiceOptions': '辣度选项',
      'verifiedAllergens': '过敏原',
      'proteinG': '蛋白质(克)',
      'fatG': '脂肪(克)',
      'edibleWeightG': '可食净重(克)',
    };
    t = t.replaceAll('`', '');
    replacements.forEach((k, v) {
      if (t.contains(k)) {
        t = t.replaceAll(k, v);
      }
    });

    return t.replaceAll(RegExp(r'\n{3,}'), '\n\n').trim();
  }

  @override
  State<AiRichMessageView> createState() => _AiRichMessageViewState();
}

class _AiRichMessageViewState extends State<AiRichMessageView> {
  bool _thinkingExpanded = false;

  String _fmtTime(DateTime dt) =>
      '${dt.hour.toString().padLeft(2, '0')}:${dt.minute.toString().padLeft(2, '0')}';

  @override
  Widget build(BuildContext context) {
    final m = widget.message;
    if (m.fromUser) {
      return _buildUserBubble(context, m);
    }
    return _buildAssistantCard(context, m);
  }

  Widget _buildUserBubble(BuildContext context, AiChatMessage m) {
    return Align(
      alignment: Alignment.centerRight,
      child: Container(
        constraints: const BoxConstraints(maxWidth: 320),
        margin: const EdgeInsets.only(bottom: 10),
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
        decoration: BoxDecoration(
          color: context.v21Primary,
          borderRadius: const BorderRadius.only(
            topLeft: Radius.circular(12),
            topRight: Radius.circular(4),
            bottomLeft: Radius.circular(12),
            bottomRight: Radius.circular(12),
          ),
          boxShadow: [
            BoxShadow(
              color: Colors.black.withValues(alpha: 0.05),
              blurRadius: 6,
              offset: const Offset(0, 2),
            ),
          ],
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.end,
          children: [
            SelectableText(
              m.text,
              style: TextStyle(
                fontSize: 14,
                height: 1.55,
                color: context.v21PrimaryInk,
              ),
            ),
            const SizedBox(height: 4),
            Text(
              _fmtTime(m.timestamp),
              style: TextStyle(
                fontSize: 11,
                color: context.v21PrimaryInk.withValues(alpha: 0.68),
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildAssistantCard(BuildContext context, AiChatMessage m) {
    final cleanFullText = AiRichMessageView.sanitizeDisplayText(m.text);
    final isRichMultiStepReport = m.reactSteps.length > 1 &&
        (cleanFullText.contains('##') ||
            cleanFullText.contains('|') ||
            cleanFullText.length > 180);

    final table = m.resolvePrimaryTable();
    final hasStructuredOverview = !isRichMultiStepReport &&
        m.actionId == 'report.overview.read' &&
        m.readResult != null &&
        m.readResult!.isNotEmpty;
    final hasStructuredDaily = !isRichMultiStepReport &&
        m.actionId == 'daily.close.read' &&
        m.readResult != null &&
        m.readResult!.isNotEmpty;
    final hasStructuredListTable = !isRichMultiStepReport &&
        !hasStructuredOverview &&
        !hasStructuredDaily &&
        m.actionId != null &&
        m.readResult != null &&
        table != null;

    // 拆分「权威汇总」与「【AI 经营分析】」；若 ReAct 多步总结或自然语言分析文本与模板汇总不同，保留展示绝不丢弃
    String mainText = cleanFullText;
    String? insightText;
    const analysisMarker = '【AI 经营分析】';
    final markerIdx = mainText.indexOf(analysisMarker);
    if (markerIdx >= 0) {
      insightText = mainText.substring(markerIdx + analysisMarker.length).trim();
      mainText = mainText.substring(0, markerIdx).trim();
    } else if ((hasStructuredOverview ||
            hasStructuredDaily ||
            hasStructuredListTable) &&
        mainText.isNotEmpty) {
      final lastStepSummary = m.reactSteps.isNotEmpty
          ? '${m.reactSteps.last['summary'] ?? ''}'.trim()
          : '';
      final isRawTemplateSummary = (lastStepSummary.isNotEmpty &&
              mainText == lastStepSummary) ||
          mainText.startsWith('【营业概览 ') ||
          mainText.startsWith('【日结核查 ') ||
          mainText.startsWith('【热销菜品') ||
          mainText.startsWith('【低销量菜品') ||
          mainText.startsWith('【菜品排行 ') ||
          mainText.startsWith('【近期订单 ') ||
          mainText.startsWith('【退款订单 ') ||
          mainText.startsWith('【大额订单') ||
          mainText.startsWith('【原料库存】') ||
          mainText.startsWith('检索到 ');
      if (!isRawTemplateSummary) {
        insightText = mainText;
      }
    }

    return Container(
      width: double.infinity,
      margin: const EdgeInsets.only(bottom: 12),
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: context.v21Border),
        boxShadow: [
          BoxShadow(
            color: Colors.black.withValues(alpha: 0.03),
            blurRadius: 8,
            offset: const Offset(0, 2),
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // Card Header
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 7),
            decoration: BoxDecoration(
              color: context.v21Subtle.withValues(alpha: 0.7),
              borderRadius: const BorderRadius.vertical(top: Radius.circular(11)),
              border: Border(bottom: BorderSide(color: context.v21Border)),
            ),
            child: Row(
              children: [
                Icon(
                  Icons.auto_awesome_rounded,
                  size: 13.5,
                  color: context.v21Primary,
                ),
                const SizedBox(width: 6),
                Expanded(
                  child: Text(
                    m.meta,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      fontSize: 12.5,
                      fontWeight: FontWeight.w700,
                      color: context.v21Ink,
                    ),
                  ),
                ),
                Text(
                  _fmtTime(m.timestamp),
                  style: TextStyle(fontSize: 11, color: context.v21Ink3),
                ),
                const SizedBox(width: 4),
                InkWell(
                  onTap: () {
                    Clipboard.setData(ClipboardData(text: cleanFullText));
                    ScaffoldMessenger.of(context).showSnackBar(
                      const SnackBar(
                        content: Text('已复制回答内容'),
                        duration: Duration(seconds: 1),
                      ),
                    );
                  },
                  borderRadius: BorderRadius.circular(4),
                  child: Padding(
                    padding: const EdgeInsets.all(3),
                    child: Icon(
                      Icons.copy_rounded,
                      size: 13,
                      color: context.v21Ink3,
                    ),
                  ),
                ),
              ],
            ),
          ),

          // Body Content
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 11, 12, 11),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                // 0. Collapsible Thinking / Skill / Tool Execution Trace
                if (m.thinkingSteps.isNotEmpty) ...[
                  _buildCompletedThinkingTrace(context, m.thinkingSteps),
                  const SizedBox(height: 10),
                ],

                // 1. Structured Visual Views (KPI Grid / Daily Close / Rich Table / Beautified Markdown)
                if (hasStructuredOverview)
                  _buildOverviewKpiCard(context, m.readResult!)
                else if (hasStructuredDaily)
                  _buildDailyCloseCard(context, m.readResult!)
                else if (hasStructuredListTable)
                  _buildTableCard(context, table)
                else
                  _buildRichMarkdownContent(context, mainText),

                // 2. AI Business Insight Callout (if present)
                if (insightText != null && insightText.isNotEmpty) ...[
                  const SizedBox(height: 10),
                  _buildInsightCallout(context, insightText),
                ],

                // 3. Multi-Format File Attachment Cards (仅在用户明确要求输出/导出文件时展示)
                if (m.attachments.isNotEmpty) ...[
                  const SizedBox(height: 10),
                  for (final att in m.attachments) ...[
                    _buildAttachmentCard(context, att),
                    const SizedBox(height: 6),
                  ],
                ],
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildCompletedThinkingTrace(
    BuildContext context,
    List<Map<String, dynamic>> steps,
  ) {
    final visibleSteps = steps
        .where((s) => '${s['key'] ?? ''}' != 'connect')
        .toList(growable: false);
    if (visibleSteps.isEmpty) return const SizedBox.shrink();

    final skillCount = visibleSteps.where((s) => s['phase'] == 'skill').length;
    final toolCount = visibleSteps.where((s) => s['phase'] == 'tool').length;
    final writeCount = visibleSteps.where((s) => s['phase'] == 'write').length;
    final summaryParts = <String>[];
    if (skillCount > 0) summaryParts.add('调用 $skillCount 项经营技能');
    if (toolCount > 0) summaryParts.add('查询 $toolCount 项门店数据');
    if (writeCount > 0) summaryParts.add('执行 $writeCount 项写入操作');
    final summaryText = summaryParts.isEmpty
        ? '已完成 ${visibleSteps.length} 步思考与分析'
        : summaryParts.join(' · ');

    return Container(
      decoration: BoxDecoration(
        color: context.v21Subtle.withValues(alpha: 0.72),
        borderRadius: BorderRadius.circular(9),
        border: Border.all(color: context.v21Border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          InkWell(
            borderRadius: BorderRadius.circular(9),
            onTap: () => setState(() => _thinkingExpanded = !_thinkingExpanded),
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
              child: Row(
                children: [
                  Icon(
                    Icons.psychology_alt_outlined,
                    size: 14.5,
                    color: context.v21Primary,
                  ),
                  const SizedBox(width: 6),
                  Expanded(
                    child: Text(
                      '思考与执行过程 · $summaryText',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: 12,
                        fontWeight: FontWeight.w600,
                        color: context.v21Ink2,
                      ),
                    ),
                  ),
                  Icon(
                    _thinkingExpanded
                        ? Icons.expand_less_rounded
                        : Icons.expand_more_rounded,
                    size: 16,
                    color: context.v21Ink3,
                  ),
                ],
              ),
            ),
          ),
          if (_thinkingExpanded)
            Container(
              padding: const EdgeInsets.fromLTRB(10, 4, 10, 9),
              decoration: BoxDecoration(
                border: Border(top: BorderSide(color: context.v21Border)),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  for (final step in visibleSteps)
                    Padding(
                      padding: const EdgeInsets.only(top: 5),
                      child: Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Padding(
                            padding: const EdgeInsets.only(top: 2),
                            child: Icon(
                              step['status'] == 'error'
                                  ? Icons.error_outline_rounded
                                  : Icons.check_circle_rounded,
                              size: 13.5,
                              color: step['status'] == 'error'
                                  ? context.v21Danger
                                  : const Color(0xFF15803D),
                            ),
                          ),
                          const SizedBox(width: 6),
                          _phaseChip(context, '${step['phase'] ?? ''}'),
                          const SizedBox(width: 6),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  '${step['title'] ?? ''}',
                                  style: TextStyle(
                                    fontSize: 12,
                                    fontWeight: FontWeight.w600,
                                    color: context.v21Ink,
                                  ),
                                ),
                                if ('${step['detail'] ?? ''}'.trim().isNotEmpty)
                                  Text(
                                    '${step['detail']}',
                                    maxLines: 2,
                                    overflow: TextOverflow.ellipsis,
                                    style: TextStyle(
                                      fontSize: 11,
                                      color: context.v21Ink3,
                                    ),
                                  ),
                              ],
                            ),
                          ),
                        ],
                      ),
                    ),
                ],
              ),
            ),
        ],
      ),
    );
  }

  Widget _phaseChip(BuildContext context, String phase) {
    final (String label, Color color) = switch (phase) {
      'skill' => ('技能', const Color(0xFF7C3AED)),
      'tool' => ('数据', const Color(0xFF2563EB)),
      'write' => ('执行', const Color(0xFF0F766E)),
      'synthesizing' => ('排版', const Color(0xFFD97706)),
      'plan' => ('规划', const Color(0xFF475569)),
      _ => ('思考', context.v21Primary),
    };
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 5, vertical: 1),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.12),
        borderRadius: BorderRadius.circular(4),
      ),
      child: Text(
        label,
        style: TextStyle(
          fontSize: 10,
          fontWeight: FontWeight.w700,
          color: color,
        ),
      ),
    );
  }

  Widget _buildOverviewKpiCard(BuildContext context, Map<String, dynamic> data) {
    final from = '${data['fromDate'] ?? ''}';
    final to = '${data['toDate'] ?? ''}';
    final period = (from == to || to.isEmpty) ? from : '$from ~ $to';
    final settle = '${data['settleTime'] ?? '--'}';
    final netSales = _num(data['netSalesYuan']);
    final orderCount = _int(data['orderCount']);
    final avgTicket = _num(data['avgTicketYuan']);
    final refund = _num(data['refundYuan']);
    final discount = _num(data['discountYuan']);
    final spanDays = _int(data['spanDays']);
    final dailyAvg = _num(data['dailyAvgSalesYuan']);
    final channels = data['channels'] is Map ? data['channels'] as Map : null;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // Period header strip
        Row(
          children: [
            Icon(Icons.calendar_today_outlined, size: 13.5, color: context.v21Ink3),
            const SizedBox(width: 6),
            Expanded(
              child: Text(
                '营业概览 · $period',
                style: TextStyle(
                  fontSize: 13.5,
                  fontWeight: FontWeight.w700,
                  color: context.v21Ink,
                ),
              ),
            ),
            V21Badge('切日 $settle', tone: V21Tone.neutral),
          ],
        ),
        const SizedBox(height: 10),
        // Primary highlight KPI banner
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
          decoration: BoxDecoration(
            gradient: LinearGradient(
              colors: [
                context.v21Primary.withValues(alpha: 0.08),
                context.v21Primary.withValues(alpha: 0.02),
              ],
            ),
            borderRadius: BorderRadius.circular(10),
            border: Border.all(color: context.v21Primary.withValues(alpha: 0.2)),
          ),
          child: Row(
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '实收净额（扣除退款）',
                      style: TextStyle(fontSize: 12, color: context.v21Ink2),
                    ),
                    const SizedBox(height: 3),
                    Text(
                      '¥${netSales.toStringAsFixed(2)}',
                      style: TextStyle(
                        fontSize: 24,
                        fontWeight: FontWeight.w800,
                        color: context.v21Primary,
                        letterSpacing: -0.3,
                      ),
                    ),
                  ],
                ),
              ),
              Column(
                crossAxisAlignment: CrossAxisAlignment.end,
                children: [
                  Text(
                    '$orderCount 单',
                    style: TextStyle(
                      fontSize: 16,
                      fontWeight: FontWeight.w700,
                      color: context.v21Ink,
                    ),
                  ),
                  const SizedBox(height: 2),
                  Text(
                    '客单价 ¥${avgTicket.toStringAsFixed(2)}',
                    style: TextStyle(fontSize: 12, color: context.v21Ink3),
                  ),
                ],
              ),
            ],
          ),
        ),
        const SizedBox(height: 7),
        // Secondary metrics grid
        Wrap(
          spacing: 6,
          runSpacing: 6,
          children: [
            if (spanDays > 1)
              _miniKpiTile(
                context,
                label: '日均实收 ($spanDays天)',
                value: '¥${dailyAvg.toStringAsFixed(2)}',
              ),
            _miniKpiTile(
              context,
              label: '累计退款',
              value: '¥${refund.toStringAsFixed(2)}',
              valueColor: refund > 0 ? context.v21Danger : null,
            ),
            _miniKpiTile(
              context,
              label: '累计优惠让利',
              value: '¥${discount.toStringAsFixed(2)}',
            ),
          ],
        ),
        // Payment channel breakdown table
        if (channels != null) ...[
          const SizedBox(height: 8),
          _buildChannelBreakdown(context, channels),
        ],
      ],
    );
  }

  Widget _buildChannelBreakdown(BuildContext context, Map channels) {
    final entries = <MapEntry<String, double>>[];
    const labels = <String, String>{
      'wechatYuan': '微信支付',
      'alipayYuan': '支付宝',
      'balanceYuan': '会员余额',
      'cashYuan': '现金',
      'giftYuan': '赠金/券',
    };
    var total = 0.0;
    for (final e in labels.entries) {
      final v = _num(channels[e.key]);
      if (v > 0) {
        entries.add(MapEntry(e.value, v));
        total += v;
      }
    }
    if (entries.isEmpty) return const SizedBox.shrink();

    final rows = entries.map((e) {
      final pct = total > 0 ? (e.value * 100 / total).toStringAsFixed(1) : '0.0';
      return [e.key, '¥${e.value.toStringAsFixed(2)}', '$pct%'];
    }).toList(growable: false);

    return _buildTableCard(
      context,
      AiTableData(
        title: '渠道实收分布',
        headers: const ['收款渠道', '实收金额', '占比'],
        rows: rows,
        numericColumns: const {1, 2},
      ),
    );
  }

  Widget _buildDailyCloseCard(BuildContext context, Map<String, dynamic> data) {
    final day = '${data['statDate'] ?? '--'}';
    final state = '${data['closeState'] ?? 'UNSETTLED'}';
    final ok = data['allChecksPassed'] == true;
    final netSales = _num(data['netSalesYuan']);
    final orderCount = _int(data['orderCount']);
    final diff = _num(data['channelVsNetSalesDiffYuan']);
    final unlinked = _num(data['unlinkedPaymentNetYuan']);

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                '日结核查 · $day',
                style: TextStyle(
                  fontSize: 12,
                  fontWeight: FontWeight.w700,
                  color: context.v21Ink,
                ),
              ),
            ),
            V21Badge(
              ok ? '平账通过' : '核验异常',
              tone: ok ? V21Tone.ok : V21Tone.danger,
            ),
          ],
        ),
        const SizedBox(height: 8),
        Wrap(
          spacing: 6,
          runSpacing: 6,
          children: [
            _miniKpiTile(context, label: '日结状态', value: state),
            _miniKpiTile(context, label: '有效订单', value: '$orderCount 单'),
            _miniKpiTile(
              context,
              label: '订单净销售额',
              value: '¥${netSales.toStringAsFixed(2)}',
              valueColor: context.v21Primary,
            ),
            _miniKpiTile(
              context,
              label: '渠道-订单差额',
              value: '¥${diff.toStringAsFixed(2)}',
              valueColor: diff.abs() > 0.001
                  ? context.v21Danger
                  : const Color(0xFF15803D),
            ),
            _miniKpiTile(
              context,
              label: '孤立支付流水',
              value: '¥${unlinked.toStringAsFixed(2)}',
              valueColor: unlinked.abs() > 0.001
                  ? context.v21Danger
                  : const Color(0xFF15803D),
            ),
          ],
        ),
      ],
    );
  }

  Widget _miniKpiTile(
    BuildContext context, {
    required String label,
    required String value,
    Color? valueColor,
  }) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 8),
      decoration: BoxDecoration(
        color: context.v21Subtle,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: context.v21Border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(label, style: TextStyle(fontSize: 11.5, color: context.v21Ink3)),
          const SizedBox(height: 2),
          Text(
            value,
            style: TextStyle(
              fontSize: 14.5,
              fontWeight: FontWeight.w700,
              color: valueColor ?? context.v21Ink,
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildTableCard(BuildContext context, AiTableData table) {
    return Container(
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(9),
        border: Border.all(color: context.v21Border),
      ),
      clipBehavior: Clip.antiAlias,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
            color: context.v21Subtle,
            child: Row(
              children: [
                Icon(Icons.table_chart_outlined, size: 15, color: context.v21Primary),
                const SizedBox(width: 6),
                Expanded(
                  child: Text(
                    table.title.replaceAll('_', ' '),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      fontSize: 13,
                      fontWeight: FontWeight.w700,
                      color: context.v21Ink,
                    ),
                  ),
                ),
                Text(
                  '${table.rows.length} 行',
                  style: TextStyle(fontSize: 11.5, color: context.v21Ink3),
                ),
              ],
            ),
          ),
          SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            child: DataTable(
              headingRowHeight: 38,
              dataRowMinHeight: 36,
              dataRowMaxHeight: 44,
              horizontalMargin: 12,
              columnSpacing: 18,
              headingRowColor: WidgetStatePropertyAll(
                context.v21Primary.withValues(alpha: 0.05),
              ),
              columns: [
                for (var c = 0; c < table.headers.length; c++)
                  DataColumn(
                    numeric: table.numericColumns.contains(c),
                    label: Text(
                      table.headers[c],
                      style: TextStyle(
                        fontSize: 13,
                        fontWeight: FontWeight.w700,
                        color: context.v21Ink2,
                      ),
                    ),
                  ),
              ],
              rows: [
                for (var r = 0; r < table.rows.length; r++)
                  DataRow(
                    color: WidgetStatePropertyAll(
                      r.isOdd
                          ? context.v21Subtle.withValues(alpha: 0.45)
                          : Colors.transparent,
                    ),
                    cells: [
                      for (var c = 0; c < table.headers.length; c++)
                        DataCell(_buildTableCell(
                          context,
                          c < table.rows[r].length ? table.rows[r][c] : '',
                          isNumeric: table.numericColumns.contains(c),
                        )),
                    ],
                  ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildTableCell(
    BuildContext context,
    String text, {
    required bool isNumeric,
  }) {
    final isBold = text.contains('**');
    final cleaned = text.replaceAll('**', '').replaceAll('`', '').trim();
    if (cleaned == '低库存预警' || cleaned == '存在核验异常' || cleaned == '停售') {
      return V21Badge(cleaned, tone: V21Tone.danger);
    }
    if (cleaned == '正常' || cleaned == '在售' || cleaned.contains('平账')) {
      return V21Badge(cleaned, tone: V21Tone.ok);
    }
    if (cleaned == '爆品' || cleaned == '核心') {
      return V21Badge(cleaned, tone: V21Tone.warn);
    }
    final highlightPrimary =
        isBold && (cleaned.contains('¥') || cleaned.contains('份'));
    return Text(
      cleaned,
      style: TextStyle(
        fontSize: 13,
        fontWeight: (isBold || isNumeric) ? FontWeight.w700 : FontWeight.w400,
        color: highlightPrimary ? context.v21Primary : context.v21Ink,
      ),
    );
  }

  /// 轻量 Markdown + 表格 + 中文要点自动分段渲染器：确保输出大号易读、层级清晰、绝不挤成一坨纯文本、严禁展示代码与原始 JSON。
  Widget _buildRichMarkdownContent(BuildContext context, String raw) {
    final sanitized = AiRichMessageView.sanitizeDisplayText(raw);
    // 若大模型把「1. ... 2. ... 3. ...」挤在同一行，自动拆分成独立条目行
    final normalized = sanitized
        .replaceAllMapped(
          RegExp(r'(?<=[\u4e00-\u9fa5。；！？!?;])\s*(?=(?:\d+[.、])\s*)'),
          (_) => '\n',
        )
        .replaceAllMapped(
          RegExp(r'(?<=[:：])\s*(?=(?:1[.、]))'),
          (_) => '\n',
        );
    final lines = normalized.split('\n');
    final widgets = <Widget>[];
    String lastHeading = '数据明细表';
    var i = 0;
    while (i < lines.length) {
      final line = lines[i].trim();
      if (line.isEmpty) {
        i++;
        continue;
      }
      // 水平分隔线
      if (RegExp(r'^-{3,}$|^_{3,}$|^\*{3,}$').hasMatch(line)) {
        widgets.add(Padding(
          padding: const EdgeInsets.symmetric(vertical: 8),
          child: Divider(height: 1, color: context.v21Border),
        ));
        i++;
        continue;
      }
      // 后端写入回执 / 核验高亮横幅
      if (line.startsWith('【后端真实执行回执】') ||
          line.startsWith('【后端写入失败回执】') ||
          line.startsWith('【接口执行核验')) {
        final isSuccess = line.startsWith('【后端真实执行回执】');
        final isError = line.startsWith('【后端写入失败回执】');
        final Color accent = isSuccess
            ? const Color(0xFF15803D)
            : (isError ? context.v21Danger : const Color(0xFFB45309));
        final IconData icon = isSuccess
            ? Icons.verified_rounded
            : (isError ? Icons.error_outline_rounded : Icons.info_outline_rounded);
        widgets.add(Container(
          margin: const EdgeInsets.only(top: 6, bottom: 4),
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
          decoration: BoxDecoration(
            color: accent.withValues(alpha: 0.08),
            borderRadius: BorderRadius.circular(8),
            border: Border.all(color: accent.withValues(alpha: 0.28)),
          ),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Padding(
                padding: const EdgeInsets.only(top: 2),
                child: Icon(icon, size: 15, color: accent),
              ),
              const SizedBox(width: 7),
              Expanded(
                child: SelectableText(
                  line,
                  style: TextStyle(
                    fontSize: 12.5,
                    height: 1.5,
                    fontWeight: FontWeight.w600,
                    color: accent,
                  ),
                ),
              ),
            ],
          ),
        ));
        i++;
        continue;
      }
      // Markdown 表格块
      if (line.contains('|') &&
          i + 1 < lines.length &&
          lines[i + 1].trim().contains('|') &&
          lines[i + 1].trim().contains('-')) {
        final buf = StringBuffer()..writeln(lines[i])..writeln(lines[i + 1]);
        i += 2;
        while (i < lines.length && lines[i].trim().contains('|')) {
          buf.writeln(lines[i]);
          i++;
        }
        final tables = AiFileExporter.extractMarkdownTables(buf.toString());
        if (tables.isNotEmpty) {
          final parsed = tables.first;
          final displayTable = AiTableData(
            title: lastHeading,
            headers: parsed.headers
                .map((h) => h.replaceAll('**', '').replaceAll('`', '').trim())
                .toList(growable: false),
            rows: parsed.rows,
            numericColumns: parsed.numericColumns,
          );
          widgets.add(Padding(
            padding: const EdgeInsets.symmetric(vertical: 7),
            child: _buildTableCard(context, displayTable),
          ));
          continue;
        }
      }

      // 标题行（### / ## / # 或独立【...】标题）
      if (line.startsWith('#') ||
          (line.startsWith('【') && line.endsWith('】') && line.length <= 28)) {
        final isH1OrH2 = line.startsWith('# ') || line.startsWith('## ');
        final title = line
            .replaceFirst(RegExp(r'^#+\s*'), '')
            .replaceAll('**', '')
            .trim();
        lastHeading = title;
        widgets.add(Padding(
          padding: EdgeInsets.only(top: isH1OrH2 ? 12 : 9, bottom: 5),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              Container(
                width: isH1OrH2 ? 3.5 : 3,
                height: isH1OrH2 ? 16 : 13,
                margin: const EdgeInsets.only(right: 7),
                decoration: BoxDecoration(
                  color: context.v21Primary,
                  borderRadius: BorderRadius.circular(2),
                ),
              ),
              Expanded(
                child: Text(
                  title,
                  style: TextStyle(
                    fontSize: isH1OrH2 ? 15.5 : 14.2,
                    fontWeight: FontWeight.w800,
                    color: context.v21Ink,
                    height: 1.38,
                  ),
                ),
              ),
            ],
          ),
        ));
        i++;
        continue;
      }

      // 引用块（> ...）
      if (line.startsWith('>')) {
        final quote = line.replaceFirst(RegExp(r'^>\s*'), '');
        widgets.add(Container(
          margin: const EdgeInsets.symmetric(vertical: 4),
          padding: const EdgeInsets.fromLTRB(10, 6, 10, 6),
          decoration: BoxDecoration(
            color: context.v21Subtle,
            border: Border(
              left: BorderSide(color: context.v21Primary, width: 3),
            ),
            borderRadius: const BorderRadius.horizontal(right: Radius.circular(6)),
          ),
          child: _inlineRichText(context, quote),
        ));
        i++;
        continue;
      }

      // 编号列表项（1. / 1、）
      final numMatch = RegExp(r'^(\d+)[.、]\s*(.+)$').firstMatch(line);
      if (numMatch != null) {
        final numLabel = numMatch.group(1)!;
        final body = numMatch.group(2)!;
        widgets.add(Padding(
          padding: const EdgeInsets.only(bottom: 7),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Container(
                width: 20,
                height: 20,
                margin: const EdgeInsets.only(top: 2, right: 8),
                alignment: Alignment.center,
                decoration: BoxDecoration(
                  color: context.v21Primary.withValues(alpha: 0.12),
                  borderRadius: BorderRadius.circular(6),
                ),
                child: Text(
                  numLabel,
                  style: TextStyle(
                    fontSize: 11.5,
                    fontWeight: FontWeight.w700,
                    color: context.v21Primary,
                  ),
                ),
              ),
              Expanded(child: _inlineRichText(context, body)),
            ],
          ),
        ));
        i++;
        continue;
      }

      // 无序列表项（- / * / • / ·）
      if (RegExp(r'^[-*•·]\s+').hasMatch(line)) {
        final body = line.replaceFirst(RegExp(r'^[-*•·]\s+'), '');
        widgets.add(Padding(
          padding: const EdgeInsets.only(bottom: 6),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Padding(
                padding: const EdgeInsets.only(top: 8, right: 8, left: 4),
                child: Container(
                  width: 6,
                  height: 6,
                  decoration: BoxDecoration(
                    color: context.v21Primary,
                    shape: BoxShape.circle,
                  ),
                ),
              ),
              Expanded(child: _inlineRichText(context, body)),
            ],
          ),
        ));
        i++;
        continue;
      }

      widgets.add(Padding(
        padding: const EdgeInsets.only(bottom: 6),
        child: _inlineRichText(context, line),
      ));
      i++;
    }

    if (widgets.isEmpty) {
      return SelectableText(
        raw,
        style: TextStyle(fontSize: 14, height: 1.65, color: context.v21Ink),
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: widgets,
    );
  }

  Widget _inlineRichText(BuildContext context, String text) {
    final cleaned = text.replaceAll('`', '');
    final spans = <InlineSpan>[];
    final pattern = RegExp(r'\*\*(.+?)\*\*');
    var last = 0;
    for (final m in pattern.allMatches(cleaned)) {
      if (m.start > last) {
        spans.add(TextSpan(text: cleaned.substring(last, m.start)));
      }
      final boldText = m.group(1) ?? '';
      final isAmount = boldText.contains('¥');
      spans.add(TextSpan(
        text: boldText,
        style: TextStyle(
          fontWeight: FontWeight.w700,
          color: isAmount ? context.v21Primary : context.v21Ink,
        ),
      ));
      last = m.end;
    }
    if (last < cleaned.length) {
      spans.add(TextSpan(text: cleaned.substring(last)));
    }
    return SelectableText.rich(
      TextSpan(
        style: TextStyle(fontSize: 14, height: 1.65, color: context.v21Ink),
        children: spans,
      ),
    );
  }

  Widget _buildInsightCallout(BuildContext context, String insight) {
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: context.v21Primary.withValues(alpha: 0.05),
        borderRadius: BorderRadius.circular(9),
        border: Border.all(color: context.v21Primary.withValues(alpha: 0.22)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(Icons.lightbulb_outline_rounded,
                  size: 16, color: context.v21Primary),
              const SizedBox(width: 6),
              Text(
                'AI 经营分析与建议',
                style: TextStyle(
                  fontSize: 13.5,
                  fontWeight: FontWeight.w700,
                  color: context.v21Primary,
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          _buildRichMarkdownContent(context, insight),
        ],
      ),
    );
  }

  Widget _buildAttachmentCard(BuildContext context, AiFileAttachment att) {
    final ext = att.extension.toLowerCase();
    final isExcel = ext == '.xlsx' || ext == '.xls';
    final isCsv = ext == '.csv';
    final isPdf = ext == '.pdf';
    final isJson = ext == '.json';
    final isImage = ext == '.png' || ext == '.jpg' || ext == '.jpeg' || ext == '.webp';

    final Color badgeColor;
    final IconData iconData;
    if (isExcel) {
      badgeColor = const Color(0xFF1D6F42);
      iconData = Icons.table_view_rounded;
    } else if (isCsv) {
      badgeColor = const Color(0xFF0F766E);
      iconData = Icons.grid_on_rounded;
    } else if (isPdf) {
      badgeColor = const Color(0xFFDC2626);
      iconData = Icons.picture_as_pdf_rounded;
    } else if (isJson) {
      badgeColor = const Color(0xFFD97706);
      iconData = Icons.data_object_rounded;
    } else if (isImage) {
      badgeColor = const Color(0xFF7C3AED);
      iconData = Icons.image_outlined;
    } else {
      badgeColor = const Color(0xFF475569);
      iconData = Icons.description_outlined;
    }

    return Container(
      padding: const EdgeInsets.all(9),
      decoration: BoxDecoration(
        color: context.v21Subtle,
        borderRadius: BorderRadius.circular(9),
        border: Border.all(color: badgeColor.withValues(alpha: 0.3)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (isImage && File(att.filePath).existsSync()) ...[
            ClipRRect(
              borderRadius: BorderRadius.circular(6),
              child: Image.file(
                File(att.filePath),
                height: 120,
                width: double.infinity,
                fit: BoxFit.cover,
              ),
            ),
            const SizedBox(height: 8),
          ],
          Row(
            children: [
              Container(
                width: 34,
                height: 34,
                decoration: BoxDecoration(
                  color: badgeColor.withValues(alpha: 0.12),
                  borderRadius: BorderRadius.circular(8),
                ),
                child: Icon(iconData, size: 19, color: badgeColor),
              ),
              const SizedBox(width: 9),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 5,
                            vertical: 1,
                          ),
                          decoration: BoxDecoration(
                            color: badgeColor,
                            borderRadius: BorderRadius.circular(4),
                          ),
                          child: Text(
                            att.formatBadge,
                            style: const TextStyle(
                              fontSize: 9,
                              fontWeight: FontWeight.w700,
                              color: Colors.white,
                            ),
                          ),
                        ),
                        const SizedBox(width: 6),
                        Expanded(
                          child: Text(
                            att.fileName,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                              fontSize: 11.5,
                              fontWeight: FontWeight.w700,
                              color: context.v21Ink,
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 2),
                    Text(
                      '${att.subtitle ?? '已生成本地文件'} · ${att.formattedSize}',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(fontSize: 10, color: context.v21Ink3),
                    ),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          Row(
            children: [
              Expanded(
                child: FilledButton.icon(
                  onPressed: () => widget.onOpenAttachment(att),
                  style: FilledButton.styleFrom(
                    backgroundColor: badgeColor,
                    padding: const EdgeInsets.symmetric(vertical: 7),
                    visualDensity: VisualDensity.compact,
                  ),
                  icon: const Icon(Icons.open_in_new_rounded, size: 14),
                  label: Text(
                    isExcel ? '用 Excel 打开' : '打开文件',
                    style: const TextStyle(fontSize: 11.5),
                  ),
                ),
              ),
              const SizedBox(width: 6),
              OutlinedButton.icon(
                onPressed: () => widget.onRevealAttachment(att),
                style: OutlinedButton.styleFrom(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
                  visualDensity: VisualDensity.compact,
                ),
                icon: const Icon(Icons.folder_open_rounded, size: 14),
                label: const Text('定位目录', style: TextStyle(fontSize: 11.5)),
              ),
            ],
          ),
        ],
      ),
    );
  }

  static double _num(Object? v) {
    if (v is num) return v.toDouble();
    return double.tryParse('${v ?? ''}'.trim()) ?? 0.0;
  }

  static int _int(Object? v) {
    if (v is num) return v.toInt();
    return int.tryParse('${v ?? ''}'.trim()) ?? 0;
  }
}
