import 'dart:io';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';

import '../../core/admin_api_client.dart';
import '../../core/api_contract.dart';
import '../../core/app_state.dart';
import 'admin_v21_theme.dart';

/// 商业化重构版「商品管理 · 菜品档案」工作台：
/// - 左侧分类导航栏 + 实时菜品计数
/// - 顶部统计指标条（全部 / 在售 / 售罄或低库存 / 已下架）
/// - 工具栏（关键字检索、状态筛选、表格/卡片视图切换、新增商品、总部导入、刷新）
/// - 全量真实 CRUD（新建/编辑菜品、图片上传、快速改库存、一键上下架、一键售罄/恢复、删除）
class V21DishCatalogView extends StatefulWidget {
  const V21DishCatalogView({
    super.key,
    required this.appState,
    required this.client,
    this.onManageCategories,
  });

  final AppState appState;
  final AdminApiClient client;
  final VoidCallback? onManageCategories;

  @override
  State<V21DishCatalogView> createState() => _V21DishCatalogViewState();
}

enum _DishStatusFilter { all, onSale, soldOut, offSale }

class _V21DishCatalogViewState extends State<V21DishCatalogView> {
  final TextEditingController _searchCtrl = TextEditingController();

  bool _loading = true;
  bool _saving = false;
  String? _error;

  List<Map<String, dynamic>> _dishes = const [];
  List<Map<String, dynamic>> _categories = const [];
  List<Map<String, dynamic>> _units = const [];

  int? _selectedCategoryId; // null 表示全部分类
  _DishStatusFilter _statusFilter = _DishStatusFilter.all;
  bool _cardView = false;
  String _searchQuery = '';

  @override
  void initState() {
    super.initState();
    _loadAll();
  }

