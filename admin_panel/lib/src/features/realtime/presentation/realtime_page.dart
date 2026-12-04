import 'package:flutter/material.dart';

import '../../../core/app_state.dart';
import '../../admin_v21/admin_v21_theme.dart';
import '../data/realtime_repository.dart';
import '../domain/realtime_models.dart';

class RealtimePage extends StatefulWidget {
  const RealtimePage({
    super.key,
    required this.appState,
    required this.repository,
  });

  final AppState appState;
  final RealtimeRepository repository;

  @override
  State<RealtimePage> createState() => _RealtimePageState();
}

class _RealtimePageState extends State<RealtimePage> {
  Map<String, Object?>? kdsConfig;
  List<Map<String, Object?>> deliveries = const [];
  String? error;
  bool loading = true;
  bool updatingConfig = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void didUpdateWidget(covariant RealtimePage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId) {
      _load();
    }
  }

  Map<String, Object?> get _config {
    final root = kdsConfig ?? const <String, Object?>{};
    return root['config'] is Map
        ? (root['config'] as Map).cast<String, Object?>()
        : root;
  }

  bool _isFlagTrue(Object? value, {bool fallback = true}) {
    if (value is bool) return value;
    if (value is num) return value != 0;
    final normalized = '$value'.trim().toLowerCase();
    if (normalized == 'true' || normalized == '1') return true;
    if (normalized == 'false' || normalized == '0') return false;
    return fallback;
  }

  Future<void> _load() async {
    final shopId = widget.appState.currentShopId;
    if (shopId == null) {
      if (mounted) setState(() => loading = false);
      return;
    }
    setState(() {
      loading = true;
      error = null;
    });
    try {
      final config = await widget.repository.loadKdsConfig(shopId: shopId);
      final takeout = await widget.repository.loadTakeoutDeliveries(
        shopId: shopId,
      );
      if (mounted) {
        setState(() {
          kdsConfig = config;
          deliveries = takeout;
        });
      }
    } catch (e) {
      if (mounted) setState(() => error = '$e');
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  Future<void> _togglePrepWorkflow(bool enabled) async {
    final shopId = widget.appState.currentShopId;
    if (shopId == null || updatingConfig) return;
    setState(() => updatingConfig = true);
    try {
      await widget.repository.saveKdsConfig(
        shopId: shopId,
        config: {
          'enable_prep_workflow': enabled ? 1 : 0,
          'prep_enabled': enabled ? 1 : 0,
        },
      );
      final updated = await widget.repository.loadKdsConfig(shopId: shopId);
      if (mounted) {
        setState(() => kdsConfig = updated);
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(enabled ? '已开启待配菜流程' : '已关闭待配菜流程（直推烤制屏）'),
            backgroundColor: Colors.green,
            duration: const Duration(seconds: 2),
          ),
        );
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('保存失败: $e'), backgroundColor: Colors.red),
        );
      }
    } finally {
      if (mounted) setState(() => updatingConfig = false);
    }
  }

  Future<void> _toggleServePrint(bool enabled) async {
    final shopId = widget.appState.currentShopId;
    if (shopId == null || updatingConfig) return;
    setState(() => updatingConfig = true);
    try {
      await widget.repository.saveKdsConfig(
        shopId: shopId,
        config: {'serve_print_enabled': enabled ? 1 : 0},
      );
      final updated = await widget.repository.loadKdsConfig(shopId: shopId);
      if (mounted) {
        setState(() => kdsConfig = updated);
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(enabled ? '已开启待传菜打印传菜单' : '已关闭待传菜打印传菜单'),
            backgroundColor: Colors.green,
            duration: const Duration(seconds: 2),
          ),
        );
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('保存失败: $e'), backgroundColor: Colors.red),
        );
      }
    } finally {
      if (mounted) setState(() => updatingConfig = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    const reconnect = KdsReconnectPlan(
      wsPath: '/ws/kds',
      incrementalSyncPath: '/kds/sync/changes',
      lastEventId: 1,
    );
    final prepVal = _config['enable_prep_workflow'] ??
        _config['prep_enabled'] ??
        _config['skewer_gate'];
    final prepWorkflowEnabled = _isFlagTrue(prepVal, fallback: true);
    final servePrintEnabled = _isFlagTrue(
      _config['serve_print_enabled'],
      fallback: true,
    );

    return ListView(
      padding: const EdgeInsets.fromLTRB(20, 16, 20, 24),
      children: [
        if (loading || updatingConfig) ...[
          const LinearProgressIndicator(),
          const SizedBox(height: 12),
        ],
        if (error != null) ...[
          V21ErrorBanner(
            message: '实时模块加载失败：$error',
            onRetry: _load,
          ),
          const SizedBox(height: 14),
        ],
        _buildKpiStrip(
          context: context,
          prepWorkflowEnabled: prepWorkflowEnabled,
          servePrintEnabled: servePrintEnabled,
        ),
        const SizedBox(height: 16),
        LayoutBuilder(
          builder: (context, constraints) {
            final isWide = constraints.maxWidth >= 980;
            final workflowColumn = Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                _buildWorkflowCard(
                  context: context,
                  prepWorkflowEnabled: prepWorkflowEnabled,
                  servePrintEnabled: servePrintEnabled,
                ),
                const SizedBox(height: 14),
                _buildArchitectureCard(context, reconnect),
              ],
            );
            final deliveryCard = _buildDeliveryCard(context);

            if (isWide) {
              return Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Expanded(flex: 5, child: workflowColumn),
                  const SizedBox(width: 16),
                  Expanded(flex: 7, child: deliveryCard),
                ],
              );
            }
            return Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                workflowColumn,
                const SizedBox(height: 16),
                deliveryCard,
              ],
            );
          },
        ),
      ],
    );
  }

  Widget _buildKpiStrip({
    required BuildContext context,
    required bool prepWorkflowEnabled,
    required bool servePrintEnabled,
  }) {
    final tiles = [
      V21KpiTile(
        label: '后厨待配菜流程',
        value: prepWorkflowEnabled ? '已启用' : '直推烤制',
        sub: prepWorkflowEnabled ? '新单先进 pending_prep' : '下单直进 pending_cook',
        valueColor: prepWorkflowEnabled
            ? const Color(0xff16a34a)
            : const Color(0xffd97706),
        badge: V21Badge(
          prepWorkflowEnabled ? '配菜开启' : '直推',
          tone: prepWorkflowEnabled ? V21Tone.ok : V21Tone.warn,
        ),
      ),
      V21KpiTile(
        label: '待传菜打印联动',
        value: servePrintEnabled ? '自动出票' : '已关闭',
        sub: '划单后飞鹅传菜单联动',
        valueColor: servePrintEnabled ? context.v21Primary : context.v21Ink3,
        badge: V21Badge(
          servePrintEnabled ? '联动中' : '关闭',
          tone: servePrintEnabled ? V21Tone.info : V21Tone.neutral,
        ),
      ),
      V21KpiTile(
        label: 'KDS 设备鉴权规则',
        value: kdsConfig == null ? '未加载' : '已加载配置',
        sub: '专用 X-Kds-Device-Token',
        valueColor: const Color(0xff2563eb),
        badge: const V21Badge('独立鉴权', tone: V21Tone.info),
      ),
      V21KpiTile(
        label: '外卖配送履约监控',
        value: '${deliveries.length} 单',
        sub: '实时同步骑手状态与责任提示',
        badge: V21Badge(
          deliveries.isEmpty ? '空闲' : '配送中',
          tone: deliveries.isEmpty ? V21Tone.neutral : V21Tone.ok,
        ),
      ),
    ];

    return LayoutBuilder(
      builder: (context, constraints) {
        if (constraints.maxWidth >= 900) {
          return Row(
            children: [
              for (var i = 0; i < tiles.length; i++) ...[
                Expanded(child: tiles[i]),
                if (i < tiles.length - 1) const SizedBox(width: 14),
              ],
            ],
          );
        }
        return Column(
          children: [
            Row(
              children: [
                Expanded(child: tiles[0]),
                const SizedBox(width: 12),
                Expanded(child: tiles[1]),
              ],
            ),
            const SizedBox(height: 12),
            Row(
              children: [
                Expanded(child: tiles[2]),
                const SizedBox(width: 12),
                Expanded(child: tiles[3]),
              ],
            ),
          ],
        );
      },
    );
  }

  Widget _buildWorkflowCard({
    required BuildContext context,
    required bool prepWorkflowEnabled,
    required bool servePrintEnabled,
  }) {
    return V21Card(
      title: '厨房 KDS 工作流配置',
      subtitle: '控制厨房厨显屏流程与传菜打印联动',
      padding: EdgeInsets.zero,
      trailing: OutlinedButton.icon(
        onPressed: loading ? null : _load,
        icon: const Icon(Icons.refresh_rounded, size: 15),
        label: const Text('刷新', style: TextStyle(fontSize: 12)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Divider(height: 1, color: context.v21Border),
          SwitchListTile(
            key: const Key('realtime-prep-workflow-switch'),
            contentPadding: const EdgeInsets.symmetric(
              horizontal: 18,
              vertical: 6,
            ),
            secondary: Icon(
              Icons.soup_kitchen_rounded,
              color: context.v21Primary,
            ),
            title: const Text(
              '待配菜流程 (enable_prep_workflow)',
              style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600),
            ),
            subtitle: Text(
              '开启时新订单先进入待配菜环节（pending_prep）；关闭后下单直接进入待制作（pending_cook）',
              style: TextStyle(fontSize: 12, color: context.v21Ink2),
            ),
            value: prepWorkflowEnabled,
            onChanged: updatingConfig ? null : _togglePrepWorkflow,
          ),
          Divider(height: 1, color: context.v21Border),
          SwitchListTile(
            key: const Key('realtime-serve-print-switch'),
            contentPadding: const EdgeInsets.symmetric(
              horizontal: 18,
              vertical: 6,
            ),
            secondary: Icon(
              Icons.room_service_rounded,
              color: context.v21Primary,
            ),
            title: const Text(
              '待传菜打印传菜单 (serve_print_enabled)',
              style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600),
            ),
            subtitle: Text(
              '待传菜划单完成后，按实际传菜明细打印飞鹅传菜单',
              style: TextStyle(fontSize: 12, color: context.v21Ink2),
            ),
            value: servePrintEnabled,
            onChanged: updatingConfig ? null : _toggleServePrint,
          ),
        ],
      ),
    );
  }

  Widget _buildArchitectureCard(
    BuildContext context,
    KdsReconnectPlan reconnect,
  ) {
    return V21Card(
      title: 'KDS 设备鉴权与 WebSocket 断线恢复',
      subtitle: '云端主权威架构下的安全鉴权与增量补齐契约',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            padding: const EdgeInsets.all(12),
            decoration: BoxDecoration(
              color: context.v21Subtle,
              borderRadius: BorderRadius.circular(8),
              border: Border.all(color: context.v21Border),
            ),
            child: Row(
              children: [
                const Icon(
                  Icons.security_outlined,
                  size: 18,
                  color: Color(0xff2563eb),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Text(
                        'KDS 设备鉴权规则',
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        '厨显设备端必须使用 X-Kds-Device-Token，不复用 B 端 JWT。',
                        style: TextStyle(fontSize: 12, color: context.v21Ink2),
                      ),
                    ],
                  ),
                ),
                V21Badge(
                  kdsConfig == null ? '未加载' : '已加载配置',
                  tone: kdsConfig == null ? V21Tone.neutral : V21Tone.ok,
                ),
              ],
            ),
          ),
          const SizedBox(height: 10),
          Container(
            padding: const EdgeInsets.all(12),
            decoration: BoxDecoration(
              color: context.v21Subtle,
              borderRadius: BorderRadius.circular(8),
              border: Border.all(color: context.v21Border),
            ),
            child: Row(
              children: [
                const Icon(
                  Icons.sync_outlined,
                  size: 18,
                  color: Color(0xff16a34a),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Text(
                        'WebSocket 断线恢复',
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        '${reconnect.wsPath} 断线后通过 ${reconnect.incrementalSyncPath} 补齐状态',
                        style: TextStyle(fontSize: 12, color: context.v21Ink2),
                      ),
                    ],
                  ),
                ),
                const V21Badge('自动追平', tone: V21Tone.info),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildDeliveryCard(BuildContext context) {
    final rows = deliveries.take(25).toList();
    return V21Card(
      title: '外卖配送履约',
      subtitle: '当前接口返回 ${deliveries.length} 条配送记录；退款/取消必须展示责任提示。',
      trailing: V21Badge(
        deliveries.isEmpty ? '暂无活跃配送' : '共 ${deliveries.length} 单',
        tone: deliveries.isEmpty ? V21Tone.neutral : V21Tone.info,
      ),
      child: rows.isEmpty
          ? const V21EmptyBox(
              title: '当前暂无外卖配送履约单',
              subtitle: '有新的外卖接单或真省钱骑手接单后，将在此全宽展示实时履约状态',
              icon: Icons.delivery_dining_outlined,
            )
          : LayoutBuilder(
              builder: (context, tblConstraints) {
                return SingleChildScrollView(
                  scrollDirection: Axis.horizontal,
                  child: ConstrainedBox(
                    constraints: BoxConstraints(
                      minWidth: tblConstraints.maxWidth,
                    ),
                    child: DataTable(
                      headingRowHeight: 40,
                      dataRowMinHeight: 44,
                      dataRowMaxHeight: 52,
                      columns: const [
                        DataColumn(label: Text('业务订单号')),
                        DataColumn(label: Text('配送阶段 / 状态')),
                        DataColumn(label: Text('接单骑手')),
                        DataColumn(label: Text('骑手电话')),
                        DataColumn(label: Text('更新时间')),
                      ],
                      rows: [
                        for (final delivery in rows)
                          DataRow(
                            cells: [
                              DataCell(
                                Text(
                                  '${delivery['order_no'] ?? delivery['orderNo'] ?? delivery['id'] ?? '-'}',
                                  style: const TextStyle(
                                    fontFamily: 'monospace',
                                    fontWeight: FontWeight.w600,
                                  ),
                                ),
                              ),
                              DataCell(
                                V21Badge(
                                  '${delivery['dispatch_status'] ?? delivery['zsq_phase'] ?? '-'}',
                                  tone: V21Tone.info,
                                ),
                              ),
                              DataCell(
                                Text(
                                  '${delivery['zsq_rider_name'] ?? delivery['rider_name'] ?? '-'}',
                                ),
                              ),
                              DataCell(
                                Text(
                                  '${delivery['zsq_rider_phone'] ?? delivery['rider_phone'] ?? '-'}',
                                  style: const TextStyle(fontFamily: 'monospace'),
                                ),
                              ),
                              DataCell(
                                Text(
                                  '${delivery['updated_at'] ?? delivery['updatedAt'] ?? '-'}',
                                  style: TextStyle(
                                    fontSize: 12,
                                    color: context.v21Ink2,
                                  ),
                                ),
                              ),
                            ],
                          ),
                      ],
                    ),
                  ),
                );
              },
            ),
    );
  }
}
