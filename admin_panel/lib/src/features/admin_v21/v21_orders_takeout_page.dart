import 'dart:convert';
import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:latlong2/latlong.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import '../auth/data/access_approval_repository.dart';
import '../orders/data/real_order_repository.dart';
import '../orders/presentation/order_console_page.dart';
import '../tables/presentation/amap_tile_map.dart';
import 'admin_v21_theme.dart';
import 'v21_time_range_bar.dart';

/// 外卖距离阶梯运费条目（对应 `t_shop_takeout_config.delivery_fee_tiers_json`）。
@immutable
class V21DistanceFeeTier {
  const V21DistanceFeeTier({
    required this.fromKm,
    required this.toKm,
    required this.fee,
  });

  final double fromKm;
  final double toKm;
  final double fee;

  Map<String, dynamic> toJson() => <String, dynamic>{
        'toKm': double.parse(toKm.toStringAsFixed(2)),
        'fee': double.parse(fee.toStringAsFixed(2)),
      };

  static List<V21DistanceFeeTier> parseJsonString(String? rawJson) {
    if (rawJson != null && rawJson.trim().isNotEmpty) {
      try {
        final decoded = jsonDecode(rawJson);
        if (decoded is List && decoded.isNotEmpty) {
          final parsed = <({double toKm, double fee})>[];
          for (final item in decoded) {
            if (item is Map) {
              final m = v21Map(item);
              final toKm = v21Double(m['toKm'] ?? m['to_km']);
              final fee = v21Double(m['fee']);
              if (toKm > 0) {
                parsed.add((toKm: toKm, fee: fee < 0 ? 0 : fee));
              }
            }
          }
          if (parsed.isNotEmpty) {
            parsed.sort((a, b) => a.toKm.compareTo(b.toKm));
            return recomputeFromKm([
              for (final p in parsed)
                V21DistanceFeeTier(fromKm: 0, toKm: p.toKm, fee: p.fee),
            ]);
          }
        }
      } catch (_) {}
    }
    return defaultTiers();
  }

  static List<V21DistanceFeeTier> defaultTiers() => const [
        V21DistanceFeeTier(fromKm: 0.0, toKm: 3.0, fee: 5.0),
        V21DistanceFeeTier(fromKm: 3.0, toKm: 4.0, fee: 8.0),
        V21DistanceFeeTier(fromKm: 4.0, toKm: 5.0, fee: 10.0),
      ];

  static List<V21DistanceFeeTier> recomputeFromKm(
    List<V21DistanceFeeTier> items,
  ) {
    final out = <V21DistanceFeeTier>[];
    for (var i = 0; i < items.length; i++) {
      final prevTo = i == 0 ? 0.0 : out[i - 1].toKm;
      out.add(
        V21DistanceFeeTier(
          fromKm: prevTo,
          toKm: items[i].toKm,
          fee: items[i].fee,
        ),
      );
    }
    return out;
  }

  static String encodeTiersJson(List<V21DistanceFeeTier> tiers) {
    return jsonEncode([for (final t in tiers) t.toJson()]);
  }
}

/// 实时配送费试算器（严格复刻后端 TakeoutDeliveryFeeCalculator 阶梯匹配与满额免配逻辑）。
class V21TakeoutFeePreviewCalculator {
  const V21TakeoutFeePreviewCalculator._();

  static String preview({
    required double distanceKm,
    required double orderAmount,
    required double minOrderAmount,
    required double maxDeliveryDistanceKm,
    required double freeDeliveryThreshold,
    required double freeDeliveryMaxDistanceKm,
    required double fallbackDeliveryFee,
    required List<V21DistanceFeeTier> tiers,
  }) {
    if (minOrderAmount > 0 && orderAmount < minOrderAmount) {
      return '未达起送价 ¥${minOrderAmount.toStringAsFixed(2)}';
    }
    if (maxDeliveryDistanceKm > 0 && distanceKm > maxDeliveryDistanceKm) {
      return '超出最远配送范围 (${maxDeliveryDistanceKm.toStringAsFixed(1)} km)';
    }
    if (freeDeliveryThreshold > 0 &&
        orderAmount >= freeDeliveryThreshold &&
        (freeDeliveryMaxDistanceKm <= 0 ||
            distanceKm <= freeDeliveryMaxDistanceKm)) {
      return '¥0.00（满${freeDeliveryThreshold.toStringAsFixed(0)}元${freeDeliveryMaxDistanceKm.toStringAsFixed(1)}km内免配）';
    }
    for (final t in tiers) {
      if (distanceKm <= t.toKm) {
        return '¥${t.fee.toStringAsFixed(2)}（命中 ${t.fromKm.toStringAsFixed(1)}~${t.toKm.toStringAsFixed(1)}km 阶梯）';
      }
    }
    return '¥${fallbackDeliveryFee.toStringAsFixed(2)}（超出阶梯按兜底运费）';
  }
}

/// 2. 订单与外卖（L2：订单中心 / 外卖与骑手地图 / 配送运力与距离配送费 / 电子发票）
class V21OrdersTakeoutPage extends StatefulWidget {
  const V21OrdersTakeoutPage({
    super.key,
    required this.appState,
    required this.client,
    this.initialTab = 0,
  });

  final AppState appState;
  final AdminApiClient client;
  final int initialTab;

  @override
  State<V21OrdersTakeoutPage> createState() => _V21OrdersTakeoutPageState();
}

class _V21OrdersTakeoutPageState extends State<V21OrdersTakeoutPage> {
  static const Color _brandBlue = Color(0xff1890ff);

  late int _tab = widget.initialTab;

  // Tab 1: 外卖与骑手追踪（默认当天）
  late V21TimeRangeValue _deliveryRange =
      V21TimeRangeValue.fromPreset(V21TimePreset.today);
  bool _loadingDeliveries = false;
  String? _deliveryError;
  List<Map<String, dynamic>> _deliveries = const [];
  Map<String, dynamic>? _selectedDelivery;
  Map<String, dynamic>? _tracking;
  bool _loadingTracking = false;

  // Tab 2: 配送运力与距离配送费
  bool _loadingPlatforms = false;
  bool _savingTakeoutConfig = false;
  String? _platformError;
  List<Map<String, dynamic>> _platforms = const [];

  bool _takeoutEnabled = true;
  final TextEditingController _minOrderCtrl =
      TextEditingController(text: '68.00');
  final TextEditingController _maxDistCtrl =
      TextEditingController(text: '8.0');
  final TextEditingController _freeThresholdCtrl =
      TextEditingController(text: '168.00');
  final TextEditingController _freeMaxDistCtrl =
      TextEditingController(text: '5.0');
  final TextEditingController _fallbackFeeCtrl =
      TextEditingController(text: '12.00');
  final TextEditingController _leadTimeCtrl =
      TextEditingController(text: '30');
  List<V21DistanceFeeTier> _tiers = V21DistanceFeeTier.defaultTiers();

  final TextEditingController _simKmCtrl = TextEditingController(text: '3.6');
  final TextEditingController _simAmtCtrl =
      TextEditingController(text: '96.0');

  // Tab 3: 电子发票（默认近 30 天）
  late V21TimeRangeValue _invoiceRange =
      V21TimeRangeValue.fromPreset(V21TimePreset.days30);
  String _invoiceStatusFilter = '';
  bool _loadingInvoices = false;
  String? _invoiceError;
  List<Map<String, dynamic>> _invoices = const [];
  Map<String, dynamic> _invoiceMetrics = const {};

  @override
  void initState() {
    super.initState();
    if (_tab == 1) _loadDeliveries();
    if (_tab == 2) _loadPlatforms();
    if (_tab == 3) _loadInvoices();
  }

  @override
  void dispose() {
    _minOrderCtrl.dispose();
    _maxDistCtrl.dispose();
    _freeThresholdCtrl.dispose();
    _freeMaxDistCtrl.dispose();
    _fallbackFeeCtrl.dispose();
    _leadTimeCtrl.dispose();
    _simKmCtrl.dispose();
    _simAmtCtrl.dispose();
    super.dispose();
  }

