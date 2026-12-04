import 'dart:io';
import 'dart:math' as math;

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';

import '../../../core/shop_summary.dart';
import '../../../core/terminal_device_service.dart';
import '../../cashier_settings/data/cashier_settings_repository.dart';
import '../../cashier_settings/domain/cashier_settings.dart';
import '../../cashier_settings/presentation/cashier_settings_shared.dart';
import '../../cashier_shift/data/cashier_shift_repository.dart';
import '../../cashier_shift/domain/cashier_shift.dart';
import '../../tables/data/table_repository.dart';
import 'cashier_home_wallpaper_storage.dart';
import 'cashier_shell.dart';

@immutable
class CashierHomeSnapshot {
  const CashierHomeSnapshot({
    this.dineInCount = 0,
    this.shiftLoaded = false,
    this.currentShift,
    this.todayRevenue,
  });

  final int dineInCount;
  final bool shiftLoaded;
  final CashierShift? currentShift;
  final double? todayRevenue;
}

class CashierHomeWallpaperBackdrop extends StatelessWidget {
  const CashierHomeWallpaperBackdrop({
    super.key,
    required this.config,
  });

  final CashierHomeWallpaperConfig config;

  @override
  Widget build(BuildContext context) {
    final brightness = Theme.of(context).brightness;
    final preset = config.effectivePresetFor(brightness);
    final customPath = config.customImagePath;

    if (customPath != null && customPath.trim().isNotEmpty) {
      return Stack(
        fit: StackFit.expand,
        children: [
          _PresetWallpaperCanvas(preset: preset),
          Image.file(
            File(customPath),
            fit: BoxFit.cover,
            width: double.infinity,
            height: double.infinity,
            errorBuilder: (_, __, ___) => _PresetWallpaperCanvas(preset: preset),
          ),
          const ColoredBox(color: Color(0x380F172A)),
        ],
      );
    }
    return _PresetWallpaperCanvas(preset: preset);
  }
}

class _PresetWallpaperCanvas extends StatelessWidget {
  const _PresetWallpaperCanvas({required this.preset});

  final CashierHomeWallpaperPreset preset;

  @override
  Widget build(BuildContext context) {
    return CustomPaint(
      painter: _WallpaperGradientPainter(preset),
      size: Size.infinite,
    );
  }
}

class _WallpaperGradientPainter extends CustomPainter {
  const _WallpaperGradientPainter(this.preset);

  final CashierHomeWallpaperPreset preset;

  @override
  void paint(Canvas canvas, Size size) {
    final rect = Offset.zero & size;
    final maxDim = math.max(size.width, size.height);

    void paintLinear(
      double angleDeg,
      List<Color> colors,
      List<double> stops,
    ) {
      final rad = (angleDeg - 90) * math.pi / 180.0;
      final dx = math.cos(rad);
      final dy = math.sin(rad);
      final paint = Paint()
        ..shader = LinearGradient(
          begin: Alignment(-dx, -dy),
          end: Alignment(dx, dy),
          colors: colors,
          stops: stops,
        ).createShader(rect);
      canvas.drawRect(rect, paint);
    }

    void paintRadial(
      double cxFraction,
      double cyFraction,
      double radiusFraction,
      Color centerColor,
    ) {
      final center = Offset(size.width * cxFraction, size.height * cyFraction);
      final radius = maxDim * radiusFraction;
      final paint = Paint()
        ..shader = RadialGradient(
          colors: [centerColor, centerColor.withValues(alpha: 0)],
          stops: const [0.0, 1.0],
        ).createShader(Rect.fromCircle(center: center, radius: radius));
      canvas.drawRect(rect, paint);
    }

    switch (preset) {
      case CashierHomeWallpaperPreset.mist:
        paintLinear(
          145,
          const [Color(0xFFEEF2F7), Color(0xFFE5ECF4), Color(0xFFEDF1F6)],
          const [0.0, 0.52, 1.0],
        );
        paintRadial(0.18, 0.20, 0.46, const Color.fromRGBO(191, 219, 254, 0.52));
        paintRadial(0.82, 0.78, 0.48, const Color.fromRGBO(254, 215, 170, 0.42));
      case CashierHomeWallpaperPreset.ivory:
        paintLinear(
          150,
          const [Color(0xFFFBF8F3), Color(0xFFF4ECE1), Color(0xFFF8F3EC)],
          const [0.0, 0.55, 1.0],
        );
        paintRadial(0.22, 0.18, 0.45, const Color.fromRGBO(253, 230, 138, 0.45));
        paintRadial(0.80, 0.82, 0.48, const Color.fromRGBO(254, 205, 211, 0.36));
      case CashierHomeWallpaperPreset.coastal:
        paintLinear(
          145,
          const [Color(0xFFE6F4F6), Color(0xFFDCEBF5), Color(0xFFE8F1F8)],
          const [0.0, 0.54, 1.0],
        );
        paintRadial(0.16, 0.24, 0.46, const Color.fromRGBO(153, 246, 228, 0.52));
        paintRadial(0.84, 0.72, 0.50, const Color.fromRGBO(147, 197, 253, 0.48));
      case CashierHomeWallpaperPreset.brandPhoto:
        paintLinear(
          135,
          const [Color(0xFF271C19), Color(0xFF3E2723), Color(0xFF1C1917)],
          const [0.0, 0.48, 1.0],
        );
        paintRadial(0.50, 0.35, 0.56, const Color.fromRGBO(234, 88, 12, 0.28));
        paintRadial(0.15, 0.85, 0.52, const Color.fromRGBO(180, 83, 9, 0.35));
        paintRadial(0.88, 0.18, 0.45, const Color.fromRGBO(251, 146, 60, 0.25));
      case CashierHomeWallpaperPreset.obsidian:
        paintLinear(
          155,
          const [Color(0xFF09090B), Color(0xFF111319), Color(0xFF0A0B0F)],
          const [0.0, 0.52, 1.0],
        );
        paintRadial(0.20, 0.20, 0.45, const Color.fromRGBO(59, 130, 246, 0.16));
        paintRadial(0.82, 0.80, 0.46, const Color.fromRGBO(139, 92, 246, 0.16));
    }
  }

  @override
  bool shouldRepaint(covariant _WallpaperGradientPainter oldDelegate) =>
      oldDelegate.preset != preset;
}

class CashierHomePage extends StatefulWidget {
  const CashierHomePage({
    super.key,
    required this.storeName,
    required this.currentShop,
    required this.currentShopId,
    required this.timeText,
    required this.visibleSections,
    required this.permissions,
    required this.isSuperAdmin,
    required this.tableRepository,
    required this.shiftRepository,
    required this.settingsRepository,
    required this.hangOrderCount,
    required this.fulfillmentCount,
    required this.businessOpen,
    required this.kdsAvailable,
    required this.wallpaperConfig,
    required this.onSelectSection,
    required this.onOpenManageDestination,
    this.onOpenFulfillment,
    required this.onPickupOrder,
    this.onOpenKds,
    required this.onOpenWallpaperPicker,
    this.renderBackdrop = false,
  });

  final String storeName;
  final ShopSummary? currentShop;
  final int? currentShopId;
  final String timeText;
  final Set<CashierSection> visibleSections;
  final Set<String> permissions;
  final bool isSuperAdmin;
  final TableRepository tableRepository;
  final CashierShiftRepository shiftRepository;
  final CashierSettingsRepository settingsRepository;
  final int hangOrderCount;
  final int fulfillmentCount;
  final bool? businessOpen;
  final bool kdsAvailable;
  final CashierHomeWallpaperConfig wallpaperConfig;
  final ValueChanged<CashierSection> onSelectSection;
  final ValueChanged<SettingsDestination> onOpenManageDestination;
  final VoidCallback? onOpenFulfillment;
  final VoidCallback onPickupOrder;
  final VoidCallback? onOpenKds;
  final VoidCallback onOpenWallpaperPicker;

  /// When embedded inside [CashierShell] with [CashierShell.backgroundBackdrop],
  /// set false so the full-bleed wallpaper sits seamlessly behind TopBar + body.
  final bool renderBackdrop;

  @override
  State<CashierHomePage> createState() => _CashierHomePageState();
}

class _CashierHomePageState extends State<CashierHomePage> {
  CashierHomeSnapshot _snapshot = const CashierHomeSnapshot();
  int _loadGeneration = 0;

  @override
  void initState() {
    super.initState();
    _loadSnapshot();
  }

