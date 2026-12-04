import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import 'admin_v21_theme.dart';

/// SaaS 租户微信小程序管理中心（全宽铺满布局）：
/// 1. 自动识别当前 SaaS 租户已开通的小程序（租户独立配置 / 门店商户支付配置 / 系统运行配置），支持一键同步；
/// 2. 提供门店级小程序点餐控制（自助点餐总开关、堂食/打包/外卖、门店总营业、审核模式及关闭提示语）；
/// 3. 提供小程序线上支付与全渠道支付控制（小程序微信/余额/支付宝、收银台微信/支付宝/余额/组合、线下收款码及停用提示语）；
/// 4. 保留完整的凭据加密配置（AppID / AppSecret AES-256-GCM）、4 步注册引导与实时微信连通性校验。
class V21MiniProgramPage extends StatefulWidget {
  const V21MiniProgramPage({
    super.key,
    required this.appState,
    required this.client,
  });

  final AppState appState;
  final AdminApiClient client;

  @override
  State<V21MiniProgramPage> createState() => _V21MiniProgramPageState();
}

class _V21MiniProgramPageState extends State<V21MiniProgramPage> {
  static final RegExp _appIdRegex = RegExp(r'^wx[a-zA-Z0-9]{16}$');

  int _tab = 0; // 0: 点餐与支付控制, 1: 凭据与接入引导
  bool _initialTabPicked = false;

  bool _loading = true;
  bool _saving = false;
  bool _savingOps = false;
  bool _adopting = false;
  bool _verifying = false;
  bool _toggling = false;
  bool _obscureSecret = true;
  bool _opsDirty = false;
  String? _loadError;

  Map<String, dynamic> _config = const {};
  Map<String, dynamic>? _lastVerifyResult;

  // 凭据表单控制器
  final _nameCtrl = TextEditingController();
  final _appIdCtrl = TextEditingController();
  final _appSecretCtrl = TextEditingController();
  final _originalIdCtrl = TextEditingController();
  final _mchIdCtrl = TextEditingController();
  final _serverDomainCtrl = TextEditingController();
  final _remarkCtrl = TextEditingController();
  bool _enabled = false;
  String _envVersion = 'release';

  // 门店级小程序点餐与支付控制状态
  int? _opsShopId;
  String _opsShopName = '';
  bool _orderingOpen = true;
  bool _orderingReview = false;
  bool _miniProgramOrderEnabled = true;
  bool _dineInEnabled = true;
  bool _pickupEnabled = true;
  bool _takeoutEnabled = false;
  final _mpOrderClosedMsgCtrl = TextEditingController();

  // 小程序线上支付渠道状态
  bool _miniPayEnabled = true;
  bool _miniWechatEnabled = true;
  bool _miniWechatAvailable = true;
  String _miniWechatHint = '';
  bool _miniBalanceEnabled = true;
  bool _miniAlipayEnabled = false;

  // 其他渠道（收银端 & 线下收款码）支付状态
  bool _cashierPayEnabled = true;
  bool _cashierWechatEnabled = true;
  bool _cashierAlipayEnabled = false;
  bool _cashierBalanceEnabled = true;
  bool _cashierCombinedEnabled = true;
  bool _cashierWechatQrEnabled = true;
  bool _cashierAlipayQrEnabled = true;
  final _payDisabledMsgCtrl = TextEditingController();

  @override
  void initState() {
    super.initState();
    _loadConfig();
  }

