import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import '../cashier_payment/data/real_cashier_payment_repository.dart';
import '../cashier_settings/data/real_cashier_settings_repository.dart';
import '../cashier_settings/presentation/cashier_settings_detail_pages.dart';
import '../cashier_settings/presentation/cashier_settings_shared.dart';
import '../kds_local/presentation/kds_devices_page.dart';
import '../realtime/data/realtime_repository.dart';
import '../realtime/presentation/realtime_page.dart';
import 'admin_v21_theme.dart';

/// 9. 门店与后厨（L2：店铺资料 / KDS 后厨与设备 / 打印设备与模板 / 通知与版本发布 / 营业规则与审计）
/// 全宽无边框约束重构版：所有 L2/L3 导航条与业务画布左右 100% 铺满。
class V21StoreKitchenPage extends StatefulWidget {
  const V21StoreKitchenPage({
    super.key,
    required this.appState,
    required this.client,
  });

  final AppState appState;
  final AdminApiClient client;

  @override
  State<V21StoreKitchenPage> createState() => _V21StoreKitchenPageState();
}

class _V21StoreKitchenPageState extends State<V21StoreKitchenPage> {
  int _tab = 0;
  int _kdsSubTab = 0;
  int _notifVersionSubTab = 0;

  bool _loadingRules = false;
  bool _autoAccept = false;
  List<Map<String, dynamic>> _testDataLogs = const [];

  Future<void> _loadRules() async {
    setState(() => _loadingRules = true);
    try {
      final autoRaw = await widget.client.get(orderAutoAcceptGetEndpoint);
      final tdRaw = await widget.client.get(adminTestDataLogsEndpoint);
      if (!mounted) return;
      final am = v21Map(autoRaw);
      final ad = am['data'] is Map ? v21Map(am['data']) : am;
      setState(() {
        _autoAccept = v21Bool(ad['enabled'] ?? ad['autoAccept']);
        _testDataLogs = v21List(tdRaw);
        _loadingRules = false;
      });
    } catch (_) {
      if (!mounted) return;
      setState(() => _loadingRules = false);
    }
  }

