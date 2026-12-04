import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import 'admin_v21_theme.dart';
import 'v21_time_range_bar.dart';

enum _CouponFilter {
  all,
  publicCenter,
  directedOnly,
  disabled,
}

/// 6. 优惠券中心（WI-149 重构版）
/// L2：优惠券管理 / 核销记录与收益归因（直连 /admin/coupon/* 与 /admin/analytics/commercial/coupon-attribution）
class V21CouponsPage extends StatefulWidget {
  const V21CouponsPage({
    super.key,
    required this.appState,
    required this.client,
  });

  final AppState appState;
  final AdminApiClient client;

  @override
  State<V21CouponsPage> createState() => _V21CouponsPageState();
}

class _V21CouponsPageState extends State<V21CouponsPage> {
  int _tab = 0;

  bool _loadingCoupons = true;
  String? _couponError;
  List<Map<String, dynamic>> _coupons = const [];
  final TextEditingController _searchCtrl = TextEditingController();
  String _searchKeyword = '';
  _CouponFilter _filter = _CouponFilter.all;

  late V21TimeRangeValue _attrRange =
      V21TimeRangeValue.fromPreset(V21TimePreset.days30);
  bool _loadingAttr = false;
  String? _attrError;
  Map<String, dynamic> _attribution = const {};

  static const _validClaimConditions = <String>{
    'NONE',
    'NEW_USER',
    'BIND_PHONE',
    'MEMBER_ONLY',
    'BIRTHDAY_MONTH',
    'MIN_ORDERS',
    'INVITE_COUNT',
  };

  static const _claimConditionItems = <DropdownMenuItem<String>>[
    DropdownMenuItem(value: 'NONE', child: Text('无门槛公开领（所有人可领）')),
    DropdownMenuItem(value: 'NEW_USER', child: Text('新客专享（历史消费 0 单）')),
    DropdownMenuItem(value: 'BIND_PHONE', child: Text('绑定手机号可领')),
    DropdownMenuItem(value: 'MEMBER_ONLY', child: Text('会员专享（已注册会员）')),
    DropdownMenuItem(value: 'BIRTHDAY_MONTH', child: Text('生日月专享（生日当月可领）')),
    DropdownMenuItem(value: 'MIN_ORDERS', child: Text('消费满 N 单解锁')),
    DropdownMenuItem(value: 'INVITE_COUNT', child: Text('邀请 N 位好友解锁（合规裂变）')),
  ];

  @override
  void initState() {
    super.initState();
    _loadCoupons();
  }

  @override
  void dispose() {
    _searchCtrl.dispose();
    super.dispose();
  }