  @override
  void didUpdateWidget(covariant CashierHomePage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.currentShopId != widget.currentShopId ||
        oldWidget.tableRepository != widget.tableRepository ||
        oldWidget.shiftRepository != widget.shiftRepository ||
        !setEquals(oldWidget.permissions, widget.permissions)) {
      _snapshot = const CashierHomeSnapshot();
      _loadSnapshot();
    }
  }

  Future<void> _loadSnapshot() async {
    final generation = ++_loadGeneration;
    final requestShopId = widget.currentShopId;
    final canOperateCashier = widget.permissions.contains('cashier:operate');
    final canViewReport = widget.permissions.contains('report:view');

    var dineInCount = 0;
    var shiftLoaded = false;
    CashierShift? currentShift;
    double? todayRevenue;

    await Future.wait([
      () async {
        try {
          final overview = await widget.tableRepository.loadTableOverview();
          dineInCount = overview.dineInCount;
        } catch (_) {
          dineInCount = 0;
        }
      }(),
      if (canOperateCashier)
        () async {
          try {
            currentShift = await widget.shiftRepository.loadCurrentShift();
            shiftLoaded = true;
          } catch (_) {
            shiftLoaded = false;
            currentShift = null;
          }
        }(),
      if (canViewReport && requestShopId != null && requestShopId > 0)
        () async {
          try {
            final report = await widget.shiftRepository.loadTodayReport(
              shopId: requestShopId,
            );
            todayRevenue = report.revenue;
          } catch (_) {
            todayRevenue = null;
          }
        }(),
    ]);

    if (!mounted ||
        generation != _loadGeneration ||
        widget.currentShopId != requestShopId) {
      return;
    }

    setState(() {
      _snapshot = CashierHomeSnapshot(
        dineInCount: dineInCount,
        shiftLoaded: shiftLoaded,
        currentShift: currentShift,
        todayRevenue: todayRevenue,
      );
    });
  }

  bool _isDarkSurface(BuildContext context) {
    final brightness = Theme.of(context).brightness;
    final effectivePreset = widget.wallpaperConfig.effectivePresetFor(
      brightness,
    );
    return brightness == Brightness.dark ||
        (!widget.wallpaperConfig.hasCustomImage &&
            effectivePreset.isDarkBackdrop);
  }

  List<_HomeTileSpec> _buildTiles(bool dark) {
    final tiles = <_HomeTileSpec>[];

    // 第 1 排（餐中高频核心收银区）：桌台 -> 点餐 -> 账单 -> 会员 -> 菜品沽清
    if (widget.visibleSections.contains(CashierSection.table)) {
      tiles.add(
        _HomeTileSpec(
          key: const Key('cashier-home-tile-table'),
          label: '桌台',
          icon: Icons.grid_view_rounded,
          iconBg: dark ? const Color(0x293B82F6) : const Color(0xFFEFF6FF),
          iconFg: dark ? const Color(0xFF60A5FA) : const Color(0xFF2563EB),
          badgeCount: _snapshot.dineInCount,
          badgeBlue: true,
          onTap: () => widget.onSelectSection(CashierSection.table),
        ),
      );
    }
    if (widget.visibleSections.contains(CashierSection.ordering)) {
      tiles.add(
        _HomeTileSpec(
          key: const Key('cashier-home-tile-ordering'),
          label: '点餐',
          icon: Icons.restaurant_menu_rounded,
          iconBg: dark ? const Color(0x2EF97316) : const Color(0xFFFFF7ED),
          iconFg: dark ? const Color(0xFFFB923C) : const Color(0xFFEA580C),
          badgeCount: widget.permissions.contains('cashier:operate')
              ? widget.hangOrderCount
              : 0,
          onTap: () => widget.onSelectSection(CashierSection.ordering),
        ),
      );
    }
    if (widget.visibleSections.contains(CashierSection.bills)) {
      tiles.add(
        _HomeTileSpec(
          key: const Key('cashier-home-tile-bills'),
          label: '账单',
          icon: Icons.receipt_long_rounded,
          iconBg: dark ? const Color(0x296366F1) : const Color(0xFFEEF2FF),
          iconFg: dark ? const Color(0xFF818CF8) : const Color(0xFF4F46E5),
          onTap: () => widget.onSelectSection(CashierSection.bills),
        ),
      );
    }
    if (widget.visibleSections.contains(CashierSection.members)) {
      tiles.add(
        _HomeTileSpec(
          key: const Key('cashier-home-tile-members'),
          label: '会员',
          icon: Icons.people_alt_outlined,
          iconBg: dark ? const Color(0x29EC4899) : const Color(0xFFFDF2F8),
          iconFg: dark ? const Color(0xFFF472B6) : const Color(0xFFDB2777),
          onTap: () => widget.onSelectSection(CashierSection.members),
        ),
      );
    }
    if (widget.visibleSections.contains(CashierSection.dishStatus)) {
      tiles.add(
        _HomeTileSpec(
          key: const Key('cashier-home-tile-dishStatus'),
          label: '菜品沽清',
          icon: Icons.room_service_outlined,
          iconBg: dark ? const Color(0x29EC4899) : const Color(0xFFFDF2F8),
          iconFg: dark ? const Color(0xFFFB7185) : const Color(0xFFE11D48),
          onTap: () => widget.onSelectSection(CashierSection.dishStatus),
        ),
      );
    }

    // 第 2 排（班次与管理低频区）：日结 -> 报表 -> 门店管理 -> 系统设置 -> 更多
    if (widget.visibleSections.contains(CashierSection.shift)) {
      tiles.add(
        _HomeTileSpec(
          key: const Key('cashier-home-tile-shift'),
          label: '日结',
          icon: Icons.event_available_rounded,
          iconBg: dark ? const Color(0x298B5CF6) : const Color(0xFFF5F3FF),
          iconFg: dark ? const Color(0xFFA78BFA) : const Color(0xFF7C3AED),
          onTap: () => widget.onSelectSection(CashierSection.shift),
        ),
      );
    }
    if (widget.visibleSections.contains(CashierSection.report)) {
      tiles.add(
        _HomeTileSpec(
          key: const Key('cashier-home-tile-report'),
          label: '报表',
          icon: Icons.bar_chart_rounded,
          iconBg: dark ? const Color(0x2914B8A6) : const Color(0xFFF0FDFA),
          iconFg: dark ? const Color(0xFF2DD4BF) : const Color(0xFF0D9488),
          onTap: () => widget.onSelectSection(CashierSection.report),
        ),
      );
    }
    if (widget.visibleSections.contains(CashierSection.manage)) {
      tiles.add(
        _HomeTileSpec(
          key: const Key('cashier-home-tile-manage'),
          label: '门店管理',
          icon: Icons.storefront_rounded,
          iconBg: dark ? const Color(0x29F59E0B) : const Color(0xFFFFFBEB),
          iconFg: dark ? const Color(0xFFFBBF24) : const Color(0xFFD97706),
          onTap: () => widget.onSelectSection(CashierSection.manage),
        ),
      );
    }
    if (widget.visibleSections.contains(CashierSection.settings)) {
      tiles.add(
        _HomeTileSpec(
          key: const Key('cashier-home-tile-settings'),
          label: '系统设置',
          icon: Icons.settings_outlined,
          iconBg: dark ? const Color(0x2964748B) : const Color(0xFFF1F5F9),
          iconFg: dark ? const Color(0xFFCBD5E1) : const Color(0xFF475569),
          onTap: () => widget.onSelectSection(CashierSection.settings),
        ),
      );
    }

    // 10. 更多 — always available
    tiles.add(
      _HomeTileSpec(
        key: const Key('cashier-home-tile-more'),
        label: '更多',
        icon: Icons.apps_rounded,
        iconBg: dark ? const Color(0x2994A3B8) : const Color(0xFFF1F5F9),
        iconFg: dark ? const Color(0xFFCBD5E1) : const Color(0xFF334155),
        badgeCount: widget.permissions.contains('order:view')
            ? widget.fulfillmentCount
            : 0,
        onTap: _openMoreModal,
      ),
    );

    return tiles;
  }

  Future<void> _openMoreModal() async {
    final dark = _isDarkSurface(context);
    final openFulfillment = widget.onOpenFulfillment;
    final openKds = widget.onOpenKds;
    await showDialog<void>(
      context: context,
      barrierColor: dark ? const Color(0x99000000) : const Color(0x570F172A),
      builder: (dialogContext) => _CashierMoreModal(
        dark: dark,
        visibleSections: widget.visibleSections,
        permissions: widget.permissions,
        isSuperAdmin: widget.isSuperAdmin,
        fulfillmentCount: widget.fulfillmentCount,
        onOpenFulfillment: openFulfillment == null
            ? null
            : () {
                Navigator.of(dialogContext).pop();
                openFulfillment();
              },
        onOpenDishStatus: () {
          Navigator.of(dialogContext).pop();
          widget.onSelectSection(CashierSection.dishStatus);
        },
        onPickupOrder: () {
          Navigator.of(dialogContext).pop();
          widget.onPickupOrder();
        },
        onOpenReceivable: () {
          Navigator.of(dialogContext).pop();
          widget.onOpenManageDestination(SettingsDestination.receivable);
        },
        onOpenStoreInfo: () {
          Navigator.of(dialogContext).pop();
          _openStoreInfoModal();
        },
        onOpenPrinter: () {
          Navigator.of(dialogContext).pop();
          widget.onOpenManageDestination(SettingsDestination.printer);
        },
        onOpenKds: openKds == null
            ? null
            : () {
                Navigator.of(dialogContext).pop();
                openKds();
              },
        onOpenSettings: () {
          Navigator.of(dialogContext).pop();
          widget.onSelectSection(CashierSection.settings);
        },
      ),
    );
  }

  Future<void> _openStoreInfoModal() async {
    final dark = _isDarkSurface(context);
    await showDialog<void>(
      context: context,
      barrierColor: dark ? const Color(0x99000000) : const Color(0x570F172A),
      builder: (_) => _CashierStoreInfoModal(
        dark: dark,
        storeName: widget.storeName,
        currentShop: widget.currentShop,
        businessOpen: widget.businessOpen,
        kdsAvailable: widget.kdsAvailable,
        settingsRepository: widget.settingsRepository,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final brightness = Theme.of(context).brightness;
    final effectivePreset = widget.wallpaperConfig.effectivePresetFor(
      brightness,
    );
    final hasDarkBackdrop =
        widget.wallpaperConfig.hasCustomImage || effectivePreset.isDarkBackdrop;
    final dark = _isDarkSurface(context);
    final tiles = _buildTiles(dark);

    return LayoutBuilder(
      builder: (context, constraints) {
        final metrics = _HomeLayoutMetrics.resolve(
          constraints.maxWidth,
          constraints.maxHeight,
        );

        final stageContent = Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            _StageHeader(
              timeText: widget.timeText,
              storeName: widget.storeName,
              snapshot: _snapshot,
              canOperateCashier: widget.permissions.contains('cashier:operate'),
              canViewReport: widget.permissions.contains('report:view'),
              dark: dark,
              hasDarkBackdrop: hasDarkBackdrop,
              clockSize: metrics.clockSize,
              pillFontSize: metrics.pillFontSize,
              pillHPad: metrics.pillHPad,
              pillVPad: metrics.pillVPad,
              pillSepGap: metrics.pillSepGap,
            ),
            SizedBox(height: metrics.stageGap),
            SizedBox(
              key: const Key('cashier-home-grid'),
              width: metrics.gridWidth,
              child: Wrap(
                spacing: metrics.gap,
                runSpacing: metrics.gap,
                children: [
                  for (final tile in tiles)
                    _PosAppLauncherTile(
                      spec: tile,
                      width: metrics.tileW,
                      height: metrics.tileH,
                      radius: metrics.tileRadius,
                      iconBox: metrics.iconBox,
                      iconRadius: metrics.iconRadius,
                      iconSize: metrics.iconSize,
                      labelSize: metrics.labelSize,
                      innerGap: metrics.tileInnerGap,
                      contentHPad: metrics.tileHPad,
                      contentVPad: metrics.tileVPad,
                      badgeScale: metrics.badgeScale,
                      dark: dark,
                    ),
                ],
              ),
            ),
          ],
        );

        return Stack(
          fit: StackFit.expand,
          children: [
            if (widget.renderBackdrop)
              Positioned.fill(
                child: CashierHomeWallpaperBackdrop(
                  config: widget.wallpaperConfig,
                ),
              ),
            SingleChildScrollView(
              physics: const ClampingScrollPhysics(),
              padding: EdgeInsets.fromLTRB(
                metrics.hPad,
                metrics.topPad,
                metrics.hPad,
                metrics.bottomPad,
              ),
              child: ConstrainedBox(
                constraints: BoxConstraints(
                  minHeight: math.max(
                    0,
                    constraints.maxHeight - (metrics.topPad + metrics.bottomPad),
                  ),
                ),
                child: Align(
                  alignment: metrics.isMobile
                      ? Alignment.topCenter
                      : Alignment.center,
                  child: stageContent,
                ),
              ),
            ),
            Positioned(
              right: metrics.isMobile ? 14 : 22,
              bottom: metrics.isMobile ? 14 : 18,
              child: _WallpaperFab(
                dark: dark,
                compact: metrics.isMobile,
                onTap: widget.onOpenWallpaperPicker,
              ),
            ),
          ],
        );
      },
    );
  }
}

