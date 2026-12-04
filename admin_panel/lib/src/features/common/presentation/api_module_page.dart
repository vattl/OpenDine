import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../../core/admin_api_client.dart';
import '../../../core/api_contract.dart';
import '../../../core/app_state.dart';
import '../../../core/formatters.dart';

class ApiModuleAction {
  const ApiModuleAction({
    required this.label,
    required this.endpoint,
    this.defaultBody = const {},
    this.defaultQuery = const {},
  });

  final String label;
  final AdminEndpoint endpoint;
  final Map<String, Object?> defaultBody;
  final Map<String, Object?> defaultQuery;
}

class ApiModulePage extends StatefulWidget {
  const ApiModulePage({
    super.key,
    required this.title,
    required this.description,
    required this.appState,
    required this.client,
    required this.actions,
  }) : currentShopId = null,
       storeName = null;

  const ApiModulePage.scoped({
    super.key,
    required this.title,
    required this.description,
    required this.currentShopId,
    required this.storeName,
    required this.client,
    required this.actions,
  }) : appState = null;

  final String title;
  final String description;
  final AppState? appState;
  final int? currentShopId;
  final String? storeName;
  final AdminApiClient client;
  final List<ApiModuleAction> actions;

  int? get effectiveShopId => appState?.currentShopId ?? currentShopId;

  String get effectiveStoreName =>
      appState?.currentShop?.name ?? storeName ?? '未选择门店';

  @override
  State<ApiModulePage> createState() => _ApiModulePageState();
}

class _ApiModulePageState extends State<ApiModulePage> {
  final keywordController = TextEditingController();
  final pageController = TextEditingController(text: '1');
  final sizeController = TextEditingController(text: '20');
  late ApiModuleAction selected = widget.actions.first;
  late final queryController = TextEditingController(
    text: _pretty(selected.defaultQuery),
  );
  late final bodyController = TextEditingController(
    text: _pretty(selected.defaultBody),
  );

  Object? data;
  bool loading = false;
  String? error;
  bool showAdvanced = false;
  String viewMode = 'TABLE'; // 'TABLE' | 'CARD'

  @override
  void initState() {
    super.initState();
    _applyQuickFilters();
    _load();
  }

