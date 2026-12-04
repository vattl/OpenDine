import 'dart:async';

import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import '../realtime/data/unified_cashier_notify_center.dart';
import '../reports/data/report_repository.dart';
import '../saas_workspace/data/saas_workspace_repository.dart';
import '../saas_workspace/presentation/saas_advisor_page.dart';
import 'admin_v21_ai_dock.dart';
import 'admin_v21_theme.dart';
import 'v21_coupons_page.dart';
import 'v21_finance_page.dart';
import 'v21_goods_page.dart';
import 'v21_inventory_page.dart';
import 'v21_members_page.dart';
import 'v21_miniprogram_page.dart';
import 'v21_orders_takeout_page.dart';
import 'v21_overview_page.dart';
import 'v21_rbac_page.dart';
import 'v21_saas_subscription_page.dart';
import 'v21_ai_agent_console_page.dart';
import 'v21_saas_super_page.dart';
import 'v21_store_kitchen_page.dart';

class _NavDomain {
  const _NavDomain({
    required this.id,
    required this.section,
    required this.title,
    required this.icon,
    required this.permission,
    this.permissionOr,
  });

  final String id;
  final String section;
  final String title;
  final IconData icon;
  final String permission;
  final String? permissionOr;
}

/// OpenDine 正式版管理端主框架（>= 90% 还原锁定原型 prototype.html）：
/// 1. 左侧自适应窄边 L1 导航栏（148px，品牌 OpenDine 无 V2 字样，10 大业务域）
/// 2. 顶栏：面包屑 + 门店切换 + 全局通知铃铛（红点角标）+ 亮/暗主题切换 + 置顶「✦ AI 经营参谋」+ 右上角「AI 助手」图标与绿色开关
/// 3. 最右侧常驻「AI 经营助手」独立停靠面板（默认展开 318px，跨页面常驻，可一键收起）
class AdminV21Shell extends StatefulWidget {
  const AdminV21Shell({
    super.key,
    required this.appState,
    required this.client,
    required this.reportRepository,
    required this.themeMode,
    required this.onToggleTheme,
  });

  final AppState appState;
  final AdminApiClient client;
  final ReportRepository reportRepository;
  final ThemeMode themeMode;
  final VoidCallback onToggleTheme;

  @override
  State<AdminV21Shell> createState() => _AdminV21ShellState();
}

class _AdminV21ShellState extends State<AdminV21Shell> {
  static const List<_NavDomain> _allDomains = [
    _NavDomain(
      id: 'overview',
      section: '经营核心',
      title: '经营总览',
      icon: Icons.dashboard_outlined,
      permission: 'statistics:view',
      permissionOr: 'report:view',
    ),
    _NavDomain(
      id: 'orders',
      section: '经营核心',
      title: '订单与外卖',
      icon: Icons.receipt_long_outlined,
      permission: 'order:view',
    ),
    _NavDomain(
      id: 'finance',
      section: '经营核心',
      title: '财务与结算',
      icon: Icons.account_balance_outlined,
      permission: 'daily:view|report:view|daily:settle|payment:config:read',
      permissionOr: 'receivable:view',
    ),
    _NavDomain(
      id: 'goods',
      section: '商品与库存',
      title: '商品管理',
      icon: Icons.restaurant_menu_outlined,
      permission: 'dish:manage',
    ),
    _NavDomain(
      id: 'inventory',
      section: '商品与库存',
      title: '库存与供应链',
      icon: Icons.warehouse_outlined,
      permission: 'material:manage',
      permissionOr: 'inventory:view',
    ),
    _NavDomain(
      id: 'coupons',
      section: '会员与权限',
      title: '优惠券中心',
      icon: Icons.confirmation_number_outlined,
      permission: 'coupon:manage',
    ),
    _NavDomain(
      id: 'members',
      section: '会员与权限',
      title: '会员与营销',
      icon: Icons.people_outline,
      permission: 'user:view',
      permissionOr: 'banner:manage',
    ),
    _NavDomain(
      id: 'rbac',
      section: '会员与权限',
      title: '员工与权限',
      icon: Icons.verified_user_outlined,
      permission: 'admin:manage',
      permissionOr: 'access:view',
    ),
    _NavDomain(
      id: 'store',
      section: '门店与平台',
      title: '门店与后厨',
      icon: Icons.storefront_outlined,
      permission: 'shop:manage',
      permissionOr: 'kds:config',
    ),
    _NavDomain(
      id: 'miniprogram',
      section: '门店与平台',
      title: '小程序管理',
      icon: Icons.qr_code_2_outlined,
      permission: 'shop:manage',
      permissionOr: 'order:config',
    ),
    _NavDomain(
      id: 'saas_billing',
      section: '门店与平台',
      title: '套餐与订阅',
      icon: Icons.workspace_premium_outlined,
      permission: 'shop:manage',
      permissionOr: 'admin:manage',
    ),
    _NavDomain(
      id: 'saas_super',
      section: '门店与平台',
      title: 'SaaS 超级管理',
      icon: Icons.admin_panel_settings_outlined,
      permission: 'admin:manage',
      permissionOr: 'admin:super',
    ),
    _NavDomain(
      id: 'ai_agent_console',
      section: '门店与平台',
      title: 'AI 大模型与 Agent',
      icon: Icons.psychology_alt_outlined,
      permission: 'admin:manage',
      permissionOr: 'admin:super',
    ),
  ];

