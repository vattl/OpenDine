import 'package:flutter/material.dart';

import '../../../core/app_state.dart';
import '../../../core/formatters.dart';
import '../../reports/data/report_repository.dart';
import '../../reports/domain/dashboard_report.dart';
import '../data/catalog_repository.dart';
import '../domain/catalog_models.dart';

class CatalogFinancePage extends StatefulWidget {
  const CatalogFinancePage({
    super.key,
    required this.appState,
    required this.repository,
    required this.reportRepository,
  });

  final AppState appState;
  final CatalogRepository repository;
  final ReportRepository reportRepository;

  @override
  State<CatalogFinancePage> createState() => _CatalogFinancePageState();
}

class _CatalogFinancePageState extends State<CatalogFinancePage> {
  final dishIdController = TextEditingController();
  DishShopStock? stock;
  DashboardReport? report;
  bool loading = false;
  String? error;

  static const List<Map<String, dynamic>> _presetDishes = [
    {'id': 1, 'name': '招牌羊肉串'},
    {'id': 2, 'name': '秘制牛肉串'},
    {'id': 3, 'name': '鲜烤生蚝'},
    {'id': 4, 'name': '精酿原浆啤酒'},
    {'id': 5, 'name': '特色烤鸡翅'},
    {'id': 101, 'name': '锡纸金针菇'},
  ];

  @override
  void initState() {
    super.initState();
    _loadReport();
  }