@immutable
class _HomeLayoutMetrics {
  const _HomeLayoutMetrics({
    required this.cols,
    required this.isMobile,
    required this.tileW,
    required this.tileH,
    required this.gap,
    required this.tileRadius,
    required this.iconBox,
    required this.iconRadius,
    required this.iconSize,
    required this.labelSize,
    required this.tileInnerGap,
    required this.tileHPad,
    required this.tileVPad,
    required this.badgeScale,
    required this.clockSize,
    required this.stageGap,
    required this.pillFontSize,
    required this.pillHPad,
    required this.pillVPad,
    required this.pillSepGap,
    required this.hPad,
    required this.topPad,
    required this.bottomPad,
  });

  final int cols;
  final bool isMobile;
  final double tileW;
  final double tileH;
  final double gap;
  final double tileRadius;
  final double iconBox;
  final double iconRadius;
  final double iconSize;
  final double labelSize;
  final double tileInnerGap;
  final double tileHPad;
  final double tileVPad;
  final double badgeScale;
  final double clockSize;
  final double stageGap;
  final double pillFontSize;
  final double pillHPad;
  final double pillVPad;
  final double pillSepGap;
  final double hPad;
  final double topPad;
  final double bottomPad;

  double get gridWidth => tileW * cols + gap * (cols - 1);

  factory _HomeLayoutMetrics.resolve(double width, double height) {
    final safeW = width.isFinite && width > 0 ? width : 1280.0;
    final safeH = height.isFinite && height > 0 ? height : 800.0;

    final isMobile = safeW <= 680;
    final isTabletPortrait = !isMobile && safeW <= 900 && safeH > safeW;
    final isShortViewport = !isMobile && safeH < 440;
    final cols = (isMobile || isTabletPortrait) ? 3 : 5;

    final hPad = isMobile
        ? (safeW * 0.036).clamp(12.0, 20.0)
        : (isTabletPortrait
            ? (safeW * 0.055).clamp(24.0, 44.0)
            : (safeW * 0.055).clamp(24.0, 56.0));
    final topPad = isMobile ? 26.0 : (isShortViewport ? 8.0 : 22.0);
    final bottomPad = isMobile ? 72.0 : (isShortViewport ? 12.0 : 54.0);
    final availableW = math.max(240.0, safeW - hPad * 2);

    double rawTileW;
    double rawGap;
    if (isMobile) {
      rawGap = (safeW * 0.036).clamp(10.0, 18.0).roundToDouble();
      final tileWByWidth = (availableW - rawGap * (cols - 1)) / cols;
      rawTileW = tileWByWidth.clamp(84.0, 136.0).roundToDouble();
    } else if (isTabletPortrait) {
      final desiredGridW = (safeW * 0.84).clamp(520.0, 720.0);
      final gridWBudget = math.min(desiredGridW, availableW);
      final tileWByWidth = gridWBudget / 3.33;
      final sByHeight = ((safeH - (topPad + bottomPad)) / 740.0).clamp(
        0.65,
        1.40,
      );
      final tileWByHeight = 138.0 * sByHeight;
      rawTileW = math
          .min(tileWByWidth, tileWByHeight)
          .clamp(120.0, 196.0)
          .roundToDouble();
      rawGap = (20.0 * (rawTileW / 138.0)).clamp(12.0, 28.0).roundToDouble();
    } else {
      final targetRatio = safeW <= 1120
          ? 0.86
          : (safeW <= 1440 ? 0.80 : 0.66);
      final desiredGridW = (safeW * targetRatio).clamp(600.0, 1280.0);
      final gridWBudget = math.min(desiredGridW, availableW);
      final tileWByWidth = gridWBudget / 5.696;
      final sByHeight = ((safeH - (topPad + bottomPad)) / 416.0).clamp(
        0.56,
        1.55,
      );
      final tileWByHeight = 138.0 * sByHeight;
      rawTileW = math
          .min(tileWByWidth, tileWByHeight)
          .clamp(80.0, 210.0)
          .roundToDouble();
      rawGap = (24.0 * (rawTileW / 138.0)).clamp(12.0, 34.0).roundToDouble();
    }

    final maxFittingTileW = ((availableW - rawGap * (cols - 1)) / cols)
        .floorToDouble();
    final tileW = math.min(rawTileW, math.max(72.0, maxFittingTileW));
    final scale = tileW / 138.0;

    return _HomeLayoutMetrics(
      cols: cols,
      isMobile: isMobile,
      tileW: tileW,
      tileH: (tileW * (isMobile ? 1.04 : 1.03)).roundToDouble(),
      gap: rawGap,
      tileRadius: (26.0 * scale).clamp(18.0, 38.0),
      iconBox: (58.0 * scale).clamp(36.0, 92.0),
      iconRadius: (17.0 * scale).clamp(11.0, 26.0),
      iconSize: (28.0 * scale).clamp(18.0, 44.0),
      labelSize: (16.0 * scale).clamp(12.0, 24.0),
      tileInnerGap: (12.0 * scale).clamp(6.0, 20.0),
      tileHPad: (10.0 * scale).clamp(6.0, 16.0),
      tileVPad: (14.0 * scale).clamp(6.0, 20.0),
      badgeScale: scale.clamp(0.85, 1.45),
      clockSize: (38.0 * scale).clamp(24.0, 56.0),
      stageGap: (26.0 * scale).clamp(12.0, 38.0),
      pillFontSize: (12.5 * scale).clamp(11.5, 16.0),
      pillHPad: (16.0 * scale).clamp(12.0, 24.0),
      pillVPad: (6.0 * scale).clamp(5.0, 9.0),
      pillSepGap: (10.0 * scale).clamp(7.0, 14.0),
      hPad: hPad,
      topPad: topPad,
      bottomPad: bottomPad,
    );
  }
}

