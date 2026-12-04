import 'package:flutter/material.dart';

import '../cashier_shell/presentation/cashier_tokens.dart';

/// OpenDine V2.1 正式版管理端视觉令牌（对齐锁定原型 prototype.html）。
class V21Colors {
  V21Colors._();

  static const Color lightCanvas = Color(0xfff4f5f7);
  static const Color lightSurface = Color(0xffffffff);
  static const Color lightSubtle = Color(0xfff8fafc);
  static const Color lightRow = Color(0xfff1f5f9);
  static const Color lightInk = Color(0xff111827);
  static const Color lightInk2 = Color(0xff4b5563);
  static const Color lightInk3 = Color(0xff6b7280);
  static const Color lightBorder = Color(0xffe5e7eb);
  static const Color lightAccent = Color(0xff2563eb);
  static const Color lightAccentBg = Color(0xffeff6ff);

  static const Color darkCanvas = Color(0xff09090b);
  static const Color darkSurface = Color(0xff121214);
  static const Color darkSubtle = Color(0xff1c1c20);
  static const Color darkRow = Color(0xff27272a);
  static const Color darkInk = Color(0xfffafafa);
  static const Color darkInk2 = Color(0xffa1a1aa);
  static const Color darkInk3 = Color(0xff71717a);
  static const Color darkBorder = Color(0xff27272a);
  static const Color darkAccent = Color(0xff60a5fa);
  static const Color darkAccentBg = Color(0xff172554);

  static ThemeData buildTheme(Brightness brightness) {
    final isDark = brightness == Brightness.dark;
    final tokens = isDark ? CashierTokens.dark : CashierTokens.light;
    final canvas = isDark ? darkCanvas : lightCanvas;
    final surface = isDark ? darkSurface : lightSurface;
    final border = isDark ? darkBorder : lightBorder;
    final ink = isDark ? darkInk : lightInk;
    final ink2 = isDark ? darkInk2 : lightInk2;
    final accent = isDark ? darkAccent : lightAccent;

    final scheme = ColorScheme.fromSeed(
      seedColor: accent,
      brightness: brightness,
      surface: surface,
      primary: isDark ? Colors.white : lightInk,
      onPrimary: isDark ? darkCanvas : Colors.white,
    );

    return ThemeData(
      useMaterial3: true,
      brightness: brightness,
      fontFamily: 'NotoSansSC',
      colorScheme: scheme,
      scaffoldBackgroundColor: canvas,
      dividerColor: border,
      visualDensity: VisualDensity.compact,
      extensions: [tokens],
      textTheme: ThemeData(brightness: brightness).textTheme.apply(
            fontFamily: 'NotoSansSC',
            bodyColor: ink,
            displayColor: ink,
          ),
      cardTheme: CardThemeData(
        elevation: 0,
        color: surface,
        margin: EdgeInsets.zero,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(10),
          side: BorderSide(color: border),
        ),
      ),
      inputDecorationTheme: InputDecorationTheme(
        isDense: true,
        filled: true,
        fillColor: surface,
        contentPadding:
            const EdgeInsets.symmetric(horizontal: 10, vertical: 9),
        border: OutlineInputBorder(
          borderRadius: BorderRadius.circular(7),
          borderSide: BorderSide(color: border),
        ),
        enabledBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(7),
          borderSide: BorderSide(color: border),
        ),
        focusedBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(7),
          borderSide: BorderSide(color: accent, width: 1.4),
        ),
        labelStyle: TextStyle(color: ink2, fontSize: 12),
        hintStyle: TextStyle(color: isDark ? darkInk3 : lightInk3, fontSize: 12),
      ),
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          backgroundColor: isDark ? Colors.white : lightInk,
          foregroundColor: isDark ? darkCanvas : Colors.white,
          minimumSize: const Size(0, 34),
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
          textStyle: const TextStyle(fontSize: 12, fontWeight: FontWeight.w600),
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(7)),
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          foregroundColor: ink,
          side: BorderSide(color: border),
          minimumSize: const Size(0, 34),
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
          textStyle: const TextStyle(fontSize: 12, fontWeight: FontWeight.w600),
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(7)),
        ),
      ),
      dialogTheme: DialogThemeData(
        backgroundColor: surface,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(12),
          side: BorderSide(color: border),
        ),
      ),
    );
  }
}

