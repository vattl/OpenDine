import 'package:flutter/material.dart';

import '../../../core/admin_api_client.dart';
import '../../cashier_shell/presentation/cashier_tokens.dart';
import '../data/merchant_operations_repository.dart';
import '../data/saas_workspace_repository.dart';

/// V2.1 经营动作助理（WI-138）：
/// 严格按授权 SaaS 门店隔离运行，所有业务写入须经服务端提案预览、人工显式确认与事后权威回读。
class MerchantOperationsPage extends StatefulWidget {
  const MerchantOperationsPage({
    super.key,
    required this.client,
    this.workspaceRepository,
    this.initialSaasStoreId,
    this.terminalId = 'admin-panel',
  });

  final AdminApiClient client;
  final SaasWorkspaceRepository? workspaceRepository;
  final int? initialSaasStoreId;
  final String terminalId;

  @override
  State<MerchantOperationsPage> createState() => _MerchantOperationsPageState();
}

class _ChatBubble {
  const _ChatBubble({
    required this.role,
    required this.meta,
    required this.text,
  });

  final String role;
  final String meta;
  final String text;
}

class _MerchantOperationsPageState extends State<MerchantOperationsPage> {
  static const double _mobileBreakpoint = 820;

  late final SaasWorkspaceRepository _workspaceRepo;
  MerchantOperationsRepository? _opsRepo;

  bool _loading = true;
  bool _submitting = false;
  bool _confirming = false;
  String? _pageError;

  List<Map<String, dynamic>> _stores = const [];
  int? _selectedSaasStoreId;

  String? _conversationId;
  List<Map<String, dynamic>> _capabilities = const [];
  List<Map<String, dynamic>> _proposals = const [];
  Map<String, dynamic>? _activeProposal;
  List<Map<String, dynamic>> _tasks = const [];
  List<Map<String, dynamic>> _marketSignals = const [];

  /// UAT-03 权威服务端失败回读横幅：即使对话流含乐观文本，也强制以服务端回读状态为准。
  String? _authoritativeFailureTitle;
  String? _authoritativeFailureDetail;

  final List<_ChatBubble> _messages = [];
  final TextEditingController _commandCtrl = TextEditingController();
  final TextEditingController _terminalCtrl = TextEditingController();
  final TextEditingController _approvalTokenCtrl = TextEditingController();

  int _mobilePaneIndex = 0; // 0: 指令与对话, 1: 待确认提案
  int _rightTabIndex = 0; // 0: 待确认提案, 1: 复盘任务与工作流, 2: 授权市场信号
  int _requestSeq = 0;

  @override
  void initState() {
    super.initState();
    _workspaceRepo =
        widget.workspaceRepository ?? SaasWorkspaceRepository(widget.client);
    _terminalCtrl.text = widget.terminalId;
    _bootstrap();
  }

  @override
  void dispose() {
    _commandCtrl.dispose();
    _terminalCtrl.dispose();
    _approvalTokenCtrl.dispose();
    super.dispose();
  }

  String _nextIdempotencyKey(String prefix) {
    _requestSeq += 1;
    final store = _selectedSaasStoreId ?? 0;
    return '$prefix-s$store-${DateTime.now().millisecondsSinceEpoch}-$_requestSeq';
  }

