import 'dart:async';

import 'package:flutter/material.dart';

import 'cashier_tokens.dart';

/// 收银端统一反馈语义色阶（亮/暗主题自适应）。
enum CashierFeedbackTone { info, success, warning, danger }

extension CashierFeedbackToneVisual on CashierFeedbackTone {
  Color foreground(CashierTokens tokens, bool isDark) => switch (this) {
    CashierFeedbackTone.info =>
      isDark ? const Color(0xff60a5fa) : const Color(0xff2563eb),
    CashierFeedbackTone.success => tokens.success,
    CashierFeedbackTone.warning => tokens.warning,
    CashierFeedbackTone.danger => tokens.danger,
  };

  Color background(CashierTokens tokens, bool isDark) => switch (this) {
    CashierFeedbackTone.info =>
      isDark ? const Color(0x243b82f6) : const Color(0xffeff6ff),
    CashierFeedbackTone.success => tokens.successBackground,
    CashierFeedbackTone.warning => tokens.warningBackground,
    CashierFeedbackTone.danger => tokens.dangerBackground,
  };

  IconData get icon => switch (this) {
    CashierFeedbackTone.info => Icons.info_outline_rounded,
    CashierFeedbackTone.success => Icons.check_circle_outline_rounded,
    CashierFeedbackTone.warning => Icons.warning_amber_rounded,
    CashierFeedbackTone.danger => Icons.error_outline_rounded,
  };

  String get accessibilityLabel => switch (this) {
    CashierFeedbackTone.info => '信息提示',
    CashierFeedbackTone.success => '操作成功',
    CashierFeedbackTone.warning => '操作警告',
    CashierFeedbackTone.danger => '操作失败',
  };
}

/// Tier 1 · 顶部居中浮层轻量提示（不遮挡底部收银操作栏）。
abstract final class CashierToast {
  static OverlayEntry? _activeEntry;
  static Timer? _activeTimer;

  static void show(
    BuildContext context,
    String message, {
    String? subtitle,
    CashierFeedbackTone tone = CashierFeedbackTone.info,
    Duration? duration,
  }) {
    final cleanMessage = message.trim();
    if (cleanMessage.isEmpty) return;

    final effectiveDuration = duration ??
        (tone == CashierFeedbackTone.danger ||
                tone == CashierFeedbackTone.warning
            ? const Duration(milliseconds: 4200)
            : const Duration(milliseconds: 2800));

    final overlay = Overlay.maybeOf(context, rootOverlay: true);
    if (overlay == null) {
      final messenger = ScaffoldMessenger.maybeOf(context);
      if (messenger != null) {
        messenger.hideCurrentSnackBar();
        messenger.showSnackBar(
          SnackBar(
            content: Text(
              subtitle != null && subtitle.trim().isNotEmpty
                  ? '$cleanMessage · ${subtitle.trim()}'
                  : cleanMessage,
            ),
            duration: effectiveDuration,
          ),
        );
      }
      return;
    }

    dismiss();

    late final OverlayEntry entry;
    entry = OverlayEntry(
      builder: (overlayContext) => _CashierFloatingToastOverlay(
        message: cleanMessage,
        subtitle: subtitle?.trim(),
        tone: tone,
        onDismiss: () {
          if (_activeEntry == entry) {
            dismiss();
          } else if (entry.mounted) {
            entry.remove();
          }
        },
      ),
    );
    _activeEntry = entry;
    overlay.insert(entry);
    _activeTimer = Timer(effectiveDuration, () {
      if (_activeEntry == entry) {
        dismiss();
      }
    });
  }

  static void success(
    BuildContext context,
    String message, {
    String? subtitle,
    Duration? duration,
  }) =>
      show(
        context,
        message,
        subtitle: subtitle,
        tone: CashierFeedbackTone.success,
        duration: duration,
      );