  @override
  void didUpdateWidget(covariant V21CouponsPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId) {
      _loadCoupons();
      if (_tab == 1) _loadAttribution();
    }
  }

  Future<void> _loadCoupons() async {
    setState(() {
      _loadingCoupons = true;
      _couponError = null;
    });
    try {
      final raw = await widget.client.get(
        couponListEndpoint,
        query: {'pageNum': 1, 'pageSize': 50},
      );
      if (!mounted) return;
      setState(() {
        _coupons = v21List(raw);
        _loadingCoupons = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _couponError = e.toString();
        _loadingCoupons = false;
      });
    }
  }

  Future<void> _loadAttribution() async {
    setState(() {
      _loadingAttr = true;
      _attrError = null;
    });
    try {
      final raw = await widget.client.get(
        commercialCouponAttributionEndpoint,
        query: {
          'startDate': _attrRange.startIso,
          'endDate': _attrRange.endIso,
        },
      );
      if (!mounted) return;
      final root = v21Map(raw);
      setState(() {
        _attribution = root['data'] is Map ? v21Map(root['data']) : root;
        _loadingAttr = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _attrError = e.toString();
        _loadingAttr = false;
      });
    }
  }

  Future<void> _openCreateCouponDialog() async {
    final nameCtrl = TextEditingController();
    final discountCtrl = TextEditingController(text: '15');
    final minCtrl = TextEditingController(text: '80');
    final stockCtrl = TextEditingController(text: '100');
    final perUserLimitCtrl = TextEditingController(text: '1');
    final condValueCtrl = TextEditingController(text: '1');
    String couponType = 'full_reduction';
    String claimConditionType = 'NONE';
    bool centerVisible = false;

    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setModal) => AlertDialog(
          title: const Text('新建优惠券模板'),
          content: SizedBox(
            width: 460,
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  TextField(
                    controller: nameCtrl,
                    decoration: const InputDecoration(
                      labelText: '优惠券名称 *',
                      hintText: '例如：午市满80减15元券',
                    ),
                  ),
                  const SizedBox(height: 10),
                  DropdownButtonFormField<String>(
                    isExpanded: true,
                    initialValue: couponType,
                    decoration: const InputDecoration(labelText: '券类型'),
                    items: const [
                      DropdownMenuItem(value: 'full_reduction', child: Text('满减券')),
                      DropdownMenuItem(value: 'discount', child: Text('折扣券（填90表示9折）')),
                      DropdownMenuItem(value: 'direct_reduction', child: Text('无门槛立减券')),
                    ],
                    onChanged: (v) {
                      if (v != null) setModal(() => couponType = v);
                    },
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: discountCtrl,
                          keyboardType: TextInputType.number,
                          decoration: InputDecoration(
                            labelText: couponType == 'discount'
                                ? '折扣值 (10~99，如88=8.8折) *'
                                : '优惠面额 (元) *',
                          ),
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: minCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(labelText: '满多少可用 (元)'),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: stockCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(labelText: '发放库存（-1 不限量）'),
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: perUserLimitCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(labelText: '领券中心每人限领(张)'),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    value: centerVisible,
                    onChanged: (v) => setModal(() => centerVisible = v),
                    title: const Text('投放至小程序领券中心'),
                    subtitle: const Text(
                      '默认关闭：仅支持后台定向发券、兑换码或邀请活动发放，避免内部券被随意领取',
                      style: TextStyle(fontSize: 12),
                    ),
                  ),
                  const SizedBox(height: 8),
                  DropdownButtonFormField<String>(
                    isExpanded: true,
                    initialValue: claimConditionType,
                    decoration: const InputDecoration(labelText: '领券中心领取条件'),
                    items: _claimConditionItems,
                    onChanged: (v) {
                      if (v != null) setModal(() => claimConditionType = v);
                    },
                  ),
                  if (claimConditionType == 'MIN_ORDERS' ||
                      claimConditionType == 'INVITE_COUNT') ...[
                    const SizedBox(height: 10),
                    TextField(
                      controller: condValueCtrl,
                      keyboardType: TextInputType.number,
                      decoration: InputDecoration(
                        labelText: claimConditionType == 'MIN_ORDERS'
                            ? '需累计消费订单数 (单) *'
                            : '需成功邀请好友人数 (人) *',
                      ),
                    ),
                  ],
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
              child: const Text('立即创建'),
            ),
          ],
        ),
      ),
    );
    if (ok != true || nameCtrl.text.trim().isEmpty) return;
    final parsedDiscount = double.tryParse(discountCtrl.text.trim());
    if (parsedDiscount == null || parsedDiscount <= 0) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('请填写大于 0 的优惠面额或折扣值')),
      );
      return;
    }
    if (couponType == 'discount' && (parsedDiscount < 10 || parsedDiscount >= 100)) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('折扣券数值请填写 10～99（如 88 表示 8.8 折，90 表示 9 折）')),
      );
      return;
    }
    final now = DateTime.now();
    final end = now.add(const Duration(days: 30));
    final parsedLimit = int.tryParse(perUserLimitCtrl.text.trim()) ?? 1;
    try {
      await widget.client.post(
        couponAddEndpoint,
        body: {
          'coupon_name': nameCtrl.text.trim(),
          'couponName': nameCtrl.text.trim(),
          'coupon_type': couponType,
          'couponType': couponType,
          'discount_value': double.tryParse(discountCtrl.text.trim()) ?? 10,
          'discountValue': double.tryParse(discountCtrl.text.trim()) ?? 10,
          'min_amount': double.tryParse(minCtrl.text.trim()) ?? 0,
          'minAmount': double.tryParse(minCtrl.text.trim()) ?? 0,
          'stock': int.tryParse(stockCtrl.text.trim()) ?? 100,
          'center_visible': centerVisible ? 1 : 0,
          'per_user_limit': parsedLimit > 0 ? parsedLimit : 1,
          'claim_condition_type': claimConditionType,
          'claim_condition_value': (claimConditionType == 'MIN_ORDERS' ||
                  claimConditionType == 'INVITE_COUNT')
              ? (int.tryParse(condValueCtrl.text.trim()) ?? 1)
              : 0,
          'start_time': '${v21DateIso(now)} 00:00:00',
          'end_time': '${v21DateIso(end)} 23:59:59',
          'validity_time': 720,
          'status': 1,
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已创建优惠券：${nameCtrl.text.trim()}')),
      );
      await _loadCoupons();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('创建优惠券失败：$e')),
      );
    }
  }

  Future<void> _openEditCouponDialog(Map<String, dynamic> c) async {
    final id = v21Int(c['id']);
    if (id <= 0) return;
    final nameCtrl = TextEditingController(
      text: v21Str(c['couponName'] ?? c['coupon_name'], ''),
    );
    final discountCtrl = TextEditingController(
      text: v21Str(c['discountValue'] ?? c['discount_value'], '10'),
    );
    final minCtrl = TextEditingController(
      text: v21Str(c['minAmount'] ?? c['min_amount'], '0'),
    );
    final stockCtrl = TextEditingController(text: v21Str(c['stock'], '-1'));
    final perUserLimitCtrl = TextEditingController(
      text: v21Str(c['per_user_limit'] ?? c['perUserLimit'], '1'),
    );
    var claimConditionType = v21Str(
      c['claim_condition_type'] ?? c['claimConditionType'],
      'NONE',
    ).toUpperCase();
    if (!_validClaimConditions.contains(claimConditionType)) {
      claimConditionType = 'NONE';
    }
    final existingCondVal =
        v21Int(c['claim_condition_value'] ?? c['claimConditionValue'], 1);
    final condValueCtrl = TextEditingController(
      text: (existingCondVal > 0 ? existingCondVal : 1).toString(),
    );
    var couponType =
        v21Str(c['couponType'] ?? c['coupon_type'], 'full_reduction');
    if (couponType != 'full_reduction' &&
        couponType != 'discount' &&
        couponType != 'direct_reduction') {
      couponType = 'full_reduction';
    }
    var centerVisible =
        v21Int(c['center_visible'] ?? c['centerVisible'], 0) == 1;

    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setModal) => AlertDialog(
          title: const Text('编辑优惠券模板'),
          content: SizedBox(
            width: 460,
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  TextField(
                    controller: nameCtrl,
                    decoration: const InputDecoration(labelText: '优惠券名称 *'),
                  ),
                  const SizedBox(height: 10),
                  DropdownButtonFormField<String>(
                    isExpanded: true,
                    initialValue: couponType,
                    decoration: const InputDecoration(labelText: '券类型'),
                    items: const [
                      DropdownMenuItem(value: 'full_reduction', child: Text('满减券')),
                      DropdownMenuItem(value: 'discount', child: Text('折扣券（填90表示9折）')),
                      DropdownMenuItem(value: 'direct_reduction', child: Text('无门槛立减券')),
                    ],
                    onChanged: (v) {
                      if (v != null) setModal(() => couponType = v);
                    },
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: discountCtrl,
                          keyboardType: TextInputType.number,
                          decoration: InputDecoration(
                            labelText: couponType == 'discount'
                                ? '折扣值 (10~99，如88=8.8折) *'
                                : '优惠面额 (元) *',
                          ),
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: minCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(labelText: '满多少可用 (元)'),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: stockCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(labelText: '发放库存（-1 不限量）'),
                        ),
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: perUserLimitCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(labelText: '领券中心每人限领(张)'),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    value: centerVisible,
                    onChanged: (v) => setModal(() => centerVisible = v),
                    title: const Text('投放至小程序领券中心'),
                  ),
                  const SizedBox(height: 8),
                  DropdownButtonFormField<String>(
                    isExpanded: true,
                    initialValue: claimConditionType,
                    decoration: const InputDecoration(labelText: '领券中心领取条件'),
                    items: _claimConditionItems,
                    onChanged: (v) {
                      if (v != null) setModal(() => claimConditionType = v);
                    },
                  ),
                  if (claimConditionType == 'MIN_ORDERS' ||
                      claimConditionType == 'INVITE_COUNT') ...[
                    const SizedBox(height: 10),
                    TextField(
                      controller: condValueCtrl,
                      keyboardType: TextInputType.number,
                      decoration: InputDecoration(
                        labelText: claimConditionType == 'MIN_ORDERS'
                            ? '需累计消费订单数 (单) *'
                            : '需成功邀请好友人数 (人) *',
                      ),
                    ),
                  ],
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
              child: const Text('保存修改'),
            ),
          ],
        ),
      ),
    );
    if (ok != true || nameCtrl.text.trim().isEmpty) return;
    final parsedEditDiscount = double.tryParse(discountCtrl.text.trim());
    if (parsedEditDiscount == null || parsedEditDiscount <= 0) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('请填写大于 0 的优惠面额或折扣值')),
      );
      return;
    }
    if (couponType == 'discount' && (parsedEditDiscount < 10 || parsedEditDiscount >= 100)) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('折扣券数值请填写 10～99（如 88 表示 8.8 折，90 表示 9 折）')),
      );
      return;
    }
    final parsedLimit = int.tryParse(perUserLimitCtrl.text.trim()) ?? 1;
    try {
      await widget.client.post(
        couponUpdateEndpoint,
        body: {
          'id': id,
          'coupon_name': nameCtrl.text.trim(),
          'couponName': nameCtrl.text.trim(),
          'coupon_type': couponType,
          'couponType': couponType,
          'discount_value': double.tryParse(discountCtrl.text.trim()) ?? 10,
          'discountValue': double.tryParse(discountCtrl.text.trim()) ?? 10,
          'min_amount': double.tryParse(minCtrl.text.trim()) ?? 0,
          'minAmount': double.tryParse(minCtrl.text.trim()) ?? 0,
          'stock': int.tryParse(stockCtrl.text.trim()) ?? -1,
          'center_visible': centerVisible ? 1 : 0,
          'per_user_limit': parsedLimit > 0 ? parsedLimit : 1,
          'claim_condition_type': claimConditionType,
          'claim_condition_value': (claimConditionType == 'MIN_ORDERS' ||
                  claimConditionType == 'INVITE_COUNT')
              ? (int.tryParse(condValueCtrl.text.trim()) ?? 1)
              : 0,
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已更新优惠券：${nameCtrl.text.trim()}')),
      );
      await _loadCoupons();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('更新优惠券失败：$e')),
      );
    }
  }

  Future<void> _toggleCenterVisible(Map<String, dynamic> c) async {
    final id = v21Int(c['id']);
    if (id <= 0) return;
    final current = v21Int(c['center_visible'] ?? c['centerVisible'], 0) == 1;
    final next = current ? 0 : 1;
    try {
      await widget.client.post(
        couponUpdateEndpoint,
        body: {'id': id, 'center_visible': next},
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            next == 1 ? '已上架至小程序领券中心（公开可领）' : '已撤出领券中心（仅限内部/兑换码/定向发放）',
          ),
        ),
      );
      await _loadCoupons();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('更新投放状态失败：$e')),
      );
    }
  }

  Future<void> _toggleCouponStatus(Map<String, dynamic> c) async {
    final id = v21Int(c['id']);
    if (id <= 0) return;
    final active = v21Int(c['status'], 1) == 1;
    final nextStatus = active ? 0 : 1;
    try {
      await widget.client.post(
        couponUpdateEndpoint,
        body: {'id': id, 'status': nextStatus},
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(nextStatus == 1 ? '已启用该优惠券' : '已停用该优惠券')),
      );
      await _loadCoupons();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('切换状态失败：$e')),
      );
    }
  }

  Future<void> _deleteCoupon(Map<String, dynamic> c) async {
    final id = v21Int(c['id']);
    if (id <= 0) return;
    final name = v21Str(c['couponName'] ?? c['coupon_name'], '#$id');
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('确认删除优惠券'),
        content: Text('确定删除优惠券「$name」吗？删除后不可恢复。'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: const Color(0xffd92d20),
            ),
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('确认删除'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;
    try {
      await widget.client.get(couponDeleteEndpoint, query: {'id': id});
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已删除优惠券：$name')),
      );
      await _loadCoupons();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('删除优惠券失败：$e')),
      );
    }
  }

  static bool _isPublic(Map<String, dynamic> c) =>
      v21Int(c['center_visible'] ?? c['centerVisible'], 0) == 1;

  static bool _isActive(Map<String, dynamic> c) => v21Int(c['status'], 1) == 1;

  static bool _isLowStock(Map<String, dynamic> c) {
    final stock = v21Int(c['stock'], -1);
    if (stock < 0) return false;
    final granted = v21Int(c['grantedCount'] ?? c['granted_count'], 0);
    final total = stock + granted;
    if (stock == 0) return true;
    if (total <= 0) return stock <= 10;
    return (stock / total) < 0.2;
  }

  static String _claimConditionLabel(Map<String, dynamic> c) {
    final type = v21Str(
      c['claim_condition_type'] ?? c['claimConditionType'],
      'NONE',
    ).toUpperCase();
    final val = v21Int(
      c['claim_condition_value'] ?? c['claimConditionValue'],
      1,
    );
    switch (type) {
      case 'NEW_USER':
        return '新客专享';
      case 'BIND_PHONE':
        return '绑定手机号可领';
      case 'MEMBER_ONLY':
        return '会员专享';
      case 'BIRTHDAY_MONTH':
        return '生日月专享';
      case 'MIN_ORDERS':
        return '消费满 ${val > 0 ? val : 1} 单可领';
      case 'INVITE_COUNT':
        return '邀请 ${val > 0 ? val : 1} 位好友可领';
      default:
        return '无门槛领取';
    }
  }

  static String _couponTypeLabel(Object? raw) {
    switch (v21Str(raw, '').toLowerCase()) {
      case 'full_reduction':
        return '满减券';
      case 'discount':
        return '折扣券';
      case 'direct_reduction':
        return '无门槛立减';
      default:
        return v21Str(raw, '优惠券');
    }
  }

  static String _shortDate(Object? raw) {
    final s = v21Str(raw, '').trim();
    if (s.length >= 10) return s.substring(5, 10);
    return s;
  }

  List<Map<String, dynamic>> get _filteredCoupons {
    final kw = _searchKeyword.trim().toLowerCase();
    return _coupons.where((c) {
      if (kw.isNotEmpty) {
        final name = v21Str(c['couponName'] ?? c['coupon_name'], '').toLowerCase();
        if (!name.contains(kw)) return false;
      }
      switch (_filter) {
        case _CouponFilter.all:
          return true;
        case _CouponFilter.publicCenter:
          return _isPublic(c);
        case _CouponFilter.directedOnly:
          return !_isPublic(c);
        case _CouponFilter.disabled:
          return !_isActive(c);
      }
    }).toList(growable: false);
  }

  @override
  Widget build(BuildContext context) {
    return Column(
      children: [
        V21L2TabBar(
          tabs: const ['优惠券管理', '核销记录与收益归因'],
          selectedIndex: _tab,
          onSelect: (idx) {
            setState(() => _tab = idx);
            if (idx == 1 && _attribution.isEmpty) _loadAttribution();
          },
        ),
        Expanded(
          child: _tab == 0
              ? _buildManageTab(context)
              : _buildAttributionTab(context),
        ),
      ],
    );
  }

  Widget _buildManageTab(BuildContext context) {
    final totalCount = _coupons.length;
    final activeCount = _coupons.where(_isActive).length;
    final disabledCount = totalCount - activeCount;
    final publicCount = _coupons.where(_isPublic).length;
    final directedCount = totalCount - publicCount;
    final totalGranted = _coupons.fold<int>(
      0,
      (sum, c) => sum + v21Int(c['grantedCount'] ?? c['granted_count'], 0),
    );
    final lowStockCount =
        _coupons.where((c) => _isActive(c) && _isLowStock(c)).length;
    final visible = _filteredCoupons;

    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 36),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              // 1. 顶部 4 格实时 KPI 概览条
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
                        child: _CouponKpiCard(
                          label: '生效中模板',
                          value: '$activeCount',
                          valueSuffix: '/ $totalCount',
                          sub: '$disabledCount 个已停用模板',
                          icon: Icons.confirmation_number_outlined,
                          iconBg: const Color(0xffeff6ff),
                          iconFg: const Color(0xff2563eb),
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: _CouponKpiCard(
                          label: '领券中心公开券',
                          value: '$publicCount',
                          sub: '$directedCount 个仅限内部/定向发放',
                          icon: Icons.public_rounded,
                          iconBg: const Color(0xffecfdf3),
                          iconFg: const Color(0xff027a48),
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: _CouponKpiCard(
                          label: '累计已发放张数',
                          value: '$totalGranted',
                          sub: '覆盖公开自领与定向发券',
                          icon: Icons.send_outlined,
                          iconBg: const Color(0xfff4f3ff),
                          iconFg: const Color(0xff6941c6),
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: _CouponKpiCard(
                          label: '低库存 / 即将领完',
                          value: '$lowStockCount',
                          sub: lowStockCount > 0
                              ? '剩余库存 < 20% 建议补充'
                              : '所有生效券库存充足',
                          icon: Icons.warning_amber_rounded,
                          iconBg: const Color(0xfffffaeb),
                          iconFg: const Color(0xffd97706),
                        ),
                      ),
                    ],
                  );
                },
              ),
              const SizedBox(height: 14),

              // 2. 一体化搜索 + 筛选胶囊 + 操作工具栏
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                decoration: BoxDecoration(
                  color: context.v21Surface,
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: context.v21Border),
                ),
                child: Wrap(
                  spacing: 10,
                  runSpacing: 10,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  alignment: WrapAlignment.spaceBetween,
                  children: [
                    Wrap(
                      spacing: 10,
                      runSpacing: 8,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        SizedBox(
                          width: 230,
                          height: 36,
                          child: TextField(
                            controller: _searchCtrl,
                            onChanged: (v) => setState(() => _searchKeyword = v),
                            style: const TextStyle(fontSize: 13),
                            decoration: InputDecoration(
                              isDense: true,
                              hintText: '搜索优惠券名称...',
                              prefixIcon: const Icon(Icons.search, size: 17),
                              suffixIcon: _searchKeyword.isNotEmpty
                                  ? IconButton(
                                      padding: EdgeInsets.zero,
                                      icon: const Icon(Icons.close, size: 15),
                                      onPressed: () {
                                        _searchCtrl.clear();
                                        setState(() => _searchKeyword = '');
                                      },
                                    )
                                  : null,
                              contentPadding: const EdgeInsets.symmetric(
                                horizontal: 10,
                                vertical: 8,
                              ),
                              border: OutlineInputBorder(
                                borderRadius: BorderRadius.circular(8),
                                borderSide: BorderSide(color: context.v21Border),
                              ),
                            ),
                          ),
                        ),
                        Container(
                          padding: const EdgeInsets.all(3),
                          decoration: BoxDecoration(
                            color: context.v21Subtle,
                            borderRadius: BorderRadius.circular(8),
                            border: Border.all(color: context.v21Border),
                          ),
                          child: Wrap(
                            spacing: 2,
                            children: [
                              _FilterPill(
                                label: '全部 ($totalCount)',
                                active: _filter == _CouponFilter.all,
                                onTap: () =>
                                    setState(() => _filter = _CouponFilter.all),
                              ),
                              _FilterPill(
                                label: '领券中心公开 ($publicCount)',
                                active: _filter == _CouponFilter.publicCenter,
                                onTap: () => setState(
                                  () => _filter = _CouponFilter.publicCenter,
                                ),
                              ),
                              _FilterPill(
                                label: '仅定向/活动 ($directedCount)',
                                active: _filter == _CouponFilter.directedOnly,
                                onTap: () => setState(
                                  () => _filter = _CouponFilter.directedOnly,
                                ),
                              ),
                              _FilterPill(
                                label: '已停用 ($disabledCount)',
                                active: _filter == _CouponFilter.disabled,
                                onTap: () => setState(
                                  () => _filter = _CouponFilter.disabled,
                                ),
                              ),
                            ],
                          ),
                        ),
                      ],
                    ),
                    Wrap(
                      spacing: 8,
                      children: [
                        OutlinedButton.icon(
                          onPressed: _loadingCoupons ? null : _loadCoupons,
                          icon: const Icon(Icons.refresh, size: 15),
                          label: const Text('刷新'),
                        ),
                        FilledButton.icon(
                          onPressed: _openCreateCouponDialog,
                          icon: const Icon(Icons.add, size: 16),
                          label: const Text('新建优惠券'),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 14),

              if (_couponError != null) ...[
                V21ErrorBanner(message: _couponError!, onRetry: _loadCoupons),
                const SizedBox(height: 12),
              ],

              // 3. 实体票券感双列自适应网格（零横向滚动）
              if (_loadingCoupons)
                const Padding(
                  padding: EdgeInsets.symmetric(vertical: 48),
                  child: Center(child: CircularProgressIndicator()),
                )
              else if (visible.isEmpty)
                V21Card(
                  title: '优惠券模板列表（0）',
                  child: V21EmptyBox(
                    title: _coupons.isEmpty ? '暂无优惠券模板' : '当前筛选条件下无匹配优惠券',
                    subtitle: _coupons.isEmpty
                        ? '点击右上角“新建优惠券”开始配置营销活动'
                        : '请清空搜索词或切换上方筛选标签查看全部模板',
                  ),
                )
              else
                LayoutBuilder(
                  builder: (context, constraints) {
                    final cols = constraints.maxWidth >= 920 ? 2 : 1;
                    const gap = 14.0;
                    final cardWidth =
                        (constraints.maxWidth - (cols - 1) * gap) / cols;
                    return Wrap(
                      spacing: gap,
                      runSpacing: gap,
                      children: [
                        for (final c in visible)
                          SizedBox(
                            width: cardWidth,
                            child: _buildCouponTicketCard(context, c),
                          ),
                      ],
                    );
                  },
                ),
            ],
          ),
    );
  }

  Widget _buildCouponTicketCard(BuildContext context, Map<String, dynamic> c) {
    final active = _isActive(c);
    final isPublic = _isPublic(c);
    final typeRaw =
        v21Str(c['couponType'] ?? c['coupon_type'], '').toLowerCase();
    final name = v21Str(c['couponName'] ?? c['coupon_name'], '未命名优惠券');
    final discountVal = v21Double(c['discountValue'] ?? c['discount_value']);
    final minAmount = v21Double(c['minAmount'] ?? c['min_amount']);
    final stock = v21Int(c['stock'], -1);
    final granted = v21Int(c['grantedCount'] ?? c['granted_count'], 0);
    final perUserLimit =
        v21Int(c['per_user_limit'] ?? c['perUserLimit'], 1).clamp(1, 999);
    final condType = v21Str(
      c['claim_condition_type'] ?? c['claimConditionType'],
      'NONE',
    ).toUpperCase();
    final condLabel = _claimConditionLabel(c);
    final startShort = _shortDate(c['startTime'] ?? c['start_time']);
    final endShort = _shortDate(c['endTime'] ?? c['end_time']);
    final validityRange = (startShort.isNotEmpty && endShort.isNotEmpty)
        ? '$startShort ~ $endShort'
        : '长期有效';

    final List<Color> stubGradient;
    if (!active) {
      stubGradient = const [Color(0xff64748b), Color(0xff94a3b8)];
    } else if (typeRaw == 'discount') {
      stubGradient = const [Color(0xffd97706), Color(0xfff59e0b)];
    } else if (typeRaw == 'direct_reduction') {
      stubGradient = const [Color(0xff2563eb), Color(0xff4f46e5)];
    } else {
      stubGradient = const [Color(0xffe11d48), Color(0xfff97316)];
    }

    final String bigValue;
    final String bigUnit;
    if (typeRaw == 'discount') {
      bigValue = (discountVal / 10).toStringAsFixed(1);
      bigUnit = '折';
    } else {
      bigValue = discountVal == discountVal.roundToDouble()
          ? discountVal.toInt().toString()
          : discountVal.toStringAsFixed(1);
      bigUnit = '¥';
    }

    final minText = (typeRaw == 'direct_reduction' || minAmount <= 0)
        ? '无消费门槛'
        : '满 ¥${minAmount.toStringAsFixed(minAmount == minAmount.roundToDouble() ? 0 : 2)} 可用';

    final double progress;
    final String stockText;
    final bool lowStock = active && _isLowStock(c);
    if (stock < 0) {
      progress = 1.0;
      stockText = '已发 $granted 张 · 无限量';
    } else {
      final totalCap = granted + stock;
      progress = totalCap > 0 ? (granted / totalCap).clamp(0.0, 1.0) : 1.0;
      stockText = lowStock
          ? '已发 $granted / $totalCap（余 $stock 张）'
          : '已发 $granted / $totalCap 张';
    }

    return Opacity(
      opacity: active ? 1.0 : 0.78,
      child: Container(
        decoration: BoxDecoration(
          color: context.v21Surface,
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: context.v21Border),
          boxShadow: [
            BoxShadow(
              color: Colors.black.withValues(alpha: 0.03),
              blurRadius: 8,
              offset: const Offset(0, 2),
            ),
          ],
        ),
        clipBehavior: Clip.antiAlias,
        child: IntrinsicHeight(
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              // 左侧彩色票头
              Container(
                width: 138,
                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 14),
                decoration: BoxDecoration(
                  gradient: LinearGradient(
                    begin: Alignment.topLeft,
                    end: Alignment.bottomRight,
                    colors: stubGradient,
                  ),
                ),
                child: Column(
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: [
                    Container(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 8,
                        vertical: 2,
                      ),
                      decoration: BoxDecoration(
                        color: Colors.white.withValues(alpha: 0.22),
                        borderRadius: BorderRadius.circular(999),
                      ),
                      child: Text(
                        _couponTypeLabel(typeRaw),
                        style: const TextStyle(
                          color: Colors.white,
                          fontSize: 11,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                    ),
                    const SizedBox(height: 8),
                    Row(
                      mainAxisAlignment: MainAxisAlignment.center,
                      crossAxisAlignment: CrossAxisAlignment.baseline,
                      textBaseline: TextBaseline.alphabetic,
                      children: [
                        if (typeRaw != 'discount')
                          Text(
                            bigUnit,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 15,
                              fontWeight: FontWeight.w700,
                            ),
                          ),
                        Text(
                          bigValue,
                          style: const TextStyle(
                            color: Colors.white,
                            fontSize: 28,
                            fontWeight: FontWeight.w900,
                            height: 1.05,
                          ),
                        ),
                        if (typeRaw == 'discount')
                          Text(
                            bigUnit,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 14,
                              fontWeight: FontWeight.w700,
                            ),
                          ),
                      ],
                    ),
                    const SizedBox(height: 6),
                    Text(
                      minText,
                      textAlign: TextAlign.center,
                      style: TextStyle(
                        color: Colors.white.withValues(alpha: 0.92),
                        fontSize: 11,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ],
                ),
              ),

              // 右侧信息与操作区
              Expanded(
                child: Padding(
                  padding: const EdgeInsets.fromLTRB(14, 12, 14, 10),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    mainAxisAlignment: MainAxisAlignment.spaceBetween,
                    children: [
                      Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Row(
                            children: [
                              Expanded(
                                child: Text(
                                  name,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: const TextStyle(
                                    fontSize: 15,
                                    fontWeight: FontWeight.w800,
                                  ),
                                ),
                              ),
                              const SizedBox(width: 8),
                              V21Badge(
                                active ? '生效中' : '已停用',
                                tone: active ? V21Tone.ok : V21Tone.neutral,
                              ),
                            ],
                          ),
                          const SizedBox(height: 8),
                          Wrap(
                            spacing: 6,
                            runSpacing: 6,
                            children: [
                              V21Badge(
                                isPublic ? '领券中心公开' : '仅定向/活动',
                                tone: isPublic ? V21Tone.ok : V21Tone.neutral,
                              ),
                              V21Badge(
                                condLabel,
                                tone: condType == 'NONE'
                                    ? V21Tone.neutral
                                    : V21Tone.info,
                              ),
                              V21Badge(
                                '限领 $perUserLimit 张/人',
                                tone: V21Tone.neutral,
                              ),
                            ],
                          ),
                          const SizedBox(height: 10),
                          Row(
                            children: [
                              Expanded(
                                child: Text(
                                  stockText,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(
                                    fontSize: 11,
                                    fontWeight: lowStock
                                        ? FontWeight.w700
                                        : FontWeight.w500,
                                    color: lowStock
                                        ? const Color(0xffb54708)
                                        : context.v21Ink3,
                                  ),
                                ),
                              ),
                              const SizedBox(width: 8),
                              Text(
                                validityRange,
                                style: TextStyle(
                                  fontSize: 11,
                                  color: context.v21Ink3,
                                ),
                              ),
                            ],
                          ),
                          const SizedBox(height: 5),
                          ClipRRect(
                            borderRadius: BorderRadius.circular(999),
                            child: LinearProgressIndicator(
                              value: progress,
                              minHeight: 5,
                              backgroundColor: context.v21Subtle,
                              valueColor: AlwaysStoppedAnimation<Color>(
                                !active
                                    ? const Color(0xff94a3b8)
                                    : lowStock
                                        ? const Color(0xfff59e0b)
                                        : stock < 0
                                            ? const Color(0xff10b981)
                                            : const Color(0xff2563eb),
                              ),
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 10),
                      Container(
                        padding: const EdgeInsets.only(top: 8),
                        decoration: BoxDecoration(
                          border: Border(
                            top: BorderSide(color: context.v21Border),
                          ),
                        ),
                        child: Row(
                          children: [
                            Expanded(
                              child: Wrap(
                                spacing: 4,
                                runSpacing: 4,
                                children: [
                                  TextButton(
                                    style: TextButton.styleFrom(
                                      visualDensity: VisualDensity.compact,
                                      padding: const EdgeInsets.symmetric(
                                        horizontal: 8,
                                        vertical: 4,
                                      ),
                                    ),
                                    onPressed: () => _openEditCouponDialog(c),
                                    child: const Text('编辑'),
                                  ),
                                  TextButton(
                                    style: TextButton.styleFrom(
                                      visualDensity: VisualDensity.compact,
                                      padding: const EdgeInsets.symmetric(
                                        horizontal: 8,
                                        vertical: 4,
                                      ),
                                    ),
                                    onPressed: () => _toggleCenterVisible(c),
                                    child: Text(
                                      isPublic ? '撤出领券中心' : '上架领券中心',
                                    ),
                                  ),
                                  TextButton(
                                    style: TextButton.styleFrom(
                                      visualDensity: VisualDensity.compact,
                                      padding: const EdgeInsets.symmetric(
                                        horizontal: 8,
                                        vertical: 4,
                                      ),
                                    ),
                                    onPressed: () => _toggleCouponStatus(c),
                                    child: Text(active ? '停用' : '启用'),
                                  ),
                                ],
                              ),
                            ),
                            TextButton(
                              style: TextButton.styleFrom(
                                visualDensity: VisualDensity.compact,
                                foregroundColor: const Color(0xffd92d20),
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 8,
                                  vertical: 4,
                                ),
                              ),
                              onPressed: () => _deleteCoupon(c),
                              child: const Text('删除'),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildAttributionTab(BuildContext context) {
    final totalOrders = v21Int(_attribution['totalOrders']);
    final totalGmvFen = v21Int(_attribution['totalGmvFen']);
    final totalDiscountFen = v21Int(_attribution['totalDiscountFen']);
    final totalNetFen = v21Int(_attribution['totalNetContributionFen']);
    final roi = v21Double(_attribution['roi']);
    final byCoupon = v21List(_attribution['byCoupon']);
    final records = v21List(_attribution['records']);

    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 36),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              V21TimeRangeBar(
                value: _attrRange,
                presets: const [
                  V21TimePreset.days7,
                  V21TimePreset.days30,
                  V21TimePreset.thisMonth,
                ],
                onChanged: (next) {
                  setState(() => _attrRange = next);
                  _loadAttribution();
                },
                onRefresh: _loadAttribution,
                loading: _loadingAttr,
              ),
              const SizedBox(height: 14),
              if (_attrError != null) ...[
                V21ErrorBanner(
                  message: _attrError!,
                  onRetry: _loadAttribution,
                ),
                const SizedBox(height: 12),
              ],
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
                        child: _CouponKpiCard(
                          label: '核销订单数',
                          value: '$totalOrders 单',
                          sub: '真实已核销订单归因',
                          icon: Icons.receipt_long_outlined,
                          iconBg: const Color(0xffeff6ff),
                          iconFg: const Color(0xff2563eb),
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: _CouponKpiCard(
                          label: '带动售卖收入 (GMV)',
                          value: v21FenYuan(totalGmvFen),
                          sub: '用券订单原价售卖总额',
                          icon: Icons.payments_outlined,
                          iconBg: const Color(0xffecfdf3),
                          iconFg: const Color(0xff027a48),
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: _CouponKpiCard(
                          label: '累计优惠让利金额',
                          value: v21FenYuan(totalDiscountFen),
                          sub: '营销投入补贴成本',
                          icon: Icons.local_offer_outlined,
                          iconBg: const Color(0xfffffaeb),
                          iconFg: const Color(0xffd97706),
                        ),
                      ),
                      SizedBox(
                        width: w,
                        child: _CouponKpiCard(
                          label: '核销净实收贡献 & ROI',
                          value: '${roi.toStringAsFixed(2)}x',
                          sub: '净贡献 ${v21FenYuan(totalNetFen)}',
                          icon: Icons.trending_up_rounded,
                          iconBg: const Color(0xfff4f3ff),
                          iconFg: const Color(0xff6941c6),
                        ),
                      ),
                    ],
                  );
                },
              ),
              const SizedBox(height: 14),
              LayoutBuilder(
                builder: (context, constraints) {
                  final twoCol = constraints.maxWidth >= 980 && records.isNotEmpty;
                  final summaryCard = V21Card(
                    title: '各优惠券核销贡献汇总',
                    subtitle:
                        '统计范围：${_attrRange.startIso} ~ ${_attrRange.endIso}',
                    child: _loadingAttr
                        ? const Padding(
                            padding: EdgeInsets.all(24),
                            child: Center(child: CircularProgressIndicator()),
                          )
                        : byCoupon.isEmpty
                            ? const V21EmptyBox(
                                title: '所选时间范围暂无优惠券核销记录',
                                subtitle:
                                    '顾客下单核销优惠券后将实时计算售卖收入、优惠额与净贡献 ROI',
                              )
                            : SingleChildScrollView(
                                scrollDirection: Axis.horizontal,
                                child: DataTable(
                                  columns: const [
                                    DataColumn(label: Text('优惠券名称')),
                                    DataColumn(label: Text('核销单数')),
                                    DataColumn(label: Text('带动售卖')),
                                    DataColumn(label: Text('优惠额')),
                                    DataColumn(label: Text('净贡献')),
                                  ],
                                  rows: [
                                    for (final c in byCoupon)
                                      DataRow(
                                        cells: [
                                          DataCell(Text(v21Str(c['couponName']))),
                                          DataCell(
                                            Text('${c['redeemedOrders']} 单'),
                                          ),
                                          DataCell(
                                            Text(v21FenYuan(c['gmvFen'])),
                                          ),
                                          DataCell(
                                            Text(v21FenYuan(c['discountFen'])),
                                          ),
                                          DataCell(
                                            Text(
                                              v21FenYuan(
                                                c['netContributionFen'],
                                              ),
                                              style: TextStyle(
                                                fontWeight: FontWeight.w700,
                                                color: context.v21Success,
                                              ),
                                            ),
                                          ),
                                        ],
                                      ),
                                  ],
                                ),
                              ),
                  );
                  if (records.isEmpty) return summaryCard;
                  final recordsCard = V21Card(
                    title: '逐笔核销流水明细（最近 ${records.length} 笔）',
                    child: SingleChildScrollView(
                      scrollDirection: Axis.horizontal,
                      child: DataTable(
                        columns: const [
                          DataColumn(label: Text('核销时间')),
                          DataColumn(label: Text('优惠券')),
                          DataColumn(label: Text('关联订单号')),
                          DataColumn(label: Text('优惠额')),
                          DataColumn(label: Text('实收贡献')),
                        ],
                        rows: [
                          for (final r in records)
                            DataRow(
                              cells: [
                                DataCell(Text(v21Str(r['useTime'], '-'))),
                                DataCell(Text(v21Str(r['couponName'], '-'))),
                                DataCell(Text(v21Str(r['orderNo'], '-'))),
                                DataCell(
                                  Text(
                                    '-${v21FenYuan(r['discountFen'])}',
                                    style: const TextStyle(
                                      color: Color(0xffd92d20),
                                      fontWeight: FontWeight.w600,
                                    ),
                                  ),
                                ),
                                DataCell(
                                  Text(v21FenYuan(r['netContributionFen'])),
                                ),
                              ],
                            ),
                        ],
                      ),
                    ),
                  );
                  if (!twoCol) {
                    return Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        summaryCard,
                        const SizedBox(height: 14),
                        recordsCard,
                      ],
                    );
                  }
                  return Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Expanded(flex: 11, child: summaryCard),
                      const SizedBox(width: 14),
                      Expanded(flex: 12, child: recordsCard),
                    ],
                  );
                },
              ),
            ],
          ),
    );
  }
}