extension V21ThemeContext on BuildContext {
  bool get isDarkV21 => Theme.of(this).brightness == Brightness.dark;
  Color get v21Canvas =>
      isDarkV21 ? V21Colors.darkCanvas : V21Colors.lightCanvas;
  Color get v21Surface =>
      isDarkV21 ? V21Colors.darkSurface : V21Colors.lightSurface;
  Color get v21Subtle =>
      isDarkV21 ? V21Colors.darkSubtle : V21Colors.lightSubtle;
  Color get v21Row => isDarkV21 ? V21Colors.darkRow : V21Colors.lightRow;
  Color get v21Ink => isDarkV21 ? V21Colors.darkInk : V21Colors.lightInk;
  Color get v21Ink2 => isDarkV21 ? V21Colors.darkInk2 : V21Colors.lightInk2;
  Color get v21Ink3 => isDarkV21 ? V21Colors.darkInk3 : V21Colors.lightInk3;
  Color get v21Border =>
      isDarkV21 ? V21Colors.darkBorder : V21Colors.lightBorder;
  Color get v21Primary => isDarkV21 ? Colors.white : V21Colors.lightInk;
  Color get v21PrimaryInk =>
      isDarkV21 ? V21Colors.darkCanvas : Colors.white;
  Color get v21Accent =>
      isDarkV21 ? V21Colors.darkAccent : V21Colors.lightAccent;
  Color get v21AccentBg =>
      isDarkV21 ? V21Colors.darkAccentBg : V21Colors.lightAccentBg;
  Color get v21Success =>
      isDarkV21 ? const Color(0xff22c55e) : const Color(0xff16a34a);
  Color get v21SuccessBg =>
      isDarkV21 ? const Color(0xff14532d) : const Color(0xffdcfce7);
  Color get v21Warn =>
      isDarkV21 ? const Color(0xfff59e0b) : const Color(0xffd97706);
  Color get v21WarnBg =>
      isDarkV21 ? const Color(0xff451a03) : const Color(0xfffef3c7);
  Color get v21Danger =>
      isDarkV21 ? const Color(0xffef4444) : const Color(0xffdc2626);
  Color get v21DangerBg =>
      isDarkV21 ? const Color(0xff450a0a) : const Color(0xfffee2e2);
}

enum V21Tone { neutral, info, ok, warn, danger }

class V21Badge extends StatelessWidget {
  const V21Badge(this.text, {super.key, this.tone = V21Tone.neutral});

  final String text;
  final V21Tone tone;

  @override
  Widget build(BuildContext context) {
    final (Color bg, Color fg) = switch (tone) {
      V21Tone.ok => (context.v21SuccessBg, context.v21Success),
      V21Tone.warn => (context.v21WarnBg, context.v21Warn),
      V21Tone.danger => (context.v21DangerBg, context.v21Danger),
      V21Tone.info => (context.v21AccentBg, context.v21Accent),
      V21Tone.neutral => (context.v21Row, context.v21Ink2),
    };
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(999),
      ),
      child: Text(
        text,
        style: TextStyle(
          color: fg,
          fontSize: 11,
          fontWeight: FontWeight.w600,
          height: 1.3,
        ),
      ),
    );
  }
}

class V21Card extends StatelessWidget {
  const V21Card({
    super.key,
    required this.child,
    this.title,
    this.subtitle,
    this.trailing,
    this.padding = const EdgeInsets.all(15),
  });

  final Widget child;
  final String? title;
  final String? subtitle;
  final Widget? trailing;
  final EdgeInsetsGeometry padding;