  final GlobalKey<ScaffoldState> _scaffoldKey = GlobalKey<ScaffoldState>();
  bool _sidebarCompact = false;
  double _aiDockWidth = 400.0;
  bool _draggingAiDivider = false;
  bool _aiDockOpen = true; // 默认打开常驻最右侧
  String? _pendingAiPrompt;
  int _pendingAiPromptSeq = 0;

  void _dispatchPromptToAiDock(String prompt) {
    final trimmed = prompt.trim();
    if (trimmed.isEmpty) return;
    setState(() {
      _aiDockOpen = true;
      if (_aiDockWidth < 460) {
        _aiDockWidth = 520.0;
      }
      _pendingAiPrompt = trimmed;
      _pendingAiPromptSeq += 1;
    });
  }
  int _unreadNoticeCount = 0;
  List<Map<String, dynamic>> _notices = const [];
  List<Map<String, dynamic>> _saasNotices = const [];
  List<Map<String, dynamic>> _deliveryLogs = const [];
  String _noticeFilter = 'all'; // all | unread | realtime | saas
  bool _markingAllRead = false;
  String _activeDrawerMode = 'notifications'; // notifications | advisor
  UnifiedCashierNotifyCenter? _notifyCenter;
  Timer? _noticePollTimer;
  int? _boundShopId;
  String? _boundToken;
  String? _boundBaseUrl;

  bool get _canReadStoreRealtime =>
      widget.appState.isSuperAdmin ||
      widget.appState.hasPermission('cashier:operate') ||
      widget.appState.hasPermission('order:view');

  @override
  void initState() {
    super.initState();
    _boundShopId = widget.appState.currentShopId ?? widget.client.shopId;
    _boundToken = widget.client.token;
    _boundBaseUrl = widget.client.baseUrl;
    _setupRealtimeNotifyCenter();
    _loadGlobalNotices();
    _noticePollTimer = Timer.periodic(
      const Duration(seconds: 60),
      (_) => _loadGlobalNotices(),
    );
  }

  @override
  void didUpdateWidget(covariant AdminV21Shell oldWidget) {
    super.didUpdateWidget(oldWidget);
    final nextShopId = widget.appState.currentShopId ?? widget.client.shopId;
    final nextToken = widget.client.token;
    final nextBaseUrl = widget.client.baseUrl;
    final shopChanged = nextShopId != _boundShopId;
    final authChanged = nextToken != _boundToken || nextBaseUrl != _boundBaseUrl;
    if (shopChanged || authChanged) {
      _boundShopId = nextShopId;
      _boundToken = nextToken;
      _boundBaseUrl = nextBaseUrl;
      _disposeRealtimeNotifyCenter();
      _saasNotices = const [];
      _deliveryLogs = const [];
      _setupRealtimeNotifyCenter();
      _rebuildMergedNotices();
      _loadGlobalNotices();
    }
  }

  @override
  void dispose() {
    _noticePollTimer?.cancel();
    _disposeRealtimeNotifyCenter();
    super.dispose();
  }

  void _setupRealtimeNotifyCenter() {
    if (!_canReadStoreRealtime) return;
    final shopId = widget.appState.currentShopId ?? widget.client.shopId;
    final baseUrl = widget.client.baseUrl.trim();
    if (shopId == null || shopId <= 0 || baseUrl.isEmpty) return;
    final center = UnifiedCashierNotifyCenter(
      baseUrl: baseUrl,
      client: widget.client,
      shopId: shopId,
      deviceId: 'ADMIN-SHELL-$shopId',
    );
    center.addListener(_onRealtimeNotifyChanged);
    _notifyCenter = center;
    center.start();
  }

  void _disposeRealtimeNotifyCenter() {
    final center = _notifyCenter;
    _notifyCenter = null;
    if (center != null) {
      center.removeListener(_onRealtimeNotifyChanged);
      center.dispose();
    }
  }

  void _onRealtimeNotifyChanged() {
    if (!mounted) return;
    _rebuildMergedNotices();
  }

  void _rebuildMergedNotices() {
    final collected = <Map<String, dynamic>>[];
    var unread = 0;

    // 1. 门店实时通知与告警（t_realtime_notification：新订单、出餐超时、外卖异常、取餐提醒）
    final realtimeInbox = _notifyCenter?.inbox ?? const [];
    for (final item in realtimeInbox) {
      if (item.isSilentSync) continue;
      if (!item.isRead) unread++;
      collected.add({
        'source': 'realtime',
        'id': item.messageId,
        'priority': item.priority,
        'eventType': item.eventType,
        'title': item.title,
        'body': item.summary,
        'time': item.formattedTime,
        'read': item.isRead,
      });
    }

    // 2. 平台 SaaS 站内提醒（v2_saas_tenant_notice：套餐到期/降级、AI 经营简报）
    for (final n in _saasNotices) {
      final isRead = v21Bool(n['read'] ?? n['isRead']);
      if (!isRead) unread++;
      collected.add({
        'source': 'saas',
        'id': n['id'],
        'priority': 'P1',
        'eventType': v21Str(n['noticeType'], 'SAAS_NOTICE'),
        'title': v21Str(n['title'], '平台通知'),
        'body': v21Str(n['content'] ?? n['message'], ''),
        'time': v21Str(n['createdAt'] ?? n['created_at'], ''),
        'read': isRead,
      });
    }

    // 3. 通知规则试发历史记录（t_notification_delivery：历史审计记录，不计入未读红点）
    for (final d in _deliveryLogs) {
      final title = v21Str(d['title'], v21Str(d['eventType'], '规则投递记录'));
      final channel = v21Str(d['channel']);
      final status = v21Str(d['status']);
      final recipient = v21Str(d['recipient']);
      final parts = <String>[
        if (channel.isNotEmpty) '渠道：$channel',
        if (recipient.isNotEmpty) '接收人：$recipient',
        if (status.isNotEmpty) '状态：$status',
      ];
      collected.add({
        'source': 'delivery',
        'id': d['deliveryId'] ?? d['id'],
        'priority': 'P2',
        'eventType': v21Str(d['eventType'], 'DELIVERY'),
        'title': title,
        'body': parts.join(' · '),
        'time': v21Str(d['createdAt'] ?? d['created_at'], ''),
        'read': true,
      });
    }

    if (!mounted) return;
    setState(() {
      _notices = collected;
      _unreadNoticeCount = unread;
    });
  }

