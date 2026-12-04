import 'package:flutter/material.dart';

import '../../../core/admin_api_client.dart';
import '../data/saas_api.dart';
import 'saas_analysis.dart';
import 'saas_billing.dart';
import 'saas_people.dart';
import 'saas_reports.dart';
import 'saas_settings.dart';
import 'saas_widgets.dart';

enum _Area {
  analysis('数据与分析', Icons.insights_outlined),
  reports('日报周报', Icons.event_note_outlined),
  people('成员与角色', Icons.groups_outlined),
  billing('订阅账单', Icons.receipt_long_outlined),
  settings('租户设置', Icons.settings_outlined);

  const _Area(this.label, this.icon);
  final String label;
  final IconData icon;
}

class SaasWorkspace extends StatefulWidget {
  const SaasWorkspace({required this.api, super.key});

  final SaasApi api;

  @override
  State<SaasWorkspace> createState() => _SaasWorkspaceState();
}

class _SaasWorkspaceState extends State<SaasWorkspace>
    with SaasOperations<SaasWorkspace> {
  late Future<SaasRoster> roster = widget.api.roster();
  int? selectedTenantId;
  int? selectedStoreId;
  _Area area = _Area.analysis;
  final _openingKeys = <(String, String), String>{};
  final _checkoutKeys = <String, String>{};

  void _refresh() => setState(() => roster = widget.api.roster());

  Future<void> _openTenant() async {
    final result = await saasForm(
      context,
      '开通分析租户',
      const [
        SaasInput('tenant', '租户名称', maxLength: 80),
        SaasInput('store', '首家门店名称', maxLength: 80),
      ],
      description: '开通后你将成为租户所有者，并可导入首家门店的经营数据。',
      confirmLabel: '开通租户',
    );
    if (result == null || !mounted) return;
    final names = (result['tenant']!, result['store']!);
    await runOperation(() async {
      final response = await widget.api.post('/tenants', {
        'tenantName': names.$1,
        'storeName': names.$2,
      }, key: _openingKeys.putIfAbsent(names, saasRequestKey));
      final store = saasRow(response['store']);
      final tenantId = saasId(store['tenantId']);
      final storeId = saasId(store['id']);
      if (tenantId == null || storeId == null) {
        throw const ApiException('尚未收到开通确认，请使用原名称重试。');
      }
      _openingKeys.remove(names);
      if (mounted) {
        setState(() {
          selectedTenantId = tenantId;
          selectedStoreId = storeId;
          area = _Area.analysis;
        });
        _refresh();
      }
      return '已开通租户「${names.$1}」。';
    });
  }

  List<_Area> _areas(SaasTenant? tenant, SaasStore? store) => [
    if (store != null &&
        (tenant!.allows('ANALYTICS') || tenant.allows('IMPORT')))
      _Area.analysis,
    if (store != null && tenant!.allows('ANALYTICS')) _Area.reports,
    _Area.people,
    if (store != null && tenant!.owner) _Area.billing,
    if (tenant != null) _Area.settings,
  ];

  Widget _pane(
    _Area selected,
    SaasTenant? tenant,
    SaasStore? store,
    List<SaasStore> stores,
  ) {
    final scope =
        '${tenant?.id}:${tenant?.row['status']}:${tenant?.role}:${tenant?.row['permissions']}:';
    return switch (selected) {
      _Area.analysis => SaasAnalysisPane(
        widget.api,
        tenant!,
        store!,
        key: ValueKey('$scope${store.id}'),
      ),
      _Area.reports => SaasReportsPane(
        widget.api,
        tenant!,
        store!,
        key: ValueKey('$scope${store.id}'),
      ),
      _Area.people => SaasPeoplePane(
        widget.api,
        tenant,
        stores,
        _refresh,
        key: ValueKey(scope),
      ),
      _Area.billing => SaasBillingPane(
        widget.api,
        tenant!,
        store!,
        _checkoutKeys,
        key: ValueKey('$scope${store.id}'),
      ),
      _Area.settings => SaasSettingsPane(
        widget.api,
        tenant!,
        _refresh,
        key: ValueKey(scope),
      ),
    };
  }

  Widget _selectors(
    SaasRoster snapshot,
    SaasTenant? tenant,
    SaasStore? store,
    List<SaasStore> stores,
  ) => LayoutBuilder(
    builder: (context, box) {
      final width = box.maxWidth < 550 ? box.maxWidth : 242.0;
      return Wrap(
        spacing: 12,
        runSpacing: 10,
        crossAxisAlignment: WrapCrossAlignment.center,
        children: [
          if (tenant != null)
            SizedBox(
              width: width,
              child: DropdownButtonFormField<int>(
                key: ValueKey('tenant-${tenant.id}'),
                initialValue: tenant.id,
                isExpanded: true,
                decoration: const InputDecoration(labelText: '分析租户'),
                items: [
                  for (final item in snapshot.tenants)
                    DropdownMenuItem(
                      value: item.id,
                      child: Text(item.name, overflow: TextOverflow.ellipsis),
                    ),
                ],
                onChanged: (value) => setState(() {
                  selectedTenantId = value;
                  selectedStoreId = null;
                }),
              ),
            ),
          if (store != null)
            SizedBox(
              width: width,
              child: DropdownButtonFormField<int>(
                key: ValueKey('store-${store.id}'),
                initialValue: store.id,
                isExpanded: true,
                decoration: const InputDecoration(labelText: '分析门店'),
                items: [
                  for (final item in stores)
                    DropdownMenuItem(
                      value: item.id,
                      child: Text(item.name, overflow: TextOverflow.ellipsis),
                    ),
                ],
                onChanged: (value) => setState(() => selectedStoreId = value),
              ),
            ),
          if (tenant != null)
            Text(
              '${saasRoleLabels[tenant.role] ?? tenant.role} · ${saasStatus(tenant.row['status'])}',
            ),
          TextButton.icon(
            onPressed: busy ? null : _openTenant,
            icon: const Icon(Icons.add),
            label: const Text('开通租户'),
          ),
          IconButton(
            onPressed: busy ? null : _refresh,
            tooltip: '刷新租户与授权',
            icon: const Icon(Icons.refresh),
          ),
        ],
      );
    },
  );

  @override
  Widget build(BuildContext context) => FutureBuilder<SaasRoster>(
    future: roster,
    builder: (context, result) {
      if (result.connectionState != ConnectionState.done) {
        return const Center(
          child: CircularProgressIndicator(semanticsLabel: '加载租户与门店'),
        );
      }
      if (result.hasError || !result.hasData) {
        final error = result.error;
        return Center(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                error is ApiException ? error.message : '暂时无法加载分析租户。',
                textAlign: TextAlign.center,
              ),
              TextButton(onPressed: _refresh, child: const Text('重新加载')),
            ],
          ),
        );
      }
      final snapshot = result.data!;
      final tenant =
          snapshot.tenants
              .where((item) => item.id == selectedTenantId)
              .firstOrNull ??
          snapshot.tenants.firstOrNull;
      final stores = snapshot.stores
          .where((item) => item.tenantId == tenant?.id)
          .toList();
      final store =
          stores.where((item) => item.id == selectedStoreId).firstOrNull ??
          stores.firstOrNull;
      final areas = _areas(tenant, store);
      final visible = areas.contains(area) ? area : areas.first;
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _selectors(snapshot, tenant, store, stores),
          operationStatus(context),
          if (tenant == null)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 8),
              child: Text('还没有可用的分析租户。可以开通租户，或在「成员与角色」接受邀请。'),
            )
          else if (stores.isEmpty && tenant.active)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 8),
              child: Text('当前账号尚未获授权访问此租户的门店。'),
            ),
          const SizedBox(height: 8),
          saasActions([
            for (final item in areas)
              ChoiceChip(
                label: Text(item.label),
                avatar: Icon(item.icon, size: 17),
                selected: visible == item,
                onSelected: (_) => setState(() => area = item),
              ),
          ]),
          const SizedBox(height: 12),
          Expanded(child: _pane(visible, tenant, store, stores)),
        ],
      );
    },
  );
}