  @override
  void didUpdateWidget(covariant CatalogFinancePage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.appState.currentShopId != widget.appState.currentShopId) {
      stock = null;
      _loadReport();
    }
  }

  @override
  void dispose() {
    dishIdController.dispose();
    super.dispose();
  }

  Future<void> _loadReport() async {
    final shopId = widget.appState.currentShopId;
    if (shopId == null) return;
    try {
      final next = await widget.reportRepository.loadDashboard(shopId: shopId);
      if (mounted) setState(() => report = next);
    } catch (_) {
      if (mounted) setState(() => report = null);
    }
  }

  Future<void> _loadStock([int? presetId]) async {
    if (presetId != null) {
      dishIdController.text = '$presetId';
    }
    final shopId = widget.appState.currentShopId;
    final dishId = int.tryParse(dishIdController.text.trim());
    if (shopId == null || dishId == null) {
      setState(() => error = '请输入有效菜品 ID 或点击下方预设菜品');
      return;
    }
    setState(() {
      loading = true;
      error = null;
    });
    try {
      final next = await widget.repository.loadDishStock(
        dishId: dishId,
        shopId: shopId,
      );
      if (mounted) setState(() => stock = next);
    } catch (e) {
      if (mounted) setState(() => error = '$e');
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  Future<void> _updateOnSale(bool value) async {
    final current = stock;
    if (current == null) return;
    setState(() => loading = true);
    try {
      final next = await widget.repository.updateOnSale(
        stock: current,
        onsale: value,
      );
      if (mounted) {
        setState(() => stock = next);
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(value ? '菜品已成功上架' : '菜品已设为下架'),
            duration: const Duration(seconds: 2),
          ),
        );
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('操作失败: $e'), backgroundColor: Colors.red),
        );
      }
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  Future<void> _updateSoldOut(bool value) async {
    final current = stock;
    if (current == null) return;
    setState(() => loading = true);
    try {
      final next = await widget.repository.updateSoldOut(
        stock: current,
        soldOut: value,
      );
      if (mounted) {
        setState(() => stock = next);
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(value ? '菜品已设为售罄' : '菜品已恢复正常供应'),
            duration: const Duration(seconds: 2),
          ),
        );
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('操作失败: $e'), backgroundColor: Colors.red),
        );
      }
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final current = stock;
    final shopName = widget.appState.currentShop?.name ?? '未选择门店';

    return ListView(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
      children: [
        // Hero Header
        Container(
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
                children: [
                  Container(
                    padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                    decoration: BoxDecoration(
                      color: const Color(0xffea580c),
                      borderRadius: BorderRadius.circular(6),
                    ),
                    child: const Text(
                      '商品供应链',
                      style: TextStyle(
                        color: Colors.white,
                        fontSize: 11,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                  ),
                  const SizedBox(width: 8),
                  Text(
                    '菜品管理与库存售罄调度中心',
                    style: Theme.of(context).textTheme.headlineSmall?.copyWith(
                      color: Colors.white,
                      fontWeight: FontWeight.w800,
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 8),
              const Text(
                '针对当前门店独立管理菜品上下架、临时售罄与安全库存。读写 t_dish_shop 门店维度，实现菜品在各分店维度的独立精准控制。',
                style: TextStyle(color: Color(0xff94a3b8), fontSize: 13),
              ),
              const SizedBox(height: 14),
              Wrap(
                spacing: 10,
                runSpacing: 10,
                children: [
                  _HeaderChip(
                    icon: Icons.storefront_outlined,
                    label: '当前门店',
                    value: shopName,
                  ),
                  const _HeaderChip(
                    icon: Icons.inventory_2_outlined,
                    label: '操作目标表',
                    value: 't_dish_shop',
                  ),
                  const _HeaderChip(
                    icon: Icons.verified_user_outlined,
                    label: '权限代码',
                    value: 'dish:manage',
                  ),
                ],
              ),
            ],
          ),
        ),
        const SizedBox(height: 16),

        // Search & Preset Dish Bar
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
                const Row(
                  children: [
                    Icon(Icons.manage_search, color: Color(0xffea580c)),
                    SizedBox(width: 8),
                    Text(
                      '菜品查询',
                      style: TextStyle(fontWeight: FontWeight.bold, fontSize: 15),
                    ),
                  ],
                ),
                const SizedBox(height: 12),
                Wrap(
                  spacing: 12,
                  runSpacing: 12,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    SizedBox(
                      width: 220,
                      child: TextField(
                        controller: dishIdController,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: '菜品编号 (Dish ID)',
                          hintText: '如 1, 2, 3...',
                          prefixIcon: Icon(Icons.tag, size: 18),
                        ),
                        keyboardType: TextInputType.number,
                        onSubmitted: (_) => _loadStock(),
                      ),
                    ),
                    FilledButton.icon(
                      onPressed: loading ? null : () => _loadStock(),
                      icon: loading
                          ? const SizedBox(
                              width: 14,
                              height: 14,
                              child: CircularProgressIndicator(
                                strokeWidth: 2,
                                color: Colors.white,
                              ),
                            )
                          : const Icon(Icons.search, size: 16),
                      label: const Text('查询门店库存'),
                      style: FilledButton.styleFrom(
                        backgroundColor: const Color(0xff0f172a),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 14),
                Row(
                  crossAxisAlignment: CrossAxisAlignment.center,
                  children: [
                    Text(
                      '快捷预设菜品：',
                      style: TextStyle(
                        fontSize: 12,
                        color: Colors.grey.shade600,
                        fontWeight: FontWeight.w500,
                      ),
                    ),
                    Expanded(
                      child: Wrap(
                        spacing: 8,
                        runSpacing: 6,
                        children: [
                          for (final preset in _presetDishes)
                            ActionChip(
                              avatar: const Icon(Icons.fastfood_outlined, size: 14),
                              label: Text('${preset['name']} (#${preset['id']})'),
                              onPressed: loading
                                  ? null
                                  : () => _loadStock(preset['id'] as int),
                              backgroundColor: Colors.grey.shade50,
                              side: BorderSide(color: Colors.grey.shade300),
                            ),
                        ],
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),

        if (error != null) ...[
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
                      error!,
                      style: const TextStyle(color: Color(0xffb91c1c), fontSize: 13),
                    ),
                  ),
                ],
              ),
            ),
          ),
        ],

        const SizedBox(height: 16),

        // KPI Summary Cards
        Wrap(
          spacing: 12,
          runSpacing: 12,
          children: [
            _KpiCard(
              icon: Icons.monetization_on_outlined,
              iconColor: const Color(0xff0284c7),
              title: '门店营业净额',
              value: report == null ? '-' : money(report!.businessRevenueNet),
              caption: '门店今日净销售额',
            ),
            _KpiCard(
              icon: Icons.inventory_outlined,
              iconColor: const Color(0xff16a34a),
              title: '菜品库存余额',
              value: current == null ? '-' : '${current.stock} 份',
              caption: current == null
                  ? '请先查询具体菜品'
                  : current.stock <= 5
                      ? '⚠️ 库存偏低'
                      : '库存充足',
            ),
            _KpiCard(
              icon: Icons.toggle_on_outlined,
              iconColor: const Color(0xffea580c),
              title: '上下架展示状态',
              value: current == null
                  ? '-'
                  : current.onsale
                      ? '在售中'
                      : '已下架',
              caption: current == null
                  ? '等待载入'
                  : current.onsale
                      ? '顾客可正常点选'
                      : '点餐端隐藏不展示',
            ),
            _KpiCard(
              icon: Icons.block_outlined,
              iconColor: const Color(0xff9333ea),
              title: '售罄熔断状态',
              value: current == null
                  ? '-'
                  : current.soldOut
                      ? '已售罄'
                      : '供应正常',
              caption: current == null
                  ? '等待载入'
                  : current.soldOut
                      ? '点餐端标记售罄禁用'
                      : '正常出餐供货',
            ),
          ],
        ),

        const SizedBox(height: 16),

        // Interactive Operation Panel for Currently Selected Dish
        if (current != null)
          Card(
            elevation: 0,
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(12),
              side: const BorderSide(color: Color(0xfffed7aa)),
            ),
            color: const Color(0xfffffbeb),
            child: Padding(
              padding: const EdgeInsets.all(20),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      const Icon(Icons.edit_calendar_outlined,
                          color: Color(0xffea580c)),
                      const SizedBox(width: 8),
                      Text(
                        '菜品状态调度 · 门店 #${current.shopId} / 菜品 #${current.dishId}',
                        style: const TextStyle(
                          fontSize: 16,
                          fontWeight: FontWeight.bold,
                          color: Color(0xff9a3412),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 16),
                  Wrap(
                    spacing: 24,
                    runSpacing: 16,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      // Onsale Switch Control
                      Container(
                        padding: const EdgeInsets.all(14),
                        decoration: BoxDecoration(
                          color: Colors.white,
                          borderRadius: BorderRadius.circular(10),
                          border: Border.all(color: Colors.amber.shade200),
                        ),
                        child: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                const Text(
                                  '上下架控制',
                                  style: TextStyle(
                                    fontWeight: FontWeight.bold,
                                    fontSize: 14,
                                  ),
                                ),
                                const SizedBox(height: 4),
                                Text(
                                  current.onsale ? '当前状态：上架可点' : '当前状态：已下架隐藏',
                                  style: TextStyle(
                                    fontSize: 12,
                                    color: current.onsale
                                        ? const Color(0xff16a34a)
                                        : Colors.grey.shade600,
                                  ),
                                ),
                              ],
                            ),
                            const SizedBox(width: 20),
                            Switch(
                              value: current.onsale,
                              activeThumbColor: const Color(0xff16a34a),
                              onChanged: loading ? null : _updateOnSale,
                            ),
                          ],
                        ),
                      ),

                      // Sold Out Switch Control
                      Container(
                        padding: const EdgeInsets.all(14),
                        decoration: BoxDecoration(
                          color: Colors.white,
                          borderRadius: BorderRadius.circular(10),
                          border: Border.all(color: Colors.amber.shade200),
                        ),
                        child: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                const Text(
                                  '售罄熔断控制',
                                  style: TextStyle(
                                    fontWeight: FontWeight.bold,
                                    fontSize: 14,
                                  ),
                                ),
                                const SizedBox(height: 4),
                                Text(
                                  current.soldOut ? '当前状态：已售罄标记' : '当前状态：供应正常',
                                  style: TextStyle(
                                    fontSize: 12,
                                    color: current.soldOut
                                        ? const Color(0xffdc2626)
                                        : const Color(0xff16a34a),
                                  ),
                                ),
                              ],
                            ),
                            const SizedBox(width: 20),
                            Switch(
                              value: current.soldOut,
                              activeThumbColor: const Color(0xffdc2626),
                              onChanged: loading ? null : _updateSoldOut,
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),

        const SizedBox(height: 16),

        // Invariant & Architecture Banner
        Card(
          elevation: 0,
          color: Colors.grey.shade50,
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(12),
            side: BorderSide(color: Colors.grey.shade200),
          ),
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Icon(Icons.shield_outlined, color: Color(0xff0284c7), size: 22),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Text(
                        '业务不变式与安全守则：',
                        style: TextStyle(
                          fontWeight: FontWeight.bold,
                          color: Color(0xff0f172a),
                        ),
                      ),
                      const SizedBox(height: 6),
                      Text(
                        '1. 菜品库存读写 t_dish_shop 门店维度；\n'
                        '2. 上下架不误改售罄，售罄不误改上下架（遵循独立状态机隔离）；\n'
                        '3. 总部模板菜品导入后，在各门店独立生成专属库存记录，防止跨店库存污染。',
                        style: TextStyle(
                          fontSize: 13,
                          color: Colors.grey.shade700,
                          height: 1.5,
                        ),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
        const SizedBox(height: 32),
      ],
    );
  }
}

class _HeaderChip extends StatelessWidget {
  const _HeaderChip({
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
          Text(
            value,
            style: const TextStyle(
              color: Colors.white,
              fontWeight: FontWeight.w600,
              fontSize: 12,
            ),
          ),
        ],
      ),
    );
  }
}

class _KpiCard extends StatelessWidget {
  const _KpiCard({
    required this.icon,
    required this.iconColor,
    required this.title,
    required this.value,
    required this.caption,
  });

  final IconData icon;
  final Color iconColor;
  final String title;
  final String value;
  final String caption;

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      width: 220,
      child: Card(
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
              Row(
                children: [
                  Icon(icon, size: 18, color: iconColor),
                  const SizedBox(width: 6),
                  Text(
                    title,
                    style: TextStyle(
                      fontSize: 13,
                      fontWeight: FontWeight.w600,
                      color: Colors.grey.shade700,
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 12),
              Text(
                value,
                style: const TextStyle(
                  fontSize: 22,
                  fontWeight: FontWeight.w800,
                  color: Color(0xff0f172a),
                ),
              ),
              const SizedBox(height: 6),
              Text(
                caption,
                style: TextStyle(fontSize: 12, color: Colors.grey.shade500),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