  @override
  void didUpdateWidget(covariant V21DishCatalogView oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId ||
        oldWidget.client.token != widget.client.token) {
      _selectedCategoryId = null;
      _loadAll();
    }
  }

  @override
  void dispose() {
    _searchCtrl.dispose();
    super.dispose();
  }

  Future<void> _loadAll() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final results = await Future.wait<Object?>([
        widget.client.post(
          dishListEndpoint,
          body: const {'pageNum': 1, 'pageSize': 100},
        ),
        widget.client.get(categoryListAllEndpoint),
        widget.client.get(unitListEndpoint),
      ]);
      final dishRaw = results[0];
      final catRaw = results[1];
      final unitRaw = results[2];

      final dishMap = dishRaw is Map ? dishRaw : const <String, dynamic>{};
      final dishItems = v21List(dishMap['dishList'] ?? dishRaw);
      final total = v21Int(dishMap['total'], dishItems.length);

      // 若菜品超过 100 条，自动拉取剩余分页保证完整检索与分类统计
      final allDishes = List<Map<String, dynamic>>.from(dishItems);
      var page = 2;
      while (allDishes.length < total && page <= 10) {
        final nextRaw = await widget.client.post(
          dishListEndpoint,
          body: {'pageNum': page, 'pageSize': 100},
        );
        final nextItems =
            v21List(nextRaw is Map ? nextRaw['dishList'] ?? nextRaw : nextRaw);
        if (nextItems.isEmpty) break;
        allDishes.addAll(nextItems);
        page++;
      }

      if (!mounted) return;
      setState(() {
        _dishes = allDishes;
        _categories = v21List(catRaw);
        _units = v21List(unitRaw);
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = e.toString();
        _loading = false;
      });
    }
  }

  String _resolveImageUrl(String? raw) {
    if (raw == null || raw.trim().isEmpty) return '';
    final s = raw.trim();
    if (s.startsWith('http://') || s.startsWith('https://')) return s;
    final base = widget.client.baseUrl.replaceFirst(RegExp(r'/+$'), '');
    if (s.startsWith('/')) return '$base$s';
    return '$base/image/dish/$s';
  }

  bool _isOnSale(Map<String, dynamic> d) {
    final v = d['onsale'];
    if (v is bool) return v;
    if (v is num) return v.toInt() != 0;
    return '$v'.toLowerCase() == 'true' || '$v' == '1';
  }

  bool _isSoldOut(Map<String, dynamic> d) {
    final v = d['sold_out'] ?? d['soldOut'];
    if (v is bool) return v;
    if (v is num) return v.toInt() == 1;
    return '$v' == '1' || '$v'.toLowerCase() == 'true';
  }

  int _stockOf(Map<String, dynamic> d) {
    final v = d['stock'];
    if (v == null) return -1;
    if (v is num) return v.toInt();
    return int.tryParse('$v') ?? -1;
  }

  double _toDouble(Object? v) {
    if (v is num) return v.toDouble();
    return double.tryParse('${v ?? ''}'.trim()) ?? 0.0;
  }

  int _typeIdOf(Map<String, dynamic> d) {
    final tid = v21Int(d['typeId'] ?? d['type_id']);
    if (tid > 0) return tid;
    final typeObj = d['type'];
    if (typeObj is Map) return v21Int(typeObj['id']);
    return 0;
  }

  String _categoryNameOf(Map<String, dynamic> d) {
    final typeObj = d['type'];
    if (typeObj is Map) {
      final n = v21Str(typeObj['label'] ?? typeObj['name']);
      if (n.isNotEmpty) return n;
    }
    final tid = _typeIdOf(d);
    for (final c in _categories) {
      if (v21Int(c['id']) == tid) {
        return v21Str(c['label'] ?? c['name'], '未分类');
      }
    }
    return '未分类';
  }

  List<Map<String, dynamic>> get _filteredDishes {
    final q = _searchQuery.trim().toLowerCase();
    return _dishes.where((d) {
      if (_selectedCategoryId != null &&
          _typeIdOf(d) != _selectedCategoryId) {
        return false;
      }
      final onSale = _isOnSale(d);
      final soldOut = _isSoldOut(d);
      switch (_statusFilter) {
        case _DishStatusFilter.all:
          break;
        case _DishStatusFilter.onSale:
          if (!onSale || soldOut) return false;
          break;
        case _DishStatusFilter.soldOut:
          if (!soldOut) return false;
          break;
        case _DishStatusFilter.offSale:
          if (onSale) return false;
          break;
      }
      if (q.isNotEmpty) {
        final name = v21Str(d['name']).toLowerCase();
        final idStr = '${d['id'] ?? ''}';
        final tag = v21Str(d['recommend_tag']).toLowerCase();
        final cat = _categoryNameOf(d).toLowerCase();
        if (!name.contains(q) &&
            !idStr.contains(q) &&
            !tag.contains(q) &&
            !cat.contains(q)) {
          return false;
        }
      }
      return true;
    }).toList(growable: false);
  }

  int _countByCategory(int? catId) {
    if (catId == null) return _dishes.length;
    return _dishes.where((d) => _typeIdOf(d) == catId).length;
  }

  void _toast(String msg, {bool error = false}) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(msg),
        backgroundColor: error ? context.v21Danger : null,
        duration: const Duration(seconds: 2),
      ),
    );
  }

  Future<void> _toggleOnSale(Map<String, dynamic> dish, bool value) async {
    final id = v21Int(dish['id']);
    if (id <= 0 || _saving) return;
    setState(() => _saving = true);
    try {
      await widget.client.post(
        dishUpdateOnSaleEndpoint,
        body: {'id': id, 'onsale': value},
      );
      _toast(value ? '已上架：${v21Str(dish['name'])}' : '已下架：${v21Str(dish['name'])}');
      await _loadAll();
    } catch (e) {
      _toast('修改上下架状态失败：$e', error: true);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  Future<void> _toggleSoldOut(Map<String, dynamic> dish, bool soldOut) async {
    final id = v21Int(dish['id']);
    if (id <= 0 || _saving) return;
    setState(() => _saving = true);
    try {
      await widget.client.post(
        dishUpdateSaleStatusEndpoint,
        body: {'id': id, 'sold_out': soldOut ? 1 : 0},
      );
      _toast(soldOut ? '已标记售罄：${v21Str(dish['name'])}' : '已恢复可售：${v21Str(dish['name'])}');
      await _loadAll();
    } catch (e) {
      final errStr = '$e';
      if (!soldOut && errStr.contains('库存为 0')) {
        _toast('当前库存为 0，请先点击库存数量补货或设为不限量', error: true);
      } else {
        _toast('更新售罄状态失败：$e', error: true);
      }
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  Future<void> _quickEditStock(Map<String, dynamic> dish) async {
    final id = v21Int(dish['id']);
    if (id <= 0) return;
    final curStock = _stockOf(dish);
    var unlimited = curStock < 0;
    final stockCtrl = TextEditingController(
      text: curStock >= 0 ? '$curStock' : '50',
    );

    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setLocal) => AlertDialog(
          title: Text('调整库存 · ${v21Str(dish['name'])}'),
          content: SizedBox(
            width: 360,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('不限量供应', style: TextStyle(fontSize: 14)),
                  subtitle: const Text('开启后不扣减库存，自动恢复可售'),
                  value: unlimited,
                  onChanged: (v) => setLocal(() => unlimited = v),
                ),
                if (!unlimited) ...[
                  const SizedBox(height: 8),
                  TextField(
                    controller: stockCtrl,
                    keyboardType: TextInputType.number,
                    decoration: const InputDecoration(
                      labelText: '当前可售库存（份）',
                      hintText: '输入 0 表示售罄',
                    ),
                  ),
                ],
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
              child: const Text('保存库存'),
            ),
          ],
        ),
      ),
    );
    if (ok != true) return;
    final nextStock =
        unlimited ? -1 : (int.tryParse(stockCtrl.text.trim()) ?? 0).clamp(0, 999999);
    setState(() => _saving = true);
    try {
      await widget.client.post(
        dishSaveEndpoint,
        body: {
          'id': id,
          'stock': nextStock,
          'sold_out': nextStock == 0 ? 1 : 0,
        },
      );
      _toast(unlimited ? '已设为不限量供应' : '库存已更新为 $nextStock 份');
      await _loadAll();
    } catch (e) {
      _toast('调整库存失败：$e', error: true);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  Future<void> _deleteDish(Map<String, dynamic> dish) async {
    final id = v21Int(dish['id']);
    if (id <= 0) return;
    final name = v21Str(dish['name'], '#$id');
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('确认删除商品'),
        content: Text('确定删除「$name」吗？删除后将无法恢复，建议临时停售时使用“下架”开关。'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(backgroundColor: context.v21Danger),
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('确认删除'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;
    setState(() => _saving = true);
    try {
      await widget.client.get(dishDeleteEndpoint, query: {'id': id});
      _toast('已删除商品：$name');
      await _loadAll();
    } catch (e) {
      _toast('删除失败：$e', error: true);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  Future<void> _showDishEditorDialog([Map<String, dynamic>? existing]) async {
    final isEdit = existing != null;
    final nameCtrl = TextEditingController(text: v21Str(existing?['name']));
    final priceCtrl = TextEditingController(
      text: existing != null
          ? _toDouble(existing['unitprice']).toStringAsFixed(2)
          : '',
    );
    final specCtrl = TextEditingController(
      text: v21Str(existing?['specification']),
    );
    final tagCtrl = TextEditingController(
      text: v21Str(existing?['recommend_tag']),
    );
    final sortCtrl = TextEditingController(
      text: v21Str(existing?['sorting'], '0'),
    );
    final durationCtrl = TextEditingController(
      text: v21Str(existing?['serving_duration_minutes'], '10'),
    );

    final initStock = existing != null ? _stockOf(existing) : -1;
    var unlimitedStock = initStock < 0;
    final stockCtrl = TextEditingController(
      text: initStock >= 0 ? '$initStock' : '50',
    );

    int? selectedTypeId = existing != null ? _typeIdOf(existing) : _selectedCategoryId;
    if (selectedTypeId == null ||
        selectedTypeId <= 0 ||
        !_categories.any((c) => v21Int(c['id']) == selectedTypeId)) {
      selectedTypeId =
          _categories.isNotEmpty ? v21Int(_categories.first['id']) : null;
    }

    final unitNames = _units
        .map((u) => v21Str(u['unit'] ?? u['label'] ?? u['name']))
        .where((s) => s.isNotEmpty)
        .toList();
    var selectedUnit = v21Str(existing?['unit']);
    if (selectedUnit.isEmpty) {
      selectedUnit = unitNames.isNotEmpty ? unitNames.first : '份';
    }
    if (!unitNames.contains(selectedUnit)) {
      unitNames.insert(0, selectedUnit);
    }

    var imagePath = v21Str(existing?['image']);
    var uploadingImg = false;

    final saved = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setLocal) => AlertDialog(
          title: Row(
            children: [
              Icon(
                isEdit ? Icons.edit_outlined : Icons.add_box_outlined,
                size: 20,
                color: context.v21Primary,
              ),
              const SizedBox(width: 8),
              Text(isEdit ? '编辑商品 · ${v21Str(existing['name'])}' : '新增商品'),
            ],
          ),
          content: SizedBox(
            width: 580,
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  // 图片预览与上传行
                  Container(
                    padding: const EdgeInsets.all(12),
                    decoration: BoxDecoration(
                      color: context.v21Subtle,
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(color: context.v21Border),
                    ),
                    child: Row(
                      children: [
                        _DishThumb(
                          imageUrl: _resolveImageUrl(imagePath),
                          size: 64,
                        ),
                        const SizedBox(width: 14),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              const Text(
                                '商品展示图',
                                style: TextStyle(
                                  fontWeight: FontWeight.w700,
                                  fontSize: 13,
                                ),
                              ),
                              const SizedBox(height: 3),
                              Text(
                                imagePath.isEmpty
                                    ? '支持 JPG / PNG / WEBP，建议正方形高清图片（≤5MB）'
                                    : '当前图片：$imagePath',
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  fontSize: 11.5,
                                  color: context.v21Ink3,
                                ),
                              ),
                            ],
                          ),
                        ),
                        const SizedBox(width: 10),
                        OutlinedButton.icon(
                          onPressed: uploadingImg
                              ? null
                              : () async {
                                  final picked =
                                      await FilePicker.platform.pickFiles(
                                    type: FileType.image,
                                    withData: true,
                                  );
                                  if (picked == null || picked.files.isEmpty) {
                                    return;
                                  }
                                  final f = picked.files.first;
                                  final bytes = f.bytes ??
                                      (f.path != null
                                          ? await File(f.path!).readAsBytes()
                                          : null);
                                  if (bytes == null || bytes.isEmpty) return;
                                  setLocal(() => uploadingImg = true);
                                  try {
                                    final ext = f.name.contains('.')
                                        ? f.name.split('.').last.toLowerCase()
                                        : 'jpg';
                                    final mime = ext == 'png'
                                        ? 'image/png'
                                        : ext == 'webp'
                                            ? 'image/webp'
                                            : 'image/jpeg';
                                    final res =
                                        await widget.client.postMultipart(
                                      dishUploadImageEndpoint,
                                      files: {
                                        'file': (
                                          bytes: bytes,
                                          filename: f.name,
                                          contentType: mime,
                                        ),
                                      },
                                    );
                                    final map = res is Map ? res : const {};
                                    final src = v21Str(
                                      map['src'] ??
                                          map['url'] ??
                                          map['imageName'],
                                    );
                                    if (src.isNotEmpty) {
                                      setLocal(() => imagePath = src);
                                    }
                                  } catch (e) {
                                    _toast('图片上传失败：$e', error: true);
                                  } finally {
                                    setLocal(() => uploadingImg = false);
                                  }
                                },
                          icon: uploadingImg
                              ? const SizedBox(
                                  width: 14,
                                  height: 14,
                                  child:
                                      CircularProgressIndicator(strokeWidth: 2),
                                )
                              : const Icon(Icons.upload_rounded, size: 16),
                          label: Text(uploadingImg ? '上传中...' : '上传图片'),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(height: 14),
                  Row(
                    children: [
                      Expanded(
                        flex: 3,
                        child: TextField(
                          controller: nameCtrl,
                          decoration: const InputDecoration(
                            labelText: '商品名称 *',
                            hintText: '例如：招牌羊肉串',
                          ),
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        flex: 2,
                        child: DropdownButtonFormField<int>(
                          initialValue: selectedTypeId,
                          decoration: const InputDecoration(labelText: '所属分类 *'),
                          items: [
                            for (final c in _categories)
                              DropdownMenuItem<int>(
                                value: v21Int(c['id']),
                                child: Text(v21Str(c['label'] ?? c['name'])),
                              ),
                          ],
                          onChanged: (v) => setLocal(() => selectedTypeId = v),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: priceCtrl,
                          keyboardType: const TextInputType.numberWithOptions(
                            decimal: true,
                          ),
                          decoration: const InputDecoration(
                            labelText: '售价（元）*',
                            prefixText: '¥ ',
                          ),
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: DropdownButtonFormField<String>(
                          initialValue: selectedUnit,
                          decoration: const InputDecoration(labelText: '计量单位'),
                          items: [
                            for (final u in unitNames)
                              DropdownMenuItem<String>(
                                value: u,
                                child: Text(u),
                              ),
                          ],
                          onChanged: (v) {
                            if (v != null) setLocal(() => selectedUnit = v);
                          },
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: TextField(
                          controller: durationCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(
                            labelText: '预计出餐（分钟）',
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: tagCtrl,
                          decoration: const InputDecoration(
                            labelText: '推荐标签（可选）',
                            hintText: '如：招牌必点、店长推荐',
                          ),
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: TextField(
                          controller: sortCtrl,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(
                            labelText: '排序号（越小越靠前）',
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  TextField(
                    controller: specCtrl,
                    decoration: const InputDecoration(
                      labelText: '规格/口味说明（可选）',
                      hintText: '例如：微辣/中辣/特辣，10串/份',
                    ),
                  ),
                  const SizedBox(height: 12),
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
                    child: Row(
                      children: [
                        Expanded(
                          child: SwitchListTile(
                            dense: true,
                            contentPadding: EdgeInsets.zero,
                            title: const Text(
                              '不限量供应',
                              style: TextStyle(fontSize: 13),
                            ),
                            value: unlimitedStock,
                            onChanged: (v) =>
                                setLocal(() => unlimitedStock = v),
                          ),
                        ),
                        if (!unlimitedStock) ...[
                          const SizedBox(width: 12),
                          SizedBox(
                            width: 150,
                            child: TextField(
                              controller: stockCtrl,
                              keyboardType: TextInputType.number,
                              decoration: const InputDecoration(
                                isDense: true,
                                labelText: '库存份数',
                              ),
                            ),
                          ),
                        ],
                      ],
                    ),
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
              onPressed: () {
                if (nameCtrl.text.trim().isEmpty) {
                  _toast('请填写商品名称', error: true);
                  return;
                }
                final p = double.tryParse(priceCtrl.text.trim());
                if (p == null || p < 0) {
                  _toast('请填写正确的售价', error: true);
                  return;
                }
                Navigator.pop(ctx, true);
              },
              child: Text(isEdit ? '保存修改' : '确认创建'),
            ),
          ],
        ),
      ),
    );

    if (saved != true) return;
    final price = double.tryParse(priceCtrl.text.trim()) ?? 0.0;
    final stockVal = unlimitedStock
        ? -1
        : (int.tryParse(stockCtrl.text.trim()) ?? 0).clamp(0, 999999);
    final duration =
        (int.tryParse(durationCtrl.text.trim()) ?? 10).clamp(1, 240);
    final sorting = int.tryParse(sortCtrl.text.trim()) ?? 0;

    final body = <String, Object?>{
      if (isEdit) 'id': v21Int(existing['id']),
      'name': nameCtrl.text.trim(),
      'unitprice': price,
      'unit': selectedUnit,
      if ((selectedTypeId ?? 0) > 0) 'typeId': selectedTypeId,
      if (imagePath.isNotEmpty) 'image': imagePath,
      'specification': specCtrl.text.trim(),
      'recommend_tag': tagCtrl.text.trim(),
      'sorting': sorting,
      'serving_duration_minutes': duration,
      'stock': stockVal,
      'sold_out': stockVal == 0 ? 1 : 0,
    };

    setState(() => _saving = true);
    try {
      await widget.client.post(dishSaveEndpoint, body: body);
      _toast(isEdit ? '已保存商品修改' : '已新增商品：${nameCtrl.text.trim()}');
      await _loadAll();
    } catch (e) {
      _toast('保存失败：$e', error: true);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  Future<void> _showHqImportDialog() async {
    final existingIds = _dishes.map((d) => v21Int(d['id'])).toSet();
    final queryCtrl = TextEditingController();
    List<Map<String, dynamic>> templates = const [];
    final selectedIds = <int>{};
    var loadingHq = true;
    String? hqErr;

    Future<void> loadHq(StateSetter setLocal) async {
      setLocal(() {
        loadingHq = true;
        hqErr = null;
      });
      try {
        final raw = await widget.client.post(
          dishHqTemplateListEndpoint,
          body: {
            'pageNum': 1,
            'pageSize': 100,
            if (queryCtrl.text.trim().isNotEmpty) 'query': queryCtrl.text.trim(),
          },
        );
        templates = v21List(raw is Map ? raw['dishList'] ?? raw : raw);
      } catch (e) {
        hqErr = '$e';
      } finally {
        setLocal(() => loadingHq = false);
      }
    }

    var initialized = false;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setLocal) {
          if (!initialized) {
            initialized = true;
            Future.microtask(() => loadHq(setLocal));
          }
          return AlertDialog(
            title: const Text('从总部菜品库导入到当前门店'),
            content: SizedBox(
              width: 560,
              height: 460,
              child: Column(
                children: [
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: queryCtrl,
                          onSubmitted: (_) => loadHq(setLocal),
                          decoration: const InputDecoration(
                            isDense: true,
                            hintText: '搜索总部菜品名称...',
                            prefixIcon: Icon(Icons.search, size: 18),
                          ),
                        ),
                      ),
                      const SizedBox(width: 8),
                      FilledButton(
                        onPressed: loadingHq ? null : () => loadHq(setLocal),
                        child: const Text('搜索'),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  if (hqErr != null)
                    V21ErrorBanner(message: hqErr!)
                  else if (loadingHq)
                    const Expanded(
                      child: Center(child: CircularProgressIndicator()),
                    )
                  else if (templates.isEmpty)
                    const Expanded(
                      child: Center(child: V21EmptyBox(title: '未找到总部菜品模板')),
                    )
                  else
                    Expanded(
                      child: ListView.separated(
                        itemCount: templates.length,
                        separatorBuilder: (_, _) =>
                            Divider(height: 1, color: context.v21Border),
                        itemBuilder: (_, i) {
                          final t = templates[i];
                          final id = v21Int(t['id']);
                          final alreadyIn = existingIds.contains(id);
                          final checked = selectedIds.contains(id);
                          return CheckboxListTile(
                            dense: true,
                            value: alreadyIn || checked,
                            onChanged: alreadyIn
                                ? null
                                : (v) => setLocal(() {
                                      if (v == true) {
                                        selectedIds.add(id);
                                      } else {
                                        selectedIds.remove(id);
                                      }
                                    }),
                            secondary: _DishThumb(
                              imageUrl: _resolveImageUrl(v21Str(t['image'])),
                              size: 36,
                            ),
                            title: Text(
                              v21Str(t['name']),
                              style: const TextStyle(fontWeight: FontWeight.w600),
                            ),
                            subtitle: Text(
                              '¥${_toDouble(t['unitprice']).toStringAsFixed(2)} / ${v21Str(t['unit'], '份')}',
                            ),
                            controlAffinity: ListTileControlAffinity.leading,
                            activeColor: context.v21Primary,
                            selected: checked,
                          );
                        },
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
                onPressed: selectedIds.isEmpty
                    ? null
                    : () => Navigator.pop(ctx, true),
                child: Text('导入选中 (${selectedIds.length})'),
              ),
            ],
          );
        },
      ),
    );

    if (confirmed != true || selectedIds.isEmpty) return;
    setState(() => _saving = true);
    try {
      await widget.client.post(
        dishImportFromHqEndpoint,
        body: {'dishIds': selectedIds.toList()},
      );
      _toast('已成功导入 ${selectedIds.length} 道总部菜品');
      await _loadAll();
    } catch (e) {
      _toast('导入失败：$e', error: true);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final totalCount = _dishes.length;
    final onSaleCount =
        _dishes.where((d) => _isOnSale(d) && !_isSoldOut(d)).length;
    final soldOutOrLowCount = _dishes.where((d) {
      final st = _stockOf(d);
      return _isSoldOut(d) || (st >= 0 && st <= 5);
    }).length;
    final offSaleCount = _dishes.where((d) => !_isOnSale(d)).length;
    final visible = _filteredDishes;

    return Padding(
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // 1. Top KPI Summary Strip
          LayoutBuilder(
            builder: (context, constraints) {
              final narrow = constraints.maxWidth < 760;
              final tiles = [
                _StatTile(
                  icon: Icons.restaurant_menu_rounded,
                  label: '门店商品总数',
                  value: '$totalCount',
                  color: context.v21Primary,
                  selected: _statusFilter == _DishStatusFilter.all,
                  onTap: () =>
                      setState(() => _statusFilter = _DishStatusFilter.all),
                ),
                _StatTile(
                  icon: Icons.check_circle_outline_rounded,
                  label: '正常在售',
                  value: '$onSaleCount',
                  color: const Color(0xFF15803D),
                  selected: _statusFilter == _DishStatusFilter.onSale,
                  onTap: () =>
                      setState(() => _statusFilter = _DishStatusFilter.onSale),
                ),
                _StatTile(
                  icon: Icons.warning_amber_rounded,
                  label: '售罄 / 低库存',
                  value: '$soldOutOrLowCount',
                  color: const Color(0xFFD97706),
                  selected: _statusFilter == _DishStatusFilter.soldOut,
                  onTap: () =>
                      setState(() => _statusFilter = _DishStatusFilter.soldOut),
                ),
                _StatTile(
                  icon: Icons.visibility_off_outlined,
                  label: '已下架',
                  value: '$offSaleCount',
                  color: context.v21Ink3,
                  selected: _statusFilter == _DishStatusFilter.offSale,
                  onTap: () =>
                      setState(() => _statusFilter = _DishStatusFilter.offSale),
                ),
              ];
              if (narrow) {
                return Wrap(
                  spacing: 10,
                  runSpacing: 10,
                  children: [
                    for (final t in tiles) SizedBox(width: 170, child: t),
                  ],
                );
              }
              return Row(
                children: [
                  for (var i = 0; i < tiles.length; i++) ...[
                    Expanded(child: tiles[i]),
                    if (i < tiles.length - 1) const SizedBox(width: 12),
                  ],
                ],
              );
            },
          ),
          const SizedBox(height: 14),

          if (_error != null) ...[
            V21ErrorBanner(message: _error!, onRetry: _loadAll),
            const SizedBox(height: 12),
          ],

          // 2. Main Split Workspace (Left Category Sidebar + Right Product List)
          Expanded(
            child: LayoutBuilder(
              builder: (context, constraints) {
                final showSidebar = constraints.maxWidth >= 860;
                return Row(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    if (showSidebar) ...[
                      SizedBox(
                        width: 210,
                        child: _buildCategorySidebar(context),
                      ),
                      const SizedBox(width: 14),
                    ],
                    Expanded(
                      child: Container(
                        decoration: BoxDecoration(
                          color: context.v21Surface,
                          borderRadius: BorderRadius.circular(12),
                          border: Border.all(color: context.v21Border),
                        ),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.stretch,
                          children: [
                            _buildToolbar(context, showCategoryChips: !showSidebar),
                            Divider(height: 1, color: context.v21Border),
                            Expanded(
                              child: _loading
                                  ? const Center(
                                      child: CircularProgressIndicator(),
                                    )
                                  : visible.isEmpty
                                      ? Center(
                                          child: V21EmptyBox(
                                            title: _dishes.isEmpty
                                                ? '当前门店暂无商品'
                                                : '没有匹配筛选条件的商品',
                                            subtitle: _dishes.isEmpty
                                                ? '可点击右上角「新增商品」或「从总部导入」快速建档'
                                                : '试试切换分类或清空搜索关键词',
                                          ),
                                        )
                                      : _cardView
                                          ? _buildCardGrid(context, visible)
                                          : _buildTableView(context, visible),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ],
                );
              },
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildCategorySidebar(BuildContext context) {
    return Container(
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: context.v21Border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(14, 12, 10, 10),
            child: Row(
              children: [
                Text(
                  '商品分类',
                  style: TextStyle(
                    fontSize: 13.5,
                    fontWeight: FontWeight.w700,
                    color: context.v21Ink,
                  ),
                ),
                const Spacer(),
                if (widget.onManageCategories != null)
                  InkWell(
                    onTap: widget.onManageCategories,
                    borderRadius: BorderRadius.circular(6),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 6,
                        vertical: 3,
                      ),
                      child: Text(
                        '管理',
                        style: TextStyle(
                          fontSize: 12,
                          color: context.v21Accent,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                  ),
              ],
            ),
          ),
          Divider(height: 1, color: context.v21Border),
          Expanded(
            child: ListView(
              padding: const EdgeInsets.all(8),
              children: [
                _categoryTile(
                  context,
                  label: '全部分类',
                  count: _dishes.length,
                  selected: _selectedCategoryId == null,
                  onTap: () => setState(() => _selectedCategoryId = null),
                ),
                const SizedBox(height: 2),
                for (final c in _categories)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 2),
                    child: _categoryTile(
                      context,
                      label: v21Str(c['label'] ?? c['name'], '未命名'),
                      count: _countByCategory(v21Int(c['id'])),
                      selected: _selectedCategoryId == v21Int(c['id']),
                      onTap: () =>
                          setState(() => _selectedCategoryId = v21Int(c['id'])),
                    ),
                  ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _categoryTile(
    BuildContext context, {
    required String label,
    required int count,
    required bool selected,
    required VoidCallback onTap,
  }) {
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(8),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 9),
        decoration: BoxDecoration(
          color: selected
              ? context.v21Primary.withValues(alpha: 0.09)
              : Colors.transparent,
          borderRadius: BorderRadius.circular(8),
        ),
        child: Row(
          children: [
            Expanded(
              child: Text(
                label,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(
                  fontSize: 13,
                  fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
                  color: selected ? context.v21Primary : context.v21Ink,
                ),
              ),
            ),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 1.5),
              decoration: BoxDecoration(
                color: selected
                    ? context.v21Primary.withValues(alpha: 0.14)
                    : context.v21Subtle,
                borderRadius: BorderRadius.circular(999),
              ),
              child: Text(
                '$count',
                style: TextStyle(
                  fontSize: 11,
                  fontWeight: FontWeight.w600,
                  color: selected ? context.v21Primary : context.v21Ink3,
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildToolbar(
    BuildContext context, {
    required bool showCategoryChips,
  }) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(14, 12, 14, 12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Wrap(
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
                    width: 260,
                    child: TextField(
                      controller: _searchCtrl,
                      onChanged: (v) => setState(() => _searchQuery = v),
                      decoration: InputDecoration(
                        isDense: true,
                        hintText: '搜索商品名称、编号或标签...',
                        prefixIcon: const Icon(Icons.search_rounded, size: 18),
                        suffixIcon: _searchQuery.isNotEmpty
                            ? IconButton(
                                icon: const Icon(Icons.clear, size: 16),
                                onPressed: () {
                                  _searchCtrl.clear();
                                  setState(() => _searchQuery = '');
                                },
                              )
                            : null,
                      ),
                    ),
                  ),
                  SegmentedButton<bool>(
                    showSelectedIcon: false,
                    style: const ButtonStyle(
                      visualDensity: VisualDensity.compact,
                    ),
                    segments: const [
                      ButtonSegment<bool>(
                        value: false,
                        icon: Icon(Icons.view_list_rounded, size: 16),
                        label: Text('列表'),
                      ),
                      ButtonSegment<bool>(
                        value: true,
                        icon: Icon(Icons.grid_view_rounded, size: 16),
                        label: Text('卡片'),
                      ),
                    ],
                    selected: {_cardView},
                    onSelectionChanged: (s) =>
                        setState(() => _cardView = s.first),
                  ),
                ],
              ),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  IconButton(
                    tooltip: '刷新列表',
                    onPressed: _loading ? null : _loadAll,
                    icon: const Icon(Icons.refresh_rounded, size: 19),
                  ),
                  OutlinedButton.icon(
                    onPressed: _saving ? null : _showHqImportDialog,
                    icon: const Icon(Icons.cloud_download_outlined, size: 16),
                    label: const Text('从总部导入'),
                  ),
                  FilledButton.icon(
                    onPressed: _saving ? null : () => _showDishEditorDialog(),
                    icon: const Icon(Icons.add_rounded, size: 17),
                    label: const Text('新增商品'),
                  ),
                ],
              ),
            ],
          ),
          if (showCategoryChips && _categories.isNotEmpty) ...[
            const SizedBox(height: 10),
            SingleChildScrollView(
              scrollDirection: Axis.horizontal,
              child: Row(
                children: [
                  Padding(
                    padding: const EdgeInsets.only(right: 6),
                    child: ChoiceChip(
                      label: Text('全部 (${_dishes.length})'),
                      selected: _selectedCategoryId == null,
                      onSelected: (_) =>
                          setState(() => _selectedCategoryId = null),
                    ),
                  ),
                  for (final c in _categories)
                    Padding(
                      padding: const EdgeInsets.only(right: 6),
                      child: ChoiceChip(
                        label: Text(
                          '${v21Str(c['label'] ?? c['name'])} (${_countByCategory(v21Int(c['id']))})',
                        ),
                        selected: _selectedCategoryId == v21Int(c['id']),
                        onSelected: (_) => setState(
                          () => _selectedCategoryId = v21Int(c['id']),
                        ),
                      ),
                    ),
                ],
              ),
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildTableView(
    BuildContext context,
    List<Map<String, dynamic>> dishes,
  ) {
    return LayoutBuilder(
      builder: (ctx, constraints) {
        final minW = constraints.maxWidth > 900 ? constraints.maxWidth : 900.0;
        return Scrollbar(
          thumbVisibility: true,
          child: SingleChildScrollView(
            child: SingleChildScrollView(
              scrollDirection: Axis.horizontal,
              child: ConstrainedBox(
                constraints: BoxConstraints(minWidth: minW),
                child: DataTable(
                  headingRowHeight: 42,
                  dataRowMinHeight: 62,
                  dataRowMaxHeight: 72,
                  horizontalMargin: 16,
                  columnSpacing: 20,
                  headingRowColor: WidgetStatePropertyAll(context.v21Subtle),
                  columns: const [
                    DataColumn(label: Text('商品信息')),
                    DataColumn(label: Text('分类')),
                    DataColumn(label: Text('售价 / 单位'), numeric: true),
                    DataColumn(label: Text('门店库存')),
                    DataColumn(label: Text('上下架')),
                    DataColumn(label: Text('售罄状态')),
                    DataColumn(label: Text('操作')),
                  ],
                  rows: [
                    for (final d in dishes) _buildDishDataRow(context, d),
                  ],
                ),
              ),
            ),
          ),
        );
      },
    );
  }

  DataRow _buildDishDataRow(BuildContext context, Map<String, dynamic> d) {
    final id = v21Int(d['id']);
    final name = v21Str(d['name'], '未命名商品');
    final price = _toDouble(d['unitprice']);
    final unit = v21Str(d['unit'], '份');
    final stock = _stockOf(d);
    final onSale = _isOnSale(d);
    final soldOut = _isSoldOut(d);
    final recTag = v21Str(d['recommend_tag']);
    final spec = v21Str(d['specification']);

    return DataRow(
      cells: [
        DataCell(
          Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              _DishThumb(
                imageUrl: _resolveImageUrl(v21Str(d['image'])),
                size: 44,
              ),
              const SizedBox(width: 10),
              ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 230),
                child: Column(
                  mainAxisAlignment: MainAxisAlignment.center,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Flexible(
                          child: Text(
                            name,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                              fontSize: 13.5,
                              fontWeight: FontWeight.w700,
                              color: context.v21Ink,
                            ),
                          ),
                        ),
                        if (recTag.isNotEmpty) ...[
                          const SizedBox(width: 6),
                          V21Badge(recTag, tone: V21Tone.warn),
                        ],
                      ],
                    ),
                    const SizedBox(height: 2),
                    Text(
                      spec.isNotEmpty ? '#$id · $spec' : '#$id',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(fontSize: 11.5, color: context.v21Ink3),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        DataCell(
          V21Badge(_categoryNameOf(d), tone: V21Tone.neutral),
        ),
        DataCell(
          Text(
            '¥${price.toStringAsFixed(2)} / $unit',
            style: TextStyle(
              fontSize: 13.5,
              fontWeight: FontWeight.w700,
              color: context.v21Ink,
            ),
          ),
        ),
        DataCell(
          InkWell(
            onTap: _saving ? null : () => _quickEditStock(d),
            borderRadius: BorderRadius.circular(6),
            child: Container(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
              decoration: BoxDecoration(
                color: stock == 0
                    ? context.v21DangerBg
                    : (stock > 0 && stock <= 5)
                        ? context.v21WarnBg
                        : context.v21Subtle,
                borderRadius: BorderRadius.circular(6),
                border: Border.all(
                  color: stock == 0
                      ? context.v21Danger.withValues(alpha: 0.4)
                      : context.v21Border,
                ),
              ),
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(
                    stock < 0 ? '不限量' : '$stock 份',
                    style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                      color: stock == 0
                          ? context.v21Danger
                          : (stock > 0 && stock <= 5)
                              ? context.v21Warn
                              : context.v21Ink,
                    ),
                  ),
                  const SizedBox(width: 4),
                  Icon(Icons.edit_outlined, size: 12, color: context.v21Ink3),
                ],
              ),
            ),
          ),
        ),
        DataCell(
          Switch(
            value: onSale,
            activeThumbColor: const Color(0xFF15803D),
            onChanged: _saving ? null : (v) => _toggleOnSale(d, v),
          ),
        ),
        DataCell(
          InkWell(
            onTap: _saving ? null : () => _toggleSoldOut(d, !soldOut),
            borderRadius: BorderRadius.circular(999),
            child: V21Badge(
              soldOut ? '已售罄' : '供应正常',
              tone: soldOut ? V21Tone.danger : V21Tone.ok,
            ),
          ),
        ),
        DataCell(
          Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextButton(
                onPressed: _saving ? null : () => _showDishEditorDialog(d),
                child: const Text('编辑'),
              ),
              TextButton(
                style: TextButton.styleFrom(foregroundColor: context.v21Danger),
                onPressed: _saving ? null : () => _deleteDish(d),
                child: const Text('删除'),
              ),
            ],
          ),
        ),
      ],
    );
  }

  Widget _buildCardGrid(
    BuildContext context,
    List<Map<String, dynamic>> dishes,
  ) {
    return GridView.builder(
      padding: const EdgeInsets.all(14),
      gridDelegate: const SliverGridDelegateWithMaxCrossAxisExtent(
        maxCrossAxisExtent: 280,
        mainAxisExtent: 224,
        crossAxisSpacing: 12,
        mainAxisSpacing: 12,
      ),
      itemCount: dishes.length,
      itemBuilder: (ctx, i) {
        final d = dishes[i];
        final name = v21Str(d['name'], '未命名商品');
        final price = _toDouble(d['unitprice']);
        final unit = v21Str(d['unit'], '份');
        final stock = _stockOf(d);
        final onSale = _isOnSale(d);
        final soldOut = _isSoldOut(d);
        final recTag = v21Str(d['recommend_tag']);

        return Container(
          decoration: BoxDecoration(
            color: context.v21Surface,
            borderRadius: BorderRadius.circular(11),
            border: Border.all(color: context.v21Border),
          ),
          clipBehavior: Clip.antiAlias,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Expanded(
                child: Padding(
                  padding: const EdgeInsets.all(11),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          _DishThumb(
                            imageUrl: _resolveImageUrl(v21Str(d['image'])),
                            size: 56,
                          ),
                          const SizedBox(width: 10),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  name,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(
                                    fontSize: 14,
                                    fontWeight: FontWeight.w700,
                                    color: context.v21Ink,
                                  ),
                                ),
                                const SizedBox(height: 3),
                                Text(
                                  '¥${price.toStringAsFixed(2)} / $unit',
                                  style: TextStyle(
                                    fontSize: 15,
                                    fontWeight: FontWeight.w800,
                                    color: context.v21Primary,
                                  ),
                                ),
                                const SizedBox(height: 4),
                                Wrap(
                                  spacing: 4,
                                  runSpacing: 4,
                                  children: [
                                    V21Badge(_categoryNameOf(d)),
                                    if (recTag.isNotEmpty)
                                      V21Badge(recTag, tone: V21Tone.warn),
                                  ],
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                      const Spacer(),
                      Row(
                        children: [
                          InkWell(
                            onTap: _saving ? null : () => _quickEditStock(d),
                            child: Text(
                              stock < 0 ? '库存：不限量' : '库存：$stock 份',
                              style: TextStyle(
                                fontSize: 12,
                                color: stock == 0
                                    ? context.v21Danger
                                    : context.v21Ink2,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                          ),
                          const Spacer(),
                          InkWell(
                            onTap: _saving
                                ? null
                                : () => _toggleSoldOut(d, !soldOut),
                            child: V21Badge(
                              soldOut ? '已售罄' : '可售',
                              tone: soldOut ? V21Tone.danger : V21Tone.ok,
                            ),
                          ),
                        ],
                      ),
                    ],
                  ),
                ),
              ),
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                decoration: BoxDecoration(
                  color: context.v21Subtle,
                  border: Border(top: BorderSide(color: context.v21Border)),
                ),
                child: Row(
                  children: [
                    Text(
                      onSale ? '在售' : '已下架',
                      style: TextStyle(
                        fontSize: 12,
                        fontWeight: FontWeight.w600,
                        color: onSale
                            ? const Color(0xFF15803D)
                            : context.v21Ink3,
                      ),
                    ),
                    Transform.scale(
                      scale: 0.78,
                      child: Switch(
                        value: onSale,
                        activeThumbColor: const Color(0xFF15803D),
                        onChanged: _saving ? null : (v) => _toggleOnSale(d, v),
                      ),
                    ),
                    const Spacer(),
                    IconButton(
                      tooltip: '编辑',
                      visualDensity: VisualDensity.compact,
                      onPressed: _saving ? null : () => _showDishEditorDialog(d),
                      icon: const Icon(Icons.edit_outlined, size: 17),
                    ),
                    IconButton(
                      tooltip: '删除',
                      visualDensity: VisualDensity.compact,
                      onPressed: _saving ? null : () => _deleteDish(d),
                      icon: Icon(
                        Icons.delete_outline_rounded,
                        size: 17,
                        color: context.v21Danger,
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
        );
      },
    );
  }
}

class _StatTile extends StatelessWidget {
  const _StatTile({
    required this.icon,
    required this.label,
    required this.value,
    required this.color,
    required this.selected,
    required this.onTap,
  });

  final IconData icon;
  final String label;
  final String value;
  final Color color;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(11),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        decoration: BoxDecoration(
          color: selected ? color.withValues(alpha: 0.06) : context.v21Surface,
          borderRadius: BorderRadius.circular(11),
          border: Border.all(
            color: selected ? color.withValues(alpha: 0.55) : context.v21Border,
            width: selected ? 1.4 : 1,
          ),
        ),
        child: Row(
          children: [
            Container(
              width: 36,
              height: 36,
              decoration: BoxDecoration(
                color: color.withValues(alpha: 0.1),
                borderRadius: BorderRadius.circular(9),
              ),
              child: Icon(icon, size: 19, color: color),
            ),
            const SizedBox(width: 12),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    label,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(fontSize: 12, color: context.v21Ink3),
                  ),
                  const SizedBox(height: 2),
                  Text(
                    value,
                    style: TextStyle(
                      fontSize: 20,
                      fontWeight: FontWeight.w800,
                      color: color,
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
}

class _DishThumb extends StatelessWidget {
  const _DishThumb({required this.imageUrl, required this.size});

  final String imageUrl;
  final double size;

  @override
  Widget build(BuildContext context) {
    return ClipRRect(
      borderRadius: BorderRadius.circular(8),
      child: Container(
        width: size,
        height: size,
        color: context.v21Subtle,
        alignment: Alignment.center,
        child: imageUrl.isEmpty
            ? Icon(
                Icons.fastfood_outlined,
                size: size * 0.45,
                color: context.v21Ink3,
              )
            : Image.network(
                imageUrl,
                width: size,
                height: size,
                fit: BoxFit.cover,
                errorBuilder: (_, _, _) => Icon(
                  Icons.fastfood_outlined,
                  size: size * 0.45,
                  color: context.v21Ink3,
                ),
              ),
      ),
    );
  }
}