  static void info(
    BuildContext context,
    String message, {
    String? subtitle,
    Duration? duration,
  }) =>
      show(
        context,
        message,
        subtitle: subtitle,
        tone: CashierFeedbackTone.info,
        duration: duration,
      );

  static void warning(
    BuildContext context,
    String message, {
    String? subtitle,
    Duration? duration,
  }) =>
      show(
        context,
        message,
        subtitle: subtitle,
        tone: CashierFeedbackTone.warning,
        duration: duration,
      );

  static void error(
    BuildContext context,
    String message, {
    String? subtitle,
    Duration? duration,
  }) =>
      show(
        context,
        message,
        subtitle: subtitle,
        tone: CashierFeedbackTone.danger,
        duration: duration,
      );

  static void dismiss() {
    _activeTimer?.cancel();
    _activeTimer = null;
    final entry = _activeEntry;
    _activeEntry = null;
    if (entry != null && entry.mounted) {
      entry.remove();
    }
  }
}

class _CashierFloatingToastOverlay extends StatelessWidget {
  const _CashierFloatingToastOverlay({
    required this.message,
    required this.tone,
    required this.onDismiss,
    this.subtitle,
  });

  final String message;
  final String? subtitle;
  final CashierFeedbackTone tone;
  final VoidCallback onDismiss;

