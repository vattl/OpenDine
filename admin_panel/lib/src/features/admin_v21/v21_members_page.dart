import 'dart:io';
import 'dart:math';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import '../cashier_settings/data/real_marketing_repository.dart';
import '../cashier_settings/domain/marketing_models.dart';
import '../users/data/real_user_repository.dart';
import '../users/domain/user_query.dart';
import '../users/presentation/user_list_page.dart';
import 'admin_v21_theme.dart';

/// 7. 会员与营销（WI-150 重构：会员档案与检索 / 顾客综合列表 / 首页图与轮播管理 / 首单活动与门店公告）
class V21MembersPage extends StatefulWidget {
  const V21MembersPage({
    super.key,
    required this.appState,
    required this.client,
  });

  final AppState appState;
  final AdminApiClient client;

  @override
  State<V21MembersPage> createState() => _V21MembersPageState();
}

class _V21MembersPageState extends State<V21MembersPage> {
  int _tab = 0;

  // Tab 0: 会员档案与检索（真实服务端轻量分页，绝不一次查全量）
  final TextEditingController _searchCtrl = TextEditingController();
  String _searchMode = 'all'; // all | phone_tail | member_id | name
  String _memberFilter = 'all'; // all | has_balance | high_points
  int _pageNum = 1;
  int _pageSize = 12;
  int _memberTotal = 0;
  bool _loadingMembers = true;
  String? _memberError;
  List<Map<String, dynamic>> _members = const [];
  Map<String, dynamic> _stats = const {};

  // Tab 2: 小程序首页图与轮播管理
  bool _loadingVisuals = false;
  bool _visualsLoaded = false;
  String? _visualsError;
  String _visualFilter = 'all'; // all | home_top | home_bottom | page_banner | page_hor | page_activity | classic_banner
  List<MarketingPopup> _popups = const [];
  List<MarketingBanner> _banners = const [];

  // Tab 3: 首单活动、门店公告与小程序充值档位
  bool _loadingMarketing = false;
  bool _marketingLoaded = false;
  String? _marketingError;
  List<Map<String, dynamic>> _campaigns = const [];
  List<Map<String, dynamic>> _announcements = const [];
  final TextEditingController _rechargeMinCtrl = TextEditingController(text: '50');
  final TextEditingController _rechargeMaxCtrl = TextEditingController(text: '10000');
  bool _rechargeCustomEnabled = true;
  bool _savingRechargeTiers = false;
  List<Map<String, double>> _rechargeTiers = [
    {'amount': 100, 'gift': 0},
    {'amount': 200, 'gift': 10},
    {'amount': 500, 'gift': 50},
    {'amount': 1000, 'gift': 120},
    {'amount': 5000, 'gift': 750},
    {'amount': 10000, 'gift': 2000},
  ];

  static const Map<String, String> _popupTypeLabels = {
    'home_top': '首页顶部轮播',
    'home_bottom': '首页底部海报',
    'page_banner': '点餐页顶部轮播',
    'page_hor': '点餐页横向Banner',
    'page_activity': '首屏活动弹窗',
  };

  static const Map<String, String> _targetUserLabels = {
    'all': '全部顾客',
    'new': '新客定向',
    'member': '会员专享',
  };

  RealMarketingRepository get _marketingRepo =>
      RealMarketingRepository(widget.client);

  bool get _canAdjustBalance =>
      widget.appState.isSuperAdmin ||
      widget.appState.hasPermission('user:points');

  bool get _canManageBanners =>
      widget.appState.isSuperAdmin ||
      widget.appState.hasPermission('banner:manage');

  @override
  void initState() {
    super.initState();
    _loadMembers(resetPage: true);
    _loadMemberStats();
  }

  @override
  void dispose() {
    _searchCtrl.dispose();
    _rechargeMinCtrl.dispose();
    _rechargeMaxCtrl.dispose();
    super.dispose();
  }

