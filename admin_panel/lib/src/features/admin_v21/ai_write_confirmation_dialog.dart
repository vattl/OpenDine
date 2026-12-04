import 'package:flutter/material.dart';

import 'admin_v21_theme.dart';

/// AI 经营助手写操作显式弹窗确认组件：
/// 在任何数据库写入落库前，向商户清晰展示目标门店、风险等级、变更说明与人类可读明细表，
/// 并通过服务端 `GET /proposals/{id}` 获取会话绑定 `confirmationProof` 后，等待用户主动点击「确认写入数据库」。
class AiWriteConfirmationDialog extends StatefulWidget {
  const AiWriteConfirmationDialog({
    super.key,
    required this.initialProposal,
    required this.storeLabel,
    required this.actionLabel,
    this.risk = 'MEDIUM',
    required this.onLoadPreview,
    required this.onConfirm,
    required this.onReject,
  });

  final Map<String, dynamic> initialProposal;
  final String storeLabel;
  final String actionLabel;
  final String risk;
  final Future<Map<String, dynamic>> Function(String proposalId) onLoadPreview;
  final Future<Map<String, dynamic>> Function(Map<String, dynamic> preview)
      onConfirm;
  final Future<Map<String, dynamic>> Function(Map<String, dynamic> preview)
      onReject;

  @override
  State<AiWriteConfirmationDialog> createState() =>
      _AiWriteConfirmationDialogState();
}

class _AiWriteConfirmationDialogState extends State<AiWriteConfirmationDialog> {
  late Map<String, dynamic> _preview;
  bool _loadingPreview = true;
  bool _submitting = false;
  String? _error;

  String get _proposalId => v21Str(_preview['id']);
  String get _actionId => v21Str(_preview['actionId']);
  String get _confirmationProof => v21Str(_preview['confirmationProof']);
  String get _confirmationDigest => v21Str(_preview['confirmationDigest']);
  bool get _requiresReauth => v21Bool(_preview['requiresReauthentication']);

  @override
  void initState() {
    super.initState();
    _preview = Map<String, dynamic>.from(widget.initialProposal);
    _fetchAuthoritativePreview();
  }

  Future<void> _fetchAuthoritativePreview() async {
    final id = _proposalId;
    if (id.isEmpty) {
      setState(() {
        _loadingPreview = false;
        _error = '提案编号无效，请关闭后重试。';
      });
      return;
    }
    setState(() {
      _loadingPreview = true;
      _error = null;
    });
    try {
      final fresh = await widget.onLoadPreview(id);
      if (!mounted) return;
      setState(() {
        _preview = fresh;
        _loadingPreview = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _loadingPreview = false;
        _error = '读取服务端待确认提案详情失败：$e';
      });
    }
  }

  Future<void> _handleConfirm() async {
    if (_submitting || _loadingPreview) return;
    if (_confirmationProof.isEmpty || _confirmationDigest.isEmpty) {
      setState(() {
        _error = '当前会话缺少有效确认凭证，请点击刷新或重新登录后再确认写入。';
      });
      return;
    }
    setState(() {
      _submitting = true;
      _error = null;
    });
    try {
      final result = await widget.onConfirm(_preview);
      if (!mounted) return;
      Navigator.of(context).pop(<String, dynamic>{
        'decision': 'APPROVED',
        'proposal': result,
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _submitting = false;
        _error = '执行写入未通过服务端校验：$e';
      });
    }
  }

  Future<void> _handleReject() async {
    if (_submitting || _loadingPreview) return;
    setState(() {
      _submitting = true;
      _error = null;
    });
    try {
      final result = await widget.onReject(_preview);
      if (!mounted) return;
      Navigator.of(context).pop(<String, dynamic>{
        'decision': 'REJECTED',
        'proposal': result,
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _submitting = false;
        _error = '拒绝提案失败：$e';
      });
    }
  }

  (String, V21Tone, Color) _riskBadgeMeta(BuildContext context) {
    final upper = widget.risk.toUpperCase();
    if (upper == 'HIGH' || _actionId == 'payment.channel.update') {
      return ('高敏资金配置', V21Tone.danger, context.v21Danger);
    }
    if (upper == 'LOW' ||
        _actionId == 'dish.aiProfile.batchSet' ||
        _actionId == 'marketing.createDraft') {
      return ('普通数据写入', V21Tone.ok, const Color(0xFF15803D));
    }
    return ('门店业务修改', V21Tone.warn, context.v21Warn);
  }

