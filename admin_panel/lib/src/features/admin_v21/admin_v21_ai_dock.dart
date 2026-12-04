import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../core/admin_api_client.dart';
import '../saas_workspace/data/merchant_operations_repository.dart';
import '../saas_workspace/data/saas_workspace_repository.dart';
import '../saas_workspace/presentation/merchant_operations_page.dart';
import 'admin_v21_theme.dart';
import 'ai_file_exporter.dart';
import 'ai_rich_message_view.dart';
import 'ai_write_confirmation_dialog.dart';

/// 常驻最右侧的「AI 经营助手」独立停靠面板（默认展开 380px，可一键切换 540px 宽屏表格视图，支持收起为 0px）。
/// 直连后端 `/api/saas/v1/ai/*` 与 `/api/saas/v1/operations/*`，支持结构化 KPI 卡片、数据表格、
/// ReAct 推理轨迹折叠展示以及 Excel(.xlsx) / CSV / JSON 多格式文件生成与一键原生打开。
class AdminV21AiDock extends StatefulWidget {
  const AdminV21AiDock({
    super.key,
    required this.client,
    required this.currentDomainTitle,
    required this.onCollapse,
    this.isWide = false,
    this.onToggleWide,
    this.pendingPrompt,
    this.pendingPromptSeq = 0,
    this.onPendingPromptConsumed,
  });

  final AdminApiClient client;
  final String currentDomainTitle;
  final VoidCallback onCollapse;
  final bool isWide;
  final VoidCallback? onToggleWide;
  final String? pendingPrompt;
  final int pendingPromptSeq;
  final VoidCallback? onPendingPromptConsumed;

  @override
  State<AdminV21AiDock> createState() => _AdminV21AiDockState();
}

class _AdminV21AiDockState extends State<AdminV21AiDock> {
  final TextEditingController _inputCtrl = TextEditingController();
  final ScrollController _scrollCtrl = ScrollController();
  final ScrollController _quickChipScrollCtrl = ScrollController();
  late final FocusNode _inputFocusNode;

  late SaasWorkspaceRepository _workspaceRepo;
  MerchantOperationsRepository? _opsRepo;
  int? _saasStoreId;
  String _storeLabel = '未绑定 SaaS 门店';
  String? _conversationId;

  bool _loading = true;
  bool _sending = false;
  bool _actingProposal = false;
  String? _error;
  String? _authoritativeFailure;

  final List<AiChatMessage> _messages = [];
  final List<Map<String, dynamic>> _liveThinkingSteps = [];
  List<Map<String, dynamic>> _pendingProposals = const [];
  int _seq = 0;
  int _lastConsumedPromptSeq = 0;

  void _upsertLiveThinkingStep(Map<String, dynamic> ev) {
    if (!mounted) return;
    final key = v21Str(ev['key']);
    setState(() {
      if (key.isNotEmpty && key != 'init') {
        _liveThinkingSteps.removeWhere((e) => v21Str(e['key']) == 'init');
      }
      final idx = key.isEmpty
          ? -1
          : _liveThinkingSteps.indexWhere((e) => v21Str(e['key']) == key);
      if (idx >= 0) {
        _liveThinkingSteps[idx] = ev;
      } else {
        _liveThinkingSteps.add(ev);
      }
    });
    _scrollToBottom();
  }