class _StageHeader extends StatelessWidget {
  const _StageHeader({
    required this.timeText,
    required this.storeName,
    required this.snapshot,
    required this.canOperateCashier,
    required this.canViewReport,
    required this.dark,
    required this.hasDarkBackdrop,
    required this.clockSize,
    required this.pillFontSize,
    required this.pillHPad,
    required this.pillVPad,
    required this.pillSepGap,
  });

  final String timeText;
  final String storeName;
  final CashierHomeSnapshot snapshot;
  final bool canOperateCashier;
  final bool canViewReport;
  final bool dark;
  final bool hasDarkBackdrop;
  final double clockSize;
  final double pillFontSize;
  final double pillHPad;
  final double pillVPad;
  final double pillSepGap;

  @override
  Widget build(BuildContext context) {
    final clockColor = hasDarkBackdrop
        ? const Color(0xFFF8FAFC)
        : const Color(0xFF111827);
    final pillBg = dark
        ? const Color(0xC71C1C20)
        : const Color(0xC7FFFFFF);
    final pillBorder = dark
        ? const Color(0x1AFFFFFF)
        : const Color(0x4294A3B8);
    final secondaryColor = dark
        ? const Color(0xFFCBD5E1)
        : const Color(0xFF4B5563);
    final strongColor = dark
        ? const Color(0xFFF8FAFC)
        : const Color(0xFF111827);
    final sepColor = dark
        ? const Color(0x9994A3B8)
        : const Color(0x996B7280);
    final fontSize = pillFontSize;

    final segments = <Widget>[
      Text(
        storeName,
        style: TextStyle(
          fontSize: fontSize,
          fontWeight: FontWeight.w600,
          color: secondaryColor,
        ),
      ),
    ];

    if (canOperateCashier && snapshot.shiftLoaded) {
      final shift = snapshot.currentShift;
      if (shift != null && shift.id > 0) {
        segments.add(
          Text.rich(
            TextSpan(
              style: TextStyle(
                fontSize: fontSize,
                fontWeight: FontWeight.w600,
                color: secondaryColor,
                fontFeatures: const [FontFeature.tabularFigures()],
              ),
              children: [
                const TextSpan(text: '当班 '),
                TextSpan(
                  text: '#${shift.id}',
                  style: TextStyle(
                    color: strongColor,
                    fontWeight: FontWeight.w800,
                  ),
                ),
              ],
            ),
          ),
        );
      } else {
        segments.add(
          Text(
            '未开班',
            style: TextStyle(
              fontSize: fontSize,
              fontWeight: FontWeight.w600,
              color: secondaryColor,
            ),
          ),
        );
      }
    }

    if (canViewReport && snapshot.todayRevenue != null) {
      segments.add(
        Text.rich(
          TextSpan(
            style: TextStyle(
              fontSize: fontSize,
              fontWeight: FontWeight.w600,
              color: secondaryColor,
              fontFeatures: const [FontFeature.tabularFigures()],
            ),
            children: [
              const TextSpan(text: '今日实收 '),
              TextSpan(
                text: '¥${_formatHomeAmount(snapshot.todayRevenue!)}',
                style: TextStyle(
                  color: strongColor,
                  fontWeight: FontWeight.w800,
                ),
              ),
            ],
          ),
        ),
      );
    }

    final pillChildren = <Widget>[];
    for (var i = 0; i < segments.length; i++) {
      if (i > 0) {
        pillChildren.add(SizedBox(width: pillSepGap));
        pillChildren.add(
          Container(
            width: 3,
            height: 3,
            decoration: BoxDecoration(
              shape: BoxShape.circle,
              color: sepColor,
            ),
          ),
        );
        pillChildren.add(SizedBox(width: pillSepGap));
      }
      pillChildren.add(segments[i]);
    }

    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        Text(
          timeText,
          key: const Key('cashier-home-clock'),
          style: TextStyle(
            fontSize: clockSize,
            fontWeight: FontWeight.w800,
            letterSpacing: -0.8,
            height: 1.05,
            color: clockColor,
            fontFeatures: const [FontFeature.tabularFigures()],
            shadows: [
              Shadow(
                color: hasDarkBackdrop
                    ? const Color(0x40000000)
                    : const Color(0x140F172A),
                offset: const Offset(0, 2),
                blurRadius: 10,
              ),
            ],
          ),
        ),
        const SizedBox(height: 8),
        Container(
          key: const Key('cashier-home-status-pill'),
          padding: EdgeInsets.symmetric(
            horizontal: pillHPad,
            vertical: pillVPad,
          ),
          decoration: BoxDecoration(
            color: pillBg,
            borderRadius: BorderRadius.circular(999),
            border: Border.all(color: pillBorder),
            boxShadow: const [
              BoxShadow(
                color: Color(0x0F0F172A),
                offset: Offset(0, 4),
                blurRadius: 14,
              ),
            ],
          ),
          child: Wrap(
            alignment: WrapAlignment.center,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: pillChildren,
          ),
        ),
      ],
    );
  }
}

class _HomeTileSpec {
  const _HomeTileSpec({
    required this.key,
    required this.label,
    required this.icon,
    required this.iconBg,
    required this.iconFg,
    required this.onTap,
    this.badgeCount = 0,
    this.badgeBlue = false,
  });

  final Key key;
  final String label;
  final IconData icon;
  final Color iconBg;
  final Color iconFg;
  final VoidCallback onTap;
  final int badgeCount;
  final bool badgeBlue;
}

class _PosAppLauncherTile extends StatefulWidget {
  const _PosAppLauncherTile({
    required this.spec,
    required this.width,
    required this.height,
    required this.radius,
    required this.iconBox,
    required this.iconRadius,
    required this.iconSize,
    required this.labelSize,
    required this.innerGap,
    required this.contentHPad,
    required this.contentVPad,
    required this.badgeScale,
    required this.dark,
  });

  final _HomeTileSpec spec;
  final double width;
  final double height;
  final double radius;
  final double iconBox;
  final double iconRadius;
  final double iconSize;
  final double labelSize;
  final double innerGap;
  final double contentHPad;
  final double contentVPad;
  final double badgeScale;
  final bool dark;

  @override
  State<_PosAppLauncherTile> createState() => _PosAppLauncherTileState();
}

class _PosAppLauncherTileState extends State<_PosAppLauncherTile> {
  bool _hovered = false;
  bool _pressed = false;