  @override
  void didUpdateWidget(covariant ApiModulePage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.effectiveShopId != widget.effectiveShopId) {
      _load();
    }
  }

  @override
  void dispose() {
    keywordController.dispose();
    pageController.dispose();
    sizeController.dispose();
    queryController.dispose();
    bodyController.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    final shopId = widget.effectiveShopId;
    setState(() {
      loading = true;
      error = null;
    });
    try {
      final scoped = widget.client.copyWith(shopId: shopId);
      final query = _decodeObject(queryController.text);
      final body = _decodeObject(bodyController.text);
      final resolved = _resolveEndpoint(selected.endpoint, query, body);
      final result = await scoped.request(resolved, query: query, body: body);
      if (mounted) setState(() => data = result);
    } catch (e) {
      if (mounted) setState(() => error = '$e');
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  void _select(ApiModuleAction action) {
    setState(() {
      selected = action;
      queryController.text = _pretty(action.defaultQuery);
      bodyController.text = _pretty(action.defaultBody);
      pageController.text = '1';
      sizeController.text =
          '${action.endpoint.pageSizeLimit == null ? 20 : 20}';
      keywordController.clear();
      data = null;
      error = null;
    });
    _applyQuickFilters();
    _load();
  }

  void _applyQuickFilters() {
    final query = _decodeObject(queryController.text);
    final body = _decodeObject(bodyController.text);
    final target = selected.endpoint.method == 'GET' ? query : body;
    final keyword = keywordController.text.trim();

    if (selected.endpoint.pageSizeLimit != null) {
      final page = int.tryParse(pageController.text.trim()) ?? 1;
      final rawSize = int.tryParse(sizeController.text.trim()) ?? 20;
      final limit = selected.endpoint.pageSizeLimit ?? 100;
      final pageSize = rawSize > limit ? limit : rawSize;
      target['pageNum'] = page < 1 ? 1 : page;
      target['pageSize'] = pageSize < 1 ? 20 : pageSize;
    }
    if (keyword.isEmpty) {
      target.remove('keyword');
      target.remove('query');
      target.remove('name');
    } else {
      target['keyword'] = keyword;
      target['query'] = keyword;
    }

    queryController.text = _pretty(query);
    bodyController.text = _pretty(body);
  }

  void _quickSearch() {
    pageController.text = '1';
    _applyQuickFilters();
    _load();
  }

  void _turnPage(int delta) {
    final current = int.tryParse(pageController.text.trim()) ?? 1;
    final next = current + delta;
    if (next < 1) return;
    pageController.text = '$next';
    _applyQuickFilters();
    _load();
  }

  Future<void> _copyResponse() async {
    await Clipboard.setData(ClipboardData(text: _prettyObject(data)));
    if (!mounted) return;
    ScaffoldMessenger.of(
      context,
    ).showSnackBar(const SnackBar(content: Text('已复制响应 JSON 数据')));
  }

  void _fillQuery(Map<String, Object?> row) {
    final id =
        row['id'] ?? row['orderId'] ?? row['order_id'] ?? row['order_no'];
    final next = <String, Object?>{
      if (id != null) 'id': id,
      if (row['order_no'] != null) 'order_no': row['order_no'],
      if (row['openid'] != null) 'openid': row['openid'],
    };
    setState(() {
      queryController.text = _pretty(next);
      showAdvanced = true;
    });
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('已将行关联键填入 Query 参数并展开高级面板')),
    );
  }

  void _fillBody(Map<String, Object?> row) {
    setState(() {
      bodyController.text = _pretty(row);
      showAdvanced = true;
    });
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('已将整行数据填入 Body 参数并展开高级面板')),
    );
  }

  int? get _extractedTotal {
    if (data is Map) {
      final map = data as Map;
      final raw = map['total'] ?? map['totalCount'] ?? map['count'];
      if (raw is num) return raw.toInt();
    }
    return null;
  }

  @override
  Widget build(BuildContext context) {
    final rows = objectList(data);
    final total = _extractedTotal;
    final isMutation = selected.endpoint.method != 'GET';

    return RefreshIndicator(
      onRefresh: _load,
      child: ListView(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
        physics: const AlwaysScrollableScrollPhysics(),
        children: [
          _ModuleHero(
            title: widget.title,
            description: widget.description,
            endpoint: selected.endpoint,
            shopName: widget.effectiveStoreName,
            rowCount: rows.length,
            totalCount: total,
            loading: loading,
            showAdvanced: showAdvanced,
            viewMode: viewMode,
            onToggleAdvanced: () => setState(() => showAdvanced = !showAdvanced),
            onToggleViewMode: (mode) => setState(() => viewMode = mode),
            onRefresh: _load,
          ),
          const SizedBox(height: 12),
          // Action selector bar
          Card(
            elevation: 0,
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(12),
              side: BorderSide(color: Colors.grey.shade200),
            ),
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    children: [
                      for (final action in widget.actions)
                        _ActionChip(
                          action: action,
                          isSelected: selected == action,
                          onSelected: () => _select(action),
                        ),
                    ],
                  ),
                  const SizedBox(height: 14),
                  _QuickToolbar(
                    keywordController: keywordController,
                    pageController: pageController,
                    sizeController: sizeController,
                    onSearch: _quickSearch,
                    onRefresh: _load,
                    onPrevious: loading ? null : () => _turnPage(-1),
                    onNext: loading ? null : () => _turnPage(1),
                    showAdvanced: showAdvanced,
                    onToggleAdvanced: () => setState(() => showAdvanced = !showAdvanced),
                  ),
                ],
              ),
            ),
          ),
          if (isMutation && !showAdvanced) ...[
            const SizedBox(height: 12),
            _QuickMutationCard(
              action: selected,
              loading: loading,
              bodyController: bodyController,
              onSubmit: _load,
              onOpenAdvanced: () => setState(() => showAdvanced = true),
            ),
          ],
          if (showAdvanced) ...[
            const SizedBox(height: 12),
            _AdvancedParamsCard(
              queryController: queryController,
              bodyController: bodyController,
              loading: loading,
              hasData: data != null,
              error: error,
              onExecute: _load,
              onCopyResponse: _copyResponse,
            ),
          ],
          if (error != null && !showAdvanced) ...[
            const SizedBox(height: 12),
            Card(
              color: const Color(0xfffef2f2),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(10),
                side: const BorderSide(color: Color(0xfffecaca)),
              ),
              child: Padding(
                padding: const EdgeInsets.all(14),
                child: Row(
                  children: [
                    const Icon(Icons.error_outline, color: Color(0xffdc2626)),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Text(
                        '请求异常：$error',
                        style: const TextStyle(
                          color: Color(0xffb91c1c),
                          fontSize: 13,
                        ),
                      ),
                    ),
                    TextButton(onPressed: _load, child: const Text('重试')),
                  ],
                ),
              ),
            ),
          ],
          const SizedBox(height: 12),
          _ResultView(
            data: data,
            loading: loading,
            viewMode: viewMode,
            onFillQuery: _fillQuery,
            onFillBody: _fillBody,
            onRefresh: _load,
          ),
          const SizedBox(height: 32),
        ],
      ),
    );
  }
}

AdminEndpoint _resolveEndpoint(
  AdminEndpoint endpoint,
  Map<String, Object?> query,
  Map<String, Object?> body,
) {
  var path = endpoint.path;
  final matches = RegExp(r'\{([^}]+)\}').allMatches(path).toList();
  for (final match in matches) {
    final key = match.group(1)!;
    final value = query.remove(key) ?? body.remove(key);
    if (value == null || '$value'.trim().isEmpty) {
      throw FormatException('请在 Query 或 Body 中提供路径参数 $key');
    }
    path = path.replaceAll('{$key}', Uri.encodeComponent('$value'));
  }
  return AdminEndpoint(
    method: endpoint.method,
    path: path,
    permissionCode: endpoint.permissionCode,
    attachShopHeader: endpoint.attachShopHeader,
    pageSizeLimit: endpoint.pageSizeLimit,
    preserveEmptyStrings: endpoint.preserveEmptyStrings,
    preserveEmptyCollections: endpoint.preserveEmptyCollections,
  );
}

class _ModuleHero extends StatelessWidget {
  const _ModuleHero({
    required this.title,
    required this.description,
    required this.endpoint,
    required this.shopName,
    required this.rowCount,
    required this.totalCount,
    required this.loading,
    required this.showAdvanced,
    required this.viewMode,
    required this.onToggleAdvanced,
    required this.onToggleViewMode,
    required this.onRefresh,
  });