  Future<void> _loadGlobalNotices() async {
    final futures = <Future<void>>[];

    if (_notifyCenter != null) {
      futures.add(_notifyCenter!.syncIncremental());
    }

    futures.add(() async {
      try {
        final repo = SaasWorkspaceRepository(widget.client);
        _saasNotices = await repo.loadNotices();
      } catch (_) {}
    }());

    if (widget.appState.isSuperAdmin ||
        widget.appState.hasPermission('notifications:view')) {
      futures.add(() async {
        try {
          final raw =
              await widget.client.get(adminNotificationsDeliveriesEndpoint);
          _deliveryLogs = v21List(raw).take(15).toList(growable: false);
        } catch (_) {}
      }());
    }

    await Future.wait(futures);
    _rebuildMergedNotices();
  }

  Future<void> _markNoticeRead(Map<String, dynamic> notice) async {
    final source = v21Str(notice['source']);
    final id = notice['id'];
    if (id == null) return;
    if (source == 'realtime') {
      await _notifyCenter?.acknowledge('$id');
      _rebuildMergedNotices();
      return;
    }
    if (source == 'saas') {
      try {
        await SaasWorkspaceRepository(widget.client).markNoticeRead(v21Int(id));
        await _loadGlobalNotices();
      } catch (_) {}
    }
  }

  Future<void> _markAllNoticesRead() async {
    if (_markingAllRead || _unreadNoticeCount <= 0) return;
    setState(() => _markingAllRead = true);
    try {
      final realtimeIds = _notices
          .where((n) => n['source'] == 'realtime' && !v21Bool(n['read']))
          .map((n) => '${n['id'] ?? ''}')
          .where((id) => id.isNotEmpty)
          .toList(growable: false);
      if (realtimeIds.isNotEmpty) {
        await _notifyCenter?.acknowledgeAll(realtimeIds);
      }

      final saasIds = _notices
          .where((n) => n['source'] == 'saas' && !v21Bool(n['read']))
          .map((n) => v21Int(n['id']))
          .where((id) => id > 0)
          .toList(growable: false);
      if (saasIds.isNotEmpty) {
        final repo = SaasWorkspaceRepository(widget.client);
        for (final id in saasIds) {
          try {
            await repo.markNoticeRead(id);
          } catch (_) {}
        }
      }
      await _loadGlobalNotices();
    } finally {
      if (mounted) {
        setState(() => _markingAllRead = false);
      }
    }
  }

  void _openNotificationsDrawer() {
    setState(() => _activeDrawerMode = 'notifications');
    _loadGlobalNotices();
    _scaffoldKey.currentState?.openEndDrawer();
  }

  void _openAdvisorDrawer() {
    setState(() => _activeDrawerMode = 'advisor');
    _scaffoldKey.currentState?.openEndDrawer();
  }

  bool _allowed(_NavDomain d) {
    if (widget.appState.isSuperAdmin) return true;
    if (d.id == 'saas_super' || d.id == 'ai_agent_console') return false;
    return widget.appState.hasPermission(d.permission) ||
        (d.permissionOr != null &&
            widget.appState.hasPermission(d.permissionOr!));
  }

