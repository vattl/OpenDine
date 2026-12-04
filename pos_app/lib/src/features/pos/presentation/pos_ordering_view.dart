import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../cashier_shell/presentation/cashier_tokens.dart';
import '../../mobile/responsive/breakpoints.dart';
import '../domain/pos_models.dart';
import 'pos_notice_dialog.dart';


class _OrderingTouchMetrics {
  const _OrderingTouchMetrics({
    required this.isCompact,
    required this.effectiveScale,
    required this.categoryMinWidth,
    required this.categoryMinHeight,
    required this.minButtonWidth,
    required this.minButtonHeight,
  });

  final bool isCompact;
  final double effectiveScale;
  final double categoryMinWidth;
  final double categoryMinHeight;
  final double minButtonWidth;
  final double minButtonHeight;

  factory _OrderingTouchMetrics.of(BuildContext context) {
    final isCompact = context.isCompact || context.isPhoneLandscape;
    final effectiveScale = _orderingEffectiveScale(context);
    if (isCompact) {
      const catW = 96.0;
      const catH = 48.0;
      return const _OrderingTouchMetrics(
        isCompact: true,
        effectiveScale: 1.0,
        categoryMinWidth: catW,
        categoryMinHeight: catH,
        minButtonWidth: catW * 2 / 3,
        minButtonHeight: catH * 2 / 3,
      );
    }
    // 标准最小分类按钮规格：正常桌面 148×74；高缩放小屏按实际缩放比补偿至 >=72×50 逻辑 dp
    final catW = math.max(148.0, 72.0 / effectiveScale).clamp(148.0, 180.0);
    final catH = math.max(74.0, 50.0 / effectiveScale).clamp(74.0, 128.0);
    return _OrderingTouchMetrics(
      isCompact: false,
      effectiveScale: effectiveScale,
      categoryMinWidth: catW,
      categoryMinHeight: catH,
      minButtonWidth: catW * 2 / 3,
      minButtonHeight: catH * 2 / 3,
    );
  }
}

double _orderingEffectiveScale(BuildContext context) {
  final isCompact = context.isCompact || context.isPhoneLandscape;
  if (isCompact) return 1.0;
  final flutterView = View.maybeOf(context);
  final mediaSize = MediaQuery.sizeOf(context);
  if (flutterView != null &&
      !flutterView.physicalSize.isEmpty &&
      flutterView.devicePixelRatio > 0 &&
      mediaSize.width >= 1919.0) {
    final hostLogicalWidth =
        flutterView.physicalSize.width / flutterView.devicePixelRatio;
    final hostLogicalHeight =
        flutterView.physicalSize.height / flutterView.devicePixelRatio;
    final scale = math.min(
      hostLogicalWidth / 1920.0,
      hostLogicalHeight / 1080.0,
    );
    if (scale > 0 && scale < 1.0) {
      return scale;
    }
  }
  return 1.0;
}

double _orderingDesignSize(
  double minRenderedLogical,
  double effectiveScale, {
  double maxDesign = 140.0,
}) {
  return math
      .max(minRenderedLogical, minRenderedLogical / effectiveScale)
      .clamp(minRenderedLogical, maxDesign);
}

class PosOrderingView extends StatefulWidget {
  const PosOrderingView({
    super.key,
    required this.workspace,
    required this.tableNumber,
    required this.submitting,
    required this.addingDishes,
    required this.onBack,
    required this.onSubmit,
    this.onEmptyBack,
    this.packingOrder = false,
  });

  final PosWorkspace workspace;
  final String tableNumber;
  final bool submitting;
  final bool addingDishes;
  final bool packingOrder;
  final VoidCallback onBack;
  final Future<void> Function()? onEmptyBack;
  final Future<void> Function({
    required int diners,
    required String remark,
    required List<PosCartLine> lines,
  })
  onSubmit;

  @override
  State<PosOrderingView> createState() => _PosOrderingViewState();
}

class _PosOrderingViewState extends State<PosOrderingView> {
  PosCart cart = const PosCart();
  int? selectedCategoryId;
  String searchQuery = '';
  String quickFilter = 'all'; // 'all', 'sign', 'instock'
  bool showKeyboard = false;
  late int _diners = widget.workspace.table.people > 0 ? widget.workspace.table.people : 2;
  String _remark = '';

  List<PosDish> get visibleDishes {
    var list = widget.workspace.dishes;
    final categoryId = selectedCategoryId;
    if (categoryId != null) {
      PosCategory? selectedCategory;
      for (final category in widget.workspace.categories) {
        if (category.id == categoryId) {
          selectedCategory = category;
          break;
        }
      }
      if (selectedCategory == null) return const [];
      final currentCategory = selectedCategory;
      final currentCategoryId = currentCategory.id;
      final categoryCode = currentCategory.code.trim();
      list = list
          .where(
            (dish) =>
                dish.categoryId == currentCategoryId ||
                (categoryCode.isNotEmpty &&
                    dish.categoryCode == categoryCode) ||
                dish.categoryCode == currentCategoryId.toString() ||
                (categoryCode.isNotEmpty &&
                    dish.categoryId.toString() == categoryCode),
          )
          .toList(growable: false);
    }
    if (quickFilter == 'sign') {
      list = list
          .where((dish) => dish.isCombo || dish.specGroups.isNotEmpty)
          .toList(growable: false);
    } else if (quickFilter == 'instock') {
      list = list.where((dish) => dish.available).toList(growable: false);
    }
    final query = searchQuery.trim().toLowerCase();
    if (query.isNotEmpty) {
      list = list
          .where(
            (dish) =>
                _dishMatchesSearch(dish.name, query) ||
                _dishCode(dish).toLowerCase().contains(query),
          )
          .toList(growable: false);
    }
    return list;
  }

  int _existingComboQuantity(PosDish dish) {
    if (!widget.addingDishes) return 0;
    final comboId = dish.comboDefinition?.comboId;
    if (comboId == null || comboId <= 0) return 0;
    return widget.workspace.allLines
        .where(
          (line) =>
              line.isComboHeader && !line.isRefunded && line.comboId == comboId,
        )
        .fold(0, (sum, line) => sum + line.quantity);
  }

  int _comboQuantityInOrder(PosDish dish) =>
      _existingComboQuantity(dish) + cart.quantityForDish(dish.id);

  Future<void> _selectDish(PosDish dish) async {
    if (!dish.available) return;
    final combo = dish.comboDefinition;
    final commercialReason = combo?.unavailableReason(
      now: DateTime.now(),
      packingOrder: widget.packingOrder,
    );
    if (commercialReason != null) {
      await showPosNotice(
        context,
        title: '当前不可售',
        message: widget.packingOrder && commercialReason == '仅限堂食'
            ? '当前为打包订单，${dish.name}仅限堂食。'
            : '${dish.name}$commercialReason。',
        tone: PosNoticeTone.warning,
      );
      return;
    }
    final quantityInOrder = _comboQuantityInOrder(dish);
    if (combo?.orderLimitReached(quantityInOrder) == true) {
      await showPosNotice(
        context,
        title: '已达限购上限',
        message: '${dish.name}单单限购 ${combo!.limitPerOrder} 份。',
        tone: PosNoticeTone.warning,
      );
      return;
    }
    final remaining = cart.remainingStock(dish);
    if (remaining != null && remaining <= 0) {
      await _showStockLimit(dish);
      return;
    }
    if (dish.isCombo) {
      final selection = await showDialog<_ComboSelection>(
        context: context,
        barrierDismissible: false,
        barrierColor: const Color(0x4d000000),
        builder: (context) => _ComboSelectionDialog(
          dish: dish,
          menuDishes: widget.workspace.dishes,
          maxQuantity: _comboMaximumQuantity(dish, remaining),
        ),
      );
      if (selection != null && mounted) {
        setState(
          () => cart = cart.add(
            dish,
            selections: selection.specifications,
            comboSelections: selection.comboSelections,
            quantity: selection.quantity,
          ),
        );
      }
      return;
    }
    if (dish.specGroups.isEmpty) {
      setState(() => cart = cart.add(dish));
      return;
    }
    final selection = await showDialog<_SpecificationSelection>(
      context: context,
      barrierDismissible: false,
      barrierColor: const Color(0x4d000000),
      builder: (context) =>
          _SpecificationDialog(dish: dish, maxQuantity: remaining),
    );
    if (selection != null && mounted) {
      setState(
        () => cart = cart.add(
          dish,
          selections: selection.values,
          quantity: selection.quantity,
        ),
      );
    }
  }

  int? _comboMaximumQuantity(PosDish dish, int? stockRemaining) {
    final limit = dish.comboDefinition?.limitPerOrder;
    if (limit == null || limit <= 0) return stockRemaining;
    final commercialRemaining = limit - _comboQuantityInOrder(dish);
    if (stockRemaining == null) return commercialRemaining.clamp(0, 99);
    return stockRemaining < commercialRemaining
        ? stockRemaining
        : commercialRemaining.clamp(0, 99);
  }