  @override
  Widget build(BuildContext context) {
    return Container(
      decoration: BoxDecoration(
        color: context.v21Surface,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: context.v21Border),
        boxShadow: context.isDarkV21
            ? null
            : const [
                BoxShadow(
                  color: Color(0x0d0f172a),
                  blurRadius: 2,
                  offset: Offset(0, 1),
                ),
              ],
      ),
      padding: padding,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        mainAxisSize: MainAxisSize.min,
        children: [
          if (title != null || trailing != null) ...[
            Row(
              crossAxisAlignment: CrossAxisAlignment.center,
              children: [
                if (title != null)
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          title!,
                          style: TextStyle(
                            fontSize: 14,
                            fontWeight: FontWeight.w700,
                            color: context.v21Ink,
                          ),
                        ),
                        if (subtitle != null && subtitle!.isNotEmpty) ...[
                          const SizedBox(height: 2),
                          Text(
                            subtitle!,
                            style: TextStyle(
                              fontSize: 11.5,
                              color: context.v21Ink3,
                            ),
                          ),
                        ],
                      ],
                    ),
                  ),
                if (trailing != null) trailing!,
              ],
            ),
            const SizedBox(height: 12),
          ],
          child,
        ],
      ),
    );
  }
}

class V21KpiTile extends StatelessWidget {
  const V21KpiTile({
    super.key,
    required this.label,
    required this.value,
    this.sub,
    this.valueColor,
    this.badge,
  });

  final String label;
  final String value;
  final String? sub;
  final Color? valueColor;
  final Widget? badge;

  @override
  Widget build(BuildContext context) {
    return V21Card(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 13),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: Text(
                  label,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    fontSize: 11.5,
                    fontWeight: FontWeight.w500,
                    color: context.v21Ink3,
                  ),
                ),
              ),
              if (badge != null) badge!,
            ],
          ),
          const SizedBox(height: 4),
          Text(
            value,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(
              fontSize: 21,
              fontWeight: FontWeight.w800,
              letterSpacing: -0.4,
              color: valueColor ?? context.v21Ink,
              fontFeatures: const [FontFeature.tabularFigures()],
            ),
          ),
          if (sub != null && sub!.isNotEmpty) ...[
            const SizedBox(height: 2),
            Text(
              sub!,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(fontSize: 11.5, color: context.v21Ink2),
            ),
          ],
        ],
      ),
    );
  }
}

class V21L2TabBar extends StatelessWidget {
  const V21L2TabBar({
    super.key,
    required this.tabs,
    required this.selectedIndex,
    required this.onSelect,
    this.trailing,
  });

  final List<String> tabs;
  final int selectedIndex;
  final ValueChanged<int> onSelect;
  final Widget? trailing;

  @override
  Widget build(BuildContext context) {
    return Container(
      height: 42,
      decoration: BoxDecoration(
        color: context.v21Surface,
        border: Border(bottom: BorderSide(color: context.v21Border)),
      ),
      padding: const EdgeInsets.symmetric(horizontal: 16),
      child: Row(
        children: [
          Expanded(
            child: ListView.separated(
              scrollDirection: Axis.horizontal,
              itemCount: tabs.length,
              separatorBuilder: (_, _) => const SizedBox(width: 4),
              itemBuilder: (context, idx) {
                final active = idx == selectedIndex;
                return InkWell(
                  onTap: () => onSelect(idx),
                  child: Container(
                    alignment: Alignment.center,
                    padding: const EdgeInsets.symmetric(horizontal: 12),
                    decoration: BoxDecoration(
                      border: Border(
                        bottom: BorderSide(
                          color: active
                              ? context.v21Primary
                              : Colors.transparent,
                          width: 2,
                        ),
                      ),
                    ),
                    child: Text(
                      tabs[idx],
                      style: TextStyle(
                        fontSize: 12.5,
                        fontWeight: active ? FontWeight.w700 : FontWeight.w500,
                        color: active ? context.v21Ink : context.v21Ink2,
                      ),
                    ),
                  ),
                );
              },
            ),
          ),
          if (trailing != null) ...[const SizedBox(width: 8), trailing!],
        ],
      ),
    );
  }
}

class V21ErrorBanner extends StatelessWidget {
  const V21ErrorBanner({super.key, required this.message, this.onRetry});