  @override
  Widget build(BuildContext context) {
    final shortId =
        _proposalId.length > 8 ? _proposalId.substring(0, 8) : _proposalId;
    final (riskLabel, riskTone, accentColor) = _riskBadgeMeta(context);
    final args = _preview['arguments'] is Map
        ? Map<String, dynamic>.from(_preview['arguments'] as Map)
        : const <String, dynamic>{};
    final isPaymentHighRisk = _actionId == 'payment.channel.update';
    final canConfirm = !_loadingPreview &&
        !_submitting &&
        !_requiresReauth &&
        !isPaymentHighRisk &&
        _confirmationProof.isNotEmpty &&
        _confirmationDigest.isNotEmpty;

    return Dialog(
      insetPadding: const EdgeInsets.symmetric(horizontal: 24, vertical: 24),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
      backgroundColor: context.v21Surface,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 660, maxHeight: 680),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            // 顶部标题栏
            Container(
              padding: const EdgeInsets.fromLTRB(18, 14, 12, 12),
              decoration: BoxDecoration(
                color: accentColor.withValues(alpha: 0.07),
                borderRadius:
                    const BorderRadius.vertical(top: Radius.circular(14)),
                border: Border(bottom: BorderSide(color: context.v21Border)),
              ),
              child: Row(
                children: [
                  Container(
                    width: 34,
                    height: 34,
                    alignment: Alignment.center,
                    decoration: BoxDecoration(
                      color: accentColor.withValues(alpha: 0.14),
                      borderRadius: BorderRadius.circular(9),
                    ),
                    child: Icon(
                      Icons.verified_user_outlined,
                      size: 19,
                      color: accentColor,
                    ),
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Flexible(
                              child: Text(
                                '确认写入操作 · ${widget.actionLabel}',
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  fontSize: 15,
                                  fontWeight: FontWeight.w800,
                                  color: context.v21Ink,
                                ),
                              ),
                            ),
                            const SizedBox(width: 8),
                            V21Badge(riskLabel, tone: riskTone),
                          ],
                        ),
                        const SizedBox(height: 2),
                        Text(
                          '目标门店：${widget.storeLabel}  ·  提案编号 #$shortId',
                          style: TextStyle(fontSize: 11.5, color: context.v21Ink3),
                        ),
                      ],
                    ),
                  ),
                  IconButton(
                    tooltip: '关闭（稍后处理）',
                    onPressed: _submitting ? null : () => Navigator.pop(context),
                    icon: const Icon(Icons.close_rounded, size: 19),
                  ),
                ],
              ),
            ),

            // 正文滚动区
            Flexible(
              child: SingleChildScrollView(
                padding: const EdgeInsets.fromLTRB(18, 14, 18, 14),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    // 明确写入说明框
                    Container(
                      padding: const EdgeInsets.all(11),
                      decoration: BoxDecoration(
                        color: context.v21Subtle,
                        borderRadius: BorderRadius.circular(9),
                        border: Border.all(color: context.v21Border),
                      ),
                      child: Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Icon(
                            Icons.info_outline_rounded,
                            size: 16,
                            color: context.v21Primary,
                          ),
                          const SizedBox(width: 8),
                          Expanded(
                            child: Text(
                              '以下数据变更目前尚未写入数据库。请核对操作说明与变更明细，确认无误后点击「确认写入数据库」由服务端事务正式落库；若点击「拒绝写入」或「稍后处理」，门店数据不会发生任何变动。',
                              style: TextStyle(
                                fontSize: 12.5,
                                height: 1.55,
                                color: context.v21Ink2,
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(height: 12),

                    if (_loadingPreview)
                      const Padding(
                        padding: EdgeInsets.symmetric(vertical: 28),
                        child: Center(
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              CircularProgressIndicator(strokeWidth: 2.2),
                              SizedBox(height: 10),
                              Text(
                                '正在向服务端校验写入权限与提案摘要…',
                                style: TextStyle(fontSize: 12.5),
                              ),
                            ],
                          ),
                        ),
                      )
                    else ...[
                      if (_requiresReauth) ...[
                        _alertBanner(
                          context,
                          color: context.v21Warn,
                          icon: Icons.lock_clock_outlined,
                          text: '当前登录凭证缺少会话确认签名，请退出并重新登录后台后再确认写入。',
                        ),
                        const SizedBox(height: 10),
                      ],
                      if (isPaymentHighRisk) ...[
                        _alertBanner(
                          context,
                          color: context.v21Danger,
                          icon: Icons.security_rounded,
                          text: '支付通道变更属于高敏操作，需要店长现场/扫码二次授权票据。请点击右上角「打开完整工作台」完成二次授权确认。',
                        ),
                        const SizedBox(height: 10),
                      ],
                      if (_error != null) ...[
                        _alertBanner(
                          context,
                          color: context.v21Danger,
                          icon: Icons.error_outline_rounded,
                          text: _error!,
                        ),
                        const SizedBox(height: 10),
                      ],
                      _buildActionDetails(context, _actionId, args),
                    ],
                  ],
                ),
              ),
            ),

            // 底部确认/拒绝操作栏
            Container(
              padding: const EdgeInsets.fromLTRB(16, 10, 16, 12),
              decoration: BoxDecoration(
                color: context.v21Subtle.withValues(alpha: 0.6),
                borderRadius:
                    const BorderRadius.vertical(bottom: Radius.circular(14)),
                border: Border(top: BorderSide(color: context.v21Border)),
              ),
              child: Row(
                children: [
                  TextButton(
                    onPressed: _submitting ? null : () => Navigator.pop(context),
                    child: const Text('稍后处理'),
                  ),
                  if (_error != null && !_loadingPreview) ...[
                    const SizedBox(width: 4),
                    TextButton.icon(
                      onPressed: _submitting ? null : _fetchAuthoritativePreview,
                      icon: const Icon(Icons.refresh_rounded, size: 15),
                      label: const Text('重新校验'),
                    ),
                  ],
                  const Spacer(),
                  OutlinedButton(
                    onPressed: (_loadingPreview || _submitting)
                        ? null
                        : _handleReject,
                    style: OutlinedButton.styleFrom(
                      foregroundColor: context.v21Danger,
                      side: BorderSide(
                        color: context.v21Danger.withValues(alpha: 0.45),
                      ),
                    ),
                    child: const Text('拒绝写入'),
                  ),
                  const SizedBox(width: 10),
                  FilledButton.icon(
                    key: const Key('ai-write-confirm-submit-btn'),
                    onPressed: canConfirm ? _handleConfirm : null,
                    icon: _submitting
                        ? const SizedBox(
                            width: 14,
                            height: 14,
                            child: CircularProgressIndicator(
                              strokeWidth: 2,
                              color: Colors.white,
                            ),
                          )
                        : const Icon(Icons.check_circle_outline_rounded,
                            size: 16),
                    label: Text(_submitting ? '正在写入数据库…' : '确认写入数据库'),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _alertBanner(
    BuildContext context, {
    required Color color,
    required IconData icon,
    required String text,
  }) {
    return Container(
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.08),
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: color.withValues(alpha: 0.32)),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(icon, size: 16, color: color),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              text,
              style: TextStyle(
                fontSize: 12,
                height: 1.45,
                fontWeight: FontWeight.w600,
                color: color,
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildActionDetails(
    BuildContext context,
    String actionId,
    Map<String, dynamic> args,
  ) {
    switch (actionId) {
      case 'dish.aiProfile.batchSet':
        return _buildDishAiProfilePreview(context, args);
      case 'product.price.update':
        return _kvCard(context, '菜品价格调整明细', [
          ('菜品编号', '#${v21Int(args['dishId'])}'),
          ('当前原价', v21FenYuan(args['expectedPriceFen'])),
          ('调整后新价', v21FenYuan(args['priceFen'])),
        ]);
      case 'inventory.adjustDishStock':
        final delta = v21Int(args['delta']);
        final before = v21Int(args['expectedStock']);
        return _kvCard(context, '菜品库存调整明细', [
          ('菜品编号', '#${v21Int(args['dishId'])}'),
          ('当前库存', '$before'),
          ('变动数量', delta > 0 ? '+$delta' : '$delta'),
          ('预计变更后库存', '${before + delta}'),
          ('调整原因', v21Str(args['reason'], '—')),
        ]);
      case 'expense.create':
        const catMap = {
          'RENT': '房租',
          'UTILITIES': '水电燃气',
          'LABOR': '人工薪酬',
          'SUPPLIES': '物料耗材',
          'OTHER': '其他经营费用',
        };
        final cat = v21Str(args['category']);
        return _kvCard(context, '经营费用登记明细', [
          ('费用类别', catMap[cat] ?? cat),
          ('登记金额', v21FenYuan(args['amountFen'])),
          ('业务日期', v21Str(args['businessDate'])),
          ('备注说明', v21Str(args['remark'], '无')),
        ]);
      case 'purchase.create':
        return _buildPurchasePreview(context, args);
      case 'staff.scheduleShift':
        return _kvCard(context, '员工排班调整明细', [
          ('成员编号', '#${v21Int(args['memberId'])}'),
          ('排班岗位', v21Str(args['job'])),
          ('开始时间', v21Str(args['startsAt'])),
          ('结束时间', v21Str(args['endsAt'])),
        ]);
      case 'marketing.createDraft':
        return _kvCard(context, '营销活动草稿明细', [
          ('活动名称', v21Str(args['name'])),
          ('满减门槛', v21FenYuan(args['thresholdFen'])),
          ('立减优惠', v21FenYuan(args['discountFen'])),
          ('开始时间', v21Str(args['startsAt'])),
          ('结束时间', v21Str(args['endsAt'])),
          ('初始状态', '草稿（确认后仅保存为草稿，不会自动上线）'),
        ]);
      case 'payment.channel.update':
        return _kvCard(context, '支付通道开关变更明细', [
          ('终端类型', v21Str(args['terminal'])),
          ('支付渠道', v21Str(args['channel'])),
          ('目标状态', v21Bool(args['enabled']) ? '开启' : '关闭'),
        ]);
      default:
        return _kvCard(
          context,
          '待写入参数明细',
          args.entries
              .map((e) => (e.key, '${e.value ?? ''}'))
              .toList(growable: false),
        );
    }
  }

  Widget _buildDishAiProfilePreview(
    BuildContext context,
    Map<String, dynamic> args,
  ) {
    final reason = v21Str(args['reason'], '批量初始化菜品 AI 配餐画像');
    final profiles = v21List(args['profiles']);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _kvCard(context, '本次批量写入概要', [
          ('写入说明', reason),
          ('涉及菜品数量', '共 ${profiles.length} 道菜品（将写入 t_dish_food_profile 表）'),
        ]),
        const SizedBox(height: 10),
        Container(
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(9),
            border: Border.all(color: context.v21Border),
          ),
          clipBehavior: Clip.antiAlias,
          child: SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            child: DataTable(
              headingRowHeight: 36,
              dataRowMinHeight: 34,
              dataRowMaxHeight: 46,
              horizontalMargin: 10,
              columnSpacing: 14,
              headingRowColor: WidgetStatePropertyAll(
                context.v21Primary.withValues(alpha: 0.06),
              ),
              columns: const [
                DataColumn(label: Text('菜品', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700))),
                DataColumn(label: Text('可免辣', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700))),
                DataColumn(label: Text('辣度选项', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700))),
                DataColumn(label: Text('过敏原', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700))),
                DataColumn(label: Text('健身友好', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700))),
                DataColumn(label: Text('热量/蛋白/脂肪/净重', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700))),
              ],
              rows: [
                for (final p in profiles)
                  DataRow(cells: [
                    DataCell(Text(
                      v21Str(p['dishName']).isNotEmpty
                          ? '${v21Str(p['dishName'])} (#${v21Int(p['dishId'])})'
                          : '菜品 #${v21Int(p['dishId'])}',
                      style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w600),
                    )),
                    DataCell(Text(
                      v21Bool(p['nonSpicyAvailable']) ? '是' : '否',
                      style: const TextStyle(fontSize: 12),
                    )),
                    DataCell(Text(
                      _joinStringList(p['spiceOptions'], '不辣'),
                      style: const TextStyle(fontSize: 12),
                    )),
                    DataCell(Text(
                      _joinStringList(p['verifiedAllergens'], '无'),
                      style: const TextStyle(fontSize: 12),
                    )),
                    DataCell(Text(
                      p['isSuitableFitness'] == null
                          ? '—'
                          : (v21Bool(p['isSuitableFitness']) ? '是' : '否'),
                      style: const TextStyle(fontSize: 12),
                    )),
                    DataCell(Text(
                      '${p['caloriesKcal'] ?? '-'}kcal / ${p['proteinG'] ?? '-'}g / ${p['fatG'] ?? '-'}g / ${p['edibleWeightG'] ?? '-'}g',
                      style: const TextStyle(fontSize: 11.5),
                    )),
                  ]),
              ],
            ),
          ),
        ),
      ],
    );
  }

  Widget _buildPurchasePreview(
    BuildContext context,
    Map<String, dynamic> args,
  ) {
    final items = v21List(args['items']);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _kvCard(context, '采购单基本信息', [
          ('供应商编号', '#${v21Int(args['supplierId'])}'),
          ('入库仓库编号', '#${v21Int(args['warehouseId'])}'),
          ('采购明细行数', '${items.length} 项原料'),
          ('备注说明', v21Str(args['remark'], '无')),
        ]),
        if (items.isNotEmpty) ...[
          const SizedBox(height: 10),
          Container(
            decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(9),
              border: Border.all(color: context.v21Border),
            ),
            clipBehavior: Clip.antiAlias,
            child: SingleChildScrollView(
              scrollDirection: Axis.horizontal,
              child: DataTable(
                headingRowHeight: 36,
                dataRowMinHeight: 34,
                dataRowMaxHeight: 42,
                horizontalMargin: 10,
                columnSpacing: 16,
                columns: const [
                  DataColumn(label: Text('原料编号', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700))),
                  DataColumn(label: Text('采购数量', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700))),
                  DataColumn(label: Text('单位', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700))),
                  DataColumn(label: Text('参考单价', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700))),
                ],
                rows: [
                  for (final it in items)
                    DataRow(cells: [
                      DataCell(Text('#${v21Int(it['materialId'])}', style: const TextStyle(fontSize: 12))),
                      DataCell(Text('${it['qty'] ?? '-'}', style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w600))),
                      DataCell(Text(v21Str(it['unit'], '默认'), style: const TextStyle(fontSize: 12))),
                      DataCell(Text(it['price'] == null ? '按系统价' : '¥${it['price']}', style: const TextStyle(fontSize: 12))),
                    ]),
                ],
              ),
            ),
          ),
        ],
      ],
    );
  }

  Widget _kvCard(
    BuildContext context,
    String title,
    List<(String, String)> rows,
  ) {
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
            child: Text(
              title,
              style: TextStyle(
                fontSize: 12.5,
                fontWeight: FontWeight.w700,
                color: context.v21Ink,
              ),
            ),
          ),
          for (var i = 0; i < rows.length; i++)
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
              decoration: BoxDecoration(
                border: i == 0
                    ? null
                    : Border(top: BorderSide(color: context.v21Border)),
              ),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  SizedBox(
                    width: 118,
                    child: Text(
                      rows[i].$1,
                      style: TextStyle(fontSize: 12, color: context.v21Ink3),
                    ),
                  ),
                  Expanded(
                    child: Text(
                      rows[i].$2,
                      style: TextStyle(
                        fontSize: 12.5,
                        fontWeight: FontWeight.w600,
                        color: context.v21Ink,
                      ),
                    ),
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }

  static String _joinStringList(Object? raw, String emptyFallback) {
    if (raw is List && raw.isNotEmpty) {
      final parts = raw
          .map((e) => '${e ?? ''}'.trim())
          .where((s) => s.isNotEmpty)
          .toList(growable: false);
      if (parts.isNotEmpty) return parts.join('、');
    }
    return emptyFallback;
  }
}