  final String title;
  final String description;
  final AdminEndpoint endpoint;
  final String shopName;
  final int rowCount;
  final int? totalCount;
  final bool loading;
  final bool showAdvanced;
  final String viewMode;
  final VoidCallback onToggleAdvanced;
  final ValueChanged<String> onToggleViewMode;
  final VoidCallback onRefresh;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(20),
      decoration: BoxDecoration(
        gradient: const LinearGradient(
          colors: [Color(0xff0f172a), Color(0xff1e293b)],
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
        ),
        borderRadius: BorderRadius.circular(16),
        boxShadow: [
          BoxShadow(
            color: Colors.black.withValues(alpha: 0.12),
            blurRadius: 10,
            offset: const Offset(0, 4),
          ),
        ],
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 8,
                            vertical: 3,
                          ),
                          decoration: BoxDecoration(
                            color: const Color(0xffea580c),
                            borderRadius: BorderRadius.circular(6),
                          ),
                          child: const Text(
                            '管理后台',
                            style: TextStyle(
                              color: Colors.white,
                              fontSize: 11,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        Text(
                          title,
                          style: Theme.of(context).textTheme.headlineSmall
                              ?.copyWith(
                                color: Colors.white,
                                fontWeight: FontWeight.w800,
                              ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 6),
                    Text(
                      description,
                      style: const TextStyle(
                        color: Color(0xff94a3b8),
                        fontSize: 13,
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(width: 12),
              Wrap(
                spacing: 8,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  // View mode switcher (Table / Card)
                  Container(
                    decoration: BoxDecoration(
                      color: Colors.white.withValues(alpha: 0.08),
                      borderRadius: BorderRadius.circular(8),
                    ),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        IconButton(
                          icon: const Icon(Icons.table_chart_outlined, size: 18),
                          tooltip: '表格列表视图',
                          color: viewMode == 'TABLE'
                              ? const Color(0xff38bdf8)
                              : Colors.white60,
                          onPressed: () => onToggleViewMode('TABLE'),
                        ),
                        IconButton(
                          icon: const Icon(Icons.grid_view_outlined, size: 18),
                          tooltip: '卡片网格视图',
                          color: viewMode == 'CARD'
                              ? const Color(0xff38bdf8)
                              : Colors.white60,
                          onPressed: () => onToggleViewMode('CARD'),
                        ),
                      ],
                    ),
                  ),
                  OutlinedButton.icon(
                    onPressed: onToggleAdvanced,
                    icon: Icon(
                      showAdvanced ? Icons.code_off : Icons.code,
                      size: 16,
                      color: showAdvanced
                          ? const Color(0xffffd166)
                          : Colors.white70,
                    ),
                    label: Text(
                      showAdvanced ? '业务视图' : '调试/JSON',
                      style: TextStyle(
                        fontSize: 12,
                        color: showAdvanced
                            ? const Color(0xffffd166)
                            : Colors.white70,
                      ),
                    ),
                    style: OutlinedButton.styleFrom(
                      side: BorderSide(
                        color: showAdvanced
                            ? const Color(0xffffd166)
                            : Colors.white24,
                      ),
                      padding: const EdgeInsets.symmetric(
                        horizontal: 10,
                        vertical: 8,
                      ),
                    ),
                  ),
                  IconButton.filled(
                    onPressed: loading ? null : onRefresh,
                    icon: loading
                        ? const SizedBox(
                            width: 16,
                            height: 16,
                            child: CircularProgressIndicator(
                              strokeWidth: 2,
                              color: Colors.white,
                            ),
                          )
                        : const Icon(Icons.refresh, size: 18),
                    tooltip: '刷新数据',
                    style: IconButton.styleFrom(
                      backgroundColor: const Color(0xffea580c),
                    ),
                  ),
                ],
              ),
            ],
          ),
          const SizedBox(height: 16),
          Wrap(
            spacing: 10,
            runSpacing: 10,
            children: [
              _HeroChip(
                icon: Icons.storefront_outlined,
                label: '当前门店',
                value: shopName,
              ),
              _HeroChip(
                icon: Icons.format_list_numbered,
                label: '本次载入',
                value: '$rowCount 条',
              ),
              if (totalCount != null)
                _HeroChip(
                  icon: Icons.analytics_outlined,
                  label: '数据总数',
                  value: '$totalCount 条',
                ),
              _HeroChip(
                icon: Icons.verified_user_outlined,
                label: '权限代码',
                value: endpoint.permissionCode,
              ),
              _HeroChip(
                icon: Icons.http,
                label: '接口协议',
                value: '${endpoint.method} ${endpoint.path}',
              ),
            ],
          ),
        ],
      ),
    );
  }
}

class _HeroChip extends StatelessWidget {
  const _HeroChip({
    required this.icon,
    required this.label,
    required this.value,
  });