  @override
  Widget build(BuildContext context) {
    final tokens = context.cashier;
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final fg = tone.foreground(tokens, isDark);
    final bg = tone.background(tokens, isDark);

    return Positioned(
      top: MediaQuery.paddingOf(context).top + 18,
      left: 16,
      right: 16,
      child: Align(
        alignment: Alignment.topCenter,
        child: Material(
          color: Colors.transparent,
          child: TweenAnimationBuilder<double>(
            tween: Tween(begin: 0.0, end: 1.0),
            duration: const Duration(milliseconds: 180),
            curve: Curves.easeOutCubic,
            builder: (context, value, child) => Opacity(
              opacity: value,
              child: Transform.translate(
                offset: Offset(0, -10 * (1 - value)),
                child: child,
              ),
            ),
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 460),
              child: Container(
                key: const Key('cashier-floating-toast'),
                padding: const EdgeInsets.symmetric(
                  horizontal: 14,
                  vertical: 12,
                ),
                decoration: BoxDecoration(
                  color: tokens.surface,
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: tokens.border),
                  boxShadow: [
                    BoxShadow(
                      color: Colors.black.withValues(alpha: isDark ? 0.5 : 0.14),
                      blurRadius: 24,
                      offset: const Offset(0, 10),
                    ),
                  ],
                ),
                child: Row(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.center,
                  children: [
                    Container(
                      width: 28,
                      height: 28,
                      decoration: BoxDecoration(
                        color: bg,
                        borderRadius: BorderRadius.circular(8),
                      ),
                      child: Icon(tone.icon, size: 17, color: fg),
                    ),
                    const SizedBox(width: 10),
                    Flexible(
                      child: Column(
                        mainAxisSize: MainAxisSize.min,
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            message,
                            style: TextStyle(
                              fontSize: 13.5,
                              fontWeight: FontWeight.w600,
                              color: tokens.ink,
                              height: 1.35,
                            ),
                          ),
                          if (subtitle != null && subtitle!.isNotEmpty) ...[
                            const SizedBox(height: 2),
                            Text(
                              subtitle!,
                              style: TextStyle(
                                fontSize: 12,
                                color: tokens.inkSecondary,
                                height: 1.35,
                              ),
                            ),
                          ],
                        ],
                      ),
                    ),
                    const SizedBox(width: 8),
                    InkWell(
                      borderRadius: BorderRadius.circular(6),
                      onTap: onDismiss,
                      child: Padding(
                        padding: const EdgeInsets.all(4),
                        child: Icon(
                          Icons.close_rounded,
                          size: 16,
                          color: tokens.inkMuted,
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// Tier 2 · 统一确认与警示弹窗（亮/暗双主题、440px 现代工业风卡片）。
abstract final class CashierDialog {
  static Future<bool> confirm(
    BuildContext context, {
    required String title,
    required String message,
    String? subtitle,
    List<MapEntry<String, String>> details = const [],
    CashierFeedbackTone tone = CashierFeedbackTone.info,
    String confirmLabel = '确定',
    String cancelLabel = '取消',
    bool barrierDismissible = true,
  }) async {
    final result = await showDialog<bool>(
      context: context,
      barrierDismissible: barrierDismissible,
      builder: (_) => CashierConfirmDialogWidget(
        title: title,
        message: message,
        subtitle: subtitle,
        details: details,
        tone: tone,
        primaryLabel: confirmLabel,
        secondaryLabel: cancelLabel,
      ),
    );
    return result ?? false;
  }

  static Future<bool> alert(
    BuildContext context, {
    required String title,
    required String message,
    String? subtitle,
    List<MapEntry<String, String>> details = const [],
    CashierFeedbackTone tone = CashierFeedbackTone.info,
    String confirmLabel = '我知道了',
    bool barrierDismissible = false,
  }) async {
    final result = await showDialog<bool>(
      context: context,
      barrierDismissible: barrierDismissible,
      builder: (_) => CashierConfirmDialogWidget(
        title: title,
        message: message,
        subtitle: subtitle,
        details: details,
        tone: tone,
        primaryLabel: confirmLabel,
        secondaryLabel: null,
      ),
    );
    return result ?? false;
  }
}

/// 可复用的统一确认/提示弹窗组件（同时供 `showPosNotice` 与 `CashierDialog` 复用）。
class CashierConfirmDialogWidget extends StatelessWidget {
  const CashierConfirmDialogWidget({
    super.key,
    required this.title,
    required this.message,
    required this.tone,
    required this.primaryLabel,
    this.subtitle,
    this.secondaryLabel,
    this.details = const [],
    this.dialogKey,
    this.toneKey,
    this.closeKey,
    this.messageScrollKey,
    this.primaryButtonKey,
    this.secondaryButtonKey,
  });

  final String title;
  final String? subtitle;
  final String message;
  final CashierFeedbackTone tone;
  final String primaryLabel;
  final String? secondaryLabel;
  final List<MapEntry<String, String>> details;
  final Key? dialogKey;
  final Key? toneKey;
  final Key? closeKey;
  final Key? messageScrollKey;
  final Key? primaryButtonKey;
  final Key? secondaryButtonKey;

  @override
  Widget build(BuildContext context) {
    final tokens = context.cashier;
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final accentFg = tone.foreground(tokens, isDark);
    final accentBg = tone.background(tokens, isDark);

    final Color primaryBg;
    final Color primaryFg;
    switch (tone) {
      case CashierFeedbackTone.danger:
        primaryBg = tokens.danger;
        primaryFg = Colors.white;
      case CashierFeedbackTone.warning:
        primaryBg = tokens.warning;
        primaryFg = Colors.white;
      case CashierFeedbackTone.success:
        primaryBg = tokens.success;
        primaryFg = Colors.white;
      case CashierFeedbackTone.info:
        primaryBg = tokens.btnPrimaryBg;
        primaryFg = tokens.btnPrimaryInk;
    }

    return Dialog(
      backgroundColor: tokens.surface,
      surfaceTintColor: Colors.transparent,
      insetPadding: const EdgeInsets.all(24),
      elevation: isDark ? 20 : 12,
      clipBehavior: Clip.antiAlias,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: BorderSide(color: tokens.border),
      ),
      child: ConstrainedBox(
        key: dialogKey,
        constraints: const BoxConstraints(minWidth: 340, maxWidth: 460),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(20, 18, 12, 12),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Container(
                    key: toneKey,
                    width: 40,
                    height: 40,
                    decoration: BoxDecoration(
                      color: accentBg,
                      borderRadius: BorderRadius.circular(11),
                    ),
                    child: Icon(tone.icon, color: accentFg, size: 22),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Semantics(
                      label: '${tone.accessibilityLabel}：$title',
                      header: true,
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          const SizedBox(height: 1),
                          Text(
                            title,
                            style: TextStyle(
                              fontSize: 17,
                              fontWeight: FontWeight.w700,
                              color: tokens.ink,
                              height: 1.3,
                            ),
                          ),
                          if (subtitle != null && subtitle!.trim().isNotEmpty) ...[
                            const SizedBox(height: 3),
                            Text(
                              subtitle!.trim(),
                              style: TextStyle(
                                fontSize: 12.5,
                                color: tokens.inkSecondary,
                                height: 1.35,
                              ),
                            ),
                          ],
                        ],
                      ),
                    ),
                  ),
                  IconButton(
                    key: closeKey,
                    tooltip: '关闭',
                    onPressed: () => Navigator.of(context).pop(false),
                    icon: Icon(
                      Icons.close_rounded,
                      size: 20,
                      color: tokens.inkMuted,
                    ),
                    visualDensity: VisualDensity.compact,
                  ),
                ],
              ),
            ),
            Flexible(
              child: SingleChildScrollView(
                key: messageScrollKey,
                padding: const EdgeInsets.fromLTRB(20, 2, 20, 18),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Text(
                      message,
                      style: TextStyle(
                        fontSize: 14,
                        color: tokens.inkSecondary,
                        height: 1.6,
                      ),
                    ),
                    if (details.isNotEmpty) ...[
                      const SizedBox(height: 12),
                      Container(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 13,
                          vertical: 11,
                        ),
                        decoration: BoxDecoration(
                          color: tokens.subtle,
                          borderRadius: BorderRadius.circular(10),
                          border: Border.all(color: tokens.border),
                        ),
                        child: Column(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            for (var i = 0; i < details.length; i++) ...[
                              if (i > 0) const SizedBox(height: 6),
                              Row(
                                mainAxisAlignment:
                                    MainAxisAlignment.spaceBetween,
                                children: [
                                  Text(
                                    details[i].key,
                                    style: TextStyle(
                                      fontSize: 12.5,
                                      color: tokens.inkMuted,
                                    ),
                                  ),
                                  const SizedBox(width: 12),
                                  Flexible(
                                    child: Text(
                                      details[i].value,
                                      textAlign: TextAlign.right,
                                      style: TextStyle(
                                        fontSize: 12.5,
                                        fontWeight: FontWeight.w600,
                                        color: tokens.ink,
                                      ),
                                    ),
                                  ),
                                ],
                              ),
                            ],
                          ],
                        ),
                      ),
                    ],
                  ],
                ),
              ),
            ),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 14),
              decoration: BoxDecoration(
                color: tokens.subtle,
                border: Border(top: BorderSide(color: tokens.border)),
              ),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.end,
                children: [
                  if (secondaryLabel != null) ...[
                    SizedBox(
                      height: 42,
                      child: OutlinedButton(
                        key: secondaryButtonKey,
                        onPressed: () => Navigator.of(context).pop(false),
                        style: OutlinedButton.styleFrom(
                          foregroundColor: tokens.ink,
                          side: BorderSide(color: tokens.border),
                          backgroundColor: tokens.surface,
                          padding: const EdgeInsets.symmetric(horizontal: 18),
                          shape: RoundedRectangleBorder(
                            borderRadius: BorderRadius.circular(10),
                          ),
                        ),
                        child: Text(
                          secondaryLabel!,
                          style: const TextStyle(
                            fontSize: 13.5,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ),
                    ),
                    const SizedBox(width: 10),
                  ],
                  SizedBox(
                    height: 42,
                    child: FilledButton(
                      key: primaryButtonKey,
                      onPressed: () => Navigator.of(context).pop(true),
                      style: FilledButton.styleFrom(
                        backgroundColor: primaryBg,
                        foregroundColor: primaryFg,
                        padding: const EdgeInsets.symmetric(horizontal: 20),
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(10),
                        ),
                      ),
                      child: Text(
                        primaryLabel,
                        style: const TextStyle(
                          fontSize: 13.5,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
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

/// Tier 3 · 统一业务表单/操作弹窗壳（标题栏 + 滚动内容区 + 固定底栏）。
class CashierModalShell extends StatelessWidget {
  const CashierModalShell({
    super.key,
    required this.title,
    required this.child,
    this.subtitle,
    this.icon,
    this.tone = CashierFeedbackTone.info,
    this.maxWidth = 560,
    this.footerLeading,
    this.actions = const [],
    this.onClose,
  });

  final String title;
  final String? subtitle;
  final IconData? icon;
  final CashierFeedbackTone tone;
  final double maxWidth;
  final Widget child;
  final Widget? footerLeading;
  final List<Widget> actions;
  final VoidCallback? onClose;

  @override
  Widget build(BuildContext context) {
    final tokens = context.cashier;
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final accentFg = tone.foreground(tokens, isDark);
    final accentBg = tone.background(tokens, isDark);

    return Dialog(
      backgroundColor: tokens.surface,
      surfaceTintColor: Colors.transparent,
      insetPadding: const EdgeInsets.all(24),
      elevation: isDark ? 20 : 12,
      clipBehavior: Clip.antiAlias,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: BorderSide(color: tokens.border),
      ),
      child: ConstrainedBox(
        constraints: BoxConstraints(maxWidth: maxWidth),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Container(
              padding: const EdgeInsets.fromLTRB(20, 16, 12, 16),
              decoration: BoxDecoration(
                border: Border(bottom: BorderSide(color: tokens.border)),
              ),
              child: Row(
                children: [
                  if (icon != null) ...[
                    Container(
                      width: 36,
                      height: 36,
                      decoration: BoxDecoration(
                        color: accentBg,
                        borderRadius: BorderRadius.circular(10),
                      ),
                      child: Icon(icon, size: 20, color: accentFg),
                    ),
                    const SizedBox(width: 12),
                  ],
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          title,
                          style: TextStyle(
                            fontSize: 16,
                            fontWeight: FontWeight.w700,
                            color: tokens.ink,
                          ),
                        ),
                        if (subtitle != null && subtitle!.trim().isNotEmpty) ...[
                          const SizedBox(height: 2),
                          Text(
                            subtitle!.trim(),
                            style: TextStyle(
                              fontSize: 12.5,
                              color: tokens.inkSecondary,
                            ),
                          ),
                        ],
                      ],
                    ),
                  ),
                  IconButton(
                    tooltip: '关闭',
                    onPressed: onClose ?? () => Navigator.of(context).pop(),
                    icon: Icon(
                      Icons.close_rounded,
                      size: 20,
                      color: tokens.inkMuted,
                    ),
                    visualDensity: VisualDensity.compact,
                  ),
                ],
              ),
            ),
            Flexible(
              child: SingleChildScrollView(
                padding: const EdgeInsets.all(20),
                child: child,
              ),
            ),
            if (actions.isNotEmpty || footerLeading != null)
              Container(
                padding: const EdgeInsets.symmetric(
                  horizontal: 20,
                  vertical: 14,
                ),
                decoration: BoxDecoration(
                  color: tokens.subtle,
                  border: Border(top: BorderSide(color: tokens.border)),
                ),
                child: Row(
                  children: [
                    if (footerLeading != null) Expanded(child: footerLeading!),
                    if (footerLeading == null) const Spacer(),
                    Wrap(spacing: 10, runSpacing: 8, children: actions),
                  ],
                ),
              ),
          ],
        ),
      ),
    );
  }
}