  @override
  void didUpdateWidget(covariant V21MiniProgramPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId) {
      _loadConfig();
    }
  }

  @override
  void dispose() {
    _nameCtrl.dispose();
    _appIdCtrl.dispose();
    _appSecretCtrl.dispose();
    _originalIdCtrl.dispose();
    _mchIdCtrl.dispose();
    _serverDomainCtrl.dispose();
    _remarkCtrl.dispose();
    _mpOrderClosedMsgCtrl.dispose();
    _payDisabledMsgCtrl.dispose();
    super.dispose();
  }

  Map<String, dynamic> _unwrapPayload(dynamic raw) {
    final map = v21Map(raw);
    if (map['data'] is Map) {
      return v21Map(map['data']);
    }
    return map;
  }

  Future<void> _loadConfig({int? explicitShopId}) async {
    setState(() {
      _loading = true;
      _loadError = null;
    });
    try {
      final sid = explicitShopId ?? widget.appState.currentShopId;
      final raw = await widget.client.get(
        adminMiniProgramConfigGetEndpoint,
        query: {
          if (sid != null && sid > 0) 'shopId': sid,
        },
      );
      final data = _unwrapPayload(raw);
      if (!mounted) return;
      _applyConfigToForm(data);
      if (!_initialTabPicked) {
        _initialTabPicked = true;
        final hasActiveOrDetected = v21Bool(data['configured']) ||
            v21Bool(data['autoDetected']) ||
            v21Bool(data['usingGlobalFallback']);
        _tab = hasActiveOrDetected ? 0 : 1;
      }
      setState(() => _loading = false);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _loadError = '$e';
      });
    }
  }

  void _applyConfigToForm(Map<String, dynamic> data) {
    _config = data;
    _nameCtrl.text = v21Str(data['miniProgramName'], '');
    _appIdCtrl.text = v21Str(data['appId'], '');
    _appSecretCtrl.clear();
    _originalIdCtrl.text = v21Str(data['originalId'], '');
    _mchIdCtrl.text = v21Str(data['mchId'], '');
    _serverDomainCtrl.text = v21Str(data['serverDomain'], '');
    _remarkCtrl.text = v21Str(data['remark'], '');
    _enabled = v21Bool(data['enabled']);
    final env = v21Str(data['envVersion'], 'release');
    _envVersion = (env == 'trial' || env == 'develop') ? env : 'release';

    _applyOperationsFromConfig(data);
  }

  void _applyOperationsFromConfig(Map<String, dynamic> data) {
    final ops = v21Map(data['operations']);
    final sid = v21Int(ops['shopId'], v21Int(data['currentShopId']));
    _opsShopId = sid > 0 ? sid : widget.appState.currentShopId;
    _opsShopName = v21Str(ops['shopName'], _resolveCurrentShopName());
    _orderingOpen = ops.containsKey('orderingOpen') ? v21Bool(ops['orderingOpen']) : true;
    _orderingReview = v21Bool(ops['orderingReview']);
    _miniProgramOrderEnabled = ops.containsKey('miniProgramOrderEnabled')
        ? v21Bool(ops['miniProgramOrderEnabled'])
        : true;
    _dineInEnabled = ops.containsKey('dineInEnabled') ? v21Bool(ops['dineInEnabled']) : true;
    _pickupEnabled = ops.containsKey('pickupEnabled') ? v21Bool(ops['pickupEnabled']) : true;
    _takeoutEnabled = v21Bool(ops['takeoutEnabled']);
    _mpOrderClosedMsgCtrl.text = v21Str(
      ops['miniProgramOrderClosedMessage'],
      '当前门店暂未开放小程序点餐，请联系服务员点单',
    );

    final payCap = v21Map(ops['paymentCapabilities']);
    final clients = v21Map(payCap['clients']);
    final mini = v21Map(clients['miniProgram']);
    final miniStates = v21Map(mini['channelStates']);
    final miniWechat = v21Map(miniStates['wechat']);
    final miniBalance = v21Map(miniStates['balance']);
    final miniAlipay = v21Map(miniStates['alipay']);

    _miniPayEnabled = mini.containsKey('enabled')
        ? v21Bool(mini['enabled'])
        : v21Bool(payCap['onlinePayEnabled']);
    _miniWechatEnabled = v21Bool(miniWechat['enabled']);
    _miniWechatAvailable = miniWechat.containsKey('available')
        ? v21Bool(miniWechat['available'])
        : v21Bool(payCap['canEnableMiniProgramWechatPay'], true);
    _miniWechatHint = v21Str(miniWechat['hint'], v21Str(payCap['wechatPayEnableHint'], ''));
    _miniBalanceEnabled = miniBalance.containsKey('enabled') ? v21Bool(miniBalance['enabled']) : true;
    _miniAlipayEnabled = v21Bool(miniAlipay['enabled']);

    final cashier = v21Map(clients['cashier']);
    final cashierStates = v21Map(cashier['channelStates']);
    _cashierPayEnabled = cashier.containsKey('enabled') ? v21Bool(cashier['enabled']) : true;
    _cashierWechatEnabled = v21Bool(v21Map(cashierStates['wechat'])['enabled']);
    _cashierAlipayEnabled = v21Bool(v21Map(cashierStates['alipay'])['enabled']);
    _cashierBalanceEnabled = v21Map(cashierStates['balance']).containsKey('enabled')
        ? v21Bool(v21Map(cashierStates['balance'])['enabled'])
        : true;
    _cashierCombinedEnabled = v21Bool(v21Map(cashierStates['combined'])['enabled']);
    _cashierWechatQrEnabled = v21Bool(v21Map(cashierStates['wechat_qr'])['enabled']);
    _cashierAlipayQrEnabled = v21Bool(v21Map(cashierStates['alipay_qr'])['enabled']);

    _payDisabledMsgCtrl.text = v21Str(payCap['disabledMessage'], '请联系服务员结账');
    _opsDirty = false;
  }

  String _resolveCurrentShopName() {
    final sid = widget.appState.currentShopId;
    if (sid == null) return '当前门店';
    for (final s in widget.appState.shops) {
      if (s.id == sid) return s.name;
    }
    return '门店 #$sid';
  }

  int get _cashierBaseChannelCount =>
      (_cashierWechatEnabled ? 1 : 0) +
      (_cashierAlipayEnabled ? 1 : 0) +
      (_cashierBalanceEnabled ? 1 : 0);

  void _markOpsDirty(VoidCallback fn) {
    setState(() {
      fn();
      if (_cashierBaseChannelCount < 2 && _cashierCombinedEnabled) {
        _cashierCombinedEnabled = false;
      }
      _opsDirty = true;
    });
  }

  Future<void> _adoptDetected({String? appId, String? mchId, String? name}) async {
    setState(() => _adopting = true);
    try {
      final raw = await widget.client.post(
        adminMiniProgramAdoptDetectedEndpoint,
        query: {
          if (_opsShopId != null && _opsShopId! > 0) 'shopId': _opsShopId,
        },
        body: <String, dynamic>{
          if (appId != null && appId.isNotEmpty) 'appId': appId,
          if (mchId != null && mchId.isNotEmpty) 'mchId': mchId,
          if (name != null && name.isNotEmpty) 'miniProgramName': name,
        },
      );
      final data = _unwrapPayload(raw);
      if (!mounted) return;
      final cfg = data['config'] is Map ? v21Map(data['config']) : data;
      _applyConfigToForm(cfg);
      final needsSecret = v21Bool(data['needsSecret']);
      setState(() {
        _adopting = false;
        if (needsSecret) {
          _tab = 1;
        }
      });
      _showSnack(v21Str(data['message'], '已同步识别到的小程序配置'));
    } catch (e) {
      if (!mounted) return;
      setState(() => _adopting = false);
      _showSnack('同步失败：$e', isError: true);
    }
  }

  Future<void> _saveOperations() async {
    final targetShopId = _opsShopId ?? widget.appState.currentShopId;
    if (targetShopId == null || targetShopId <= 0) {
      _showSnack('请先在顶部选择目标门店', isError: true);
      return;
    }
    if (_miniWechatEnabled && !_miniWechatAvailable) {
      _showSnack(
        _miniWechatHint.isNotEmpty
            ? _miniWechatHint
            : '当前门店微信支付商户参数未完整配置，无法开启小程序微信支付',
        isError: true,
      );
      return;
    }

    setState(() => _savingOps = true);
    try {
      final body = <String, dynamic>{
        'shopId': targetShopId,
        'orderingOpen': _orderingOpen,
        'orderingReview': _orderingReview,
        'miniProgramOrderEnabled': _miniProgramOrderEnabled,
        'dineInEnabled': _dineInEnabled,
        'pickupEnabled': _pickupEnabled,
        'takeoutEnabled': _takeoutEnabled,
        'miniProgramOrderClosedMessage': _mpOrderClosedMsgCtrl.text.trim(),
        'paymentCapabilities': <String, dynamic>{
          'clients': <String, dynamic>{
            'miniProgram': <String, dynamic>{
              'enabled': _miniPayEnabled,
              'channelStates': <String, dynamic>{
                'wechat': {'enabled': _miniWechatEnabled},
                'balance': {'enabled': _miniBalanceEnabled},
                'alipay': {'enabled': _miniAlipayEnabled},
              },
            },
            'cashier': <String, dynamic>{
              'enabled': _cashierPayEnabled,
              'channelStates': <String, dynamic>{
                'wechat': {'enabled': _cashierWechatEnabled},
                'alipay': {'enabled': _cashierAlipayEnabled},
                'balance': {'enabled': _cashierBalanceEnabled},
                'combined': {
                  'enabled': _cashierBaseChannelCount >= 2 && _cashierCombinedEnabled,
                },
                'wechat_qr': {'enabled': _cashierWechatQrEnabled},
                'alipay_qr': {'enabled': _cashierAlipayQrEnabled},
              },
            },
          },
          'disabledMessage': _payDisabledMsgCtrl.text.trim().isEmpty
              ? '请联系服务员结账'
              : _payDisabledMsgCtrl.text.trim(),
        },
      };
      final raw = await widget.client.put(
        adminMiniProgramOperationsSaveEndpoint,
        query: {'shopId': targetShopId},
        body: body,
      );
      final data = _unwrapPayload(raw);
      if (!mounted) return;
      _applyConfigToForm(data);
      setState(() => _savingOps = false);
      _showSnack('门店「$_opsShopName」的小程序点餐与支付设置已保存并即时生效');
    } catch (e) {
      if (!mounted) return;
      setState(() => _savingOps = false);
      _showSnack('保存点餐与支付设置失败：$e', isError: true);
    }
  }

  Future<void> _saveConfig() async {
    final appId = _appIdCtrl.text.trim();
    final rawSecret = _appSecretCtrl.text.trim();
    final hasSavedSecret = v21Bool(_config['hasAppSecret']);

    if (appId.isNotEmpty && !_appIdRegex.hasMatch(appId)) {
      _showSnack('AppID 格式应为 wx 开头的 18 位字母数字组合', isError: true);
      return;
    }
    if (rawSecret.isNotEmpty && (rawSecret.length < 16 || rawSecret.length > 64)) {
      _showSnack('AppSecret 长度应为 16~64 位（微信标准 32 位）', isError: true);
      return;
    }
    if (_enabled && (appId.isEmpty || (rawSecret.isEmpty && !hasSavedSecret))) {
      _showSnack('启用小程序服务前，必须先填写完整的 AppID 与 AppSecret', isError: true);
      return;
    }

    setState(() => _saving = true);
    try {
      final body = <String, dynamic>{
        'miniProgramName': _nameCtrl.text.trim(),
        'appId': appId,
        'appSecret': rawSecret,
        'originalId': _originalIdCtrl.text.trim(),
        'mchId': _mchIdCtrl.text.trim(),
        'envVersion': _envVersion,
        'serverDomain': _serverDomainCtrl.text.trim(),
        'remark': _remarkCtrl.text.trim(),
        'enabled': _enabled,
      };
      final raw = await widget.client.put(
        adminMiniProgramConfigSaveEndpoint,
        query: {
          if (_opsShopId != null && _opsShopId! > 0) 'shopId': _opsShopId,
        },
        body: body,
      );
      final data = _unwrapPayload(raw);
      if (!mounted) return;
      _applyConfigToForm(data);
      setState(() {
        _saving = false;
        _lastVerifyResult = null;
      });
      _showSnack('小程序凭据配置已加密保存并即时生效');
    } catch (e) {
      if (!mounted) return;
      setState(() => _saving = false);
      _showSnack('保存失败：$e', isError: true);
    }
  }

  Future<void> _verifyConnectivity() async {
    final appId = _appIdCtrl.text.trim();
    final rawSecret = _appSecretCtrl.text.trim();
    final hasSavedSecret = v21Bool(_config['hasAppSecret']);
    final effectiveAppId = v21Str(_config['effectiveAppId'], '');
    final usingGlobalFallback = v21Bool(_config['usingGlobalFallback']);

    if (appId.isEmpty && v21Str(_config['appId'], '').isEmpty && effectiveAppId.isEmpty) {
      _showSnack('请先填写 AppID 后再测试连通性', isError: true);
      return;
    }
    if (rawSecret.isEmpty && !hasSavedSecret && !usingGlobalFallback) {
      _showSnack('请先填写 AppSecret 后再测试连通性', isError: true);
      return;
    }

    setState(() {
      _verifying = true;
      _lastVerifyResult = null;
    });
    try {
      final raw = await widget.client.post(
        adminMiniProgramVerifyEndpoint,
        query: {
          if (_opsShopId != null && _opsShopId! > 0) 'shopId': _opsShopId,
        },
        body: <String, dynamic>{
          if (appId.isNotEmpty) 'appId': appId,
          if (rawSecret.isNotEmpty) 'appSecret': rawSecret,
        },
      );
      final data = _unwrapPayload(raw);
      if (!mounted) return;
      setState(() {
        _verifying = false;
        _lastVerifyResult = data;
      });
      final ok = v21Bool(data['ok']);
      _showSnack(
        v21Str(data['message'], ok ? '微信连通性测试通过' : '微信连通性测试未通过'),
        isError: !ok,
      );
      await _loadConfig(explicitShopId: _opsShopId);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _verifying = false;
        _lastVerifyResult = {'ok': false, 'message': '$e'};
      });
      _showSnack('连通性测试未通过：$e', isError: true);
    }
  }

  Future<void> _quickToggleEnabled(bool nextValue) async {
    setState(() => _toggling = true);
    try {
      final raw = await widget.client.post(
        adminMiniProgramStatusToggleEndpoint,
        query: {
          if (_opsShopId != null && _opsShopId! > 0) 'shopId': _opsShopId,
        },
        body: {'enabled': nextValue},
      );
      final data = _unwrapPayload(raw);
      if (!mounted) return;
      _applyConfigToForm(data);
      setState(() => _toggling = false);
      _showSnack(nextValue ? '已启用微信小程序服务' : '已停用微信小程序服务');
    } catch (e) {
      if (!mounted) return;
      setState(() => _toggling = false);
      _showSnack('切换状态失败：$e', isError: true);
    }
  }

  Future<void> _copyText(String text, String label) async {
    await Clipboard.setData(ClipboardData(text: text));
    if (!mounted) return;
    _showSnack('已复制$label：$text');
  }

  void _showSnack(String msg, {bool isError = false}) {
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(msg),
        backgroundColor: isError ? context.v21Danger : null,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    if (_loading) {
      return const Center(child: CircularProgressIndicator());
    }
    if (_loadError != null) {
      return Center(
        child: V21Card(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(Icons.error_outline, color: context.v21Danger, size: 32),
              const SizedBox(height: 10),
              Text('加载小程序配置失败：$_loadError'),
              const SizedBox(height: 12),
              FilledButton.icon(
                onPressed: _loadConfig,
                icon: const Icon(Icons.refresh, size: 16),
                label: const Text('重试'),
              ),
            ],
          ),
        ),
      );
    }

    final detected = v21List(_config['detectedMiniPrograms']);
    final storeMatrix = v21List(_config['storeMatrix']);

    return Column(
      children: [
        V21L2TabBar(
          tabs: [
            '点餐与支付控制${_opsShopName.isNotEmpty ? '（$_opsShopName）' : ''}',
            '凭据与接入引导${detected.isNotEmpty ? ' · 已识别 ${detected.length} 个' : ''}',
          ],
          selectedIndex: _tab,
          onSelect: (i) => setState(() => _tab = i),
          trailing: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              if (_opsDirty)
                const Padding(
                  padding: EdgeInsets.only(right: 8),
                  child: V21Badge('有未保存开关修改', tone: V21Tone.warn),
                ),
              TextButton.icon(
                onPressed: () => _loadConfig(explicitShopId: _opsShopId),
                icon: const Icon(Icons.refresh_rounded, size: 15),
                label: const Text('刷新识别', style: TextStyle(fontSize: 12)),
              ),
            ],
          ),
        ),
        Expanded(
          child: LayoutBuilder(
            builder: (context, constraints) {
              final wide = constraints.maxWidth >= 980;
              return SingleChildScrollView(
                padding: const EdgeInsets.all(16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    _buildStatusBanner(context, detected),
                    const SizedBox(height: 14),
                    _buildKpiStrip(context, detected, storeMatrix),
                    const SizedBox(height: 14),
                    if (_tab == 0)
                      _buildOperationsTab(context, wide, detected, storeMatrix)
                    else
                      _buildCredentialsTab(context, wide, detected),
                  ],
                ),
              );
            },
          ),
        ),
      ],
    );
  }

  Widget _buildStatusBanner(
    BuildContext context,
    List<Map<String, dynamic>> detected,
  ) {
    final status = v21Str(_config['status'], 'UNCONFIGURED');
    final configured = v21Bool(_config['configured']);
    final enabled = v21Bool(_config['enabled']);
    final autoDetected = v21Bool(_config['autoDetected']);
    final usingGlobalFallback = v21Bool(_config['usingGlobalFallback']);
    final canAdopt = v21Bool(_config['canAdoptDetected']);
    final effectiveAppId = v21Str(_config['effectiveAppId'], v21Str(_config['appId'], ''));
    final mchIds = (_config['effectiveMchIds'] is List)
        ? (_config['effectiveMchIds'] as List)
            .map((e) => '$e'.trim())
            .where((s) => s.isNotEmpty)
            .toList()
        : const <String>[];
    final tenant = v21Map(_config['tenant']);
    final tenantName = v21Str(tenant['name'], '');
    final tenantCode = v21Str(tenant['tenantCode'], '');
    final planCode = v21Str(tenant['planCode'], '');
    final mpName = v21Str(_config['miniProgramName'], tenantName);
    final lastVerifiedAt = v21Str(_config['lastVerifiedAt'], '');
    final lastVerifyStatus = v21Str(_config['lastVerifyStatus'], '');

    final tenantTag = [
      if (tenantName.isNotEmpty) tenantName,
      if (tenantCode.isNotEmpty) tenantCode,
      if (planCode.isNotEmpty) planCode,
    ].join(' · ');

    Color accentColor;
    IconData icon;
    String title;
    String subtitle;

    if (status == 'ACTIVE' && enabled && configured) {
      accentColor = context.v21Success;
      icon = Icons.verified_rounded;
      title = '租户微信小程序已独立启用并正常运行${mpName.isNotEmpty ? ' · $mpName' : ''}';
      subtitle = 'AppID：$effectiveAppId'
          '${mchIds.isNotEmpty ? '  |  关联商户号：${mchIds.join(' / ')}' : ''}'
          '${lastVerifiedAt.isNotEmpty ? '  |  最近连通校验：$lastVerifyStatus ($lastVerifiedAt)' : ''}';
    } else if (autoDetected || usingGlobalFallback) {
      accentColor = context.v21Accent;
      icon = Icons.auto_awesome_rounded;
      title = '已自动识别到当前 SaaS 租户正在运行的小程序${mpName.isNotEmpty ? ' · $mpName' : ''}';
      subtitle = '识别到 AppID：${effectiveAppId.isNotEmpty ? effectiveAppId : v21Str(_config['globalFallbackAppId'], '-')}'
          '${mchIds.isNotEmpty ? '  |  已绑定门店商户号：${mchIds.join(' / ')}' : ''}'
          '  |  可直接在下方控制各门店点餐与支付渠道，或点击右侧一键同步到租户独立配置。';
    } else if (configured && !enabled) {
      accentColor = context.v21Warn;
      icon = Icons.pause_circle_outline_rounded;
      title = '小程序凭据已填写，但租户服务尚未启用';
      subtitle = '小程序端当前无法使用该租户独立登录与发码凭据。建议先在「凭据与接入引导」完成微信连通性测试后一键启用。';
    } else {
      accentColor = context.v21Warn;
      icon = Icons.rocket_launch_outlined;
      title = '尚未检测到已开通的微信小程序';
      subtitle = '请切换到「凭据与接入引导」按 4 步指引注册并填写 AppID 与 AppSecret；门店级点餐与支付开关仍可提前配置。';
    }

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
      decoration: BoxDecoration(
        color: accentColor.withValues(alpha: 0.08),
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: accentColor.withValues(alpha: 0.35)),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.center,
        children: [
          Container(
            width: 40,
            height: 40,
            decoration: BoxDecoration(
              color: accentColor.withValues(alpha: 0.14),
              borderRadius: BorderRadius.circular(9),
            ),
            child: Icon(icon, color: accentColor, size: 22),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Wrap(
                  spacing: 8,
                  runSpacing: 4,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Text(
                      title,
                      style: TextStyle(
                        fontSize: 14,
                        fontWeight: FontWeight.w700,
                        color: context.v21Ink,
                      ),
                    ),
                    if (tenantTag.isNotEmpty)
                      V21Badge('SaaS 租户：$tenantTag', tone: V21Tone.info),
                  ],
                ),
                const SizedBox(height: 4),
                Text(
                  subtitle,
                  style: TextStyle(
                    fontSize: 12,
                    color: context.v21Ink2,
                    height: 1.45,
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(width: 12),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              if (canAdopt)
                FilledButton.icon(
                  onPressed: _adopting ? null : () => _adoptDetected(),
                  icon: _adopting
                      ? const SizedBox(
                          width: 14,
                          height: 14,
                          child: CircularProgressIndicator(strokeWidth: 2),
                        )
                      : const Icon(Icons.sync_rounded, size: 16),
                  label: Text(_adopting ? '同步中...' : '一键同步到租户配置'),
                ),
              if (configured)
                OutlinedButton.icon(
                  onPressed: _toggling ? null : () => _quickToggleEnabled(!enabled),
                  icon: Icon(
                    enabled ? Icons.pause_rounded : Icons.play_arrow_rounded,
                    size: 16,
                  ),
                  label: Text(enabled ? '停用小程序服务' : '一键启用'),
                ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildKpiStrip(
    BuildContext context,
    List<Map<String, dynamic>> detected,
    List<Map<String, dynamic>> storeMatrix,
  ) {
    final effectiveAppId = v21Str(_config['effectiveAppId'], v21Str(_config['appId'], ''));
    final configured = v21Bool(_config['configured']);
    final enabled = v21Bool(_config['enabled']);
    final autoDetected = v21Bool(_config['autoDetected']);
    final mchIds = (_config['effectiveMchIds'] is List)
        ? (_config['effectiveMchIds'] as List)
            .map((e) => '$e'.trim())
            .where((s) => s.isNotEmpty)
            .toList()
        : const <String>[];

    final mpPayChannelNames = <String>[
      if (_miniWechatEnabled) '微信',
      if (_miniBalanceEnabled) '余额',
      if (_miniAlipayEnabled) '支付宝',
    ];
    final orderSceneNames = <String>[
      if (_dineInEnabled) '堂食',
      if (_pickupEnabled) '打包',
      if (_takeoutEnabled) '外卖',
    ];

    final tiles = <Widget>[
      V21KpiTile(
        label: '租户已识别小程序',
        value: configured && enabled
            ? '已独立启用'
            : (autoDetected ? '已自动识别 (${detected.length})' : '未开通'),
        sub: effectiveAppId.isNotEmpty ? 'AppID: $effectiveAppId' : '请前往凭据页配置 AppID',
        valueColor: (configured && enabled)
            ? context.v21Success
            : (autoDetected ? context.v21Accent : context.v21Warn),
      ),
      V21KpiTile(
        label: '当前门店小程序点餐',
        value: (_orderingOpen && _miniProgramOrderEnabled) ? '已开放点餐' : '已关闭点餐',
        sub: !_orderingOpen
            ? '门店总营业已打烊（收银台同步受限）'
            : (!_miniProgramOrderEnabled
                ? '已仅关闭小程序端（收银台可正常点单）'
                : '开放场景：${orderSceneNames.isEmpty ? '无' : orderSceneNames.join(' / ')}'),
        valueColor: (_orderingOpen && _miniProgramOrderEnabled)
            ? context.v21Success
            : context.v21Danger,
      ),
      V21KpiTile(
        label: '当前门店小程序线上支付',
        value: _miniPayEnabled ? '已开启' : '已关闭',
        sub: _miniPayEnabled
            ? '可用渠道：${mpPayChannelNames.isEmpty ? '未开子渠道' : mpPayChannelNames.join(' / ')}'
            : '顾客下单后仅提示：${_payDisabledMsgCtrl.text.trim()}',
        valueColor: _miniPayEnabled ? context.v21Success : context.v21Warn,
      ),
      V21KpiTile(
        label: 'SaaS 覆盖门店与商户号',
        value: '${storeMatrix.isNotEmpty ? storeMatrix.length : 1} 家门店',
        sub: mchIds.isNotEmpty ? '活跃商户号：${mchIds.join(' / ')}' : '尚未检测到活跃支付商户号',
        valueColor: context.v21Accent,
      ),
    ];

    return LayoutBuilder(
      builder: (context, constraints) {
        final cols = constraints.maxWidth >= 880
            ? 4
            : (constraints.maxWidth >= 520 ? 2 : 1);
        final w = (constraints.maxWidth - (cols - 1) * 12) / cols;
        return Wrap(
          spacing: 12,
          runSpacing: 12,
          children: [
            for (final t in tiles) SizedBox(width: w, child: t),
          ],
        );
      },
    );
  }

  // ==================== TAB 0: 点餐与支付控制 ====================

  Widget _buildOperationsTab(
    BuildContext context,
    bool wide,
    List<Map<String, dynamic>> detected,
    List<Map<String, dynamic>> storeMatrix,
  ) {
    final orderingCard = _buildOrderingControlCard(context);
    final paymentCard = _buildPaymentControlCard(context);

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (detected.isNotEmpty) ...[
          _buildDetectedMiniProgramsCard(context, detected),
          const SizedBox(height: 14),
        ],
        if (wide)
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Expanded(flex: 5, child: orderingCard),
              const SizedBox(width: 14),
              Expanded(flex: 6, child: paymentCard),
            ],
          )
        else ...[
          orderingCard,
          const SizedBox(height: 14),
          paymentCard,
        ],
        const SizedBox(height: 14),
        _buildSaveOperationsBar(context),
        if (storeMatrix.isNotEmpty) ...[
          const SizedBox(height: 14),
          _buildStoreMatrixCard(context, storeMatrix),
        ],
      ],
    );
  }

  Widget _buildDetectedMiniProgramsCard(
    BuildContext context,
    List<Map<String, dynamic>> detected,
  ) {
    return V21Card(
      title: '自动识别到的 SaaS 租户小程序（${detected.length}）',
      subtitle: '系统自动扫描当前租户独立配置、各门店已生效支付商户配置（t_payment_merchant_config）与运行凭据',
      child: Column(
        children: [
          for (var i = 0; i < detected.length; i++) ...[
            if (i > 0) const SizedBox(height: 10),
            _buildDetectedRow(context, detected[i]),
          ],
        ],
      ),
    );
  }

  Widget _buildDetectedRow(BuildContext context, Map<String, dynamic> item) {
    final platform = v21Str(item['platform'], 'WECHAT');
    final platformLabel = v21Str(item['platformLabel'], '微信小程序');
    final appId = v21Str(item['appId'], '');
    final mpName = v21Str(item['miniProgramName'], '');
    final sourceLabel = v21Str(item['sourceLabel'], '');
    final active = v21Bool(item['active']);
    final hasSecret = v21Bool(item['hasSecret']);
    final adopted = v21Bool(item['adopted']);
    final canAdopt = v21Bool(item['canOneClickAdopt']);
    final mchIds = (item['mchIds'] is List)
        ? (item['mchIds'] as List).map((e) => '$e'.trim()).where((s) => s.isNotEmpty).toList()
        : const <String>[];
    final boundShops = v21List(item['boundShops']);
    final shopNames = boundShops.map((s) => v21Str(s['shopName'], '')).where((s) => s.isNotEmpty).toList();

    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: context.v21Subtle,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: context.v21Border),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.center,
        children: [
          Container(
            width: 36,
            height: 36,
            alignment: Alignment.center,
            decoration: BoxDecoration(
              color: (platform == 'ALIPAY' ? context.v21Accent : context.v21Success)
                  .withValues(alpha: 0.14),
              borderRadius: BorderRadius.circular(8),
            ),
            child: Icon(
              platform == 'ALIPAY' ? Icons.account_balance_wallet_outlined : Icons.qr_code_2_rounded,
              size: 19,
              color: platform == 'ALIPAY' ? context.v21Accent : context.v21Success,
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Wrap(
                  spacing: 8,
                  runSpacing: 4,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Text(
                      '$platformLabel${mpName.isNotEmpty ? ' · $mpName' : ''}',
                      style: TextStyle(
                        fontSize: 13,
                        fontWeight: FontWeight.w700,
                        color: context.v21Ink,
                      ),
                    ),
                    V21Badge(appId, tone: V21Tone.info),
                    V21Badge(
                      adopted ? '已同步租户独立配置' : (active ? '运行中（已识别）' : '待完善凭据'),
                      tone: adopted ? V21Tone.ok : (active ? V21Tone.info : V21Tone.warn),
                    ),
                    V21Badge(
                      hasSecret ? 'AppSecret 已就绪' : '需补充 AppSecret',
                      tone: hasSecret ? V21Tone.ok : V21Tone.warn,
                    ),
                  ],
                ),
                const SizedBox(height: 4),
                Text(
                  '识别来源：$sourceLabel'
                  '${mchIds.isNotEmpty ? '  ·  关联商户号：${mchIds.join(' / ')}' : ''}'
                  '${shopNames.isNotEmpty ? '  ·  绑定门店：${shopNames.join('、')}' : ''}',
                  style: TextStyle(fontSize: 11.5, color: context.v21Ink2, height: 1.4),
                ),
              ],
            ),
          ),
          const SizedBox(width: 10),
          Wrap(
            spacing: 8,
            runSpacing: 6,
            children: [
              if (canAdopt)
                FilledButton.tonalIcon(
                  onPressed: _adopting
                      ? null
                      : () => _adoptDetected(
                            appId: appId,
                            mchId: mchIds.isNotEmpty ? mchIds.first : null,
                            name: mpName,
                          ),
                  icon: const Icon(Icons.sync_rounded, size: 15),
                  label: const Text('一键同步', style: TextStyle(fontSize: 12)),
                ),
              OutlinedButton.icon(
                onPressed: () {
                  setState(() {
                    _appIdCtrl.text = appId;
                    if (mchIds.isNotEmpty && _mchIdCtrl.text.trim().isEmpty) {
                      _mchIdCtrl.text = mchIds.first;
                    }
                    if (mpName.isNotEmpty && _nameCtrl.text.trim().isEmpty) {
                      _nameCtrl.text = mpName;
                    }
                    _tab = 1;
                  });
                },
                icon: const Icon(Icons.tune_rounded, size: 15),
                label: const Text('查看凭据', style: TextStyle(fontSize: 12)),
              ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildOrderingControlCard(BuildContext context) {
    return V21Card(
      title: '小程序点餐与接单控制（$_opsShopName）',
      subtitle: '独立控制顾客在小程序端的点餐权限，支持只关小程序点餐而保持收银台正常营业',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _buildSwitchRow(
            context,
            title: '开放小程序自助点餐（总开关）',
            subtitle: '关闭后顾客在小程序端无法提交新订单或加菜；收银台点单与结账不受影响',
            value: _miniProgramOrderEnabled,
            badgeText: _miniProgramOrderEnabled ? '已开放' : '已关闭',
            badgeTone: _miniProgramOrderEnabled ? V21Tone.ok : V21Tone.danger,
            highlight: true,
            onChanged: (v) => _markOpsDirty(() => _miniProgramOrderEnabled = v),
          ),
          const SizedBox(height: 10),
          _buildGroupLabel(context, '小程序细分点餐场景'),
          const SizedBox(height: 6),
          _buildSwitchRow(
            context,
            title: '堂食扫码点餐',
            subtitle: '控制顾客扫码桌台码提交堂食订单与加菜',
            value: _dineInEnabled,
            enabled: _miniProgramOrderEnabled,
            onChanged: (v) => _markOpsDirty(() => _dineInEnabled = v),
          ),
          const SizedBox(height: 6),
          _buildSwitchRow(
            context,
            title: '打包 / 到店自提点餐',
            subtitle: '控制小程序端选择“打包/自提”场景下单',
            value: _pickupEnabled,
            enabled: _miniProgramOrderEnabled,
            onChanged: (v) => _markOpsDirty(() => _pickupEnabled = v),
          ),
          const SizedBox(height: 6),
          _buildSwitchRow(
            context,
            title: '小程序外卖点餐',
            subtitle: '联动门店外卖配置（t_shop_takeout_config.enabled），关闭后小程序隐藏/拦截外卖',
            value: _takeoutEnabled,
            onChanged: (v) => _markOpsDirty(() => _takeoutEnabled = v),
          ),
          const SizedBox(height: 12),
          TextField(
            controller: _mpOrderClosedMsgCtrl,
            onChanged: (_) {
              if (!_opsDirty) setState(() => _opsDirty = true);
            },
            decoration: const InputDecoration(
              labelText: '关闭小程序点餐时的顾客提示语',
              hintText: '例如：当前门店暂未开放小程序点餐，请联系服务员点单',
            ),
          ),
          const Divider(height: 22),
          _buildGroupLabel(context, '门店级联动状态'),
          const SizedBox(height: 6),
          _buildSwitchRow(
            context,
            title: '门店总营业接单（打烊开关）',
            subtitle: '对应 t_shop.ordering_open；关闭后小程序与收银台均提示门店打烊',
            value: _orderingOpen,
            badgeText: _orderingOpen ? '营业中' : '已打烊',
            badgeTone: _orderingOpen ? V21Tone.ok : V21Tone.warn,
            onChanged: (v) => _markOpsDirty(() => _orderingOpen = v),
          ),
          const SizedBox(height: 6),
          _buildSwitchRow(
            context,
            title: '小程序审核展示模式',
            subtitle: '对应 t_shop.ordering_review；小程序提审微信时按需开启',
            value: _orderingReview,
            onChanged: (v) => _markOpsDirty(() => _orderingReview = v),
          ),
        ],
      ),
    );
  }

  Widget _buildPaymentControlCard(BuildContext context) {
    final canEnableCombined = _cashierBaseChannelCount >= 2;
    return V21Card(
      title: '线上支付与全渠道支付控制（$_opsShopName）',
      subtitle: '实时联动 t_payment_capability 与 /config/payment-capabilities，支持单独关闭小程序线上支付或各支付渠道',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _buildSwitchRow(
            context,
            title: '开启小程序线上支付（总开关）',
            subtitle: '关闭后顾客在小程序下单仅提交订单，无法线上支付（如餐后到前台结账场景）',
            value: _miniPayEnabled,
            badgeText: _miniPayEnabled ? '已开启' : '已关闭',
            badgeTone: _miniPayEnabled ? V21Tone.ok : V21Tone.danger,
            highlight: true,
            onChanged: (v) => _markOpsDirty(() => _miniPayEnabled = v),
          ),
          const SizedBox(height: 8),
          _buildGroupLabel(context, '小程序端支付子渠道'),
          const SizedBox(height: 6),
          _buildSwitchRow(
            context,
            title: '小程序微信支付（JSAPI）',
            subtitle: _miniWechatAvailable
                ? '微信支付商户配置已就绪，顾客可在小程序内发起微信付款'
                : (_miniWechatHint.isNotEmpty
                    ? _miniWechatHint
                    : '尚未配置完整的微信支付商户参数（请在财务与结算完善）'),
            value: _miniWechatEnabled,
            enabled: _miniPayEnabled && (_miniWechatAvailable || _miniWechatEnabled),
            badgeText: _miniWechatAvailable ? '商户就绪' : '缺商户参数',
            badgeTone: _miniWechatAvailable ? V21Tone.ok : V21Tone.warn,
            onChanged: (v) => _markOpsDirty(() => _miniWechatEnabled = v),
          ),
          const SizedBox(height: 6),
          _buildSwitchRow(
            context,
            title: '小程序会员余额支付',
            subtitle: '允许储值会员在小程序端使用账户余额结账',
            value: _miniBalanceEnabled,
            enabled: _miniPayEnabled,
            onChanged: (v) => _markOpsDirty(() => _miniBalanceEnabled = v),
          ),
          const SizedBox(height: 6),
          _buildSwitchRow(
            context,
            title: '小程序支付宝支付',
            subtitle: '控制小程序端支付宝支付入口是否开放',
            value: _miniAlipayEnabled,
            enabled: _miniPayEnabled,
            onChanged: (v) => _markOpsDirty(() => _miniAlipayEnabled = v),
          ),
          const SizedBox(height: 10),
          TextField(
            controller: _payDisabledMsgCtrl,
            onChanged: (_) {
              if (!_opsDirty) setState(() => _opsDirty = true);
            },
            decoration: const InputDecoration(
              labelText: '关闭线上支付时的顾客提示语',
              hintText: '例如：请联系服务员结账 / 本店支持餐后前台买单',
            ),
          ),
          const Divider(height: 22),
          _buildGroupLabel(context, '其他渠道支付（收银端 & 线下收款码）'),
          const SizedBox(height: 6),
          _buildSwitchRow(
            context,
            title: '收银台收款总开关',
            subtitle: '控制 POS 收银端电子支付与会员余额结账总入口',
            value: _cashierPayEnabled,
            badgeText: _cashierPayEnabled ? '已开启' : '已关闭',
            badgeTone: _cashierPayEnabled ? V21Tone.ok : V21Tone.warn,
            onChanged: (v) => _markOpsDirty(() => _cashierPayEnabled = v),
          ),
          const SizedBox(height: 8),
          LayoutBuilder(
            builder: (context, constraints) {
              final twoCol = constraints.maxWidth >= 520;
              final items = <Widget>[
                _buildCompactChannelSwitch(
                  context,
                  label: '收银微信支付',
                  value: _cashierWechatEnabled,
                  enabled: _cashierPayEnabled,
                  onChanged: (v) => _markOpsDirty(() => _cashierWechatEnabled = v),
                ),
                _buildCompactChannelSwitch(
                  context,
                  label: '收银支付宝支付',
                  value: _cashierAlipayEnabled,
                  enabled: _cashierPayEnabled,
                  onChanged: (v) => _markOpsDirty(() => _cashierAlipayEnabled = v),
                ),
                _buildCompactChannelSwitch(
                  context,
                  label: '收银余额支付',
                  value: _cashierBalanceEnabled,
                  enabled: _cashierPayEnabled,
                  onChanged: (v) => _markOpsDirty(() => _cashierBalanceEnabled = v),
                ),
                _buildCompactChannelSwitch(
                  context,
                  label: '收银组合支付',
                  hint: canEnableCombined ? null : '需开≥2个基础渠道',
                  value: canEnableCombined && _cashierCombinedEnabled,
                  enabled: _cashierPayEnabled && canEnableCombined,
                  onChanged: (v) => _markOpsDirty(() => _cashierCombinedEnabled = v),
                ),
                _buildCompactChannelSwitch(
                  context,
                  label: '线下微信收款码',
                  value: _cashierWechatQrEnabled,
                  enabled: true,
                  onChanged: (v) => _markOpsDirty(() => _cashierWechatQrEnabled = v),
                ),
                _buildCompactChannelSwitch(
                  context,
                  label: '线下支付宝收款码',
                  value: _cashierAlipayQrEnabled,
                  enabled: true,
                  onChanged: (v) => _markOpsDirty(() => _cashierAlipayQrEnabled = v),
                ),
              ];
              final w = twoCol ? (constraints.maxWidth - 8) / 2 : constraints.maxWidth;
              return Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  for (final item in items) SizedBox(width: w, child: item),
                ],
              );
            },
          ),
        ],
      ),
    );
  }

  Widget _buildSaveOperationsBar(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(
          color: _opsDirty ? context.v21Primary.withValues(alpha: 0.5) : context.v21Border,
        ),
      ),
      child: Row(
        children: [
          Icon(
            _opsDirty ? Icons.edit_notifications_outlined : Icons.check_circle_outline_rounded,
            size: 18,
            color: _opsDirty ? context.v21Primary : context.v21Success,
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Text(
              _opsDirty
                  ? '门店「$_opsShopName」有未保存的点餐/支付开关变更，点击保存后将立即同步至小程序与收银台。'
                  : '门店「$_opsShopName」的点餐与支付开关已与服务端保持同步。',
              style: TextStyle(fontSize: 12.5, color: context.v21Ink2),
            ),
          ),
          const SizedBox(width: 12),
          if (_opsDirty)
            OutlinedButton(
              onPressed: _savingOps
                  ? null
                  : () => setState(() => _applyOperationsFromConfig(_config)),
              child: const Text('还原修改'),
            ),
          const SizedBox(width: 8),
          FilledButton.icon(
            onPressed: _savingOps ? null : _saveOperations,
            icon: _savingOps
                ? const SizedBox(
                    width: 14,
                    height: 14,
                    child: CircularProgressIndicator(strokeWidth: 2),
                  )
                : const Icon(Icons.save_rounded, size: 16),
            label: Text(_savingOps ? '保存生效中...' : '保存当前门店点餐与支付设置'),
          ),
        ],
      ),
    );
  }

  Widget _buildStoreMatrixCard(
    BuildContext context,
    List<Map<String, dynamic>> storeMatrix,
  ) {
    return V21Card(
      title: '租户全门店小程序点餐与支付状态总览（${storeMatrix.length} 家门店）',
      subtitle: '按门店实时汇总营业状态、小程序点餐开关、外卖与线上/收银支付能力；点击右侧按钮可快速切换编辑对应门店',
      child: LayoutBuilder(
        builder: (context, constraints) {
          return SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            child: ConstrainedBox(
              constraints: BoxConstraints(minWidth: constraints.maxWidth),
              child: DataTable(
                showCheckboxColumn: false,
                columns: const [
                  DataColumn(label: Text('门店')),
                  DataColumn(label: Text('门店总营业')),
                  DataColumn(label: Text('小程序点餐')),
                  DataColumn(label: Text('小程序外卖')),
                  DataColumn(label: Text('小程序线上支付')),
                  DataColumn(label: Text('小程序微信/余额')),
                  DataColumn(label: Text('收银台支付')),
                  DataColumn(label: Text('绑定商户号')),
                  DataColumn(label: Text('操作')),
                ],
                rows: [
                  for (final s in storeMatrix)
                    () {
                      final sid = v21Int(s['shopId']);
                      final isCurrent = sid == _opsShopId;
                      final shopOpen = v21Bool(s['orderingOpen'], true);
                      final mpOrder = v21Bool(s['miniProgramOrderEnabled'], true);
                      final takeout = v21Bool(s['takeoutEnabled']);
                      final mpPay = v21Bool(s['miniProgramPayEnabled'], true);
                      final mpWx = v21Bool(s['miniProgramWechatEnabled']);
                      final mpBal = v21Bool(s['miniProgramBalanceEnabled']);
                      final cashierPay = v21Bool(s['cashierPayEnabled'], true);
                      final mchs = (s['mchIds'] is List)
                          ? (s['mchIds'] as List).map((e) => '$e').where((x) => x.isNotEmpty).toList()
                          : const <String>[];
                      return DataRow(
                        selected: isCurrent,
                        cells: [
                          DataCell(Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Text(
                                v21Str(s['shopName'], '门店 #$sid'),
                                style: const TextStyle(fontWeight: FontWeight.w600),
                              ),
                              if (isCurrent) ...[
                                const SizedBox(width: 6),
                                const V21Badge('当前编辑', tone: V21Tone.info),
                              ],
                            ],
                          )),
                          DataCell(V21Badge(
                            shopOpen ? '营业中' : '已打烊',
                            tone: shopOpen ? V21Tone.ok : V21Tone.warn,
                          )),
                          DataCell(V21Badge(
                            mpOrder ? '已开放' : '已关闭',
                            tone: mpOrder ? V21Tone.ok : V21Tone.danger,
                          )),
                          DataCell(V21Badge(
                            takeout ? '开启' : '关闭',
                            tone: takeout ? V21Tone.ok : V21Tone.neutral,
                          )),
                          DataCell(V21Badge(
                            mpPay ? '已开启' : '已关闭',
                            tone: mpPay ? V21Tone.ok : V21Tone.danger,
                          )),
                          DataCell(Text(
                            '微信:${mpWx ? '开' : '关'} / 余额:${mpBal ? '开' : '关'}',
                            style: TextStyle(fontSize: 12, color: context.v21Ink2),
                          )),
                          DataCell(V21Badge(
                            cashierPay ? '开启' : '关闭',
                            tone: cashierPay ? V21Tone.ok : V21Tone.warn,
                          )),
                          DataCell(Text(
                            mchs.isEmpty ? '-' : mchs.join(' / '),
                            style: const TextStyle(fontFamily: 'monospace', fontSize: 12),
                          )),
                          DataCell(
                            isCurrent
                                ? Text('编辑中', style: TextStyle(fontSize: 12, color: context.v21Ink3))
                                : TextButton(
                                    onPressed: () => _loadConfig(explicitShopId: sid),
                                    child: const Text('切换配置', style: TextStyle(fontSize: 12)),
                                  ),
                          ),
                        ],
                      );
                    }(),
                ],
              ),
            ),
          );
        },
      ),
    );
  }

  // ==================== TAB 1: 凭据与接入引导 ====================

  Widget _buildCredentialsTab(
    BuildContext context,
    bool wide,
    List<Map<String, dynamic>> detected,
  ) {
    if (wide) {
      return Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(
            flex: 5,
            child: Column(
              children: [
                _buildOnboardingGuideCard(context),
                const SizedBox(height: 14),
                _buildReadinessChecklistCard(context),
              ],
            ),
          ),
          const SizedBox(width: 14),
          Expanded(
            flex: 6,
            child: _buildConfigFormCard(context, detected),
          ),
        ],
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _buildConfigFormCard(context, detected),
        const SizedBox(height: 14),
        _buildOnboardingGuideCard(context),
        const SizedBox(height: 14),
        _buildReadinessChecklistCard(context),
      ],
    );
  }

  Widget _buildOnboardingGuideCard(BuildContext context) {
    final steps = v21List(_config['setupSteps']);
    final completedCount = steps.where((s) => v21Bool(s['done'])).length;
    final recommendedDomain =
        v21Str(_config['recommendedServerDomain'], 'https://your-api-domain.com');

    return V21Card(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          _buildSectionHeader(
            context,
            title: '小程序开通与配置引导',
            subtitle: '已完成 $completedCount / ${steps.isEmpty ? 4 : steps.length} 步 · 新租户按顺序操作即可上线',
          ),
          const SizedBox(height: 12),
          Container(
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: context.v21Subtle,
              borderRadius: BorderRadius.circular(8),
              border: Border.all(color: context.v21Border),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Icon(Icons.public_rounded, size: 15, color: context.v21Primary),
                    const SizedBox(width: 6),
                    Text(
                      '微信公众平台官网',
                      style: TextStyle(
                        fontSize: 12,
                        fontWeight: FontWeight.w600,
                        color: context.v21Ink,
                      ),
                    ),
                    const Spacer(),
                    TextButton.icon(
                      style: TextButton.styleFrom(
                        visualDensity: VisualDensity.compact,
                        padding: const EdgeInsets.symmetric(horizontal: 8),
                      ),
                      onPressed: () =>
                          _copyText('https://mp.weixin.qq.com', '微信公众平台网址'),
                      icon: const Icon(Icons.copy_rounded, size: 14),
                      label: const Text('复制网址', style: TextStyle(fontSize: 11.5)),
                    ),
                  ],
                ),
                Text(
                  'https://mp.weixin.qq.com（请准备营业执照、法人/管理员微信与对公账户或微信认证资料）',
                  style: TextStyle(fontSize: 11.5, color: context.v21Ink2),
                ),
                const Divider(height: 16),
                Row(
                  children: [
                    Icon(Icons.dns_outlined, size: 15, color: context.v21Primary),
                    const SizedBox(width: 6),
                    Text(
                      '推荐服务器合法域名（request / uploadFile / downloadFile）',
                      style: TextStyle(
                        fontSize: 12,
                        fontWeight: FontWeight.w600,
                        color: context.v21Ink,
                      ),
                    ),
                    const Spacer(),
                    TextButton.icon(
                      style: TextButton.styleFrom(
                        visualDensity: VisualDensity.compact,
                        padding: const EdgeInsets.symmetric(horizontal: 8),
                      ),
                      onPressed: () => _copyText(recommendedDomain, '服务器合法域名'),
                      icon: const Icon(Icons.copy_rounded, size: 14),
                      label: const Text('复制域名', style: TextStyle(fontSize: 11.5)),
                    ),
                  ],
                ),
                SelectableText(
                  recommendedDomain,
                  style: TextStyle(
                    fontSize: 12,
                    fontFamily: 'monospace',
                    fontWeight: FontWeight.w600,
                    color: context.v21Primary,
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 14),
          for (var i = 0; i < steps.length; i++) ...[
            _buildStepItem(context, steps[i], isLast: i == steps.length - 1),
          ],
        ],
      ),
    );
  }

  Widget _buildStepItem(
    BuildContext context,
    Map<String, dynamic> step, {
    required bool isLast,
  }) {
    final idx = v21Int(step['index'], 1);
    final title = v21Str(step['title'], '');
    final desc = v21Str(step['description'], '');
    final done = v21Bool(step['done']);

    return Padding(
      padding: EdgeInsets.only(bottom: isLast ? 0 : 12),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Container(
            width: 24,
            height: 24,
            alignment: Alignment.center,
            decoration: BoxDecoration(
              color: done
                  ? context.v21Success
                  : context.v21Primary.withValues(alpha: 0.12),
              shape: BoxShape.circle,
            ),
            child: done
                ? const Icon(Icons.check, size: 14, color: Colors.white)
                : Text(
                    '$idx',
                    style: TextStyle(
                      fontSize: 11.5,
                      fontWeight: FontWeight.w700,
                      color: context.v21Primary,
                    ),
                  ),
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Text(
                      title,
                      style: TextStyle(
                        fontSize: 13,
                        fontWeight: FontWeight.w600,
                        color: context.v21Ink,
                      ),
                    ),
                    const SizedBox(width: 8),
                    if (done)
                      Container(
                        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 1),
                        decoration: BoxDecoration(
                          color: context.v21Success.withValues(alpha: 0.12),
                          borderRadius: BorderRadius.circular(999),
                        ),
                        child: Text(
                          '已完成',
                          style: TextStyle(
                            fontSize: 10.5,
                            fontWeight: FontWeight.w600,
                            color: context.v21Success,
                          ),
                        ),
                      ),
                  ],
                ),
                const SizedBox(height: 3),
                Text(
                  desc,
                  style: TextStyle(
                    fontSize: 12,
                    color: context.v21Ink2,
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

  Widget _buildReadinessChecklistCard(BuildContext context) {
    final effectiveAppId = v21Str(_config['appId'], v21Str(_config['effectiveAppId'], ''));
    final appIdOk = _appIdRegex.hasMatch(effectiveAppId);
    final secretOk = v21Bool(_config['hasAppSecret']) || v21Bool(_config['usingGlobalFallback']);
    final verifyOk = v21Str(_config['lastVerifyStatus'], '') == 'OK';
    final enabled = v21Bool(_config['enabled']) || v21Bool(_config['usingGlobalFallback']);
    final mchIdFilled = v21Str(_config['mchId'], v21Str(_config['effectiveMchId'], '')).isNotEmpty;

    Widget row(String label, bool ok, String hint) {
      return Padding(
        padding: const EdgeInsets.symmetric(vertical: 6),
        child: Row(
          children: [
            Icon(
              ok ? Icons.check_circle_rounded : Icons.radio_button_unchecked,
              size: 16,
              color: ok ? context.v21Success : context.v21Ink3,
            ),
            const SizedBox(width: 8),
            Expanded(
              child: Text(
                label,
                style: TextStyle(
                  fontSize: 12.5,
                  fontWeight: FontWeight.w600,
                  color: context.v21Ink,
                ),
              ),
            ),
            Text(
              hint,
              style: TextStyle(
                fontSize: 11.5,
                color: ok ? context.v21Success : context.v21Ink2,
              ),
            ),
          ],
        ),
      );
    }

    return V21Card(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          _buildSectionHeader(
            context,
            title: '上线前配置自检',
            subtitle: '确认以下关键项均就绪后即可提审发布小程序',
          ),
          const SizedBox(height: 8),
          row('AppID 格式校验', appIdOk, appIdOk ? '已通过 ($effectiveAppId)' : '待填写'),
          row('AppSecret 安全存储', secretOk, secretOk ? '已就绪' : '待填写'),
          row('微信接口连通性校验', verifyOk, verifyOk ? '已通过' : '建议测试'),
          row('租户小程序启用状态', enabled, enabled ? '运行中' : '未开启'),
          row(
            '关联微信支付商户号',
            mchIdFilled,
            mchIdFilled ? '已关联（可在财务与结算核对证书）' : '选填（线上支付需配置）',
          ),
        ],
      ),
    );
  }

  Widget _buildConfigFormCard(
    BuildContext context,
    List<Map<String, dynamic>> detected,
  ) {
    final hasSavedSecret = v21Bool(_config['hasAppSecret']);
    final maskedSecret = v21Str(_config['appSecretMasked'], '');
    final cipherReady = v21Bool(_config['cipherReady'], true);
    final lastVerifyStatus = v21Str(_config['lastVerifyStatus'], '');
    final lastVerifyMessage = v21Str(_config['lastVerifyMessage'], '');
    final lastVerifiedAt = v21Str(_config['lastVerifiedAt'], '');
    final canAdopt = v21Bool(_config['canAdoptDetected']);
    final effectiveAppId = v21Str(_config['effectiveAppId'], '');
    final effectiveMchId = v21Str(_config['effectiveMchId'], '');

    return V21Card(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: _buildSectionHeader(
                  context,
                  title: '小程序凭据与运行配置',
                  subtitle: 'AppSecret 由服务端以 AES-256-GCM 租户隔离加密保存，绝不明文回传',
                ),
              ),
              if (canAdopt && effectiveAppId.isNotEmpty)
                OutlinedButton.icon(
                  onPressed: _adopting ? null : () => _adoptDetected(),
                  icon: const Icon(Icons.auto_fix_high_rounded, size: 15),
                  label: const Text('同步识别结果', style: TextStyle(fontSize: 12)),
                ),
            ],
          ),
          const SizedBox(height: 12),
          if (!cipherReady)
            Container(
              margin: const EdgeInsets.only(bottom: 12),
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: context.v21Danger.withValues(alpha: 0.08),
                borderRadius: BorderRadius.circular(8),
                border: Border.all(color: context.v21Danger.withValues(alpha: 0.35)),
              ),
              child: Text(
                '服务端尚未配置凭据加密主密钥（MINIPROGRAM_CREDENTIAL_MASTER_KEY / PAYMENT_CONFIG_MASTER_KEY），保存 AppSecret 将被拦截，请先在服务端环境变量中配置。',
                style: TextStyle(fontSize: 12, color: context.v21Danger),
              ),
            ),
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
            decoration: BoxDecoration(
              color: context.v21Subtle,
              borderRadius: BorderRadius.circular(8),
              border: Border.all(color: context.v21Border),
            ),
            child: Row(
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        '启用本租户微信小程序服务',
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w600,
                          color: context.v21Ink,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        '开启后，微信登录、桌台码/领券码生成与订阅消息将立即使用下方凭据',
                        style: TextStyle(fontSize: 11.5, color: context.v21Ink2),
                      ),
                    ],
                  ),
                ),
                Switch(
                  value: _enabled,
                  onChanged: (v) => setState(() => _enabled = v),
                ),
              ],
            ),
          ),
          const SizedBox(height: 14),
          TextField(
            controller: _nameCtrl,
            decoration: const InputDecoration(
              labelText: '小程序名称（选填）',
              hintText: '例如：XX 餐厅自助点餐',
            ),
          ),
          const SizedBox(height: 12),
          TextField(
            controller: _appIdCtrl,
            decoration: InputDecoration(
              labelText: '小程序 AppID（必填）',
              hintText: effectiveAppId.isNotEmpty
                  ? '已自动识别：$effectiveAppId（可直接填入或点击上方一键同步）'
                  : 'wx 开头的 18 位开发者 ID，如 wx1234567890abcdef',
              helperText: '位置：微信公众平台 → 开发管理 → 开发设置 → 开发者ID(AppID)',
            ),
          ),
          const SizedBox(height: 12),
          TextField(
            controller: _appSecretCtrl,
            obscureText: _obscureSecret,
            decoration: InputDecoration(
              labelText: '小程序 AppSecret（必填）',
              hintText: hasSavedSecret
                  ? '已加密保存（$maskedSecret），不修改请留空'
                  : '请输入 32 位小程序密钥 AppSecret',
              helperText: hasSavedSecret
                  ? '为保障安全不会回显明文；如需更换密钥直接输入新值并保存即可'
                  : '位置：微信公众平台 → 开发管理 → 开发设置 → 开发者密码(AppSecret)',
              suffixIcon: IconButton(
                tooltip: _obscureSecret ? '显示密钥' : '隐藏密钥',
                icon: Icon(
                  _obscureSecret
                      ? Icons.visibility_outlined
                      : Icons.visibility_off_outlined,
                  size: 18,
                ),
                onPressed: () => setState(() => _obscureSecret = !_obscureSecret),
              ),
            ),
          ),
          const SizedBox(height: 12),
          Row(
            children: [
              Expanded(
                child: TextField(
                  controller: _originalIdCtrl,
                  decoration: const InputDecoration(
                    labelText: '小程序原始 ID（选填）',
                    hintText: 'gh_ 开头，如 gh_1234567890ab',
                  ),
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: TextField(
                  controller: _mchIdCtrl,
                  decoration: InputDecoration(
                    labelText: '关联微信支付商户号（选填）',
                    hintText: effectiveMchId.isNotEmpty
                        ? '已识别商户号：$effectiveMchId'
                        : '例如：1600000000',
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 12),
          Row(
            children: [
              Expanded(
                child: DropdownButtonFormField<String>(
                  key: ValueKey('mp-env-$_envVersion'),
                  initialValue: _envVersion,
                  decoration: const InputDecoration(
                    labelText: '小程序运行环境版本',
                  ),
                  items: const [
                    DropdownMenuItem(value: 'release', child: Text('正式版 (release)')),
                    DropdownMenuItem(value: 'trial', child: Text('体验版 (trial)')),
                    DropdownMenuItem(value: 'develop', child: Text('开发版 (develop)')),
                  ],
                  onChanged: (v) {
                    if (v != null) setState(() => _envVersion = v);
                  },
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: TextField(
                  controller: _serverDomainCtrl,
                  decoration: const InputDecoration(
                    labelText: '自定义服务器域名（选填）',
                    hintText: '留空默认使用系统当前 API 域名',
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 12),
          TextField(
            controller: _remarkCtrl,
            maxLines: 2,
            decoration: const InputDecoration(
              labelText: '备注（选填）',
              hintText: '可记录主体名称、年审到期时间或负责人联系方式',
            ),
          ),
          const SizedBox(height: 16),
          Wrap(
            spacing: 10,
            runSpacing: 10,
            children: [
              FilledButton.icon(
                onPressed: _saving ? null : _saveConfig,
                icon: _saving
                    ? const SizedBox(
                        width: 14,
                        height: 14,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      )
                    : const Icon(Icons.save_outlined, size: 16),
                label: Text(_saving ? '保存中...' : '保存凭据配置'),
              ),
              OutlinedButton.icon(
                onPressed: _verifying ? null : _verifyConnectivity,
                icon: _verifying
                    ? const SizedBox(
                        width: 14,
                        height: 14,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      )
                    : const Icon(Icons.wifi_tethering_rounded, size: 16),
                label: Text(_verifying ? '正在连接微信验证...' : '测试微信连通性'),
              ),
              if (detected.isNotEmpty && _appIdCtrl.text.trim().isEmpty && effectiveAppId.isNotEmpty)
                TextButton.icon(
                  onPressed: () => setState(() {
                    _appIdCtrl.text = effectiveAppId;
                    if (effectiveMchId.isNotEmpty) _mchIdCtrl.text = effectiveMchId;
                  }),
                  icon: const Icon(Icons.input_rounded, size: 15),
                  label: const Text('填入已识别 AppID'),
                ),
            ],
          ),
          if (_lastVerifyResult != null || lastVerifyMessage.isNotEmpty) ...[
            const SizedBox(height: 14),
            _buildVerifyResultBanner(
              context,
              ok: _lastVerifyResult != null
                  ? v21Bool(_lastVerifyResult!['ok'])
                  : lastVerifyStatus == 'OK',
              message: _lastVerifyResult != null
                  ? v21Str(_lastVerifyResult!['message'], '')
                  : lastVerifyMessage,
              verifiedAt: _lastVerifyResult != null
                  ? v21Str(_lastVerifyResult!['verifiedAt'], '')
                  : lastVerifiedAt,
            ),
          ],
        ],
      ),
    );
  }

  // ==================== 共用组件 ====================

  Widget _buildGroupLabel(BuildContext context, String label) {
    return Text(
      label,
      style: TextStyle(
        fontSize: 12,
        fontWeight: FontWeight.w700,
        color: context.v21Ink2,
      ),
    );
  }

  Widget _buildSwitchRow(
    BuildContext context, {
    required String title,
    required String subtitle,
    required bool value,
    required ValueChanged<bool> onChanged,
    bool enabled = true,
    bool highlight = false,
    String? badgeText,
    V21Tone badgeTone = V21Tone.neutral,
  }) {
    return Opacity(
      opacity: enabled ? 1.0 : 0.55,
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
        decoration: BoxDecoration(
          color: highlight
              ? (value
                  ? context.v21Success.withValues(alpha: 0.06)
                  : context.v21Danger.withValues(alpha: 0.06))
              : context.v21Subtle,
          borderRadius: BorderRadius.circular(8),
          border: Border.all(
            color: highlight
                ? (value
                    ? context.v21Success.withValues(alpha: 0.32)
                    : context.v21Danger.withValues(alpha: 0.35))
                : context.v21Border,
          ),
        ),
        child: Row(
          children: [
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Wrap(
                    spacing: 8,
                    runSpacing: 4,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      Text(
                        title,
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w600,
                          color: context.v21Ink,
                        ),
                      ),
                      if (badgeText != null && badgeText.isNotEmpty)
                        V21Badge(badgeText, tone: badgeTone),
                    ],
                  ),
                  const SizedBox(height: 2),
                  Text(
                    subtitle,
                    style: TextStyle(fontSize: 11.5, color: context.v21Ink2, height: 1.35),
                  ),
                ],
              ),
            ),
            const SizedBox(width: 8),
            Switch(
              value: value,
              onChanged: enabled ? onChanged : null,
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildCompactChannelSwitch(
    BuildContext context, {
    required String label,
    required bool value,
    required bool enabled,
    required ValueChanged<bool> onChanged,
    String? hint,
  }) {
    return Opacity(
      opacity: enabled ? 1.0 : 0.55,
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 6),
        decoration: BoxDecoration(
          color: context.v21Subtle,
          borderRadius: BorderRadius.circular(8),
          border: Border.all(color: context.v21Border),
        ),
        child: Row(
          children: [
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(
                    label,
                    style: TextStyle(
                      fontSize: 12.5,
                      fontWeight: FontWeight.w600,
                      color: context.v21Ink,
                    ),
                  ),
                  if (hint != null && hint.isNotEmpty)
                    Text(
                      hint,
                      style: TextStyle(fontSize: 10.5, color: context.v21Warn),
                    ),
                ],
              ),
            ),
            Transform.scale(
              scale: 0.85,
              child: Switch(
                value: value,
                onChanged: enabled ? onChanged : null,
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildSectionHeader(
    BuildContext context, {
    required String title,
    required String subtitle,
  }) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          title,
          style: TextStyle(
            fontSize: 14,
            fontWeight: FontWeight.w700,
            color: context.v21Ink,
          ),
        ),
        const SizedBox(height: 2),
        Text(
          subtitle,
          style: TextStyle(
            fontSize: 11.5,
            color: context.v21Ink2,
          ),
        ),
      ],
    );
  }

  Widget _buildVerifyResultBanner(
    BuildContext context, {
    required bool ok,
    required String message,
    required String verifiedAt,
  }) {
    final color = ok ? context.v21Success : context.v21Danger;
    return Container(
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.08),
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: color.withValues(alpha: 0.35)),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(
            ok ? Icons.verified_rounded : Icons.error_outline_rounded,
            size: 18,
            color: color,
          ),
          const SizedBox(width: 8),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  ok ? '微信连通性校验通过' : '微信连通性校验未通过',
                  style: TextStyle(
                    fontSize: 12.5,
                    fontWeight: FontWeight.w700,
                    color: color,
                  ),
                ),
                const SizedBox(height: 2),
                Text(
                  message,
                  style: TextStyle(
                    fontSize: 12,
                    color: context.v21Ink,
                    height: 1.4,
                  ),
                ),
                if (verifiedAt.isNotEmpty)
                  Padding(
                    padding: const EdgeInsets.only(top: 3),
                    child: Text(
                      '校验时间：$verifiedAt',
                      style: TextStyle(fontSize: 11, color: context.v21Ink2),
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