  Future<void> _bootstrap() async {
    setState(() {
      _loading = true;
      _pageError = null;
    });
    try {
      int? resolvedStoreId = widget.initialSaasStoreId;
      List<Map<String, dynamic>> stores = const [];
      if (resolvedStoreId == null || resolvedStoreId <= 0) {
        final payload = await _workspaceRepo.loadMyStores();
        final rawStores = payload['stores'];
        if (rawStores is List) {
          stores = rawStores
              .whereType<Map>()
              .map((e) => Map<String, dynamic>.from(e))
              .toList(growable: false);
        }
        if (stores.isNotEmpty) {
          resolvedStoreId =
              (stores.first['saasStoreId'] as num?)?.toInt() ??
              (stores.first['id'] as num?)?.toInt();
        }
      } else {
        stores = [
          {'saasStoreId': resolvedStoreId, 'storeName': 'SaaS Store #$resolvedStoreId'},
        ];
      }

      if (resolvedStoreId == null || resolvedStoreId <= 0) {
        if (!mounted) return;
        setState(() {
          _stores = stores;
          _selectedSaasStoreId = null;
          _opsRepo = null;
          _loading = false;
          _pageError = '当前账号暂无已授权的 SaaS 门店，请先完成 SaaS 工作台初始化或门店授权。';
        });
        return;
      }

      _stores = stores;
      await _selectStore(resolvedStoreId);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _pageError = '加载授权门店失败：$e';
      });
    }
  }

  Future<void> _selectStore(int saasStoreId) async {
    final repo = MerchantOperationsRepository(widget.client, saasStoreId);
    setState(() {
      _selectedSaasStoreId = saasStoreId;
      _opsRepo = repo;
      _loading = true;
      _pageError = null;
      _authoritativeFailureTitle = null;
      _authoritativeFailureDetail = null;
      _conversationId = null;
      _messages.clear();
    });

    try {
      final capResp = await repo.capabilities();
      final rawCaps = capResp['items'] ?? capResp['capabilities'];
      final caps = rawCaps is List
          ? rawCaps
              .whereType<Map>()
              .map((e) => Map<String, dynamic>.from(e))
              .toList(growable: false)
          : const <Map<String, dynamic>>[];

      final proposals = await repo.proposals();
      List<Map<String, dynamic>> tasks = const [];
      List<Map<String, dynamic>> signals = const [];
      try {
        tasks = await repo.tasks();
      } catch (_) {}
      try {
        signals = await repo.marketSignals();
      } catch (_) {}

      if (!mounted) return;
      setState(() {
        _capabilities = caps;
        _proposals = proposals;
        _activeProposal = proposals.isNotEmpty ? proposals.first : null;
        _tasks = tasks;
        _marketSignals = signals;
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _pageError = '加载门店经营助理失败：$e';
      });
    }
  }

  Future<void> _refreshReadback() async {
    final repo = _opsRepo;
    if (repo == null) return;
    setState(() {
      _pageError = null;
    });
    try {
      final activeId = _activeProposal?['id']?.toString();
      if (activeId != null && activeId.isNotEmpty) {
        final fresh = await repo.proposal(activeId);
        if (!mounted) return;
        setState(() {
          _activeProposal = fresh;
          _applyAuthoritativeReadbackBanner(fresh);
        });
      }
      final list = await repo.proposals();
      if (!mounted) return;
      setState(() {
        _proposals = list;
        if (_activeProposal == null && list.isNotEmpty) {
          _activeProposal = list.first;
        }
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _authoritativeFailureTitle = '服务端权威回读失败';
        _authoritativeFailureDetail = '$e';
      });
    }
  }

  void _applyAuthoritativeReadbackBanner(
    Map<String, dynamic> proposal, {
    String? explicitError,
  }) {
    final status = (proposal['status'] ?? '').toString().toUpperCase();
    final errMsg =
        explicitError ??
        proposal['errorMessage']?.toString() ??
        proposal['failureReason']?.toString() ??
        proposal['lastError']?.toString();
    if (explicitError != null ||
        status == 'FAILED' ||
        status == 'CONFLICT' ||
        status == 'EXPIRED') {
      _authoritativeFailureTitle = '服务端权威回读：执行失败（已回滚，未写入业务单据）';
      _authoritativeFailureDetail =
          '服务端状态：$status${errMsg != null && errMsg.isNotEmpty ? ' · 原因：$errMsg' : ''}。界面严格以服务端回读为准，请重新预览提案后再确认。';
    } else if (status == 'EXECUTED' || status == 'SUCCEEDED') {
      _authoritativeFailureTitle = null;
      _authoritativeFailureDetail = null;
    }
  }

  Future<void> _sendCommand() async {
    final repo = _opsRepo;
    final text = _commandCtrl.text.trim();
    if (repo == null || text.isEmpty || _submitting) return;

    setState(() {
      _submitting = true;
      _authoritativeFailureTitle = null;
      _authoritativeFailureDetail = null;
      _messages.add(_ChatBubble(role: 'user', meta: '门店操作员', text: text));
      _commandCtrl.clear();
    });

    try {
      String? convId = _conversationId;
      if (convId == null || convId.isEmpty) {
        final started = await repo.startConversation();
        convId = started['conversationId']?.toString();
      }
      final resp = (convId != null && convId.isNotEmpty)
          ? await repo.sendMessage(convId, text)
          : await repo.resolve(text);

      final replyText =
          resp['reply']?.toString() ??
          resp['message']?.toString() ??
          '已由服务端解析指令（状态：${resp['status'] ?? 'OK'}），未执行写入。';

      Map<String, dynamic>? parsedProposal;
      if (resp['proposal'] is Map) {
        parsedProposal = Map<String, dynamic>.from(resp['proposal'] as Map);
      }

      if (!mounted) return;
      setState(() {
        _conversationId = convId;
        _messages.add(
          _ChatBubble(
            role: 'assistant',
            meta: '经营助理 · 仅生成服务端提案，未执行写入',
            text: replyText,
          ),
        );
        if (parsedProposal != null) {
          _activeProposal = parsedProposal;
          _proposals = [
            parsedProposal,
            ..._proposals.where((p) => p['id'] != parsedProposal!['id']),
          ];
          _rightTabIndex = 0;
          _mobilePaneIndex = 1;
        }
        _submitting = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _messages.add(
          _ChatBubble(
            role: 'assistant',
            meta: '服务端拒绝或解析失败',
            text: '未能生成可执行提案：$e',
          ),
        );
        _submitting = false;
      });
    }
  }

  bool _isHighRisk(Map<String, dynamic> proposal) {
    final risk = (proposal['risk'] ?? proposal['riskLevel'] ?? '')
        .toString()
        .toUpperCase();
    final actionId = (proposal['actionId'] ?? '').toString();
    return risk == 'HIGH' ||
        risk == 'CRITICAL' ||
        actionId == 'payment.channel.update' ||
        proposal['requiresStepUp'] == true;
  }

  Future<void> _confirmProposal() async {
    final repo = _opsRepo;
    final proposal = _activeProposal;
    if (repo == null || proposal == null || _confirming) return;

    final id = proposal['id']?.toString() ?? '';
    final version = (proposal['version'] as num?)?.toInt() ?? 1;
    final digest = proposal['confirmationDigest']?.toString() ?? '';
    final proof = proposal['confirmationProof']?.toString() ?? '';
    final highRisk = _isHighRisk(proposal);

    if (id.isEmpty) return;

    setState(() {
      _confirming = true;
      _authoritativeFailureTitle = null;
      _authoritativeFailureDetail = null;
    });

    try {
      final key = _nextIdempotencyKey('confirm-$id-v$version');
      final Map<String, dynamic> updated;
      if (highRisk) {
        updated = await repo.confirmWithApproval(
          id: id,
          version: version,
          idempotencyKey: key,
          confirmationDigest: digest,
          confirmationProof: proof,
          approvalToken: _approvalTokenCtrl.text.trim(),
          terminalId: _terminalCtrl.text.trim(),
        );
      } else {
        updated = await repo.confirm(
          id: id,
          version: version,
          idempotencyKey: key,
          confirmationDigest: digest,
          confirmationProof: proof,
        );
      }
      // 显式事后权威回读，不轻信中间结果。
      final readback = await repo.proposal(id);
      if (!mounted) return;
      setState(() {
        _activeProposal = readback.isNotEmpty ? readback : updated;
        _applyAuthoritativeReadbackBanner(_activeProposal!);
        _approvalTokenCtrl.clear();
        _confirming = false;
      });
    } catch (e) {
      // UAT-03：业务执行失败时强制向服务端回读真实状态并展示权威失败横幅。
      Map<String, dynamic> readback = proposal;
      try {
        readback = await repo.proposal(id);
      } catch (_) {}
      if (!mounted) return;
      setState(() {
        _activeProposal = readback;
        _applyAuthoritativeReadbackBanner(readback, explicitError: '$e');
        _confirming = false;
      });
    }
  }

  Future<void> _rejectProposal() async {
    final repo = _opsRepo;
    final proposal = _activeProposal;
    if (repo == null || proposal == null || _confirming) return;
    final id = proposal['id']?.toString() ?? '';
    final version = (proposal['version'] as num?)?.toInt() ?? 1;
    if (id.isEmpty) return;

    setState(() => _confirming = true);
    try {
      final updated = await repo.reject(
        id: id,
        version: version,
        idempotencyKey: _nextIdempotencyKey('reject-$id-v$version'),
      );
      if (!mounted) return;
      setState(() {
        _activeProposal = updated;
        _authoritativeFailureTitle = null;
        _authoritativeFailureDetail = null;
        _confirming = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _authoritativeFailureTitle = '服务端权威回读：拒绝提案失败';
        _authoritativeFailureDetail = '$e';
        _confirming = false;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).extension<CashierTokens>() ?? CashierTokens.light;
    return LayoutBuilder(
      builder: (context, constraints) {
        final isMobile = constraints.maxWidth < _mobileBreakpoint;
        return Container(
          color: t.canvas,
          child: Column(
            children: [
              _buildTopBar(t, isMobile),
              if (isMobile) _buildMobileTabs(t),
              Expanded(
                child: _loading
                    ? const Center(child: CircularProgressIndicator())
                    : _pageError != null
                    ? Center(
                        child: Padding(
                          padding: const EdgeInsets.all(24),
                          child: Text(
                            _pageError!,
                            style: TextStyle(color: t.danger, fontSize: 14),
                          ),
                        ),
                      )
                    : Padding(
                        padding: EdgeInsets.all(isMobile ? 12 : 16),
                        child: isMobile
                            ? (_mobilePaneIndex == 0
                                  ? _buildChatPanel(t)
                                  : _buildInspectorPanel(t))
                            : Row(
                                crossAxisAlignment: CrossAxisAlignment.stretch,
                                children: [
                                  Expanded(flex: 11, child: _buildChatPanel(t)),
                                  const SizedBox(width: 16),
                                  Expanded(
                                    flex: 9,
                                    child: _buildInspectorPanel(t),
                                  ),
                                ],
                              ),
                      ),
              ),
            ],
          ),
        );
      },
    );
  }

  Widget _buildTopBar(CashierTokens t, bool isMobile) {
    return Container(
      width: double.infinity,
      padding: EdgeInsets.symmetric(
        horizontal: isMobile ? 12 : 20,
        vertical: 12,
      ),
      decoration: BoxDecoration(
        color: t.surface,
        border: Border(bottom: BorderSide(color: t.border)),
      ),
      child: Wrap(
        spacing: 12,
        runSpacing: 8,
        crossAxisAlignment: WrapCrossAlignment.center,
        alignment: WrapAlignment.spaceBetween,
        children: [
          Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                '经营动作助理（V2.1）',
                style: TextStyle(
                  color: t.ink,
                  fontSize: 16,
                  fontWeight: FontWeight.w700,
                ),
              ),
              Text(
                '所有业务写入均须服务端生成提案 + 人工显式确认 + 事后回读核验',
                style: TextStyle(color: t.inkMuted, fontSize: 12),
              ),
            ],
          ),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              if (_stores.isNotEmpty)
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10),
                  decoration: BoxDecoration(
                    color: t.subtle,
                    border: Border.all(color: t.border),
                    borderRadius: BorderRadius.circular(8),
                  ),
                  child: DropdownButtonHideUnderline(
                    child: DropdownButton<int>(
                      value: _selectedSaasStoreId,
                      isDense: true,
                      items: _stores.map((s) {
                        final id =
                            (s['saasStoreId'] as num?)?.toInt() ??
                            (s['id'] as num?)?.toInt() ??
                            0;
                        final name =
                            s['storeName']?.toString() ??
                            s['name']?.toString() ??
                            'SaaS Store #$id';
                        return DropdownMenuItem<int>(
                          value: id,
                          child: Text(
                            '$name (#$id)',
                            style: TextStyle(color: t.ink, fontSize: 12),
                          ),
                        );
                      }).toList(),
                      onChanged: (next) {
                        if (next != null && next != _selectedSaasStoreId) {
                          _selectStore(next);
                        }
                      },
                    ),
                  ),
                ),
              _pill('未确认零写入', t.successBackground, t.success),
              OutlinedButton(
                onPressed: _refreshReadback,
                style: OutlinedButton.styleFrom(
                  minimumSize: const Size(0, 36),
                  side: BorderSide(color: t.border),
                  foregroundColor: t.ink,
                ),
                child: const Text('刷新服务端回读'),
              ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildMobileTabs(CashierTokens t) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      decoration: BoxDecoration(
        color: t.surface,
        border: Border(bottom: BorderSide(color: t.border)),
      ),
      child: Row(
        children: [
          Expanded(
            child: _mobileTabButton(
              t,
              label: '指令与对话',
              active: _mobilePaneIndex == 0,
              onTap: () => setState(() => _mobilePaneIndex = 0),
            ),
          ),
          const SizedBox(width: 8),
          Expanded(
            child: _mobileTabButton(
              t,
              label: '待确认提案 (${_proposals.length})',
              active: _mobilePaneIndex == 1,
              onTap: () => setState(() => _mobilePaneIndex = 1),
            ),
          ),
        ],
      ),
    );
  }

  Widget _mobileTabButton(
    CashierTokens t, {
    required String label,
    required bool active,
    required VoidCallback onTap,
  }) {
    return SizedBox(
      height: 44,
      child: ElevatedButton(
        onPressed: onTap,
        style: ElevatedButton.styleFrom(
          elevation: 0,
          backgroundColor: active ? t.btnPrimaryBg : t.subtle,
          foregroundColor: active ? t.btnPrimaryInk : t.inkSecondary,
          side: BorderSide(color: active ? t.btnPrimaryBg : t.border),
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
        ),
        child: Text(label, overflow: TextOverflow.ellipsis),
      ),
    );
  }

  Widget _buildChatPanel(CashierTokens t) {
    return Container(
      decoration: BoxDecoration(
        color: t.surface,
        border: Border.all(color: t.border),
        borderRadius: BorderRadius.circular(10),
      ),
      child: Column(
        children: [
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
            decoration: BoxDecoration(
              border: Border(bottom: BorderSide(color: t.border)),
            ),
            child: Row(
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [
                Text(
                  '自然语言指令与会话',
                  style: TextStyle(
                    color: t.ink,
                    fontSize: 14,
                    fontWeight: FontWeight.w700,
                  ),
                ),
                _pill(
                  '已注册 ${_capabilities.length} 项受控能力',
                  t.row,
                  t.inkSecondary,
                ),
              ],
            ),
          ),
          if (_capabilities.isNotEmpty)
            Container(
              width: double.infinity,
              padding: const EdgeInsets.all(12),
              decoration: BoxDecoration(
                color: t.subtle,
                border: Border(bottom: BorderSide(color: t.border)),
              ),
              child: Wrap(
                spacing: 8,
                runSpacing: 8,
                children: _capabilities.take(6).map((cap) {
                  final id = cap['actionId']?.toString() ?? '';
                  final desc = cap['description']?.toString() ?? id;
                  return ActionChip(
                    label: Text(
                      id.isNotEmpty ? id : desc,
                      style: TextStyle(color: t.ink, fontSize: 12),
                    ),
                    backgroundColor: t.surface,
                    side: BorderSide(color: t.border),
                    onPressed: () {
                      _commandCtrl.text = desc.isNotEmpty ? desc : id;
                    },
                  );
                }).toList(),
              ),
            ),
          Expanded(
            child: _messages.isEmpty
                ? Center(
                    child: Padding(
                      padding: const EdgeInsets.all(24),
                      child: Text(
                        '输入自然语言经营指令（例如调价、采购登记、费用登记、关闭收银微信），服务端将先生成待确认提案。',
                        textAlign: TextAlign.center,
                        style: TextStyle(color: t.inkMuted, fontSize: 13),
                      ),
                    ),
                  )
                : ListView.separated(
                    padding: const EdgeInsets.all(16),
                    itemCount: _messages.length,
                    separatorBuilder: (_, __) => const SizedBox(height: 10),
                    itemBuilder: (context, index) {
                      final m = _messages[index];
                      final isUser = m.role == 'user';
                      return Align(
                        alignment: isUser
                            ? Alignment.centerRight
                            : Alignment.centerLeft,
                        child: Container(
                          constraints: const BoxConstraints(maxWidth: 520),
                          padding: const EdgeInsets.all(12),
                          decoration: BoxDecoration(
                            color: isUser ? t.btnPrimaryBg : t.row,
                            borderRadius: BorderRadius.circular(10),
                            border: isUser
                                ? null
                                : Border.all(color: t.border),
                          ),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                m.meta,
                                style: TextStyle(
                                  fontSize: 11,
                                  color: isUser
                                      ? t.btnPrimaryInk.withValues(alpha: 0.75)
                                      : t.inkMuted,
                                ),
                              ),
                              const SizedBox(height: 4),
                              Text(
                                m.text,
                                style: TextStyle(
                                  fontSize: 13,
                                  color: isUser ? t.btnPrimaryInk : t.ink,
                                ),
                              ),
                            ],
                          ),
                        ),
                      );
                    },
                  ),
          ),
          Container(
            padding: const EdgeInsets.fromLTRB(12, 10, 12, 12),
            decoration: BoxDecoration(
              color: t.surface,
              border: Border(top: BorderSide(color: t.border)),
            ),
            child: Container(
              padding: const EdgeInsets.fromLTRB(12, 8, 8, 8),
              decoration: BoxDecoration(
                color: t.subtle,
                borderRadius: BorderRadius.circular(12),
                border: Border.all(color: t.border),
              ),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.end,
                children: [
                  Expanded(
                    child: TextField(
                      key: const Key('merchant-command-input'),
                      controller: _commandCtrl,
                      minLines: 1,
                      maxLines: 4,
                      textInputAction: TextInputAction.send,
                      onSubmitted: (_) => _sendCommand(),
                      style: TextStyle(fontSize: 13.5, height: 1.45, color: t.ink),
                      decoration: InputDecoration(
                        hintText: '输入单门店经营问题、备货预算或操作指令…',
                        hintStyle: TextStyle(fontSize: 13, color: t.inkMuted),
                        isDense: true,
                        filled: false,
                        contentPadding: const EdgeInsets.symmetric(vertical: 6),
                        border: InputBorder.none,
                        enabledBorder: InputBorder.none,
                        focusedBorder: InputBorder.none,
                      ),
                    ),
                  ),
                  const SizedBox(width: 8),
                  SizedBox(
                    height: 36,
                    child: ElevatedButton.icon(
                      key: const Key('merchant-command-submit'),
                      onPressed: _submitting ? null : _sendCommand,
                      icon: Icon(
                        _submitting
                            ? Icons.hourglass_top_rounded
                            : Icons.arrow_upward_rounded,
                        size: 16,
                      ),
                      label: Text(_submitting ? '分析中…' : '发送'),
                      style: ElevatedButton.styleFrom(
                        elevation: 0,
                        backgroundColor: t.btnPrimaryBg,
                        foregroundColor: t.btnPrimaryInk,
                        padding: const EdgeInsets.symmetric(horizontal: 14),
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(9),
                        ),
                      ),
                    ),
                  ),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildInspectorPanel(CashierTokens t) {
    return Container(
      decoration: BoxDecoration(
        color: t.surface,
        border: Border.all(color: t.border),
        borderRadius: BorderRadius.circular(10),
      ),
      child: Column(
        children: [
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
            decoration: BoxDecoration(
              color: t.subtle,
              border: Border(bottom: BorderSide(color: t.border)),
            ),
            child: Row(
              children: [
                _subTab(t, '待确认提案', 0),
                const SizedBox(width: 6),
                _subTab(t, '复盘任务与工作流', 1),
                const SizedBox(width: 6),
                _subTab(t, '授权市场信号', 2),
              ],
            ),
          ),
          Expanded(
            child: SingleChildScrollView(
              padding: const EdgeInsets.all(16),
              child: _rightTabIndex == 0
                  ? _buildProposalTab(t)
                  : _rightTabIndex == 1
                  ? _buildTasksTab(t)
                  : _buildMarketTab(t),
            ),
          ),
        ],
      ),
    );
  }

  Widget _subTab(CashierTokens t, String label, int index) {
    final active = _rightTabIndex == index;
    return InkWell(
      onTap: () => setState(() => _rightTabIndex = index),
      borderRadius: BorderRadius.circular(7),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
        decoration: BoxDecoration(
          color: active ? t.surface : Colors.transparent,
          border: Border.all(color: active ? t.border : Colors.transparent),
          borderRadius: BorderRadius.circular(7),
        ),
        child: Text(
          label,
          style: TextStyle(
            fontSize: 12,
            fontWeight: FontWeight.w600,
            color: active ? t.ink : t.inkSecondary,
          ),
        ),
      ),
    );
  }

  Widget _buildProposalTab(CashierTokens t) {
    final proposal = _activeProposal;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (_authoritativeFailureTitle != null)
          Container(
            key: const Key('uat03-authoritative-failure-banner'),
            margin: const EdgeInsets.only(bottom: 12),
            padding: const EdgeInsets.all(12),
            decoration: BoxDecoration(
              color: t.dangerBackground,
              border: Border.all(color: t.danger),
              borderRadius: BorderRadius.circular(8),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  _authoritativeFailureTitle!,
                  style: TextStyle(
                    color: t.danger,
                    fontWeight: FontWeight.w700,
                    fontSize: 13,
                  ),
                ),
                if (_authoritativeFailureDetail != null) ...[
                  const SizedBox(height: 4),
                  Text(
                    _authoritativeFailureDetail!,
                    style: TextStyle(color: t.ink, fontSize: 12),
                  ),
                ],
              ],
            ),
          ),
        if (proposal == null)
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 32),
            child: Text(
              '当前门店暂无待确认提案。请在左侧发送经营指令以生成服务端预览提案。',
              textAlign: TextAlign.center,
              style: TextStyle(color: t.inkMuted, fontSize: 13),
            ),
          )
        else
          _buildProposalCard(t, proposal),
      ],
    );
  }

  Widget _buildProposalCard(CashierTokens t, Map<String, dynamic> proposal) {
    final id = proposal['id']?.toString() ?? '-';
    final actionId = proposal['actionId']?.toString() ?? '-';
    final version = proposal['version']?.toString() ?? '1';
    final status = (proposal['status'] ?? 'PENDING').toString().toUpperCase();
    final digest = proposal['confirmationDigest']?.toString() ?? '-';
    final highRisk = _isHighRisk(proposal);

    final statusBg = status == 'EXECUTED' || status == 'SUCCEEDED'
        ? t.successBackground
        : (status == 'FAILED' || highRisk ? t.dangerBackground : t.warningBackground);
    final statusFg = status == 'EXECUTED' || status == 'SUCCEEDED'
        ? t.success
        : (status == 'FAILED' || highRisk ? t.danger : t.warning);

    return Container(
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: t.subtle,
        border: Border.all(color: t.border),
        borderRadius: BorderRadius.circular(10),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Wrap(
            spacing: 8,
            runSpacing: 6,
            alignment: WrapAlignment.spaceBetween,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              Text(
                '提案 · $actionId',
                style: TextStyle(
                  color: t.ink,
                  fontSize: 14,
                  fontWeight: FontWeight.w700,
                ),
              ),
              _pill(
                '${highRisk ? 'HIGH · ' : ''}状态：$status',
                statusBg,
                statusFg,
              ),
            ],
          ),
          const SizedBox(height: 12),
          _kvRow(t, '提案编号 / 版本', '$id · v$version'),
          _kvRow(t, '授权门店作用域', 'SaaS Store #$_selectedSaasStoreId'),
          _kvRow(t, '参数预览', '${proposal['arguments'] ?? const {}}'),
          _kvRow(t, '确认摘要 SHA-256', digest),
          if (proposal['readback'] != null)
            _kvRow(t, '服务端回读结果', '${proposal['readback']}'),
          if (highRisk) ...[
            const SizedBox(height: 12),
            Container(
              key: const Key('stepup-approval-box'),
              padding: const EdgeInsets.all(12),
              decoration: BoxDecoration(
                color: t.warningBackground,
                border: Border.all(color: t.warning),
                borderRadius: BorderRadius.circular(8),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    '高风险动作二次强授权（Step-Up Approval）',
                    style: TextStyle(
                      color: t.ink,
                      fontWeight: FontWeight.w700,
                      fontSize: 12,
                    ),
                  ),
                  const SizedBox(height: 8),
                  TextField(
                    key: const Key('stepup-terminal-input'),
                    controller: _terminalCtrl,
                    decoration: const InputDecoration(
                      labelText: '终端标识 X-Terminal-Id',
                      isDense: true,
                    ),
                  ),
                  const SizedBox(height: 8),
                  TextField(
                    key: const Key('stepup-token-input'),
                    controller: _approvalTokenCtrl,
                    obscureText: true,
                    decoration: const InputDecoration(
                      labelText: '老板二次授权令牌 X-Approval-Token',
                      isDense: true,
                    ),
                  ),
                ],
              ),
            ),
          ],
          const SizedBox(height: 14),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              SizedBox(
                height: 44,
                child: ElevatedButton(
                  key: const Key('proposal-confirm-button'),
                  onPressed: _confirming ? null : _confirmProposal,
                  style: ElevatedButton.styleFrom(
                    backgroundColor: highRisk ? t.danger : t.btnPrimaryBg,
                    foregroundColor: highRisk ? Colors.white : t.btnPrimaryInk,
                  ),
                  child: Text(
                    _confirming
                        ? '执行与回读中...'
                        : (highRisk ? '二次授权确认执行' : '显式确认并执行'),
                  ),
                ),
              ),
              SizedBox(
                height: 44,
                child: OutlinedButton(
                  key: const Key('proposal-reject-button'),
                  onPressed: _confirming ? null : _rejectProposal,
                  style: OutlinedButton.styleFrom(
                    side: BorderSide(color: t.border),
                    foregroundColor: t.ink,
                  ),
                  child: const Text('拒绝提案'),
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildTasksTab(CashierTokens t) {
    if (_tasks.isEmpty) {
      return Text('当前门店暂无复盘任务。', style: TextStyle(color: t.inkMuted));
    }
    return Column(
      children: _tasks.map((task) {
        return Container(
          width: double.infinity,
          margin: const EdgeInsets.only(bottom: 10),
          padding: const EdgeInsets.all(12),
          decoration: BoxDecoration(
            color: t.subtle,
            border: Border.all(color: t.border),
            borderRadius: BorderRadius.circular(8),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                '${task['title'] ?? '复盘任务 #${task['id']}'}',
                style: TextStyle(color: t.ink, fontWeight: FontWeight.w700),
              ),
              const SizedBox(height: 4),
              Text(
                '状态：${task['status'] ?? '-'} · 截止：${task['dueDate'] ?? '-'}',
                style: TextStyle(color: t.inkSecondary, fontSize: 12),
              ),
            ],
          ),
        );
      }).toList(),
    );
  }

  Widget _buildMarketTab(CashierTokens t) {
    if (_marketSignals.isEmpty) {
      return Text('当前门店暂无已授权市场信号。', style: TextStyle(color: t.inkMuted));
    }
    return Column(
      children: _marketSignals.map((sig) {
        return Container(
          width: double.infinity,
          margin: const EdgeInsets.only(bottom: 10),
          padding: const EdgeInsets.all(12),
          decoration: BoxDecoration(
            color: t.subtle,
            border: Border.all(color: t.border),
            borderRadius: BorderRadius.circular(8),
          ),
          child: Text(
            '${sig['title'] ?? sig['signalType'] ?? '市场信号'} · ${sig['sourceName'] ?? ''}',
            style: TextStyle(color: t.ink, fontSize: 13),
          ),
        );
      }).toList(),
    );
  }

  Widget _kvRow(CashierTokens t, String label, String value) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 6),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 112,
            child: Text(
              label,
              style: TextStyle(color: t.inkMuted, fontSize: 12),
            ),
          ),
          Expanded(
            child: Text(
              value,
              style: TextStyle(
                color: t.ink,
                fontSize: 12,
                fontWeight: FontWeight.w600,
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _pill(String text, Color bg, Color fg) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(999),
      ),
      child: Text(
        text,
        style: TextStyle(
          color: fg,
          fontSize: 12,
          fontWeight: FontWeight.w600,
        ),
      ),
    );
  }
}