  @override
  Widget build(BuildContext context) {
    final domains = _allDomains.where(_allowed).toList(growable: false);
    if (domains.isEmpty) {
      return Scaffold(
        body: Center(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Text('当前账号没有可访问的运营后台权限'),
              const SizedBox(height: 12),
              FilledButton(
                onPressed: widget.appState.logout,
                child: const Text('退出登录'),
              ),
            ],
          ),
        ),
      );
    }

    final idx = widget.appState.selectedIndex.clamp(0, domains.length - 1);
    final activeDomain = domains[idx];
    final screenWidth = MediaQuery.sizeOf(context).width;
    final narrow = screenWidth < 920;
    final showDockedAi = _aiDockOpen && screenWidth >= 980;

    return Scaffold(
      key: _scaffoldKey,
      backgroundColor: context.v21Canvas,
      drawer: narrow
          ? Drawer(
              width: 176,
              child: _buildSidebar(
                context,
                domains: domains,
                selectedIdx: idx,
                compact: false,
                inDrawer: true,
              ),
            )
          : null,
      endDrawer: Drawer(
        width: _activeDrawerMode == 'advisor' ? 540 : 400,
        child: _activeDrawerMode == 'advisor'
            ? _buildAdvisorDrawer(context)
            : _buildNotificationsDrawer(context),
      ),
      body: Row(
        children: [
          // 1. Leftmost Adaptive Compact Sidebar (148px / 58px)
          if (!narrow)
            AnimatedContainer(
              duration: const Duration(milliseconds: 180),
              width: _sidebarCompact ? 58 : 148,
              child: _buildSidebar(
                context,
                domains: domains,
                selectedIdx: idx,
                compact: _sidebarCompact,
                inDrawer: false,
              ),
            ),
          // 2. Center Main Workspace
          Expanded(
            child: Column(
              children: [
                _buildTopBar(
                  context,
                  activeDomain: activeDomain,
                  narrow: narrow,
                ),
                Expanded(
                  child: _buildDomainContent(activeDomain),
                ),
              ],
            ),
          ),
          // 3. Persistent Far-Right AI Assistant Dock (支持左边缘拖拽横向拉伸 320px ~ 920px，支持一键宽屏与收起)
          if (showDockedAi)
            MouseRegion(
              cursor: SystemMouseCursors.resizeColumn,
              child: GestureDetector(
                behavior: HitTestBehavior.translucent,
                onHorizontalDragStart: (_) =>
                    setState(() => _draggingAiDivider = true),
                onHorizontalDragEnd: (_) =>
                    setState(() => _draggingAiDivider = false),
                onHorizontalDragCancel: () =>
                    setState(() => _draggingAiDivider = false),
                onHorizontalDragUpdate: (details) {
                  final maxW = (MediaQuery.sizeOf(context).width * 0.65)
                      .clamp(480.0, 920.0);
                  setState(() {
                    _aiDockWidth =
                        (_aiDockWidth - details.delta.dx).clamp(320.0, maxW);
                  });
                },
                child: Container(
                  width: 6,
                  color: _draggingAiDivider
                      ? context.v21Primary.withValues(alpha: 0.22)
                      : Colors.transparent,
                  alignment: Alignment.center,
                  child: Container(
                    width: 2,
                    height: 44,
                    decoration: BoxDecoration(
                      color: _draggingAiDivider
                          ? context.v21Primary
                          : context.v21Border,
                      borderRadius: BorderRadius.circular(999),
                    ),
                  ),
                ),
              ),
            ),
          AnimatedContainer(
            duration: _draggingAiDivider
                ? Duration.zero
                : const Duration(milliseconds: 180),
            width: showDockedAi ? _aiDockWidth : 0,
            clipBehavior: Clip.hardEdge,
            decoration: const BoxDecoration(),
            child: showDockedAi
                ? OverflowBox(
                    alignment: Alignment.topLeft,
                    minWidth: _aiDockWidth,
                    maxWidth: _aiDockWidth,
                    child: AdminV21AiDock(
                      key: ValueKey(
                        'persistent-far-right-ai-dock-${widget.appState.currentShopId ?? 0}',
                      ),
                      client: widget.client,
                      currentDomainTitle: activeDomain.title,
                      isWide: _aiDockWidth >= 560,
                      onToggleWide: () {
                        final maxW = (MediaQuery.sizeOf(context).width * 0.65)
                            .clamp(480.0, 920.0);
                        setState(() {
                          _aiDockWidth = _aiDockWidth >= 560
                              ? 400.0
                              : 640.0.clamp(480.0, maxW);
                        });
                      },
                      onCollapse: () => setState(() => _aiDockOpen = false),
                      pendingPrompt: _pendingAiPrompt,
                      pendingPromptSeq: _pendingAiPromptSeq,
                      onPendingPromptConsumed: () {
                        if (mounted) {
                          setState(() => _pendingAiPrompt = null);
                        }
                      },
                    ),
                  )
                : const SizedBox.shrink(),
          ),
        ],
      ),
    );
  }

  Widget _buildSidebar(
    BuildContext context, {
    required List<_NavDomain> domains,
    required int selectedIdx,
    required bool compact,
    required bool inDrawer,
  }) {
    final sections = <String, List<({int index, _NavDomain domain})>>{};
    for (var i = 0; i < domains.length; i++) {
      sections
          .putIfAbsent(domains[i].section, () => [])
          .add((index: i, domain: domains[i]));
    }
    final actorName = widget.appState.currentDisplayName.isNotEmpty
        ? widget.appState.currentDisplayName
        : '管理员';

    return Container(
      decoration: BoxDecoration(
        color: context.v21Surface,
        border: Border(right: BorderSide(color: context.v21Border)),
      ),
      child: SafeArea(
        child: Column(
          children: [
            // 54px Brand Header ("OpenDine" without "V2")
            Container(
              height: 54,
              padding: EdgeInsets.symmetric(horizontal: compact ? 8 : 11),
              decoration: BoxDecoration(
                border: Border(bottom: BorderSide(color: context.v21Border)),
              ),
              child: Row(
                mainAxisAlignment: compact
                    ? MainAxisAlignment.center
                    : MainAxisAlignment.start,
                children: [
                  Container(
                    width: 26,
                    height: 26,
                    alignment: Alignment.center,
                    decoration: BoxDecoration(
                      color: context.v21Primary,
                      borderRadius: BorderRadius.circular(7),
                    ),
                    child: Text(
                      'OD',
                      style: TextStyle(
                        color: context.v21PrimaryInk,
                        fontWeight: FontWeight.w800,
                        fontSize: 11.5,
                      ),
                    ),
                  ),
                  if (!compact) ...[
                    const SizedBox(width: 8),
                    Expanded(
                      child: Column(
                        mainAxisAlignment: MainAxisAlignment.center,
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            'OpenDine',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                              fontWeight: FontWeight.w800,
                              fontSize: 14,
                              letterSpacing: -0.3,
                              color: context.v21Ink,
                            ),
                          ),
                          Text(
                            '管理后台',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                              fontSize: 10,
                              color: context.v21Ink3,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                ],
              ),
            ),
            // Navigation List
            Expanded(
              child: ListView(
                padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 6),
                children: [
                  for (final entry in sections.entries) ...[
                    if (!compact)
                      Padding(
                        padding: const EdgeInsets.fromLTRB(8, 8, 8, 3),
                        child: Text(
                          entry.key,
                          style: TextStyle(
                            fontSize: 10.5,
                            fontWeight: FontWeight.w600,
                            color: context.v21Ink3,
                          ),
                        ),
                      ),
                    for (final item in entry.value)
                      () {
                        final active = item.index == selectedIdx;
                        final btn = Material(
                          color: active
                              ? context.v21Primary
                              : Colors.transparent,
                          borderRadius: BorderRadius.circular(7),
                          child: InkWell(
                            borderRadius: BorderRadius.circular(7),
                            onTap: () {
                              if (inDrawer) Navigator.pop(context);
                              widget.appState.selectPage(item.index);
                            },
                            child: Padding(
                              padding: EdgeInsets.symmetric(
                                horizontal: compact ? 0 : 8,
                                vertical: 7.5,
                              ),
                              child: Row(
                                mainAxisAlignment: compact
                                    ? MainAxisAlignment.center
                                    : MainAxisAlignment.start,
                                children: [
                                  Icon(
                                    item.domain.icon,
                                    size: 16,
                                    color: active
                                        ? context.v21PrimaryInk
                                        : context.v21Ink2,
                                  ),
                                  if (!compact) ...[
                                    const SizedBox(width: 7),
                                    Expanded(
                                      child: Text(
                                        item.domain.title,
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        style: TextStyle(
                                          fontSize: 12.5,
                                          fontWeight: active
                                              ? FontWeight.w600
                                              : FontWeight.w500,
                                          color: active
                                              ? context.v21PrimaryInk
                                              : context.v21Ink2,
                                        ),
                                      ),
                                    ),
                                  ],
                                ],
                              ),
                            ),
                          ),
                        );
                        return Padding(
                          padding: const EdgeInsets.only(bottom: 2),
                          child: compact
                              ? Tooltip(
                                  message: item.domain.title,
                                  child: btn,
                                )
                              : btn,
                        );
                      }(),
                  ],
                ],
              ),
            ),
            // Sidebar Footer
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 8),
              decoration: BoxDecoration(
                border: Border(top: BorderSide(color: context.v21Border)),
              ),
              child: compact
                  ? IconButton(
                      tooltip: '退出登录',
                      onPressed: widget.appState.logout,
                      icon: const Icon(Icons.logout, size: 17),
                    )
                  : Row(
                      children: [
                        Container(
                          width: 26,
                          height: 26,
                          alignment: Alignment.center,
                          decoration: BoxDecoration(
                            color: context.v21Row,
                            shape: BoxShape.circle,
                          ),
                          child: Text(
                            actorName.substring(0, 1).toUpperCase(),
                            style: TextStyle(
                              fontSize: 11,
                              fontWeight: FontWeight.w700,
                              color: context.v21Ink,
                            ),
                          ),
                        ),
                        const SizedBox(width: 6),
                        Expanded(
                          child: Text(
                            actorName,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                              fontSize: 11.5,
                              fontWeight: FontWeight.w600,
                              color: context.v21Ink,
                            ),
                          ),
                        ),
                        IconButton(
                          tooltip: '退出登录',
                          visualDensity: VisualDensity.compact,
                          onPressed: widget.appState.logout,
                          icon: Icon(
                            Icons.logout,
                            size: 16,
                            color: context.v21Ink2,
                          ),
                        ),
                      ],
                    ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildTopBar(
    BuildContext context, {
    required _NavDomain activeDomain,
    required bool narrow,
  }) {
    final uniqueShops = <int, ShopSummary>{};
    for (final s in widget.appState.shops) {
      if (s.id > 0) uniqueShops.putIfAbsent(s.id, () => s);
    }
    final selectedShopId = uniqueShops.containsKey(widget.appState.currentShopId)
        ? widget.appState.currentShopId
        : (uniqueShops.isNotEmpty ? uniqueShops.keys.first : null);
    final isDark = widget.themeMode == ThemeMode.dark;

    return Container(
      height: 54,
      padding: const EdgeInsets.symmetric(horizontal: 14),
      decoration: BoxDecoration(
        color: context.v21Surface,
        border: Border(bottom: BorderSide(color: context.v21Border)),
      ),
      child: Row(
        children: [
          IconButton(
            tooltip: narrow ? '打开菜单' : '折叠/展开左侧栏',
            onPressed: narrow
                ? () => _scaffoldKey.currentState?.openDrawer()
                : () => setState(() => _sidebarCompact = !_sidebarCompact),
            icon: Icon(
              narrow
                  ? Icons.menu
                  : (_sidebarCompact ? Icons.menu : Icons.menu_open),
              size: 19,
            ),
          ),
          const SizedBox(width: 4),
          Text(
            activeDomain.title,
            style: TextStyle(
              fontWeight: FontWeight.w700,
              fontSize: 14.5,
              color: context.v21Ink,
            ),
          ),
          const SizedBox(width: 12),
          if (uniqueShops.isNotEmpty &&
              activeDomain.id != 'saas_super' &&
              activeDomain.id != 'ai_agent_console')
            Container(
              height: 32,
              padding: const EdgeInsets.symmetric(horizontal: 8),
              decoration: BoxDecoration(
                color: context.v21Subtle,
                borderRadius: BorderRadius.circular(8),
                border: Border.all(color: context.v21Border),
              ),
              child: DropdownButtonHideUnderline(
                child: DropdownButton<int>(
                  value: selectedShopId,
                  isDense: true,
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                    color: context.v21Ink,
                  ),
                  items: [
                    for (final shop in uniqueShops.values)
                      DropdownMenuItem(
                        value: shop.id,
                        child: Text(shop.name),
                      ),
                  ],
                  onChanged: (id) {
                    if (id != null) widget.appState.selectShop(id);
                  },
                ),
              ),
            ),
          const Spacer(),
          // Global Notification Bell with Red Unread Badge
          Stack(
            clipBehavior: Clip.none,
            children: [
              InkWell(
                key: const Key('v21-topbar-notifications-btn'),
                onTap: _openNotificationsDrawer,
                borderRadius: BorderRadius.circular(8),
                child: Container(
                  width: 34,
                  height: 34,
                  alignment: Alignment.center,
                  decoration: BoxDecoration(
                    color: context.v21Surface,
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(color: context.v21Border),
                  ),
                  child: Icon(
                    Icons.notifications_none_rounded,
                    size: 18,
                    color: context.v21Ink,
                  ),
                ),
              ),
              if (_unreadNoticeCount > 0)
                Positioned(
                  top: -4,
                  right: -4,
                  child: IgnorePointer(
                    child: Container(
                      key: const Key('v21-topbar-notifications-badge'),
                      constraints: const BoxConstraints(minWidth: 17),
                      height: 17,
                      padding: const EdgeInsets.symmetric(horizontal: 4),
                      alignment: Alignment.center,
                      decoration: BoxDecoration(
                        color: context.v21Danger,
                        borderRadius: BorderRadius.circular(999),
                        border: Border.all(color: context.v21Surface, width: 1.5),
                      ),
                      child: Text(
                        _unreadNoticeCount > 99 ? '99+' : '$_unreadNoticeCount',
                        style: const TextStyle(
                          color: Colors.white,
                          fontSize: 10,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                    ),
                  ),
                ),
            ],
          ),
          const SizedBox(width: 8),
          // Light/Dark Theme Switch
          InkWell(
            key: const Key('v21-topbar-theme-btn'),
            onTap: widget.onToggleTheme,
            borderRadius: BorderRadius.circular(8),
            child: Container(
              width: 34,
              height: 34,
              alignment: Alignment.center,
              decoration: BoxDecoration(
                color: context.v21Surface,
                borderRadius: BorderRadius.circular(8),
                border: Border.all(color: context.v21Border),
              ),
              child: Icon(
                isDark ? Icons.light_mode_outlined : Icons.dark_mode_outlined,
                size: 17,
                color: context.v21Ink,
              ),
            ),
          ),
          const SizedBox(width: 8),
          // Pinned Top-Right AI 经营参谋 Button
          InkWell(
            key: const Key('v21-topbar-advisor-btn'),
            onTap: _openAdvisorDrawer,
            borderRadius: BorderRadius.circular(8),
            child: Container(
              height: 34,
              padding: const EdgeInsets.symmetric(horizontal: 11),
              decoration: BoxDecoration(
                color: context.v21AccentBg,
                borderRadius: BorderRadius.circular(8),
                border: Border.all(color: context.v21Accent),
              ),
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(Icons.auto_awesome, size: 14, color: context.v21Accent),
                  const SizedBox(width: 5),
                  Text(
                    'AI 经营参谋',
                    style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w700,
                      color: context.v21Accent,
                    ),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(width: 8),
          // Top-Right AI Assistant Icon + Pill Toggle Switch (Controls Far-Right Dock)
          InkWell(
            key: const Key('v21-topbar-ai-dock-switch'),
            onTap: () => setState(() => _aiDockOpen = !_aiDockOpen),
            borderRadius: BorderRadius.circular(8),
            child: Container(
              height: 34,
              padding: const EdgeInsets.symmetric(horizontal: 10),
              decoration: BoxDecoration(
                color: _aiDockOpen ? context.v21Subtle : context.v21Surface,
                borderRadius: BorderRadius.circular(8),
                border: Border.all(
                  color: _aiDockOpen ? context.v21Primary : context.v21Border,
                ),
              ),
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(Icons.smart_toy_outlined,
                      size: 15, color: context.v21Ink),
                  const SizedBox(width: 5),
                  Text(
                    'AI 助手',
                    style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                      color: context.v21Ink,
                    ),
                  ),
                  const SizedBox(width: 7),
                  AnimatedContainer(
                    duration: const Duration(milliseconds: 150),
                    width: 28,
                    height: 16,
                    padding: const EdgeInsets.all(2),
                    decoration: BoxDecoration(
                      color:
                          _aiDockOpen ? context.v21Success : context.v21Border,
                      borderRadius: BorderRadius.circular(999),
                    ),
                    child: AnimatedAlign(
                      duration: const Duration(milliseconds: 150),
                      alignment: _aiDockOpen
                          ? Alignment.centerRight
                          : Alignment.centerLeft,
                      child: Container(
                        width: 12,
                        height: 12,
                        decoration: const BoxDecoration(
                          color: Colors.white,
                          shape: BoxShape.circle,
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

  Widget _buildDomainContent(_NavDomain domain) {
    final shopKey = '${domain.id}-${widget.appState.currentShopId}';
    return switch (domain.id) {
      'overview' => V21OverviewPage(
          key: ValueKey(shopKey),
          appState: widget.appState,
          client: widget.client,
          onOpenAdvisor: _openAdvisorDrawer,
        ),
      'orders' => V21OrdersTakeoutPage(
          key: ValueKey(shopKey),
          appState: widget.appState,
          client: widget.client,
        ),
      'finance' => V21FinancePage(
          key: ValueKey(shopKey),
          appState: widget.appState,
          client: widget.client,
        ),
      'goods' => V21GoodsPage(
          key: ValueKey(shopKey),
          appState: widget.appState,
          client: widget.client,
          reportRepository: widget.reportRepository,
          onAskAiAssistant: _dispatchPromptToAiDock,
        ),
      'inventory' => V21InventoryPage(
          key: ValueKey(shopKey),
          appState: widget.appState,
          client: widget.client,
        ),
      'coupons' => V21CouponsPage(
          key: ValueKey(shopKey),
          appState: widget.appState,
          client: widget.client,
        ),
      'members' => V21MembersPage(
          key: ValueKey(shopKey),
          appState: widget.appState,
          client: widget.client,
        ),
      'rbac' => V21RbacPage(
          key: ValueKey(shopKey),
          appState: widget.appState,
          client: widget.client,
        ),
      'store' => V21StoreKitchenPage(
          key: ValueKey(shopKey),
          appState: widget.appState,
          client: widget.client,
        ),
      'miniprogram' => V21MiniProgramPage(
          key: ValueKey(shopKey),
          appState: widget.appState,
          client: widget.client,
        ),
      'saas_billing' => V21SaasSubscriptionPage(
          key: ValueKey('v21-saas-billing-${widget.appState.currentShopId}'),
          client: widget.client,
          currentShopId: widget.appState.currentShopId,
        ),
      'saas_super' => V21SaasSuperPage(
          key: const ValueKey('v21-saas-super'),
          client: widget.client,
        ),
      'ai_agent_console' => V21AiAgentConsolePage(
          key: const ValueKey('v21-ai-agent-console'),
          client: widget.client,
        ),
      _ => V21OverviewPage(
          key: ValueKey(shopKey),
          appState: widget.appState,
          client: widget.client,
          onOpenAdvisor: _openAdvisorDrawer,
        ),
    };
  }

  Widget _buildNotificationsDrawer(BuildContext context) {
    final filtered = _notices.where((n) {
      if (_noticeFilter == 'unread') return !v21Bool(n['read']);
      if (_noticeFilter == 'realtime') return n['source'] == 'realtime';
      if (_noticeFilter == 'saas') return n['source'] == 'saas';
      return true;
    }).toList(growable: false);
    final wsConnected = _notifyCenter?.isConnected == true;

    return SafeArea(
      child: Column(
        children: [
          Container(
            height: 54,
            padding: const EdgeInsets.symmetric(horizontal: 14),
            decoration: BoxDecoration(
              border: Border(bottom: BorderSide(color: context.v21Border)),
            ),
            child: Row(
              children: [
                const Icon(Icons.notifications_active_outlined, size: 18),
                const SizedBox(width: 8),
                Expanded(
                  child: Row(
                    children: [
                      const Text(
                        '全局通知中心',
                        style: TextStyle(
                          fontWeight: FontWeight.w700,
                          fontSize: 14,
                        ),
                      ),
                      if (_unreadNoticeCount > 0) ...[
                        const SizedBox(width: 6),
                        V21Badge(
                          '$_unreadNoticeCount 未读',
                          tone: V21Tone.danger,
                        ),
                      ],
                    ],
                  ),
                ),
                if (_unreadNoticeCount > 0)
                  TextButton(
                    onPressed: _markingAllRead ? null : _markAllNoticesRead,
                    style: TextButton.styleFrom(
                      padding: const EdgeInsets.symmetric(horizontal: 8),
                      minimumSize: const Size(0, 30),
                      tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                    ),
                    child: Text(
                      _markingAllRead ? '处理中…' : '全部已读',
                      style: const TextStyle(fontSize: 12),
                    ),
                  ),
                IconButton(
                  tooltip: '刷新通知',
                  onPressed: _loadGlobalNotices,
                  icon: const Icon(Icons.refresh, size: 17),
                ),
                IconButton(
                  tooltip: '关闭',
                  onPressed: () => Navigator.pop(context),
                  icon: const Icon(Icons.close, size: 18),
                ),
              ],
            ),
          ),
          // 通道状态 + 分类筛选栏
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
            decoration: BoxDecoration(
              color: context.v21Subtle,
              border: Border(bottom: BorderSide(color: context.v21Border)),
            ),
            child: Row(
              children: [
                Expanded(
                  child: Wrap(
                    spacing: 6,
                    runSpacing: 6,
                    children: [
                      _noticeFilterChip(context, 'all', '全部 (${_notices.length})'),
                      _noticeFilterChip(
                        context,
                        'unread',
                        _unreadNoticeCount > 0 ? '未读 ($_unreadNoticeCount)' : '未读',
                      ),
                      _noticeFilterChip(context, 'realtime', '门店实时'),
                      _noticeFilterChip(context, 'saas', '平台提醒'),
                    ],
                  ),
                ),
                Tooltip(
                  message: wsConnected ? '实时推送通道已连接 (/ws/v1/notify)' : '等待实时通道重连（每分钟自动同步）',
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Container(
                        width: 7,
                        height: 7,
                        decoration: BoxDecoration(
                          color: wsConnected
                              ? context.v21Success
                              : context.v21Ink3,
                          shape: BoxShape.circle,
                        ),
                      ),
                      const SizedBox(width: 4),
                      Text(
                        wsConnected ? '实时' : '轮询',
                        style: TextStyle(fontSize: 10.5, color: context.v21Ink3),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
          Expanded(
            child: filtered.isEmpty
                ? V21EmptyBox(
                    title: _noticeFilter == 'unread' ? '暂无未读通知' : '暂无通知消息',
                    subtitle: '新订单支付、出餐超时告警、外卖异常及平台订阅/AI简报提醒将实时推送至此',
                    icon: Icons.notifications_off_outlined,
                  )
                : ListView.separated(
                    padding: const EdgeInsets.all(12),
                    itemCount: filtered.length,
                    separatorBuilder: (_, _) => const SizedBox(height: 8),
                    itemBuilder: (ctx, i) {
                      final n = filtered[i];
                      final read = v21Bool(n['read']);
                      final source = v21Str(n['source']);
                      final priority = v21Str(n['priority'], 'P2');
                      final isP0 = priority == 'P0' && !read;
                      final (String sourceLabel, V21Tone sourceTone) = switch (source) {
                        'realtime' => isP0
                            ? ('紧急告警 P0', V21Tone.danger)
                            : ('门店实时', V21Tone.warn),
                        'saas' => ('平台提醒', V21Tone.ok),
                        _ => ('规则日志', V21Tone.neutral),
                      };
                      return Container(
                        padding: const EdgeInsets.all(11),
                        decoration: BoxDecoration(
                          color: read
                              ? context.v21Subtle
                              : (isP0
                                  ? context.v21Danger.withValues(alpha: 0.06)
                                  : context.v21AccentBg),
                          borderRadius: BorderRadius.circular(9),
                          border: Border.all(
                            color: isP0
                                ? context.v21Danger.withValues(alpha: 0.4)
                                : context.v21Border,
                          ),
                        ),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Row(
                              children: [
                                if (!read) ...[
                                  Container(
                                    width: 7,
                                    height: 7,
                                    margin: const EdgeInsets.only(right: 6),
                                    decoration: BoxDecoration(
                                      color: isP0
                                          ? context.v21Danger
                                          : context.v21Primary,
                                      shape: BoxShape.circle,
                                    ),
                                  ),
                                ],
                                V21Badge(sourceLabel, tone: sourceTone),
                                const SizedBox(width: 6),
                                Expanded(
                                  child: Text(
                                    v21Str(n['title']),
                                    maxLines: 1,
                                    overflow: TextOverflow.ellipsis,
                                    style: const TextStyle(
                                      fontWeight: FontWeight.w700,
                                      fontSize: 12.5,
                                    ),
                                  ),
                                ),
                                if (!read)
                                  TextButton(
                                    onPressed: () => _markNoticeRead(n),
                                    style: TextButton.styleFrom(
                                      padding: const EdgeInsets.symmetric(
                                        horizontal: 6,
                                      ),
                                      minimumSize: const Size(0, 26),
                                      tapTargetSize:
                                          MaterialTapTargetSize.shrinkWrap,
                                    ),
                                    child: const Text(
                                      '标为已读',
                                      style: TextStyle(fontSize: 11.5),
                                    ),
                                  ),
                              ],
                            ),
                            if (v21Str(n['body']).isNotEmpty)
                              Padding(
                                padding: const EdgeInsets.only(top: 5),
                                child: Text(
                                  v21Str(n['body']),
                                  style: TextStyle(
                                    fontSize: 12,
                                    height: 1.45,
                                    color: context.v21Ink2,
                                  ),
                                ),
                              ),
                            if (v21Str(n['time']).isNotEmpty)
                              Padding(
                                padding: const EdgeInsets.only(top: 5),
                                child: Text(
                                  v21Str(n['time']),
                                  style: TextStyle(
                                    fontSize: 10.5,
                                    color: context.v21Ink3,
                                  ),
                                ),
                              ),
                          ],
                        ),
                      );
                    },
                  ),
          ),
        ],
      ),
    );
  }

  Widget _noticeFilterChip(BuildContext context, String value, String label) {
    final active = _noticeFilter == value;
    return InkWell(
      borderRadius: BorderRadius.circular(999),
      onTap: () => setState(() => _noticeFilter = value),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
        decoration: BoxDecoration(
          color: active ? context.v21Primary : context.v21Surface,
          borderRadius: BorderRadius.circular(999),
          border: Border.all(
            color: active ? context.v21Primary : context.v21Border,
          ),
        ),
        child: Text(
          label,
          style: TextStyle(
            fontSize: 11,
            fontWeight: FontWeight.w600,
            color: active ? context.v21PrimaryInk : context.v21Ink2,
          ),
        ),
      ),
    );
  }

  Widget _buildAdvisorDrawer(BuildContext context) {
    return SafeArea(
      child: Column(
        children: [
          Container(
            height: 54,
            padding: const EdgeInsets.symmetric(horizontal: 14),
            decoration: BoxDecoration(
              border: Border(bottom: BorderSide(color: context.v21Border)),
            ),
            child: Row(
              children: [
                Icon(Icons.auto_awesome, size: 18, color: context.v21Accent),
                const SizedBox(width: 8),
                const Expanded(
                  child: Text(
                    '✦ AI 经营参谋 · 智能诊断报告',
                    style: TextStyle(
                      fontWeight: FontWeight.w700,
                      fontSize: 14,
                    ),
                  ),
                ),
                IconButton(
                  onPressed: () => Navigator.pop(context),
                  icon: const Icon(Icons.close, size: 18),
                ),
              ],
            ),
          ),
          Expanded(
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: SaasAdvisorPage(
                key: ValueKey('drawer-advisor-${widget.appState.currentShopId}'),
                repository: SaasWorkspaceRepository(widget.client),
                currentShopId: widget.appState.currentShopId,
              ),
            ),
          ),
        ],
      ),
    );
  }
}