  Future<void> _promptEditDiners() async {
    final result = await showDialog<int>(
      context: context,
      builder: (dialogCtx) {
        int selected = _diners;
        return StatefulBuilder(
          builder: (context, setDialogState) {
            final metrics = _OrderingTouchMetrics.of(context);
            return AlertDialog(
              key: const Key('diners-dialog'),
              title: const Text(
                '修改就餐人数',
                style: TextStyle(fontWeight: FontWeight.bold),
              ),
              content: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 520, maxHeight: 380),
                child: SingleChildScrollView(
                  child: Wrap(
                    spacing: 10,
                    runSpacing: 10,
                    children: List.generate(12, (index) {
                      final num = index + 1;
                      final active = selected == num;
                      return Material(
                        color: active
                            ? context.cashier.selected
                            : context.cashier.surface,
                        borderRadius: BorderRadius.circular(8),
                        child: InkWell(
                          key: Key('diners-option-$num'),
                          onTap: () => setDialogState(() => selected = num),
                          borderRadius: BorderRadius.circular(8),
                          child: Container(
                            constraints: BoxConstraints(
                              minWidth: metrics.minButtonWidth,
                              minHeight: metrics.minButtonHeight,
                            ),
                            padding: const EdgeInsets.symmetric(horizontal: 10),
                            decoration: BoxDecoration(
                              borderRadius: BorderRadius.circular(8),
                              border: Border.all(
                                color: active
                                    ? context.cashier.selected
                                    : context.cashier.border,
                              ),
                            ),
                            child: Center(
                              widthFactor: 1,
                              heightFactor: 1,
                              child: Text(
                                '$num人',
                                style: TextStyle(
                                  fontSize: 15,
                                  fontWeight: FontWeight.bold,
                                  color: active
                                      ? Colors.white
                                      : context.cashier.ink,
                                ),
                              ),
                            ),
                          ),
                        ),
                      );
                    }),
                  ),
                ),
              ),
              actions: [
                TextButton(
                  key: const Key('diners-cancel'),
                  onPressed: () => Navigator.of(dialogCtx).pop(),
                  style: TextButton.styleFrom(
                    minimumSize: Size(
                      metrics.minButtonWidth,
                      metrics.minButtonHeight,
                    ),
                    padding: const EdgeInsets.symmetric(horizontal: 16),
                  ),
                  child: const Text('取消'),
                ),
                FilledButton(
                  key: const Key('diners-confirm'),
                  onPressed: () => Navigator.of(dialogCtx).pop(selected),
                  style: FilledButton.styleFrom(
                    minimumSize: Size(
                      metrics.minButtonWidth,
                      metrics.minButtonHeight,
                    ),
                    padding: const EdgeInsets.symmetric(horizontal: 18),
                  ),
                  child: const Text('确定'),
                ),
              ],
            );
          },
        );
      },
    );
    if (result != null && mounted) {
      setState(() => _diners = result);
    }
  }

  Future<void> _promptEditRemark() async {
    final controller = TextEditingController(text: _remark);
    final result = await showDialog<String>(
      context: context,
      builder: (dialogCtx) {
        final metrics = _OrderingTouchMetrics.of(dialogCtx);
        return AlertDialog(
          key: const Key('remark-dialog'),
          title: const Text(
            '整单备注',
            style: TextStyle(fontWeight: FontWeight.bold),
          ),
          content: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 560, maxHeight: 420),
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  TextField(
                    key: const Key('remark-input'),
                    controller: controller,
                    autofocus: true,
                    decoration: const InputDecoration(
                      hintText: '请输入整单备注 (如：少盐、不要香菜、加急等)',
                      border: OutlineInputBorder(),
                    ),
                    maxLines: 3,
                  ),
                  const SizedBox(height: 12),
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    children: ['少辣', '微辣', '免葱姜蒜', '少盐少油', '打包带走', '加急']
                        .map(
                          (tag) => OutlinedButton(
                            key: Key('remark-quick-tag-$tag'),
                            onPressed: () {
                              if (controller.text.isEmpty) {
                                controller.text = tag;
                              } else {
                                controller.text = '${controller.text} $tag';
                              }
                            },
                            style: OutlinedButton.styleFrom(
                              foregroundColor: context.cashier.ink,
                              side: BorderSide(color: context.cashier.border),
                              backgroundColor: context.cashier.subtle,
                              minimumSize: Size(
                                metrics.minButtonWidth,
                                metrics.minButtonHeight,
                              ),
                              padding: const EdgeInsets.symmetric(
                                horizontal: 12,
                                vertical: 8,
                              ),
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(8),
                              ),
                            ),
                            child: Text(
                              tag,
                              style: const TextStyle(
                                fontSize: 13.5,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                          ),
                        )
                        .toList(),
                  ),
                ],
              ),
            ),
          ),
          actions: [
            TextButton(
              key: const Key('remark-cancel'),
              onPressed: () => Navigator.of(dialogCtx).pop(),
              style: TextButton.styleFrom(
                minimumSize: Size(
                  metrics.minButtonWidth,
                  metrics.minButtonHeight,
                ),
                padding: const EdgeInsets.symmetric(horizontal: 16),
              ),
              child: const Text('取消'),
            ),
            FilledButton(
              key: const Key('remark-confirm'),
              onPressed: () =>
                  Navigator.of(dialogCtx).pop(controller.text.trim()),
              style: FilledButton.styleFrom(
                minimumSize: Size(
                  metrics.minButtonWidth,
                  metrics.minButtonHeight,
                ),
                padding: const EdgeInsets.symmetric(horizontal: 18),
              ),
              child: const Text('确定'),
            ),
          ],
        );
      },
    );
    if (result != null && mounted) {
      setState(() => _remark = result);
    }
  }

  Future<void> _submit() async {
    if (cart.lines.isEmpty) {
      await showPosNotice(
        context,
        title: '请选择菜品',
        message: '购物车为空，请选择菜品后再下单。',
        tone: PosNoticeTone.warning,
      );
      return;
    }
    await widget.onSubmit(diners: _diners, remark: _remark, lines: cart.lines);
  }

  Future<void> _back() async {
    final emptyBack = widget.onEmptyBack;
    if (cart.lines.isEmpty && emptyBack != null) {
      await emptyBack();
      return;
    }
    widget.onBack();
  }

  Future<void> _confirmClearCart({VoidCallback? onAfterClear}) async {
    if (cart.lines.isEmpty) return;
    final confirmed = await showPosNotice(
      context,
      title: '清空点餐明细',
      message: '确定要清空当前 ${cart.itemCount} 份待下单菜品吗？',
      tone: PosNoticeTone.warning,
      primaryLabel: '确认清空',
      secondaryLabel: '取消',
    );
    if (confirmed && mounted) {
      setState(() => cart = const PosCart());
      onAfterClear?.call();
    }
  }

  Future<void> _showStockLimit(PosDish dish) {
    final stock = dish.stock ?? 0;
    return showPosNotice(
      context,
      title: '库存不足',
      message: '${dish.name}库存仅剩 $stock 份，不能继续增加数量。',
      tone: PosNoticeTone.warning,
    );
  }

  Future<void> _changeQuantity(PosCartLine line, int value) async {
    if (value <= 0) {
      setState(() => cart = cart.remove(line.key));
      return;
    }
    final combo = line.dish.comboDefinition;
    final limit = combo?.limitPerOrder;
    if (limit != null && limit > 0) {
      final otherQuantity = cart.quantityForDish(line.dish.id) - line.quantity;
      final existingQuantity = _existingComboQuantity(line.dish);
      if (value + otherQuantity + existingQuantity > limit) {
        await showPosNotice(
          context,
          title: '已达限购上限',
          message: '${line.dish.name}单单限购 $limit 份。',
          tone: PosNoticeTone.warning,
        );
        return;
      }
    }
    final stock = line.dish.stock;
    if (stock != null && stock > 0) {
      final otherQuantity = cart.quantityForDish(line.dish.id) - line.quantity;
      final maximumForLine = (stock - otherQuantity).clamp(0, 99);
      if (value > maximumForLine) {
        await _showStockLimit(line.dish);
        return;
      }
    }
    setState(() => cart = cart.updateQuantity(line.key, value));
    _syncMobileSheet();
  }

  StateSetter? _mobileSheetSetState;

  void _syncMobileSheet() {
    _mobileSheetSetState?.call(() {});
  }

  void _showMobileCartSheet(BuildContext context) {
    showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: Colors.transparent,
      builder: (sheetContext) {
        return StatefulBuilder(
          builder: (sheetContext, setSheetState) {
            _mobileSheetSetState = setSheetState;
            return Container(
              height: MediaQuery.of(sheetContext).size.height * 0.78,
              decoration: BoxDecoration(
                color: context.cashier.surface,
                borderRadius: const BorderRadius.vertical(
                  top: Radius.circular(16),
                ),
              ),
              child: _CartPanel(
                cart: cart,
                dishes: widget.workspace.dishes,
                dishesById: {for (final dish in widget.workspace.dishes) dish.id: dish},
                tableNumber: widget.tableNumber,
                title: widget.packingOrder ? '打包点餐' : null,
                submitting: widget.submitting,
                actionLabel: widget.addingDishes
                    ? '确认加菜'
                    : widget.packingOrder
                    ? '确认打包'
                    : (widget.tableNumber.isEmpty ? '立即下单' : '确认下单'),
                packingOrder: widget.packingOrder,
                diners: widget.packingOrder ? null : _diners,
                remark: _remark,
                onEditDiners: widget.packingOrder
                    ? null
                    : () async {
                        await _promptEditDiners();
                        _syncMobileSheet();
                      },
                onEditRemark: () async {
                  await _promptEditRemark();
                  _syncMobileSheet();
                },
                onBack: () => Navigator.of(sheetContext).pop(),
                onClear: () => _confirmClearCart(
                  onAfterClear: () {
                    if (sheetContext.mounted) {
                      Navigator.of(sheetContext).pop();
                    }
                  },
                ),
                quantityInOrder: _comboQuantityInOrder,
                onQuantityChanged: _changeQuantity,
                onRemove: (line) {
                  setState(() => cart = cart.remove(line.key));
                  _syncMobileSheet();
                },
                onSubmit: () {
                  Navigator.of(sheetContext).pop();
                  _submit();
                },
              ),
            );
          },
        );
      },
    ).whenComplete(() {
      _mobileSheetSetState = null;
    });
  }

  @override
  Widget build(BuildContext context) {
    final isCompact = context.isCompact || context.isPhoneLandscape;
    final isMedium = context.isMedium;

    if (isCompact) {
      return Stack(
        children: [
          Column(
            key: const Key('pos-dish-main-col'),
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              _DishToolbar(
                searchQuery: searchQuery,
                showKeyboard: showKeyboard,
                onToggleKeyboard: () =>
                    setState(() => showKeyboard = !showKeyboard),
                onSearchChanged: (val) => setState(() => searchQuery = val),
                onClearSearch: () => setState(() => searchQuery = ''),
                quickFilter: quickFilter,
                onQuickFilterChanged: (val) =>
                    setState(() => quickFilter = val),
              ),
              const SizedBox(height: 8),
              if (showKeyboard)
                _PinyinKeyboardDrawer(
                  key: const Key('pos-pinyin-keyboard'),
                  onTapKey: (key) =>
                      setState(() => searchQuery = '$searchQuery$key'),
                  onQuickKey: (val) => setState(() => searchQuery = val),
                  onBackspace: () {
                    if (searchQuery.isNotEmpty) {
                      setState(
                        () => searchQuery = searchQuery.substring(
                          0,
                          searchQuery.length - 1,
                        ),
                      );
                    }
                  },
                )
              else
                _WrappedCategoryBar(
                  key: const Key('pos-category-rail'),
                  categories: widget.workspace.categories,
                  dishes: widget.workspace.dishes,
                  selectedId: selectedCategoryId,
                  onSelected: (value) =>
                      setState(() => selectedCategoryId = value),
                ),
              const SizedBox(height: 8),
              Expanded(
                child: KeyedSubtree(
                  key: const Key('pos-dish-grid'),
                  child: _DishGrid(
                    dishes: visibleDishes,
                    packingOrder: widget.packingOrder,
                    onSelected: _selectDish,
                  ),
                ),
              ),
              const SizedBox(height: 64),
            ],
          ),
          Positioned(
            left: 0,
            right: 0,
            bottom: 0,
            child: _MobileFloatingCartBar(
              cart: cart,
              actionLabel: widget.addingDishes
                  ? '确认加菜'
                  : widget.packingOrder
                  ? '确认打包'
                  : '确认下单',
              submitting: widget.submitting,
              onOpenCart: () => _showMobileCartSheet(context),
              onSubmit: _submit,
            ),
          ),
        ],
      );
    }

    final effectiveScale = _orderingEffectiveScale(context);
    final cartWidth = isMedium
        ? 380.0
        : (effectiveScale < 0.6 ? 460.0 : 440.0);

    return Row(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // 1. 主区：菜品点选区 (顶部搜索工具条 + 互斥自动换行多行分类/拼音键盘 + 菜品网格)
        Expanded(
          child: Column(
            key: const Key('pos-dish-main-col'),
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              _DishToolbar(
                searchQuery: searchQuery,
                showKeyboard: showKeyboard,
                onToggleKeyboard: () =>
                    setState(() => showKeyboard = !showKeyboard),
                onSearchChanged: (val) => setState(() => searchQuery = val),
                onClearSearch: () => setState(() => searchQuery = ''),
                quickFilter: quickFilter,
                onQuickFilterChanged: (val) =>
                    setState(() => quickFilter = val),
              ),
              const SizedBox(height: 8),
              if (showKeyboard)
                _PinyinKeyboardDrawer(
                  key: const Key('pos-pinyin-keyboard'),
                  onTapKey: (key) =>
                      setState(() => searchQuery = '$searchQuery$key'),
                  onQuickKey: (val) => setState(() => searchQuery = val),
                  onBackspace: () {
                    if (searchQuery.isNotEmpty) {
                      setState(
                        () => searchQuery = searchQuery.substring(
                          0,
                          searchQuery.length - 1,
                        ),
                      );
                    }
                  },
                )
              else
                _WrappedCategoryBar(
                  key: const Key('pos-category-rail'),
                  categories: widget.workspace.categories,
                  dishes: widget.workspace.dishes,
                  selectedId: selectedCategoryId,
                  onSelected: (value) =>
                      setState(() => selectedCategoryId = value),
                ),
              const SizedBox(height: 10),
              Expanded(
                child: KeyedSubtree(
                  key: const Key('pos-dish-grid'),
                  child: _DishGrid(
                    dishes: visibleDishes,
                    packingOrder: widget.packingOrder,
                    onSelected: _selectDish,
                  ),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(width: 10),
        // 2. 右栏：购物车与结算面板
        SizedBox(
          key: const Key('pos-cart-panel'),
          width: cartWidth,
          child: _CartPanel(
            cart: cart,
            dishes: widget.workspace.dishes,
            dishesById: {for (final dish in widget.workspace.dishes) dish.id: dish},
            tableNumber: widget.tableNumber,
            title: widget.packingOrder ? '打包点餐' : null,
            submitting: widget.submitting,
            actionLabel: widget.addingDishes
                ? '确认加菜'
                : widget.packingOrder
                ? '确认打包'
                : (widget.tableNumber.isEmpty ? '立即下单' : '确认下单'),
            packingOrder: widget.packingOrder,
            diners: widget.packingOrder ? null : _diners,
            remark: _remark,
            onEditDiners: widget.packingOrder ? null : _promptEditDiners,
            onEditRemark: _promptEditRemark,
            onBack: _back,
            onClear: _confirmClearCart,
            quantityInOrder: _comboQuantityInOrder,
            onQuantityChanged: _changeQuantity,
            onRemove: (line) =>
                setState(() => cart = cart.remove(line.key)),
            onSubmit: _submit,
          ),
        ),
      ],
    );
  }
}

class _MobileFloatingCartBar extends StatelessWidget {
  const _MobileFloatingCartBar({
    required this.cart,
    required this.actionLabel,
    required this.submitting,
    required this.onOpenCart,
    required this.onSubmit,
  });

  final PosCart cart;
  final String actionLabel;
  final bool submitting;
  final VoidCallback onOpenCart;
  final VoidCallback onSubmit;

  @override
  Widget build(BuildContext context) {
    final totalCount = cart.itemCount;
    final isDark = Theme.of(context).brightness == Brightness.dark;

    return Container(
      margin: const EdgeInsets.fromLTRB(12, 0, 12, 12),
      height: 56,
      decoration: BoxDecoration(
        color: isDark ? const Color(0xff1f2937) : const Color(0xff111827),
        borderRadius: BorderRadius.circular(28),
        boxShadow: [
          BoxShadow(
            color: Colors.black.withValues(alpha: 0.25),
            blurRadius: 16,
            offset: const Offset(0, 6),
          ),
        ],
      ),
      child: Material(
        color: Colors.transparent,
        child: Row(
          children: [
            Expanded(
              child: InkWell(
                onTap: onOpenCart,
                borderRadius:
                    const BorderRadius.horizontal(left: Radius.circular(28)),
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 16),
                  child: Row(
                    children: [
                      Badge(
                        label: Text('$totalCount'),
                        isLabelVisible: totalCount > 0,
                        backgroundColor: const Color(0xffef4444),
                        child: const Icon(
                          Icons.shopping_bag_outlined,
                          color: Colors.white,
                          size: 24,
                        ),
                      ),
                      const SizedBox(width: 14),
                      Column(
                        mainAxisAlignment: MainAxisAlignment.center,
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            totalCount > 0
                                ? '¥${cart.total.toStringAsFixed(2)}'
                                : '购物车是空的',
                            style: TextStyle(
                              fontSize: totalCount > 0 ? 17 : 14,
                              fontWeight: FontWeight.w800,
                              color: totalCount > 0
                                  ? Colors.white
                                  : Colors.white60,
                            ),
                          ),
                          if (totalCount > 0)
                            const Text(
                              '点击展开明细',
                              style:
                                  TextStyle(fontSize: 10, color: Colors.white60),
                            ),
                        ],
                      ),
                    ],
                  ),
                ),
              ),
            ),
            Padding(
              padding: const EdgeInsets.only(right: 6),
              child: FilledButton(
                key: const Key('pos-mobile-submit-button'),
                onPressed: submitting ? null : onSubmit,
                style: FilledButton.styleFrom(
                  backgroundColor: const Color(0xff2563eb),
                  foregroundColor: Colors.white,
                  minimumSize: Size(
                    _OrderingTouchMetrics.of(context).minButtonWidth,
                    _OrderingTouchMetrics.of(context).minButtonHeight,
                  ),
                  shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(22),
                  ),
                  padding:
                      const EdgeInsets.symmetric(horizontal: 20, vertical: 10),
                ),
                child: submitting
                    ? const SizedBox(
                        width: 18,
                        height: 18,
                        child: CircularProgressIndicator(
                          strokeWidth: 2,
                          color: Colors.white,
                        ),
                      )
                    : Text(
                        actionLabel,
                        style: const TextStyle(
                          fontWeight: FontWeight.bold,
                          fontSize: 14,
                        ),
                      ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _DishToolbar extends StatelessWidget {
  const _DishToolbar({
    required this.searchQuery,
    required this.showKeyboard,
    required this.onToggleKeyboard,
    required this.onSearchChanged,
    required this.onClearSearch,
    required this.quickFilter,
    required this.onQuickFilterChanged,
  });

  final String searchQuery;
  final bool showKeyboard;
  final VoidCallback onToggleKeyboard;
  final ValueChanged<String> onSearchChanged;
  final VoidCallback onClearSearch;
  final String quickFilter;
  final ValueChanged<String> onQuickFilterChanged;

  @override
  Widget build(BuildContext context) {
    final metrics = _OrderingTouchMetrics.of(context);
    final isCompact = metrics.isCompact;
    final effectiveScale = metrics.effectiveScale;
    final minW = metrics.minButtonWidth;
    final minH = metrics.minButtonHeight;
    final labelFont = isCompact
        ? 13.0
        : _orderingDesignSize(14.0, effectiveScale, maxDesign: 28.0);

    final searchInput = Container(
      height: minH,
      padding: const EdgeInsets.symmetric(horizontal: 12),
      decoration: BoxDecoration(
        color: context.cashier.subtle,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: context.cashier.border),
      ),
      child: Row(
        children: [
          Icon(Icons.search, size: isCompact ? 18 : 22, color: context.cashier.inkMuted),
          const SizedBox(width: 8),
          Expanded(
            child: TextField(
              key: const Key('pos-dish-search-input'),
              controller: TextEditingController(text: searchQuery)
                ..selection = TextSelection.fromPosition(
                  TextPosition(offset: searchQuery.length),
                ),
              onChanged: onSearchChanged,
              style: TextStyle(
                fontSize: labelFont,
                color: context.cashier.ink,
                fontWeight: FontWeight.w500,
              ),
              decoration: InputDecoration(
                hintText: isCompact
                    ? '搜索菜品/编号...'
                    : '输入拼音首字母/菜品编号 (如: YB, 01)...',
                hintStyle: TextStyle(
                  fontSize: labelFont * 0.9,
                  color: context.cashier.inkMuted,
                ),
                border: InputBorder.none,
                isDense: true,
                contentPadding: EdgeInsets.zero,
              ),
            ),
          ),
        ],
      ),
    );

    final actionButtons = <Widget>[
      OutlinedButton(
        key: const Key('pos-dish-search-clear'),
        onPressed: onClearSearch,
        style: OutlinedButton.styleFrom(
          foregroundColor: context.cashier.inkSecondary,
          side: BorderSide(color: context.cashier.border),
          backgroundColor: context.cashier.subtle,
          padding: const EdgeInsets.symmetric(horizontal: 14),
          minimumSize: Size(minW, minH),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(8),
          ),
        ),
        child: Text(
          '清空',
          style: TextStyle(fontSize: labelFont, fontWeight: FontWeight.w700),
        ),
      ),
      OutlinedButton(
        key: const Key('pos-keyboard-toggle'),
        onPressed: onToggleKeyboard,
        style: OutlinedButton.styleFrom(
          foregroundColor: showKeyboard
              ? context.cashier.ink
              : context.cashier.inkSecondary,
          side: BorderSide(color: context.cashier.border),
          backgroundColor: showKeyboard
              ? context.cashier.subtle
              : Colors.transparent,
          padding: const EdgeInsets.symmetric(horizontal: 14),
          minimumSize: Size(minW, minH),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(8),
          ),
        ),
        child: Text(
          showKeyboard ? '📂 切换分类' : '⌨️ 切换键盘',
          style: TextStyle(fontSize: labelFont, fontWeight: FontWeight.w700),
        ),
      ),
      _QuickFilterChip(
        key: const Key('pos-quick-filter-all'),
        label: '全部',
        active: quickFilter == 'all',
        minWidth: minW,
        minHeight: minH,
        fontSize: labelFont,
        onTap: () => onQuickFilterChanged('all'),
      ),
      _QuickFilterChip(
        key: const Key('pos-quick-filter-sign'),
        label: '招牌',
        active: quickFilter == 'sign',
        minWidth: minW,
        minHeight: minH,
        fontSize: labelFont,
        onTap: () => onQuickFilterChanged('sign'),
      ),
      _QuickFilterChip(
        key: const Key('pos-quick-filter-instock'),
        label: '仅可售',
        active: quickFilter == 'instock',
        minWidth: minW,
        minHeight: minH,
        fontSize: labelFont,
        onTap: () => onQuickFilterChanged('instock'),
      ),
    ];

    return Container(
      constraints: BoxConstraints(minHeight: minH + 14),
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
      decoration: BoxDecoration(
        color: context.cashier.surface,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: context.cashier.border),
      ),
      child: isCompact
          ? Wrap(
              spacing: 8,
              runSpacing: 8,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                SizedBox(width: 180, child: searchInput),
                ...actionButtons,
              ],
            )
          : Wrap(
              spacing: 10,
              runSpacing: 8,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                SizedBox(
                  width: effectiveScale < 0.6 ? 320 : 420,
                  child: searchInput,
                ),
                ...actionButtons,
              ],
            ),
    );
  }
}