  @override
  Widget build(BuildContext context) {
    final dark = widget.dark;
    final tileBg = dark ? const Color(0xE61C1C20) : const Color(0xF0FFFFFF);
    final tileBorder = dark
        ? const Color(0x1AFFFFFF)
        : const Color(0x3894A3B8);
    final labelColor = dark
        ? const Color(0xFFF8FAFC)
        : const Color(0xFF111827);

    final shadows = dark
        ? (_pressed
            ? const [
                BoxShadow(
                  color: Color(0x75000000),
                  offset: Offset(0, 6),
                  blurRadius: 14,
                  spreadRadius: -4,
                ),
              ]
            : _hovered
            ? const [
                BoxShadow(
                  color: Color(0xA3000000),
                  offset: Offset(0, 22),
                  blurRadius: 42,
                  spreadRadius: -8,
                ),
                BoxShadow(
                  color: Color(0x6B000000),
                  offset: Offset(0, 8),
                  blurRadius: 18,
                  spreadRadius: -4,
                ),
              ]
            : const [
                BoxShadow(
                  color: Color(0x85000000),
                  offset: Offset(0, 14),
                  blurRadius: 32,
                  spreadRadius: -6,
                ),
                BoxShadow(
                  color: Color(0x57000000),
                  offset: Offset(0, 4),
                  blurRadius: 12,
                  spreadRadius: -2,
                ),
              ])
        : (_pressed
            ? const [
                BoxShadow(
                  color: Color(0x1F0F172A),
                  offset: Offset(0, 6),
                  blurRadius: 14,
                  spreadRadius: -4,
                ),
                BoxShadow(
                  color: Color(0x0F0F172A),
                  offset: Offset(0, 2),
                  blurRadius: 4,
                ),
              ]
            : _hovered
            ? const [
                BoxShadow(
                  color: Color(0x2E0F172A),
                  offset: Offset(0, 20),
                  blurRadius: 38,
                  spreadRadius: -8,
                ),
                BoxShadow(
                  color: Color(0x140F172A),
                  offset: Offset(0, 8),
                  blurRadius: 16,
                  spreadRadius: -4,
                ),
              ]
            : const [
                BoxShadow(
                  color: Color(0x210F172A),
                  offset: Offset(0, 12),
                  blurRadius: 28,
                  spreadRadius: -6,
                ),
                BoxShadow(
                  color: Color(0x0F0F172A),
                  offset: Offset(0, 4),
                  blurRadius: 10,
                  spreadRadius: -2,
                ),
                BoxShadow(
                  color: Color(0x0A0F172A),
                  offset: Offset(0, 1),
                  blurRadius: 2,
                ),
              ]);

    final dy = _pressed ? 2.0 : (_hovered ? -4.0 : 0.0);

    return Semantics(
      button: true,
      label: widget.spec.label,
      child: MouseRegion(
        cursor: SystemMouseCursors.click,
        onEnter: (_) => setState(() => _hovered = true),
        onExit: (_) => setState(() {
          _hovered = false;
          _pressed = false;
        }),
        child: GestureDetector(
          key: widget.spec.key,
          behavior: HitTestBehavior.opaque,
          onTapDown: (_) => setState(() => _pressed = true),
          onTapUp: (_) => setState(() => _pressed = false),
          onTapCancel: () => setState(() => _pressed = false),
          onTap: widget.spec.onTap,
          child: AnimatedContainer(
            duration: const Duration(milliseconds: 150),
            curve: Curves.easeOutCubic,
            transform: Matrix4.translationValues(0, dy, 0),
            width: widget.width,
            height: widget.height,
            decoration: BoxDecoration(
              color: tileBg,
              borderRadius: BorderRadius.circular(widget.radius),
              border: Border.all(color: tileBorder, width: 1),
              boxShadow: shadows,
            ),
            child: Stack(
              clipBehavior: Clip.none,
              children: [
                Center(
                  child: Padding(
                    padding: EdgeInsets.symmetric(
                      horizontal: widget.contentHPad,
                      vertical: widget.contentVPad,
                    ),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      mainAxisAlignment: MainAxisAlignment.center,
                      children: [
                        // Pure flat soft-tinted squircle icon (zero 3D bevel/gloss/glow)
                        Container(
                          width: widget.iconBox,
                          height: widget.iconBox,
                          decoration: BoxDecoration(
                            color: widget.spec.iconBg,
                            borderRadius: BorderRadius.circular(
                              widget.iconRadius,
                            ),
                          ),
                          alignment: Alignment.center,
                          child: Icon(
                            widget.spec.icon,
                            size: widget.iconSize,
                            color: widget.spec.iconFg,
                          ),
                        ),
                        SizedBox(height: widget.innerGap),
                        Text(
                          widget.spec.label,
                          style: TextStyle(
                            fontSize: widget.labelSize,
                            fontWeight: FontWeight.w800,
                            color: labelColor,
                            letterSpacing: 0.2,
                            height: 1.2,
                          ),
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                        ),
                      ],
                    ),
                  ),
                ),
                if (widget.spec.badgeCount > 0)
                  Positioned(
                    top: (10.0 * widget.badgeScale).clamp(7.0, 16.0),
                    right: (10.0 * widget.badgeScale).clamp(7.0, 16.0),
                    child: _FlatCornerBadge(
                      count: widget.spec.badgeCount,
                      blue: widget.spec.badgeBlue,
                      scale: widget.badgeScale,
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

class _FlatCornerBadge extends StatelessWidget {
  const _FlatCornerBadge({
    required this.count,
    this.blue = false,
    this.compact = false,
    this.scale = 1.0,
  });

  final int count;
  final bool blue;
  final bool compact;
  final double scale;

  @override
  Widget build(BuildContext context) {
    final effectiveScale = compact ? 0.90 : scale;
    final size = (21.0 * effectiveScale).clamp(18.0, 30.0);
    final hPad = (6.0 * effectiveScale).clamp(5.0, 9.0);
    final fontSize = (11.0 * effectiveScale).clamp(10.0, 15.0);
    return Container(
      constraints: BoxConstraints(minWidth: size, minHeight: size),
      padding: EdgeInsets.symmetric(horizontal: hPad),
      decoration: BoxDecoration(
        color: blue ? const Color(0xFF2563EB) : const Color(0xFFEF4444),
        borderRadius: BorderRadius.circular(999),
      ),
      alignment: Alignment.center,
      child: Text(
        count > 99 ? '99+' : '$count',
        style: TextStyle(
          color: Colors.white,
          fontSize: fontSize,
          fontWeight: FontWeight.w800,
          height: 1,
          fontFeatures: const [FontFeature.tabularFigures()],
        ),
      ),
    );
  }
}

class _WallpaperFab extends StatelessWidget {
  const _WallpaperFab({
    required this.dark,
    required this.compact,
    required this.onTap,
  });

  final bool dark;
  final bool compact;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final bg = dark ? const Color(0xC71C1C20) : const Color(0xC7FFFFFF);
    final border = dark ? const Color(0x1AFFFFFF) : const Color(0x4294A3B8);
    final fg = dark ? const Color(0xFFF8FAFC) : const Color(0xFF111827);

    return Material(
      color: Colors.transparent,
      child: InkWell(
        key: const Key('cashier-home-wallpaper-fab'),
        onTap: onTap,
        borderRadius: BorderRadius.circular(999),
        child: Container(
          height: compact ? 38 : 40,
          padding: EdgeInsets.symmetric(horizontal: compact ? 12 : 14),
          decoration: BoxDecoration(
            color: bg,
            borderRadius: BorderRadius.circular(999),
            border: Border.all(color: border),
            boxShadow: const [
              BoxShadow(
                color: Color(0x1F0F172A),
                offset: Offset(0, 6),
                blurRadius: 18,
              ),
            ],
          ),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(Icons.image_outlined, size: 16, color: fg),
              const SizedBox(width: 7),
              Text(
                '自定义背景',
                style: TextStyle(
                  fontSize: compact ? 12 : 12.5,
                  fontWeight: FontWeight.w700,
                  color: fg,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _CashierMoreModal extends StatelessWidget {
  const _CashierMoreModal({
    required this.dark,
    required this.visibleSections,
    required this.permissions,
    required this.isSuperAdmin,
    required this.fulfillmentCount,
    this.onOpenFulfillment,
    required this.onOpenDishStatus,
    required this.onPickupOrder,
    required this.onOpenReceivable,
    required this.onOpenStoreInfo,
    required this.onOpenPrinter,
    this.onOpenKds,
    required this.onOpenSettings,
  });

  final bool dark;
  final Set<CashierSection> visibleSections;
  final Set<String> permissions;
  final bool isSuperAdmin;
  final int fulfillmentCount;
  final VoidCallback? onOpenFulfillment;
  final VoidCallback onOpenDishStatus;
  final VoidCallback onPickupOrder;
  final VoidCallback onOpenReceivable;
  final VoidCallback onOpenStoreInfo;
  final VoidCallback onOpenPrinter;
  final VoidCallback? onOpenKds;
  final VoidCallback onOpenSettings;

  @override
  Widget build(BuildContext context) {
    final screenW = MediaQuery.sizeOf(context).width;
    final isMobile = screenW <= 680;
    final cols = isMobile ? 3 : 4;
    final gap = isMobile ? 10.0 : 14.0;
    final canManage = visibleSections.contains(CashierSection.manage);
    final canReceivable = canManage &&
        (isSuperAdmin ||
            permissions.contains('admin:super') ||
            permissions.contains('receivable:view') ||
            permissions.contains('admin:manage'));

    final operationsTiles = <_HomeTileSpec>[
      if (onOpenFulfillment != null && permissions.contains('order:view'))
        _HomeTileSpec(
          key: const Key('more-tile-delivery'),
          label: '外卖配送',
          icon: Icons.two_wheeler_rounded,
          iconBg: dark ? const Color(0x293B82F6) : const Color(0xFFEFF6FF),
          iconFg: dark ? const Color(0xFF38BDF8) : const Color(0xFF0284C7),
          badgeCount: fulfillmentCount,
          onTap: onOpenFulfillment!,
        ),
      if (visibleSections.contains(CashierSection.dishStatus))
        _HomeTileSpec(
          key: const Key('more-tile-dishStatus'),
          label: '菜品估清',
          icon: Icons.room_service_outlined,
          iconBg: dark ? const Color(0x29EC4899) : const Color(0xFFFDF2F8),
          iconFg: dark ? const Color(0xFFFB7185) : const Color(0xFFE11D48),
          onTap: onOpenDishStatus,
        ),
      _HomeTileSpec(
        key: const Key('more-tile-pickup'),
        label: '外带打包',
        icon: Icons.shopping_bag_outlined,
        iconBg: dark ? const Color(0x2EF97316) : const Color(0xFFFFF7ED),
        iconFg: dark ? const Color(0xFFFB923C) : const Color(0xFFEA580C),
        onTap: onPickupOrder,
      ),
      if (canReceivable)
        _HomeTileSpec(
          key: const Key('more-tile-receivable'),
          label: '挂账管理',
          icon: Icons.account_balance_wallet_outlined,
          iconBg: dark ? const Color(0x2914B8A6) : const Color(0xFFF0FDFA),
          iconFg: dark ? const Color(0xFF2DD4BF) : const Color(0xFF0D9488),
          onTap: onOpenReceivable,
        ),
    ];

    final deviceTiles = <_HomeTileSpec>[
      _HomeTileSpec(
        key: const Key('more-tile-storeInfo'),
        label: '门店信息',
        icon: Icons.store_outlined,
        iconBg: dark ? const Color(0x293B82F6) : const Color(0xFFEFF6FF),
        iconFg: dark ? const Color(0xFF60A5FA) : const Color(0xFF2563EB),
        onTap: onOpenStoreInfo,
      ),
      if (canManage)
        _HomeTileSpec(
          key: const Key('more-tile-printer'),
          label: '打印设置',
          icon: Icons.print_outlined,
          iconBg: dark ? const Color(0x296366F1) : const Color(0xFFEEF2FF),
          iconFg: dark ? const Color(0xFF818CF8) : const Color(0xFF4F46E5),
          onTap: onOpenPrinter,
        ),
      if (onOpenKds != null)
        _HomeTileSpec(
          key: const Key('more-tile-kds'),
          label: '厨房 KDS',
          icon: Icons.desktop_windows_outlined,
          iconBg: dark ? const Color(0x298B5CF6) : const Color(0xFFF5F3FF),
          iconFg: dark ? const Color(0xFFA78BFA) : const Color(0xFF7C3AED),
          onTap: onOpenKds!,
        ),
      if (visibleSections.contains(CashierSection.settings))
        _HomeTileSpec(
          key: const Key('more-tile-settings'),
          label: '系统设置',
          icon: Icons.settings_outlined,
          iconBg: dark ? const Color(0x2994A3B8) : const Color(0xFFF1F5F9),
          iconFg: dark ? const Color(0xFFCBD5E1) : const Color(0xFF334155),
          onTap: onOpenSettings,
        ),
    ];

    final groupTitleColor = dark
        ? const Color(0xFF94A3B8)
        : const Color(0xFF6B7280);

    return _GlassModalDialog(
      modalKey: const Key('cashier-more-modal'),
      title: '更多功能',
      maxWidth: 620,
      dark: dark,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(
            '收银辅助作业',
            style: TextStyle(
              fontSize: 12,
              fontWeight: FontWeight.w800,
              color: groupTitleColor,
              letterSpacing: 0.4,
            ),
          ),
          const SizedBox(height: 10),
          _MoreTileGrid(
            tiles: operationsTiles,
            cols: cols,
            gap: gap,
            dark: dark,
            isMobile: isMobile,
          ),
          const SizedBox(height: 18),
          Text(
            '门店信息与终端设备',
            style: TextStyle(
              fontSize: 12,
              fontWeight: FontWeight.w800,
              color: groupTitleColor,
              letterSpacing: 0.4,
            ),
          ),
          const SizedBox(height: 10),
          _MoreTileGrid(
            tiles: deviceTiles,
            cols: cols,
            gap: gap,
            dark: dark,
            isMobile: isMobile,
          ),
        ],
      ),
    );
  }
}

class _MoreTileGrid extends StatelessWidget {
  const _MoreTileGrid({
    required this.tiles,
    required this.cols,
    required this.gap,
    required this.dark,
    required this.isMobile,
  });

  final List<_HomeTileSpec> tiles;
  final int cols;
  final double gap;
  final bool dark;
  final bool isMobile;

  @override
  Widget build(BuildContext context) {
    final tileBg = dark ? const Color(0xE61C1C20) : const Color(0xF0FFFFFF);
    final tileBorder = dark
        ? const Color(0x1AFFFFFF)
        : const Color(0x3894A3B8);
    final labelColor = dark
        ? const Color(0xFFF8FAFC)
        : const Color(0xFF111827);
    final tileHeight = isMobile ? 96.0 : 104.0;
    final tileRadius = isMobile ? 16.0 : 18.0;

    return LayoutBuilder(
      builder: (context, constraints) {
        final itemWidth = (constraints.maxWidth - gap * (cols - 1)) / cols;
        return Wrap(
          spacing: gap,
          runSpacing: gap,
          children: [
            for (final spec in tiles)
              SizedBox(
                width: itemWidth,
                height: tileHeight,
                child: Material(
                  color: Colors.transparent,
                  child: InkWell(
                    key: spec.key,
                    onTap: spec.onTap,
                    borderRadius: BorderRadius.circular(tileRadius),
                    child: Container(
                      decoration: BoxDecoration(
                        color: tileBg,
                        borderRadius: BorderRadius.circular(tileRadius),
                        border: Border.all(color: tileBorder),
                        boxShadow: dark
                            ? const [
                                BoxShadow(
                                  color: Color(0x66000000),
                                  offset: Offset(0, 8),
                                  blurRadius: 20,
                                  spreadRadius: -6,
                                ),
                              ]
                            : const [
                                BoxShadow(
                                  color: Color(0x1C0F172A),
                                  offset: Offset(0, 8),
                                  blurRadius: 20,
                                  spreadRadius: -6,
                                ),
                                BoxShadow(
                                  color: Color(0x0D0F172A),
                                  offset: Offset(0, 2),
                                  blurRadius: 6,
                                  spreadRadius: -1,
                                ),
                              ],
                      ),
                      child: Stack(
                        clipBehavior: Clip.none,
                        children: [
                          Center(
                            child: Padding(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 6,
                                vertical: 10,
                              ),
                              child: Column(
                                mainAxisSize: MainAxisSize.min,
                                children: [
                                  Container(
                                    width: 44,
                                    height: 44,
                                    decoration: BoxDecoration(
                                      color: spec.iconBg,
                                      borderRadius: BorderRadius.circular(13),
                                    ),
                                    alignment: Alignment.center,
                                    child: Icon(
                                      spec.icon,
                                      size: 21,
                                      color: spec.iconFg,
                                    ),
                                  ),
                                  const SizedBox(height: 9),
                                  Text(
                                    spec.label,
                                    style: TextStyle(
                                      fontSize: isMobile ? 12 : 13,
                                      fontWeight: FontWeight.w700,
                                      color: labelColor,
                                    ),
                                    maxLines: 1,
                                    overflow: TextOverflow.ellipsis,
                                  ),
                                ],
                              ),
                            ),
                          ),
                          if (spec.badgeCount > 0)
                            Positioned(
                              top: 6,
                              right: 6,
                              child: _FlatCornerBadge(
                                count: spec.badgeCount,
                                compact: true,
                              ),
                            ),
                        ],
                      ),
                    ),
                  ),
                ),
              ),
          ],
        );
      },
    );
  }
}

class _CashierStoreInfoModal extends StatefulWidget {
  const _CashierStoreInfoModal({
    required this.dark,
    required this.storeName,
    required this.currentShop,
    required this.businessOpen,
    required this.kdsAvailable,
    required this.settingsRepository,
  });

  final bool dark;
  final String storeName;
  final ShopSummary? currentShop;
  final bool? businessOpen;
  final bool kdsAvailable;
  final CashierSettingsRepository settingsRepository;

  @override
  State<_CashierStoreInfoModal> createState() => _CashierStoreInfoModalState();
}

class _CashierStoreInfoModalState extends State<_CashierStoreInfoModal> {
  CashierStoreSettings? _settings;
  bool _loading = true;
  bool _loadFailed = false;
  int _loadGeneration = 0;

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void didUpdateWidget(covariant _CashierStoreInfoModal oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.settingsRepository != widget.settingsRepository ||
        oldWidget.currentShop?.id != widget.currentShop?.id) {
      _load();
    }
  }

  Future<void> _load() async {
    final generation = ++_loadGeneration;
    final requestShopId = widget.currentShop?.id;
    try {
      final result = await widget.settingsRepository.loadStoreSettings();
      if (!mounted ||
          generation != _loadGeneration ||
          widget.currentShop?.id != requestShopId) {
        return;
      }
      setState(() {
        _settings = result;
        _loading = false;
        _loadFailed = false;
      });
    } catch (_) {
      if (!mounted ||
          generation != _loadGeneration ||
          widget.currentShop?.id != requestShopId) {
        return;
      }
      setState(() {
        _settings = null;
        _loading = false;
        _loadFailed = true;
      });
    }
  }

  String _pickBasic(List<String> keys) {
    final basic = _settings?.basic;
    if (basic == null) return '';
    for (final key in keys) {
      final raw = basic[key]?.toString().trim();
      if (raw != null && raw.isNotEmpty) return raw;
    }
    return '';
  }

  String _formatHours() {
    final hours = _settings?.businessHours ?? const [];
    if (hours.isEmpty) {
      return _loadFailed ? '暂无权限读取详情' : '暂未配置';
    }
    final formatted = <String>[];
    for (final slot in hours) {
      final start = (slot['start'] ?? slot['open'] ?? slot['startTime'] ?? '')
          .toString()
          .trim();
      final end = (slot['end'] ?? slot['close'] ?? slot['endTime'] ?? '')
          .toString()
          .trim();
      if (start.isNotEmpty && end.isNotEmpty) {
        formatted.add('$start - $end');
      }
    }
    if (formatted.isEmpty) {
      return _loadFailed ? '暂无权限读取详情' : '暂未配置';
    }
    return formatted.join(' / ');
  }

  @override
  Widget build(BuildContext context) {
    final dark = widget.dark;
    final isMobile = MediaQuery.sizeOf(context).width <= 680;
    final successColor = dark
        ? const Color(0xFF34D399)
        : const Color(0xFF059669);
    final dangerColor = dark
        ? const Color(0xFFF87171)
        : const Color(0xFFDC2626);
    final mutedColor = dark
        ? const Color(0xFF94A3B8)
        : const Color(0xFF6B7280);
    final subtleBg = dark ? const Color(0xD927272A) : const Color(0xE0F1F5F9);

    final storeTitle = _pickBasic(const ['name', 'storeName', 'shopName']);
    final resolvedStoreName = storeTitle.isNotEmpty
        ? storeTitle
        : (widget.currentShop?.name.isNotEmpty == true
            ? widget.currentShop!.name
            : widget.storeName);
    final shopCode = widget.currentShop?.code.trim() ?? '';
    final phone = _pickBasic(const [
      'phone',
      'tel',
      'contactPhone',
      'contact_phone',
      'mobile',
    ]);
    final address = _pickBasic(const [
      'address',
      'storeAddress',
      'shopAddress',
      'store_address',
    ]);
    final terminalId =
        TerminalDeviceService.instance.currentTerminalId?.trim() ?? '';

    final businessLabel = widget.businessOpen == true
        ? '营业中'
        : (widget.businessOpen == false ? '已关闭营业' : '状态未知');
    final businessColor = widget.businessOpen == true
        ? successColor
        : (widget.businessOpen == false ? dangerColor : mutedColor);
    final kdsLabel = widget.kdsAvailable ? '局域网正常已连' : '未接入';
    final kdsColor = widget.kdsAvailable ? successColor : mutedColor;

    final cells = <_StoreInfoCellData>[
      _StoreInfoCellData(label: '门店名称', value: resolvedStoreName),
      _StoreInfoCellData(
        label: '门店编码',
        value: shopCode.isNotEmpty ? shopCode : '暂未配置',
        tabular: true,
      ),
      _StoreInfoCellData(
        label: '当前营业状态',
        value: businessLabel,
        valueColor: businessColor,
      ),
      _StoreInfoCellData(
        label: '营业时段',
        value: _loading ? '加载中...' : _formatHours(),
        tabular: true,
      ),
      _StoreInfoCellData(
        label: '收银终端编号',
        value: terminalId.isNotEmpty ? terminalId : '当前收银终端',
        tabular: true,
      ),
      _StoreInfoCellData(
        label: '后厨 KDS 代理',
        value: kdsLabel,
        valueColor: kdsColor,
      ),
      if (phone.isNotEmpty)
        _StoreInfoCellData(
          label: '联系电话',
          value: phone,
          tabular: true,
          fullWidth: true,
        ),
      _StoreInfoCellData(
        label: '门店地址',
        value: _loading
            ? '加载中...'
            : (address.isNotEmpty
                ? address
                : (_loadFailed ? '暂无权限读取详情' : '暂未配置')),
        fullWidth: true,
      ),
    ];

    return _GlassModalDialog(
      modalKey: const Key('cashier-store-info-modal'),
      title: '门店信息',
      maxWidth: 520,
      dark: dark,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        mainAxisSize: MainAxisSize.min,
        children: [
          LayoutBuilder(
            builder: (context, constraints) {
              const gap = 10.0;
              final halfW = isMobile
                  ? constraints.maxWidth
                  : (constraints.maxWidth - gap) / 2;
              return Wrap(
                spacing: gap,
                runSpacing: gap,
                children: [
                  for (final cell in cells)
                    SizedBox(
                      width: (isMobile || cell.fullWidth)
                          ? constraints.maxWidth
                          : halfW,
                      child: _StoreInfoCell(data: cell, dark: dark),
                    ),
                ],
              );
            },
          ),
          const SizedBox(height: 16),
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
            decoration: BoxDecoration(
              color: subtleBg,
              borderRadius: BorderRadius.circular(10),
            ),
            child: Text(
              '收银端仅提供门店档案只读查看；如需修改门店资料、员工权限、供应链库存或 SaaS 套餐配置，请前往运营管理后台（admin_panel）。',
              style: TextStyle(
                fontSize: 12,
                height: 1.5,
                color: mutedColor,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _StoreInfoCellData {
  const _StoreInfoCellData({
    required this.label,
    required this.value,
    this.valueColor,
    this.tabular = false,
    this.fullWidth = false,
  });

  final String label;
  final String value;
  final Color? valueColor;
  final bool tabular;
  final bool fullWidth;
}

class _StoreInfoCell extends StatelessWidget {
  const _StoreInfoCell({required this.data, required this.dark});

  final _StoreInfoCellData data;
  final bool dark;

  @override
  Widget build(BuildContext context) {
    final bg = dark ? const Color(0xD927272A) : const Color(0xE0F1F5F9);
    final border = dark ? const Color(0x1AFFFFFF) : const Color(0x4294A3B8);
    final labelColor = dark
        ? const Color(0xFF94A3B8)
        : const Color(0xFF6B7280);
    final valueColor = data.valueColor ??
        (dark ? const Color(0xFFF8FAFC) : const Color(0xFF111827));

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(
            data.label,
            style: TextStyle(
              fontSize: 11,
              fontWeight: FontWeight.w600,
              color: labelColor,
            ),
          ),
          const SizedBox(height: 3),
          Text(
            data.value,
            style: TextStyle(
              fontSize: 14,
              fontWeight: FontWeight.w700,
              color: valueColor,
              fontFeatures: data.tabular
                  ? const [FontFeature.tabularFigures()]
                  : null,
            ),
          ),
        ],
      ),
    );
  }
}

Future<void> showCashierWallpaperPickerModal(
  BuildContext context, {
  required CashierHomeWallpaperConfig currentConfig,
  required ValueChanged<CashierHomeWallpaperPreset> onSelectPreset,
  required Future<void> Function() onPickCustomImage,
  required Future<void> Function() onReset,
}) {
  final dark = Theme.of(context).brightness == Brightness.dark ||
      (!currentConfig.hasCustomImage &&
          currentConfig
              .effectivePresetFor(Theme.of(context).brightness)
              .isDarkBackdrop);

  return showDialog<void>(
    context: context,
    barrierColor: dark ? const Color(0x99000000) : const Color(0x570F172A),
    builder: (dialogContext) => _CashierWallpaperPickerModal(
      initialConfig: currentConfig,
      onSelectPreset: onSelectPreset,
      onPickCustomImage: onPickCustomImage,
      onReset: onReset,
    ),
  );
}

class _CashierWallpaperPickerModal extends StatefulWidget {
  const _CashierWallpaperPickerModal({
    required this.initialConfig,
    required this.onSelectPreset,
    required this.onPickCustomImage,
    required this.onReset,
  });

  final CashierHomeWallpaperConfig initialConfig;
  final ValueChanged<CashierHomeWallpaperPreset> onSelectPreset;
  final Future<void> Function() onPickCustomImage;
  final Future<void> Function() onReset;

  @override
  State<_CashierWallpaperPickerModal> createState() =>
      _CashierWallpaperPickerModalState();
}

class _CashierWallpaperPickerModalState
    extends State<_CashierWallpaperPickerModal> {
  late CashierHomeWallpaperConfig _config;

  @override
  void initState() {
    super.initState();
    _config = widget.initialConfig;
  }

  @override
  Widget build(BuildContext context) {
    final brightness = Theme.of(context).brightness;
    final activePreset = _config.effectivePresetFor(brightness);
    final dark = brightness == Brightness.dark ||
        (!_config.hasCustomImage && activePreset.isDarkBackdrop);
    final isMobile = MediaQuery.sizeOf(context).width <= 680;
    final cols = isMobile ? 2 : 3;
    final subtleBg = dark ? const Color(0xD927272A) : const Color(0xE0F1F5F9);
    final border = dark ? const Color(0x1AFFFFFF) : const Color(0x4294A3B8);
    final ink = dark ? const Color(0xFFF8FAFC) : const Color(0xFF111827);
    final muted = dark ? const Color(0xFF94A3B8) : const Color(0xFF6B7280);
    final primaryBg = dark ? Colors.white : const Color(0xFF111827);
    final primaryInk = dark ? const Color(0xFF09090B) : Colors.white;

    return _GlassModalDialog(
      modalKey: const Key('cashier-wallpaper-modal'),
      title: '自定义首页背景',
      maxWidth: 540,
      dark: dark,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        mainAxisSize: MainAxisSize.min,
        children: [
          LayoutBuilder(
            builder: (context, constraints) {
              const gap = 12.0;
              final itemW = (constraints.maxWidth - gap * (cols - 1)) / cols;
              return Wrap(
                spacing: gap,
                runSpacing: gap,
                children: [
                  for (final preset in CashierHomeWallpaperPreset.values)
                    SizedBox(
                      width: itemW,
                      child: _WallpaperSwatchTile(
                        swatchKey: Key('wallpaper-swatch-${preset.name}'),
                        preset: preset,
                        selected: !_config.hasCustomImage &&
                            activePreset == preset,
                        dark: dark,
                        onTap: () {
                          setState(() {
                            _config = CashierHomeWallpaperConfig(
                              preset: preset,
                              explicitSelection: true,
                            );
                          });
                          widget.onSelectPreset(preset);
                        },
                      ),
                    ),
                  SizedBox(
                    width: itemW,
                    child: Semantics(
                      button: true,
                      label: '重置默认',
                      child: Material(
                        color: Colors.transparent,
                        child: InkWell(
                          key: const Key('wallpaper-reset-btn'),
                          onTap: () async {
                            setState(() {
                              _config = const CashierHomeWallpaperConfig();
                            });
                            await widget.onReset();
                          },
                          borderRadius: BorderRadius.circular(14),
                          child: Container(
                            padding: const EdgeInsets.all(8),
                            decoration: BoxDecoration(
                              color: subtleBg,
                              borderRadius: BorderRadius.circular(14),
                              border: Border.all(color: border, width: 2),
                            ),
                            child: Column(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Container(
                                  height: 54,
                                  width: double.infinity,
                                  decoration: BoxDecoration(
                                    color: subtleBg,
                                    borderRadius: BorderRadius.circular(9),
                                  ),
                                  alignment: Alignment.center,
                                  child: Text(
                                    '恢复默认',
                                    style: TextStyle(
                                      fontSize: 12,
                                      fontWeight: FontWeight.w700,
                                      color: muted,
                                    ),
                                  ),
                                ),
                                const SizedBox(height: 8),
                                Text(
                                  '重置默认',
                                  style: TextStyle(
                                    fontSize: 12.5,
                                    fontWeight: FontWeight.w700,
                                    color: ink,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                ],
              );
            },
          ),
          const SizedBox(height: 16),
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
            decoration: BoxDecoration(
              color: subtleBg,
              borderRadius: BorderRadius.circular(14),
              border: Border.all(color: border),
            ),
            child: Row(
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(
                        '上传自定义门店背景图',
                        style: TextStyle(
                          fontSize: 13.5,
                          fontWeight: FontWeight.w700,
                          color: ink,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        '支持 JPG / PNG 本地图片，本地持久化保存',
                        style: TextStyle(fontSize: 11.5, color: muted),
                      ),
                    ],
                  ),
                ),
                const SizedBox(width: 12),
                Material(
                  color: primaryBg,
                  borderRadius: BorderRadius.circular(9),
                  child: InkWell(
                    key: const Key('wallpaper-pick-custom-btn'),
                    onTap: () async {
                      await widget.onPickCustomImage();
                      if (context.mounted) {
                        Navigator.of(context).pop();
                      }
                    },
                    borderRadius: BorderRadius.circular(9),
                    child: Container(
                      height: 38,
                      padding: const EdgeInsets.symmetric(horizontal: 14),
                      alignment: Alignment.center,
                      child: Text(
                        '选择图片',
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w700,
                          color: primaryInk,
                        ),
                      ),
                    ),
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}

class _WallpaperSwatchTile extends StatelessWidget {
  const _WallpaperSwatchTile({
    required this.swatchKey,
    required this.preset,
    required this.selected,
    required this.dark,
    required this.onTap,
  });

  final Key swatchKey;
  final CashierHomeWallpaperPreset preset;
  final bool selected;
  final bool dark;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final subtleBg = dark ? const Color(0xD927272A) : const Color(0xE0F1F5F9);
    final border = selected
        ? const Color(0xFF2563EB)
        : (dark ? const Color(0x1AFFFFFF) : const Color(0x4294A3B8));
    final ink = dark ? const Color(0xFFF8FAFC) : const Color(0xFF111827);

    return Semantics(
      button: true,
      selected: selected,
      label: preset.displayName,
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          key: swatchKey,
          onTap: onTap,
          borderRadius: BorderRadius.circular(14),
          child: Container(
            padding: const EdgeInsets.all(8),
            decoration: BoxDecoration(
              color: subtleBg,
              borderRadius: BorderRadius.circular(14),
              border: Border.all(color: border, width: 2),
            ),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                ClipRRect(
                  borderRadius: BorderRadius.circular(9),
                  child: SizedBox(
                    height: 54,
                    width: double.infinity,
                    child: _PresetWallpaperCanvas(preset: preset),
                  ),
                ),
                const SizedBox(height: 8),
                Text(
                  preset.displayName,
                  style: TextStyle(
                    fontSize: 12.5,
                    fontWeight: FontWeight.w700,
                    color: ink,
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

class _GlassModalDialog extends StatelessWidget {
  const _GlassModalDialog({
    required this.modalKey,
    required this.title,
    required this.maxWidth,
    required this.dark,
    required this.child,
  });

  final Key modalKey;
  final String title;
  final double maxWidth;
  final bool dark;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final bg = dark ? const Color(0xFA18181C) : const Color(0xFCFFFFFF);
    final border = dark ? const Color(0x1AFFFFFF) : const Color(0xF2FFFFFF);
    final ink = dark ? const Color(0xFFF8FAFC) : const Color(0xFF111827);
    final subtle = dark ? const Color(0xD927272A) : const Color(0xE0F1F5F9);
    final secondary = dark
        ? const Color(0xFFCBD5E1)
        : const Color(0xFF4B5563);

    return Dialog(
      backgroundColor: Colors.transparent,
      insetPadding: const EdgeInsets.all(20),
      elevation: 0,
      child: ConstrainedBox(
        constraints: BoxConstraints(
          maxWidth: maxWidth,
          maxHeight: MediaQuery.sizeOf(context).height * 0.86,
        ),
        child: Container(
          key: modalKey,
          decoration: BoxDecoration(
            color: bg,
            borderRadius: BorderRadius.circular(26),
            border: Border.all(color: border),
            boxShadow: const [
              BoxShadow(
                color: Color(0x570F172A),
                offset: Offset(0, 28),
                blurRadius: 64,
                spreadRadius: -12,
              ),
            ],
          ),
          child: SingleChildScrollView(
            padding: const EdgeInsets.fromLTRB(24, 22, 24, 24),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              mainAxisSize: MainAxisSize.min,
              children: [
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        title,
                        style: TextStyle(
                          fontSize: 18,
                          fontWeight: FontWeight.w800,
                          color: ink,
                        ),
                      ),
                    ),
                    Material(
                      color: subtle,
                      borderRadius: BorderRadius.circular(10),
                      child: InkWell(
                        key: const Key('modal-close-btn'),
                        onTap: () => Navigator.of(context).pop(),
                        borderRadius: BorderRadius.circular(10),
                        child: SizedBox(
                          width: 36,
                          height: 36,
                          child: Icon(
                            Icons.close_rounded,
                            size: 18,
                            color: secondary,
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 18),
                child,
              ],
            ),
          ),
        ),
      ),
    );
  }
}

String _formatHomeAmount(double value) {
  final isWhole = (value - value.truncateToDouble()).abs() < 0.005;
  final raw = isWhole ? value.round().toString() : value.toStringAsFixed(2);
  final parts = raw.split('.');
  final intPart = parts[0];
  final negative = intPart.startsWith('-');
  final digits = negative ? intPart.substring(1) : intPart;
  final buf = StringBuffer();
  for (var i = 0; i < digits.length; i++) {
    if (i > 0 && (digits.length - i) % 3 == 0) {
      buf.write(',');
    }
    buf.write(digits[i]);
  }
  final formattedInt = '${negative ? '-' : ''}$buf';
  return parts.length > 1 ? '$formattedInt.${parts[1]}' : formattedInt;
}
