import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import '../catalog/data/dish_ai_profile_repository.dart';
import '../catalog/presentation/dish_ai_profiles_page.dart';
import '../reports/data/report_repository.dart';
import 'admin_v21_theme.dart';
import 'v21_dish_catalog_view.dart';

/// 4. 商品管理（L2：菜品与类目 / 单位与套餐 / AI 配餐画像）
class V21GoodsPage extends StatefulWidget {
  const V21GoodsPage({
    super.key,
    required this.appState,
    required this.client,
    required this.reportRepository,
    this.onAskAiAssistant,
  });

  final AppState appState;
  final AdminApiClient client;
  final ReportRepository reportRepository;
  final ValueChanged<String>? onAskAiAssistant;

  @override
  State<V21GoodsPage> createState() => _V21GoodsPageState();
}

class _V21GoodsPageState extends State<V21GoodsPage> {
  int _tab = 0;

  bool _loadingDict = false;
  String? _dictError;
  String _catSearch = '';
  final TextEditingController _catSearchCtrl = TextEditingController();
  List<Map<String, dynamic>> _categories = const [];
  List<Map<String, dynamic>> _units = const [];

  @override
  void dispose() {
    _catSearchCtrl.dispose();
    super.dispose();
  }

  Future<void> _loadCategoriesAndUnits() async {
    setState(() {
      _loadingDict = true;
      _dictError = null;
    });
    try {
      final catRaw = await widget.client.get(categoryListAllEndpoint);
      final unitRaw = await widget.client.get(unitListEndpoint);
      if (!mounted) return;
      setState(() {
        _categories = v21List(catRaw);
        _units = v21List(unitRaw);
        _loadingDict = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _dictError = e.toString();
        _loadingDict = false;
      });
    }
  }