  @override
  void didUpdateWidget(covariant V21OrdersTakeoutPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId) {
      if (_tab == 1) _loadDeliveries();
      if (_tab == 2) _loadPlatforms();
      if (_tab == 3) _loadInvoices();
    }
  }

  // ===========================================================================
  // Tab 1: 外卖配送单与骑手追踪
  // ===========================================================================
  Future<void> _loadDeliveries() async {
    setState(() {
      _loadingDeliveries = true;
      _deliveryError = null;
    });
    try {
      final raw = await widget.client.get(
        takeoutDeliveryListEndpoint,
        query: {
          'pageNum': 1,
          'pageSize': 30,
          'startTime': _deliveryRange.startIso,
          'endTime': _deliveryRange.endIso,
        },
      );
      final list = v21List(raw);
      if (!mounted) return;
      setState(() {
        _deliveries = list;
        _loadingDeliveries = false;
      });
      if (list.isNotEmpty && _selectedDelivery == null) {
        await _selectDelivery(list.first);
      }
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _deliveryError = e.toString();
        _loadingDeliveries = false;
      });
    }
  }

  Future<void> _selectDelivery(Map<String, dynamic> item) async {
    setState(() {
      _selectedDelivery = item;
      _loadingTracking = true;
    });
    try {
      final orderId = item['orderId'] ?? item['order_id'] ?? item['id'];
      final raw = await widget.client.get(
        takeoutDeliveryTrackingEndpoint,
        query: {
          if (orderId != null) 'orderId': '$orderId',
          if (item['id'] != null) 'id': '${item['id']}',
        },
      );
      if (!mounted) return;
      final root = v21Map(raw);
      final trackingPayload = root['tracking'] is Map
          ? v21Map(root['tracking'])
          : (root['data'] is Map ? v21Map(root['data']) : root);
      setState(() {
        _tracking = trackingPayload;
        _loadingTracking = false;
      });
    } catch (_) {
      if (!mounted) return;
      setState(() {
        _tracking = null;
        _loadingTracking = false;
      });
    }
  }

  Future<void> _dispatchZsq(
    Map<String, dynamic> delivery, {
    bool redispatch = false,
  }) async {
    final orderId =
        delivery['orderId'] ?? delivery['order_id'] ?? delivery['id'];
    try {
      await widget.client.post(
        redispatch ? takeoutZsqRedispatchEndpoint : takeoutZsqDispatchEndpoint,
        body: {'orderId': orderId},
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(redispatch ? '已提交重新派单请求' : '已发起真省钱配送调度'),
        ),
      );
      await _loadDeliveries();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('调度失败：$e')),
      );
    }
  }

  // ===========================================================================
  // Tab 2: 配送运力平台（含内置 ZSQ 加密凭据）与按距离阶梯运费
  // ===========================================================================
  Future<void> _loadPlatforms() async {
    setState(() {
      _loadingPlatforms = true;
      _platformError = null;
    });
    try {
      final raw = await widget.client.get(takeoutPlatformsListEndpoint);
      final cfgRaw = await widget.client.get(takeoutConfigEndpoint);
      if (!mounted) return;
      final cm = v21Map(cfgRaw);
      final cfg = cm['config'] is Map
          ? v21Map(cm['config'])
          : (cm['data'] is Map ? v21Map(cm['data']) : cm);

      setState(() {
        _platforms = v21List(raw);
        _applyTakeoutConfigToForm(cfg);
        _loadingPlatforms = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _platformError = e.toString();
        _loadingPlatforms = false;
      });
    }
  }

  void _applyTakeoutConfigToForm(Map<String, dynamic> cfg) {
    if (cfg.isEmpty) return;
    _takeoutEnabled = v21Bool(cfg['enabled'], true);
    _minOrderCtrl.text = v21Double(
      cfg['min_order_amount'] ?? cfg['minOrderAmount'],
      68.0,
    ).toStringAsFixed(2);
    _maxDistCtrl.text = v21Double(
      cfg['max_delivery_distance_km'] ?? cfg['maxDeliveryDistanceKm'],
      8.0,
    ).toStringAsFixed(1);
    _freeThresholdCtrl.text = v21Double(
      cfg['free_delivery_threshold'] ?? cfg['freeDeliveryThreshold'],
      168.0,
    ).toStringAsFixed(2);
    _freeMaxDistCtrl.text = v21Double(
      cfg['free_delivery_max_distance_km'] ?? cfg['freeDeliveryMaxDistanceKm'],
      5.0,
    ).toStringAsFixed(1);
    _fallbackFeeCtrl.text = v21Double(
      cfg['delivery_fee'] ?? cfg['deliveryFee'],
      12.0,
    ).toStringAsFixed(2);
    _leadTimeCtrl.text =
        '${v21Int(cfg['lead_time_minutes'] ?? cfg['leadTimeMinutes'], 30)}';

    final rawTiers = v21Str(
      cfg['delivery_fee_tiers_json'] ?? cfg['deliveryFeeTiersJson'],
    );
    _tiers = V21DistanceFeeTier.parseJsonString(rawTiers);
  }

  Future<void> _openZsqCredentialsDialog(Map<String, dynamic> zsq) async {
    final userCtrl = TextEditingController(
      text: v21Str(zsq['accountUsername']),
    );
    final pwdCtrl = TextEditingController();
    String accountRole =
        v21Str(zsq['accountRole'], 'merchant') == 'partner'
            ? 'partner'
            : 'merchant';
    bool autoDispatch = v21Bool(zsq['autoDispatch'], true);
    bool enabled = v21Bool(zsq['enabled'], true);
    final hasExistingPwd = v21Bool(zsq['hasPassword']);

    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => _OwnedDialogControllers(
        controllers: [userCtrl, pwdCtrl],
        child: StatefulBuilder(
          builder: (ctx, setModal) => AlertDialog(
          title: const Text('配置真省钱聚合运力账号密码（门店级加密落库）'),
          content: SizedBox(
            width: 480,
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Container(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 12,
                      vertical: 9,
                    ),
                    decoration: BoxDecoration(
                      color: const Color(0xffe6f7ff),
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(color: const Color(0xffbae0ff)),
                    ),
                    child: const Text(
                      '已移除服务端 YAML/环境变量硬编码账号密码。凭据统一加密存储于 t_takeout_courier_platform，接口读取自动脱敏。',
                      style: TextStyle(
                        fontSize: 12,
                        color: Color(0xff0c60d1),
                        height: 1.45,
                      ),
                    ),
                  ),
                  const SizedBox(height: 12),
                  TextField(
                    key: const Key('v21-zsq-username-input'),
                    controller: userCtrl,
                    decoration: const InputDecoration(
                      labelText: '真省钱登录账号 / 手机号 *',
                      hintText: '请输入真省钱商户手机号或账号',
                    ),
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    key: const Key('v21-zsq-password-input'),
                    controller: pwdCtrl,
                    obscureText: true,
                    decoration: InputDecoration(
                      labelText:
                          '真省钱登录密码（AES-GCM 加密落库，留空保持原密码）',
                      hintText: hasExistingPwd
                          ? '已配置加密密码 · 如需更新请重新输入'
                          : '请输入真省钱登录密码',
                    ),
                  ),
                  const SizedBox(height: 10),
                  DropdownButtonFormField<String>(
                    isExpanded: true,
                    initialValue: accountRole,
                    decoration:
                        const InputDecoration(labelText: '登录角色 (accountRole)'),
                    items: const [
                      DropdownMenuItem(
                        value: 'merchant',
                        child: Text('商户端账号 (merchant / type=2)'),
                      ),
                      DropdownMenuItem(
                        value: 'partner',
                        child: Text('服务商接口方 (partner / type=1)'),
                      ),
                    ],
                    onChanged: (v) {
                      if (v != null) setModal(() => accountRole = v);
                    },
                  ),
                  const SizedBox(height: 8),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text(
                      '接单 / KDS出餐自动呼叫骑手',
                      style: TextStyle(fontSize: 13),
                    ),
                    value: autoDispatch,
                    onChanged: (v) => setModal(() => autoDispatch = v),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text(
                      '启用当前门店真省钱运力',
                      style: TextStyle(fontSize: 13),
                    ),
                    value: enabled,
                    onChanged: (v) => setModal(() => enabled = v),
                  ),
                ],
              ),
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消'),
            ),
            FilledButton(
              key: const Key('v21-zsq-save-btn'),
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('保存并刷新门店令牌'),
            ),
          ],
        ),
      ),
      ),
    );
    final username = userCtrl.text.trim();
    final rawPwd = pwdCtrl.text.trim();
    if (ok != true) return;
    if (username.isEmpty) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('真省钱登录账号不能为空')),
      );
      return;
    }
    try {
      await widget.client.put(
        adminTakeoutCourierPlatformUpdateEndpoint.withPathParams({
          'id': '${zsq['id']}',
        }),
        body: {
          'platformName': v21Str(zsq['platformName'], '真省钱聚合运力'),
          'platformCode': v21Str(zsq['platformCode'], 'ZSQ'),
          'integrationType': v21Str(zsq['integrationType'], 'AGGREGATOR'),
          if (v21Str(zsq['apiBaseUrl']).isNotEmpty)
            'apiBaseUrl': v21Str(zsq['apiBaseUrl']),
          'accountUsername': username,
          if (rawPwd.isNotEmpty) 'accountPassword': rawPwd,
          'accountRole': accountRole,
          'autoDispatch': autoDispatch,
          'enabled': enabled,
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('真省钱账号凭据已加密保存并刷新门店令牌')),
      );
      await _loadPlatforms();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('保存凭据失败：$e')),
      );
    }
  }

  Future<void> _openCustomPlatformDialog(Map<String, dynamic>? existing) async {
    final isEdit = existing != null;
    final nameCtrl = TextEditingController(
      text: v21Str(existing?['platformName']),
    );
    final codeCtrl = TextEditingController(
      text: v21Str(existing?['platformCode']),
    );
    final urlCtrl = TextEditingController(
      text: v21Str(existing?['apiBaseUrl']),
    );
    final mchCtrl = TextEditingController(
      text: v21Str(existing?['merchantCode']),
    );
    final userCtrl = TextEditingController(
      text: v21Str(existing?['accountUsername']),
    );
    final pwdCtrl = TextEditingController();
    final feeCtrl = TextEditingController(
      text: existing != null
          ? (v21Double(existing['baseFeeFen'], 500) / 100.0).toStringAsFixed(2)
          : '5.00',
    );
    String integrationType = v21Str(existing?['integrationType'], 'DIRECT_API');
    if (!const ['DIRECT_API', 'AGGREGATOR', 'STORE_SELF', 'SELF_DELIVERY']
        .contains(integrationType)) {
      integrationType = 'DIRECT_API';
    }
    bool autoDispatch = v21Bool(existing?['autoDispatch']);
    bool enabled = v21Bool(existing?['enabled'], true);

    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => _OwnedDialogControllers(
        controllers: [
          nameCtrl,
          codeCtrl,
          urlCtrl,
          mchCtrl,
          userCtrl,
          pwdCtrl,
          feeCtrl,
        ],
        child: StatefulBuilder(
          builder: (ctx, setModal) => AlertDialog(
          title: Text(isEdit ? '编辑配送运力平台与账号' : '新增其他配送运力平台'),
          content: SizedBox(
            width: 480,
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: nameCtrl,
                          decoration: const InputDecoration(
                            labelText: '运力平台名称 *',
                            hintText: '如：顺丰同城急送、达达快送',
                          ),
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: codeCtrl,
                          decoration: const InputDecoration(
                            labelText: '平台编码（可选）',
                            hintText: '如：SF_INTRACITY',
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: DropdownButtonFormField<String>(
                          isExpanded: true,
                          initialValue: integrationType,
                          decoration: const InputDecoration(labelText: '接入模式'),
                          items: const [
                            DropdownMenuItem(
                              value: 'DIRECT_API',
                              child: Text('品牌直连 API (DIRECT_API)'),
                            ),
                            DropdownMenuItem(
                              value: 'AGGREGATOR',
                              child: Text('聚合运力平台 (AGGREGATOR)'),
                            ),
                            DropdownMenuItem(
                              value: 'STORE_SELF',
                              child: Text('门店自配骑手 (STORE_SELF)'),
                            ),
                            DropdownMenuItem(
                              value: 'SELF_DELIVERY',
                              child: Text('自有骑手 (SELF_DELIVERY)'),
                            ),
                          ],
                          onChanged: (v) {
                            if (v != null) {
                              setModal(() => integrationType = v);
                            }
                          },
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: mchCtrl,
                          decoration: const InputDecoration(
                            labelText: '门店商户号 / AppId',
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: userCtrl,
                          decoration: const InputDecoration(
                            labelText: '平台登录账号 / AppKey',
                          ),
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: pwdCtrl,
                          obscureText: true,
                          decoration: InputDecoration(
                            labelText: '平台密码 / AppSecret（加密存储）',
                            hintText: isEdit && v21Bool(existing['hasPassword'])
                                ? '留空保持原加密密钥不变'
                                : '输入后加密落库',
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: urlCtrl,
                          decoration: const InputDecoration(
                            labelText: '接口网关地址（可选）',
                          ),
                        ),
                      ),
                      const SizedBox(width: 10),
                      SizedBox(
                        width: 140,
                        child: TextField(
                          controller: feeCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(
                            labelText: '基础配送费（元）',
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text(
                      '外卖接单后自动呼叫该平台',
                      style: TextStyle(fontSize: 13),
                    ),
                    value: autoDispatch,
                    onChanged: (v) => setModal(() => autoDispatch = v),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text(
                      '启用该配送运力平台',
                      style: TextStyle(fontSize: 13),
                    ),
                    value: enabled,
                    onChanged: (v) => setModal(() => enabled = v),
                  ),
                ],
              ),
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('保存至门店运力表'),
            ),
          ],
        ),
      ),
      ),
    );
    final name = nameCtrl.text.trim();
    final code = codeCtrl.text.trim();
    final apiBaseUrl = urlCtrl.text.trim();
    final merchantCode = mchCtrl.text.trim();
    final accountUsername = userCtrl.text.trim();
    final accountPassword = pwdCtrl.text.trim();
    final baseFeeFen =
        ((double.tryParse(feeCtrl.text.trim()) ?? 5.0) * 100).round();
    if (ok != true) return;
    if (name.isEmpty) return;
    final body = <String, Object?>{
      'platformName': name,
      if (code.isNotEmpty) 'platformCode': code,
      'integrationType': integrationType,
      'apiBaseUrl': apiBaseUrl,
      'merchantCode': merchantCode,
      'accountUsername': accountUsername,
      if (accountPassword.isNotEmpty) 'accountPassword': accountPassword,
      'baseFeeFen': baseFeeFen,
      'autoDispatch': autoDispatch,
      'enabled': enabled,
    };

    try {
      if (isEdit) {
        await widget.client.put(
          adminTakeoutCourierPlatformUpdateEndpoint.withPathParams({
            'id': '${existing['id']}',
          }),
          body: body,
        );
      } else {
        await widget.client.post(
          takeoutPlatformsCreateEndpoint,
          body: body,
        );
      }
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(isEdit ? '已更新配送平台：$name' : '已添加配送平台：$name'),
        ),
      );
      await _loadPlatforms();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('保存失败：$e')),
      );
    }
  }

  Future<void> _togglePlatform(Map<String, dynamic> p, bool next) async {
    try {
      await widget.client.put(
        takeoutPlatformsToggleEndpoint.withPathParams({'id': '${p['id']}'}),
        body: {'enabled': next},
      );
      await _loadPlatforms();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('状态更新失败：$e')),
      );
    }
  }

  Future<void> _deletePlatform(Map<String, dynamic> p) async {
    try {
      await widget.client.delete(
        takeoutPlatformsDeleteEndpoint.withPathParams({'id': '${p['id']}'}),
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已删除：${p['platformName']}')),
      );
      await _loadPlatforms();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('删除失败：$e')),
      );
    }
  }

  void _addTierRow() {
    setState(() {
      final last = _tiers.isNotEmpty
          ? _tiers.last
          : const V21DistanceFeeTier(fromKm: 0, toKm: 0, fee: 5);
      final nextList = [
        ..._tiers,
        V21DistanceFeeTier(
          fromKm: last.toKm,
          toKm: double.parse((last.toKm + 2.0).toStringAsFixed(1)),
          fee: double.parse((last.fee + 3.0).toStringAsFixed(2)),
        ),
      ];
      _tiers = V21DistanceFeeTier.recomputeFromKm(nextList);
    });
  }

  void _removeTierRow(int index) {
    if (_tiers.length <= 1) return;
    setState(() {
      final copy = List<V21DistanceFeeTier>.from(_tiers)..removeAt(index);
      _tiers = V21DistanceFeeTier.recomputeFromKm(copy);
    });
  }

  void _updateTierField(int index, {double? toKm, double? fee}) {
    setState(() {
      final copy = List<V21DistanceFeeTier>.from(_tiers);
      final cur = copy[index];
      copy[index] = V21DistanceFeeTier(
        fromKm: cur.fromKm,
        toKm: toKm ?? cur.toKm,
        fee: fee ?? cur.fee,
      );
      _tiers = V21DistanceFeeTier.recomputeFromKm(copy);
    });
  }

  Future<void> _saveTakeoutFeeConfig() async {
    for (var i = 0; i < _tiers.length; i++) {
      final t = _tiers[i];
      if (t.toKm <= 0 || t.fee < 0) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('阶梯 ${i + 1} 的公里上限须大于 0 且运费不能为负数')),
        );
        return;
      }
      if (i > 0 && t.toKm <= _tiers[i - 1].toKm) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(
              '阶梯 ${i + 1} 距离上限 (${t.toKm} km) 必须大于上一阶梯 (${_tiers[i - 1].toKm} km)',
            ),
          ),
        );
        return;
      }
    }

    setState(() => _savingTakeoutConfig = true);
    try {
      final tiersJson = V21DistanceFeeTier.encodeTiersJson(_tiers);
      await widget.client.post(
        takeoutConfigSaveEndpoint,
        body: {
          'enabled': _takeoutEnabled ? 1 : 0,
          'min_order_amount':
              double.tryParse(_minOrderCtrl.text.trim()) ?? 68.0,
          'max_delivery_distance_km':
              double.tryParse(_maxDistCtrl.text.trim()) ?? 8.0,
          'free_delivery_threshold':
              double.tryParse(_freeThresholdCtrl.text.trim()) ?? 168.0,
          'free_delivery_max_distance_km':
              double.tryParse(_freeMaxDistCtrl.text.trim()) ?? 5.0,
          'delivery_fee':
              double.tryParse(_fallbackFeeCtrl.text.trim()) ?? 12.0,
          'lead_time_minutes': int.tryParse(_leadTimeCtrl.text.trim()) ?? 30,
          'delivery_fee_tiers_json': tiersJson,
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('外卖配送费与距离阶梯规则已保存')),
      );
      await _loadPlatforms();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('保存配送费设置失败：$e')),
      );
    } finally {
      if (mounted) setState(() => _savingTakeoutConfig = false);
    }
  }

  // ===========================================================================
  // Tab 3: 电子发票工作台
  // ===========================================================================
  Future<void> _loadInvoices() async {
    setState(() {
      _loadingInvoices = true;
      _invoiceError = null;
    });
    try {
      final raw = await widget.client.get(
        adminOrderInvoiceListEndpoint,
        query: {
          'page': 1,
          'limit': 50,
          'startDate': _invoiceRange.startIso,
          'endDate': _invoiceRange.endIso,
          if (_invoiceStatusFilter.isNotEmpty) 'status': _invoiceStatusFilter,
        },
      );
      if (!mounted) return;
      final root = v21Map(raw);
      final dataMap = root['data'] is Map ? v21Map(root['data']) : root;
      final parsedList = dataMap['list'] is List
          ? v21List(dataMap['list'])
          : v21List(raw);
      final metricsMap =
          dataMap['metrics'] is Map ? v21Map(dataMap['metrics']) : const <String, dynamic>{};

      setState(() {
        _invoices = parsedList;
        _invoiceMetrics = metricsMap;
        _loadingInvoices = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _invoiceError = e.toString();
        _loadingInvoices = false;
      });
    }
  }

  Future<void> _handleInvoiceAction(
    Map<String, dynamic> inv,
    bool issue,
  ) async {
    final orderNo = v21Str(inv['orderNo'] ?? inv['order_no']);
    String fapiaoNumber = '';
    String fapiaoCode = '';
    String rejectReason = '后台财务审核驳回';
    if (issue) {
      final numCtrl = TextEditingController();
      final codeCtrl = TextEditingController();
      final ok = await showDialog<bool>(
        context: context,
        builder: (ctx) => _OwnedDialogControllers(
          controllers: [numCtrl, codeCtrl],
          child: AlertDialog(
            title: Text('确认开具电子发票 · $orderNo'),
            content: SizedBox(
              width: 380,
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  TextField(
                    controller: numCtrl,
                    decoration: const InputDecoration(
                      labelText: '电子发票号码 (fapiaoNumber) *',
                      hintText: '请输入税控平台生成的发票号码',
                    ),
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    controller: codeCtrl,
                    decoration: const InputDecoration(
                      labelText: '发票代码 (可选)',
                    ),
                  ),
                ],
              ),
            ),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(ctx, false),
                child: const Text('取消'),
              ),
              FilledButton(
                onPressed: () => Navigator.pop(ctx, true),
                child: const Text('确认开具'),
              ),
            ],
          ),
        ),
      );
      fapiaoNumber = numCtrl.text.trim();
      fapiaoCode = codeCtrl.text.trim();
      if (ok != true) return;
      if (fapiaoNumber.isEmpty) {
        if (!mounted) return;
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('发票号码不能为空')),
        );
        return;
      }
    } else {
      final reasonCtrl = TextEditingController(text: '税号或抬头信息核验不通过，请核对后重填');
      final ok = await showDialog<bool>(
        context: context,
        builder: (ctx) => _OwnedDialogControllers(
          controllers: [reasonCtrl],
          child: AlertDialog(
            title: Text('驳回开票申请 · $orderNo'),
            content: SizedBox(
              width: 380,
              child: TextField(
                controller: reasonCtrl,
                decoration: const InputDecoration(labelText: '驳回原因 *'),
              ),
            ),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(ctx, false),
                child: const Text('取消'),
              ),
              FilledButton(
                onPressed: () => Navigator.pop(ctx, true),
                child: const Text('确认驳回'),
              ),
            ],
          ),
        ),
      );
      final rawReason = reasonCtrl.text.trim();
      if (ok != true) return;
      if (rawReason.isNotEmpty) {
        rejectReason = rawReason;
      }
    }

    try {
      await widget.client.post(
        issue ? adminOrderInvoiceIssueEndpoint : adminOrderInvoiceRejectEndpoint,
        body: {
          'orderNo': orderNo,
          if (issue) 'fapiaoNumber': fapiaoNumber,
          if (issue && fapiaoCode.isNotEmpty) 'fapiaoCode': fapiaoCode,
          if (!issue) 'rejectReason': rejectReason,
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(issue ? '已标记开票完成' : '已驳回开票申请')),
      );
      await _loadInvoices();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('操作失败：$e')),
      );
    }
  }

  Future<void> _repushWechatCard(Map<String, dynamic> inv) async {
    final orderNo = v21Str(inv['orderNo'] ?? inv['order_no']);
    try {
      await widget.client.post(
        adminOrderInvoiceInsertCardEndpoint,
        body: {'orderNo': orderNo},
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已向微信卡包重新推送发票：$orderNo')),
      );
      await _loadInvoices();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('重推微信卡包失败：$e')),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    return Column(
      children: [
        V21L2TabBar(
          tabs: const ['订单中心', '外卖与骑手地图', '配送运力与距离配送费', '电子发票'],
          selectedIndex: _tab,
          onSelect: (idx) {
            setState(() => _tab = idx);
            if (idx == 1 && _deliveries.isEmpty) _loadDeliveries();
            if (idx == 2 && _platforms.isEmpty) _loadPlatforms();
            if (idx == 3 && _invoices.isEmpty) _loadInvoices();
          },
        ),
        Expanded(
          child: switch (_tab) {
            0 => Padding(
                padding: const EdgeInsets.all(14),
                child: OrderConsolePage(
                  key: ValueKey('v21-orders-${widget.appState.currentShopId}'),
                  appState: widget.appState,
                  repository: RealOrderRepository(widget.client),
                  approvalRepository: AccessApprovalRepository(widget.client),
                ),
              ),
            1 => _buildTakeoutMapTab(context),
            2 => _buildPlatformsTab(context),
            _ => _buildInvoicesTab(context),
          },
        ),
      ],
    );
  }

  Widget _buildTakeoutMapTab(BuildContext context) {
    final shopLat = v21Double(_tracking?['shop']?['lat'], 30.6574);
    final shopLng = v21Double(_tracking?['shop']?['lng'], 104.0659);
    final userLat = v21Double(
      _tracking?['user']?['lat'] ?? _selectedDelivery?['user_lat'],
      shopLat + 0.008,
    );
    final userLng = v21Double(
      _tracking?['user']?['lng'] ?? _selectedDelivery?['user_lng'],
      shopLng + 0.009,
    );
    final riderRaw = _tracking?['rider'];
    final hasRiderCoords = riderRaw is Map &&
        v21Double(riderRaw['lat']) != 0 &&
        v21Double(riderRaw['lng']) != 0;
    final riderLat = hasRiderCoords
        ? v21Double(riderRaw['lat'])
        : (shopLat + userLat) / 2;
    final riderLng = hasRiderCoords
        ? v21Double(riderRaw['lng'])
        : (shopLng + userLng) / 2;

    final kmToCustomer = _haversineKm(riderLat, riderLng, userLat, userLng);
    final etaMinutes = math.max(1, (kmToCustomer / 0.33).round());

    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 36),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              V21TimeRangeBar(
                value: _deliveryRange,
                todayLabel: '当天',
                presets: const [
                  V21TimePreset.today,
                  V21TimePreset.days7,
                  V21TimePreset.days30,
                ],
                onChanged: (next) {
                  setState(() => _deliveryRange = next);
                  _loadDeliveries();
                },
                onRefresh: _loadDeliveries,
                loading: _loadingDeliveries,
              ),
              const SizedBox(height: 14),
              if (_deliveryError != null) ...[
                V21ErrorBanner(
                  message: _deliveryError!,
                  onRetry: _loadDeliveries,
                ),
                const SizedBox(height: 12),
              ],
              LayoutBuilder(
                builder: (context, constraints) {
                  final wide = constraints.maxWidth >= 900;
                  final listCard = V21Card(
                    title: '外卖履约单与骑手实时调度',
                    subtitle:
                        '统计范围：${_deliveryRange.startIso} 至 ${_deliveryRange.endIso} · 共 ${_deliveries.length} 单，点击订单查看骑手轨迹',
                    child: _loadingDeliveries
                        ? const Padding(
                            padding: EdgeInsets.all(24),
                            child: Center(child: CircularProgressIndicator()),
                          )
                        : _deliveries.isEmpty
                            ? const V21EmptyBox(
                                title: '所选时间范围暂无外卖配送单',
                                subtitle: '默认筛选当天营业日，可切换近7天/近30天查看历史履约单',
                                icon: Icons.delivery_dining_outlined,
                              )
                            : Column(
                                children: [
                                  for (final d in _deliveries)
                                    _buildDeliveryListItem(context, d),
                                ],
                              ),
                  );

                  final selectedRawStatus = v21Str(
                    _selectedDelivery?['dispatch_status'] ??
                        _selectedDelivery?['status'] ??
                        _selectedDelivery?['delivery_status'],
                  );
                  final selectedPhase = v21Str(
                    _tracking?['phase'] ?? _selectedDelivery?['zsq_phase'],
                  );
                  final selectedReceiver = v21Str(
                    _selectedDelivery?['receiver_name'] ??
                        _selectedDelivery?['receiverName'],
                  );
                  final selectedAddress = v21Str(
                    _selectedDelivery?['address_full'] ??
                        _selectedDelivery?['addressFull'],
                  );

                  final mapCard = V21Card(
                    title: '实时骑手位置地图与预计送达',
                    subtitle: _selectedDelivery == null
                        ? '高德矢量底图已就绪，选中左侧外卖配送单后显示骑手实时坐标与送达预估'
                        : '当前追踪：${v21Str(_selectedDelivery?['orderNo'] ?? _selectedDelivery?['order_no'], '#${_selectedDelivery?['id']}')} · ${_deliveryStatusLabel(selectedRawStatus)}',
                    trailing: _selectedDelivery != null
                        ? V21Badge(
                            hasRiderCoords
                                ? '距顾客 ${kmToCustomer.toStringAsFixed(2)} 公里 · 预计 $etaMinutes 分钟送达'
                                : '等待骑手坐标上报',
                            tone: hasRiderCoords ? V21Tone.ok : V21Tone.warn,
                          )
                        : null,
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        if (_loadingTracking)
                          const LinearProgressIndicator(minHeight: 2),
                        ClipRRect(
                          borderRadius: BorderRadius.circular(9),
                          child: SizedBox(
                            height: 320,
                            child: FlutterMap(
                              options: MapOptions(
                                initialCenter: LatLng(riderLat, riderLng),
                                initialZoom: 14.2,
                              ),
                              children: [
                                TileLayer(
                                  urlTemplate: amapRoadTileUrlTemplate,
                                  subdomains: amapRoadTileSubdomains,
                                  userAgentPackageName: 'com.opendine.admin',
                                ),
                                PolylineLayer(
                                  polylines: [
                                    Polyline(
                                      points: [
                                        LatLng(shopLat, shopLng),
                                        LatLng(riderLat, riderLng),
                                        LatLng(userLat, userLng),
                                      ],
                                      color: context.v21Accent,
                                      strokeWidth: 3.5,
                                    ),
                                  ],
                                ),
                                MarkerLayer(
                                  markers: [
                                    _mapPin(
                                      LatLng(shopLat, shopLng),
                                      '门店',
                                      const Color(0xff111827),
                                    ),
                                    _mapPin(
                                      LatLng(riderLat, riderLng),
                                      '骑手',
                                      const Color(0xff2563eb),
                                    ),
                                    _mapPin(
                                      LatLng(userLat, userLng),
                                      '顾客',
                                      const Color(0xff16a34a),
                                    ),
                                  ],
                                ),
                              ],
                            ),
                          ),
                        ),
                        const SizedBox(height: 10),
                        Wrap(
                          spacing: 10,
                          runSpacing: 8,
                          children: [
                            if (_selectedDelivery != null)
                              V21Badge(
                                '履约状态：${selectedPhase.isNotEmpty ? _zsqPhaseLabel(selectedPhase) : _deliveryStatusLabel(selectedRawStatus)}',
                                tone: _deliveryStatusTone(selectedRawStatus),
                              ),
                            V21Badge(
                              '骑手：${v21Str(riderRaw is Map ? riderRaw['name'] : null, v21Str(_selectedDelivery?['zsq_rider_name'] ?? _selectedDelivery?['rider_name'], '待接单'))}',
                              tone: V21Tone.info,
                            ),
                            V21Badge(
                              '电话：${v21Str(riderRaw is Map ? riderRaw['phone'] : null, v21Str(_selectedDelivery?['zsq_rider_phone'] ?? _selectedDelivery?['rider_phone'], '暂无'))}',
                            ),
                            V21Badge(
                              hasRiderCoords
                                  ? '预计到达：约 $etaMinutes 分钟（${kmToCustomer.toStringAsFixed(2)} 公里）'
                                  : '预计到达：待骑手定位更新',
                              tone: hasRiderCoords ? V21Tone.ok : V21Tone.neutral,
                            ),
                          ],
                        ),
                        if (selectedReceiver.isNotEmpty ||
                            selectedAddress.isNotEmpty) ...[
                          const SizedBox(height: 10),
                          Container(
                            padding: const EdgeInsets.symmetric(
                              horizontal: 12,
                              vertical: 8,
                            ),
                            decoration: BoxDecoration(
                              color: context.v21Subtle,
                              borderRadius: BorderRadius.circular(8),
                              border: Border.all(color: context.v21Border),
                            ),
                            child: Text(
                              '收货信息：${selectedReceiver.isEmpty ? '匿名顾客' : selectedReceiver}'
                              '${v21Str(_selectedDelivery?['receiver_phone']).isNotEmpty ? '（${v21Str(_selectedDelivery?['receiver_phone'])}）' : ''}'
                              '${selectedAddress.isNotEmpty ? ' · $selectedAddress' : ''}',
                              style: TextStyle(
                                fontSize: 12,
                                color: context.v21Ink2,
                              ),
                            ),
                          ),
                        ],
                      ],
                    ),
                  );

                  if (!wide) {
                    return Column(
                      children: [
                        mapCard,
                        const SizedBox(height: 14),
                        listCard,
                      ],
                    );
                  }
                  return Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Expanded(flex: 5, child: listCard),
                      const SizedBox(width: 14),
                      Expanded(flex: 7, child: mapCard),
                    ],
                  );
                },
              ),
            ],
          ),
    );
  }

  Marker _mapPin(LatLng pos, String label, Color bg) {
    return Marker(
      point: pos,
      width: 64,
      height: 30,
      child: Container(
        alignment: Alignment.center,
        decoration: BoxDecoration(
          color: bg,
          borderRadius: BorderRadius.circular(999),
          boxShadow: const [BoxShadow(color: Colors.black26, blurRadius: 4)],
        ),
        child: Text(
          label,
          style: const TextStyle(
            color: Colors.white,
            fontSize: 11,
            fontWeight: FontWeight.w700,
          ),
        ),
      ),
    );
  }

  Widget _buildPlatformsTab(BuildContext context) {
    final previewText = V21TakeoutFeePreviewCalculator.preview(
      distanceKm: double.tryParse(_simKmCtrl.text.trim()) ?? 0.0,
      orderAmount: double.tryParse(_simAmtCtrl.text.trim()) ?? 0.0,
      minOrderAmount: double.tryParse(_minOrderCtrl.text.trim()) ?? 0.0,
      maxDeliveryDistanceKm: double.tryParse(_maxDistCtrl.text.trim()) ?? 8.0,
      freeDeliveryThreshold:
          double.tryParse(_freeThresholdCtrl.text.trim()) ?? 168.0,
      freeDeliveryMaxDistanceKm:
          double.tryParse(_freeMaxDistCtrl.text.trim()) ?? 5.0,
      fallbackDeliveryFee:
          double.tryParse(_fallbackFeeCtrl.text.trim()) ?? 12.0,
      tiers: _tiers,
    );

    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 36),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (_platformError != null) ...[
                V21ErrorBanner(
                  message: _platformError!,
                  onRetry: _loadPlatforms,
                ),
                const SizedBox(height: 12),
              ],

              // Section A: Courier Platforms Table (Built-in ZSQ + Custom)
              V21Card(
                title: '门店配送运力平台配置',
                subtitle:
                    '内置「真省钱聚合运力」支持门店自主录入账号密码并加密存储，亦支持自由添加其他配送运力平台',
                trailing: Wrap(
                  spacing: 8,
                  runSpacing: 6,
                  children: [
                    OutlinedButton.icon(
                      onPressed: _loadingPlatforms ? null : _loadPlatforms,
                      icon: const Icon(Icons.refresh, size: 15),
                      label: const Text('刷新'),
                    ),
                    FilledButton.icon(
                      key: const Key('v21-add-custom-platform-btn'),
                      onPressed: () => _openCustomPlatformDialog(null),
                      icon: const Icon(Icons.add, size: 16),
                      label: const Text('添加其他配送运力'),
                    ),
                  ],
                ),
                child: _loadingPlatforms
                    ? const Padding(
                        padding: EdgeInsets.all(24),
                        child: Center(child: CircularProgressIndicator()),
                      )
                    : _platforms.isEmpty
                        ? const V21EmptyBox(title: '暂无配送运力平台')
                        : SingleChildScrollView(
                            scrollDirection: Axis.horizontal,
                            child: DataTable(
                              columnSpacing: 18,
                              horizontalMargin: 12,
                              headingRowHeight: 40,
                              dataRowMinHeight: 48,
                              dataRowMaxHeight: 58,
                              columns: const [
                                DataColumn(label: Text('运力平台')),
                                DataColumn(label: Text('类型')),
                                DataColumn(label: Text('门店独立账号 / 凭据状态')),
                                DataColumn(label: Text('发单策略')),
                                DataColumn(label: Text('状态')),
                                DataColumn(label: Text('操作')),
                              ],
                              rows: [
                                for (final p in _platforms)
                                  () {
                                    final isBuiltin = v21Bool(p['builtin']) ||
                                        v21Str(p['platformCode'])
                                                .toUpperCase() ==
                                            'ZSQ';
                                    final masked = v21Str(
                                      p['accountUsernameMasked'] ??
                                          p['accountUsername'] ??
                                          p['merchantCode'],
                                      '未配置账号',
                                    );
                                    final hasPwd = v21Bool(p['hasPassword']);
                                    final enabled = v21Bool(p['enabled'], true);
                                    return DataRow(
                                      color: isBuiltin && !context.isDarkV21
                                          ? WidgetStateProperty.all(
                                              const Color(0xfff8fbff),
                                            )
                                          : null,
                                      cells: [
                                        DataCell(
                                          Row(
                                            mainAxisSize: MainAxisSize.min,
                                            children: [
                                              Text(
                                                isBuiltin
                                                    ? '⚡ ${v21Str(p['platformName'], '真省钱聚合运力')}'
                                                    : v21Str(p['platformName']),
                                                style: const TextStyle(
                                                  fontWeight: FontWeight.w700,
                                                ),
                                              ),
                                              const SizedBox(width: 6),
                                              V21Badge(
                                                isBuiltin
                                                    ? '系统内置 · 门店落库'
                                                    : v21Str(p['platformCode']),
                                                tone: isBuiltin
                                                    ? V21Tone.ok
                                                    : V21Tone.info,
                                              ),
                                            ],
                                          ),
                                        ),
                                        DataCell(
                                          Text(
                                            _integrationTypeLabel(
                                              v21Str(p['integrationType']),
                                            ),
                                          ),
                                        ),
                                        DataCell(
                                          Row(
                                            mainAxisSize: MainAxisSize.min,
                                            children: [
                                              Text(
                                                '账号：$masked',
                                                style: const TextStyle(
                                                  fontWeight: FontWeight.w600,
                                                ),
                                              ),
                                              const SizedBox(width: 8),
                                              V21Badge(
                                                hasPwd ? '密码已加密存储' : '待录入密码',
                                                tone: hasPwd
                                                    ? V21Tone.ok
                                                    : V21Tone.warn,
                                              ),
                                            ],
                                          ),
                                        ),
                                        DataCell(
                                          Text(
                                            v21Bool(p['autoDispatch'])
                                                ? '接单/KDS出餐自动发单'
                                                : '仅手动发单',
                                          ),
                                        ),
                                        DataCell(
                                          V21Badge(
                                            enabled ? '已启用' : '已停用',
                                            tone: enabled
                                                ? V21Tone.ok
                                                : V21Tone.neutral,
                                          ),
                                        ),
                                        DataCell(
                                          Row(
                                            mainAxisSize: MainAxisSize.min,
                                            children: [
                                              if (isBuiltin)
                                                FilledButton.icon(
                                                  key: const Key(
                                                    'v21-config-zsq-btn',
                                                  ),
                                                  style: FilledButton.styleFrom(
                                                    backgroundColor: _brandBlue,
                                                    foregroundColor:
                                                        Colors.white,
                                                  ),
                                                  onPressed: () =>
                                                      _openZsqCredentialsDialog(
                                                    p,
                                                  ),
                                                  icon: const Icon(
                                                    Icons.vpn_key_outlined,
                                                    size: 14,
                                                  ),
                                                  label: const Text(
                                                    '配置真省钱账号密码',
                                                  ),
                                                )
                                              else
                                                OutlinedButton(
                                                  onPressed: () =>
                                                      _openCustomPlatformDialog(
                                                    p,
                                                  ),
                                                  child: const Text('编辑账号'),
                                                ),
                                              const SizedBox(width: 6),
                                              TextButton(
                                                onPressed: () =>
                                                    _togglePlatform(
                                                  p,
                                                  !enabled,
                                                ),
                                                child: Text(
                                                  enabled ? '停用' : '启用',
                                                ),
                                              ),
                                              if (!isBuiltin)
                                                TextButton(
                                                  onPressed: () =>
                                                      _deletePlatform(p),
                                                  child: Text(
                                                    '删除',
                                                    style: TextStyle(
                                                      color: context.v21Danger,
                                                    ),
                                                  ),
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
              ),
              const SizedBox(height: 14),

              // Section B: Editable Takeout Fee & Distance Tiers
              V21Card(
                title: '外卖配送费与按距离阶梯计费设置',
                subtitle:
                    '支持配置起送价、最远配送半径、满额免配送费门槛，以及自由增删「多少公里收多少元」距离阶梯规则',
                trailing: Wrap(
                  spacing: 10,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        const Text(
                          '开启本店外卖',
                          style: TextStyle(
                            fontSize: 12.5,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                        Switch(
                          value: _takeoutEnabled,
                          onChanged: (v) => setState(() => _takeoutEnabled = v),
                        ),
                      ],
                    ),
                    FilledButton.icon(
                      key: const Key('v21-save-takeout-tiers-btn'),
                      onPressed:
                          _savingTakeoutConfig ? null : _saveTakeoutFeeConfig,
                      icon: const Icon(Icons.save_outlined, size: 16),
                      label: Text(
                        _savingTakeoutConfig ? '保存中...' : '保存配送费设置',
                      ),
                    ),
                  ],
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    LayoutBuilder(
                      builder: (context, constraints) {
                        final cols = constraints.maxWidth >= 900 ? 3 : 2;
                        final fieldW =
                            (constraints.maxWidth - (cols - 1) * 12) / cols;
                        return Wrap(
                          spacing: 12,
                          runSpacing: 12,
                          children: [
                            SizedBox(
                              width: fieldW,
                              child: TextField(
                                controller: _minOrderCtrl,
                                onChanged: (_) => setState(() {}),
                                keyboardType: TextInputType.number,
                                decoration: const InputDecoration(
                                  labelText: '起送金额 (元)',
                                ),
                              ),
                            ),
                            SizedBox(
                              width: fieldW,
                              child: TextField(
                                controller: _maxDistCtrl,
                                onChanged: (_) => setState(() {}),
                                keyboardType: TextInputType.number,
                                decoration: const InputDecoration(
                                  labelText: '最远配送距离 (km，超出不可下单)',
                                ),
                              ),
                            ),
                            SizedBox(
                              width: fieldW,
                              child: TextField(
                                controller: _freeThresholdCtrl,
                                onChanged: (_) => setState(() {}),
                                keyboardType: TextInputType.number,
                                decoration: const InputDecoration(
                                  labelText: '满额免配送费门槛 (元)',
                                ),
                              ),
                            ),
                            SizedBox(
                              width: fieldW,
                              child: TextField(
                                controller: _freeMaxDistCtrl,
                                onChanged: (_) => setState(() {}),
                                keyboardType: TextInputType.number,
                                decoration: const InputDecoration(
                                  labelText: '免配适用最远距离 (km)',
                                ),
                              ),
                            ),
                            SizedBox(
                              width: fieldW,
                              child: TextField(
                                controller: _fallbackFeeCtrl,
                                onChanged: (_) => setState(() {}),
                                keyboardType: TextInputType.number,
                                decoration: const InputDecoration(
                                  labelText: '无坐标兜底固定运费 (元)',
                                ),
                              ),
                            ),
                            SizedBox(
                              width: fieldW,
                              child: TextField(
                                controller: _leadTimeCtrl,
                                keyboardType: TextInputType.number,
                                decoration: const InputDecoration(
                                  labelText: '预计备餐时间 (分钟)',
                                ),
                              ),
                            ),
                          ],
                        );
                      },
                    ),
                    const SizedBox(height: 16),
                    Wrap(
                      spacing: 12,
                      runSpacing: 8,
                      alignment: WrapAlignment.spaceBetween,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        Text(
                          '按距离阶梯收费明细（优先按实际路网距离，由近及远阶梯匹配）',
                          style: TextStyle(
                            fontSize: 13,
                            fontWeight: FontWeight.w700,
                            color: context.v21Ink,
                          ),
                        ),
                        OutlinedButton.icon(
                          key: const Key('v21-add-tier-btn'),
                          onPressed: _addTierRow,
                          icon: const Icon(Icons.add, size: 15),
                          label: const Text('新增距离阶梯'),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    for (var i = 0; i < _tiers.length; i++)
                      _DistanceTierRowWidget(
                        key: ValueKey('v21-tier-row-$i-${_tiers.length}'),
                        index: i,
                        tier: _tiers[i],
                        canDelete: _tiers.length > 1,
                        onChangedToKm: (val) =>
                            _updateTierField(i, toKm: val),
                        onChangedFee: (val) => _updateTierField(i, fee: val),
                        onDelete: () => _removeTierRow(i),
                      ),
                    const SizedBox(height: 10),

                    // Live Fee Simulator Strip
                    Container(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 14,
                        vertical: 10,
                      ),
                      decoration: BoxDecoration(
                        color: context.isDarkV21
                            ? context.v21AccentBg
                            : const Color(0xfff0f7ff),
                        borderRadius: BorderRadius.circular(8),
                        border: Border.all(
                          color: context.isDarkV21
                              ? context.v21Accent.withValues(alpha: 0.4)
                              : const Color(0xffbae0ff),
                        ),
                      ),
                      child: Wrap(
                        spacing: 12,
                        runSpacing: 8,
                        alignment: WrapAlignment.spaceBetween,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          Wrap(
                            spacing: 8,
                            runSpacing: 6,
                            crossAxisAlignment: WrapCrossAlignment.center,
                            children: [
                              const Text(
                                '实时计费试算：',
                                style: TextStyle(
                                  fontWeight: FontWeight.w700,
                                  fontSize: 12.5,
                                ),
                              ),
                              const Text('顾客距离', style: TextStyle(fontSize: 12)),
                              SizedBox(
                                width: 78,
                                child: TextField(
                                  key: const Key('v21-sim-km-input'),
                                  controller: _simKmCtrl,
                                  onChanged: (_) => setState(() {}),
                                  keyboardType: TextInputType.number,
                                ),
                              ),
                              const Text('km，商品满', style: TextStyle(fontSize: 12)),
                              SizedBox(
                                width: 88,
                                child: TextField(
                                  key: const Key('v21-sim-amt-input'),
                                  controller: _simAmtCtrl,
                                  onChanged: (_) => setState(() {}),
                                  keyboardType: TextInputType.number,
                                ),
                              ),
                              const Text('元', style: TextStyle(fontSize: 12)),
                            ],
                          ),
                          Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              const Text(
                                '试算结果：',
                                style: TextStyle(fontSize: 12.5),
                              ),
                              Text(
                                previewText,
                                key: const Key('v21-sim-fee-result'),
                                style: TextStyle(
                                  fontSize: 14,
                                  fontWeight: FontWeight.w800,
                                  color: context.isDarkV21
                                      ? context.v21Accent
                                      : const Color(0xff0c60d1),
                                ),
                              ),
                            ],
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

  Widget _buildInvoicesTab(BuildContext context) {
    final fallbackWaiting = _invoices
        .where(
          (i) =>
              v21Str(i['invoice_status'] ?? i['status']).toUpperCase() ==
              'TITLE_SUBMITTED',
        )
        .length;
    final fallbackSuccess = _invoices
        .where(
          (i) => const {'SUCCESS', 'ISSUED'}.contains(
            v21Str(i['invoice_status'] ?? i['status']).toUpperCase(),
          ),
        )
        .length;
    final fallbackPendingScan = _invoices
        .where(
          (i) =>
              v21Str(i['invoice_status'] ?? i['status']).toUpperCase() ==
              'PENDING_SCAN',
        )
        .length;
    final fallbackRejected = _invoices
        .where(
          (i) =>
              v21Str(i['invoice_status'] ?? i['status']).toUpperCase() ==
              'REJECTED',
        )
        .length;

    final countWaiting =
        v21Int(_invoiceMetrics['countWaiting'], fallbackWaiting);
    final countSuccess =
        v21Int(_invoiceMetrics['countSuccess'], fallbackSuccess);
    final countPendingScan =
        v21Int(_invoiceMetrics['countPendingScan'], fallbackPendingScan);
    final countRejected =
        v21Int(_invoiceMetrics['countRejected'], fallbackRejected);

    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 36),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              V21TimeRangeBar(
                value: _invoiceRange,
                todayLabel: '当天',
                presets: const [
                  V21TimePreset.today,
                  V21TimePreset.days7,
                  V21TimePreset.days30,
                ],
                onChanged: (next) {
                  setState(() => _invoiceRange = next);
                  _loadInvoices();
                },
                onRefresh: _loadInvoices,
                loading: _loadingInvoices,
              ),
              const SizedBox(height: 14),
              LayoutBuilder(
                builder: (context, constraints) {
                  final cols = constraints.maxWidth >= 880 ? 4 : 2;
                  final w = (constraints.maxWidth - (cols - 1) * 12) / cols;
                  return Wrap(
                    spacing: 12,
                    runSpacing: 12,
                    children: [
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '待财务审核开具',
                          value: '$countWaiting 笔',
                          sub: '顾客已扫码提交抬头',
                          valueColor: context.v21Warn,
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '已开具电子发票',
                          value: '$countSuccess 笔',
                          sub: '支持微信卡包一键重推',
                          valueColor: context.v21Success,
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '待顾客扫码填写',
                          value: '$countPendingScan 笔',
                          sub: '24小时安全令牌有效',
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: V21KpiTile(
                          label: '已驳回重填',
                          value: '$countRejected 笔',
                          sub: '税号核验异常退回',
                          valueColor: context.v21Danger,
                        ),
                      ),
                    ],
                  );
                },
              ),
              const SizedBox(height: 14),
              V21Card(
                title: '电子发票申请与开具工作台',
                trailing: Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  children: [
                    for (final opt in const [
                      ('', '全部'),
                      ('TITLE_SUBMITTED', '待开具'),
                      ('SUCCESS', '已开具'),
                      ('PENDING_SCAN', '待扫码'),
                      ('REJECTED', '已驳回'),
                    ])
                      ChoiceChip(
                        label: Text(opt.$2),
                        selected: _invoiceStatusFilter == opt.$1,
                        onSelected: (_) {
                          setState(() => _invoiceStatusFilter = opt.$1);
                          _loadInvoices();
                        },
                      ),
                  ],
                ),
                child: _loadingInvoices
                    ? const Padding(
                        padding: EdgeInsets.all(24),
                        child: Center(child: CircularProgressIndicator()),
                      )
                    : _invoiceError != null
                        ? V21ErrorBanner(
                            message: _invoiceError!,
                            onRetry: _loadInvoices,
                          )
                        : _invoices.isEmpty
                            ? const V21EmptyBox(title: '所选时间范围暂无电子发票申请记录')
                            : SingleChildScrollView(
                                scrollDirection: Axis.horizontal,
                                child: DataTable(
                                  columnSpacing: 18,
                                  horizontalMargin: 12,
                                  headingRowHeight: 40,
                                  dataRowMinHeight: 48,
                                  dataRowMaxHeight: 62,
                                  columns: const [
                                    DataColumn(label: Text('订单号')),
                                    DataColumn(label: Text('购方发票抬头 / 税号')),
                                    DataColumn(label: Text('可开票金额')),
                                    DataColumn(label: Text('接收手机 / 邮箱')),
                                    DataColumn(label: Text('状态')),
                                    DataColumn(label: Text('操作')),
                                  ],
                                  rows: [
                                    for (final inv in _invoices)
                                      () {
                                        final invStatus = v21Str(
                                          inv['invoice_status'] ??
                                              inv['invoiceStatus'] ??
                                              inv['status'],
                                          'PENDING',
                                        );
                                        final upper = invStatus.toUpperCase();
                                        final isIssued = upper == 'SUCCESS' ||
                                            upper == 'ISSUED';
                                        final taxNo = v21Str(
                                          inv['buyer_tax_no'] ??
                                              inv['buyerTaxNo'],
                                        );
                                        final contact = [
                                          v21Str(
                                            inv['buyer_phone'] ??
                                                inv['buyerPhone'],
                                          ),
                                          v21Str(
                                            inv['buyer_email'] ??
                                                inv['buyerEmail'],
                                          ),
                                        ].where((s) => s.isNotEmpty).join(' · ');

                                        return DataRow(
                                          cells: [
                                            DataCell(
                                              Text(
                                                v21Str(
                                                  inv['order_no'] ??
                                                      inv['orderNo'],
                                                ),
                                                style: const TextStyle(
                                                  fontFamily: 'monospace',
                                                  fontWeight: FontWeight.w600,
                                                ),
                                              ),
                                            ),
                                            DataCell(
                                              Column(
                                                mainAxisAlignment:
                                                    MainAxisAlignment.center,
                                                crossAxisAlignment:
                                                    CrossAxisAlignment.start,
                                                children: [
                                                  Text(
                                                    v21Str(
                                                      inv['buyer_title'] ??
                                                          inv['buyerTitle'] ??
                                                          inv['title'] ??
                                                          inv['buyerName'],
                                                      '-',
                                                    ),
                                                    style: const TextStyle(
                                                      fontWeight:
                                                          FontWeight.w700,
                                                    ),
                                                  ),
                                                  if (taxNo.isNotEmpty)
                                                    Text(
                                                      taxNo,
                                                      style: TextStyle(
                                                        fontSize: 11,
                                                        color: context.v21Ink3,
                                                      ),
                                                    ),
                                                ],
                                              ),
                                            ),
                                            DataCell(
                                              Text(
                                                v21Yuan(
                                                  inv['invoice_amount'] ??
                                                      inv['invoiceAmount'] ??
                                                      inv['amount'],
                                                ),
                                                style: const TextStyle(
                                                  fontWeight: FontWeight.w700,
                                                ),
                                              ),
                                            ),
                                            DataCell(
                                              Text(
                                                contact.isEmpty ? '-' : contact,
                                              ),
                                            ),
                                            DataCell(
                                              V21Badge(
                                                _invoiceStatusLabel(invStatus),
                                                tone: isIssued
                                                    ? V21Tone.ok
                                                    : (upper == 'REJECTED' ||
                                                            upper == 'FAILED'
                                                        ? V21Tone.danger
                                                        : V21Tone.warn),
                                              ),
                                            ),
                                            DataCell(
                                              Row(
                                                mainAxisSize: MainAxisSize.min,
                                                children: [
                                                  if (!isIssued) ...[
                                                    FilledButton(
                                                      style:
                                                          FilledButton.styleFrom(
                                                        backgroundColor:
                                                            _brandBlue,
                                                        foregroundColor:
                                                            Colors.white,
                                                      ),
                                                      onPressed: () =>
                                                          _handleInvoiceAction(
                                                        inv,
                                                        true,
                                                      ),
                                                      child:
                                                          const Text('录入票号开具'),
                                                    ),
                                                    const SizedBox(width: 6),
                                                    TextButton(
                                                      onPressed: () =>
                                                          _handleInvoiceAction(
                                                        inv,
                                                        false,
                                                      ),
                                                      child: Text(
                                                        '驳回',
                                                        style: TextStyle(
                                                          color:
                                                              context.v21Danger,
                                                        ),
                                                      ),
                                                    ),
                                                  ] else
                                                    OutlinedButton(
                                                      onPressed: () =>
                                                          _repushWechatCard(
                                                        inv,
                                                      ),
                                                      child: const Text(
                                                        '重推微信卡包',
                                                      ),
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
              ),
            ],
          ),
    );
  }

  Widget _buildDeliveryListItem(
    BuildContext context,
    Map<String, dynamic> d,
  ) {
    final selected = _selectedDelivery?['id'] == d['id'];
    final orderNo = v21Str(d['orderNo'] ?? d['order_no'], '#${d['id']}');
    final rawStatus = v21Str(
      d['dispatch_status'] ?? d['status'] ?? d['delivery_status'],
    );
    final rawZsqStatus = v21Str(d['zsq_dispatch_status']);
    final riderName = v21Str(
      d['zsq_rider_name'] ?? d['riderName'] ?? d['rider_name'],
      '待接单',
    );
    final supplierName = v21Str(d['zsq_delivery_supplier_name']);
    final receiverName = v21Str(d['receiver_name'] ?? d['receiverName']);
    final addressFull = v21Str(d['address_full'] ?? d['addressFull']);
    final deliveryFee = v21Double(d['delivery_fee'] ?? d['deliveryFee']);
    final normalizedStatus = rawStatus.trim().toLowerCase();
    final normalizedZsq = rawZsqStatus.trim().toLowerCase();
    final needsRedispatch = normalizedStatus == 'dispatch_failed' ||
        normalizedStatus == 'failed' ||
        normalizedZsq == 'failed' ||
        normalizedZsq == 'rider_cancelled';

    return InkWell(
      onTap: () => _selectDelivery(d),
      borderRadius: BorderRadius.circular(10),
      child: Container(
        margin: const EdgeInsets.only(bottom: 8),
        padding: const EdgeInsets.all(12),
        decoration: BoxDecoration(
          color: selected ? context.v21AccentBg : context.v21Surface,
          borderRadius: BorderRadius.circular(10),
          border: Border.all(
            color: selected ? context.v21Accent : context.v21Border,
            width: selected ? 1.2 : 1,
          ),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text(
                    '单号 $orderNo',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      fontWeight: FontWeight.w700,
                      fontSize: 13,
                      color: context.v21Ink,
                    ),
                  ),
                ),
                const SizedBox(width: 8),
                V21Badge(
                  _deliveryStatusLabel(rawStatus),
                  tone: _deliveryStatusTone(rawStatus),
                ),
              ],
            ),
            const SizedBox(height: 6),
            Wrap(
              spacing: 10,
              runSpacing: 4,
              children: [
                Text(
                  '骑手：$riderName',
                  style: TextStyle(fontSize: 12, color: context.v21Ink2),
                ),
                if (supplierName.isNotEmpty)
                  Text(
                    '运力：$supplierName',
                    style: TextStyle(fontSize: 12, color: context.v21Ink2),
                  ),
                if (rawZsqStatus.isNotEmpty)
                  Text(
                    '发单状态：${_zsqDispatchStatusLabel(rawZsqStatus)}',
                    style: TextStyle(fontSize: 12, color: context.v21Ink3),
                  ),
                if (deliveryFee > 0)
                  Text(
                    '配送费：¥${deliveryFee.toStringAsFixed(2)}',
                    style: TextStyle(fontSize: 12, color: context.v21Ink3),
                  ),
              ],
            ),
            if (receiverName.isNotEmpty || addressFull.isNotEmpty) ...[
              const SizedBox(height: 4),
              Text(
                '收货：${receiverName.isEmpty ? '匿名顾客' : receiverName}${addressFull.isNotEmpty ? ' · $addressFull' : ''}',
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(fontSize: 11.5, color: context.v21Ink3),
              ),
            ],
            const SizedBox(height: 8),
            Row(
              mainAxisAlignment: MainAxisAlignment.end,
              children: [
                OutlinedButton(
                  style: OutlinedButton.styleFrom(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 10,
                      vertical: 4,
                    ),
                    minimumSize: Size.zero,
                    tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                  ),
                  onPressed: () =>
                      _dispatchZsq(d, redispatch: needsRedispatch),
                  child: Text(
                    needsRedispatch ? '重新派单' : '呼叫骑手',
                    style: const TextStyle(fontSize: 12),
                  ),
                ),
                const SizedBox(width: 8),
                OutlinedButton(
                  style: OutlinedButton.styleFrom(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 10,
                      vertical: 4,
                    ),
                    minimumSize: Size.zero,
                    tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                  ),
                  onPressed: () => _selectDelivery(d),
                  child: const Text(
                    '轨迹追踪',
                    style: TextStyle(fontSize: 12),
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }

  static String _deliveryStatusLabel(String raw) {
    final s = raw.trim().toLowerCase();
    return switch (s) {
      '' => '待派单',
      'submitted' => '待支付',
      'paid' => '已支付待接单',
      'pending' || 'waiting_dispatch' => '待派单',
      'waiting_rider' => '等待骑手接单',
      'accepted' => '商家已接单',
      'dispatched' => '已呼叫骑手',
      'arrived_shop' || 'at_shop' => '骑手已到店',
      'picked_up' => '骑手已取餐',
      'delivering' || 'in_delivery' => '配送中',
      'completed' || 'delivered' => '已送达',
      'cancelled' || 'canceled' => '已取消',
      'dispatch_failed' || 'failed' => '配送异常',
      'rider_cancelled' => '骑手已取消',
      _ => raw,
    };
  }

  static V21Tone _deliveryStatusTone(String raw) {
    final s = raw.trim().toLowerCase();
    if (const {'completed', 'delivered'}.contains(s)) return V21Tone.ok;
    if (const {'delivering', 'in_delivery', 'picked_up', 'dispatched', 'accepted'}
        .contains(s)) {
      return V21Tone.info;
    }
    if (const {'dispatch_failed', 'failed', 'rider_cancelled'}.contains(s)) {
      return V21Tone.danger;
    }
    if (const {'cancelled', 'canceled'}.contains(s)) return V21Tone.neutral;
    return V21Tone.warn;
  }

  static String _zsqDispatchStatusLabel(String raw) {
    return switch (raw.trim().toLowerCase()) {
      'none' || '' => '未呼叫运力',
      'pending' => '呼叫运力中',
      'dispatched' => '已派发骑手',
      'completed' => '运力已完成',
      'failed' => '呼叫失败',
      'rider_cancelled' => '骑手取消接单',
      'order_missing' => '运力单缺失',
      'cancelled' || 'canceled' => '已取消呼叫',
      _ => raw,
    };
  }

  static String _zsqPhaseLabel(String raw) {
    return switch (raw.trim().toUpperCase()) {
      'PENDING' || 'WAITING_RIDER' => '等待骑手接单',
      'ACCEPTED' || 'RIDER_ACCEPTED' => '骑手已接单',
      'ARRIVED_SHOP' || 'AT_SHOP' => '骑手已到店',
      'PICKED_UP' => '骑手已取餐',
      'DELIVERING' || 'IN_DELIVERY' => '骑手配送中',
      'DELIVERED' || 'COMPLETED' => '已送达完成',
      'CANCELLED' || 'CANCELED' => '配送已取消',
      _ => _deliveryStatusLabel(raw),
    };
  }

  static String _integrationTypeLabel(String raw) {
    return switch (raw.trim().toUpperCase()) {
      'AGGREGATOR' => '聚合运力平台',
      'DIRECT_API' => '品牌直连接口',
      'STORE_SELF' => '门店自配骑手',
      'SELF_DELIVERY' => '自有骑手配送',
      '' => '未设置',
      _ => raw,
    };
  }

  static String _invoiceStatusLabel(String raw) {
    return switch (raw.trim().toUpperCase()) {
      'PENDING_SCAN' || 'PENDING' => '待顾客扫码',
      'TITLE_SUBMITTED' => '待审核开具',
      'ISSUING' => '开具中',
      'SUCCESS' || 'ISSUED' => '已开具',
      'REJECTED' => '已驳回',
      'FAILED' => '开具失败',
      _ => raw,
    };
  }

  static double _haversineKm(
    double lat1,
    double lon1,
    double lat2,
    double lon2,
  ) {
    const r = 6371.0;
    final dLat = (lat2 - lat1) * math.pi / 180.0;
    final dLon = (lon2 - lon1) * math.pi / 180.0;
    final a = math.sin(dLat / 2) * math.sin(dLat / 2) +
        math.cos(lat1 * math.pi / 180.0) *
            math.cos(lat2 * math.pi / 180.0) *
            math.sin(dLon / 2) *
            math.sin(dLon / 2);
    return r * 2 * math.atan2(math.sqrt(a), math.sqrt(1 - a));
  }
}

class _DistanceTierRowWidget extends StatefulWidget {
  const _DistanceTierRowWidget({
    super.key,
    required this.index,
    required this.tier,
    required this.canDelete,
    required this.onChangedToKm,
    required this.onChangedFee,
    required this.onDelete,
  });

  final int index;
  final V21DistanceFeeTier tier;
  final bool canDelete;
  final ValueChanged<double> onChangedToKm;
  final ValueChanged<double> onChangedFee;
  final VoidCallback onDelete;

  @override
  State<_DistanceTierRowWidget> createState() => _DistanceTierRowWidgetState();
}

class _DistanceTierRowWidgetState extends State<_DistanceTierRowWidget> {
  late final TextEditingController _toKmCtrl;
  late final TextEditingController _feeCtrl;

  @override
  void initState() {
    super.initState();
    _toKmCtrl = TextEditingController(
      text: widget.tier.toKm.toStringAsFixed(1),
    );
    _feeCtrl = TextEditingController(
      text: widget.tier.fee.toStringAsFixed(2),
    );
  }

  @override
  void didUpdateWidget(covariant _DistanceTierRowWidget oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.tier.toKm != widget.tier.toKm) {
      final nextTo = widget.tier.toKm.toStringAsFixed(1);
      if (double.tryParse(_toKmCtrl.text.trim()) != widget.tier.toKm) {
        _toKmCtrl.text = nextTo;
      }
    }
    if (oldWidget.tier.fee != widget.tier.fee) {
      final nextFee = widget.tier.fee.toStringAsFixed(2);
      if (double.tryParse(_feeCtrl.text.trim()) != widget.tier.fee) {
        _feeCtrl.text = nextFee;
      }
    }
  }

  @override
  void dispose() {
    _toKmCtrl.dispose();
    _feeCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return Container(
      margin: const EdgeInsets.only(bottom: 8),
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      decoration: BoxDecoration(
        color: context.v21Subtle,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: context.v21Border),
      ),
      child: Wrap(
        spacing: 12,
        runSpacing: 8,
        alignment: WrapAlignment.spaceBetween,
        crossAxisAlignment: WrapCrossAlignment.center,
        children: [
          Wrap(
            spacing: 10,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              SizedBox(
                width: 176,
                child: Text(
                  '阶梯 ${widget.index + 1}：${widget.tier.fromKm.toStringAsFixed(1)} km < 距离 ≤',
                  maxLines: 1,
                  softWrap: false,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    fontSize: 12.5,
                    fontWeight: FontWeight.w600,
                    color: context.v21Ink2,
                  ),
                ),
              ),
              Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  SizedBox(
                    width: 96,
                    child: TextField(
                      controller: _toKmCtrl,
                      keyboardType: TextInputType.number,
                      onChanged: (v) {
                        final parsed = double.tryParse(v.trim());
                        if (parsed != null) widget.onChangedToKm(parsed);
                      },
                    ),
                  ),
                  const SizedBox(width: 6),
                  const Text(
                    'km',
                    maxLines: 1,
                    softWrap: false,
                    style: TextStyle(fontSize: 12.5),
                  ),
                ],
              ),
              Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  const Text(
                    '收 ¥',
                    maxLines: 1,
                    softWrap: false,
                    style: TextStyle(
                      fontSize: 12.5,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  const SizedBox(width: 6),
                  SizedBox(
                    width: 96,
                    child: TextField(
                      controller: _feeCtrl,
                      keyboardType: TextInputType.number,
                      onChanged: (v) {
                        final parsed = double.tryParse(v.trim());
                        if (parsed != null) widget.onChangedFee(parsed);
                      },
                    ),
                  ),
                ],
              ),
            ],
          ),
          OutlinedButton(
            style: OutlinedButton.styleFrom(
              foregroundColor: context.v21Danger,
              side: BorderSide(
                color: context.v21Danger.withValues(alpha: 0.4),
              ),
            ),
            onPressed: widget.canDelete ? widget.onDelete : null,
            child: const Text('删除阶梯'),
          ),
        ],
      ),
    );
  }
}

/// 绑定对话框生命周期释放所有临时 `TextEditingController`，
/// 避免在关闭动画完成前过早 dispose 或遗漏释放导致内存泄漏。
class _OwnedDialogControllers extends StatefulWidget {
  const _OwnedDialogControllers({
    required this.controllers,
    required this.child,
  });

  final List<TextEditingController> controllers;
  final Widget child;

  @override
  State<_OwnedDialogControllers> createState() =>
      _OwnedDialogControllersState();
}

class _OwnedDialogControllersState extends State<_OwnedDialogControllers> {
  @override
  void dispose() {
    for (final ctrl in widget.controllers) {
      ctrl.dispose();
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => widget.child;
}
