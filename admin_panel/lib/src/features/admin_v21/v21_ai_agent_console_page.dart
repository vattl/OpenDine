import 'dart:io';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../cashier_shell/presentation/cashier_tokens.dart';

/// 超级管理员专属：AI 大模型与 Agent 控制台（大模型参数 / 专家 Skill 库 / MCP 与能力中心 / 调用观测）。
class V21AiAgentConsolePage extends StatefulWidget {
  const V21AiAgentConsolePage({super.key, required this.client});

  final AdminApiClient client;

  @override
  State<V21AiAgentConsolePage> createState() => _V21AiAgentConsolePageState();
}

class _V21AiAgentConsolePageState extends State<V21AiAgentConsolePage>
    with SingleTickerProviderStateMixin {
  late final TabController _tabCtrl;

  bool _loading = true;
  String? _error;
  bool _saving = false;

  Map<String, dynamic> _overview = {};
  Map<String, dynamic> _aiGlobal = {};
  List<Map<String, dynamic>> _aiPresets = [];
  List<Map<String, dynamic>> _aiStores = [];
  int? _actingAiStoreId;
  List<Map<String, dynamic>> _skills = [];
  List<Map<String, dynamic>> _capabilities = [];
  List<Map<String, dynamic>> _builtinMcpTools = [];
  List<Map<String, dynamic>> _mcpServers = [];
  List<Map<String, dynamic>> _recentAudits = [];

  // Skill editor state
  String? _selectedSkillId;
  bool _creatingNewSkill = false;
  final _skillIdCtrl = TextEditingController();
  final _skillNameCtrl = TextEditingController();
  final _skillVersionCtrl = TextEditingController(text: '1.0.0');
  final _skillSourceCtrl = TextEditingController(text: 'custom');
  final _skillSummaryCtrl = TextEditingController();
  final _skillTriggersCtrl = TextEditingController();
  final _skillRelatedCapsCtrl = TextEditingController();
  final _skillAdaptationCtrl = TextEditingController();
  final _skillContentCtrl = TextEditingController();
  final _skillFrameworksCtrl = TextEditingController();
  final _skillEdgeCasesCtrl = TextEditingController();
  final _skillMaxCharsCtrl = TextEditingController(text: '6000');
  bool _skillEnabled = true;

  // Intent route simulator state
  final _simQuestionCtrl = TextEditingController(
    text: '明天周末怎么备货？帮我算下核心肉类安全库存',
  );
  Map<String, dynamic>? _simResult;
  bool _simTesting = false;

  // LLM config state
  String _protocol = 'OPENAI_COMPATIBLE';
  final _providerCtrl = TextEditingController();
  final _apiUrlCtrl = TextEditingController();
  final _modelNameCtrl = TextEditingController();
  final _apiKeyCtrl = TextEditingController();
  final _tempCtrl = TextEditingController(text: '0.0');
  final _maxTokensCtrl = TextEditingController(text: '4096');
  final _timeoutCtrl = TextEditingController(text: '45000');
  final _reactStepsCtrl = TextEditingController(text: '6');
  final _extraHeadersCtrl = TextEditingController();
  bool _modelEnabled = false;
  bool _registryEnabled = false;
  bool _operationsEnabled = false;
  bool _autoHealthRefresh = true;
  bool _jsonMode = true;
  bool _disableThinking = true;
  bool _apiKeyConfigured = false;
  String _apiKeyMasked = '';

  // Capability search filter
  String _capRiskFilter = 'ALL';
  String _capSearch = '';

  @override
  void initState() {
    super.initState();
    _tabCtrl = TabController(length: 4, vsync: this);
    _loadAll();
  }

  @override
  void dispose() {
    _tabCtrl.dispose();
    _skillIdCtrl.dispose();
    _skillNameCtrl.dispose();
    _skillVersionCtrl.dispose();
    _skillSourceCtrl.dispose();
    _skillSummaryCtrl.dispose();
    _skillTriggersCtrl.dispose();
    _skillRelatedCapsCtrl.dispose();
    _skillAdaptationCtrl.dispose();
    _skillContentCtrl.dispose();
    _skillFrameworksCtrl.dispose();
    _skillEdgeCasesCtrl.dispose();
    _skillMaxCharsCtrl.dispose();
    _simQuestionCtrl.dispose();
    _providerCtrl.dispose();
    _apiUrlCtrl.dispose();
    _modelNameCtrl.dispose();
    _apiKeyCtrl.dispose();
    _tempCtrl.dispose();
    _maxTokensCtrl.dispose();
    _timeoutCtrl.dispose();
    _reactStepsCtrl.dispose();
    _extraHeadersCtrl.dispose();
    super.dispose();
  }

  Future<void> _loadAll() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final ovRaw = await widget.client.get(adminSaasSuperAiConsoleOverviewEndpoint);
      final skRaw = await widget.client.get(adminSaasSuperAiSkillsEndpoint);
      final capRaw = await widget.client.get(adminSaasSuperAiCapabilitiesEndpoint);
      final mcpRaw = await widget.client.get(adminSaasSuperAiMcpServersEndpoint);

      final ov = _dataMap(ovRaw);
      final aiCfg = _asMap(ov['aiConfig']);
      final aiGlobal = aiCfg['global'] is Map ? _asMap(aiCfg['global']) : aiCfg;
      final aiPresets = _asMapList(aiCfg['presets']);
      final aiStores = _asMapList(aiCfg['stores']);
      final skills = _dataList(skRaw);
      final capData = _dataMap(capRaw);
      final caps = _asMapList(capData['capabilities']);
      final builtinMcp = _asMapList(capData['builtinMcpTools']);
      final mcpServers = _dataList(mcpRaw);
      final audits = _asMapList(ov['recentAudits']);

      if (!mounted) return;
      setState(() {
        _overview = ov;
        _aiGlobal = aiGlobal;
        _aiPresets = aiPresets;
        _aiStores = aiStores;
        _skills = skills;
        _capabilities = caps;
        _builtinMcpTools = builtinMcp;
        _mcpServers = mcpServers;
        _recentAudits = audits;
        _loading = false;
      });
      _hydrateLlmForm(aiGlobal);
      if (skills.isNotEmpty && _selectedSkillId == null && !_creatingNewSkill) {
        await _selectSkill('${skills.first['skillId'] ?? ''}');
      }
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = '$e'.replaceFirst('ApiException: ', '');
        _loading = false;
      });
    }
  }

  void _hydrateLlmForm(Map<String, dynamic> cfg) {
    if (cfg.isEmpty) return;
    _protocol = _str(cfg['apiProtocol'], fallback: 'OPENAI_COMPATIBLE');
    _providerCtrl.text = _str(cfg['providerCode'], fallback: 'DEEPSEEK');
    _apiUrlCtrl.text = _str(cfg['apiUrl'], fallback: 'https://api.deepseek.com/chat/completions');
    _modelNameCtrl.text = _str(cfg['modelName'], fallback: 'deepseek-chat');
    _apiKeyCtrl.clear();
    _tempCtrl.text = '${cfg['temperature'] ?? '0.0'}';
    _maxTokensCtrl.text = '${cfg['maxTokens'] ?? 4096}';
    _timeoutCtrl.text = '${cfg['timeoutMs'] ?? 45000}';
    _reactStepsCtrl.text = '${cfg['reactMaxSteps'] ?? 6}';
    _extraHeadersCtrl.text = _str(cfg['extraHeadersJson']);
    _modelEnabled = _bool(cfg['modelEnabled']);
    _registryEnabled = _bool(cfg['registryEnabled']);
    _operationsEnabled = _bool(cfg['operationsEnabled']);
    _autoHealthRefresh = cfg['autoHealthRefresh'] == null ? true : _bool(cfg['autoHealthRefresh']);
    _jsonMode = cfg['jsonModeEnabled'] == null ? true : _bool(cfg['jsonModeEnabled']);
    _disableThinking = cfg['disableThinking'] == null ? true : _bool(cfg['disableThinking']);
    _apiKeyConfigured = _bool(cfg['apiKeyConfigured']);
    _apiKeyMasked = _str(cfg['apiKeyMasked']);
  }

  void _applyProviderPreset(Map<String, dynamic> preset) {
    setState(() {
      _providerCtrl.text = _str(
        preset['code'] ?? preset['providerCode'],
        fallback: 'DEEPSEEK',
      );
      _protocol = _str(preset['apiProtocol'], fallback: 'OPENAI_COMPATIBLE');
      final url = _str(preset['defaultApiUrl']);
      final model = _str(preset['defaultModel']);
      if (url.isNotEmpty) _apiUrlCtrl.text = url;
      if (model.isNotEmpty) _modelNameCtrl.text = model;
    });
  }

  Future<void> _activateStoreAi(int storeId, {required bool enabled}) async {
    if (_actingAiStoreId != null) return;
    setState(() => _actingAiStoreId = storeId);
    try {
      await widget.client.post(
        adminSaasSuperActivateStoreAiEndpoint.withPathParams({'storeId': '$storeId'}),
        body: {'enabled': enabled, 'bindModel': enabled},
      );
      _toast(enabled ? '已为门店 #$storeId 开通 AI 能力并绑定模型' : '已停用门店 #$storeId AI 能力');
      await _loadAll();
    } catch (e) {
      _toast('操作失败：$e', isError: true);
    } finally {
      if (mounted) setState(() => _actingAiStoreId = null);
    }
  }

  Future<void> _selectSkill(String skillId) async {
    if (skillId.trim().isEmpty) return;
    try {
      final raw = await widget.client.get(
        adminSaasSuperAiSkillDetailEndpoint.withPathParams({'skillId': skillId}),
      );
      final detail = _dataMap(raw);
      if (!mounted || detail.isEmpty) return;
      setState(() {
        _creatingNewSkill = false;
        _selectedSkillId = skillId;
        _skillIdCtrl.text = _str(detail['skillId']);
        _skillNameCtrl.text = _str(detail['name']);
        _skillVersionCtrl.text = _str(detail['version'], fallback: '1.0.0');
        _skillSourceCtrl.text = _str(detail['source'], fallback: 'custom');
        _skillSummaryCtrl.text = _str(detail['summary']);
        _skillTriggersCtrl.text = _joinList(detail['triggers']);
        _skillRelatedCapsCtrl.text = _joinList(detail['relatedCapabilities']);
        _skillAdaptationCtrl.text = _str(detail['adaptationNotes']);
        _skillContentCtrl.text = '${detail['contentMd'] ?? ''}';
        _skillFrameworksCtrl.text = '${detail['frameworksMd'] ?? ''}';
        _skillEdgeCasesCtrl.text = '${detail['edgeCasesMd'] ?? ''}';
        _skillMaxCharsCtrl.text = '${detail['maxInlineChars'] ?? 6000}';
        _skillEnabled = _bool(detail['enabled'], fallback: true);
      });
    } catch (e) {
      _toast('加载 Skill 详情失败：$e', isError: true);
    }
  }

  void _startNewSkill() {
    setState(() {
      _creatingNewSkill = true;
      _selectedSkillId = null;
      _skillIdCtrl.clear();
      _skillNameCtrl.clear();
      _skillVersionCtrl.text = '1.0.0';
      _skillSourceCtrl.text = 'custom';
      _skillSummaryCtrl.clear();
      _skillTriggersCtrl.clear();
      _skillRelatedCapsCtrl.clear();
      _skillAdaptationCtrl.clear();
      _skillContentCtrl.text = '# 新专家 Skill\n\n## 适用场景\n\n## 核心步骤与公式\n';
      _skillFrameworksCtrl.clear();
      _skillEdgeCasesCtrl.clear();
      _skillMaxCharsCtrl.text = '6000';
      _skillEnabled = true;
    });
  }

  Future<void> _saveSkill() async {
    if (_saving) return;
    setState(() => _saving = true);
    try {
      final res = await widget.client.post(
        adminSaasSuperAiSkillSaveEndpoint,
        body: {
          'skillId': _skillIdCtrl.text.trim(),
          'name': _skillNameCtrl.text.trim(),
          'version': _skillVersionCtrl.text.trim(),
          'source': _skillSourceCtrl.text.trim(),
          'summary': _skillSummaryCtrl.text.trim(),
          'triggers': _skillTriggersCtrl.text.trim(),
          'relatedCapabilities': _skillRelatedCapsCtrl.text.trim(),
          'adaptationNotes': _skillAdaptationCtrl.text.trim(),
          'contentMd': _skillContentCtrl.text,
          'frameworksMd': _skillFrameworksCtrl.text,
          'edgeCasesMd': _skillEdgeCasesCtrl.text,
          'maxInlineChars': int.tryParse(_skillMaxCharsCtrl.text.trim()) ?? 6000,
          'enabled': _skillEnabled,
        },
      );
      final saved = _dataMap(res);
      _toast('Skill 已保存并热生效');
      await _loadAll();
      final sid = _str(saved['skillId']);
      if (sid.isNotEmpty) await _selectSkill(sid);
    } catch (e) {
      _toast('保存 Skill 失败：$e', isError: true);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  Future<void> _uploadSkillFile() async {
    final picked = await FilePicker.platform.pickFiles(
      type: FileType.custom,
      allowedExtensions: const ['md', 'zip'],
      withData: true,
    );
    if (picked == null || picked.files.isEmpty) return;
    final file = picked.files.first;
    final bytes = file.bytes ?? (file.path != null ? await File(file.path!).readAsBytes() : null);
    if (bytes == null || bytes.isEmpty) {
      _toast('无法读取所选文件内容', isError: true);
      return;
    }
    setState(() => _saving = true);
    try {
      final res = await widget.client.postMultipart(
        adminSaasSuperAiSkillUploadEndpoint,
        files: {
          'file': (
            filename: file.name,
            bytes: bytes,
            contentType: file.name.toLowerCase().endsWith('.zip')
                ? 'application/zip'
                : 'text/markdown',
          ),
        },
      );
      final saved = _dataMap(res);
      _toast('已上传并热加载 Skill：${saved['skillId'] ?? file.name}');
      await _loadAll();
      final sid = _str(saved['skillId']);
      if (sid.isNotEmpty) await _selectSkill(sid);
    } catch (e) {
      _toast('上传 Skill 失败：$e', isError: true);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  Future<void> _toggleSkill(String skillId, bool enabled) async {
    try {
      await widget.client.put(
        adminSaasSuperAiSkillToggleEndpoint.withPathParams({'skillId': skillId}),
        body: {'enabled': enabled},
      );
      _toast(enabled ? '已启用 Skill：$skillId' : '已停用 Skill：$skillId');
      await _loadAll();
      if (_selectedSkillId == skillId) await _selectSkill(skillId);
    } catch (e) {
      _toast('切换 Skill 状态失败：$e', isError: true);
    }
  }

  Future<void> _deleteSkill(String skillId, bool isBuiltin) async {
    try {
      await widget.client.delete(
        adminSaasSuperAiSkillDeleteEndpoint.withPathParams({'skillId': skillId}),
      );
      _toast(isBuiltin ? '已还原内置 Skill 默认版本' : '已删除自定义 Skill：$skillId');
      if (_selectedSkillId == skillId) _selectedSkillId = null;
      await _loadAll();
    } catch (e) {
      _toast('删除失败：$e', isError: true);
    }
  }

  Future<void> _runRouteSimulation() async {
    setState(() => _simTesting = true);
    try {
      final raw = await widget.client.post(
        adminSaasSuperAiSkillRouteTestEndpoint,
        body: {'question': _simQuestionCtrl.text.trim(), 'capabilities': const <String>[]},
      );
      if (!mounted) return;
      setState(() => _simResult = _dataMap(raw));
    } catch (e) {
      _toast('路由测试失败：$e', isError: true);
    } finally {
      if (mounted) setState(() => _simTesting = false);
    }
  }

  Future<void> _saveLlmConfig({bool clearApiKey = false}) async {
    setState(() => _saving = true);
    try {
      await widget.client.put(
        adminSaasSuperUpdateAiConfigEndpoint,
        body: {
          'apiProtocol': _protocol,
          'providerCode': _providerCtrl.text.trim(),
          'apiUrl': _apiUrlCtrl.text.trim(),
          'modelName': _modelNameCtrl.text.trim(),
          if (clearApiKey) 'clearApiKey': true
          else if (_apiKeyCtrl.text.trim().isNotEmpty) 'apiKey': _apiKeyCtrl.text.trim(),
          'temperature': double.tryParse(_tempCtrl.text.trim()) ?? 0.0,
          'maxTokens': int.tryParse(_maxTokensCtrl.text.trim()) ?? 4096,
          'timeoutMs': int.tryParse(_timeoutCtrl.text.trim()) ?? 45000,
          'reactMaxSteps': int.tryParse(_reactStepsCtrl.text.trim()) ?? 6,
          'extraHeadersJson': _extraHeadersCtrl.text.trim(),
          'modelEnabled': _modelEnabled,
          'registryEnabled': _registryEnabled,
          'operationsEnabled': _operationsEnabled,
          'autoHealthRefresh': _autoHealthRefresh,
          'jsonModeEnabled': _jsonMode,
          'disableThinking': _disableThinking,
        },
      );
      _toast(clearApiKey ? '已清除 API Key 并保存配置' : '大模型配置已保存');
      await _loadAll();
    } catch (e) {
      _toast('保存大模型配置失败：$e', isError: true);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  Future<void> _testLlmConnectivity() async {
    setState(() => _saving = true);
    try {
      final res = await widget.client.post(
        adminSaasSuperTestAiConfigEndpoint,
        body: {
          'apiProtocol': _protocol,
          'providerCode': _providerCtrl.text.trim(),
          'apiUrl': _apiUrlCtrl.text.trim(),
          'modelName': _modelNameCtrl.text.trim(),
          if (_apiKeyCtrl.text.trim().isNotEmpty) 'apiKey': _apiKeyCtrl.text.trim(),
        },
      );
      final data = _dataMap(res);
      final ok = _bool(data['ok'] ?? data['reachable'] ?? true);
      _toast(
        ok
            ? '模型连通测试通过（${data['latencyMs'] ?? '-'}ms）'
            : '模型连通异常：${data['message'] ?? data['error'] ?? ''}',
        isError: !ok,
      );
    } catch (e) {
      _toast('连通测试失败：$e', isError: true);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  Future<void> _refreshHealth() async {
    try {
      await widget.client.post(adminSaasSuperRefreshAiHealthEndpoint);
      _toast('已刷新全平台门店 AI 健康状态');
      await _loadAll();
    } catch (e) {
      _toast('刷新失败：$e', isError: true);
    }
  }

  Future<void> _toggleCapability(String actionId, bool enabled) async {
    try {
      await widget.client.put(
        adminSaasSuperAiCapabilityToggleEndpoint.withPathParams({'actionId': actionId}),
        body: {'enabled': enabled},
      );
      _toast(enabled ? '已启用能力：$actionId' : '已停用能力：$actionId');
      await _loadAll();
    } catch (e) {
      _toast('切换能力状态失败：$e', isError: true);
    }
  }

  Future<void> _openMcpServerDialog([Map<String, dynamic>? existing]) async {
    final codeCtrl = TextEditingController(text: _str(existing?['serverCode']));
    final nameCtrl = TextEditingController(text: _str(existing?['name']));
    final urlCtrl = TextEditingController(text: _str(existing?['endpointUrl']));
    final descCtrl = TextEditingController(text: _str(existing?['description']));
    final secretCtrl = TextEditingController();
    String protocol = _str(existing?['protocol'], fallback: 'STREAMABLE_HTTP');
    String authType = _str(existing?['authType'], fallback: 'NONE');

    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setS) => AlertDialog(
          title: Text(existing == null ? '注册外部 MCP Server' : '编辑 MCP Server'),
          content: SizedBox(
            width: 460,
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  TextField(
                    controller: codeCtrl,
                    enabled: existing == null,
                    decoration: const InputDecoration(labelText: '服务编码 (serverCode)'),
                  ),
                  TextField(
                    controller: nameCtrl,
                    decoration: const InputDecoration(labelText: '服务名称'),
                  ),
                  DropdownButtonFormField<String>(
                    initialValue: protocol,
                    decoration: const InputDecoration(labelText: '协议'),
                    items: const [
                      DropdownMenuItem(value: 'STREAMABLE_HTTP', child: Text('Streamable HTTP')),
                      DropdownMenuItem(value: 'SSE', child: Text('SSE')),
                      DropdownMenuItem(value: 'HTTP_JSON', child: Text('HTTP JSON')),
                    ],
                    onChanged: (v) => setS(() => protocol = v ?? 'STREAMABLE_HTTP'),
                  ),
                  TextField(
                    controller: urlCtrl,
                    decoration: const InputDecoration(labelText: 'Endpoint URL (https://...)'),
                  ),
                  DropdownButtonFormField<String>(
                    initialValue: authType,
                    decoration: const InputDecoration(labelText: '鉴权方式'),
                    items: const [
                      DropdownMenuItem(value: 'NONE', child: Text('无鉴权')),
                      DropdownMenuItem(value: 'BEARER', child: Text('Bearer Token')),
                      DropdownMenuItem(value: 'API_KEY_HEADER', child: Text('API Key Header')),
                    ],
                    onChanged: (v) => setS(() => authType = v ?? 'NONE'),
                  ),
                  if (authType != 'NONE')
                    TextField(
                      controller: secretCtrl,
                      obscureText: true,
                      decoration: const InputDecoration(labelText: '密钥（留空保留原值）'),
                    ),
                  TextField(
                    controller: descCtrl,
                    decoration: const InputDecoration(labelText: '用途说明'),
                  ),
                ],
              ),
            ),
          ),
          actions: [
            TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('取消')),
            FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('保存')),
          ],
        ),
      ),
    );
    if (ok != true) return;
    try {
      await widget.client.post(
        adminSaasSuperAiMcpServerSaveEndpoint,
        body: {
          'serverCode': codeCtrl.text.trim(),
          'name': nameCtrl.text.trim(),
          'protocol': protocol,
          'endpointUrl': urlCtrl.text.trim(),
          'authType': authType,
          if (secretCtrl.text.trim().isNotEmpty) 'authSecret': secretCtrl.text.trim(),
          'description': descCtrl.text.trim(),
        },
      );
      _toast('MCP Server 已保存');
      await _loadAll();
    } catch (e) {
      _toast('保存 MCP Server 失败：$e', isError: true);
    }
  }

  Future<void> _probeMcpServer(Object id) async {
    try {
      final res = await widget.client.post(
        adminSaasSuperAiMcpServerProbeEndpoint.withPathParams({'id': '$id'}),
      );
      final data = _dataMap(res);
      final reachable = _str(data['status']) == 'REACHABLE';
      _toast('探活结果：${data['status']}（${data['message'] ?? ''}）', isError: !reachable);
      await _loadAll();
    } catch (e) {
      _toast('探活失败：$e', isError: true);
    }
  }

  Future<void> _deleteMcpServer(Object id) async {
    try {
      await widget.client.delete(
        adminSaasSuperAiMcpServerDeleteEndpoint.withPathParams({'id': '$id'}),
      );
      _toast('已删除 MCP Server');
      await _loadAll();
    } catch (e) {
      _toast('删除失败：$e', isError: true);
    }
  }

  void _toast(String msg, {bool isError = false}) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(msg),
        backgroundColor: isError ? const Color(0xffb91c1c) : const Color(0xff15803d),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final tokens = context.cashier;
    if (_loading) {
      return const Center(child: CircularProgressIndicator());
    }
    if (_error != null) {
      return Center(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Text('加载 AI 大模型与 Agent 控制台失败：$_error'),
            const SizedBox(height: 12),
            FilledButton(onPressed: _loadAll, child: const Text('重试')),
          ],
        ),
      );
    }

    return Padding(
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Text(
                          'AI 大模型与 Agent 控制台',
                          style: TextStyle(fontSize: 20, fontWeight: FontWeight.w800, color: tokens.ink),
                        ),
                        const SizedBox(width: 10),
                        Container(
                          padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                          decoration: BoxDecoration(
                            color: const Color(0xfff5f3ff),
                            borderRadius: BorderRadius.circular(999),
                          ),
                          child: const Text(
                            'SUPER ADMIN ONLY',
                            style: TextStyle(fontSize: 11, fontWeight: FontWeight.w700, color: Color(0xff6d28d9)),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 4),
                    Text(
                      '统一管理大模型参数、按需专家 Skill 库（上传 / 在线编辑 / 路由测试）、MCP 与 Agent 能力开关',
                      style: TextStyle(fontSize: 12.5, color: tokens.inkMuted),
                    ),
                  ],
                ),
              ),
              OutlinedButton.icon(
                onPressed: _saving ? null : _refreshHealth,
                icon: const Icon(Icons.refresh, size: 16),
                label: const Text('刷新健康状态'),
              ),
              const SizedBox(width: 8),
              FilledButton.icon(
                onPressed: _saving ? null : _testLlmConnectivity,
                icon: const Icon(Icons.bolt_outlined, size: 16),
                label: const Text('测试模型连通'),
              ),
            ],
          ),
          const SizedBox(height: 14),
          Wrap(
            spacing: 12,
            runSpacing: 12,
            children: [
              _kpiCard('当前激活模型', _str(_aiGlobal['modelName'], fallback: '未配置')),
              _kpiCard('ReAct 最大步数', '${_aiGlobal['reactMaxSteps'] ?? 6} 步'),
              _kpiCard('已启用专家 Skill', '${_overview['skillEnabled'] ?? 0} / ${_overview['skillTotal'] ?? 0}（按需加载）'),
              _kpiCard('Agent / MCP 能力', '${_overview['capabilityEnabled'] ?? 0} 能力 · ${_overview['builtinMcpToolCount'] ?? 0} MCP'),
            ],
          ),
          const SizedBox(height: 12),
          TabBar(
            controller: _tabCtrl,
            isScrollable: true,
            tabs: const [
              Tab(text: '① Skill 库管理（上传 / 编辑 / 路由测试）'),
              Tab(text: '② 大模型参数配置'),
              Tab(text: '③ MCP 与 Agent 能力管理'),
              Tab(text: '④ 门店开通与调用观测'),
            ],
          ),
          const SizedBox(height: 12),
          Expanded(
            child: TabBarView(
              controller: _tabCtrl,
              children: [
                _buildSkillsTab(),
                _buildLlmConfigTab(),
                _buildMcpAndCapabilitiesTab(),
                _buildAuditsTab(),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _kpiCard(String label, String value) {
    final tokens = context.cashier;
    return Container(
      width: 240,
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
      decoration: BoxDecoration(
        color: tokens.surface,
        border: Border.all(color: tokens.border),
        borderRadius: BorderRadius.circular(10),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label, style: TextStyle(fontSize: 12, color: tokens.inkMuted)),
          const SizedBox(height: 4),
          Text(value, style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700, color: tokens.ink)),
        ],
      ),
    );
  }

  Widget _buildSkillsTab() {
    final tokens = context.cashier;
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Expanded(
          flex: 5,
          child: SingleChildScrollView(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Row(
                  children: [
                    Text('专家 Skill 库（${_skills.length}）', style: const TextStyle(fontWeight: FontWeight.w700)),
                    const Spacer(),
                    OutlinedButton.icon(
                      onPressed: _saving ? null : _uploadSkillFile,
                      icon: const Icon(Icons.upload_file_outlined, size: 16),
                      label: const Text('上传 .md / .zip'),
                    ),
                    const SizedBox(width: 8),
                    FilledButton.icon(
                      onPressed: _startNewSkill,
                      icon: const Icon(Icons.add, size: 16),
                      label: const Text('新建 Skill'),
                    ),
                  ],
                ),
                const SizedBox(height: 10),
                for (final s in _skills) _buildSkillCard(s),
                const SizedBox(height: 12),
                Container(
                  padding: const EdgeInsets.all(12),
                  decoration: BoxDecoration(
                    color: tokens.surface,
                    border: Border.all(color: tokens.border),
                    borderRadius: BorderRadius.circular(10),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Text('意图路由模拟器（验证按需加载 / 普通查询零开销）', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13)),
                      const SizedBox(height: 8),
                      Row(
                        children: [
                          Expanded(
                            child: TextField(
                              controller: _simQuestionCtrl,
                              decoration: const InputDecoration(
                                isDense: true,
                                border: OutlineInputBorder(),
                                hintText: '输入测试问题，例如：今天营业额多少 / 明天周末怎么备货',
                              ),
                            ),
                          ),
                          const SizedBox(width: 8),
                          FilledButton(
                            onPressed: _simTesting ? null : _runRouteSimulation,
                            child: Text(_simTesting ? '测试中' : '测试路由'),
                          ),
                        ],
                      ),
                      if (_simResult != null) ...[
                        const SizedBox(height: 8),
                        Text(
                          _bool(_simResult!['willLoadSkill'])
                              ? '命中 ${_simResult!['matchedCount']} 个 Skill：${_asMapList(_simResult!['matches']).map((m) => '${m['skillId']}(得分${m['score']})').join(', ')}'
                              : '未命中任何 Skill：普通查询零加载，节省上下文 Token',
                          style: TextStyle(
                            fontSize: 12.5,
                            fontWeight: FontWeight.w600,
                            color: _bool(_simResult!['willLoadSkill'])
                                ? const Color(0xff15803d)
                                : const Color(0xff2563eb),
                          ),
                        ),
                      ],
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
        const SizedBox(width: 16),
        Expanded(
          flex: 6,
          child: Container(
            padding: const EdgeInsets.all(14),
            decoration: BoxDecoration(
              color: tokens.surface,
              border: Border.all(color: tokens.border),
              borderRadius: BorderRadius.circular(10),
            ),
            child: SingleChildScrollView(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Row(
                    children: [
                      Text(
                        _creatingNewSkill ? '新建专家 Skill' : '编辑 Skill · ${_selectedSkillId ?? ''}',
                        style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14),
                      ),
                      const Spacer(),
                      Row(
                        children: [
                          const Text('启用', style: TextStyle(fontSize: 12)),
                          Switch(value: _skillEnabled, onChanged: (v) => setState(() => _skillEnabled = v)),
                        ],
                      ),
                      FilledButton.icon(
                        onPressed: _saving ? null : _saveSkill,
                        icon: const Icon(Icons.save_outlined, size: 16),
                        label: const Text('保存并热生效'),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: _skillIdCtrl,
                          enabled: _creatingNewSkill,
                          decoration: const InputDecoration(labelText: 'Skill ID', isDense: true, border: OutlineInputBorder()),
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: _skillNameCtrl,
                          decoration: const InputDecoration(labelText: '展示名称', isDense: true, border: OutlineInputBorder()),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: _skillVersionCtrl,
                          decoration: const InputDecoration(labelText: '版本', isDense: true, border: OutlineInputBorder()),
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: _skillMaxCharsCtrl,
                          decoration: const InputDecoration(labelText: '最大注入字符数', isDense: true, border: OutlineInputBorder()),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: _skillSummaryCtrl,
                    decoration: const InputDecoration(labelText: '1 行目录摘要（供 ReAct 按需索引）', isDense: true, border: OutlineInputBorder()),
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: _skillTriggersCtrl,
                    decoration: const InputDecoration(labelText: '意图触发词（逗号分隔）', isDense: true, border: OutlineInputBorder()),
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: _skillRelatedCapsCtrl,
                    decoration: const InputDecoration(labelText: '关联能力（逗号分隔，如 prep.forecast.read）', isDense: true, border: OutlineInputBorder()),
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: _skillAdaptationCtrl,
                    decoration: const InputDecoration(labelText: '门店适配说明', isDense: true, border: OutlineInputBorder()),
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: _skillContentCtrl,
                    maxLines: 12,
                    style: const TextStyle(fontFamily: 'monospace', fontSize: 12),
                    decoration: const InputDecoration(labelText: 'SKILL.md 正文（Markdown）', border: OutlineInputBorder()),
                  ),
                ],
              ),
            ),
          ),
        ),
      ],
    );
  }

  Widget _buildSkillCard(Map<String, dynamic> s) {
    final tokens = context.cashier;
    final sid = _str(s['skillId']);
    final enabled = _bool(s['enabled'], fallback: true);
    final builtin = _bool(s['builtin']);
    final selected = !_creatingNewSkill && _selectedSkillId == sid;
    return Container(
      margin: const EdgeInsets.only(bottom: 10),
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: selected ? const Color(0xfff0f7ff) : tokens.surface,
        border: Border.all(color: selected ? const Color(0xff2563eb) : tokens.border),
        borderRadius: BorderRadius.circular(10),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: Wrap(
                  spacing: 6,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Text(sid, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5)),
                    _pill(enabled ? '已启用' : '已停用', enabled ? const Color(0xff15803d) : const Color(0xff64748b)),
                    if (builtin) _pill('内置', const Color(0xff2563eb)),
                  ],
                ),
              ),
              TextButton(
                onPressed: () => _toggleSkill(sid, !enabled),
                child: Text(enabled ? '停用' : '启用'),
              ),
              TextButton(
                onPressed: () => _selectSkill(sid),
                child: const Text('编辑'),
              ),
              TextButton(
                onPressed: () => _deleteSkill(sid, builtin),
                child: Text(builtin ? '还原默认' : '删除', style: const TextStyle(color: Color(0xffb91c1c))),
              ),
            ],
          ),
          const SizedBox(height: 4),
          Text(_str(s['summary']), style: TextStyle(fontSize: 12, color: tokens.inkMuted)),
        ],
      ),
    );
  }

  Widget _buildLlmConfigTab() {
    final activeProviderCode = _providerCtrl.text.trim().toUpperCase();
    Map<String, dynamic>? activePreset;
    for (final p in _aiPresets) {
      final code = _str(p['code'] ?? p['providerCode']).toUpperCase();
      if (code == activeProviderCode) {
        activePreset = p;
        break;
      }
    }
    final suggestedModels = activePreset != null && activePreset['suggestedModels'] is List
        ? (activePreset['suggestedModels'] as List).map((e) => '$e'.trim()).where((s) => s.isNotEmpty).toList()
        : const <String>[];
    final presetNote = activePreset != null ? _str(activePreset['notes']) : '';

    return SingleChildScrollView(
      child: Container(
        width: double.infinity,
        padding: const EdgeInsets.all(16),
        decoration: BoxDecoration(
          color: context.cashier.surface,
          border: Border.all(color: context.cashier.border),
          borderRadius: BorderRadius.circular(10),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Text('全局大模型与 ReAct 推理参数', style: TextStyle(fontSize: 15, fontWeight: FontWeight.w700)),
                const Spacer(),
                FilledButton.icon(
                  onPressed: _saving ? null : () => _saveLlmConfig(),
                  icon: const Icon(Icons.save_outlined, size: 16),
                  label: const Text('保存配置'),
                ),
              ],
            ),
            if (_aiPresets.isNotEmpty) ...[
              const SizedBox(height: 12),
              Text('快速填充厂商预设', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w600, color: context.cashier.inkMuted)),
              const SizedBox(height: 6),
              Wrap(
                spacing: 8,
                runSpacing: 6,
                children: [
                  for (final p in _aiPresets)
                    ActionChip(
                      label: Text(
                        _str(p['label'] ?? p['displayName'] ?? p['code'] ?? p['providerCode']),
                        style: const TextStyle(fontSize: 12),
                      ),
                      onPressed: () => _applyProviderPreset(p),
                    ),
                ],
              ),
              if (presetNote.isNotEmpty) ...[
                const SizedBox(height: 6),
                Text(presetNote, style: TextStyle(fontSize: 11.5, color: context.cashier.inkMuted)),
              ],
            ],
            const SizedBox(height: 14),
            Row(
              children: [
                Expanded(
                  child: DropdownButtonFormField<String>(
                    key: ValueKey('proto-$_protocol'),
                    initialValue: const [
                      'OPENAI_COMPATIBLE',
                      'ANTHROPIC_MESSAGES',
                      'AZURE_OPENAI',
                      'OLLAMA_LOCAL',
                    ].contains(_protocol)
                        ? _protocol
                        : 'OPENAI_COMPATIBLE',
                    decoration: const InputDecoration(labelText: '协议类型', isDense: true, border: OutlineInputBorder()),
                    items: const [
                      DropdownMenuItem(value: 'OPENAI_COMPATIBLE', child: Text('OPENAI_COMPATIBLE')),
                      DropdownMenuItem(value: 'ANTHROPIC_MESSAGES', child: Text('ANTHROPIC_MESSAGES')),
                      DropdownMenuItem(value: 'AZURE_OPENAI', child: Text('AZURE_OPENAI')),
                      DropdownMenuItem(value: 'OLLAMA_LOCAL', child: Text('OLLAMA_LOCAL')),
                    ],
                    onChanged: (v) => setState(() => _protocol = v ?? 'OPENAI_COMPATIBLE'),
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: TextField(
                    controller: _providerCtrl,
                    decoration: const InputDecoration(labelText: '厂商编码 (DEEPSEEK/OPENAI/...)', isDense: true, border: OutlineInputBorder()),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 12),
            Row(
              children: [
                Expanded(
                  child: TextField(
                    controller: _apiUrlCtrl,
                    decoration: const InputDecoration(labelText: 'API Endpoint URL', isDense: true, border: OutlineInputBorder()),
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: TextField(
                    controller: _modelNameCtrl,
                    decoration: const InputDecoration(labelText: '模型名称', isDense: true, border: OutlineInputBorder()),
                  ),
                ),
              ],
            ),
            if (suggestedModels.isNotEmpty) ...[
              const SizedBox(height: 8),
              Wrap(
                spacing: 6,
                runSpacing: 6,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  Text('推荐模型：', style: TextStyle(fontSize: 11.5, color: context.cashier.inkMuted)),
                  for (final m in suggestedModels)
                    ActionChip(
                      label: Text(m, style: const TextStyle(fontSize: 11.5, fontFamily: 'monospace')),
                      onPressed: () => setState(() => _modelNameCtrl.text = m),
                    ),
                ],
              ),
            ],
            const SizedBox(height: 12),
            Row(
              children: [
                Expanded(
                  child: TextField(
                    controller: _apiKeyCtrl,
                    obscureText: true,
                    decoration: InputDecoration(
                      labelText: 'API Key（留空保持当前密钥：${_apiKeyMasked.isEmpty ? '未配置' : _apiKeyMasked}）',
                      isDense: true,
                      border: const OutlineInputBorder(),
                    ),
                  ),
                ),
                if (_apiKeyConfigured) ...[
                  const SizedBox(width: 10),
                  OutlinedButton.icon(
                    onPressed: _saving ? null : () => _saveLlmConfig(clearApiKey: true),
                    icon: const Icon(Icons.key_off_outlined, size: 16),
                    label: const Text('清除密钥'),
                  ),
                ],
              ],
            ),
            const SizedBox(height: 12),
            Row(
              children: [
                Expanded(child: TextField(controller: _tempCtrl, decoration: const InputDecoration(labelText: 'Temperature', isDense: true, border: OutlineInputBorder()))),
                const SizedBox(width: 10),
                Expanded(child: TextField(controller: _maxTokensCtrl, decoration: const InputDecoration(labelText: 'Max Tokens', isDense: true, border: OutlineInputBorder()))),
                const SizedBox(width: 10),
                Expanded(child: TextField(controller: _timeoutCtrl, decoration: const InputDecoration(labelText: 'Timeout (ms)', isDense: true, border: OutlineInputBorder()))),
                const SizedBox(width: 10),
                Expanded(child: TextField(controller: _reactStepsCtrl, decoration: const InputDecoration(labelText: 'ReAct 最大步数', isDense: true, border: OutlineInputBorder()))),
              ],
            ),
            const SizedBox(height: 12),
            TextField(
              controller: _extraHeadersCtrl,
              decoration: const InputDecoration(
                labelText: '自定义附加请求头 JSON（可选，例如 {"HTTP-Referer":"https://...","X-Title":"OpenDine"}）',
                isDense: true,
                border: OutlineInputBorder(),
              ),
            ),
            const SizedBox(height: 12),
            Wrap(
              spacing: 12,
              runSpacing: 8,
              children: [
                FilterChip(label: const Text('启用 AI 模型'), selected: _modelEnabled, onSelected: (v) => setState(() => _modelEnabled = v)),
                FilterChip(label: const Text('启用能力注册中心'), selected: _registryEnabled, onSelected: (v) => setState(() => _registryEnabled = v)),
                FilterChip(label: const Text('允许写操作提案'), selected: _operationsEnabled, onSelected: (v) => setState(() => _operationsEnabled = v)),
                FilterChip(label: const Text('自动续期 24h 健康心跳'), selected: _autoHealthRefresh, onSelected: (v) => setState(() => _autoHealthRefresh = v)),
                FilterChip(label: const Text('JSON 模式'), selected: _jsonMode, onSelected: (v) => setState(() => _jsonMode = v)),
                FilterChip(label: const Text('关闭 Thinking'), selected: _disableThinking, onSelected: (v) => setState(() => _disableThinking = v)),
              ],
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildMcpAndCapabilitiesTab() {
    final filteredCaps = _capabilities.where((c) {
      final risk = _str(c['risk']);
      if (_capRiskFilter != 'ALL' && risk != _capRiskFilter) return false;
      if (_capSearch.isNotEmpty) {
        final q = _capSearch.toLowerCase();
        return _str(c['actionId']).toLowerCase().contains(q) ||
            _str(c['description']).toLowerCase().contains(q);
      }
      return true;
    }).toList();

    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Expanded(
          flex: 6,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Row(
                children: [
                  Text('Agent 能力中心（${filteredCaps.length}）', style: const TextStyle(fontWeight: FontWeight.w700)),
                  const SizedBox(width: 12),
                  DropdownButton<String>(
                    value: _capRiskFilter,
                    items: const [
                      DropdownMenuItem(value: 'ALL', child: Text('全部')),
                      DropdownMenuItem(value: 'READ', child: Text('只读 READ')),
                      DropdownMenuItem(value: 'WRITE', child: Text('写操作 WRITE')),
                    ],
                    onChanged: (v) => setState(() => _capRiskFilter = v ?? 'ALL'),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: TextField(
                      decoration: const InputDecoration(isDense: true, hintText: '搜索 actionId 或描述', border: OutlineInputBorder()),
                      onChanged: (v) => setState(() => _capSearch = v.trim()),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 8),
              Expanded(
                child: ListView.separated(
                  itemCount: filteredCaps.length,
                  separatorBuilder: (_, __) => const Divider(height: 1),
                  itemBuilder: (_, idx) {
                    final c = filteredCaps[idx];
                    final aid = _str(c['actionId']);
                    final enabled = _bool(c['enabled'], fallback: true);
                    final isRead = _str(c['risk']) == 'READ';
                    return ListTile(
                      dense: true,
                      title: Row(
                        children: [
                          Text(aid, style: const TextStyle(fontFamily: 'monospace', fontWeight: FontWeight.w700, fontSize: 13)),
                          const SizedBox(width: 8),
                          _pill(_str(c['risk']), isRead ? const Color(0xff15803d) : const Color(0xffb45309)),
                        ],
                      ),
                      subtitle: Text(_str(c['description']), maxLines: 2, overflow: TextOverflow.ellipsis),
                      trailing: Switch(
                        value: enabled,
                        onChanged: (v) => _toggleCapability(aid, v),
                      ),
                    );
                  },
                ),
              ),
            ],
          ),
        ),
        const SizedBox(width: 16),
        Expanded(
          flex: 5,
          child: SingleChildScrollView(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Row(
                  children: [
                    Text('外部 MCP Server（${_mcpServers.length}）', style: const TextStyle(fontWeight: FontWeight.w700)),
                    const Spacer(),
                    FilledButton.icon(
                      onPressed: () => _openMcpServerDialog(),
                      icon: const Icon(Icons.add, size: 16),
                      label: const Text('注册 MCP Server'),
                    ),
                  ],
                ),
                const SizedBox(height: 8),
                if (_mcpServers.isEmpty)
                  const Padding(
                    padding: EdgeInsets.symmetric(vertical: 12),
                    child: Text('暂未注册外部 MCP Server，点击右上角可接入外部 Streamable HTTP / SSE 工具服务。'),
                  ),
                for (final srv in _mcpServers)
                  Card(
                    child: ListTile(
                      title: Text('${srv['name']} (${srv['serverCode']})'),
                      subtitle: Text('${srv['protocol']} · ${srv['endpointUrl']}\n状态：${srv['lastProbeStatus']} ${srv['lastProbeMessage']}'),
                      isThreeLine: true,
                      trailing: Wrap(
                        spacing: 4,
                        children: [
                          IconButton(tooltip: '探活', icon: const Icon(Icons.wifi_tethering), onPressed: () => _probeMcpServer(srv['id']!)),
                          IconButton(tooltip: '编辑', icon: const Icon(Icons.edit_outlined), onPressed: () => _openMcpServerDialog(srv)),
                          IconButton(tooltip: '删除', icon: const Icon(Icons.delete_outline), onPressed: () => _deleteMcpServer(srv['id']!)),
                        ],
                      ),
                    ),
                  ),
                const SizedBox(height: 14),
                Text('内置 OpenDine MCP 工具（${_builtinMcpTools.length}）', style: const TextStyle(fontWeight: FontWeight.w700)),
                const SizedBox(height: 6),
                for (final t in _builtinMcpTools)
                  ListTile(
                    dense: true,
                    title: Text(_str(t['name']), style: const TextStyle(fontFamily: 'monospace', fontSize: 12.5, fontWeight: FontWeight.w600)),
                    subtitle: Text(_str(t['description']), maxLines: 2, overflow: TextOverflow.ellipsis),
                  ),
              ],
            ),
          ),
        ),
      ],
    );
  }

  Widget _buildAuditsTab() {
    final tokens = context.cashier;
    return SingleChildScrollView(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            padding: const EdgeInsets.all(14),
            decoration: BoxDecoration(
              color: tokens.surface,
              border: Border.all(color: tokens.border),
              borderRadius: BorderRadius.circular(10),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Row(
                  children: [
                    Text(
                      '租户门店 AI 能力激活与模型绑定（${_aiStores.length}）',
                      style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14),
                    ),
                    const Spacer(),
                    OutlinedButton.icon(
                      onPressed: _loading ? null : _loadAll,
                      icon: const Icon(Icons.refresh, size: 15),
                      label: const Text('刷新门店列表'),
                    ),
                  ],
                ),
                const SizedBox(height: 8),
                if (_aiStores.isEmpty)
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 12),
                    child: Text('暂无可配置的租户门店。', style: TextStyle(color: tokens.inkMuted)),
                  )
                else
                  SingleChildScrollView(
                    scrollDirection: Axis.horizontal,
                    child: DataTable(
                      headingRowHeight: 38,
                      dataRowMinHeight: 44,
                      dataRowMaxHeight: 52,
                      columns: const [
                        DataColumn(label: Text('租户')),
                        DataColumn(label: Text('门店')),
                        DataColumn(label: Text('数据源')),
                        DataColumn(label: Text('模型绑定')),
                        DataColumn(label: Text('已启用能力')),
                        DataColumn(label: Text('最近心跳')),
                        DataColumn(label: Text('操作')),
                      ],
                      rows: [
                        for (final s in _aiStores)
                          () {
                            final sid = int.tryParse('${s['storeId'] ?? 0}') ?? 0;
                            final bound = _bool(s['modelBindingEnabled']);
                            final enabledCaps = int.tryParse('${s['enabledCapabilities'] ?? 0}') ?? 0;
                            final totalCaps = int.tryParse('${s['totalCapabilities'] ?? 0}') ?? 0;
                            final busy = _actingAiStoreId == sid;
                            return DataRow(
                              cells: [
                                DataCell(Text(_str(s['tenantName'], fallback: _str(s['tenantCode'], fallback: '--')))),
                                DataCell(Text('#$sid ${_str(s['storeName'])}')),
                                DataCell(Text(_str(s['sourceMode'], fallback: 'LEGACY_SHOP #${s['legacyShopId'] ?? '-'}'))),
                                DataCell(_pill(bound ? '已绑定' : '未绑定', bound ? const Color(0xff15803d) : const Color(0xff64748b))),
                                DataCell(
                                  _pill(
                                    '$enabledCaps / $totalCaps 项',
                                    enabledCaps >= totalCaps && totalCaps > 0
                                        ? const Color(0xff15803d)
                                        : (enabledCaps > 0 ? const Color(0xffb45309) : const Color(0xff64748b)),
                                  ),
                                ),
                                DataCell(Text(_str(s['lastHealthCheckedAt'], fallback: '--'), style: TextStyle(fontSize: 12, color: tokens.inkMuted))),
                                DataCell(
                                  Row(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      FilledButton(
                                        onPressed: busy || sid <= 0 ? null : () => _activateStoreAi(sid, enabled: true),
                                        child: Text(busy ? '处理中...' : '一键启用'),
                                      ),
                                      const SizedBox(width: 6),
                                      OutlinedButton(
                                        onPressed: busy || sid <= 0 ? null : () => _activateStoreAi(sid, enabled: false),
                                        child: const Text('停用'),
                                      ),
                                    ],
                                  ),
                                ),
                              ],
                            );
                          }(),
                      ],
                    ),
                  ),
              ],
            ),
          ),
          const SizedBox(height: 14),
          Container(
            padding: const EdgeInsets.all(14),
            decoration: BoxDecoration(
              color: tokens.surface,
              border: Border.all(color: tokens.border),
              borderRadius: BorderRadius.circular(10),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text(
                  '近期大模型调用审计（${_recentAudits.length}）',
                  style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14),
                ),
                const SizedBox(height: 8),
                if (_recentAudits.isEmpty)
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 12),
                    child: Text('暂无大模型调用审计记录', style: TextStyle(color: tokens.inkMuted)),
                  )
                else
                  for (final a in _recentAudits) ...[
                    ListTile(
                      dense: true,
                      contentPadding: EdgeInsets.zero,
                      title: Text('门店 #${a['store_id']} · ${a['model_name']} (${a['provider_code']})'),
                      subtitle: Text('结果：${a['outcome']} · 耗时 ${a['latency_ms']}ms · Tokens: ${a['prompt_tokens']}/${a['completion_tokens']}'),
                      trailing: Text('${a['created_at'] ?? ''}', style: const TextStyle(fontSize: 11.5)),
                    ),
                    const Divider(height: 1),
                  ],
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _pill(String text, Color color) => Container(
    padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
    decoration: BoxDecoration(
      color: color.withValues(alpha: 0.12),
      borderRadius: BorderRadius.circular(999),
    ),
    child: Text(text, style: TextStyle(fontSize: 11, fontWeight: FontWeight.w600, color: color)),
  );

  Map<String, dynamic> _dataMap(Object? raw) {
    if (raw is Map && raw['data'] is Map) return Map<String, dynamic>.from(raw['data'] as Map);
    if (raw is Map) return Map<String, dynamic>.from(raw);
    return {};
  }

  List<Map<String, dynamic>> _dataList(Object? raw) {
    if (raw is Map && raw['data'] is List) return _asMapList(raw['data']);
    if (raw is List) return _asMapList(raw);
    return [];
  }

  Map<String, dynamic> _asMap(Object? v) => v is Map ? Map<String, dynamic>.from(v) : {};

  List<Map<String, dynamic>> _asMapList(Object? v) {
    if (v is! List) return [];
    return v.whereType<Map>().map((m) => Map<String, dynamic>.from(m)).toList();
  }

  String _str(Object? v, {String fallback = ''}) {
    final s = v == null ? '' : '$v'.trim();
    return s.isEmpty ? fallback : s;
  }

  bool _bool(Object? v, {bool fallback = false}) {
    if (v is bool) return v;
    if (v is num) return v != 0;
    if (v == null) return fallback;
    final s = '$v'.trim().toLowerCase();
    return s == 'true' || s == '1';
  }

  String _joinList(Object? v) {
    if (v is List) return v.map((e) => '$e'.trim()).where((s) => s.isNotEmpty).join(', ');
    return _str(v);
  }
}