  Future<void> _addCategory() async {
    final nameCtrl = TextEditingController();
    final sortCtrl = TextEditingController(text: '10');
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('新增菜品类目'),
        content: SizedBox(
          width: 360,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(
                controller: nameCtrl,
                decoration: const InputDecoration(labelText: '类目名称 *'),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: sortCtrl,
                keyboardType: TextInputType.number,
                decoration: const InputDecoration(labelText: '排序号'),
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
            child: const Text('保存'),
          ),
        ],
      ),
    );
    if (ok != true || nameCtrl.text.trim().isEmpty) return;
    try {
      await widget.client.post(
        categoryAddEndpoint,
        body: {
          'label': nameCtrl.text.trim(),
          'sorting': int.tryParse(sortCtrl.text.trim()) ?? 0,
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已新增类目：${nameCtrl.text.trim()}')),
      );
      await _loadCategoriesAndUnits();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('新增失败：$e')),
      );
    }
  }

  Future<void> _addUnit() async {
    final ctrl = TextEditingController();
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('新增计量单位'),
        content: SizedBox(
          width: 340,
          child: TextField(
            controller: ctrl,
            decoration: const InputDecoration(
              labelText: '单位名称 *',
              hintText: '例如：份、锅、斤、瓶',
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
            child: const Text('保存'),
          ),
        ],
      ),
    );
    if (ok != true || ctrl.text.trim().isEmpty) return;
    try {
      await widget.client.post(
        unitAddEndpoint,
        body: {'label': ctrl.text.trim()},
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已新增单位：${ctrl.text.trim()}')),
      );
      await _loadCategoriesAndUnits();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('新增失败：$e')),
      );
    }
  }

  Future<void> _editCategory(Map<String, dynamic> c) async {
    final id = v21Int(c['id']);
    if (id <= 0) return;
    final nameCtrl = TextEditingController(
      text: v21Str(c['label'] ?? c['name'], ''),
    );
    final sortCtrl = TextEditingController(
      text: v21Str(c['sorting'] ?? c['sort'] ?? c['rank'], '0'),
    );
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('编辑菜品类目'),
        content: SizedBox(
          width: 380,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(
                controller: nameCtrl,
                decoration: const InputDecoration(labelText: '类目名称 *'),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: sortCtrl,
                keyboardType: TextInputType.number,
                decoration: const InputDecoration(labelText: '排序号（越小越靠前）'),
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
            child: const Text('保存'),
          ),
        ],
      ),
    );
    if (ok != true || nameCtrl.text.trim().isEmpty) return;
    try {
      final rank = int.tryParse(sortCtrl.text.trim()) ?? 0;
      await widget.client.post(
        categoryUpdateEndpoint,
        body: {
          'id': id,
          'label': nameCtrl.text.trim(),
          'name': nameCtrl.text.trim(),
          'rank': rank,
          'sorting': rank,
        },
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已更新类目：${nameCtrl.text.trim()}')),
      );
      await _loadCategoriesAndUnits();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('更新类目失败：$e')),
      );
    }
  }

  Future<void> _deleteCategory(Map<String, dynamic> c) async {
    final id = v21Int(c['id']);
    if (id <= 0) return;
    final name = v21Str(c['label'] ?? c['name'], '#$id');
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('确认删除菜品类目'),
        content: Text('确定删除类目「$name」吗？删除前请确保该类目下无关联菜品。'),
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
      await widget.client.get(categoryDeleteEndpoint, query: {'id': id});
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已删除类目：$name')),
      );
      await _loadCategoriesAndUnits();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('删除类目失败：$e')),
      );
    }
  }

  Future<void> _deleteUnit(Map<String, dynamic> u) async {
    final id = v21Int(u['id']);
    if (id <= 0) return;
    final name = v21Str(u['unit'] ?? u['label'] ?? u['name'], '#$id');
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('确认删除计量单位'),
        content: Text('确定删除计量单位「$name」吗？'),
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
      await widget.client.get(unitDeleteEndpoint, query: {'id': id});
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已删除单位：$name')),
      );
      await _loadCategoriesAndUnits();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('删除单位失败：$e')),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    return Column(
      children: [
        V21L2TabBar(
          tabs: const ['菜品档案', '类目与计量单位', 'AI 配餐画像'],
          selectedIndex: _tab,
          onSelect: (idx) {
            setState(() => _tab = idx);
            if (idx == 1 && _categories.isEmpty && _units.isEmpty) {
              _loadCategoriesAndUnits();
            }
          },
        ),
        Expanded(
          child: switch (_tab) {
            0 => V21DishCatalogView(
                key: ValueKey('v21-cat-${widget.appState.currentShopId}'),
                appState: widget.appState,
                client: widget.client,
                onManageCategories: () {
                  setState(() => _tab = 1);
                  if (_categories.isEmpty && _units.isEmpty) {
                    _loadCategoriesAndUnits();
                  }
                },
              ),
            1 => _buildDictTab(context),
            _ => DishAiProfilesPage(
                key: ValueKey('v21-ai-dish-${widget.appState.currentShopId}'),
                appState: widget.appState,
                repository: RealDishAiProfileRepository(widget.client),
                onAskAiAssistant: widget.onAskAiAssistant,
              ),
          },
        ),
      ],
    );
  }

  Widget _buildDictTab(BuildContext context) {
    final q = _catSearch.trim().toLowerCase();
    final filteredCats = _categories.where((c) {
      if (q.isEmpty) return true;
      final name = v21Str(c['label'] ?? c['name']).toLowerCase();
      return name.contains(q);
    }).toList(growable: false);

    return Padding(
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              _dictStatChip(
                context,
                icon: Icons.category_outlined,
                label: '菜品分类',
                value: '${_categories.length} 个',
                color: context.v21Primary,
              ),
              const SizedBox(width: 12),
              _dictStatChip(
                context,
                icon: Icons.straighten_rounded,
                label: '计量单位',
                value: '${_units.length} 个',
                color: const Color(0xFF0F766E),
              ),
              const Spacer(),
              IconButton(
                tooltip: '刷新分类与单位',
                onPressed: _loadingDict ? null : _loadCategoriesAndUnits,
                icon: const Icon(Icons.refresh_rounded, size: 19),
              ),
            ],
          ),
          const SizedBox(height: 12),
          if (_dictError != null) ...[
            V21ErrorBanner(
              message: _dictError!,
              onRetry: _loadCategoriesAndUnits,
            ),
            const SizedBox(height: 12),
          ],
          Expanded(
            child: LayoutBuilder(
              builder: (context, constraints) {
                final wide = constraints.maxWidth >= 860;
                final catPanel = Container(
                  decoration: BoxDecoration(
                    color: context.v21Surface,
                    borderRadius: BorderRadius.circular(12),
                    border: Border.all(color: context.v21Border),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      Padding(
                        padding: const EdgeInsets.fromLTRB(16, 12, 14, 12),
                        child: Wrap(
                          spacing: 10,
                          runSpacing: 8,
                          alignment: WrapAlignment.spaceBetween,
                          crossAxisAlignment: WrapCrossAlignment.center,
                          children: [
                            Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  '菜品分类目录（${filteredCats.length}）',
                                  style: TextStyle(
                                    fontSize: 14.5,
                                    fontWeight: FontWeight.w700,
                                    color: context.v21Ink,
                                  ),
                                ),
                                const SizedBox(height: 2),
                                Text(
                                  '控制点餐小程序与收银台菜品分类展示顺序',
                                  style: TextStyle(
                                    fontSize: 12,
                                    color: context.v21Ink3,
                                  ),
                                ),
                              ],
                            ),
                            Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                SizedBox(
                                  width: 190,
                                  child: TextField(
                                    controller: _catSearchCtrl,
                                    onChanged: (v) =>
                                        setState(() => _catSearch = v),
                                    decoration: const InputDecoration(
                                      isDense: true,
                                      hintText: '搜索分类名称...',
                                      prefixIcon: Icon(Icons.search, size: 17),
                                    ),
                                  ),
                                ),
                                const SizedBox(width: 8),
                                FilledButton.icon(
                                  onPressed: _addCategory,
                                  icon: const Icon(Icons.add, size: 16),
                                  label: const Text('新增类目'),
                                ),
                              ],
                            ),
                          ],
                        ),
                      ),
                      Divider(height: 1, color: context.v21Border),
                      Expanded(
                        child: _loadingDict
                            ? const Center(child: CircularProgressIndicator())
                            : filteredCats.isEmpty
                                ? const Center(
                                    child: V21EmptyBox(
                                      title: '暂无菜品类目',
                                      subtitle: '点击右上角「新增类目」创建门店分类',
                                    ),
                                  )
                                : LayoutBuilder(
                                    builder: (ctx, tblConstraints) {
                                      final minW = tblConstraints.maxWidth > 520
                                          ? tblConstraints.maxWidth
                                          : 520.0;
                                      return Scrollbar(
                                        thumbVisibility: true,
                                        child: SingleChildScrollView(
                                          child: SingleChildScrollView(
                                            scrollDirection: Axis.horizontal,
                                            child: ConstrainedBox(
                                              constraints: BoxConstraints(
                                                minWidth: minW,
                                              ),
                                              child: DataTable(
                                                headingRowHeight: 42,
                                                dataRowMinHeight: 48,
                                                dataRowMaxHeight: 54,
                                                horizontalMargin: 16,
                                                columnSpacing: 20,
                                                headingRowColor:
                                                    WidgetStatePropertyAll(
                                                  context.v21Subtle,
                                                ),
                                                columns: const [
                                                  DataColumn(label: Text('序号')),
                                                  DataColumn(label: Text('类目名称')),
                                                  DataColumn(
                                                    label: Text('排序权重'),
                                                    numeric: true,
                                                  ),
                                                  DataColumn(label: Text('操作')),
                                                ],
                                                rows: [
                                                  for (var i = 0;
                                                      i < filteredCats.length;
                                                      i++)
                                                    DataRow(
                                                      cells: [
                                                        DataCell(Text(
                                                          '${i + 1}',
                                                          style: TextStyle(
                                                            color:
                                                                context.v21Ink3,
                                                            fontWeight:
                                                                FontWeight.w600,
                                                          ),
                                                        )),
                                                        DataCell(Text(
                                                          v21Str(
                                                            filteredCats[i]
                                                                    ['label'] ??
                                                                filteredCats[i]
                                                                    ['name'],
                                                            '-',
                                                          ),
                                                          style: TextStyle(
                                                            fontSize: 13.5,
                                                            fontWeight:
                                                                FontWeight.w700,
                                                            color:
                                                                context.v21Ink,
                                                          ),
                                                        )),
                                                        DataCell(V21Badge(
                                                          '${filteredCats[i]['sorting'] ?? filteredCats[i]['sort'] ?? filteredCats[i]['rank'] ?? 0}',
                                                        )),
                                                        DataCell(Row(
                                                          mainAxisSize:
                                                              MainAxisSize.min,
                                                          children: [
                                                            TextButton(
                                                              onPressed: () =>
                                                                  _editCategory(
                                                                filteredCats[i],
                                                              ),
                                                              child: const Text(
                                                                  '编辑'),
                                                            ),
                                                            TextButton(
                                                              style: TextButton
                                                                  .styleFrom(
                                                                foregroundColor:
                                                                    context
                                                                        .v21Danger,
                                                              ),
                                                              onPressed: () =>
                                                                  _deleteCategory(
                                                                filteredCats[i],
                                                              ),
                                                              child: const Text(
                                                                  '删除'),
                                                            ),
                                                          ],
                                                        )),
                                                      ],
                                                    ),
                                                ],
                                              ),
                                            ),
                                          ),
                                        ),
                                      );
                                    },
                                  ),
                      ),
                    ],
                  ),
                );

                final unitPanel = Container(
                  decoration: BoxDecoration(
                    color: context.v21Surface,
                    borderRadius: BorderRadius.circular(12),
                    border: Border.all(color: context.v21Border),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      Padding(
                        padding: const EdgeInsets.fromLTRB(16, 12, 14, 12),
                        child: Row(
                          children: [
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(
                                    '计量单位（${_units.length}）',
                                    style: TextStyle(
                                      fontSize: 14.5,
                                      fontWeight: FontWeight.w700,
                                      color: context.v21Ink,
                                    ),
                                  ),
                                  const SizedBox(height: 2),
                                  Text(
                                    '统一商品计价与售卖单位字典',
                                    style: TextStyle(
                                      fontSize: 12,
                                      color: context.v21Ink3,
                                    ),
                                  ),
                                ],
                              ),
                            ),
                            FilledButton.icon(
                              onPressed: _addUnit,
                              icon: const Icon(Icons.add, size: 16),
                              label: const Text('新增单位'),
                            ),
                          ],
                        ),
                      ),
                      Divider(height: 1, color: context.v21Border),
                      Expanded(
                        child: _loadingDict
                            ? const Center(child: CircularProgressIndicator())
                            : _units.isEmpty
                                ? const Center(
                                    child: V21EmptyBox(
                                      title: '暂无计量单位',
                                      subtitle: '点击右上角添加份、串、斤、瓶等单位',
                                    ),
                                  )
                                : SingleChildScrollView(
                                    padding: const EdgeInsets.all(14),
                                    child: Wrap(
                                      spacing: 10,
                                      runSpacing: 10,
                                      children: [
                                        for (final u in _units)
                                          Container(
                                            padding: const EdgeInsets.fromLTRB(
                                              12,
                                              7,
                                              6,
                                              7,
                                            ),
                                            decoration: BoxDecoration(
                                              color: context.v21Subtle,
                                              borderRadius:
                                                  BorderRadius.circular(8),
                                              border: Border.all(
                                                color: context.v21Border,
                                              ),
                                            ),
                                            child: Row(
                                              mainAxisSize: MainAxisSize.min,
                                              children: [
                                                Text(
                                                  v21Str(
                                                    u['unit'] ??
                                                        u['label'] ??
                                                        u['name'],
                                                    '#${u['id']}',
                                                  ),
                                                  style: TextStyle(
                                                    fontSize: 13.5,
                                                    fontWeight: FontWeight.w600,
                                                    color: context.v21Ink,
                                                  ),
                                                ),
                                                const SizedBox(width: 6),
                                                InkWell(
                                                  onTap: () => _deleteUnit(u),
                                                  borderRadius:
                                                      BorderRadius.circular(4),
                                                  child: Padding(
                                                    padding:
                                                        const EdgeInsets.all(2),
                                                    child: Icon(
                                                      Icons.close_rounded,
                                                      size: 15,
                                                      color: context.v21Ink3,
                                                    ),
                                                  ),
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
                );

                if (!wide) {
                  return Column(
                    children: [
                      Expanded(flex: 6, child: catPanel),
                      const SizedBox(height: 14),
                      Expanded(flex: 4, child: unitPanel),
                    ],
                  );
                }
                return Row(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Expanded(flex: 6, child: catPanel),
                    const SizedBox(width: 14),
                    Expanded(flex: 4, child: unitPanel),
                  ],
                );
              },
            ),
          ),
        ],
      ),
    );
  }

  Widget _dictStatChip(
    BuildContext context, {
    required IconData icon,
    required String label,
    required String value,
    required Color color,
  }) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 9),
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: context.v21Border),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, size: 17, color: color),
          const SizedBox(width: 8),
          Text(label, style: TextStyle(fontSize: 12.5, color: context.v21Ink3)),
          const SizedBox(width: 8),
          Text(
            value,
            style: TextStyle(
              fontSize: 14.5,
              fontWeight: FontWeight.w800,
              color: color,
            ),
          ),
        ],
      ),
    );
  }
}