  void _consumePendingPromptIfReady() {
    final prompt = widget.pendingPrompt?.trim();
    if (prompt == null || prompt.isEmpty) return;
    if (widget.pendingPromptSeq <= _lastConsumedPromptSeq) return;
    if (_loading || _sending || _opsRepo == null) return;
    _lastConsumedPromptSeq = widget.pendingPromptSeq;
    widget.onPendingPromptConsumed?.call();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) _send(prompt);
    });
  }

  @override
  void initState() {
    super.initState();
    _inputFocusNode = FocusNode(onKeyEvent: _handleComposerKeyEvent);
    _inputFocusNode.addListener(_handleComposerUiRebuild);
    _inputCtrl.addListener(_handleComposerUiRebuild);
    _workspaceRepo = SaasWorkspaceRepository(widget.client);
    _bootstrap();
  }

  void _handleComposerUiRebuild() {
    if (mounted) setState(() {});
  }

  KeyEventResult _handleComposerKeyEvent(FocusNode node, KeyEvent event) {
    if (event is! KeyDownEvent && event is! KeyRepeatEvent) {
      return KeyEventResult.ignored;
    }
    final isEnter = event.logicalKey == LogicalKeyboardKey.enter ||
        event.logicalKey == LogicalKeyboardKey.numpadEnter;
    if (!isEnter) return KeyEventResult.ignored;
    if (HardwareKeyboard.instance.isShiftPressed) {
      return KeyEventResult.ignored;
    }
    if (!_sending && _inputCtrl.text.trim().isNotEmpty) {
      _send();
    }
    return KeyEventResult.handled;
  }

  @override
  void didUpdateWidget(covariant AdminV21AiDock oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.client.shopId != widget.client.shopId ||
        oldWidget.client.token != widget.client.token) {
      _workspaceRepo = SaasWorkspaceRepository(widget.client);
      _opsRepo = null;
      _saasStoreId = null;
      _conversationId = null;
      _pendingProposals = const [];
      _authoritativeFailure = null;
      _error = null;
      _messages.clear();
      _bootstrap();
    } else if (oldWidget.pendingPromptSeq != widget.pendingPromptSeq) {
      _consumePendingPromptIfReady();
    }
  }

  @override
  void dispose() {
    _inputFocusNode.removeListener(_handleComposerUiRebuild);
    _inputCtrl.removeListener(_handleComposerUiRebuild);
    _inputFocusNode.dispose();
    _inputCtrl.dispose();
    _scrollCtrl.dispose();
    _quickChipScrollCtrl.dispose();
    super.dispose();
  }

  String _nextKey(String prefix) {
    _seq += 1;
    return '$prefix-${_saasStoreId ?? 0}-${DateTime.now().millisecondsSinceEpoch}-$_seq';
  }

  Future<void> _bootstrap() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final raw = await _workspaceRepo.loadMyStores();
      final stores = v21List(raw['stores'] ?? raw);
      if (stores.isEmpty) {
        if (!mounted) return;
        setState(() {
          _loading = false;
          _messages.clear();
          _messages.add(AiChatMessage(
            id: _nextKey('msg'),
            fromUser: false,
            meta: 'AI 经营助手 · 就绪',
            text: '当前账号尚未初始化 SaaS 门店上下文，点击右上角「打开完整工作台」可快速绑定授权门店。',
            timestamp: DateTime.now(),
          ));
        });
        return;
      }
      final activeShopId = widget.client.shopId;
      Map<String, dynamic>? selectedStore;
      if (activeShopId != null && activeShopId > 0) {
        for (final s in stores) {
          final legacyId = v21Int(
            s['legacyShopId'] ?? s['posShopId'] ?? s['shopId'],
          );
          if (legacyId == activeShopId) {
            selectedStore = s;
            break;
          }
        }
        if (selectedStore == null) {
          if (!mounted) return;
          setState(() {
            _loading = false;
            _opsRepo = null;
            _saasStoreId = null;
            _storeLabel = '门店 #$activeShopId 未绑定 SaaS';
            _messages.clear();
            _messages.add(AiChatMessage(
              id: _nextKey('msg'),
              fromUser: false,
              meta: '单门店隔离保护',
              text: '当前选中的 POS 门店（#$activeShopId）尚未绑定对应的 SaaS 门店；为严格防止跨店数据混合，已阻断回退读取其他门店数据。请先在 SaaS 工作台完成该门店绑定。',
              timestamp: DateTime.now(),
            ));
          });
          return;
        }
      } else {
        selectedStore = stores.first;
      }
      final sid = v21Int(
        selectedStore['saasStoreId'] ??
            selectedStore['id'] ??
            selectedStore['storeId'],
      );
      final matchedLegacyId = v21Int(
        selectedStore['legacyShopId'] ??
            selectedStore['posShopId'] ??
            selectedStore['shopId'],
      );
      if (sid <= 0) {
        if (!mounted) return;
        setState(() {
          _loading = false;
          _error = '当前门店缺少有效的 SaaS 门店编号，请点击重试或前往门店工作台核对绑定。';
        });
        return;
      }
      final sname = v21Str(
        selectedStore['name'] ?? selectedStore['storeName'],
        '门店 #$sid',
      );
      final ops = MerchantOperationsRepository(
        widget.client,
        sid,
        legacyShopId: matchedLegacyId > 0 ? matchedLegacyId : activeShopId,
      );
      String? convId;
      try {
        final conv = await ops.startConversation();
        convId = v21Str(
          conv['conversationId'] ??
              (conv['conversation'] is Map
                  ? (conv['conversation'] as Map)['id']
                  : null),
        );
      } catch (_) {}
      List<Map<String, dynamic>> props = const [];
      try {
        props = await ops.proposals();
      } catch (_) {}

      if (!mounted) return;
      setState(() {
        _saasStoreId = sid;
        _storeLabel = sname;
        _opsRepo = ops;
        _conversationId = convId;
        _pendingProposals = props
            .where((p) => v21Str(p['status']).toUpperCase() == 'PENDING')
            .toList(growable: false);
        _loading = false;
        if (_messages.isEmpty) {
          _messages.add(AiChatMessage(
            id: _nextKey('msg'),
            fromUser: false,
            meta: 'AI 经营助手 · $sname（单店隔离）',
            text: '您好！当前已严格绑定单门店「$sname」，我可以帮您完成全维度经营分析与参谋决策：\n'
                '- 智能备货与预算：如「今天预算买多少，要怎么备货」「查一下当前原料库存与低库存预警」\n'
                '- 营业与实时现场：如「近7天热销菜排行」「查看当前桌台占用与时段客流」\n'
                '- 菜品配餐画像：如「帮我给未配置画像的菜品批量初始化 AI 配餐画像」\n'
                '- 天气商圈与营销：如「结合近期天气和周边写字楼写一份营销方案」「把本月热销菜导出 Excel」',
            timestamp: DateTime.now(),
          ));
        }
      });
      _consumePendingPromptIfReady();
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _error = e.toString();
      });
    }
  }

  bool _wantsExcelExport(String text) {
    final lower = text.toLowerCase();
    return lower.contains('excel') ||
        lower.contains('xlsx') ||
        text.contains('表格文件') ||
        text.contains('导出表格');
  }

  bool _wantsCsvExport(String text) => text.toLowerCase().contains('csv');

  bool _isPurePreviousExportIntent(String text) {
    final t = text.trim();
    if (!_wantsExcelExport(t) && !_wantsCsvExport(t)) return false;
    return t == '导出上次数据为Excel' ||
        t == '导出Excel' ||
        t == '导出excel' ||
        t == '导出CSV' ||
        t == '导出csv' ||
        t.contains('上次') ||
        t.contains('刚才') ||
        t.contains('上面的') ||
        t.length <= 10;
  }

  AiTableData? _findLatestTable() {
    for (var i = _messages.length - 1; i >= 0; i--) {
      final t = _messages[i].resolvePrimaryTable();
      if (t != null && !t.isEmpty) return t;
    }
    return null;
  }

  Future<void> _clearConversation() async {
    if (_sending) return;
    setState(() {
      _messages.clear();
      _liveThinkingSteps.clear();
      _conversationId = null;
      _error = null;
      _authoritativeFailure = null;
    });
    final ops = _opsRepo;
    if (ops != null) {
      try {
        final fresh = await ops.startConversation();
        final freshId = v21Str(
          fresh['conversationId'] ??
              (fresh['conversation'] is Map
                  ? (fresh['conversation'] as Map)['id']
                  : null),
        );
        if (mounted && freshId.isNotEmpty) {
          setState(() => _conversationId = freshId);
        }
      } catch (_) {}
    }
    if (!mounted) return;
    setState(() {
      _messages.add(AiChatMessage(
        id: _nextKey('msg'),
        fromUser: false,
        meta: 'AI 经营助手 · 全新会话',
        text: '已清空对话记录与服务端上下文，开始全新会话。',
        timestamp: DateTime.now(),
      ));
    });
  }

  Future<void> _send([String? preset]) async {
    final text = (preset ?? _inputCtrl.text).trim();
    if (text.isEmpty || _sending) return;
    if (preset == null) _inputCtrl.clear();

    setState(() {
      _sending = true;
      _authoritativeFailure = null;
      _liveThinkingSteps
        ..clear()
        ..add({
          'key': 'init',
          'phase': 'thinking',
          'status': 'running',
          'title': '正在连接 AI 经营参谋并理解问题',
          'detail': '准备检索匹配的经营技能与门店实时数据',
        });
      _messages.add(AiChatMessage(
        id: _nextKey('msg'),
        fromUser: true,
        meta: '我',
        text: text,
        timestamp: DateTime.now(),
      ));
    });
    _scrollToBottom();

    // 1. 若用户直接要求把上一条结果导出为 Excel / CSV，本地零延迟直接生成真实文件卡片
    if (_isPurePreviousExportIntent(text)) {
      final latestTable = _findLatestTable();
      if (latestTable == null) {
        if (!mounted) return;
        setState(() {
          _sending = false;
          _messages.add(AiChatMessage(
            id: _nextKey('msg'),
            fromUser: false,
            meta: 'AI 经营助手 · 文件导出',
            text: '当前对话中暂无可导出的结构化数据表。请先查询营业概览、热销菜品或订单明细，再点击卡片底部「导出 Excel (.xlsx)」。',
            timestamp: DateTime.now(),
          ));
        });
        _scrollToBottom();
        return;
      }
      try {
        final att = _wantsCsvExport(text)
            ? await AiFileExporter.exportTableToCsv(latestTable)
            : await AiFileExporter.exportTableToXlsx(latestTable);
        if (!mounted) return;
        setState(() {
          _sending = false;
          _messages.add(AiChatMessage(
            id: _nextKey('msg'),
            fromUser: false,
            meta: 'AI 经营助手 · 文件已生成',
            text: '已将「${latestTable.title.replaceAll('_', ' ')}」导出为本地文件，可直接点击下方按钮打开查看：',
            timestamp: DateTime.now(),
            attachments: [att],
          ));
        });
      } catch (e) {
        if (!mounted) return;
        setState(() {
          _sending = false;
          _messages.add(AiChatMessage(
            id: _nextKey('msg'),
            fromUser: false,
            meta: 'AI 经营助手 · 导出失败',
            text: '生成文件失败：$e',
            timestamp: DateTime.now(),
          ));
        });
      }
      _scrollToBottom();
      return;
    }

    final ops = _opsRepo;
    if (ops == null) {
      setState(() {
        _sending = false;
        _messages.add(AiChatMessage(
          id: _nextKey('msg'),
          fromUser: false,
          meta: '系统提示',
          text: '尚未连接授权 SaaS 门店，请点击右上角「打开完整工作台」绑定门店。',
          timestamp: DateTime.now(),
        ));
      });
      _scrollToBottom();
      return;
    }

    try {
      // 快捷本地查询芯片
      if (text == '查看待确认提案') {
        final latestProps = await ops.proposals();
        final pending = latestProps
            .where((p) => v21Str(p['status']).toUpperCase() == 'PENDING')
            .toList(growable: false);
        final summary = pending.isEmpty
            ? '当前门店暂无待确认提案。'
            : '当前共有 **${pending.length}** 条待人工确认提案：${pending.map((p) => '「${_friendlyActionName(v21Str(p['actionId']))}」').join('、')}，可在下方卡片直接确认或拒绝。';
        if (!mounted) return;
        setState(() {
          _pendingProposals = pending;
          _liveThinkingSteps.clear();
          _messages.add(AiChatMessage(
            id: _nextKey('msg'),
            fromUser: false,
            meta: 'AI 经营助手 · 提案列表',
            text: summary,
            timestamp: DateTime.now(),
          ));
          _sending = false;
        });
        _scrollToBottom();
        return;
      }
      if (text == '检查门店可用能力') {
        final capRes = await ops.capabilities();
        final status = v21Str(capRes['status'], 'UNAVAILABLE');
        final modelStatus = v21Str(capRes['modelStatus'], 'UNAVAILABLE');
        final caps = v21List(capRes['capabilities']);
        final rows = <String>[
          '| 能力名称 | 类型 | 功能说明 |',
          '| --- | --- | --- |',
          for (final c in caps)
            '| ${_friendlyActionName(v21Str(c['actionId']))} | ${v21Str(c['risk']) == 'READ' ? '只读查询' : '受控操作'} | ${v21Str(c['description'])} |',
        ];
        final summary = status != 'SUPPORTED' || modelStatus != 'CONFIGURED'
            ? 'AI 经营助手暂未开启，请联系管理员在后台启用后再试。'
            : '当前门店已开通 **${caps.length}** 项经营助手服务：\n${rows.join('\n')}';
        if (!mounted) return;
        setState(() {
          _liveThinkingSteps.clear();
          _messages.add(AiChatMessage(
            id: _nextKey('msg'),
            fromUser: false,
            meta: 'AI 经营助手 · 门店能力目录',
            text: summary,
            timestamp: DateTime.now(),
          ));
          _sending = false;
        });
        _scrollToBottom();
        return;
      }

      Map<String, dynamic> res = await _sendViaStreamWithFallback(ops, text);
      final returnedConvId = v21Str(res['conversationId']);
      if (returnedConvId.isNotEmpty) {
        _conversationId = returnedConvId;
      }

      final status = v21Str(res['status'], 'UNAVAILABLE').toUpperCase();
      final actionId = v21Str(res['actionId']);
      final readOnly = res['readOnly'] == true;
      final readResult = res['readResult'] is Map
          ? Map<String, dynamic>.from(res['readResult'] as Map)
          : null;
      final reactSteps = v21List(res['reactSteps']);
      final reactMaxSteps =
          res['reactMaxSteps'] is num ? (res['reactMaxSteps'] as num).toInt() : null;
      final serverThinkingSteps = v21List(res['thinkingSteps']);
      final effectiveThinkingSteps = serverThinkingSteps.isNotEmpty
          ? serverThinkingSteps
          : _liveThinkingSteps
              .where((s) => v21Str(s['key']) != 'init')
              .map((s) => {
                    ...s,
                    'status': s['status'] == 'error' ? 'error' : 'completed',
                  })
              .toList(growable: false);

      String replyText = AiRichMessageView.sanitizeDisplayText(
        v21Str(
          res['reply'] ??
              res['assistantText'] ??
              res['summary'] ??
              res['message'] ??
              res['reason'],
        ),
      );

      Map<String, dynamic>? createdProposalForPopup;
      final proposalRisk = v21Str(res['risk'], 'MEDIUM');
      if (status == 'SUPPORTED' &&
          !readOnly &&
          actionId.isNotEmpty &&
          res['arguments'] is Map) {
        try {
          final args = Map<String, Object?>.from(res['arguments'] as Map);
          final created = await ops.createProposal(
            actionId: actionId,
            expectedCapabilityVersion:
                res['version'] is num ? (res['version'] as num).toInt() : null,
            arguments: args,
            idempotencyKey: _nextKey('prop'),
          );
          createdProposalForPopup = created;
          final propId = v21Str(created['id']);
          final shortId = propId.length > 8 ? propId.substring(0, 8) : propId;
          final actionLabel = _friendlyActionName(actionId);
          replyText = replyText.isNotEmpty
              ? '$replyText\n\n已为您弹出「$actionLabel」写入确认窗口（提案编号 #$shortId），请核对明细并点击「确认写入数据库」。'
              : '已为您准备好「$actionLabel」写入提案（编号 #$shortId，当前尚未写入数据库），请在弹出的确认窗口中核对明细并点击「确认写入数据库」。';
        } catch (propErr) {
          final actionLabel = _friendlyActionName(actionId);
          replyText = replyText.isNotEmpty
              ? '$replyText\n\n【接口执行核验：未执行写入】创建「$actionLabel」写入提案未通过服务端校验：$propErr'
              : '【接口执行核验：未执行写入】创建「$actionLabel」写入提案未通过服务端校验：$propErr';
        }
      } else if (replyText.isEmpty) {
        if (status == 'UNAVAILABLE') {
          replyText = 'AI 经营助手暂未开启或服务繁忙，请稍后再试或联系管理员检查配置。';
        } else if (status == 'NEEDS_INPUT') {
          replyText = '请补充更具体的信息（如查询日期、菜品名称、金额或数量），以便为您准确查询或办理。';
        } else if (status == 'NOT_FOUND') {
          replyText = '暂不支持该项指令，您可以尝试查询营业概览、热销菜品、日结平账、订单或库存情况。';
        } else if (status == 'DENIED') {
          replyText = '当前账号或门店套餐暂未开通该功能，请联系管理员确认套餐与权限。';
        } else {
          replyText = '已为您处理完成。';
        }
      }

      // 若用户指令本身包含「导出 Excel / CSV」，自动将本次结构化查询结果生成真实文件并挂到卡片上
      final autoAttachments = <AiFileAttachment>[];
      final candidateMsg = AiChatMessage(
        id: _nextKey('msg'),
        fromUser: false,
        meta: reactSteps.length > 1
            ? 'AI 经营助手 · 综合经营方案'
            : _metaLabelForAction(actionId),
        text: replyText,
        timestamp: DateTime.now(),
        actionId: actionId.isNotEmpty ? actionId : null,
        readResult: readResult,
        reactSteps: reactSteps,
        reactMaxSteps: reactMaxSteps,
        thinkingSteps: effectiveThinkingSteps,
      );
      if (_wantsExcelExport(text) || _wantsCsvExport(text)) {
        final tbl = candidateMsg.resolvePrimaryTable();
        if (tbl != null && !tbl.isEmpty) {
          try {
            final att = _wantsCsvExport(text)
                ? await AiFileExporter.exportTableToCsv(tbl)
                : await AiFileExporter.exportTableToXlsx(tbl);
            autoAttachments.add(att);
          } catch (_) {}
        }
      }

      List<Map<String, dynamic>> latestProps = _pendingProposals;
      try {
        latestProps = await ops.proposals();
      } catch (_) {}
      if (!mounted) return;
      setState(() {
        _messages.add(
          autoAttachments.isEmpty
              ? candidateMsg
              : candidateMsg.copyWith(attachments: autoAttachments),
        );
        _pendingProposals = latestProps
            .where((p) => v21Str(p['status']).toUpperCase() == 'PENDING')
            .toList(growable: false);
        _liveThinkingSteps.clear();
        _sending = false;
      });
      _scrollToBottom();
      if (createdProposalForPopup != null && mounted) {
        final popupProposal = createdProposalForPopup;
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (mounted) {
            _openWriteConfirmationDialog(popupProposal, risk: proposalRisk);
          }
        });
      }
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _liveThinkingSteps.clear();
        _sending = false;
        _authoritativeFailure = '服务端返回拒绝或异常：$e';
        _messages.add(AiChatMessage(
          id: _nextKey('msg'),
          fromUser: false,
          meta: '服务端回读',
          text: '本次请求未通过服务端校验：$e',
          timestamp: DateTime.now(),
        ));
      });
      _scrollToBottom();
    }
  }

  Future<Map<String, dynamic>> _sendViaStreamWithFallback(
    MerchantOperationsRepository ops,
    String text,
  ) async {
    if (_conversationId == null || _conversationId!.isEmpty) {
      try {
        final freshConv = await ops.startConversation();
        final freshId = v21Str(
          freshConv['conversationId'] ??
              (freshConv['conversation'] is Map
                  ? (freshConv['conversation'] as Map)['id']
                  : null),
        );
        if (freshId.isNotEmpty) {
          _conversationId = freshId;
        }
      } catch (_) {}
    }

    if (_conversationId != null && _conversationId!.isNotEmpty) {
      try {
        return await ops.sendMessageStream(
          _conversationId!,
          text,
          onProgress: _upsertLiveThinkingStep,
        );
      } on ApiException catch (convErr) {
        if (convErr.statusCode == 404 ||
            convErr.statusCode == 410 ||
            convErr.statusCode == 409) {
          try {
            final freshConv = await ops.startConversation();
            final freshId = v21Str(
              freshConv['conversationId'] ??
                  (freshConv['conversation'] is Map
                      ? (freshConv['conversation'] as Map)['id']
                      : null),
            );
            _conversationId = freshId.isNotEmpty ? freshId : null;
            if (_conversationId != null) {
              return await ops.sendMessageStream(
                _conversationId!,
                text,
                onProgress: _upsertLiveThinkingStep,
              );
            }
            return await ops.resolveStream(
              text,
              onProgress: _upsertLiveThinkingStep,
            );
          } catch (_) {
            _conversationId = null;
            return await ops.resolve(text);
          }
        }
        rethrow;
      } catch (_) {
        // 若网关暂不支持 SSE 流式连接，自动降级为标准同步接口，确保回复不中断
        return await ops.sendMessage(_conversationId!, text);
      }
    }

    try {
      return await ops.resolveStream(
        text,
        onProgress: _upsertLiveThinkingStep,
      );
    } on ApiException {
      rethrow;
    } catch (_) {
      return await ops.resolve(text);
    }
  }

  String _friendlyActionName(String actionId) {
    switch (actionId) {
      case 'report.overview.read':
        return '营业概览查询';
      case 'report.topDishes.read':
        return '热销菜品排行';
      case 'order.recent.read':
        return '近期订单明细';
      case 'daily.close.read':
        return '日结核查';
      case 'dish.catalog.search':
        return '门店菜品目录';
      case 'dish.aiProfile.read':
        return '菜品配餐画像查询';
      case 'dish.aiProfile.batchSet':
        return '批量更新菜品配餐画像';
      case 'inventory.stock.read':
        return '原料库存查询';
      case 'prep.forecast.read':
        return '智能备货预测';
      case 'weather.forecast.read':
        return '实时天气预报';
      case 'map.poi.search':
        return '周边商圈检索';
      case 'member.summary.read':
        return '会员与优惠券概况';
      case 'table.live.read':
        return '实时桌台客流';
      case 'store.profile.read':
        return '门店基础配置';
      case 'skill.load.read':
        return '经营技能指南';
      case 'purchase.create':
        return '创建采购入库单';
      case 'expense.create':
        return '登记经营费用';
      case 'product.price.update':
        return '菜品价格调整';
      case 'payment.channel.update':
        return '支付通道调整';
      case 'inventory.adjustDishStock':
        return '菜品库存调整';
      case 'staff.scheduleShift':
        return '员工排班调整';
      case 'marketing.createDraft':
        return '创建营销活动草稿';
      default:
        return actionId.isEmpty ? '经营操作' : actionId;
    }
  }

  String _metaLabelForAction(String actionId) {
    switch (actionId) {
      case 'report.overview.read':
        return 'AI 经营助手 · 营业概览';
      case 'report.topDishes.read':
        return 'AI 经营助手 · 菜品销量排行';
      case 'order.recent.read':
        return 'AI 经营助手 · 订单明细';
      case 'daily.close.read':
        return 'AI 经营助手 · 日结核查';
      case 'dish.catalog.search':
        return 'AI 经营助手 · 菜品目录';
      case 'inventory.stock.read':
        return 'AI 经营助手 · 原料库存';
      case 'prep.forecast.read':
        return 'AI 经营助手 · 智能备货预算';
      case 'weather.forecast.read':
        return 'AI 经营助手 · 实时天气预报';
      case 'map.poi.search':
        return 'AI 经营助手 · 周边商圈地图';
      case 'member.summary.read':
        return 'AI 经营助手 · 会员与优惠券';
      case 'table.live.read':
        return 'AI 经营助手 · 实时桌台与客流';
      case 'ai.general.answer':
        return 'AI 经营助手 · 参谋方案';
      default:
        return 'AI 经营助手';
    }
  }

  void _attachFileToMessage(String msgId, AiFileAttachment att) {
    final idx = _messages.indexWhere((m) => m.id == msgId);
    if (idx < 0 || !mounted) return;
    setState(() {
      final existing = _messages[idx];
      _messages[idx] = existing.copyWith(
        attachments: [...existing.attachments, att],
      );
    });
    _scrollToBottom();
  }

  Future<void> _handleExportXlsx(AiChatMessage msg, AiTableData table) async {
    try {
      final att = await AiFileExporter.exportTableToXlsx(table);
      _attachFileToMessage(msg.id, att);
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text('已生成 Excel：${att.fileName}'),
          action: SnackBarAction(
            label: '立即打开',
            onPressed: () => _handleOpenAttachment(att),
          ),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('导出 Excel 失败：$e')),
      );
    }
  }

  Future<void> _handleExportCsv(AiChatMessage msg, AiTableData table) async {
    try {
      final att = await AiFileExporter.exportTableToCsv(table);
      _attachFileToMessage(msg.id, att);
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text('已生成 CSV：${att.fileName}'),
          action: SnackBarAction(
            label: '立即打开',
            onPressed: () => _handleOpenAttachment(att),
          ),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('导出 CSV 失败：$e')),
      );
    }
  }

  Future<void> _handleExportJson(AiChatMessage msg) async {
    if (msg.readResult == null) return;
    try {
      final att = await AiFileExporter.exportJsonFile(
        title: msg.actionId ?? 'ai_result',
        data: msg.readResult!,
      );
      _attachFileToMessage(msg.id, att);
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已生成 JSON：${att.fileName}')),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('导出 JSON 失败：$e')),
      );
    }
  }

  Future<void> _handleOpenAttachment(AiFileAttachment att) async {
    final err = await AiFileExporter.openFile(att.filePath);
    if (err != null && mounted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('打开文件失败：$err')),
      );
    }
  }

  Future<void> _handleRevealAttachment(AiFileAttachment att) async {
    await AiFileExporter.revealInFolder(att.filePath);
  }

  Future<void> _openWriteConfirmationDialog(
    Map<String, dynamic> proposal, {
    String risk = 'MEDIUM',
  }) async {
    final ops = _opsRepo;
    if (ops == null || !mounted) return;
    final actionId = v21Str(proposal['actionId']);
    final actionLabel = _friendlyActionName(actionId);

    final outcome = await showDialog<Map<String, dynamic>>(
      context: context,
      barrierDismissible: false,
      builder: (_) => AiWriteConfirmationDialog(
        initialProposal: proposal,
        storeLabel: _storeLabel,
        actionLabel: actionLabel,
        risk: risk,
        onLoadPreview: (id) => ops.proposal(id),
        onConfirm: (preview) async {
          final id = v21Str(preview['id']);
          final version = v21Int(preview['version'], 1);
          final digest = v21Str(preview['confirmationDigest']);
          final proof = v21Str(preview['confirmationProof']);
          return ops.confirm(
            id: id,
            version: version,
            idempotencyKey: _nextKey('approve'),
            confirmationDigest: digest,
            confirmationProof: proof,
          );
        },
        onReject: (preview) async {
          final id = v21Str(preview['id']);
          final version = v21Int(preview['version'], 1);
          return ops.reject(
            id: id,
            version: version,
            idempotencyKey: _nextKey('reject'),
          );
        },
      ),
    );

    if (!mounted || outcome == null) return;
    final decision = v21Str(outcome['decision']);
    final finalProp = outcome['proposal'] is Map
        ? Map<String, dynamic>.from(outcome['proposal'] as Map)
        : proposal;

    List<Map<String, dynamic>> props = _pendingProposals;
    try {
      props = await ops.proposals();
    } catch (_) {}

    final finalStatus = v21Str(finalProp['status'], 'UNKNOWN').toUpperCase();
    final receiptText = _formatProposalOutcomeMessage(
      actionId: actionId,
      actionLabel: actionLabel,
      decision: decision,
      finalStatus: finalStatus,
      proposal: finalProp,
    );

    if (!mounted) return;
    setState(() {
      _pendingProposals = props
          .where((p) => v21Str(p['status']).toUpperCase() == 'PENDING')
          .toList(growable: false);
      _authoritativeFailure = (decision == 'APPROVED' &&
              finalStatus != 'EXECUTED' &&
              finalStatus != 'COMPLETED')
          ? '权威回读状态为 $finalStatus（未执行成功）'
          : null;
      _messages.add(AiChatMessage(
        id: _nextKey('msg'),
        fromUser: false,
        meta: decision == 'APPROVED'
            ? 'AI 经营助手 · 写入执行回执'
            : 'AI 经营助手 · 提案已取消',
        text: receiptText,
        timestamp: DateTime.now(),
      ));
    });
    _scrollToBottom();
  }

  String _formatProposalOutcomeMessage({
    required String actionId,
    required String actionLabel,
    required String decision,
    required String finalStatus,
    required Map<String, dynamic> proposal,
  }) {
    final propId = v21Str(proposal['id']);
    final shortId = propId.length > 8 ? propId.substring(0, 8) : propId;
    if (decision == 'REJECTED') {
      return '【接口执行核验：未执行写入】您已拒绝「$actionLabel」写入提案（编号 #$shortId），数据库未做任何修改。';
    }
    if (finalStatus != 'EXECUTED' && finalStatus != 'COMPLETED') {
      return '【后端写入失败回执】「$actionLabel」提案（#$shortId）最终状态为 $finalStatus，数据库未生效。';
    }
    final rb = proposal['readback'] is Map
        ? Map<String, dynamic>.from(proposal['readback'] as Map)
        : const <String, dynamic>{};
    if (actionId == 'dish.aiProfile.batchSet') {
      final applied = v21Int(rb['appliedCount']);
      final shopId = v21Str(rb['shopId'], '-');
      final labelsRaw = rb['dishLabels'];
      final labels = labelsRaw is List
          ? labelsRaw.map((e) => '$e').where((s) => s.isNotEmpty).take(12).toList()
          : const <String>[];
      final detail = labels.isNotEmpty ? '，涉及菜品：${labels.join('、')}' : '';
      return '【后端真实执行回执】「$actionLabel」已确认落库：接口返回成功，实际写入 $applied 条菜品画像（门店 #$shopId）$detail。如门店仍有未配置菜品，可回复「继续配置下一批」继续分批处理。';
    }
    if (actionId == 'product.price.update') {
      return '【后端真实执行回执】「$actionLabel」已确认落库：菜品 #${v21Int(rb['dishId'])} 最新价格 ${v21FenYuan(rb['priceFen'])}（门店 #${v21Str(rb['shopId'], '-')}）。';
    }
    if (actionId == 'inventory.adjustDishStock') {
      return '【后端真实执行回执】「$actionLabel」已确认落库：菜品 #${v21Int(rb['dishId'])} 库存由 ${v21Int(rb['beforeStock'])} 变更为 ${v21Int(rb['afterStock'])}（流水 #${v21Int(rb['stockLogId'])}）。';
    }
    if (actionId == 'expense.create') {
      return '【后端真实执行回执】「$actionLabel」已确认落库：费用单 #${v21Int(rb['expenseId'])}，金额 ${v21FenYuan(rb['amountFen'])}（日期 ${v21Str(rb['businessDate'])}）。';
    }
    if (actionId == 'purchase.create') {
      return '【后端真实执行回执】「$actionLabel」已确认落库：采购单 #${v21Int(rb['purchaseId'])} 已生成（状态：待审核）。';
    }
    if (actionId == 'marketing.createDraft') {
      return '【后端真实执行回执】「$actionLabel」已确认落库：营销活动「${v21Str(rb['name'])}」（#${v21Int(rb['id'])}）已保存为草稿。';
    }
    if (actionId == 'staff.scheduleShift') {
      return '【后端真实执行回执】「$actionLabel」已确认落库：成员 #${v21Int(rb['memberId'])} 岗位「${v21Str(rb['job'])}」排班已生效。';
    }
    return '【后端真实执行回执】「$actionLabel」提案（#$shortId）已通过人工确认并成功落库。';
  }

  Future<void> _decideProposal(
    Map<String, dynamic> proposal, {
    required bool approve,
  }) async {
    final ops = _opsRepo;
    if (ops == null || _actingProposal) return;
    if (approve) {
      await _openWriteConfirmationDialog(proposal);
      return;
    }
    final id = v21Str(proposal['id']);
    final version = v21Int(proposal['version'], 1);
    final actionId = v21Str(proposal['actionId']);
    setState(() {
      _actingProposal = true;
      _authoritativeFailure = null;
    });
    try {
      await ops.reject(
        id: id,
        version: version,
        idempotencyKey: _nextKey('reject'),
      );
      final readback = await ops.proposal(id);
      final finalStatus = v21Str(readback['status'], 'UNKNOWN');
      final props = await ops.proposals();
      if (!mounted) return;
      setState(() {
        _pendingProposals = props
            .where((p) => v21Str(p['status']).toUpperCase() == 'PENDING')
            .toList(growable: false);
        _messages.add(AiChatMessage(
          id: _nextKey('msg'),
          fromUser: false,
          meta: 'AI 经营助手 · 提案已取消',
          text: _formatProposalOutcomeMessage(
            actionId: actionId,
            actionLabel: _friendlyActionName(actionId),
            decision: 'REJECTED',
            finalStatus: finalStatus,
            proposal: readback,
          ),
          timestamp: DateTime.now(),
        ));
        _actingProposal = false;
      });
      _scrollToBottom();
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _actingProposal = false;
        _authoritativeFailure = '提案拒绝操作失败：$e';
      });
    }
  }

  void _openFullWorkbench() {
    showDialog<void>(
      context: context,
      builder: (ctx) => Dialog(
        insetPadding: const EdgeInsets.all(24),
        child: SizedBox(
          width: 1120,
          height: 760,
          child: Column(
            children: [
              Container(
                height: 48,
                padding: const EdgeInsets.symmetric(horizontal: 16),
                decoration: BoxDecoration(
                  border: Border(bottom: BorderSide(color: context.v21Border)),
                ),
                child: Row(
                  children: [
                    const Icon(Icons.smart_toy_outlined, size: 18),
                    const SizedBox(width: 8),
                    const Expanded(
                      child: Text(
                        'AI 经营动作助理 · 完整工作台',
                        style: TextStyle(
                            fontWeight: FontWeight.w700, fontSize: 14),
                      ),
                    ),
                    IconButton(
                      onPressed: () => Navigator.pop(ctx),
                      icon: const Icon(Icons.close, size: 18),
                    ),
                  ],
                ),
              ),
              Expanded(
                child: MerchantOperationsPage(
                  client: widget.client,
                  initialSaasStoreId: _saasStoreId,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  void _scrollToBottom() {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_scrollCtrl.hasClients) {
        _scrollCtrl.animateTo(
          _scrollCtrl.position.maxScrollExtent,
          duration: const Duration(milliseconds: 220),
          curve: Curves.easeOut,
        );
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    return Container(
      decoration: BoxDecoration(
        color: context.v21Surface,
        border: Border(left: BorderSide(color: context.v21Border)),
      ),
      child: Column(
        children: [
          // 54px Dock Header
          Container(
            height: 54,
            padding: const EdgeInsets.symmetric(horizontal: 12),
            decoration: BoxDecoration(
              border: Border(bottom: BorderSide(color: context.v21Border)),
            ),
            child: Row(
              children: [
                Container(
                  width: 28,
                  height: 28,
                  alignment: Alignment.center,
                  decoration: BoxDecoration(
                    color: context.v21Primary,
                    borderRadius: BorderRadius.circular(8),
                  ),
                  child: Icon(
                    Icons.smart_toy_outlined,
                    size: 16,
                    color: context.v21PrimaryInk,
                  ),
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: Column(
                    mainAxisAlignment: MainAxisAlignment.center,
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        'AI 经营助手',
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w700,
                          color: context.v21Ink,
                        ),
                      ),
                      Text(
                        _storeLabel,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style:
                            TextStyle(fontSize: 10.5, color: context.v21Ink3),
                      ),
                    ],
                  ),
                ),
                if (widget.onToggleWide != null)
                  IconButton(
                    tooltip: widget.isWide ? '切换标准宽度' : '展开宽屏表格视图',
                    onPressed: widget.onToggleWide,
                    icon: Icon(
                      widget.isWide
                          ? Icons.close_fullscreen_rounded
                          : Icons.open_in_full_rounded,
                      size: 15,
                    ),
                  ),
                IconButton(
                  tooltip: '清空对话与上下文',
                  onPressed: _sending ? null : _clearConversation,
                  icon: const Icon(Icons.delete_sweep_outlined, size: 17),
                ),
                IconButton(
                  tooltip: '打开完整助理工作台',
                  onPressed: _openFullWorkbench,
                  icon: const Icon(Icons.open_in_new_rounded, size: 16),
                ),
                IconButton(
                  tooltip: '收起 AI 助手',
                  onPressed: widget.onCollapse,
                  icon: const Icon(Icons.chevron_right_rounded, size: 19),
                ),
              ],
            ),
          ),
          // Context Strip
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
            decoration: BoxDecoration(
              color: context.v21Subtle,
              border: Border(bottom: BorderSide(color: context.v21Border)),
            ),
            child: Row(
              children: [
                Expanded(
                  child: Text(
                    '当前页面：${widget.currentDomainTitle}',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(fontSize: 11, color: context.v21Ink2),
                  ),
                ),
                V21Badge(
                  _pendingProposals.isEmpty
                      ? '在线就绪'
                      : '待确认 ${_pendingProposals.length}',
                  tone: _pendingProposals.isEmpty
                      ? V21Tone.ok
                      : V21Tone.warn,
                ),
              ],
            ),
          ),
          if (_authoritativeFailure != null)
            Padding(
              padding: const EdgeInsets.fromLTRB(10, 8, 10, 0),
              child: V21ErrorBanner(message: _authoritativeFailure!),
            ),
          if (_error != null)
            Padding(
              padding: const EdgeInsets.fromLTRB(10, 8, 10, 0),
              child: V21ErrorBanner(message: _error!, onRetry: _bootstrap),
            ),
          // Rich Chat Stream
          Expanded(
            child: Container(
              color: context.v21Canvas,
              child: _loading
                  ? const Center(child: CircularProgressIndicator())
                  : ListView.builder(
                      controller: _scrollCtrl,
                      padding: const EdgeInsets.fromLTRB(12, 12, 12, 14),
                      itemCount: _messages.length + (_sending ? 1 : 0),
                      itemBuilder: (ctx, i) {
                        if (_sending && i == _messages.length) {
                          return _buildThinkingCard(context);
                        }
                        return AiRichMessageView(
                          message: _messages[i],
                          onExportXlsx: _handleExportXlsx,
                          onExportCsv: _handleExportCsv,
                          onExportJson: _handleExportJson,
                          onOpenAttachment: _handleOpenAttachment,
                          onRevealAttachment: _handleRevealAttachment,
                        );
                      },
                    ),
            ),
          ),
          // Pending proposal confirmation card
          if (_pendingProposals.isNotEmpty)
            Container(
              margin: const EdgeInsets.fromLTRB(10, 6, 10, 4),
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: context.v21WarnBg,
                borderRadius: BorderRadius.circular(9),
                border: Border.all(
                  color: context.v21Warn.withValues(alpha: 0.5),
                ),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Expanded(
                        child: Text(
                          '待人工确认写入（${_pendingProposals.length} 条）· ${_friendlyActionName(v21Str(_pendingProposals.first['actionId']))}',
                          style: TextStyle(
                            fontSize: 11.5,
                            fontWeight: FontWeight.w700,
                            color: context.v21Ink,
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 6),
                  Row(
                    children: [
                      Expanded(
                        flex: 2,
                        child: FilledButton.icon(
                          onPressed: _actingProposal
                              ? null
                              : () => _openWriteConfirmationDialog(
                                    _pendingProposals.first,
                                  ),
                          icon: const Icon(Icons.fact_check_outlined, size: 15),
                          label: const Text('查看说明并确认'),
                        ),
                      ),
                      const SizedBox(width: 6),
                      Expanded(
                        child: OutlinedButton(
                          onPressed: _actingProposal
                              ? null
                              : () => _decideProposal(
                                    _pendingProposals.first,
                                    approve: false,
                                  ),
                          child: const Text('拒绝'),
                        ),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          // Modern Floating Multi-line Composer + Quick Prompt Strip
          _buildComposerSection(context),
        ],
      ),
    );
  }

  static const List<(IconData, String, String)> _quickPrompts = [
    (
      Icons.inventory_2_outlined,
      '今日备货预算',
      '你能预算今天买多少吗，要怎么备货',
    ),
    (
      Icons.wb_sunny_outlined,
      '天气营销方案',
      '结合近期天气和本店热销菜写一份营销方案',
    ),
    (
      Icons.local_fire_department_outlined,
      '热销菜排行',
      '查询近7天热销菜品排行并分析',
    ),
    (
      Icons.insights_rounded,
      '本月营业概览',
      '查询本月营业概览与实收净额',
    ),
    (
      Icons.explore_outlined,
      '周边商圈调研',
      '搜索门店周边2公里的写字楼和餐饮竞品',
    ),
    (
      Icons.table_restaurant_outlined,
      '实时桌台客流',
      '查看当前实时桌台占用与今日各时段客流',
    ),
  ];

  Widget _buildComposerSection(BuildContext context) {
    final isDark = context.isDarkV21;
    final focused = _inputFocusNode.hasFocus;
    final rawText = _inputCtrl.text;
    final trimmedLen = rawText.trim().length;
    final charLen = rawText.characters.length;
    final canSend = !_sending && trimmedLen > 0;

    final boxBg = focused
        ? context.v21Surface
        : (isDark ? const Color(0xff18181c) : const Color(0xfff8fafc));
    final boxBorderColor = focused
        ? context.v21Accent.withValues(alpha: isDark ? 0.8 : 0.65)
        : context.v21Border;

    return Container(
      padding: const EdgeInsets.fromLTRB(10, 8, 10, 10),
      decoration: BoxDecoration(
        color: context.v21Surface,
        border: Border(top: BorderSide(color: context.v21Border)),
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // 顶部可滚轮/拖拽横向快捷提问胶囊栏
          SizedBox(
            height: 28,
            child: Listener(
              onPointerSignal: (signal) {
                if (signal is PointerScrollEvent &&
                    _quickChipScrollCtrl.hasClients) {
                  final target = (_quickChipScrollCtrl.offset +
                          signal.scrollDelta.dy)
                      .clamp(
                        0.0,
                        _quickChipScrollCtrl.position.maxScrollExtent,
                      );
                  _quickChipScrollCtrl.jumpTo(target);
                }
              },
              child: ScrollConfiguration(
                behavior: ScrollConfiguration.of(context).copyWith(
                  scrollbars: false,
                  dragDevices: const {
                    PointerDeviceKind.mouse,
                    PointerDeviceKind.touch,
                    PointerDeviceKind.trackpad,
                  },
                ),
                child: ListView.separated(
                  controller: _quickChipScrollCtrl,
                  scrollDirection: Axis.horizontal,
                  itemCount: _quickPrompts.length,
                  separatorBuilder: (_, __) => const SizedBox(width: 6),
                  itemBuilder: (ctx, i) {
                    final item = _quickPrompts[i];
                    return Material(
                      color: isDark
                          ? const Color(0xff1d1d22)
                          : const Color(0xfff3f4f6),
                      borderRadius: BorderRadius.circular(999),
                      child: InkWell(
                        borderRadius: BorderRadius.circular(999),
                        onTap: _sending ? null : () => _send(item.$3),
                        child: Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 9,
                            vertical: 4,
                          ),
                          decoration: BoxDecoration(
                            borderRadius: BorderRadius.circular(999),
                            border: Border.all(
                              color: context.v21Border.withValues(alpha: 0.85),
                            ),
                          ),
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Icon(
                                item.$1,
                                size: 12.5,
                                color: context.v21Accent,
                              ),
                              const SizedBox(width: 4),
                              Text(
                                item.$2,
                                style: TextStyle(
                                  fontSize: 11,
                                  fontWeight: FontWeight.w500,
                                  color: context.v21Ink2,
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                    );
                  },
                ),
              ),
            ),
          ),
          const SizedBox(height: 8),
          // 一体化圆角自适应多行输入仓
          AnimatedContainer(
            duration: const Duration(milliseconds: 160),
            curve: Curves.easeOutCubic,
            decoration: BoxDecoration(
              color: boxBg,
              borderRadius: BorderRadius.circular(13),
              border: Border.all(
                color: boxBorderColor,
                width: focused ? 1.3 : 1.0,
              ),
              boxShadow: focused
                  ? [
                      BoxShadow(
                        color: context.v21Accent.withValues(
                          alpha: isDark ? 0.16 : 0.09,
                        ),
                        blurRadius: 12,
                        offset: const Offset(0, 3),
                      ),
                    ]
                  : const [],
            ),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                TextField(
                  controller: _inputCtrl,
                  focusNode: _inputFocusNode,
                  minLines: 1,
                  maxLines: 5,
                  maxLength: 2000,
                  keyboardType: TextInputType.multiline,
                  textInputAction: TextInputAction.newline,
                  style: TextStyle(
                    fontSize: 13,
                    height: 1.48,
                    color: context.v21Ink,
                  ),
                  buildCounter: (
                    _, {
                    required currentLength,
                    required isFocused,
                    maxLength,
                  }) =>
                      null,
                  decoration: InputDecoration(
                    hintText: '问经营数据、算今日备货预算、查天气商圈或写营销方案…',
                    hintStyle: TextStyle(
                      fontSize: 12.5,
                      color: context.v21Ink3,
                    ),
                    filled: false,
                    isDense: true,
                    contentPadding: const EdgeInsets.fromLTRB(12, 10, 12, 6),
                    border: InputBorder.none,
                    enabledBorder: InputBorder.none,
                    focusedBorder: InputBorder.none,
                    disabledBorder: InputBorder.none,
                  ),
                ),
                Padding(
                  padding: const EdgeInsets.fromLTRB(10, 2, 8, 7),
                  child: Row(
                    children: [
                      Container(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 6,
                          vertical: 2,
                        ),
                        decoration: BoxDecoration(
                          color: context.v21AccentBg.withValues(
                            alpha: isDark ? 0.55 : 0.85,
                          ),
                          borderRadius: BorderRadius.circular(5),
                        ),
                        child: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Icon(
                              Icons.shield_outlined,
                              size: 10.5,
                              color: context.v21Accent,
                            ),
                            const SizedBox(width: 3),
                            Text(
                              '单店隔离',
                              style: TextStyle(
                                fontSize: 10,
                                fontWeight: FontWeight.w600,
                                color: context.v21Accent,
                              ),
                            ),
                          ],
                        ),
                      ),
                      const SizedBox(width: 6),
                      Expanded(
                        child: Text(
                          'Enter 发送 · Shift+Enter 换行',
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(
                            fontSize: 10.5,
                            color: context.v21Ink3,
                          ),
                        ),
                      ),
                      if (charLen > 0) ...[
                        Text(
                          '$charLen/2000',
                          style: TextStyle(
                            fontSize: 10.5,
                            color: charLen > 1800
                                ? context.v21Warn
                                : context.v21Ink3,
                          ),
                        ),
                        const SizedBox(width: 4),
                        Tooltip(
                          message: '清空输入',
                          child: InkWell(
                            borderRadius: BorderRadius.circular(6),
                            onTap: _sending ? null : () => _inputCtrl.clear(),
                            child: Padding(
                              padding: const EdgeInsets.all(3),
                              child: Icon(
                                Icons.close_rounded,
                                size: 14,
                                color: context.v21Ink3,
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(width: 4),
                      ],
                      Tooltip(
                        message: _sending
                            ? '正在分析中…'
                            : (canSend ? '发送 (Enter)' : '请输入问题后发送'),
                        child: Material(
                          color: Colors.transparent,
                          child: InkWell(
                            borderRadius: BorderRadius.circular(9),
                            onTap: canSend ? () => _send() : null,
                            child: AnimatedContainer(
                              duration: const Duration(milliseconds: 150),
                              width: 30,
                              height: 30,
                              alignment: Alignment.center,
                              decoration: BoxDecoration(
                                color: canSend
                                    ? context.v21Primary
                                    : context.v21Row,
                                borderRadius: BorderRadius.circular(9),
                              ),
                              child: _sending
                                  ? SizedBox(
                                      width: 14,
                                      height: 14,
                                      child: CircularProgressIndicator(
                                        strokeWidth: 2,
                                        color: context.v21Ink2,
                                      ),
                                    )
                                  : Icon(
                                      Icons.arrow_upward_rounded,
                                      size: 17,
                                      color: canSend
                                          ? context.v21PrimaryInk
                                          : context.v21Ink3,
                                    ),
                            ),
                          ),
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

  Widget _buildThinkingCard(BuildContext context) {
    final steps = _liveThinkingSteps
        .where((s) => v21Str(s['key']) != 'connect')
        .toList(growable: false);
    final activeCount = steps.isEmpty ? 1 : steps.length;
    return Container(
      margin: const EdgeInsets.only(bottom: 12),
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(11),
        border: Border.all(
          color: context.v21Primary.withValues(alpha: 0.28),
        ),
        boxShadow: [
          BoxShadow(
            color: context.v21Primary.withValues(alpha: 0.05),
            blurRadius: 10,
            offset: const Offset(0, 2),
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 8),
            decoration: BoxDecoration(
              color: context.v21Primary.withValues(alpha: 0.07),
              borderRadius: const BorderRadius.vertical(top: Radius.circular(10)),
              border: Border(
                bottom: BorderSide(
                  color: context.v21Primary.withValues(alpha: 0.16),
                ),
              ),
            ),
            child: Row(
              children: [
                SizedBox(
                  width: 13.5,
                  height: 13.5,
                  child: CircularProgressIndicator(
                    strokeWidth: 2,
                    color: context.v21Primary,
                  ),
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    'AI 正在思考与执行',
                    style: TextStyle(
                      fontSize: 12.5,
                      fontWeight: FontWeight.w700,
                      color: context.v21Primary,
                    ),
                  ),
                ),
                V21Badge('第 $activeCount 步', tone: V21Tone.neutral),
              ],
            ),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(11, 8, 11, 10),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                if (steps.isEmpty)
                  Text(
                    '正在连接 AI 经营参谋，分析门店问题…',
                    style: TextStyle(fontSize: 12.5, color: context.v21Ink2),
                  )
                else
                  for (final step in steps) _buildLiveStepRow(context, step),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildLiveStepRow(BuildContext context, Map<String, dynamic> step) {
    final status = v21Str(step['status'], 'running');
    final phase = v21Str(step['phase'], 'thinking');
    final title = v21Str(step['title'], '正在处理…');
    final detail = v21Str(step['detail']);
    final isRunning = status == 'running';
    final isError = status == 'error';

    final (String tagLabel, Color tagColor) = switch (phase) {
      'skill' => ('技能', const Color(0xFF7C3AED)),
      'tool' => ('数据', const Color(0xFF2563EB)),
      'write' => ('执行', const Color(0xFF0F766E)),
      'synthesizing' => ('排版', const Color(0xFFD97706)),
      'plan' => ('规划', const Color(0xFF475569)),
      _ => ('思考', context.v21Primary),
    };

    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 4),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Padding(
            padding: const EdgeInsets.only(top: 2.5),
            child: isRunning
                ? SizedBox(
                    width: 13,
                    height: 13,
                    child: CircularProgressIndicator(
                      strokeWidth: 1.8,
                      color: tagColor,
                    ),
                  )
                : Icon(
                    isError
                        ? Icons.error_outline_rounded
                        : Icons.check_circle_rounded,
                    size: 14,
                    color: isError
                        ? context.v21Danger
                        : const Color(0xFF15803D),
                  ),
          ),
          const SizedBox(width: 7),
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 5, vertical: 1),
            decoration: BoxDecoration(
              color: tagColor.withValues(alpha: 0.12),
              borderRadius: BorderRadius.circular(4),
            ),
            child: Text(
              tagLabel,
              style: TextStyle(
                fontSize: 10,
                fontWeight: FontWeight.w700,
                color: tagColor,
              ),
            ),
          ),
          const SizedBox(width: 7),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  title,
                  style: TextStyle(
                    fontSize: 12.5,
                    fontWeight: isRunning ? FontWeight.w700 : FontWeight.w500,
                    color: isRunning ? context.v21Ink : context.v21Ink2,
                  ),
                ),
                if (detail.isNotEmpty)
                  Padding(
                    padding: const EdgeInsets.only(top: 1.5),
                    child: Text(
                      detail,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: 11,
                        color: context.v21Ink3,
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
}