  final String message;
  final VoidCallback? onRetry;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
      decoration: BoxDecoration(
        color: context.v21DangerBg,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: context.v21Danger.withValues(alpha: 0.45)),
      ),
      child: Row(
        children: [
          Icon(Icons.error_outline, size: 17, color: context.v21Danger),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              message,
              style: TextStyle(fontSize: 12, color: context.v21Danger),
            ),
          ),
          if (onRetry != null)
            TextButton(onPressed: onRetry, child: const Text('重试')),
        ],
      ),
    );
  }
}

class V21EmptyBox extends StatelessWidget {
  const V21EmptyBox({
    super.key,
    required this.title,
    this.subtitle,
    this.icon = Icons.inbox_outlined,
  });

  final String title;
  final String? subtitle;
  final IconData icon;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 28, horizontal: 16),
      child: Center(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(icon, size: 32, color: context.v21Ink3),
            const SizedBox(height: 8),
            Text(
              title,
              style: TextStyle(
                fontSize: 13,
                fontWeight: FontWeight.w600,
                color: context.v21Ink2,
              ),
            ),
            if (subtitle != null && subtitle!.isNotEmpty) ...[
              const SizedBox(height: 3),
              Text(
                subtitle!,
                style: TextStyle(fontSize: 11.5, color: context.v21Ink3),
              ),
            ],
          ],
        ),
      ),
    );
  }
}

// ============================================================================
// Safe JSON / Currency Formatters
// ============================================================================

Map<String, dynamic> v21Map(Object? raw) {
  if (raw is Map<String, dynamic>) return raw;
  if (raw is Map) {
    return raw.map((k, v) => MapEntry(k.toString(), v));
  }
  return <String, dynamic>{};
}

List<Map<String, dynamic>> v21List(Object? raw) {
  if (raw is List) {
    return raw.whereType<Map>().map((e) => v21Map(e)).toList(growable: false);
  }
  if (raw is Map) {
    final m = v21Map(raw);
    for (final key in const [
      'items',
      'list',
      'records',
      'rows',
      'user',
      'users',
      'categoryList',
      'dishList',
      'unitList',
      'deliveries',
      'invoices',
      'data',
      'tenants',
      'policies',
      'roles',
      'permissions',
      'employees',
      'notices',
      'devices',
      'templates',
      'jobs',
      'campaigns',
      'coupons',
      'materials',
      'boms',
      'purchases',
      'transfers',
      'batches',
      'warehouses',
      'suppliers',
      'merchants',
      'rules',
      'cases',
      'logs',
      'plans',
      'ledger',
    ]) {
      final v = m[key];
      if (v is List) {
        return v.whereType<Map>().map((e) => v21Map(e)).toList(growable: false);
      }
      if (v is Map) {
        final nested = v21List(v);
        if (nested.isNotEmpty) return nested;
      }
    }
  }
  return const [];
}

double v21Double(Object? v, [double fallback = 0]) {
  if (v is num) return v.toDouble();
  if (v == null) return fallback;
  return double.tryParse(v.toString().trim()) ?? fallback;
}

int v21Int(Object? v, [int fallback = 0]) {
  if (v is num) return v.toInt();
  if (v == null) return fallback;
  return int.tryParse(v.toString().trim()) ?? fallback;
}

bool v21Bool(Object? v, [bool fallback = false]) {
  if (v is bool) return v;
  if (v is num) return v != 0;
  if (v == null) return fallback;
  final s = v.toString().trim().toLowerCase();
  if (s == 'true' || s == '1' || s == 'yes') return true;
  if (s == 'false' || s == '0' || s == 'no') return false;
  return fallback;
}

String v21Str(Object? v, [String fallback = '']) {
  if (v == null) return fallback;
  final s = v.toString().trim();
  return s.isEmpty ? fallback : s;
}

String v21FenYuan(Object? fen) {
  final val = v21Double(fen) / 100.0;
  return '¥${val.toStringAsFixed(2)}';
}

String v21Yuan(Object? yuan) {
  return '¥${v21Double(yuan).toStringAsFixed(2)}';
}

String v21DateIso(DateTime d) {
  final y = d.year.toString().padLeft(4, '0');
  final m = d.month.toString().padLeft(2, '0');
  final day = d.day.toString().padLeft(2, '0');
  return '$y-$m-$day';
}