  final IconData icon;
  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      decoration: BoxDecoration(
        color: Colors.white.withValues(alpha: 0.06),
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: Colors.white.withValues(alpha: 0.12)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, size: 14, color: const Color(0xff94a3b8)),
          const SizedBox(width: 6),
          Text(
            '$label: ',
            style: const TextStyle(color: Color(0xff94a3b8), fontSize: 12),
          ),
          ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 220),
            child: Text(
              value,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(
                color: Colors.white,
                fontWeight: FontWeight.w600,
                fontSize: 12,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _ActionChip extends StatelessWidget {
  const _ActionChip({
    required this.action,
    required this.isSelected,
    required this.onSelected,
  });

  final ApiModuleAction action;
  final bool isSelected;
  final VoidCallback onSelected;

  @override
  Widget build(BuildContext context) {
    final isGet = action.endpoint.method == 'GET';
    final accentColor = isGet ? const Color(0xff0284c7) : const Color(0xffea580c);

    return InkWell(
      onTap: onSelected,
      borderRadius: BorderRadius.circular(8),
      child: AnimatedContainer(
        duration: const Duration(milliseconds: 180),
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 7),
        decoration: BoxDecoration(
          color: isSelected
              ? accentColor.withValues(alpha: 0.12)
              : Colors.grey.shade50,
          borderRadius: BorderRadius.circular(8),
          border: Border.all(
            color: isSelected ? accentColor : Colors.grey.shade300,
            width: isSelected ? 1.5 : 1.0,
          ),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 5, vertical: 1),
              decoration: BoxDecoration(
                color: isSelected ? accentColor : Colors.grey.shade200,
                borderRadius: BorderRadius.circular(4),
              ),
              child: Text(
                isGet ? '查' : '改',
                style: TextStyle(
                  fontSize: 10,
                  fontWeight: FontWeight.bold,
                  color: isSelected ? Colors.white : Colors.grey.shade700,
                ),
              ),
            ),
            const SizedBox(width: 6),
            Text(
              action.label,
              style: TextStyle(
                fontSize: 13,
                fontWeight: isSelected ? FontWeight.bold : FontWeight.normal,
                color: isSelected ? accentColor : Colors.grey.shade800,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _QuickToolbar extends StatelessWidget {
  const _QuickToolbar({
    required this.keywordController,
    required this.pageController,
    required this.sizeController,
    required this.onSearch,
    required this.onRefresh,
    required this.onPrevious,
    required this.onNext,
    required this.showAdvanced,
    required this.onToggleAdvanced,
  });

  final TextEditingController keywordController;
  final TextEditingController pageController;
  final TextEditingController sizeController;
  final VoidCallback onSearch;
  final VoidCallback onRefresh;
  final VoidCallback? onPrevious;
  final VoidCallback? onNext;
  final bool showAdvanced;
  final VoidCallback onToggleAdvanced;

  @override
  Widget build(BuildContext context) {
    return Wrap(
      spacing: 10,
      runSpacing: 10,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [
        SizedBox(
          width: 260,
          child: TextField(
            controller: keywordController,
            textInputAction: TextInputAction.search,
            onSubmitted: (_) => onSearch(),
            decoration: InputDecoration(
              isDense: true,
              labelText: '关键词检索',
              hintText: '输入名称/编码/单号',
              prefixIcon: const Icon(Icons.search, size: 20),
              suffixIcon: keywordController.text.isNotEmpty
                  ? IconButton(
                      icon: const Icon(Icons.clear, size: 16),
                      onPressed: () {
                        keywordController.clear();
                        onSearch();
                      },
                    )
                  : null,
            ),
          ),
        ),
        SizedBox(
          width: 80,
          child: TextField(
            controller: pageController,
            keyboardType: TextInputType.number,
            decoration: const InputDecoration(isDense: true, labelText: '页码'),
          ),
        ),
        SizedBox(
          width: 80,
          child: TextField(
            controller: sizeController,
            keyboardType: TextInputType.number,
            decoration: const InputDecoration(isDense: true, labelText: '每页'),
          ),
        ),
        FilledButton.icon(
          onPressed: onSearch,
          icon: const Icon(Icons.search, size: 16),
          label: const Text('查询'),
          style: FilledButton.styleFrom(
            backgroundColor: const Color(0xff0f172a),
          ),
        ),
        OutlinedButton.icon(
          onPressed: onRefresh,
          icon: const Icon(Icons.refresh, size: 16),
          label: const Text('刷新'),
        ),
        IconButton.outlined(
          onPressed: onPrevious,
          tooltip: '上一页',
          icon: const Icon(Icons.chevron_left, size: 18),
        ),
        IconButton.filled(
          onPressed: onNext,
          tooltip: '下一页',
          icon: const Icon(Icons.chevron_right, size: 18),
        ),
      ],
    );
  }
}

class _QuickMutationCard extends StatelessWidget {
  const _QuickMutationCard({
    required this.action,
    required this.loading,
    required this.bodyController,
    required this.onSubmit,
    required this.onOpenAdvanced,
  });

  final ApiModuleAction action;
  final bool loading;
  final TextEditingController bodyController;
  final VoidCallback onSubmit;
  final VoidCallback onOpenAdvanced;

  @override
  Widget build(BuildContext context) {
    return Card(
      elevation: 0,
      color: const Color(0xfffff7ed),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(12),
        side: const BorderSide(color: Color(0xffffedd5)),
      ),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Icon(Icons.bolt, color: Color(0xffea580c), size: 20),
                const SizedBox(width: 8),
                Text(
                  '操作提交 · 【${action.label}】',
                  style: const TextStyle(
                    fontWeight: FontWeight.bold,
                    fontSize: 15,
                    color: Color(0xff9a3412),
                  ),
                ),
                const Spacer(),
                TextButton.icon(
                  onPressed: onOpenAdvanced,
                  icon: const Icon(Icons.edit_note, size: 16),
                  label: const Text('编辑完整 JSON 参数'),
                ),
              ],
            ),
            const SizedBox(height: 8),
            const Text(
              '当前操作为变更/提交接口。可直接使用预设参数快速执行，或展开高级模式精确配置入参。',
              style: TextStyle(fontSize: 12, color: Color(0xffc2410c)),
            ),
            const SizedBox(height: 12),
            Wrap(
              spacing: 12,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                FilledButton.icon(
                  onPressed: loading ? null : onSubmit,
                  icon: loading
                      ? const SizedBox(
                          width: 14,
                          height: 14,
                          child: CircularProgressIndicator(
                            strokeWidth: 2,
                            color: Colors.white,
                          ),
                        )
                      : const Icon(Icons.send_rounded, size: 16),
                  label: Text('执行提交【${action.label}】'),
                  style: FilledButton.styleFrom(
                    backgroundColor: const Color(0xffea580c),
                  ),
                ),
                OutlinedButton.icon(
                  onPressed: onOpenAdvanced,
                  icon: const Icon(Icons.settings_outlined, size: 16),
                  label: const Text('配置参数'),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _AdvancedParamsCard extends StatelessWidget {
  const _AdvancedParamsCard({
    required this.queryController,
    required this.bodyController,
    required this.loading,
    required this.hasData,
    required this.error,
    required this.onExecute,
    required this.onCopyResponse,
  });

  final TextEditingController queryController;
  final TextEditingController bodyController;
  final bool loading;
  final bool hasData;
  final String? error;
  final VoidCallback onExecute;
  final VoidCallback onCopyResponse;

  @override
  Widget build(BuildContext context) {
    return Card(
      elevation: 0,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(12),
        side: BorderSide(color: Colors.grey.shade300),
      ),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Icon(Icons.tune, size: 18),
                const SizedBox(width: 8),
                Text('高级请求参数 (JSON 模式)', style: Theme.of(context).textTheme.titleMedium),
                const Spacer(),
                Text(
                  '支持直接按 Spring Boot 接口规格修改入参',
                  style: TextStyle(fontSize: 12, color: Colors.grey.shade600),
                ),
              ],
            ),
            const SizedBox(height: 12),
            Wrap(
              spacing: 16,
              runSpacing: 12,
              children: [
                SizedBox(
                  width: 360,
                  child: TextField(
                    controller: queryController,
                    minLines: 4,
                    maxLines: 8,
                    style: const TextStyle(fontFamily: 'monospace', fontSize: 13),
                    decoration: const InputDecoration(
                      labelText: 'Query JSON (URL 参数)',
                      helperText: 'GET 列表与查询入参',
                    ),
                  ),
                ),
                SizedBox(
                  width: 460,
                  child: TextField(
                    controller: bodyController,
                    minLines: 4,
                    maxLines: 8,
                    style: const TextStyle(fontFamily: 'monospace', fontSize: 13),
                    decoration: const InputDecoration(
                      labelText: 'Body JSON (请求体)',
                      helperText: 'POST / PUT 操作请求入参',
                    ),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 14),
            Wrap(
              spacing: 10,
              runSpacing: 10,
              children: [
                FilledButton.icon(
                  onPressed: loading ? null : onExecute,
                  icon: loading
                      ? const SizedBox(
                          width: 16,
                          height: 16,
                          child: CircularProgressIndicator(
                            strokeWidth: 2,
                            color: Colors.white,
                          ),
                        )
                      : const Icon(Icons.cloud_sync_outlined),
                  label: const Text('发送接口请求'),
                ),
                OutlinedButton.icon(
                  onPressed: hasData ? onCopyResponse : null,
                  icon: const Icon(Icons.content_copy_outlined),
                  label: const Text('复制响应 JSON'),
                ),
              ],
            ),
            if (error != null) ...[
              const SizedBox(height: 12),
              SelectableText(
                error!,
                style: TextStyle(color: Theme.of(context).colorScheme.error),
              ),
            ],
          ],
        ),
      ),
    );
  }
}

class _ResultView extends StatelessWidget {
  const _ResultView({
    required this.data,
    required this.loading,
    required this.viewMode,
    required this.onFillQuery,
    required this.onFillBody,
    required this.onRefresh,
  });

  final Object? data;
  final bool loading;
  final String viewMode;
  final ValueChanged<Map<String, Object?>> onFillQuery;
  final ValueChanged<Map<String, Object?>> onFillBody;
  final VoidCallback onRefresh;

  @override
  Widget build(BuildContext context) {
    if (loading && data == null) {
      return Card(
        elevation: 0,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(12),
          side: BorderSide(color: Colors.grey.shade200),
        ),
        child: const Padding(
          padding: EdgeInsets.all(48),
          child: Center(
            child: Column(
              children: [
                CircularProgressIndicator(),
                SizedBox(height: 16),
                Text('正在拉取数据...', style: TextStyle(color: Colors.grey)),
              ],
            ),
          ),
        ),
      );
    }

    if (data == null) {
      return Card(
        elevation: 0,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(12),
          side: BorderSide(color: Colors.grey.shade200),
        ),
        child: Padding(
          padding: const EdgeInsets.all(40),
          child: Center(
            child: Column(
              children: [
                Icon(Icons.inbox_outlined, size: 48, color: Colors.grey.shade400),
                const SizedBox(height: 12),
                Text(
                  '暂无数据，请点击刷新或执行查询',
                  style: TextStyle(color: Colors.grey.shade600, fontSize: 14),
                ),
                const SizedBox(height: 12),
                OutlinedButton.icon(
                  onPressed: onRefresh,
                  icon: const Icon(Icons.refresh, size: 16),
                  label: const Text('载入数据'),
                ),
              ],
            ),
          ),
        ),
      );
    }

    final rows = objectList(data);

    if (rows.isEmpty) {
      // If data is a Map but objectList returned empty, display structured property grid!
      if (data is Map) {
        return _SingleObjectPropertyCard(
          data: (data as Map).cast<String, Object?>(),
        );
      }
      return Card(
        elevation: 0,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(12),
          side: BorderSide(color: Colors.grey.shade200),
        ),
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('查询结果为空或无匹配记录', style: Theme.of(context).textTheme.titleMedium),
              const SizedBox(height: 8),
              SelectableText(_prettyObject(data)),
            ],
          ),
        ),
      );
    }

    if (viewMode == 'CARD') {
      return _CardGridMode(
        rows: rows,
        onDetail: (row) => _showRowDetail(context, row),
        onFillQuery: onFillQuery,
        onFillBody: onFillBody,
      );
    }

    return _DataTableMode(
      rows: rows,
      onDetail: (row) => _showRowDetail(context, row),
      onFillQuery: onFillQuery,
      onFillBody: onFillBody,
    );
  }

  void _showRowDetail(BuildContext context, Map<String, Object?> row) {
    showDialog<void>(
      context: context,
      builder: (context) => _RecordDetailDialog(row: row),
    );
  }
}