class _CouponKpiCard extends StatelessWidget {
  const _CouponKpiCard({
    required this.label,
    required this.value,
    required this.sub,
    required this.icon,
    required this.iconBg,
    required this.iconFg,
    this.valueSuffix,
  });

  final String label;
  final String value;
  final String? valueSuffix;
  final String sub;
  final IconData icon;
  final Color iconBg;
  final Color iconFg;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: context.v21Border),
      ),
      child: Row(
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  label,
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                    color: context.v21Ink3,
                  ),
                ),
                const SizedBox(height: 4),
                Row(
                  crossAxisAlignment: CrossAxisAlignment.baseline,
                  textBaseline: TextBaseline.alphabetic,
                  children: [
                    Flexible(
                      child: Text(
                        value,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(
                          fontSize: 22,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                    ),
                    if (valueSuffix != null) ...[
                      const SizedBox(width: 4),
                      Text(
                        valueSuffix!,
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w600,
                          color: context.v21Ink3,
                        ),
                      ),
                    ],
                  ],
                ),
                const SizedBox(height: 2),
                Text(
                  sub,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(fontSize: 11, color: context.v21Ink3),
                ),
              ],
            ),
          ),
          const SizedBox(width: 10),
          Container(
            width: 38,
            height: 38,
            decoration: BoxDecoration(
              color: iconBg,
              borderRadius: BorderRadius.circular(10),
            ),
            child: Icon(icon, size: 20, color: iconFg),
          ),
        ],
      ),
    );
  }
}

class _FilterPill extends StatelessWidget {
  const _FilterPill({
    required this.label,
    required this.active,
    required this.onTap,
  });

  final String label;
  final bool active;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return InkWell(
      borderRadius: BorderRadius.circular(6),
      onTap: onTap,
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
        decoration: BoxDecoration(
          color: active ? context.v21Surface : Colors.transparent,
          borderRadius: BorderRadius.circular(6),
          boxShadow: active
              ? [
                  BoxShadow(
                    color: Colors.black.withValues(alpha: 0.06),
                    blurRadius: 3,
                    offset: const Offset(0, 1),
                  ),
                ]
              : null,
        ),
        child: Text(
          label,
          style: TextStyle(
            fontSize: 12,
            fontWeight: active ? FontWeight.w700 : FontWeight.w500,
            color: active ? null : context.v21Ink3,
          ),
        ),
      ),
    );
  }
}