class _PinyinKeyboardDrawer extends StatelessWidget {
  const _PinyinKeyboardDrawer({
    super.key,
    required this.onTapKey,
    required this.onQuickKey,
    required this.onBackspace,
  });

  final ValueChanged<String> onTapKey;
  final ValueChanged<String> onQuickKey;
  final VoidCallback onBackspace;

  static const _row1 = ['Q', 'W', 'E', 'R', 'T', 'Y', 'U', 'I', 'O', 'P'];
  static const _row2 = ['A', 'S', 'D', 'F', 'G', 'H', 'J', 'K', 'L'];
  static const _row3 = ['Z', 'X', 'C', 'V', 'B', 'N', 'M'];

  @override
  Widget build(BuildContext context) {
    final metrics = _OrderingTouchMetrics.of(context);
    return Container(
      key: const Key('pos-pinyin-keyboard-drawer'),
      padding: const EdgeInsets.all(8),
      decoration: BoxDecoration(
        color: context.cashier.surface,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: context.cashier.border),
      ),
      child: metrics.isCompact
          ? Wrap(
              spacing: 6,
              runSpacing: 6,
              children: [
                for (final key in [..._row1, ..._row2, ..._row3])
                  _KbKey(label: key, onTap: () => onTapKey(key)),
                _KbKey(
                  label: 'YB(油边)',
                  isAction: true,
                  onTap: () => onQuickKey('YB'),
                ),
                _KbKey(
                  label: '⌫ 退格',
                  isAction: true,
                  onTap: onBackspace,
                ),
              ],
            )
          : Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Row(
                  children: [
                    for (final key in _row1)
                      Expanded(
                        child: Padding(
                          padding: const EdgeInsets.symmetric(horizontal: 2),
                          child: _KbKey(label: key, onTap: () => onTapKey(key)),
                        ),
                      ),
                  ],
                ),
                const SizedBox(height: 6),
                Row(
                  children: [
                    const Spacer(flex: 1),
                    for (final key in _row2)
                      Expanded(
                        flex: 2,
                        child: Padding(
                          padding: const EdgeInsets.symmetric(horizontal: 2),
                          child: _KbKey(label: key, onTap: () => onTapKey(key)),
                        ),
                      ),
                    const Spacer(flex: 1),
                  ],
                ),
                const SizedBox(height: 6),
                Row(
                  children: [
                    _KbKey(
                      label: 'YB(油边)',
                      isAction: true,
                      onTap: () => onQuickKey('YB'),
                    ),
                    const SizedBox(width: 4),
                    for (final key in _row3)
                      Expanded(
                        child: Padding(
                          padding: const EdgeInsets.symmetric(horizontal: 2),
                          child: _KbKey(label: key, onTap: () => onTapKey(key)),
                        ),
                      ),
                    const SizedBox(width: 4),
                    _KbKey(
                      label: '⌫ 退格',
                      isAction: true,
                      onTap: onBackspace,
                    ),
                  ],
                ),
              ],
            ),
    );
  }
}

class _KbKey extends StatelessWidget {
  const _KbKey({
    required this.label,
    this.isAction = false,
    required this.onTap,
  });

  final String label;
  final bool isAction;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final metrics = _OrderingTouchMetrics.of(context);
    final fontSize = metrics.isCompact
        ? 13.0
        : (13.0 / metrics.effectiveScale).clamp(13.0, 24.0);
    return Material(
      color: isAction ? context.cashier.subtle : context.cashier.canvas,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(6),
        side: BorderSide(
          color: context.cashier.border,
        ),
      ),
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(6),
        child: Container(
          constraints: BoxConstraints(
            minWidth: metrics.minButtonWidth,
            minHeight: metrics.minButtonHeight,
          ),
          padding: EdgeInsets.symmetric(horizontal: isAction ? 12 : 6),
          child: Center(
            widthFactor: 1,
            heightFactor: 1,
            child: Text(
              label,
            style: TextStyle(
              fontSize: fontSize,
              fontWeight: FontWeight.w700,
              color: isAction ? context.cashier.ink : context.cashier.inkSecondary,
            ),
            ),
          ),
        ),
      ),
    );
  }
}

class _QuickFilterChip extends StatelessWidget {
  const _QuickFilterChip({
    super.key,
    required this.label,
    required this.active,
    required this.onTap,
    this.minWidth = 48.0,
    this.minHeight = 48.0,
    this.fontSize = 14.0,
  });

  final String label;
  final bool active;
  final VoidCallback onTap;
  final double minWidth;
  final double minHeight;
  final double fontSize;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    return Material(
      color: active ? context.cashier.ink : context.cashier.subtle,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(8),
        side: BorderSide(
          color: active ? context.cashier.ink : context.cashier.border,
        ),
      ),
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(8),
        child: Container(
          constraints: BoxConstraints(
            minWidth: minWidth,
            minHeight: minHeight,
          ),
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
          child: Center(
            widthFactor: 1,
            heightFactor: 1,
            child: Text(
              label,
              style: TextStyle(
                fontSize: fontSize,
                fontWeight: active ? FontWeight.w800 : FontWeight.w600,
                color: active
                    ? (isDark ? Colors.black : Colors.white)
                    : context.cashier.inkSecondary,
              ),
            ),
          ),
        ),
      ),
    );
  }
}

class _DishGrid extends StatelessWidget {
  const _DishGrid({
    required this.dishes,
    required this.packingOrder,
    required this.onSelected,
  });

  final List<PosDish> dishes;
  final bool packingOrder;
  final ValueChanged<PosDish> onSelected;