  @override
  void didUpdateWidget(covariant V21MembersPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId) {
      _loadMembers(resetPage: true);
      _loadMemberStats();
      if (_visualsLoaded || _tab == 2) _loadVisuals();
      if (_marketingLoaded || _tab == 3) _loadMarketing();
    }
  }

  String _resolveImageUrl(String? raw) {
    final s = (raw ?? '').trim();
    if (s.isEmpty) return '';
    if (s.startsWith('http://') || s.startsWith('https://')) return s;
    final base = widget.appState.baseUrl.replaceAll(RegExp(r'/+$'), '');
    final path = s.startsWith('/') ? s : '/$s';
    return '$base$path';
  }

  Future<void> _loadMemberStats() async {
    try {
      final sRaw = await widget.client.get(
        const AdminEndpoint(
          method: 'GET',
          path: '/admin/member/stats',
          permissionCode: 'user:view',
        ),
      );
      final sm = v21Map(sRaw);
      final statsMap = sm['data'] is Map ? v21Map(sm['data']) : sm;
      if (!mounted) return;
      setState(() => _stats = statsMap);
    } catch (_) {}
  }

  Future<void> _loadMembers({bool resetPage = false}) async {
    final targetPage = resetPage ? 1 : _pageNum;
    setState(() {
      if (resetPage) _pageNum = 1;
      _loadingMembers = true;
      _memberError = null;
    });
    final kw = _searchCtrl.text.trim();
    try {
      final query = <String, Object?>{
        'pageNum': targetPage,
        'pageSize': _pageSize,
        'includeStats': false,
        if (kw.isNotEmpty && _searchMode == 'phone_tail')
          'phone': kw
        else if (kw.isNotEmpty)
          'query': kw,
        if (_memberFilter == 'has_balance') 'hasBalance': true,
        if (_memberFilter == 'high_points') 'minPoints': 500,
      };
      final raw = await widget.client.get(
        adminMemberListV21Endpoint,
        query: query,
      );
      final root = v21Map(raw);
      final rows = v21List(raw);
      final total = v21Int(root['total'], rows.length);

      if (!mounted) return;
      setState(() {
        _members = rows;
        _memberTotal = total;
        _loadingMembers = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _memberError = e.toString();
        _loadingMembers = false;
      });
    }
  }

  Future<void> _loadVisuals() async {
    setState(() {
      _loadingVisuals = true;
      _visualsError = null;
    });
    try {
      final results = await Future.wait<Object?>([
        _marketingRepo.listPopups(),
        _marketingRepo.listBanners().catchError((_) => const <MarketingBanner>[]),
      ]);
      if (!mounted) return;
      setState(() {
        _popups = results[0] as List<MarketingPopup>;
        _banners = results[1] as List<MarketingBanner>;
        _visualsLoaded = true;
        _loadingVisuals = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _visualsError = e.toString();
        _loadingVisuals = false;
      });
    }
  }

  Future<void> _loadMarketing() async {
    setState(() {
      _loadingMarketing = true;
      _marketingError = null;
    });
    try {
      final cRaw = await widget.client.get(adminMarketingFirstOrderListEndpoint);
      final aRaw = await widget.client.get(announcementListEndpoint);
      Map<String, dynamic>? rRaw;
      try {
        final raw = await widget.client.get(rechargeTiersEndpoint);
        rRaw = v21Map(raw);
      } catch (_) {
        rRaw = null;
      }
      if (!mounted) return;
      setState(() {
        _campaigns = v21List(cRaw);
        _announcements = v21List(aRaw);
        if (rRaw != null && rRaw.isNotEmpty) {
          final minVal = v21Double(rRaw['minYuan'], 50);
          final maxVal = v21Double(rRaw['maxYuan'], 10000);
          _rechargeMinCtrl.text = minVal == minVal.roundToDouble()
              ? minVal.toInt().toString()
              : minVal.toStringAsFixed(2);
          _rechargeMaxCtrl.text = maxVal == maxVal.roundToDouble()
              ? maxVal.toInt().toString()
              : maxVal.toStringAsFixed(2);
          _rechargeCustomEnabled = rRaw['customEnabled'] != false;
          final rawTiers = rRaw['tiers'];
          if (rawTiers is List && rawTiers.isNotEmpty) {
            _rechargeTiers = rawTiers
                .whereType<Map>()
                .map((row) => <String, double>{
                      'amount': v21Double(row['amount']),
                      'gift': v21Double(row['gift']),
                    })
                .where((row) => (row['amount'] ?? 0) > 0)
                .toList();
          }
        }
        _marketingLoaded = true;
        _loadingMarketing = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _marketingError = e.toString();
        _loadingMarketing = false;
      });
    }
  }

  static String _buildIdempotencyKey(bool isRecharge) {
    final prefix = isRecharge ? 'adm-rch' : 'adm-ded';
    final micros = DateTime.now().microsecondsSinceEpoch;
    final rand = Random().nextInt(999999).toString().padLeft(6, '0');
    return '$prefix-$micros-$rand';
  }

  Future<void> _openBalanceDialog(
    Map<String, dynamic> member, {
    required bool isRecharge,
  }) async {
    if (!_canAdjustBalance) return;
    final submittedAmount = await showDialog<double>(
      context: context,
      barrierDismissible: false,
      builder: (ctx) => _V21BalanceDialog(
        client: widget.client,
        member: member,
        isRecharge: isRecharge,
        idempotencyKey: _buildIdempotencyKey(isRecharge),
      ),
    );
    if (submittedAmount == null || !mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          '${isRecharge ? '充值' : '扣减'}成功：¥${submittedAmount.toStringAsFixed(2)}',
        ),
      ),
    );
    await Future.wait([
      _loadMembers(),
      _loadMemberStats(),
    ]);
  }

  Future<void> _openCreateOrEditVisualDialog({
    MarketingPopup? editPopup,
    MarketingBanner? editBanner,
  }) async {
    if (!_canManageBanners) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('当前账号缺少 banner:manage 权限')),
      );
      return;
    }
    final saved = await showDialog<bool>(
      context: context,
      barrierDismissible: false,
      builder: (ctx) => _V21VisualAssetDialog(
        repo: _marketingRepo,
        baseUrl: widget.appState.baseUrl,
        editPopup: editPopup,
        editBanner: editBanner,
        defaultType: _visualFilter == 'all'
            ? 'home_top'
            : _visualFilter,
      ),
    );
    if (saved == true && mounted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            (editPopup != null || editBanner != null) ? '素材已更新' : '素材已保存并发布',
          ),
        ),
      );
      await _loadVisuals();
    }
  }

  Future<void> _togglePopupEnabled(MarketingPopup p) async {
    if (p.id == null || !_canManageBanners) return;
    final next = p.isEnabled == 1 ? 0 : 1;
    try {
      await _marketingRepo.updatePopup(
        MarketingPopup(
          id: p.id,
          name: p.name,
          popupImage: p.popupImage,
          imageUrl: p.imageUrl,
          targetUser: p.targetUser,
          startTime: p.startTime,
          endTime: p.endTime,
          isEnabled: next,
          maxShowCount: p.maxShowCount,
          sorting: p.sorting,
          type: p.type,
          applyShopIds: p.applyShopIds,
        ),
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(next == 1 ? '已上架展示' : '已下架隐藏')),
      );
      await _loadVisuals();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('状态切换失败：$e')),
      );
    }
  }

  Future<void> _deletePopup(MarketingPopup p) async {
    if (p.id == null || !_canManageBanners) return;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('确认删除素材'),
        content: Text('确定删除「${p.name ?? '素材 #${p.id}'}」吗？删除后小程序将不再展示。'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(backgroundColor: const Color(0xffd92d20)),
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('确认删除'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;
    try {
      await _marketingRepo.deletePopup(id: p.id!);
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('素材已删除')),
      );
      await _loadVisuals();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('删除失败：$e')),
      );
    }
  }

  Future<void> _toggleBannerEnabled(MarketingBanner b) async {
    if (b.id <= 0 || !_canManageBanners) return;
    final next = b.status == 1 ? 0 : 1;
    try {
      await _marketingRepo.updateBanner(
        MarketingBanner(
          id: b.id,
          image: b.image,
          url: b.url,
          status: next,
          type: b.type,
        ),
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(next == 1 ? '轮播图已启用' : '轮播图已停用')),
      );
      await _loadVisuals();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('操作失败：$e')),
      );
    }
  }

  Future<void> _deleteBanner(MarketingBanner b) async {
    if (b.id <= 0 || !_canManageBanners) return;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('确认删除轮播图'),
        content: Text('确定删除经典轮播图 #${b.id} 吗？'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(backgroundColor: const Color(0xffd92d20)),
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('确认删除'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;
    try {
      await _marketingRepo.deleteBanner(id: b.id);
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('轮播图已删除')),
      );
      await _loadVisuals();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('删除失败：$e')),
      );
    }
  }

  Future<void> _openCreateAnnouncementDialog() async {
    final titleCtrl = TextEditingController();
    final contentCtrl = TextEditingController();
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('发布门店公告'),
        content: SizedBox(
          width: 420,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(
                controller: titleCtrl,
                decoration: const InputDecoration(labelText: '公告标题 *'),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: contentCtrl,
                maxLines: 3,
                decoration: const InputDecoration(labelText: '公告正文 *'),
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
            child: const Text('发布公告'),
          ),
        ],
      ),
    );
    if (ok != true || titleCtrl.text.trim().isEmpty) return;
    try {
      await widget.client.post(
        announcementAddEndpoint,
        body: {
          'title': titleCtrl.text.trim(),
          'content': contentCtrl.text.trim(),
          'enabled': true,
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('公告发布成功')),
      );
      await _loadMarketing();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('发布失败：$e')),
      );
    }
  }

  Future<void> _openEditAnnouncementDialog(Map<String, dynamic> a) async {
    final id = v21Int(a['id']);
    if (id <= 0) return;
    final titleCtrl = TextEditingController(text: v21Str(a['title'], ''));
    final contentCtrl = TextEditingController(text: v21Str(a['content'], ''));
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('编辑门店公告'),
        content: SizedBox(
          width: 420,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(
                controller: titleCtrl,
                decoration: const InputDecoration(labelText: '公告标题 *'),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: contentCtrl,
                maxLines: 3,
                decoration: const InputDecoration(labelText: '公告正文 *'),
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
            child: const Text('保存修改'),
          ),
        ],
      ),
    );
    if (ok != true || titleCtrl.text.trim().isEmpty) return;
    try {
      await widget.client.post(
        announcementUpdateEndpoint,
        body: {
          'id': id,
          'title': titleCtrl.text.trim(),
          'content': contentCtrl.text.trim(),
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('公告已更新')),
      );
      await _loadMarketing();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('更新公告失败：$e')),
      );
    }
  }

  Future<void> _deleteAnnouncement(Map<String, dynamic> a) async {
    final id = v21Int(a['id']);
    if (id <= 0) return;
    final title = v21Str(a['title'], '公告 #$id');
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('确认删除公告'),
        content: Text('确定删除门店公告「$title」吗？'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(backgroundColor: const Color(0xffd92d20)),
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('确认删除'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;
    try {
      await widget.client.get(announcementDeleteEndpoint, query: {'id': id});
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已删除公告：$title')),
      );
      await _loadMarketing();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('删除公告失败：$e')),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    return Column(
      children: [
        V21L2TabBar(
          tabs: const [
            '会员档案与检索',
            '顾客综合列表',
            '首页图与轮播管理',
            '首单活动与门店公告',
          ],
          selectedIndex: _tab,
          onSelect: (idx) {
            setState(() => _tab = idx);
            if (idx == 2 && !_visualsLoaded) _loadVisuals();
            if (idx == 3 && !_marketingLoaded) _loadMarketing();
          },
        ),
        Expanded(
          child: switch (_tab) {
            0 => _buildMembersTab(context),
            1 => Padding(
                padding: const EdgeInsets.all(14),
                child: UserListPage(
                  key: ValueKey('v21-users-${widget.appState.currentShopId}'),
                  appState: widget.appState,
                  repository: RealUserRepository(widget.client),
                  initialQuery: const UserQuery(pageNum: 1, pageSize: 20),
                ),
              ),
            2 => _buildVisualsTab(context),
            _ => _buildMarketingTab(context),
          },
        ),
      ],
    );
  }

  // ===========================================================================
  // TAB 0: 会员档案与检索
  // ===========================================================================
  Widget _buildMembersTab(BuildContext context) {
    final totalMembers = v21Int(
      _stats['memberCount'] ?? _stats['totalMembers'] ?? _stats['totalCount'],
      _memberTotal,
    );
    final todayNew = v21Int(_stats['todayNewCount'], 0);
    final totalBalance = v21Double(
      _stats['totalBalance'] ?? _stats['balanceSum'],
    );
    final totalPoints = v21Double(_stats['totalPoints']).round();
    final totalPages =
        _memberTotal <= 0 ? 1 : ((_memberTotal + _pageSize - 1) ~/ _pageSize);
    final visibleMembers = _members;

    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (_memberError != null) ...[
                V21ErrorBanner(message: _memberError!, onRetry: _loadMembers),
                const SizedBox(height: 12),
              ],
              _buildKpiStrip(context, [
                _KpiCardData(
                  icon: Icons.groups_rounded,
                  iconBg: const Color(0xffeef5ff),
                  iconFg: const Color(0xff1677ff),
                  label: '累计会员总数',
                  value: '$totalMembers 人',
                  sub: '已绑定手机号有效会员',
                ),
                _KpiCardData(
                  icon: Icons.person_add_alt_1_rounded,
                  iconBg: const Color(0xffeef2ff),
                  iconFg: const Color(0xff4f46e5),
                  label: '今日新增会员',
                  value: '$todayNew 人',
                  sub: '按门店 ${widget.appState.currentSettleTime} 切日统计',
                ),
                _KpiCardData(
                  icon: Icons.account_balance_wallet_rounded,
                  iconBg: const Color(0xffecfdf5),
                  iconFg: const Color(0xff10b981),
                  label: '门店储值余额池',
                  value: v21Yuan(totalBalance),
                  valueColor: context.v21Success,
                  sub: '含本金与赠送金总额',
                ),
                _KpiCardData(
                  icon: Icons.stars_rounded,
                  iconBg: const Color(0xfffffbeb),
                  iconFg: const Color(0xffd97706),
                  label: '累计会员积分池',
                  value: '$totalPoints 分',
                  valueColor: context.v21Warn,
                  sub: '可用于积分兑换与营销',
                ),
              ]),
              const SizedBox(height: 14),
              // 统一检索与快捷筛选工具栏
              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: context.v21Surface,
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: context.v21Border),
                ),
                child: Wrap(
                  spacing: 10,
                  runSpacing: 10,
                  alignment: WrapAlignment.spaceBetween,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        _buildModeSelector(context),
                        SizedBox(
                          width: 260,
                          height: 36,
                          child: TextField(
                            controller: _searchCtrl,
                            onSubmitted: (_) => _loadMembers(resetPage: true),
                            style: const TextStyle(fontSize: 13),
                            decoration: const InputDecoration(
                              hintText: '输入手机尾号、会员号或姓名...',
                              prefixIcon: Icon(Icons.search, size: 17),
                              contentPadding:
                                  EdgeInsets.symmetric(horizontal: 10),
                              isDense: true,
                            ),
                          ),
                        ),
                        FilledButton.icon(
                          onPressed: _loadingMembers
                              ? null
                              : () => _loadMembers(resetPage: true),
                          icon: const Icon(Icons.search, size: 15),
                          label: const Text('搜索'),
                        ),
                        OutlinedButton.icon(
                          onPressed: _loadingMembers
                              ? null
                              : () {
                                  _loadMembers();
                                  _loadMemberStats();
                                },
                          icon: const Icon(Icons.refresh, size: 15),
                          label: const Text('刷新'),
                        ),
                        if (_searchCtrl.text.isNotEmpty)
                          TextButton(
                            onPressed: () {
                              _searchCtrl.clear();
                              _loadMembers(resetPage: true);
                            },
                            child: const Text('重置'),
                          ),
                      ],
                    ),
                    Wrap(
                      spacing: 6,
                      runSpacing: 6,
                      children: [
                        _buildFilterPill(
                          context,
                          label: '全部会员',
                          active: _memberFilter == 'all',
                          onTap: () {
                            if (_memberFilter == 'all') return;
                            setState(() => _memberFilter = 'all');
                            _loadMembers(resetPage: true);
                          },
                        ),
                        _buildFilterPill(
                          context,
                          label: '有储值余额',
                          active: _memberFilter == 'has_balance',
                          onTap: () {
                            if (_memberFilter == 'has_balance') return;
                            setState(() => _memberFilter = 'has_balance');
                            _loadMembers(resetPage: true);
                          },
                        ),
                        _buildFilterPill(
                          context,
                          label: '高积分 ≥500',
                          active: _memberFilter == 'high_points',
                          onTap: () {
                            if (_memberFilter == 'high_points') return;
                            setState(() => _memberFilter = 'high_points');
                            _loadMembers(resetPage: true);
                          },
                        ),
                      ],
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 14),
              if (_loadingMembers)
                const Padding(
                  padding: EdgeInsets.all(36),
                  child: Center(child: CircularProgressIndicator()),
                )
              else if (visibleMembers.isEmpty)
                const V21EmptyBox(
                  title: '未找到匹配的会员档案',
                  subtitle: '请核对手机尾号、会员号、姓名关键字或切换筛选条件后重试',
                )
              else
                LayoutBuilder(
                  builder: (ctx, c) {
                    final cols = c.maxWidth >= 900 ? 2 : 1;
                    const gap = 12.0;
                    final cardW = (c.maxWidth - gap * (cols - 1)) / cols;
                    return Wrap(
                      spacing: gap,
                      runSpacing: gap,
                      children: [
                        for (var i = 0; i < visibleMembers.length; i++)
                          SizedBox(
                            width: cardW,
                            child: _buildMemberCard(
                              context,
                              visibleMembers[i],
                              i,
                            ),
                          ),
                      ],
                    );
                  },
                ),
              if (!_loadingMembers && _memberTotal > 0) ...[
                const SizedBox(height: 14),
                Container(
                  padding:
                      const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                  decoration: BoxDecoration(
                    color: context.v21Surface,
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(color: context.v21Border),
                  ),
                  child: Wrap(
                    spacing: 12,
                    runSpacing: 8,
                    alignment: WrapAlignment.spaceBetween,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      Text(
                        '共 $_memberTotal 位会员 · 当前第 $_pageNum / $totalPages 页（按需轻量分页，不加载全量）',
                        style: TextStyle(fontSize: 12.5, color: context.v21Ink2),
                      ),
                      Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Text(
                            '每页：',
                            style: TextStyle(
                                fontSize: 12, color: context.v21Ink3),
                          ),
                          DropdownButton<int>(
                            value: _pageSize,
                            isDense: true,
                            underline: const SizedBox.shrink(),
                            items: const [
                              DropdownMenuItem(value: 12, child: Text('12 条')),
                              DropdownMenuItem(value: 20, child: Text('20 条')),
                              DropdownMenuItem(value: 30, child: Text('30 条')),
                            ],
                            onChanged: (v) {
                              if (v == null || v == _pageSize) return;
                              setState(() => _pageSize = v);
                              _loadMembers(resetPage: true);
                            },
                          ),
                          const SizedBox(width: 10),
                          OutlinedButton(
                            onPressed: _pageNum > 1
                                ? () {
                                    setState(() => _pageNum -= 1);
                                    _loadMembers();
                                  }
                                : null,
                            style: OutlinedButton.styleFrom(
                              padding:
                                  const EdgeInsets.symmetric(horizontal: 12),
                              minimumSize: const Size(0, 30),
                            ),
                            child: const Text('上一页',
                                style: TextStyle(fontSize: 12)),
                          ),
                          const SizedBox(width: 6),
                          OutlinedButton(
                            onPressed: _pageNum < totalPages
                                ? () {
                                    setState(() => _pageNum += 1);
                                    _loadMembers();
                                  }
                                : null,
                            style: OutlinedButton.styleFrom(
                              padding:
                                  const EdgeInsets.symmetric(horizontal: 12),
                              minimumSize: const Size(0, 30),
                            ),
                            child: const Text('下一页',
                                style: TextStyle(fontSize: 12)),
                          ),
                        ],
                      ),
                    ],
                  ),
                ),
              ],
            ],
          ),
    );
  }

  Widget _buildModeSelector(BuildContext context) {
    const modes = [
      ('all', '综合检索'),
      ('phone_tail', '手机尾号'),
      ('member_id', '会员号'),
      ('name', '姓名'),
    ];
    return Container(
      padding: const EdgeInsets.all(3),
      decoration: BoxDecoration(
        color: context.v21Subtle,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: context.v21Border),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          for (final (val, label) in modes)
            InkWell(
              onTap: () => setState(() => _searchMode = val),
              borderRadius: BorderRadius.circular(6),
              child: Container(
                padding:
                    const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                decoration: BoxDecoration(
                  color: _searchMode == val
                      ? (context.isDarkV21
                          ? const Color(0xff2563eb)
                          : const Color(0xff0f172a))
                      : Colors.transparent,
                  borderRadius: BorderRadius.circular(6),
                ),
                child: Text(
                  label,
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                    color: _searchMode == val ? Colors.white : context.v21Ink2,
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }

  Widget _buildMemberCard(
    BuildContext context,
    Map<String, dynamic> m,
    int index,
  ) {
    final name = v21Str(
      m['nickname'] ?? m['nickName'] ?? m['name'] ?? m['realName'],
      '微信会员',
    );
    final memberNo = v21Str(m['memberNo'] ?? m['member_no'] ?? m['id'], '-');
    final phone = v21Str(m['phone'] ?? m['mobile'], '');
    final balance = v21Double(m['balance'] ?? 0);
    final principal =
        v21Double(m['principal_balance'] ?? m['principalBalance'] ?? 0);
    final gift = v21Double(m['gift_balance'] ?? m['giftBalance'] ?? 0);
    final hasSplit = m['principal_balance'] != null ||
        m['principalBalance'] != null ||
        m['gift_balance'] != null ||
        m['giftBalance'] != null;
    final points = v21Double(m['points'] ?? 0).round();

    const gradients = [
      [Color(0xff2563eb), Color(0xff4f46e5)],
      [Color(0xff059669), Color(0xff0d9488)],
      [Color(0xffd97706), Color(0xffea580c)],
      [Color(0xff7c3aed), Color(0xffdb2777)],
    ];
    final g = gradients[index % gradients.length];
    final initial = name.isNotEmpty ? name.substring(0, 1).toUpperCase() : 'M';

    return Container(
      padding: const EdgeInsets.all(15),
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(13),
        border: Border.all(color: context.v21Border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Container(
                width: 42,
                height: 42,
                alignment: Alignment.center,
                decoration: BoxDecoration(
                  gradient: LinearGradient(
                    begin: Alignment.topLeft,
                    end: Alignment.bottomRight,
                    colors: g,
                  ),
                  borderRadius: BorderRadius.circular(12),
                ),
                child: Text(
                  initial,
                  style: const TextStyle(
                    color: Colors.white,
                    fontWeight: FontWeight.w800,
                    fontSize: 16,
                  ),
                ),
              ),
              const SizedBox(width: 11),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Wrap(
                      spacing: 6,
                      runSpacing: 4,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        Text(
                          name,
                          style: TextStyle(
                            fontSize: 14.5,
                            fontWeight: FontWeight.w700,
                            color: context.v21Ink,
                          ),
                        ),
                        V21Badge('#$memberNo', tone: V21Tone.neutral),
                        V21Badge(
                          phone.isNotEmpty ? '已绑手机' : '未绑手机',
                          tone: phone.isNotEmpty ? V21Tone.ok : V21Tone.warn,
                        ),
                      ],
                    ),
                    const SizedBox(height: 3),
                    Text(
                      phone.isNotEmpty ? phone : '暂未绑定手机号',
                      style: TextStyle(
                        fontSize: 12.5,
                        color: context.v21Ink3,
                        fontFeatures: const [FontFeature.tabularFigures()],
                      ),
                    ),
                  ],
                ),
              ),
              V21Badge(
                balance > 0 ? '储值活跃' : '普通会员',
                tone: balance > 0 ? V21Tone.info : V21Tone.neutral,
              ),
            ],
          ),
          const SizedBox(height: 12),
          Row(
            children: [
              Expanded(
                flex: 3,
                child: Container(
                  padding:
                      const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
                  decoration: BoxDecoration(
                    color: context.v21Subtle,
                    borderRadius: BorderRadius.circular(9),
                    border: Border.all(color: context.v21Border),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        '储值总余额',
                        style: TextStyle(fontSize: 11, color: context.v21Ink3),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        v21Yuan(balance),
                        style: TextStyle(
                          fontSize: 17,
                          fontWeight: FontWeight.w800,
                          color: balance > 0
                              ? context.v21Success
                              : context.v21Ink,
                          fontFeatures: const [FontFeature.tabularFigures()],
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        hasSplit
                            ? '本金 ${v21Yuan(principal)} · 赠金 ${v21Yuan(gift)}'
                            : '门店储值钱包余额',
                        style: TextStyle(fontSize: 11, color: context.v21Ink3),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                    ],
                  ),
                ),
              ),
              const SizedBox(width: 10),
              Expanded(
                flex: 2,
                child: Container(
                  padding:
                      const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
                  decoration: BoxDecoration(
                    color: context.v21Subtle,
                    borderRadius: BorderRadius.circular(9),
                    border: Border.all(color: context.v21Border),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        '可用积分',
                        style: TextStyle(fontSize: 11, color: context.v21Ink3),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        '$points 分',
                        style: TextStyle(
                          fontSize: 17,
                          fontWeight: FontWeight.w800,
                          color: context.v21Warn,
                          fontFeatures: const [FontFeature.tabularFigures()],
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        '消费累计积分',
                        style: TextStyle(fontSize: 11, color: context.v21Ink3),
                      ),
                    ],
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 10),
          Divider(height: 1, color: context.v21Border),
          const SizedBox(height: 10),
          Row(
            children: [
              Expanded(
                child: Text(
                  _canAdjustBalance ? '支持幂等后台充值与纠错扣款' : '当前角色无调账权限',
                  style: TextStyle(fontSize: 11.5, color: context.v21Ink3),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
              ),
              if (_canAdjustBalance) ...[
                OutlinedButton(
                  style: OutlinedButton.styleFrom(
                    foregroundColor: context.v21Success,
                    side: BorderSide(
                        color: context.v21Success.withValues(alpha: 0.45)),
                    padding: const EdgeInsets.symmetric(horizontal: 12),
                    minimumSize: const Size(0, 30),
                  ),
                  onPressed: () => _openBalanceDialog(m, isRecharge: true),
                  child: const Text('+ 后台充值', style: TextStyle(fontSize: 12)),
                ),
                const SizedBox(width: 8),
                OutlinedButton(
                  style: OutlinedButton.styleFrom(
                    foregroundColor: context.v21Warn,
                    side: BorderSide(
                        color: context.v21Warn.withValues(alpha: 0.45)),
                    padding: const EdgeInsets.symmetric(horizontal: 12),
                    minimumSize: const Size(0, 30),
                  ),
                  onPressed: () => _openBalanceDialog(m, isRecharge: false),
                  child: const Text('扣减余额', style: TextStyle(fontSize: 12)),
                ),
              ],
            ],
          ),
        ],
      ),
    );
  }

  // ===========================================================================
  // TAB 2: 首页图与轮播管理（t_activity_popup + t_banner）
  // ===========================================================================
  Widget _buildVisualsTab(BuildContext context) {
    final totalCount = _popups.length + _banners.length;
    final activePopupCount = _popups.where((p) => p.isEnabled == 1).length;
    final activeBannerCount = _banners.where((b) => b.status == 1).length;
    final carouselCount = _popups
        .where((p) =>
            p.type == 'home_top' ||
            p.type == 'home_bottom' ||
            p.type == 'page_banner' ||
            p.type == 'page_hor')
        .length;
    final popupAndClassicCount =
        _popups.where((p) => p.type == 'page_activity').length +
            _banners.length;

    final filteredPopups = _visualFilter == 'classic_banner'
        ? const <MarketingPopup>[]
        : (_visualFilter == 'all'
            ? _popups
            : _popups
                .where((p) => (p.type ?? '') == _visualFilter)
                .toList(growable: false));

    final filteredBanners =
        (_visualFilter == 'all' || _visualFilter == 'classic_banner')
            ? _banners
            : const <MarketingBanner>[];

    final hasItems = filteredPopups.isNotEmpty || filteredBanners.isNotEmpty;

    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (_visualsError != null) ...[
                V21ErrorBanner(message: _visualsError!, onRetry: _loadVisuals),
                const SizedBox(height: 12),
              ],
              _buildKpiStrip(context, [
                _KpiCardData(
                  icon: Icons.photo_library_rounded,
                  iconBg: const Color(0xffeef5ff),
                  iconFg: const Color(0xff1677ff),
                  label: '小程序视觉素材位',
                  value: '$totalCount 项',
                  sub: '首页轮播 · 底部海报 · 横向Banner · 弹窗',
                ),
                _KpiCardData(
                  icon: Icons.check_circle_rounded,
                  iconBg: const Color(0xffecfdf5),
                  iconFg: const Color(0xff10b981),
                  label: '上架展示中',
                  value: '${activePopupCount + activeBannerCount} 项',
                  valueColor: context.v21Success,
                  sub: '小程序顾客端实时生效',
                ),
                _KpiCardData(
                  icon: Icons.view_carousel_rounded,
                  iconBg: const Color(0xfffffbeb),
                  iconFg: const Color(0xffd97706),
                  label: '首页与点餐轮播',
                  value: '$carouselCount 张',
                  sub: '含 50:9 横向条幅与顶部主视觉',
                ),
                _KpiCardData(
                  icon: Icons.campaign_rounded,
                  iconBg: const Color(0xffeef2ff),
                  iconFg: const Color(0xff4f46e5),
                  label: '首屏弹窗与经典轮播',
                  value: '$popupAndClassicCount 项',
                  sub: '支持指定门店与人群定向',
                ),
              ]),
              const SizedBox(height: 14),
              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: context.v21Surface,
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: context.v21Border),
                ),
                child: Wrap(
                  spacing: 10,
                  runSpacing: 10,
                  alignment: WrapAlignment.spaceBetween,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Wrap(
                      spacing: 6,
                      runSpacing: 6,
                      children: [
                        _buildFilterPill(
                          context,
                          label: '全部位置 ($totalCount)',
                          active: _visualFilter == 'all',
                          onTap: () => setState(() => _visualFilter = 'all'),
                        ),
                        for (final entry in _popupTypeLabels.entries)
                          _buildFilterPill(
                            context,
                            label:
                                '${entry.value} (${_popups.where((p) => p.type == entry.key).length})',
                            active: _visualFilter == entry.key,
                            onTap: () =>
                                setState(() => _visualFilter = entry.key),
                          ),
                        _buildFilterPill(
                          context,
                          label: '经典轮播位 (${_banners.length})',
                          active: _visualFilter == 'classic_banner',
                          onTap: () =>
                              setState(() => _visualFilter = 'classic_banner'),
                        ),
                      ],
                    ),
                    Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        OutlinedButton.icon(
                          onPressed: _loadingVisuals ? null : _loadVisuals,
                          icon: const Icon(Icons.refresh, size: 15),
                          label: const Text('刷新'),
                        ),
                        const SizedBox(width: 8),
                        FilledButton.icon(
                          onPressed: _canManageBanners
                              ? () => _openCreateOrEditVisualDialog()
                              : null,
                          icon: const Icon(Icons.add_photo_alternate_outlined,
                              size: 16),
                          label: const Text('上传并新建素材'),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 14),
              if (_loadingVisuals)
                const Padding(
                  padding: EdgeInsets.all(36),
                  child: Center(child: CircularProgressIndicator()),
                )
              else if (!hasItems)
                const V21EmptyBox(
                  title: '当前展示位暂无图片素材',
                  subtitle: '点击右上角「上传并新建素材」上传首页图、轮播图或横向 Banner',
                )
              else
                LayoutBuilder(
                  builder: (ctx, c) {
                    final cols = c.maxWidth >= 1060
                        ? 3
                        : (c.maxWidth >= 680 ? 2 : 1);
                    const gap = 14.0;
                    final cardW = (c.maxWidth - gap * (cols - 1)) / cols;
                    return Wrap(
                      spacing: gap,
                      runSpacing: gap,
                      children: [
                        for (final p in filteredPopups)
                          SizedBox(
                            width: cardW,
                            child: _buildPopupVisualCard(context, p),
                          ),
                        for (final b in filteredBanners)
                          SizedBox(
                            width: cardW,
                            child: _buildClassicBannerCard(context, b),
                          ),
                      ],
                    );
                  },
                ),
            ],
          ),
    );
  }

  Widget _buildPopupVisualCard(BuildContext context, MarketingPopup p) {
    final typeKey = (p.type ?? '').trim();
    final typeLabel = _popupTypeLabels[typeKey] ?? (typeKey.isEmpty ? '活动素材' : typeKey);
    final isOn = p.isEnabled == 1;
    final imgUrl = _resolveImageUrl(p.popupImage ?? p.imageUrl);
    final targetLabel =
        _targetUserLabels[(p.targetUser ?? 'all').toLowerCase()] ?? '全部顾客';
    final hasShopLimit =
        (p.applyShopIds ?? '').trim().isNotEmpty && p.applyShopIds != '[]';
    final dateText = _formatDateSpan(p.startTime, p.endTime);

    return Container(
      clipBehavior: Clip.antiAlias,
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(13),
        border: Border.all(color: context.v21Border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _buildVisualThumb(
            context,
            imageUrl: imgUrl,
            positionLabel: '$typeLabel · ${typeKey.isEmpty ? 'popup' : typeKey}',
            isEnabled: isOn,
          ),
          Padding(
            padding: const EdgeInsets.all(13),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  (p.name ?? '').trim().isEmpty ? '未命名素材 #${p.id ?? '-'}' : p.name!,
                  style: TextStyle(
                    fontSize: 14,
                    fontWeight: FontWeight.w700,
                    color: context.v21Ink,
                  ),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
                const SizedBox(height: 8),
                Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  children: [
                    V21Badge('排序 #${p.sorting ?? 0}', tone: V21Tone.neutral),
                    V21Badge(targetLabel, tone: V21Tone.info),
                    V21Badge(
                      hasShopLimit ? '指定门店' : '全门店可见',
                      tone: V21Tone.ok,
                    ),
                    if (typeKey == 'page_activity' &&
                        (p.maxShowCount ?? 0) > 0)
                      V21Badge('日限 ${p.maxShowCount} 次', tone: V21Tone.warn),
                  ],
                ),
                const SizedBox(height: 10),
                Divider(height: 1, color: context.v21Border),
                const SizedBox(height: 8),
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        dateText,
                        style: TextStyle(fontSize: 11.5, color: context.v21Ink3),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                    ),
                    if (_canManageBanners) ...[
                      TextButton(
                        style: TextButton.styleFrom(
                          padding: const EdgeInsets.symmetric(horizontal: 8),
                          minimumSize: const Size(0, 28),
                        ),
                        onPressed: () =>
                            _openCreateOrEditVisualDialog(editPopup: p),
                        child: const Text('编辑', style: TextStyle(fontSize: 12)),
                      ),
                      TextButton(
                        style: TextButton.styleFrom(
                          foregroundColor:
                              isOn ? context.v21Warn : context.v21Success,
                          padding: const EdgeInsets.symmetric(horizontal: 8),
                          minimumSize: const Size(0, 28),
                        ),
                        onPressed: () => _togglePopupEnabled(p),
                        child: Text(
                          isOn ? '下架' : '启用',
                          style: const TextStyle(fontSize: 12),
                        ),
                      ),
                      TextButton(
                        style: TextButton.styleFrom(
                          foregroundColor: const Color(0xffd92d20),
                          padding: const EdgeInsets.symmetric(horizontal: 8),
                          minimumSize: const Size(0, 28),
                        ),
                        onPressed: () => _deletePopup(p),
                        child: const Text('删除', style: TextStyle(fontSize: 12)),
                      ),
                    ],
                  ],
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildClassicBannerCard(BuildContext context, MarketingBanner b) {
    final isOn = b.status == 1;
    final imgUrl = _resolveImageUrl(b.image);
    final posLabel = b.type == 'bottom' ? '底部轮播 (bottom)' : '首页轮播 (home)';

    return Container(
      clipBehavior: Clip.antiAlias,
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(13),
        border: Border.all(color: context.v21Border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _buildVisualThumb(
            context,
            imageUrl: imgUrl,
            positionLabel: '经典轮播位 · $posLabel',
            isEnabled: isOn,
          ),
          Padding(
            padding: const EdgeInsets.all(13),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '经典轮播图 #${b.id}',
                  style: TextStyle(
                    fontSize: 14,
                    fontWeight: FontWeight.w700,
                    color: context.v21Ink,
                  ),
                ),
                const SizedBox(height: 8),
                Wrap(
                  spacing: 6,
                  runSpacing: 6,
                  children: [
                    V21Badge('位置：$posLabel', tone: V21Tone.neutral),
                    V21Badge(
                      (b.url ?? '').trim().isNotEmpty ? '已配跳转' : '无跳转',
                      tone: V21Tone.info,
                    ),
                  ],
                ),
                const SizedBox(height: 10),
                Divider(height: 1, color: context.v21Border),
                const SizedBox(height: 8),
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        (b.url ?? '').trim().isNotEmpty
                            ? b.url!
                            : 't_banner 经典展示位',
                        style: TextStyle(fontSize: 11.5, color: context.v21Ink3),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                    ),
                    if (_canManageBanners) ...[
                      TextButton(
                        style: TextButton.styleFrom(
                          padding: const EdgeInsets.symmetric(horizontal: 8),
                          minimumSize: const Size(0, 28),
                        ),
                        onPressed: () =>
                            _openCreateOrEditVisualDialog(editBanner: b),
                        child: const Text('编辑', style: TextStyle(fontSize: 12)),
                      ),
                      TextButton(
                        style: TextButton.styleFrom(
                          foregroundColor:
                              isOn ? context.v21Warn : context.v21Success,
                          padding: const EdgeInsets.symmetric(horizontal: 8),
                          minimumSize: const Size(0, 28),
                        ),
                        onPressed: () => _toggleBannerEnabled(b),
                        child: Text(
                          isOn ? '停用' : '启用',
                          style: const TextStyle(fontSize: 12),
                        ),
                      ),
                      TextButton(
                        style: TextButton.styleFrom(
                          foregroundColor: const Color(0xffd92d20),
                          padding: const EdgeInsets.symmetric(horizontal: 8),
                          minimumSize: const Size(0, 28),
                        ),
                        onPressed: () => _deleteBanner(b),
                        child: const Text('删除', style: TextStyle(fontSize: 12)),
                      ),
                    ],
                  ],
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildVisualThumb(
    BuildContext context, {
    required String imageUrl,
    required String positionLabel,
    required bool isEnabled,
  }) {
    return SizedBox(
      height: 144,
      child: Stack(
        fit: StackFit.expand,
        children: [
          Container(
            decoration: const BoxDecoration(
              gradient: LinearGradient(
                begin: Alignment.topLeft,
                end: Alignment.bottomRight,
                colors: [Color(0xff1e293b), Color(0xff0f172a)],
              ),
            ),
            child: imageUrl.isNotEmpty
                ? Image.network(
                    imageUrl,
                    fit: BoxFit.cover,
                    errorBuilder: (_, __, ___) => _thumbPlaceholder(),
                  )
                : _thumbPlaceholder(),
          ),
          Positioned(
            top: 9,
            left: 9,
            child: Container(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
              decoration: BoxDecoration(
                color: const Color(0xcc0f172a),
                borderRadius: BorderRadius.circular(6),
              ),
              child: Text(
                positionLabel,
                style: const TextStyle(
                  color: Colors.white,
                  fontSize: 11,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ),
          ),
          Positioned(
            top: 9,
            right: 9,
            child: Container(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
              decoration: BoxDecoration(
                color: isEnabled
                    ? const Color(0xff10b981)
                    : const Color(0xff64748b),
                borderRadius: BorderRadius.circular(6),
              ),
              child: Text(
                isEnabled ? '展示中' : '已停用',
                style: const TextStyle(
                  color: Colors.white,
                  fontSize: 11,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _thumbPlaceholder() {
    return const Center(
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(Icons.image_outlined, color: Colors.white54, size: 28),
          SizedBox(height: 4),
          Text(
            '暂无预览图',
            style: TextStyle(color: Colors.white60, fontSize: 11.5),
          ),
        ],
      ),
    );
  }

  static String _formatDateSpan(String? start, String? end) {
    String short(String? s) {
      final t = (s ?? '').trim();
      if (t.length >= 10) return t.substring(5, 10);
      return t;
    }

    final a = short(start);
    final b = short(end);
    if (a.isEmpty && b.isEmpty) return '长期有效';
    return '$a ~ $b';
  }

  // ===========================================================================
  // TAB 3: 首单活动与门店公告
  // ===========================================================================
  Future<void> _openRechargeTierEditorDialog({int? editIndex}) async {
    final existing = editIndex != null ? _rechargeTiers[editIndex] : null;
    final amountCtrl = TextEditingController(
      text: existing == null
          ? ''
          : _fmtTierNum(existing['amount'] ?? 0),
    );
    final giftCtrl = TextEditingController(
      text: existing == null
          ? '0'
          : _fmtTierNum(existing['gift'] ?? 0),
    );
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(editIndex == null ? '新增充值档位' : '编辑充值档位'),
        content: SizedBox(
          width: 360,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(
                controller: amountCtrl,
                keyboardType: const TextInputType.numberWithOptions(decimal: true),
                decoration: const InputDecoration(
                  labelText: '充值本金（元）*',
                  hintText: '例如：300',
                ),
              ),
              const SizedBox(height: 12),
              TextField(
                controller: giftCtrl,
                keyboardType: const TextInputType.numberWithOptions(decimal: true),
                decoration: const InputDecoration(
                  labelText: '赠送金额（元，0 表示无赠送）',
                  hintText: '例如：20',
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
            child: const Text('确定'),
          ),
        ],
      ),
    );
    if (ok != true || !mounted) return;
    final amt = double.tryParse(amountCtrl.text.trim()) ?? 0;
    final gift = double.tryParse(giftCtrl.text.trim()) ?? 0;
    if (amt <= 0 || gift < 0 || gift > amt) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('请填写合法的充值本金（>0）和赠送金额（0～本金）')),
      );
      return;
    }
    setState(() {
      final list = List<Map<String, double>>.from(_rechargeTiers);
      if (editIndex != null) {
        list[editIndex] = {'amount': amt, 'gift': gift};
      } else {
        list.removeWhere((t) => ((t['amount'] ?? 0) - amt).abs() < 0.001);
        list.add({'amount': amt, 'gift': gift});
      }
      list.sort((a, b) => (a['amount'] ?? 0).compareTo(b['amount'] ?? 0));
      _rechargeTiers = list;
    });
  }

  Future<void> _saveRechargeTiers() async {
    final minVal = double.tryParse(_rechargeMinCtrl.text.trim());
    final maxVal = double.tryParse(_rechargeMaxCtrl.text.trim());
    if (minVal == null || maxVal == null || minVal <= 0 || maxVal < minVal) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('请填写合法的最低/最高充值金额')),
      );
      return;
    }
    if (_rechargeTiers.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('请至少保留 1 个充值档位')),
      );
      return;
    }
    setState(() => _savingRechargeTiers = true);
    try {
      await widget.client.put(
        rechargeTiersSaveEndpoint,
        body: {
          'minYuan': minVal,
          'maxYuan': maxVal,
          'customEnabled': _rechargeCustomEnabled,
          'tiers': _rechargeTiers
              .map((t) => {'amount': t['amount'], 'gift': t['gift']})
              .toList(),
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('小程序充值档位已保存并实时生效')),
      );
      await _loadMarketing();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('保存充值档位失败：$e')),
      );
    } finally {
      if (mounted) setState(() => _savingRechargeTiers = false);
    }
  }

  static String _fmtTierNum(double v) =>
      v == v.roundToDouble() ? v.toInt().toString() : v.toStringAsFixed(2);

  Widget _buildRechargeTiersCard(BuildContext context) {
    return V21Card(
      title: '小程序会员充值档位配置（${_rechargeTiers.length} 档）',
      subtitle: '实时控制小程序充值页预设金额、充送规则及自定义金额开关，保存后立即对下单与入账生效',
      trailing: Wrap(
        spacing: 8,
        children: [
          OutlinedButton.icon(
            onPressed: _savingRechargeTiers
                ? null
                : () => _openRechargeTierEditorDialog(),
            icon: const Icon(Icons.add, size: 16),
            label: const Text('新增档位'),
          ),
          FilledButton.icon(
            onPressed: _savingRechargeTiers ? null : _saveRechargeTiers,
            icon: const Icon(Icons.save_outlined, size: 16),
            label: Text(_savingRechargeTiers ? '保存中…' : '保存配置'),
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Wrap(
            spacing: 12,
            runSpacing: 10,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              SizedBox(
                width: 170,
                child: TextField(
                  controller: _rechargeMinCtrl,
                  keyboardType: const TextInputType.numberWithOptions(decimal: true),
                  decoration: const InputDecoration(
                    labelText: '单笔最低充值(元)',
                    isDense: true,
                    border: OutlineInputBorder(),
                  ),
                ),
              ),
              SizedBox(
                width: 170,
                child: TextField(
                  controller: _rechargeMaxCtrl,
                  keyboardType: const TextInputType.numberWithOptions(decimal: true),
                  decoration: const InputDecoration(
                    labelText: '单笔最高充值(元)',
                    isDense: true,
                    border: OutlineInputBorder(),
                  ),
                ),
              ),
              Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Switch(
                    value: _rechargeCustomEnabled,
                    onChanged: (v) => setState(() => _rechargeCustomEnabled = v),
                  ),
                  const Text('允许用户输入自定义金额'),
                ],
              ),
            ],
          ),
          const SizedBox(height: 14),
          Wrap(
            spacing: 10,
            runSpacing: 10,
            children: [
              for (var i = 0; i < _rechargeTiers.length; i++)
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                  decoration: BoxDecoration(
                    color: const Color(0xfff8fafc),
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(color: const Color(0xffe2e8f0)),
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            '¥${_fmtTierNum(_rechargeTiers[i]['amount'] ?? 0)}',
                            style: const TextStyle(
                              fontSize: 15,
                              fontWeight: FontWeight.w700,
                            ),
                          ),
                          Text(
                            (_rechargeTiers[i]['gift'] ?? 0) > 0
                                ? '送 ¥${_fmtTierNum(_rechargeTiers[i]['gift'] ?? 0)}'
                                : '无赠送',
                            style: TextStyle(
                              fontSize: 12,
                              color: (_rechargeTiers[i]['gift'] ?? 0) > 0
                                  ? const Color(0xffd97706)
                                  : const Color(0xff64748b),
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(width: 8),
                      IconButton(
                        tooltip: '编辑档位',
                        icon: const Icon(Icons.edit_outlined, size: 16),
                        visualDensity: VisualDensity.compact,
                        onPressed: () => _openRechargeTierEditorDialog(editIndex: i),
                      ),
                      IconButton(
                        tooltip: '删除档位',
                        icon: const Icon(Icons.delete_outline, size: 16),
                        visualDensity: VisualDensity.compact,
                        onPressed: _rechargeTiers.length <= 1
                            ? null
                            : () => setState(() {
                                  final list = List<Map<String, double>>.from(_rechargeTiers);
                                  list.removeAt(i);
                                  _rechargeTiers = list;
                                }),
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

  Widget _buildMarketingTab(BuildContext context) {
    final activeCampaigns = _campaigns.where((c) {
      final st = v21Str(c['status'], 'ACTIVE').toUpperCase();
      return st == 'ACTIVE' || st == 'ENABLED' || st == '1';
    }).length;
    final enabledNotices = _announcements.where((a) {
      final en = a['enabled'] ?? a['is_enabled'] ?? a['status'] ?? 1;
      return en == true || en == 1 || '$en' == '1';
    }).length;

    return SingleChildScrollView(
      padding: const EdgeInsets.all(16),
      child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (_marketingError != null) ...[
                V21ErrorBanner(
                  message: _marketingError!,
                  onRetry: _loadMarketing,
                ),
                const SizedBox(height: 12),
              ],
              _buildKpiStrip(context, [
                _KpiCardData(
                  icon: Icons.local_fire_department_rounded,
                  iconBg: const Color(0xfffffbeb),
                  iconFg: const Color(0xffd97706),
                  label: '首单立减活动',
                  value: '${_campaigns.length} 项',
                  sub: '新客转化营销引擎',
                ),
                _KpiCardData(
                  icon: Icons.check_circle_rounded,
                  iconBg: const Color(0xffecfdf5),
                  iconFg: const Color(0xff10b981),
                  label: '生效中活动',
                  value: '$activeCampaigns 项',
                  valueColor: context.v21Success,
                  sub: '小程序下单自动匹配',
                ),
                _KpiCardData(
                  icon: Icons.campaign_rounded,
                  iconBg: const Color(0xffeef5ff),
                  iconFg: const Color(0xff1677ff),
                  label: '门店公告总数',
                  value: '${_announcements.length} 条',
                  sub: '小程序首页与点餐页轮播',
                ),
                _KpiCardData(
                  icon: Icons.bolt_rounded,
                  iconBg: const Color(0xffeef2ff),
                  iconFg: const Color(0xff4f46e5),
                  label: '展示中公告',
                  value: '$enabledNotices 条',
                  sub: '实时同步顾客端展示',
                ),
              ]),
              const SizedBox(height: 14),
              _buildRechargeTiersCard(context),
              const SizedBox(height: 14),
              LayoutBuilder(
                builder: (ctx, c) {
                  final wide = c.maxWidth >= 960;
                  final campaignPanel = _buildCampaignsPanel(context);
                  final noticePanel = _buildAnnouncementsPanel(context);
                  if (wide) {
                    return Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Expanded(flex: 10, child: campaignPanel),
                        const SizedBox(width: 14),
                        Expanded(flex: 11, child: noticePanel),
                      ],
                    );
                  }
                  return Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      campaignPanel,
                      const SizedBox(height: 14),
                      noticePanel,
                    ],
                  );
                },
              ),
            ],
          ),
    );
  }

  Widget _buildCampaignsPanel(BuildContext context) {
    return V21Card(
      title: '首单立减活动（${_campaigns.length}）',
      subtitle: '面向新客首次下单自动触发的立减或满减营销活动',
      trailing: OutlinedButton.icon(
        onPressed: _loadingMarketing ? null : _loadMarketing,
        icon: const Icon(Icons.refresh, size: 15),
        label: const Text('刷新'),
      ),
      child: _loadingMarketing
          ? const Padding(
              padding: EdgeInsets.all(24),
              child: Center(child: CircularProgressIndicator()),
            )
          : _campaigns.isEmpty
              ? const V21EmptyBox(title: '暂无首单营销活动')
              : Column(
                  children: [
                    for (final c in _campaigns) ...[
                      _buildCampaignItem(context, c),
                      const SizedBox(height: 10),
                    ],
                  ],
                ),
    );
  }

  Widget _buildCampaignItem(BuildContext context, Map<String, dynamic> c) {
    final name = v21Str(c['name'] ?? c['title'], '活动 #${c['id']}');
    final status = v21Str(c['status'], 'ACTIVE').toUpperCase();
    final isOn = status == 'ACTIVE' || status == 'ENABLED' || status == '1';
    final discount = v21Double(
      c['discountAmount'] ?? c['discount_amount'] ?? c['amount'] ?? 0,
    );
    final minOrder = v21Double(
      c['minOrderAmount'] ?? c['min_order_amount'] ?? c['threshold'] ?? 0,
    );
    final badgeText = discount > 0 ? '¥${discount.toStringAsFixed(0)}' : '首单';

    return Container(
      padding: const EdgeInsets.all(13),
      decoration: BoxDecoration(
        color: isOn
            ? (context.isDarkV21
                ? context.v21Subtle
                : const Color(0xfffffaf5))
            : context.v21Subtle,
        borderRadius: BorderRadius.circular(11),
        border: Border.all(color: context.v21Border),
      ),
      child: Row(
        children: [
          Container(
            width: 56,
            height: 50,
            decoration: BoxDecoration(
              gradient: LinearGradient(
                begin: Alignment.topLeft,
                end: Alignment.bottomRight,
                colors: isOn
                    ? const [Color(0xfff97316), Color(0xffea580c)]
                    : const [Color(0xff64748b), Color(0xff475569)],
              ),
              borderRadius: BorderRadius.circular(10),
            ),
            child: Column(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Text(
                  badgeText,
                  style: const TextStyle(
                    color: Colors.white,
                    fontWeight: FontWeight.w800,
                    fontSize: 14,
                  ),
                ),
                const Text(
                  '首单立减',
                  style: TextStyle(color: Colors.white70, fontSize: 10),
                ),
              ],
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  name,
                  style: TextStyle(
                    fontSize: 14,
                    fontWeight: FontWeight.w700,
                    color: context.v21Ink,
                  ),
                ),
                const SizedBox(height: 3),
                Text(
                  '${minOrder > 0 ? '满 ¥${minOrder.toStringAsFixed(0)} 可用 · ' : ''}活动 ID #${c['id'] ?? '-'}',
                  style: TextStyle(fontSize: 12, color: context.v21Ink3),
                ),
              ],
            ),
          ),
          V21Badge(isOn ? '生效中' : '已停用',
              tone: isOn ? V21Tone.ok : V21Tone.neutral),
        ],
      ),
    );
  }

  Widget _buildAnnouncementsPanel(BuildContext context) {
    return V21Card(
      title: '门店公告与轮播（${_announcements.length}）',
      subtitle: '支持随时发布、编辑与下线小程序顾客端置顶公告',
      trailing: FilledButton.icon(
        onPressed: _openCreateAnnouncementDialog,
        icon: const Icon(Icons.add, size: 15),
        label: const Text('发布公告'),
      ),
      child: _loadingMarketing
          ? const Padding(
              padding: EdgeInsets.all(24),
              child: Center(child: CircularProgressIndicator()),
            )
          : _announcements.isEmpty
              ? const V21EmptyBox(title: '暂无门店公告')
              : Column(
                  children: [
                    for (final a in _announcements) ...[
                      _buildAnnouncementCard(context, a),
                      const SizedBox(height: 10),
                    ],
                  ],
                ),
    );
  }

  Widget _buildAnnouncementCard(BuildContext context, Map<String, dynamic> a) {
    final title = v21Str(a['title'], '公告 #${a['id']}');
    final content = v21Str(a['content'], '');
    final en = a['enabled'] ?? a['is_enabled'] ?? a['status'] ?? 1;
    final isOn = en == true || en == 1 || '$en' == '1';

    return Container(
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: context.v21Border),
      ),
      child: IntrinsicHeight(
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Container(
              width: 4,
              decoration: BoxDecoration(
                color: isOn ? const Color(0xff1677ff) : context.v21Border,
                borderRadius: const BorderRadius.horizontal(
                  left: Radius.circular(10),
                ),
              ),
            ),
            Expanded(
              child: Padding(
                padding: const EdgeInsets.all(12),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Expanded(
                          child: Text(
                            title,
                            style: TextStyle(
                              fontSize: 14,
                              fontWeight: FontWeight.w700,
                              color: context.v21Ink,
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        V21Badge(
                          isOn ? '展示中' : '已停用',
                          tone: isOn ? V21Tone.ok : V21Tone.neutral,
                        ),
                      ],
                    ),
                    if (content.isNotEmpty) ...[
                      const SizedBox(height: 6),
                      Text(
                        content,
                        style: TextStyle(
                          fontSize: 12.5,
                          color: context.v21Ink2,
                          height: 1.45,
                        ),
                      ),
                    ],
                    const SizedBox(height: 8),
                    Divider(height: 1, color: context.v21Border),
                    const SizedBox(height: 6),
                    Row(
                      children: [
                        Expanded(
                          child: Text(
                            '公告 #${a['id'] ?? '-'}',
                            style: TextStyle(
                                fontSize: 11.5, color: context.v21Ink3),
                          ),
                        ),
                        TextButton(
                          style: TextButton.styleFrom(
                            padding: const EdgeInsets.symmetric(horizontal: 10),
                            minimumSize: const Size(0, 28),
                          ),
                          onPressed: () => _openEditAnnouncementDialog(a),
                          child: const Text('编辑', style: TextStyle(fontSize: 12)),
                        ),
                        TextButton(
                          style: TextButton.styleFrom(
                            foregroundColor: const Color(0xffd92d20),
                            padding: const EdgeInsets.symmetric(horizontal: 10),
                            minimumSize: const Size(0, 28),
                          ),
                          onPressed: () => _deleteAnnouncement(a),
                          child: const Text('删除', style: TextStyle(fontSize: 12)),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

  // ===========================================================================
  // Shared KPI Strip & Filter Pill helpers
  // ===========================================================================
  Widget _buildKpiStrip(BuildContext context, List<_KpiCardData> items) {
    return LayoutBuilder(
      builder: (ctx, c) {
        final cols = c.maxWidth >= 960 ? 4 : (c.maxWidth >= 560 ? 2 : 1);
        const gap = 12.0;
        final w = (c.maxWidth - gap * (cols - 1)) / cols;
        return Wrap(
          spacing: gap,
          runSpacing: gap,
          children: [
            for (final item in items)
              SizedBox(
                width: w,
                child: Container(
                  padding: const EdgeInsets.all(14),
                  decoration: BoxDecoration(
                    color: context.v21Surface,
                    borderRadius: BorderRadius.circular(12),
                    border: Border.all(color: context.v21Border),
                  ),
                  child: Row(
                    children: [
                      Container(
                        width: 40,
                        height: 40,
                        decoration: BoxDecoration(
                          color: context.isDarkV21
                              ? item.iconFg.withValues(alpha: 0.16)
                              : item.iconBg,
                          borderRadius: BorderRadius.circular(10),
                        ),
                        child: Icon(item.icon, color: item.iconFg, size: 20),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              item.label,
                              style: TextStyle(
                                  fontSize: 12, color: context.v21Ink3),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              item.value,
                              style: TextStyle(
                                fontSize: 20,
                                fontWeight: FontWeight.w800,
                                color: item.valueColor ?? context.v21Ink,
                                fontFeatures: const [
                                  FontFeature.tabularFigures()
                                ],
                              ),
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                            ),
                            const SizedBox(height: 2),
                            Text(
                              item.sub,
                              style: TextStyle(
                                  fontSize: 11, color: context.v21Ink3),
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
              ),
          ],
        );
      },
    );
  }

  Widget _buildFilterPill(
    BuildContext context, {
    required String label,
    required bool active,
    required VoidCallback onTap,
  }) {
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(999),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 5),
        decoration: BoxDecoration(
          color: active
              ? (context.isDarkV21
                  ? const Color(0x331677ff)
                  : const Color(0xffeef5ff))
              : context.v21Surface,
          borderRadius: BorderRadius.circular(999),
          border: Border.all(
            color: active ? const Color(0xff1677ff) : context.v21Border,
          ),
        ),
        child: Text(
          label,
          style: TextStyle(
            fontSize: 12,
            fontWeight: FontWeight.w600,
            color: active ? const Color(0xff1677ff) : context.v21Ink2,
          ),
        ),
      ),
    );
  }
}

class _KpiCardData {
  const _KpiCardData({
    required this.icon,
    required this.iconBg,
    required this.iconFg,
    required this.label,
    required this.value,
    required this.sub,
    this.valueColor,
  });

  final IconData icon;
  final Color iconBg;
  final Color iconFg;
  final String label;
  final String value;
  final String sub;
  final Color? valueColor;
}

// =============================================================================
// 弹窗：新建 / 编辑 小程序首页图、轮播图、横向 Banner 与活动弹窗
// =============================================================================
class _V21VisualAssetDialog extends StatefulWidget {
  const _V21VisualAssetDialog({
    required this.repo,
    required this.baseUrl,
    this.editPopup,
    this.editBanner,
    required this.defaultType,
  });

  final RealMarketingRepository repo;
  final String baseUrl;
  final MarketingPopup? editPopup;
  final MarketingBanner? editBanner;
  final String defaultType;

  @override
  State<_V21VisualAssetDialog> createState() => _V21VisualAssetDialogState();
}

class _V21VisualAssetDialogState extends State<_V21VisualAssetDialog> {
  late bool _isClassicBanner = widget.editBanner != null ||
      (widget.editPopup == null && widget.defaultType == 'classic_banner');
  late String _popupType = widget.editPopup?.type ??
      (widget.defaultType == 'classic_banner' ? 'home_top' : widget.defaultType);
  late String _classicType = widget.editBanner?.type ?? 'home';
  late String _targetUser = widget.editPopup?.targetUser ?? 'all';
  late bool _enabled = widget.editBanner != null
      ? widget.editBanner!.status == 1
      : (widget.editPopup?.isEnabled ?? 1) == 1;

  late final TextEditingController _nameCtrl = TextEditingController(
    text: widget.editPopup?.name ?? '',
  );
  late final TextEditingController _imageCtrl = TextEditingController(
    text: widget.editBanner?.image ??
        widget.editPopup?.popupImage ??
        widget.editPopup?.imageUrl ??
        '',
  );
  late final TextEditingController _urlCtrl = TextEditingController(
    text: widget.editBanner?.url ?? widget.editPopup?.imageUrl ?? '',
  );
  late final TextEditingController _sortCtrl = TextEditingController(
    text: '${widget.editPopup?.sorting ?? 1}',
  );
  late final TextEditingController _maxShowCtrl = TextEditingController(
    text: '${widget.editPopup?.maxShowCount ?? 1}',
  );
  late final TextEditingController _startCtrl = TextEditingController(
    text: widget.editPopup?.startTime ??
        '${v21DateIso(DateTime.now())} 00:00:00',
  );
  late final TextEditingController _endCtrl = TextEditingController(
    text: widget.editPopup?.endTime ??
        '${v21DateIso(DateTime.now().add(const Duration(days: 365)))} 23:59:59',
  );

  bool _uploading = false;
  bool _submitting = false;
  String? _error;

  @override
  void dispose() {
    _nameCtrl.dispose();
    _imageCtrl.dispose();
    _urlCtrl.dispose();
    _sortCtrl.dispose();
    _maxShowCtrl.dispose();
    _startCtrl.dispose();
    _endCtrl.dispose();
    super.dispose();
  }

  String _previewUrl(String raw) {
    final s = raw.trim();
    if (s.isEmpty) return '';
    if (s.startsWith('http://') || s.startsWith('https://')) return s;
    final base = widget.baseUrl.replaceAll(RegExp(r'/+$'), '');
    final path = s.startsWith('/') ? s : '/$s';
    return '$base$path';
  }

  Future<void> _pickAndUploadImage() async {
    setState(() {
      _uploading = true;
      _error = null;
    });
    try {
      final result = await FilePicker.platform.pickFiles(
        type: FileType.image,
        withData: true,
      );
      if (result == null || result.files.isEmpty) {
        if (mounted) setState(() => _uploading = false);
        return;
      }
      final file = result.files.first;
      final bytes = file.bytes ??
          (file.path != null ? await File(file.path!).readAsBytes() : null);
      if (bytes == null || bytes.isEmpty) {
        throw StateError('无法读取所选图片文件');
      }
      final uploadedPath = await widget.repo.uploadBannerImage(
        bytes: bytes,
        filename: file.name,
      );
      if (!mounted) return;
      setState(() {
        _imageCtrl.text = uploadedPath;
        _uploading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _uploading = false;
        _error = '图片上传失败：$e';
      });
    }
  }

  Future<void> _submit() async {
    if (_submitting || _uploading) return;
    final img = _imageCtrl.text.trim();
    if (img.isEmpty) {
      setState(() => _error = '请先上传图片或填写图片地址');
      return;
    }
    if (!_isClassicBanner && _nameCtrl.text.trim().isEmpty) {
      setState(() => _error = '请填写素材名称');
      return;
    }
    setState(() {
      _submitting = true;
      _error = null;
    });
    try {
      if (_isClassicBanner) {
        final banner = MarketingBanner(
          id: widget.editBanner?.id ?? 0,
          image: img,
          url: _urlCtrl.text.trim(),
          status: _enabled ? 1 : 0,
          type: _classicType,
        );
        if (widget.editBanner != null) {
          await widget.repo.updateBanner(banner);
        } else {
          await widget.repo.addBanner(banner);
        }
      } else {
        final popup = MarketingPopup(
          id: widget.editPopup?.id,
          name: _nameCtrl.text.trim(),
          popupImage: img,
          imageUrl: _urlCtrl.text.trim().isNotEmpty ? _urlCtrl.text.trim() : img,
          targetUser: _targetUser,
          startTime: _startCtrl.text.trim(),
          endTime: _endCtrl.text.trim(),
          isEnabled: _enabled ? 1 : 0,
          maxShowCount: int.tryParse(_maxShowCtrl.text.trim()) ?? 1,
          sorting: int.tryParse(_sortCtrl.text.trim()) ?? 1,
          type: _popupType,
          applyShopIds: widget.editPopup?.applyShopIds,
        );
        if (widget.editPopup != null) {
          await widget.repo.updatePopup(popup);
        } else {
          await widget.repo.addPopup(popup);
        }
      }
      if (!mounted) return;
      Navigator.pop(context, true);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _submitting = false;
        _error = '保存失败：$e';
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final isEdit = widget.editPopup != null || widget.editBanner != null;
    final preview = _previewUrl(_imageCtrl.text);

    return AlertDialog(
      title: Text(isEdit ? '编辑小程序视觉素材' : '上传并新建小程序视觉素材'),
      content: SizedBox(
        width: 500,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (!isEdit) ...[
                SegmentedButton<bool>(
                  segments: const [
                    ButtonSegment(value: false, label: Text('小程序轮播/海报/弹窗')),
                    ButtonSegment(value: true, label: Text('经典轮播位 (t_banner)')),
                  ],
                  selected: {_isClassicBanner},
                  onSelectionChanged: (s) =>
                      setState(() => _isClassicBanner = s.first),
                ),
                const SizedBox(height: 12),
              ],
              // 图片预览与上传区
              Container(
                height: 136,
                clipBehavior: Clip.antiAlias,
                decoration: BoxDecoration(
                  color: context.v21Subtle,
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(color: context.v21Border),
                ),
                child: preview.isNotEmpty
                    ? Image.network(
                        preview,
                        fit: BoxFit.contain,
                        errorBuilder: (_, __, ___) =>
                            const Center(child: Text('图片加载失败，请检查地址')),
                      )
                    : const Center(
                        child: Text('点击下方「本地选图上传」或输入图片 URL'),
                      ),
              ),
              const SizedBox(height: 8),
              Row(
                children: [
                  Expanded(
                    child: TextField(
                      controller: _imageCtrl,
                      onChanged: (_) => setState(() {}),
                      decoration: const InputDecoration(
                        labelText: '图片路径 / URL *',
                        isDense: true,
                      ),
                    ),
                  ),
                  const SizedBox(width: 8),
                  FilledButton.icon(
                    onPressed: _uploading ? null : _pickAndUploadImage,
                    icon: const Icon(Icons.upload_file, size: 16),
                    label: Text(_uploading ? '上传中...' : '本地选图'),
                  ),
                ],
              ),
              const SizedBox(height: 10),
              if (_isClassicBanner) ...[
                DropdownButtonFormField<String>(
                  initialValue: _classicType,
                  decoration: const InputDecoration(labelText: '经典展示位'),
                  items: const [
                    DropdownMenuItem(value: 'home', child: Text('首页 (home)')),
                    DropdownMenuItem(value: 'bottom', child: Text('底部 (bottom)')),
                  ],
                  onChanged: (v) {
                    if (v != null) setState(() => _classicType = v);
                  },
                ),
                const SizedBox(height: 10),
                TextField(
                  controller: _urlCtrl,
                  decoration: const InputDecoration(
                    labelText: '跳转链接（选填）',
                    hintText: '例如 /packageOther/coupon-center/coupon-center',
                  ),
                ),
              ] else ...[
                TextField(
                  controller: _nameCtrl,
                  decoration: const InputDecoration(
                    labelText: '素材名称 *',
                    hintText: '例如：点餐页鲜货现烤 50:9 横向条幅',
                  ),
                ),
                const SizedBox(height: 10),
                DropdownButtonFormField<String>(
                  initialValue: _V21MembersPageState._popupTypeLabels
                          .containsKey(_popupType)
                      ? _popupType
                      : 'home_top',
                  decoration: const InputDecoration(labelText: '小程序展示位置 *'),
                  items: const [
                    DropdownMenuItem(
                        value: 'home_top', child: Text('首页顶部轮播 (home_top)')),
                    DropdownMenuItem(
                        value: 'home_bottom',
                        child: Text('首页底部海报 (home_bottom)')),
                    DropdownMenuItem(
                        value: 'page_banner',
                        child: Text('点餐页顶部轮播 (page_banner)')),
                    DropdownMenuItem(
                        value: 'page_hor',
                        child: Text('点餐页横向Banner (page_hor · 50:9)')),
                    DropdownMenuItem(
                        value: 'page_activity',
                        child: Text('首屏活动弹窗 (page_activity)')),
                  ],
                  onChanged: (v) {
                    if (v != null) setState(() => _popupType = v);
                  },
                ),
                const SizedBox(height: 10),
                Row(
                  children: [
                    Expanded(
                      child: DropdownButtonFormField<String>(
                        initialValue: _V21MembersPageState._targetUserLabels
                                .containsKey(_targetUser)
                            ? _targetUser
                            : 'all',
                        decoration: const InputDecoration(labelText: '目标人群'),
                        items: const [
                          DropdownMenuItem(value: 'all', child: Text('全部顾客')),
                          DropdownMenuItem(value: 'new', child: Text('新客定向')),
                          DropdownMenuItem(value: 'member', child: Text('会员专享')),
                        ],
                        onChanged: (v) {
                          if (v != null) setState(() => _targetUser = v);
                        },
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: TextField(
                        controller: _sortCtrl,
                        keyboardType: TextInputType.number,
                        decoration: const InputDecoration(labelText: '排序权重'),
                      ),
                    ),
                    if (_popupType == 'page_activity') ...[
                      const SizedBox(width: 10),
                      Expanded(
                        child: TextField(
                          controller: _maxShowCtrl,
                          keyboardType: TextInputType.number,
                          decoration:
                              const InputDecoration(labelText: '日限弹窗次数'),
                        ),
                      ),
                    ],
                  ],
                ),
                const SizedBox(height: 10),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        controller: _startCtrl,
                        decoration: const InputDecoration(
                          labelText: '生效开始时间 *',
                        ),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: TextField(
                        controller: _endCtrl,
                        decoration: const InputDecoration(
                          labelText: '生效结束时间 *',
                        ),
                      ),
                    ),
                  ],
                ),
              ],
              const SizedBox(height: 8),
              SwitchListTile(
                contentPadding: EdgeInsets.zero,
                title: const Text('立即上架展示'),
                value: _enabled,
                onChanged: (v) => setState(() => _enabled = v),
              ),
              if (_error != null) ...[
                const SizedBox(height: 6),
                Text(
                  _error!,
                  style: TextStyle(
                    color: Theme.of(context).colorScheme.error,
                    fontSize: 12,
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
      actions: [
        TextButton(
          onPressed: _submitting ? null : () => Navigator.pop(context, false),
          child: const Text('取消'),
        ),
        FilledButton(
          onPressed: _submitting || _uploading ? null : _submit,
          child: Text(_submitting ? '保存中...' : '保存素材'),
        ),
      ],
    );
  }
}

// =============================================================================
// 弹窗：会员后台充值 / 余额扣减（幂等保护）
// =============================================================================
class _V21BalanceDialog extends StatefulWidget {
  const _V21BalanceDialog({
    required this.client,
    required this.member,
    required this.isRecharge,
    required this.idempotencyKey,
  });

  final AdminApiClient client;
  final Map<String, dynamic> member;
  final bool isRecharge;
  final String idempotencyKey;

  @override
  State<_V21BalanceDialog> createState() => _V21BalanceDialogState();
}

class _V21BalanceDialogState extends State<_V21BalanceDialog> {
  late final TextEditingController _phoneCtrl = TextEditingController(
    text: v21Str(widget.member['phone'] ?? widget.member['mobile']),
  );
  late final TextEditingController _amountCtrl = TextEditingController(
    text: widget.isRecharge ? '100' : '10',
  );
  final TextEditingController _giftCtrl = TextEditingController(text: '0');
  late final TextEditingController _reasonCtrl = TextEditingController(
    text: widget.isRecharge ? '管理端人工充值' : '',
  );
  String _paymentMethod = 'CASH';
  bool _submitting = false;
  String? _inlineError;

  @override
  void dispose() {
    _phoneCtrl.dispose();
    _amountCtrl.dispose();
    _giftCtrl.dispose();
    _reasonCtrl.dispose();
    super.dispose();
  }

  Future<void> _submit() async {
    if (_submitting) return;
    final phone = _phoneCtrl.text.trim();
    if (phone.isEmpty) {
      setState(() => _inlineError = '该会员未绑定手机号，无法操作');
      return;
    }
    final amount = double.tryParse(_amountCtrl.text.trim());
    if (widget.isRecharge) {
      if (amount == null || !amount.isFinite || amount < 50 || amount > 50000) {
        setState(() => _inlineError = '充值本金须在 50～50000 元之间');
        return;
      }
      final gift = double.tryParse(_giftCtrl.text.trim()) ?? 0;
      if (!gift.isFinite || gift < 0 || gift > 50000) {
        setState(() => _inlineError = '赠送金额须在 0～50000 元之间');
        return;
      }
    } else {
      if (amount == null || !amount.isFinite || amount <= 0 || amount > 50000) {
        setState(() => _inlineError = '扣减金额须在 0.01～50000 元之间');
        return;
      }
      if (_reasonCtrl.text.trim().isEmpty) {
        setState(() => _inlineError = '请填写余额扣减原因');
        return;
      }
    }
    setState(() {
      _submitting = true;
      _inlineError = null;
    });
    try {
      final openid = v21Str(
        widget.member['openid'] ?? widget.member['userOpenid'],
      );
      final gift = widget.isRecharge
          ? (double.tryParse(_giftCtrl.text.trim()) ?? 0)
          : 0.0;
      final reason = _reasonCtrl.text.trim();
      await widget.client.post(
        widget.isRecharge
            ? memberRechargeCreateEndpoint
            : memberBalanceDeductEndpoint,
        body: {
          'phone': phone,
          if (openid.isNotEmpty) 'openid': openid,
          'amount': amount,
          if (widget.isRecharge) 'gift_amount': gift,
          if (widget.isRecharge) 'payment_method': _paymentMethod,
          'idempotency_key': widget.idempotencyKey,
          'reason': reason,
          'remark': reason,
        },
      );
      if (!mounted) return;
      Navigator.pop(context, amount);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _submitting = false;
        _inlineError = '操作失败：$e';
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final openid = v21Str(
      widget.member['openid'] ?? widget.member['userOpenid'],
    );
    return AlertDialog(
      title: Text(
        '${widget.isRecharge ? '会员后台充值' : '会员余额扣减'} · ${v21Str(widget.member['nickname'] ?? widget.member['phone'], openid)}',
      ),
      content: SizedBox(
        width: 400,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            TextField(
              controller: _phoneCtrl,
              readOnly: true,
              decoration: const InputDecoration(labelText: '会员手机号（只读锁定）'),
            ),
            const SizedBox(height: 10),
            TextField(
              controller: _amountCtrl,
              enabled: !_submitting,
              keyboardType: const TextInputType.numberWithOptions(
                decimal: true,
              ),
              decoration: InputDecoration(
                labelText:
                    '${widget.isRecharge ? '充值本金 (≥50)' : '扣减金额'} (元) *',
              ),
            ),
            if (widget.isRecharge) ...[
              const SizedBox(height: 10),
              TextField(
                controller: _giftCtrl,
                enabled: !_submitting,
                keyboardType: const TextInputType.numberWithOptions(
                  decimal: true,
                ),
                decoration: const InputDecoration(labelText: '赠送金额 (元)'),
              ),
              const SizedBox(height: 10),
              DropdownButtonFormField<String>(
                isExpanded: true,
                initialValue: _paymentMethod,
                decoration: const InputDecoration(labelText: '收款方式 *'),
                items: const [
                  DropdownMenuItem(value: 'CASH', child: Text('现金')),
                  DropdownMenuItem(value: 'WECHAT', child: Text('微信')),
                  DropdownMenuItem(value: 'ALIPAY', child: Text('支付宝')),
                  DropdownMenuItem(value: 'CARD', child: Text('刷卡')),
                  DropdownMenuItem(value: 'OTHER', child: Text('其他')),
                ],
                onChanged: _submitting
                    ? null
                    : (v) {
                        if (v != null) setState(() => _paymentMethod = v);
                      },
              ),
            ],
            const SizedBox(height: 10),
            TextField(
              controller: _reasonCtrl,
              enabled: !_submitting,
              decoration: InputDecoration(
                labelText: widget.isRecharge ? '备注原因' : '扣减原因 *',
                hintText: widget.isRecharge ? '选填备注' : '必填，如：误充纠错扣回',
              ),
            ),
            if (_inlineError != null) ...[
              const SizedBox(height: 10),
              Text(
                _inlineError!,
                style: TextStyle(
                  color: Theme.of(context).colorScheme.error,
                  fontSize: 12,
                ),
              ),
            ],
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: _submitting ? null : () => Navigator.pop(context),
          child: const Text('取消'),
        ),
        FilledButton(
          onPressed: _submitting ? null : _submit,
          child: Text(
            _submitting
                ? '提交中...'
                : (widget.isRecharge ? '确认充值' : '确认扣减'),
          ),
        ),
      ],
    );
  }
}