class _DataTableMode extends StatelessWidget {
  const _DataTableMode({
    required this.rows,
    required this.onDetail,
    required this.onFillQuery,
    required this.onFillBody,
  });

  final List<Map<String, Object?>> rows;
  final ValueChanged<Map<String, Object?>> onDetail;
  final ValueChanged<Map<String, Object?>> onFillQuery;
  final ValueChanged<Map<String, Object?>> onFillBody;

  @override
  Widget build(BuildContext context) {
    final columns = <String>{
      for (final row in rows.take(30)) ...row.keys,
    }.take(8).toList();

    return Card(
      elevation: 0,
      clipBehavior: Clip.antiAlias,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(12),
        side: BorderSide(color: Colors.grey.shade200),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
            decoration: BoxDecoration(
              color: Colors.grey.shade50,
              border: Border(bottom: BorderSide(color: Colors.grey.shade200)),
            ),
            child: Row(
              children: [
                const Icon(Icons.table_rows, size: 18, color: Color(0xffea580c)),
                const SizedBox(width: 8),
                Text(
                  '数据明细表格 (${rows.length} 条记录)',
                  style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 14),
                ),
              ],
            ),
          ),
          SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            child: DataTable(
              headingRowColor: WidgetStateProperty.all(const Color(0xfff8fafc)),
              horizontalMargin: 16,
              columnSpacing: 24,
              columns: [
                for (final column in columns)
                  DataColumn(
                    label: Text(
                      _labelForField(column),
                      style: const TextStyle(
                        fontWeight: FontWeight.bold,
                        color: Color(0xff334155),
                      ),
                    ),
                  ),
                const DataColumn(
                  label: Text(
                    '快捷操作',
                    style: TextStyle(
                      fontWeight: FontWeight.bold,
                      color: Color(0xff334155),
                    ),
                  ),
                ),
              ],
              rows: [
                for (final row in rows.take(100))
                  DataRow(
                    cells: [
                      for (final column in columns)
                        DataCell(_formatCell(column, row[column])),
                      DataCell(
                        Wrap(
                          spacing: 4,
                          children: [
                            TextButton.icon(
                              onPressed: () => onDetail(row),
                              icon: const Icon(Icons.visibility_outlined, size: 14),
                              label: const Text('查看'),
                              style: TextButton.styleFrom(
                                padding: const EdgeInsets.symmetric(horizontal: 8),
                              ),
                            ),
                            IconButton(
                              onPressed: () => onFillQuery(row),
                              tooltip: '填入 Query 参数',
                              icon: const Icon(Icons.search, size: 16),
                            ),
                            IconButton(
                              onPressed: () => onFillBody(row),
                              tooltip: '填入 Body 参数',
                              icon: const Icon(Icons.edit_note, size: 16),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _formatCell(String key, Object? value) {
    if (value == null) {
      return Text('-', style: TextStyle(color: Colors.grey.shade400));
    }

    final lower = key.toLowerCase();

    // Boolean fields (onsale, soldOut, enabled, etc.)
    if (value is bool) {
      final isPositive = value;
      return Container(
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
        decoration: BoxDecoration(
          color: isPositive ? const Color(0xffdcfce7) : const Color(0xfffee2e2),
          borderRadius: BorderRadius.circular(6),
        ),
        child: Text(
          isPositive ? '是 / 正常' : '否 / 停用',
          style: TextStyle(
            fontSize: 11,
            fontWeight: FontWeight.w600,
            color: isPositive ? const Color(0xff166534) : const Color(0xff991b1b),
          ),
        ),
      );
    }

    // Money / Price fields
    if ((lower.contains('price') ||
            lower.contains('amount') ||
            lower.contains('fee') ||
            lower.contains('money') ||
            lower.contains('revenue') ||
            lower.contains('balance')) &&
        value is num) {
      return Text(
        money(value),
        style: const TextStyle(
          fontWeight: FontWeight.bold,
          color: Color(0xff0f172a),
        ),
      );
    }

    final str = '$value';
    return ConstrainedBox(
      constraints: const BoxConstraints(maxWidth: 160),
      child: Text(
        str,
        maxLines: 2,
        overflow: TextOverflow.ellipsis,
        style: const TextStyle(fontSize: 13),
      ),
    );
  }
}

class _CardGridMode extends StatelessWidget {
  const _CardGridMode({
    required this.rows,
    required this.onDetail,
    required this.onFillQuery,
    required this.onFillBody,
  });

  final List<Map<String, Object?>> rows;
  final ValueChanged<Map<String, Object?>> onDetail;
  final ValueChanged<Map<String, Object?>> onFillQuery;
  final ValueChanged<Map<String, Object?>> onFillBody;

  @override
  Widget build(BuildContext context) {
    return Wrap(
      spacing: 12,
      runSpacing: 12,
      children: [
        for (final row in rows.take(60))
          _RecordCard(
            row: row,
            onDetail: () => onDetail(row),
            onFillQuery: () => onFillQuery(row),
            onFillBody: () => onFillBody(row),
          ),
      ],
    );
  }
}

class _RecordCard extends StatelessWidget {
  const _RecordCard({
    required this.row,
    required this.onDetail,
    required this.onFillQuery,
    required this.onFillBody,
  });

  final Map<String, Object?> row;
  final VoidCallback onDetail;
  final VoidCallback onFillQuery;
  final VoidCallback onFillBody;

  @override
  Widget build(BuildContext context) {
    final id = row['id'] ?? row['dish_id'] ?? row['order_id'] ?? row['order_no'];
    final name = row['name'] ??
        row['title'] ??
        row['dish_name'] ??
        row['dishName'] ??
        row['nickname'] ??
        row['username'] ??
        '记录 #${id ?? ''}';

    num? amount;
    for (final entry in row.entries) {
      final k = entry.key.toLowerCase();
      if ((k.contains('price') ||
              k.contains('amount') ||
              k.contains('fee') ||
              k.contains('money')) &&
          entry.value is num) {
        amount = entry.value as num;
        break;
      }
    }

    return SizedBox(
      width: 280,
      child: Card(
        elevation: 0,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(12),
          side: BorderSide(color: Colors.grey.shade200),
        ),
        child: Padding(
          padding: const EdgeInsets.all(14),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                    decoration: BoxDecoration(
                      color: const Color(0xfff1f5f9),
                      borderRadius: BorderRadius.circular(4),
                    ),
                    child: Text(
                      '#$id',
                      style: const TextStyle(
                        fontSize: 11,
                        fontWeight: FontWeight.bold,
                        color: Color(0xff475569),
                      ),
                    ),
                  ),
                  const Spacer(),
                  if (amount != null)
                    Text(
                      money(amount),
                      style: const TextStyle(
                        fontWeight: FontWeight.bold,
                        fontSize: 15,
                        color: Color(0xffea580c),
                      ),
                    ),
                ],
              ),
              const SizedBox(height: 8),
              Text(
                '$name',
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: const TextStyle(
                  fontWeight: FontWeight.bold,
                  fontSize: 14,
                ),
              ),
              const SizedBox(height: 10),
              Divider(height: 1, color: Colors.grey.shade200),
              const SizedBox(height: 8),
              Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  TextButton.icon(
                    onPressed: onDetail,
                    icon: const Icon(Icons.visibility_outlined, size: 14),
                    label: const Text('详情'),
                    style: TextButton.styleFrom(
                      padding: const EdgeInsets.symmetric(horizontal: 8),
                    ),
                  ),
                  Wrap(
                    spacing: 2,
                    children: [
                      IconButton(
                        onPressed: onFillQuery,
                        tooltip: '以此为入参查询',
                        icon: const Icon(Icons.search, size: 16),
                      ),
                      IconButton(
                        onPressed: onFillBody,
                        tooltip: '以此为入参编辑',
                        icon: const Icon(Icons.edit_note, size: 16),
                      ),
                    ],
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _SingleObjectPropertyCard extends StatelessWidget {
  const _SingleObjectPropertyCard({required this.data});

  final Map<String, Object?> data;

  @override
  Widget build(BuildContext context) {
    return Card(
      elevation: 0,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(12),
        side: BorderSide(color: Colors.grey.shade200),
      ),
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Icon(Icons.dashboard_customize_outlined,
                    color: Color(0xffea580c), size: 20),
                const SizedBox(width: 8),
                Text('配置与对象详情', style: Theme.of(context).textTheme.titleMedium),
              ],
            ),
            const SizedBox(height: 16),
            Wrap(
              spacing: 16,
              runSpacing: 12,
              children: [
                for (final entry in data.entries)
                  Container(
                    width: 240,
                    padding: const EdgeInsets.all(12),
                    decoration: BoxDecoration(
                      color: Colors.grey.shade50,
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(color: Colors.grey.shade200),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          _labelForField(entry.key),
                          style: TextStyle(
                            fontSize: 12,
                            color: Colors.grey.shade600,
                          ),
                        ),
                        const SizedBox(height: 4),
                        SelectableText(
                          '${entry.value}',
                          style: const TextStyle(
                            fontWeight: FontWeight.bold,
                            fontSize: 13,
                          ),
                        ),
                      ],
                    ),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _RecordDetailDialog extends StatefulWidget {
  const _RecordDetailDialog({required this.row});

  final Map<String, Object?> row;

  @override
  State<_RecordDetailDialog> createState() => _RecordDetailDialogState();
}

class _RecordDetailDialogState extends State<_RecordDetailDialog> {
  int tabIndex = 0; // 0: 业务属性, 1: 原始JSON
  String filter = '';

  @override
  Widget build(BuildContext context) {
    final id = widget.row['id'] ?? widget.row['order_no'] ?? '';
    final filteredEntries = widget.row.entries.where((e) {
      if (filter.isEmpty) return true;
      final k = e.key.toLowerCase();
      final v = '${e.value}'.toLowerCase();
      final f = filter.toLowerCase();
      return k.contains(f) || v.contains(f) || _labelForField(e.key).contains(f);
    }).toList();

    return AlertDialog(
      titlePadding: const EdgeInsets.fromLTRB(20, 18, 20, 12),
      contentPadding: const EdgeInsets.symmetric(horizontal: 20),
      title: Row(
        children: [
          const Icon(Icons.assignment_outlined, color: Color(0xffea580c)),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              '记录详情 ${id.toString().isNotEmpty ? '#$id' : ''}',
              style: const TextStyle(fontSize: 17, fontWeight: FontWeight.bold),
            ),
          ),
          SegmentedButton<int>(
            segments: const [
              ButtonSegment(value: 0, label: Text('业务属性')),
              ButtonSegment(value: 1, label: Text('原始 JSON')),
            ],
            selected: {tabIndex},
            onSelectionChanged: (set) => setState(() => tabIndex = set.first),
          ),
        ],
      ),
      content: SizedBox(
        width: 680,
        height: 460,
        child: tabIndex == 0
            ? Column(
                children: [
                  const SizedBox(height: 8),
                  TextField(
                    decoration: const InputDecoration(
                      isDense: true,
                      prefixIcon: Icon(Icons.search, size: 18),
                      hintText: '搜索属性名或属性值...',
                    ),
                    onChanged: (val) => setState(() => filter = val.trim()),
                  ),
                  const SizedBox(height: 12),
                  Expanded(
                    child: ListView.separated(
                      itemCount: filteredEntries.length,
                      separatorBuilder: (_, __) => Divider(
                        height: 1,
                        color: Colors.grey.shade200,
                      ),
                      itemBuilder: (context, index) {
                        final entry = filteredEntries[index];
                        return ListTile(
                          dense: true,
                          title: Text(
                            _labelForField(entry.key),
                            style: const TextStyle(fontWeight: FontWeight.bold),
                          ),
                          subtitle: Text(
                            entry.key,
                            style: TextStyle(
                              fontSize: 11,
                              color: Colors.grey.shade500,
                              fontFamily: 'monospace',
                            ),
                          ),
                          trailing: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              ConstrainedBox(
                                constraints: const BoxConstraints(maxWidth: 280),
                                child: SelectableText(
                                  '${entry.value}',
                                  style: const TextStyle(fontSize: 13),
                                ),
                              ),
                              IconButton(
                                icon: const Icon(Icons.copy, size: 14),
                                tooltip: '复制该值',
                                onPressed: () {
                                  Clipboard.setData(
                                    ClipboardData(text: '${entry.value}'),
                                  );
                                  ScaffoldMessenger.of(context).showSnackBar(
                                    const SnackBar(content: Text('已复制属性值')),
                                  );
                                },
                              ),
                            ],
                          ),
                        );
                      },
                    ),
                  ),
                ],
              )
            : SingleChildScrollView(
                child: SelectableText(
                  _prettyObject(widget.row),
                  style: const TextStyle(fontFamily: 'monospace', fontSize: 13),
                ),
              ),
      ),
      actions: [
        OutlinedButton.icon(
          onPressed: () {
            Clipboard.setData(ClipboardData(text: _prettyObject(widget.row)));
            Navigator.of(context).pop();
            ScaffoldMessenger.of(context).showSnackBar(
              const SnackBar(content: Text('已复制记录完整 JSON')),
            );
          },
          icon: const Icon(Icons.copy, size: 16),
          label: const Text('复制 JSON'),
        ),
        FilledButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('关闭'),
        ),
      ],
    );
  }
}

String _labelForField(String key) {
  final lower = key.toLowerCase();
  const dict = <String, String>{
    'id': 'ID / 编号',
    'dish_id': '菜品编号',
    'dishid': '菜品编号',
    'name': '名称',
    'dish_name': '菜品名称',
    'dishname': '菜品名称',
    'title': '标题',
    'price': '单价 / 价格',
    'unitprice': '单价',
    'original_price': '原价',
    'vip_price': '会员价',
    'amount': '金额',
    'money': '金额',
    'total_fee': '订单总额',
    'pay_fee': '实付金额',
    'stock': '库存数量',
    'category_id': '所属分类ID',
    'category_name': '分类名称',
    'onsale': '上下架状态',
    'sold_out': '售罄状态',
    'soldout': '售罄状态',
    'status': '状态',
    'state': '状态',
    'enabled': '启用状态',
    'created_at': '创建时间',
    'createtime': '创建时间',
    'updated_at': '更新时间',
    'updatetime': '更新时间',
    'order_no': '订单编号',
    'orderno': '订单编号',
    'phone': '联系电话',
    'mobile': '手机号',
    'role': '角色',
    'shop_id': '门店ID',
    'shop_name': '门店名称',
    'sort': '排序序号',
    'unit': '计量单位',
    'points': '积分',
    'balance': '余额',
    'sales': '销售数量',
    'remark': '备注',
    'code': '编码代码',
    'channel': '支付渠道',
    'description': '描述说明',
  };

  return dict[lower] ?? key;
}

String _pretty(Map<String, Object?> value) =>
    const JsonEncoder.withIndent('  ').convert(value);

String _prettyObject(Object? value) =>
    const JsonEncoder.withIndent('  ').convert(value);

Map<String, Object?> _decodeObject(String text) {
  final trimmed = text.trim();
  if (trimmed.isEmpty) return <String, Object?>{};
  final decoded = jsonDecode(trimmed);
  if (decoded is Map) return decoded.cast<String, Object?>();
  throw const FormatException('JSON 必须是对象');
}