  @override
  Widget build(BuildContext context) {
    if (dishes.isEmpty) {
      return Center(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(
              Icons.search_off_rounded,
              size: 48,
              color: context.cashier.inkMuted,
            ),
            const SizedBox(height: 12),
            Text(
              '当前分类暂无菜品',
              style: TextStyle(
                color: context.cashier.ink,
                fontSize: 18,
                fontWeight: FontWeight.w600,
              ),
            ),
            const SizedBox(height: 4),
            Text(
              '请尝试更换分类或清除搜索关键词',
              style: TextStyle(color: context.cashier.inkMuted, fontSize: 14),
            ),
          ],
        ),
      );
    }
    return LayoutBuilder(
      builder: (context, constraints) {
        final crossAxisCount = constraints.maxWidth >= 1200
            ? 6
            : (constraints.maxWidth >= 950
                ? 5
                : (constraints.maxWidth >= 700
                    ? 4
                    : (constraints.maxWidth >= 450 ? 3 : 2)));
        return GridView.builder(
          padding: EdgeInsets.zero,
          itemCount: dishes.length,
          gridDelegate: SliverGridDelegateWithFixedCrossAxisCount(
            crossAxisCount: crossAxisCount,
            crossAxisSpacing: 10,
            mainAxisSpacing: 10,
            childAspectRatio: 140 / 114,
          ),
          itemBuilder: (context, index) {
            final dish = dishes[index];
            return _DishCard(
              key: Key('pos-dish-card-${dish.id}'),
              dish: dish,
              commercialUnavailableReason: dish.comboDefinition?.unavailableReason(
                now: DateTime.now(),
                packingOrder: packingOrder,
              ),
              onTap: () => onSelected(dish),
            );
          },
        );
      },
    );
  }
}

class _DishCard extends StatelessWidget {
  const _DishCard({
    super.key,
    required this.dish,
    required this.commercialUnavailableReason,
    required this.onTap,
  });

  final PosDish dish;
  final String? commercialUnavailableReason;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final available = dish.available && commercialUnavailableReason == null;
    final code = _dishCode(dish);
    final subtitle = _dishSubtitle(dish);
    final commercialLabels = <String>[];
    final combo = dish.comboDefinition;
    if (available && combo != null) {
      final start = combo.timeRangeStart;
      final end = combo.timeRangeEnd;
      if (start != null && end != null) {
        commercialLabels.add('${_compactTime(start)}–${_compactTime(end)}');
      }
      final orderLimit = combo.limitPerOrder;
      if (orderLimit != null && orderLimit > 0) {
        commercialLabels.add('单单限$orderLimit份');
      }
      if (!combo.allowCoupon && commercialLabels.length < 2) {
        commercialLabels.add('不参与用券');
      }
    }