  Future<void> _toggleAutoAccept(bool next) async {
    try {
      final raw = await widget.client.post(
        orderAutoAcceptSaveEndpoint,
        body: {'enabled': next},
      );
      if (!mounted) return;
      final resMap = v21Map(raw);
      final dataMap = resMap['data'] is Map ? v21Map(resMap['data']) : resMap;
      if (v21Bool(dataMap['deprecated'])) {
        final tip = v21Str(
          dataMap['msg'] ?? resMap['msg'],
          '自动接单开关已废弃，当前以门店营业状态为准',
        );
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(tip)),
        );
        return;
      }
      setState(() => _autoAccept = next);
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(next ? '已开启自动接单' : '已关闭自动接单')),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('保存失败：$e')),
      );
    }
  }

  SettingsDetailPage _buildEmbeddedSettingsDetail({
    required String keyPrefix,
    required SettingsDestination destination,
  }) {
    return SettingsDetailPage(
      key: ValueKey('$keyPrefix-${widget.appState.currentShopId}'),
      destination: destination,
      showBack: false,
      repository: RealCashierSettingsRepository(widget.client),
      paymentRepository: RealCashierPaymentRepository(widget.client),
      storeName: widget.appState.currentShop?.name ?? '',
      onBack: () {},
      client: widget.client,
      permissions: widget.appState.permissions,
      isSuperAdmin: widget.appState.isSuperAdmin,
      currentShopId: widget.appState.currentShopId,
    );
  }

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        V21L2TabBar(
          tabs: const [
            '店铺资料',
            'KDS 后厨与设备',
            '打印设备与模板',
            '通知与版本发布',
            '营业规则与审计',
          ],
          selectedIndex: _tab,
          onSelect: (idx) {
            setState(() => _tab = idx);
            if (idx == 4 && _testDataLogs.isEmpty && !_loadingRules) {
              _loadRules();
            }
          },
        ),
        Expanded(
          child: SizedBox.expand(
            child: switch (_tab) {
              0 => _buildEmbeddedSettingsDetail(
                  keyPrefix: 'v21-store',
                  destination: SettingsDestination.store,
                ),
              1 => _buildKdsTab(context),
              2 => _buildPrintingTab(context),
              3 => _buildNotifVersionTab(context),
              _ => _buildRulesAuditTab(context),
            },
          ),
        ),
      ],
    );
  }

  Widget _buildKdsTab(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _V21FullWidthSubBar(
          tabs: const [
            (icon: Icons.monitor_heart_outlined, label: 'KDS 实时出餐监控'),
            (icon: Icons.tv_rounded, label: 'KDS 设备与档口绑定'),
          ],
          selectedIndex: _kdsSubTab,
          onSelect: (index) => setState(() => _kdsSubTab = index),
          trailing: const Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              V21Badge('云端主权威 · 断网容灾代理', tone: V21Tone.info),
            ],
          ),
        ),
        Expanded(
          child: SizedBox.expand(
            child: _kdsSubTab == 0
                ? RealtimePage(
                    key: ValueKey('v21-rt-${widget.appState.currentShopId}'),
                    appState: widget.appState,
                    repository: RealtimeRepository(widget.client),
                  )
                : Padding(
                    padding: const EdgeInsets.fromLTRB(20, 16, 20, 20),
                    child: KdsDevicesPage(
                      key: ValueKey('v21-kds-${widget.appState.currentShopId}'),
                      appState: widget.appState,
                      client: widget.client,
                    ),
                  ),
          ),
        ),
      ],
    );
  }

  Widget _buildPrintingTab(BuildContext context) {
    return _buildEmbeddedSettingsDetail(
      keyPrefix: 'v21-printer',
      destination: SettingsDestination.printer,
    );
  }

  Widget _buildNotifVersionTab(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _V21FullWidthSubBar(
          tabs: const [
            (icon: Icons.notifications_active_outlined, label: '通知推送配置'),
            (icon: Icons.system_update_alt_rounded, label: '客户端版本发布'),
          ],
          selectedIndex: _notifVersionSubTab,
          onSelect: (index) => setState(() => _notifVersionSubTab = index),
        ),
        Expanded(
          child: SizedBox.expand(
            child: _notifVersionSubTab == 0
                ? _buildEmbeddedSettingsDetail(
                    keyPrefix: 'v21-notif',
                    destination: SettingsDestination.notification,
                  )
                : _buildEmbeddedSettingsDetail(
                    keyPrefix: 'v21-ver',
                    destination: SettingsDestination.version,
                  ),
          ),
        ),
      ],
    );
  }

  Widget _buildRulesAuditTab(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          width: double.infinity,
          padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 10),
          decoration: BoxDecoration(
            color: context.v21Surface,
            border: Border(bottom: BorderSide(color: context.v21Border)),
          ),
          child: Wrap(
            alignment: WrapAlignment.spaceBetween,
            crossAxisAlignment: WrapCrossAlignment.center,
            spacing: 16,
            runSpacing: 8,
            children: [
              Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(
                    Icons.rule_folder_outlined,
                    size: 18,
                    color: context.v21Primary,
                  ),
                  const SizedBox(width: 8),
                  Text(
                    '营业自动化规则与测试数据隔离',
                    style: TextStyle(
                      fontSize: 13.5,
                      fontWeight: FontWeight.w700,
                      color: context.v21Ink,
                    ),
                  ),
                  const SizedBox(width: 10),
                  V21Badge(
                    '测试数据隔离审计：${_testDataLogs.length} 条',
                    tone: _testDataLogs.isEmpty ? V21Tone.neutral : V21Tone.info,
                  ),
                ],
              ),
              Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(
                    '外卖/扫码自动接单',
                    style: TextStyle(
                      fontSize: 12.5,
                      fontWeight: FontWeight.w600,
                      color: context.v21Ink2,
                    ),
                  ),
                  const SizedBox(width: 6),
                  Switch(
                    key: const Key('v21-rules-auto-accept-switch'),
                    value: _autoAccept,
                    onChanged: _loadingRules ? null : _toggleAutoAccept,
                  ),
                  const SizedBox(width: 8),
                  OutlinedButton.icon(
                    onPressed: _loadingRules ? null : _loadRules,
                    icon: _loadingRules
                        ? const SizedBox(
                            width: 13,
                            height: 13,
                            child: CircularProgressIndicator(strokeWidth: 2),
                          )
                        : const Icon(Icons.refresh_rounded, size: 15),
                    label: const Text('同步规则', style: TextStyle(fontSize: 12)),
                  ),
                ],
              ),
            ],
          ),
        ),
        Expanded(
          child: SizedBox.expand(
            child: _buildEmbeddedSettingsDetail(
              keyPrefix: 'v21-log',
              destination: SettingsDestination.log,
            ),
          ),
        ),
      ],
    );
  }
}

class _V21FullWidthSubBar extends StatelessWidget {
  const _V21FullWidthSubBar({
    required this.tabs,
    required this.selectedIndex,
    required this.onSelect,
    this.trailing,
  });

  final List<({IconData icon, String label})> tabs;
  final int selectedIndex;
  final ValueChanged<int> onSelect;
  final Widget? trailing;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
      decoration: BoxDecoration(
        color: context.v21Surface,
        border: Border(bottom: BorderSide(color: context.v21Border)),
      ),
      child: Row(
        children: [
          Expanded(
            child: SingleChildScrollView(
              scrollDirection: Axis.horizontal,
              child: Row(
                children: [
                  for (var i = 0; i < tabs.length; i++) ...[
                    _buildItem(context, i),
                    if (i < tabs.length - 1) const SizedBox(width: 8),
                  ],
                ],
              ),
            ),
          ),
          if (trailing != null) ...[
            const SizedBox(width: 12),
            trailing!,
          ],
        ],
      ),
    );
  }

  Widget _buildItem(BuildContext context, int index) {
    final active = index == selectedIndex;
    final tab = tabs[index];
    return Material(
      color: active ? context.v21AccentBg : Colors.transparent,
      borderRadius: BorderRadius.circular(8),
      child: InkWell(
        borderRadius: BorderRadius.circular(8),
        onTap: () => onSelect(index),
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 7),
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(8),
            border: Border.all(
              color: active
                  ? context.v21Accent.withValues(alpha: 0.35)
                  : Colors.transparent,
            ),
          ),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(
                tab.icon,
                size: 16,
                color: active ? context.v21Accent : context.v21Ink2,
              ),
              const SizedBox(width: 6),
              Text(
                tab.label,
                style: TextStyle(
                  fontSize: 13,
                  fontWeight: active ? FontWeight.w700 : FontWeight.w500,
                  color: active ? context.v21Accent : context.v21Ink2,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