    return Semantics(
      button: true,
      label: '${dish.name}，${commercialUnavailableReason ?? dish.stockLabel}',
      child: Material(
        color: available ? context.cashier.surface : context.cashier.subtle,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(8),
          side: BorderSide(
            color: available
                ? context.cashier.border
                : context.cashier.border.withValues(alpha: 0.5),
          ),
        ),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          onTap: dish.available ? onTap : null,
          child: Padding(
            padding: const EdgeInsets.all(10),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [
                Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Row(
                      children: [
                        Expanded(
                          child: Text(
                            dish.name,
                            maxLines: 2,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                              color: available
                                  ? context.cashier.ink
                                  : context.cashier.inkMuted,
                              fontSize: 17,
                              fontWeight: FontWeight.w900,
                              height: 1.25,
                              letterSpacing: -0.2,
                            ),
                          ),
                        ),
                        if (!available)
                          Container(
                            padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 1),
                            decoration: BoxDecoration(
                              color: context.cashier.danger.withValues(alpha: 0.15),
                              borderRadius: BorderRadius.circular(3),
                            ),
                            child: Text(
                              commercialUnavailableReason ?? '售罄',
                              style: TextStyle(
                                color: context.cashier.danger,
                                fontSize: 10,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                          )
                        else ...[
                          if (commercialLabels.isNotEmpty)
                            for (final label in commercialLabels.take(2))
                              Container(
                                margin: const EdgeInsets.only(left: 4),
                                padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 1),
                                decoration: BoxDecoration(
                                  color: context.cashier.warningBackground,
                                  borderRadius: BorderRadius.circular(3),
                                ),
                                child: Text(
                                  label,
                                  style: TextStyle(
                                    color: context.cashier.warning,
                                    fontSize: 10,
                                    fontWeight: FontWeight.w700,
                                  ),
                                ),
                              ),
                          if (dish.isCombo)
                            Container(
                              margin: const EdgeInsets.only(left: 4),
                              padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 1),
                              decoration: BoxDecoration(
                                color: context.cashier.subtle,
                                borderRadius: BorderRadius.circular(3),
                                border: Border.all(color: context.cashier.border),
                              ),
                              child: Text(
                                '套餐',
                                style: TextStyle(
                                  color: context.cashier.inkSecondary,
                                  fontSize: 10,
                                  fontWeight: FontWeight.w700,
                                ),
                              ),
                            )
                          else if (dish.specGroups.isNotEmpty)
                            Container(
                              margin: const EdgeInsets.only(left: 4),
                              padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 1),
                              decoration: BoxDecoration(
                                color: context.cashier.subtle,
                                borderRadius: BorderRadius.circular(3),
                                border: Border.all(color: context.cashier.border),
                              ),
                              child: Text(
                                '多规格',
                                style: TextStyle(
                                  color: context.cashier.inkSecondary,
                                  fontSize: 10,
                                  fontWeight: FontWeight.w700,
                                ),
                              ),
                            ),
                        ],
                      ],
                    ),
                    const SizedBox(height: 3),
                    Text(
                      '[$code] $subtitle',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: 11,
                        color: context.cashier.inkMuted,
                      ),
                    ),
                  ],
                ),
                Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  crossAxisAlignment: CrossAxisAlignment.baseline,
                  textBaseline: TextBaseline.alphabetic,
                  children: [
                    Flexible(
                      child: FittedBox(
                        fit: BoxFit.scaleDown,
                        alignment: Alignment.centerLeft,
                        child: Text(
                          '¥${dish.price.toStringAsFixed(2)}',
                          style: TextStyle(
                            color: available
                                ? context.cashier.ink
                                : context.cashier.inkMuted,
                            fontSize: 18,
                            fontWeight: FontWeight.w900,
                            fontFamily: 'monospace',
                          ),
                        ),
                      ),
                    ),
                    const SizedBox(width: 4),
                    Container(
                      padding: const EdgeInsets.symmetric(horizontal: 5, vertical: 1.5),
                      decoration: BoxDecoration(
                        color: context.cashier.subtle,
                        borderRadius: BorderRadius.circular(4),
                        border: Border.all(color: context.cashier.border),
                      ),
                      child: Text(
                        dish.unit.isNotEmpty ? dish.unit : '份',
                        style: TextStyle(
                          fontSize: 11,
                          fontWeight: FontWeight.w600,
                          color: context.cashier.inkMuted,
                        ),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

String _dishCode(PosDish dish) {
  final initials = _toPinyinInitials(dish.name).toUpperCase();
  final prefix = initials.length >= 2 ? initials.substring(0, 2) : initials.padRight(2, 'X');
  final numStr = dish.id.toString().padLeft(2, '0');
  return '$prefix$numStr';
}

String _dishSubtitle(PosDish dish) {
  if (dish.comboDefinition?.unavailableReason(now: DateTime.now(), packingOrder: false) case final reason?) {
    return reason;
  }
  if (dish.isCombo) return '组合套餐 / 优惠畅享';
  if (dish.specGroups.isNotEmpty) return '现穿现烤 / 人气必选';
  return '现做现上 / 经典风味';
}

String _compactTime(String value) {
  final trimmed = value.trim();
  return trimmed.length >= 5 ? trimmed.substring(0, 5) : trimmed;
}

class _WrappedCategoryBar extends StatelessWidget {
  const _WrappedCategoryBar({
    super.key,
    required this.categories,
    required this.dishes,
    required this.selectedId,
    required this.onSelected,
  });

  final List<PosCategory> categories;
  final List<PosDish> dishes;
  final int? selectedId;
  final ValueChanged<int?> onSelected;

  @override
  Widget build(BuildContext context) {
    final metrics = _OrderingTouchMetrics.of(context);
    final isCompact = metrics.isCompact;
    final effectiveScale = metrics.effectiveScale;

    final chipMinHeight = metrics.categoryMinHeight;
    final chipMinWidth = metrics.categoryMinWidth;
    final labelFontSize = isCompact
        ? 15.0
        : math.max(22.0, 15.0 / effectiveScale).clamp(22.0, 36.0);
    final countFontSize = isCompact
        ? 12.0
        : math.max(18.0, 12.0 / effectiveScale).clamp(18.0, 28.0);
    final chipHorizontalPadding = isCompact
        ? 14.0
        : math.max(20.0, 14.0 / effectiveScale).clamp(20.0, 32.0);
    final chipSpacing = isCompact
        ? 8.0
        : (10.0 / effectiveScale).clamp(10.0, 18.0);
    final runSpacing = isCompact
        ? 8.0
        : (10.0 / effectiveScale).clamp(10.0, 18.0);
    final maxBarHeight = isCompact
        ? 164.0
        : math.min(300.0, chipMinHeight * 2.25 + runSpacing + 20.0);

    return Container(
      decoration: BoxDecoration(
        color: context.cashier.surface,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: context.cashier.border),
      ),
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
      child: ConstrainedBox(
        constraints: BoxConstraints(maxHeight: maxBarHeight),
        child: LayoutBuilder(
          builder: (context, constraints) {
            final maxChipWidth = constraints.maxWidth.isFinite
                ? constraints.maxWidth
                : double.infinity;
            final items = <Widget>[
              _WrappedCategoryChip(
                key: const Key('pos-category-all'),
                label: '全部商品',
                count: dishes.length,
                selected: selectedId == null,
                minHeight: chipMinHeight,
                minWidth: chipMinWidth,
                maxWidth: maxChipWidth,
                horizontalPadding: chipHorizontalPadding,
                labelFontSize: labelFontSize,
                countFontSize: countFontSize,
                onTap: () => onSelected(null),
              ),
              for (final category in categories)
                _WrappedCategoryChip(
                  key: Key('pos-category-${category.id}'),
                  label: category.name,
                  count: dishes
                      .where(
                        (d) =>
                            d.categoryId == category.id ||
                            (category.code.isNotEmpty &&
                                d.categoryCode == category.code),
                      )
                      .length,
                  selected: selectedId == category.id,
                  minHeight: chipMinHeight,
                  minWidth: chipMinWidth,
                  maxWidth: maxChipWidth,
                  horizontalPadding: chipHorizontalPadding,
                  labelFontSize: labelFontSize,
                  countFontSize: countFontSize,
                  onTap: () => onSelected(category.id),
                ),
            ];

            return SingleChildScrollView(
              key: const Key('pos-category-scroll'),
              scrollDirection: Axis.vertical,
              child: SizedBox(
                width: double.infinity,
                child: Wrap(
                  spacing: chipSpacing,
                  runSpacing: runSpacing,
                  children: items,
                ),
              ),
            );
          },
        ),
      ),
    );
  }
}

class _WrappedCategoryChip extends StatelessWidget {
  const _WrappedCategoryChip({
    super.key,
    required this.label,
    required this.count,
    required this.selected,
    required this.minHeight,
    required this.minWidth,
    required this.maxWidth,
    required this.horizontalPadding,
    required this.labelFontSize,
    required this.countFontSize,
    required this.onTap,
  });

  final String label;
  final int count;
  final bool selected;
  final double minHeight;
  final double minWidth;
  final double maxWidth;
  final double horizontalPadding;
  final double labelFontSize;
  final double countFontSize;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final activeBg = isDark ? context.cashier.ink : Colors.black;
    final activeFg = isDark ? Colors.black : Colors.white;

    return Material(
      color: selected ? activeBg : context.cashier.subtle,
      borderRadius: BorderRadius.circular(10),
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(10),
        child: ConstrainedBox(
          constraints: BoxConstraints(
            minWidth: minWidth,
            minHeight: minHeight,
            maxWidth: maxWidth,
          ),
          child: Container(
            padding: EdgeInsets.symmetric(
              horizontal: horizontalPadding,
              vertical: 6,
            ),
            decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(10),
              border: Border.all(
                color: selected ? Colors.transparent : context.cashier.border,
              ),
            ),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Flexible(
                  child: Text(
                    label,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      color: selected ? activeFg : context.cashier.inkSecondary,
                      fontSize: labelFontSize,
                      fontWeight: selected ? FontWeight.w800 : FontWeight.w700,
                    ),
                  ),
                ),
                const SizedBox(width: 8),
                Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 8,
                    vertical: 2,
                  ),
                  decoration: BoxDecoration(
                    color: selected
                        ? activeFg.withValues(alpha: 0.2)
                        : context.cashier.surface,
                    borderRadius: BorderRadius.circular(12),
                  ),
                  child: Text(
                    '$count',
                    style: TextStyle(
                      fontSize: countFontSize,
                      fontWeight: FontWeight.w700,
                      color: selected ? activeFg : context.cashier.inkMuted,
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class _CartPanel extends StatefulWidget {
  const _CartPanel({
    required this.cart,
    this.dishes = const [],
    this.dishesById = const {},
    required this.tableNumber,
    this.title,
    required this.submitting,
    required this.actionLabel,
    required this.packingOrder,
    this.diners,
    required this.remark,
    this.onEditDiners,
    required this.onEditRemark,
    required this.onBack,
    required this.onClear,
    required this.quantityInOrder,
    required this.onQuantityChanged,
    required this.onRemove,
    required this.onSubmit,
  });

  final PosCart cart;
  final List<PosDish> dishes;
  final Map<int, PosDish> dishesById;
  final String tableNumber;
  final String? title;
  final bool submitting;
  final String actionLabel;
  final bool packingOrder;
  final int? diners;
  final String remark;
  final VoidCallback? onEditDiners;
  final VoidCallback onEditRemark;
  final VoidCallback onBack;
  final VoidCallback onClear;
  final int Function(PosDish dish) quantityInOrder;
  final void Function(PosCartLine line, int value) onQuantityChanged;
  final ValueChanged<PosCartLine> onRemove;
  final VoidCallback onSubmit;

  @override
  State<_CartPanel> createState() => _CartPanelState();
}

class _CartPanelState extends State<_CartPanel> {
  int _selectedIndex = 0;
  int _prevLineCount = 0;

  @override
  void initState() {
    super.initState();
    _prevLineCount = widget.cart.lines.length;
    _selectedIndex = _prevLineCount > 0 ? _prevLineCount - 1 : 0;
  }

  @override
  void didUpdateWidget(covariant _CartPanel oldWidget) {
    super.didUpdateWidget(oldWidget);
    final currentCount = widget.cart.lines.length;
    if (currentCount > _prevLineCount) {
      // 新加菜品：自动选中最新加的菜品行
      _selectedIndex = currentCount - 1;
    } else if (_selectedIndex >= currentCount) {
      _selectedIndex = currentCount > 0 ? currentCount - 1 : 0;
    }
    _prevLineCount = currentCount;
  }

  PosCartLine? get _selectedLine {
    if (widget.cart.lines.isEmpty) return null;
    if (_selectedIndex < 0 || _selectedIndex >= widget.cart.lines.length) {
      return widget.cart.lines.last;
    }
    return widget.cart.lines[_selectedIndex];
  }

  int get _safeSelectedIndex {
    if (widget.cart.lines.isEmpty) return 0;
    if (_selectedIndex < 0 || _selectedIndex >= widget.cart.lines.length) {
      return widget.cart.lines.length - 1;
    }
    return _selectedIndex;
  }

  @override
  Widget build(BuildContext context) {
    final resolvedDishesById = widget.dishesById.isNotEmpty
        ? widget.dishesById
        : <int, PosDish>{
            for (final dish in widget.dishes) dish.id: dish,
          };
    final selectedLine = _selectedLine;
    final selectedIdx = _safeSelectedIndex;

    return Container(
      decoration: BoxDecoration(
        color: context.cashier.surface,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: context.cashier.border),
      ),
      clipBehavior: Clip.antiAlias,
      child: Column(
        children: [
          _CartHeader(
            tableNumber: widget.tableNumber,
            title: widget.title,
            itemCount: widget.cart.itemCount,
            showClear: widget.cart.lines.isNotEmpty,
            onBack: widget.onBack,
            onClear: widget.onClear,
          ),
          Expanded(
            child: widget.cart.lines.isEmpty
                ? const _EmptyCartState()
                : ListView.separated(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 10,
                      vertical: 6,
                    ),
                    itemCount: widget.cart.lines.length,
                    separatorBuilder: (_, __) => const SizedBox(height: 5),
                    itemBuilder: (context, index) {
                      final line = widget.cart.lines[index];
                      return _CartRow(
                        key: Key('cart-row-${index + 1}'),
                        index: index + 1,
                        line: line,
                        dishesById: resolvedDishesById,
                        quantityInOrder: widget.quantityInOrder(line.dish),
                        isSelected: index == selectedIdx,
                        onTap: () {
                          setState(() {
                            _selectedIndex = index;
                          });
                        },
                      );
                    },
                  ),
          ),
          if (widget.cart.lines.isNotEmpty && selectedLine != null)
            _CartExternalQuantityBar(
              key: const Key('cart-external-quantity-bar'),
              selectedLine: selectedLine,
              selectedIndex: selectedIdx + 1,
              onQuantityChanged: (val) {
                widget.onQuantityChanged(selectedLine, val);
              },
            ),
          _CartFooter(
            cart: widget.cart,
            packingOrder: widget.packingOrder,
            remark: widget.remark,
            submitting: widget.submitting,
            actionLabel: widget.actionLabel,
            diners: widget.diners,
            onEditDiners: widget.onEditDiners,
            onEditRemark: widget.onEditRemark,
            onSubmit: widget.onSubmit,
          ),
        ],
      ),
    );
  }
}

class _CartHeader extends StatelessWidget {
  const _CartHeader({
    required this.tableNumber,
    this.title,
    this.itemCount = 0,
    required this.showClear,
    required this.onBack,
    required this.onClear,
  });

  final String tableNumber;
  final String? title;
  final int itemCount;
  final bool showClear;
  final VoidCallback onBack;
  final VoidCallback onClear;

  @override
  Widget build(BuildContext context) {
    final metrics = _OrderingTouchMetrics.of(context);
    final minW = metrics.minButtonWidth;
    final minH = metrics.minButtonHeight;
    final primaryTitle = title ?? (tableNumber.isEmpty ? '待选桌台' : '$tableNumber号');
    final subTitle = title == null ? '· 点单小票（$itemCount件）' : '· $itemCount件';

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
      decoration: BoxDecoration(
        color: context.cashier.subtle,
        border: Border(bottom: BorderSide(color: context.cashier.border)),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.center,
        children: [
          Expanded(
            child: FittedBox(
              fit: BoxFit.scaleDown,
              alignment: Alignment.centerLeft,
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(
                    primaryTitle,
                    style: TextStyle(
                      fontSize: 16.5,
                      color: context.cashier.ink,
                      fontWeight: FontWeight.w800,
                    ),
                  ),
                  const SizedBox(width: 6),
                  Text(
                    subTitle,
                    style: TextStyle(
                      fontSize: 13,
                      color: context.cashier.inkSecondary,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(width: 8),
          if (showClear) ...[
            OutlinedButton(
              key: const Key('clear-cart'),
              onPressed: onClear,
              style: OutlinedButton.styleFrom(
                foregroundColor: context.cashier.danger,
                side: BorderSide(color: context.cashier.danger),
                backgroundColor: context.cashier.surface,
                padding: const EdgeInsets.symmetric(horizontal: 10),
                minimumSize: Size(minW, minH),
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(8),
                ),
              ),
              child: const Text(
                '清空',
                style: TextStyle(
                  fontSize: 13,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ),
            const SizedBox(width: 8),
          ],
          Tooltip(
            message: '返回桌台',
            child: FilledButton.icon(
              key: const Key('pos-cart-back-button'),
              onPressed: onBack,
              icon: const Icon(Icons.arrow_back_rounded, size: 16),
              label: const Text(
                '返回桌台',
                style: TextStyle(
                  fontSize: 13,
                  fontWeight: FontWeight.w700,
                  letterSpacing: 0.3,
                ),
              ),
              style: FilledButton.styleFrom(
                backgroundColor: const Color(0xff2563eb),
                foregroundColor: Colors.white,
                padding: const EdgeInsets.symmetric(horizontal: 12),
                minimumSize: Size(minW, minH),
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(8),
                ),
                elevation: 0,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _EmptyCartState extends StatelessWidget {
  const _EmptyCartState();

  @override
  Widget build(BuildContext context) {
    return Center(
      child: Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(
              Icons.shopping_cart_outlined,
              size: 48,
              color: context.cashier.border,
            ),
            const SizedBox(height: 12),
            Text(
              '请从左侧点选菜品',
              style: TextStyle(
                color: context.cashier.inkSecondary,
                fontSize: 15,
                fontWeight: FontWeight.w700,
              ),
            ),
            const SizedBox(height: 6),
            Text(
              '购物车空空如也，可输入拼音简码加菜',
              textAlign: TextAlign.center,
              style: TextStyle(
                color: context.cashier.inkMuted,
                fontSize: 12,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _CartRow extends StatelessWidget {
  const _CartRow({
    super.key,
    required this.index,
    required this.line,
    this.dishesById = const {},
    required this.quantityInOrder,
    required this.isSelected,
    required this.onTap,
  });

  final int index;
  final PosCartLine line;
  final Map<int, PosDish> dishesById;
  final int quantityInOrder;
  final bool isSelected;
  final VoidCallback onTap;

  String _comboSummaryText() {
    final combo = line.dish.comboDefinition;
    if (combo == null) return '';
    final parts = <String>[];
    if (combo.fixedItems.isNotEmpty) {
      final fixedText = combo.fixedItems
          .map((item) {
            final name = dishesById[item.dishId]?.name ?? '菜品#${item.dishId}';
            return '$name×${item.quantity}';
          })
          .join('、');
      parts.add('含: $fixedText');
    }
    if (combo.groups.isNotEmpty && line.comboSelections.isNotEmpty) {
      final selectedParts = <String>[];
      for (final group in combo.groups) {
        final chosenIds = line.comboSelections[group.key] ?? const <int>[];
        for (final dishId in chosenIds) {
          final name = dishesById[dishId]?.name ?? '菜品#$dishId';
          PosComboOption? matched;
          for (final opt in group.options) {
            if (opt.dishId == dishId) {
              matched = opt;
              break;
            }
          }
          final extra = matched != null && matched.extraPrice > 0
              ? '(+¥${matched.extraPrice.toStringAsFixed(2)})'
              : '';
          selectedParts.add('$name$extra');
        }
      }
      if (selectedParts.isNotEmpty) {
        parts.add('自选: ${selectedParts.join('、')}');
      }
    }
    return parts.join(' ｜ ');
  }

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final comboText = _comboSummaryText();
    final limit = line.dish.comboDefinition?.limitPerOrder;

    return Material(
      color: Colors.transparent,
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(8),
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 150),
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
          decoration: BoxDecoration(
            color: isSelected
                ? (isDark
                    ? const Color(0xff1e293b)
                    : const Color(0xffeff6ff))
                : context.cashier.subtle,
            borderRadius: BorderRadius.circular(8),
            border: Border.all(
              color: isSelected
                  ? const Color(0xff2563eb)
                  : context.cashier.border,
              width: isSelected ? 1.6 : 1.0,
            ),
          ),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              // 1. 左边：菜品名，下方是做法规格与套餐明细
              Expanded(
                flex: 2,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(
                      line.dish.name,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: 18,
                        height: 1.15,
                        color: context.cashier.ink,
                        fontWeight: FontWeight.w800,
                      ),
                    ),
                    if (line.specification.isNotEmpty || limit != null) ...[
                      const SizedBox(height: 3),
                      Wrap(
                        spacing: 6,
                        runSpacing: 2,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          if (line.specification.isNotEmpty)
                            Container(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 6,
                                vertical: 2,
                              ),
                              decoration: BoxDecoration(
                                color: isDark
                                    ? const Color(0xff0f172a)
                                    : const Color(0xffdbeafe),
                                borderRadius: BorderRadius.circular(4),
                                border: Border.all(
                                  color: isDark
                                      ? const Color(0xff334155)
                                      : const Color(0xffbfdbfe),
                                  width: 0.8,
                                ),
                              ),
                              child: Text(
                                '规格: ${line.specification}',
                                maxLines: 2,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  fontSize: 11.5,
                                  fontWeight: FontWeight.w700,
                                  color: isDark
                                      ? const Color(0xff93c5fd)
                                      : const Color(0xff1d4ed8),
                                ),
                              ),
                            ),
                          if (limit != null)
                            Text(
                              quantityInOrder >= limit
                                  ? '已达本单限购上限 $limit 份'
                                  : '本单还可购买 ${limit - quantityInOrder} 份',
                              style: TextStyle(
                                fontSize: 11,
                                color: quantityInOrder >= limit
                                    ? context.cashier.warning
                                    : context.cashier.inkMuted,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                        ],
                      ),
                    ],
                    if (comboText.isNotEmpty) ...[
                      const SizedBox(height: 3),
                      Container(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 6,
                          vertical: 3,
                        ),
                        decoration: BoxDecoration(
                          color: context.cashier.surface,
                          borderRadius: BorderRadius.circular(4),
                          border: Border.all(
                            color: context.cashier.border,
                            width: 0.8,
                          ),
                        ),
                        child: Text(
                          comboText,
                          style: TextStyle(
                            fontSize: 11.5,
                            color: context.cashier.inkSecondary,
                            height: 1.3,
                          ),
                        ),
                      ),
                    ],
                  ],
                ),
              ),

              const SizedBox(width: 8),

              // 2. 中间：价格
              Expanded(
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 4),
                  alignment: Alignment.centerRight,
                  child: FittedBox(
                    fit: BoxFit.scaleDown,
                    alignment: Alignment.centerRight,
                    child: Text(
                      '¥${line.total.toStringAsFixed(2)}',
                      key: Key('cart-row-subtotal-$index'),
                      textAlign: TextAlign.right,
                      style: const TextStyle(
                        fontSize: 16.0,
                        fontWeight: FontWeight.w900,
                        color: Color(0xffdc2626),
                        fontFamily: 'monospace',
                        letterSpacing: -0.3,
                      ),
                    ),
                  ),
                ),
              ),

              const SizedBox(width: 10),

              // 3. 右边：数量
              Container(
                constraints: const BoxConstraints(minWidth: 28),
                alignment: Alignment.centerRight,
                child: Text(
                  '×${line.quantity}',
                  key: Key('cart-row-quantity-$index'),
                  textAlign: TextAlign.right,
                  style: TextStyle(
                    fontSize: 17,
                    fontWeight: FontWeight.w900,
                    fontFamily: 'monospace',
                    color: context.cashier.ink,
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _CartExternalQuantityBar extends StatelessWidget {
  const _CartExternalQuantityBar({
    super.key,
    required this.selectedLine,
    required this.selectedIndex,
    required this.onQuantityChanged,
  });

  final PosCartLine selectedLine;
  final int selectedIndex;
  final ValueChanged<int> onQuantityChanged;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
      decoration: BoxDecoration(
        color: isDark ? const Color(0xff182234) : const Color(0xfff0f7ff),
        border: Border(
          top: BorderSide(
            color: isDark ? const Color(0xff1e3a8a) : const Color(0xffbfdbfe),
            width: 1.2,
          ),
          bottom: BorderSide(color: context.cashier.border),
        ),
      ),
      child: Center(
        child: _CartQuantityControl(
          key: Key('cart-quantity-$selectedIndex'),
          index: selectedIndex,
          value: selectedLine.quantity,
          onChanged: onQuantityChanged,
        ),
      ),
    );
  }
}

class _CartFooter extends StatelessWidget {
  const _CartFooter({
    required this.cart,
    required this.packingOrder,
    required this.remark,
    required this.submitting,
    required this.actionLabel,
    this.diners,
    this.onEditDiners,
    required this.onEditRemark,
    required this.onSubmit,
  });

  final PosCart cart;
  final bool packingOrder;
  final String remark;
  final bool submitting;
  final String actionLabel;
  final int? diners;
  final VoidCallback? onEditDiners;
  final VoidCallback onEditRemark;
  final VoidCallback onSubmit;

  @override
  Widget build(BuildContext context) {
    final total = packingOrder ? cart.totalWithPackaging : cart.total;
    final metrics = _OrderingTouchMetrics.of(context);
    final minW = metrics.minButtonWidth;
    final minH = metrics.minButtonHeight;
    final submitHeight = math.max(52.0, minH);

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
      decoration: BoxDecoration(
        color: context.cashier.subtle,
        border: Border(top: BorderSide(color: context.cashier.border)),
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            crossAxisAlignment: CrossAxisAlignment.baseline,
            textBaseline: TextBaseline.alphabetic,
            children: [
              Expanded(
                child: Text(
                  '待下单总计 (${cart.itemCount}件)',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.w600,
                    color: context.cashier.inkSecondary,
                  ),
                ),
              ),
              const SizedBox(width: 8),
              Text(
                '¥${total.toStringAsFixed(2)}',
                style: TextStyle(
                  fontSize: 24,
                  fontWeight: FontWeight.w900,
                  fontFamily: 'monospace',
                  color: context.cashier.ink,
                ),
              ),
            ],
          ),
          if (packingOrder) ...[
            const SizedBox(height: 4),
            Row(
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [
                Text(
                  '打包费',
                  style: TextStyle(
                    fontSize: 12,
                    color: context.cashier.inkSecondary,
                  ),
                ),
                Text(
                  '含打包费 ¥${cart.packagingFee.toStringAsFixed(2)}',
                  style: TextStyle(
                    fontSize: 12,
                    color: context.cashier.inkMuted,
                  ),
                ),
              ],
            ),
          ],
          const SizedBox(height: 10),
          Row(
            children: [
              Expanded(
                child: OutlinedButton.icon(
                  key: const Key('pos-cart-diners-button'),
                  onPressed: onEditDiners,
                  icon: const Icon(Icons.group_outlined, size: 16),
                  label: Text(
                    diners != null ? '$diners人就餐' : '修改人数',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                      fontSize: 13,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                  style: OutlinedButton.styleFrom(
                    foregroundColor: context.cashier.ink,
                    side: BorderSide(color: context.cashier.border),
                    backgroundColor: context.cashier.subtle,
                    padding: const EdgeInsets.symmetric(
                      horizontal: 10,
                      vertical: 8,
                    ),
                    minimumSize: Size(minW, minH),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(8),
                    ),
                  ),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: OutlinedButton(
                  key: const Key('pos-remark-button'),
                  onPressed: onEditRemark,
                  style: OutlinedButton.styleFrom(
                    foregroundColor: context.cashier.ink,
                    side: BorderSide(color: context.cashier.border),
                    backgroundColor: context.cashier.subtle,
                    padding: const EdgeInsets.symmetric(
                      horizontal: 10,
                      vertical: 8,
                    ),
                    minimumSize: Size(minW, minH),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(8),
                    ),
                  ),
                  child: Text(
                    remark.isEmpty ? '整单备注' : '备注: $remark',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                      fontSize: 13,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 10),
          if (cart.lines.isNotEmpty)
            SizedBox(
              height: submitHeight,
              width: double.infinity,
              child: _SubmitButton(
                key: const Key('pos-submit-populated'),
                label: actionLabel,
                submitting: submitting,
                onPressed: onSubmit,
              ),
            ),
        ],
      ),
    );
  }
}

class _SubmitButton extends StatelessWidget {
  const _SubmitButton({
    super.key,
    required this.label,
    required this.submitting,
    required this.onPressed,
  });

  final String label;
  final bool submitting;
  final VoidCallback onPressed;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    return FilledButton(
      onPressed: submitting ? null : onPressed,
      style: FilledButton.styleFrom(
        backgroundColor: isDark ? Colors.white : const Color(0xff09090b),
        foregroundColor: isDark ? const Color(0xff09090b) : Colors.white,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
        elevation: 0,
      ),
      child: Center(
        child: submitting
            ? SizedBox.square(
                dimension: 22,
                child: CircularProgressIndicator(
                  color: isDark ? Colors.black : Colors.white,
                  strokeWidth: 2.5,
                ),
              )
            : Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(
                    Icons.receipt_long_rounded,
                    size: 20,
                    color: isDark ? const Color(0xff09090b) : Colors.white,
                  ),
                  const SizedBox(width: 8),
                  Text(
                    label,
                    style: TextStyle(
                      fontSize: 16,
                      fontWeight: FontWeight.w800,
                      letterSpacing: 1.5,
                      color: isDark ? const Color(0xff09090b) : Colors.white,
                    ),
                  ),
                ],
              ),
      ),
    );
  }
}

/// Only the ordering cart uses full-row, unframed quantity controls.
class _CartQuantityControl extends StatelessWidget {
  const _CartQuantityControl({
    super.key,
    required this.index,
    required this.value,
    required this.onChanged,
  });

  final int index;
  final int value;
  final ValueChanged<int> onChanged;

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      width: 220,
      height: 48,
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Expanded(
            child: _CartQuantityButton(
              key: Key('cart-quantity-decrease-$index'),
              feedbackKey: Key('cart-quantity-decrease-feedback-$index'),
              icon: Icons.remove,
              label: '减少数量',
              onTap: () => onChanged(value - 1),
            ),
          ),
          SizedBox(
            width: 50,
            child: Center(
              child: FittedBox(
                fit: BoxFit.scaleDown,
                child: Text(
                  '$value',
                  style: TextStyle(
                    fontSize: 22,
                    fontWeight: FontWeight.w900,
                    fontFamily: 'monospace',
                    color: context.cashier.ink,
                  ),
                ),
              ),
            ),
          ),
          Expanded(
            child: _CartQuantityButton(
              key: Key('cart-quantity-increase-$index'),
              feedbackKey: Key('cart-quantity-increase-feedback-$index'),
              icon: Icons.add,
              label: '增加数量',
              onTap: () => onChanged(value + 1),
            ),
          ),
        ],
      ),
    );
  }
}

class _CartQuantityButton extends StatefulWidget {
  const _CartQuantityButton({
    super.key,
    required this.feedbackKey,
    required this.icon,
    required this.label,
    required this.onTap,
  });

  final Key feedbackKey;
  final IconData icon;
  final String label;
  final VoidCallback onTap;

  @override
  State<_CartQuantityButton> createState() => _CartQuantityButtonState();
}

class _CartQuantityButtonState extends State<_CartQuantityButton> {
  bool _pressed = false;
  bool _focused = false;

  @override
  void initState() {
    super.initState();
    FocusManager.instance.addHighlightModeListener(_highlightModeChanged);
  }

  @override
  void dispose() {
    FocusManager.instance.removeHighlightModeListener(_highlightModeChanged);
    super.dispose();
  }

  void _highlightModeChanged(FocusHighlightMode _) {
    if (_focused) setState(() {});
  }

  @override
  Widget build(BuildContext context) {
    final ink = context.cashier.ink;
    final keyboardFocus =
        _focused &&
        FocusManager.instance.highlightMode == FocusHighlightMode.traditional;
    final isDark = Theme.of(context).brightness == Brightness.dark;
    return Semantics(
      label: widget.label,
      button: true,
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          onTap: widget.onTap,
          onFocusChange: (focused) => setState(() => _focused = focused),
          onHighlightChanged: (pressed) => setState(() => _pressed = pressed),
          overlayColor: const WidgetStatePropertyAll(Colors.transparent),
          splashFactory: NoSplash.splashFactory,
          child: ColoredBox(
            key: widget.feedbackKey,
            color: _pressed
                ? (isDark ? const Color(0xff363e49) : const Color(0xffe2e6ea))
                : Colors.transparent,
            child: Center(
              child: SizedBox.square(
                dimension: 30,
                child: Icon(
                  widget.icon,
                  size: 26,
                  color: keyboardFocus
                      ? (isDark ? const Color(0xff93c5fd) : const Color(0xff1d4ed8))
                      : ink,
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}

class _QuantityControl extends StatelessWidget {
  const _QuantityControl({
    super.key,
    required this.value,
    required this.onChanged,
    this.large = false,
    this.increaseKey,
  });

  final int value;
  final ValueChanged<int> onChanged;
  final bool large;
  final Key? increaseKey;

  @override
  Widget build(BuildContext context) {
    final metrics = _OrderingTouchMetrics.of(context);
    final height = large
        ? math.max(52.0, metrics.minButtonHeight)
        : math.max(38.0, metrics.minButtonHeight);
    final buttonWidth = large
        ? math.max(52.0, metrics.minButtonWidth)
        : math.max(38.0, metrics.minButtonWidth);
    return Container(
      height: height + 2.0,
      decoration: BoxDecoration(
        color: context.cashier.surface,
        border: Border.all(color: context.cashier.border, width: 1.0),
        borderRadius: BorderRadius.circular(large ? 8 : 6),
      ),
      clipBehavior: Clip.antiAlias,
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          _QuantityButton(
            key: large ? const Key('spec-quantity-decrease') : null,
            icon: Icons.remove,
            width: buttonWidth,
            height: height,
            large: large,
            onTap: () => onChanged(value - 1),
          ),
          Container(
            constraints: BoxConstraints(minWidth: large ? 40 : 16),
            alignment: Alignment.center,
            child: Text(
              '$value',
              style: TextStyle(
                color: context.cashier.ink,
                fontSize: large ? 22 : 15,
                fontWeight: FontWeight.w900,
                fontFamily: 'monospace',
              ),
            ),
          ),
          _QuantityButton(
            key:
                increaseKey ??
                (large ? const Key('spec-quantity-increase') : null),
            icon: Icons.add,
            width: buttonWidth,
            height: height,
            large: large,
            onTap: () => onChanged(value + 1),
          ),
        ],
      ),
    );
  }
}

class _QuantityButton extends StatelessWidget {
  const _QuantityButton({
    super.key,
    required this.icon,
    required this.width,
    required this.height,
    required this.large,
    required this.onTap,
  });

  final IconData icon;
  final double width;
  final double height;
  final bool large;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final action = icon == Icons.add ? '增加数量' : '减少数量';
    return Semantics(
      button: true,
      label: action,
      child: Material(
        color: large
            ? (isDark ? const Color(0xff1e293b) : const Color(0xfff1f5f9))
            : context.cashier.surface,
        child: InkWell(
          onTap: onTap,
          child: SizedBox(
            width: width,
            height: height,
            child: Center(
              child: Icon(
                icon,
                size: large ? 22 : 18,
                color: large
                    ? const Color(0xff2563eb)
                    : context.cashier.ink,
              ),
            ),
          ),
        ),
      ),
    );
  }
}

class _SpecificationSelection {
  const _SpecificationSelection({required this.values, required this.quantity});

  final Map<String, String> values;
  final int quantity;
}

class _ComboSelection {
  const _ComboSelection({
    required this.specifications,
    required this.comboSelections,
    required this.quantity,
  });

  final Map<String, String> specifications;
  final Map<String, List<int>> comboSelections;
  final int quantity;
}

class _ComboSelectionDialog extends StatefulWidget {
  const _ComboSelectionDialog({
    required this.dish,
    required this.menuDishes,
    required this.maxQuantity,
  });

  final PosDish dish;
  final List<PosDish> menuDishes;
  final int? maxQuantity;

  @override
  State<_ComboSelectionDialog> createState() => _ComboSelectionDialogState();
}

class _ComboSelectionDialogState extends State<_ComboSelectionDialog> {
  late final Map<int, PosDish> dishesById = {
    for (final dish in widget.menuDishes) dish.id: dish,
  };
  late final Map<String, String> specifications = {
    for (final group in widget.dish.specGroups)
      if (group.options.isNotEmpty) group.label: group.options.first,
  };
  late final Map<String, List<int>> comboSelections = {
    for (final group
        in widget.dish.comboDefinition?.groups ?? const <PosComboGroup>[])
      group.key: group.options
          .where((option) => dishesById[option.dishId]?.available ?? false)
          .take(group.minPick)
          .map((option) => option.dishId)
          .toList(growable: true),
  };
  int quantity = 1;

  PosComboDefinition get combo => widget.dish.comboDefinition!;

  bool get selectionValid => combo.groups.every((group) {
    final count = comboSelections[group.key]?.length ?? 0;
    return count >= group.minPick && count <= group.maxPick;
  });

  String _dishName(int dishId) => dishesById[dishId]?.name ?? '菜品#$dishId';

  void _toggleOption(PosComboGroup group, PosComboOption option) {
    final component = dishesById[option.dishId];
    if (component == null || !component.available) return;
    final selected = comboSelections[group.key] ?? <int>[];
    final next = List<int>.from(selected);
    if (group.maxPick <= 1) {
      next.clear();
      if (!selected.contains(option.dishId) || group.minPick > 0) {
        next.add(option.dishId);
      }
    } else if (next.contains(option.dishId)) {
      if (next.length > group.minPick) next.remove(option.dishId);
    } else if (next.length < group.maxPick) {
      next.add(option.dishId);
    }
    setState(() => comboSelections[group.key] = next);
  }

  @override
  Widget build(BuildContext context) {
    final fixedSummary = combo.fixedItems
        .map((item) => '${_dishName(item.dishId)}×${item.quantity}')
        .join('、');
    final unitPrice = widget.dish.price + combo.extraPriceFor(comboSelections);
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final metrics = _OrderingTouchMetrics.of(context);
    return Dialog(
      insetPadding: const EdgeInsets.all(24),
      backgroundColor: context.cashier.surface,
      surfaceTintColor: Colors.transparent,
      clipBehavior: Clip.antiAlias,
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(24)),
      child: ConstrainedBox(
        key: const Key('combo-dialog'),
        constraints: const BoxConstraints(maxWidth: 760, maxHeight: 820),
        child: Padding(
          padding: const EdgeInsets.fromLTRB(32, 28, 32, 24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Row(
                children: [
                  Expanded(
                    child: Text(
                      widget.dish.name,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        color: context.cashier.ink,
                        fontSize: 32,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                  Text(
                    '¥${unitPrice.toStringAsFixed(2)}',
                    style: const TextStyle(
                      color: Color(0xffdc2626),
                      fontSize: 30,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 20),
              if (fixedSummary.isNotEmpty) ...[
                Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 18,
                    vertical: 14,
                  ),
                  decoration: BoxDecoration(
                    color: context.cashier.subtle,
                    borderRadius: BorderRadius.circular(10),
                  ),
                  child: Text(
                    '套餐包含：$fixedSummary',
                    style: TextStyle(fontSize: 18, color: context.cashier.ink),
                  ),
                ),
                const SizedBox(height: 14),
              ],
              Flexible(
                child: SingleChildScrollView(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      for (final group in widget.dish.specGroups) ...[
                        _ComboSectionTitle(
                          title: '选择${group.label}',
                          helper: '请选择 1 项',
                        ),
                        Wrap(
                          spacing: 12,
                          runSpacing: 10,
                          children: [
                            for (final option in group.options)
                              _ComboOptionChip(
                                key: Key('combo-spec-${group.label}-$option'),
                                label: option,
                                selected: specifications[group.label] == option,
                                minWidth: metrics.minButtonWidth,
                                minHeight: metrics.minButtonHeight,
                                onTap: () => setState(
                                  () => specifications[group.label] = option,
                                ),
                              ),
                          ],
                        ),
                        const SizedBox(height: 18),
                      ],
                      for (final group in combo.groups) ...[
                        _ComboSectionTitle(
                          title: group.title.isEmpty ? group.key : group.title,
                          helper: group.minPick == group.maxPick
                              ? '请选择 ${group.minPick} 项'
                              : '请选择 ${group.minPick}～${group.maxPick} 项',
                        ),
                        Wrap(
                          spacing: 12,
                          runSpacing: 10,
                          children: [
                            for (final option in group.options)
                              Builder(
                                builder: (context) {
                                  final component = dishesById[option.dishId];
                                  final available =
                                      component?.available ?? false;
                                  final selected =
                                      comboSelections[group.key]?.contains(
                                        option.dishId,
                                      ) ??
                                      false;
                                  final extra = option.extraPrice == 0
                                      ? ''
                                      : ' +¥${option.extraPrice.toStringAsFixed(2)}';
                                  return _ComboOptionChip(
                                    key: Key(
                                      'combo-option-${group.key}-${option.dishId}',
                                    ),
                                    label:
                                        '${_dishName(option.dishId)}$extra${available ? '' : '（已售罄）'}',
                                    selected: selected,
                                    minWidth: metrics.minButtonWidth,
                                    minHeight: metrics.minButtonHeight,
                                    onTap: available
                                        ? () => _toggleOption(group, option)
                                        : null,
                                  );
                                },
                              ),
                          ],
                        ),
                        const SizedBox(height: 18),
                      ],
                    ],
                  ),
                ),
              ),
              const SizedBox(height: 18),
              Wrap(
                spacing: 14,
                runSpacing: 12,
                crossAxisAlignment: WrapCrossAlignment.center,
                alignment: WrapAlignment.spaceBetween,
                children: [
                  Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(
                        '数量',
                        style: TextStyle(
                          fontSize: 21,
                          fontWeight: FontWeight.w600,
                          color: context.cashier.ink,
                        ),
                      ),
                      const SizedBox(width: 14),
                      _QuantityControl(
                        key: const Key('combo-quantity-control'),
                        value: quantity,
                        increaseKey: const Key('combo-quantity-increase'),
                        onChanged: (value) {
                          final maximum = widget.maxQuantity ?? 99;
                          setState(() => quantity = value.clamp(1, maximum));
                        },
                      ),
                    ],
                  ),
                  Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      OutlinedButton(
                        key: const Key('combo-cancel'),
                        onPressed: () => Navigator.pop(context),
                        style: OutlinedButton.styleFrom(
                          minimumSize: Size(
                            metrics.minButtonWidth,
                            metrics.minButtonHeight,
                          ),
                          padding: const EdgeInsets.symmetric(horizontal: 18),
                        ),
                        child: const Text('取消'),
                      ),
                      const SizedBox(width: 12),
                      FilledButton(
                        key: const Key('combo-confirm'),
                        onPressed: selectionValid
                            ? () => Navigator.pop(
                                context,
                                _ComboSelection(
                                  specifications: Map.of(specifications),
                                  comboSelections: {
                                    for (final entry in comboSelections.entries)
                                      entry.key: List<int>.from(entry.value),
                                  },
                                  quantity: quantity,
                                ),
                              )
                            : null,
                        style: FilledButton.styleFrom(
                          backgroundColor: context.cashier.ink,
                          foregroundColor: isDark ? Colors.black : Colors.white,
                          minimumSize: Size(
                            metrics.minButtonWidth,
                            metrics.minButtonHeight,
                          ),
                          padding: const EdgeInsets.symmetric(horizontal: 20),
                        ),
                        child: const Text('确认加入'),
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

class _ComboOptionChip extends StatelessWidget {
  const _ComboOptionChip({
    super.key,
    required this.label,
    required this.selected,
    required this.minWidth,
    required this.minHeight,
    required this.onTap,
  });

  final String label;
  final bool selected;
  final double minWidth;
  final double minHeight;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final disabled = onTap == null;
    final bgColor = selected
        ? (isDark ? context.cashier.selectedBackground : const Color(0xffead4d5))
        : (disabled
              ? context.cashier.subtle.withValues(alpha: 0.6)
              : context.cashier.subtle);
    final borderColor = selected
        ? (isDark ? context.cashier.selected : const Color(0xffc97a7e))
        : context.cashier.border;
    final textColor = disabled
        ? context.cashier.inkMuted
        : (selected
              ? (isDark ? context.cashier.ink : const Color(0xff5b181c))
              : context.cashier.ink);

    return Material(
      color: bgColor,
      borderRadius: BorderRadius.circular(10),
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(10),
        child: Container(
          constraints: BoxConstraints(minWidth: minWidth, minHeight: minHeight),
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(10),
            border: Border.all(color: borderColor),
          ),
          child: Center(
            widthFactor: 1,
            heightFactor: 1,
            child: Text(
              label,
              style: TextStyle(
                fontSize: 15,
                fontWeight: selected ? FontWeight.w700 : FontWeight.w600,
                color: textColor,
              ),
            ),
          ),
        ),
      ),
    );
  }
}
class _ComboSectionTitle extends StatelessWidget {
  const _ComboSectionTitle({required this.title, required this.helper});

  final String title;
  final String helper;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Row(
        children: [
          Container(
            width: 4,
            height: 18,
            decoration: BoxDecoration(
              color: const Color(0xff2563eb),
              borderRadius: BorderRadius.circular(2),
            ),
          ),
          const SizedBox(width: 8),
          Text(
            title,
            style: TextStyle(
              fontSize: 18,
              fontWeight: FontWeight.w700,
              color: context.cashier.ink,
            ),
          ),
          const SizedBox(width: 10),
          Text(
            helper,
            style: TextStyle(fontSize: 14, color: context.cashier.inkMuted),
          ),
        ],
      ),
    );
  }
}

class _SpecificationDialog extends StatefulWidget {
  const _SpecificationDialog({required this.dish, this.maxQuantity});

  final PosDish dish;
  final int? maxQuantity;

  @override
  State<_SpecificationDialog> createState() => _SpecificationDialogState();
}

class _SpecificationDialogState extends State<_SpecificationDialog> {
  late final Map<String, String> selections = {
    for (final group in widget.dish.specGroups)
      if (group.options.isNotEmpty) group.label: group.options.first,
  };
  int quantity = 1;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final metrics = _OrderingTouchMetrics.of(context);
    final isCompact = metrics.isCompact;
    return Dialog(
      insetPadding: isCompact
          ? const EdgeInsets.all(16)
          : const EdgeInsets.symmetric(horizontal: 40, vertical: 32),
      backgroundColor: context.cashier.surface,
      surfaceTintColor: Colors.transparent,
      clipBehavior: Clip.antiAlias,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(20),
        side: BorderSide(color: context.cashier.border, width: 1.2),
      ),
      child: Container(
        key: const Key('spec-dialog'),
        width: 752,
        constraints: BoxConstraints(maxHeight: isCompact ? 680 : 575),
        padding: isCompact
            ? const EdgeInsets.all(18)
            : const EdgeInsets.fromLTRB(40, 26, 40, 26),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Wrap(
                        spacing: 10,
                        runSpacing: 6,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          Text(
                            widget.dish.name,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(
                              color: context.cashier.ink,
                              fontSize: isCompact ? 20 : 26,
                              fontWeight: FontWeight.w900,
                              letterSpacing: -0.3,
                            ),
                          ),
                          Container(
                            padding: const EdgeInsets.symmetric(
                              horizontal: 8,
                              vertical: 3,
                            ),
                            decoration: BoxDecoration(
                              color: const Color(0xff2563eb).withValues(alpha: 0.12),
                              borderRadius: BorderRadius.circular(6),
                              border: Border.all(
                                color: const Color(0xff2563eb).withValues(alpha: 0.25),
                              ),
                            ),
                            child: const Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Icon(
                                  Icons.tune_rounded,
                                  size: 13,
                                  color: Color(0xff2563eb),
                                ),
                                SizedBox(width: 4),
                                Text(
                                  '规格定制',
                                  style: TextStyle(
                                    color: Color(0xff2563eb),
                                    fontSize: 12,
                                    fontWeight: FontWeight.w800,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 5),
                      Text(
                        '按需定制口味与偏好 · 支持调整下单份数',
                        style: TextStyle(
                          fontSize: 13,
                          color: context.cashier.inkMuted,
                          fontWeight: FontWeight.w500,
                        ),
                      ),
                    ],
                  ),
                ),
                const SizedBox(width: 16),
                Column(
                  crossAxisAlignment: CrossAxisAlignment.end,
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(
                      '¥${widget.dish.price.toStringAsFixed(2)}',
                      style: const TextStyle(
                        color: Color(0xffdc2626),
                        fontSize: 28,
                        fontWeight: FontWeight.w900,
                        fontFamily: 'monospace',
                        letterSpacing: -0.5,
                      ),
                    ),
                    Text(
                      '单位: ${widget.dish.unit.isEmpty ? "份" : widget.dish.unit}',
                      style: TextStyle(
                        fontSize: 12,
                        color: context.cashier.inkMuted,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ],
                ),
              ],
            ),
            const SizedBox(height: 14),
            Divider(height: 1, color: context.cashier.border),
            const SizedBox(height: 16),
            Flexible(
              child: SingleChildScrollView(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    for (final group in widget.dish.specGroups) ...[
                      _SpecificationGroupPicker(
                        group: group,
                        selected:
                            selections[group.label] ??
                            (group.options.isNotEmpty
                                ? group.options.first
                                : ''),
                        onSelected: (option) =>
                            setState(() => selections[group.label] = option),
                      ),
                      const SizedBox(height: 16),
                    ],
                  ],
                ),
              ),
            ),
            const SizedBox(height: 16),
            Container(
              padding: EdgeInsets.symmetric(
                horizontal: isCompact ? 12 : 18,
                vertical: 12,
              ),
              decoration: BoxDecoration(
                color: isDark ? const Color(0xff18181b) : const Color(0xfff8fafc),
                borderRadius: BorderRadius.circular(12),
                border: Border.all(color: context.cashier.border, width: 1.0),
              ),
              child: isCompact
                  ? Wrap(
                      spacing: 12,
                      runSpacing: 10,
                      alignment: WrapAlignment.spaceBetween,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Text(
                              '数量',
                              style: TextStyle(
                                fontSize: 16,
                                fontWeight: FontWeight.w800,
                                color: context.cashier.ink,
                              ),
                            ),
                            const SizedBox(width: 10),
                            SizedBox(
                              key: const Key('spec-quantity-control'),
                              child: _QuantityControl(
                                value: quantity,
                                large: true,
                                onChanged: (value) async {
                                  final maximum = widget.maxQuantity ?? 99;
                                  if (value > maximum) {
                                    await showPosNotice(
                                      context,
                                      title: '库存不足',
                                      message:
                                          '${widget.dish.name}库存仅剩 $maximum 份，不能继续增加数量。',
                                      tone: PosNoticeTone.warning,
                                    );
                                    return;
                                  }
                                  if (mounted) {
                                    setState(() => quantity = value.clamp(1, maximum));
                                  }
                                },
                              ),
                            ),
                          ],
                        ),
                        Column(
                          crossAxisAlignment: CrossAxisAlignment.end,
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Text(
                              '小计金额',
                              style: TextStyle(
                                fontSize: 12,
                                fontWeight: FontWeight.w600,
                                color: context.cashier.inkMuted,
                              ),
                            ),
                            const SizedBox(height: 1),
                            Text(
                              '¥${(widget.dish.price * quantity).toStringAsFixed(2)}',
                              style: const TextStyle(
                                fontSize: 22,
                                fontWeight: FontWeight.w900,
                                color: Color(0xffdc2626),
                                fontFamily: 'monospace',
                                letterSpacing: -0.5,
                              ),
                            ),
                          ],
                        ),
                      ],
                    )
                  : Row(
                      children: [
                        Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Text(
                              '数量',
                              style: TextStyle(
                                fontSize: 18,
                                fontWeight: FontWeight.w800,
                                color: context.cashier.ink,
                              ),
                            ),
                            const SizedBox(width: 14),
                            SizedBox(
                              key: const Key('spec-quantity-control'),
                              child: _QuantityControl(
                                value: quantity,
                                large: true,
                                onChanged: (value) async {
                                  final maximum = widget.maxQuantity ?? 99;
                                  if (value > maximum) {
                                    await showPosNotice(
                                      context,
                                      title: '库存不足',
                                      message:
                                          '${widget.dish.name}库存仅剩 $maximum 份，不能继续增加数量。',
                                      tone: PosNoticeTone.warning,
                                    );
                                    return;
                                  }
                                  if (mounted) {
                                    setState(() => quantity = value.clamp(1, maximum));
                                  }
                                },
                              ),
                            ),
                          ],
                        ),
                        const Spacer(),
                        Column(
                          crossAxisAlignment: CrossAxisAlignment.end,
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Text(
                              '小计金额',
                              style: TextStyle(
                                fontSize: 12,
                                fontWeight: FontWeight.w600,
                                color: context.cashier.inkMuted,
                              ),
                            ),
                            const SizedBox(height: 1),
                            Text(
                              '¥${(widget.dish.price * quantity).toStringAsFixed(2)}',
                              style: const TextStyle(
                                fontSize: 24,
                                fontWeight: FontWeight.w900,
                                color: Color(0xffdc2626),
                                fontFamily: 'monospace',
                                letterSpacing: -0.5,
                              ),
                            ),
                          ],
                        ),
                      ],
                    ),
            ),
            const SizedBox(height: 18),
            Row(
              children: [
                Expanded(
                  child: SizedBox(
                    height: math.max(
                      58.0,
                      _OrderingTouchMetrics.of(context).minButtonHeight,
                    ),
                    child: OutlinedButton(
                      key: const Key('spec-cancel'),
                      onPressed: () => Navigator.pop(context),
                      style: OutlinedButton.styleFrom(
                        foregroundColor: context.cashier.ink,
                        backgroundColor: context.cashier.surface,
                        minimumSize: Size(
                          _OrderingTouchMetrics.of(context).minButtonWidth,
                          math.max(
                            58.0,
                            _OrderingTouchMetrics.of(context).minButtonHeight,
                          ),
                        ),
                        side: BorderSide(
                          color: context.cashier.border,
                          width: 1.2,
                        ),
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(10),
                        ),
                      ),
                      child: const Text(
                        '取消',
                        style: TextStyle(
                          fontSize: 20,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                    ),
                  ),
                ),
                const SizedBox(width: 20),
                Expanded(
                  child: SizedBox(
                    height: math.max(
                      58.0,
                      _OrderingTouchMetrics.of(context).minButtonHeight,
                    ),
                    child: FilledButton(
                      key: const Key('spec-confirm'),
                      onPressed: () => Navigator.pop(
                        context,
                        _SpecificationSelection(
                          values: Map.of(selections),
                          quantity: quantity,
                        ),
                      ),
                      style: FilledButton.styleFrom(
                        backgroundColor: const Color(0xff2563eb),
                        foregroundColor: Colors.white,
                        minimumSize: Size(
                          _OrderingTouchMetrics.of(context).minButtonWidth,
                          math.max(
                            58.0,
                            _OrderingTouchMetrics.of(context).minButtonHeight,
                          ),
                        ),
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(10),
                        ),
                        elevation: 0,
                      ),
                      child: const Text(
                        '确认',
                        style: TextStyle(
                          fontSize: 20,
                          fontWeight: FontWeight.w800,
                          letterSpacing: 1,
                        ),
                      ),
                    ),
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

class _SpecificationGroupPicker extends StatelessWidget {
  const _SpecificationGroupPicker({
    required this.group,
    required this.selected,
    required this.onSelected,
  });

  final PosSpecGroup group;
  final String selected;
  final ValueChanged<String> onSelected;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final metrics = _OrderingTouchMetrics.of(context);
    final isCompact = metrics.isCompact;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Container(
          constraints: const BoxConstraints(minHeight: 32),
          padding: const EdgeInsets.only(left: 10),
          decoration: const BoxDecoration(
            border: Border(left: BorderSide(color: Color(0xff2563eb), width: 4)),
          ),
          alignment: Alignment.centerLeft,
          child: Wrap(
            spacing: 10,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              Text(
                '选择${group.label}',
                style: TextStyle(
                  fontSize: 17,
                  fontWeight: FontWeight.w800,
                  color: context.cashier.ink,
                ),
              ),
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
                decoration: BoxDecoration(
                  color: isDark ? const Color(0xff1e293b) : const Color(0xffeff6ff),
                  borderRadius: BorderRadius.circular(4),
                  border: Border.all(
                    color: isDark ? const Color(0xff334155) : const Color(0xffbfdbfe),
                    width: 0.8,
                  ),
                ),
                child: Text(
                  '单选',
                  style: TextStyle(
                    fontSize: 11,
                    fontWeight: FontWeight.w700,
                    color: isDark ? const Color(0xff93c5fd) : const Color(0xff1d4ed8),
                  ),
                ),
              ),
              if (selected.isNotEmpty)
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                  decoration: BoxDecoration(
                    color: context.cashier.subtle,
                    borderRadius: BorderRadius.circular(6),
                  ),
                  child: Text(
                    '已选：$selected',
                    style: const TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w700,
                      color: Color(0xff2563eb),
                    ),
                  ),
                ),
            ],
          ),
        ),
        const SizedBox(height: 12),
        Wrap(
          spacing: 16,
          runSpacing: 12,
          children: [
            for (final option in group.options)
              ConstrainedBox(
                key: Key('spec-option-${group.label}-$option'),
                constraints: BoxConstraints(
                  minWidth: isCompact
                      ? metrics.minButtonWidth
                      : math.max(170.0, metrics.minButtonWidth),
                  minHeight: isCompact
                      ? metrics.minButtonHeight
                      : math.max(60.0, metrics.minButtonHeight),
                ),
                child: SizedBox(
                  height: isCompact
                      ? math.max(48.0, metrics.minButtonHeight)
                      : math.max(60.0, metrics.minButtonHeight),
                  child: IntrinsicWidth(
                    child: _SpecOptionTile(
                      option: option,
                      isSelected: selected == option,
                      onTap: () => onSelected(option),
                    ),
                  ),
                ),
              ),
          ],
        ),
      ],
    );
  }
}

class _SpecOptionTile extends StatelessWidget {
  const _SpecOptionTile({
    required this.option,
    required this.isSelected,
    required this.onTap,
  });

  final String option;
  final bool isSelected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    return Material(
      color: isSelected
          ? const Color(0xff2563eb)
          : (isDark ? context.cashier.subtle : const Color(0xfff8fafc)),
      borderRadius: BorderRadius.circular(10),
      elevation: isSelected ? 2 : 0,
      shadowColor: const Color(0xff2563eb).withValues(alpha: 0.3),
      child: InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(10),
        child: Container(
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(10),
            border: Border.all(
              color: isSelected
                  ? const Color(0xff3b82f6)
                  : context.cashier.border,
              width: isSelected ? 1.6 : 1.1,
            ),
          ),
          child: Stack(
            children: [
              Center(
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 12),
                  child: Text(
                    option,
                    textAlign: TextAlign.center,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      color: isSelected ? Colors.white : context.cashier.ink,
                      fontSize: 20,
                      fontWeight: isSelected ? FontWeight.w800 : FontWeight.w600,
                      letterSpacing: 1.5,
                    ),
                  ),
                ),
              ),
              if (isSelected)
                const Positioned(
                  top: 5,
                  right: 6,
                  child: Icon(
                    Icons.check_circle_rounded,
                    size: 15,
                    color: Colors.white,
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }
}

bool _dishMatchesSearch(String name, String query) {
  final cleanName = name.toLowerCase();
  if (cleanName.contains(query)) return true;
  final initials = _toPinyinInitials(cleanName);
  return initials.contains(query);
}

String _toPinyinInitials(String text) {
  final sb = StringBuffer();
  for (final char in text.runes) {
    if (char >= 0x4e00 && char <= 0x9fa5) {
      sb.write(_charToPinyinInitial(char));
    } else {
      sb.write(String.fromCharCode(char).toLowerCase());
    }
  }
  return sb.toString();
}

String _charToPinyinInitial(int codePoint) {
  const pinyinCharMap = <int, String>{
    0x8001: 'l', // 老
    0x80a5: 'f', // 肥
    0x6cb9: 'y', // 油
    0x8fb9: 'b', // 边
    0x738b: 'w', // 王
    0x70e4: 'k', // 烤
    0x8089: 'r', // 肉
    0x4e32: 'c', // 串
    0x7f8a: 'y', // 羊
    0x725b: 'n', // 牛
    0x732a: 'z', // 猪
    0x9e21: 'j', // 鸡
    0x9e2d: 'y', // 鸭
    0x9c7c: 'y', // 鱼
    0x867e: 'x', // 虾
    0x87f9: 'x', // 蟹
    0x7172: 'b', // 煲
    0x6c64: 't', // 汤
    0x996d: 'f', // 饭
    0x9762: 'm', // 面
    0x83dc: 'c', // 菜
    0x7279: 't', // 特
    0x8272: 's', // 色
    0x62db: 'z', // 招
    0x724c: 'p', // 牌
    0x79d8: 'm', // 秘
    0x5236: 'z', // 制
    0x9152: 'j', // 酒
    0x6c34: 's', // 水
    0x5564: 'p', // 啤
    0x9ec4: 'h', // 黄
    0x74dc: 'g', // 瓜
    0x62cd: 'p', // 拍
    0x8fa3: 'l', // 辣
    0x9ebb: 'm', // 麻
    0x9999: 'x', // 香
    0x80a0: 'c', // 肠
    0x51c9: 'l', // 凉
    0x62cc: 'b', // 拌
    0x751f: 's', // 生
    0x869d: 'h', // 蚝
    0x8106: 'c', // 脆
    0x9aa8: 'g', // 骨
    0x5fc3: 'x', // 心
    0x8170: 'y', // 腰
    0x5b50: 'z', // 子
  };
  return pinyinCharMap[codePoint] ?? '';
}
