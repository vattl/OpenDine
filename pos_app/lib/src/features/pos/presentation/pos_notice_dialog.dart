import 'package:flutter/material.dart';

import '../../cashier_shell/presentation/cashier_feedback.dart';

enum PosNoticeTone { info, success, warning, error }

Future<bool> showPosNotice(
  BuildContext context, {
  required String title,
  required String message,
  PosNoticeTone tone = PosNoticeTone.info,
  String primaryLabel = '确定',
  String? secondaryLabel,
  bool barrierDismissible = false,
}) async {
  // 成功类操作不阻塞收银主链路，改用顶部轻量浮层 Toast 反馈。
  if (tone == PosNoticeTone.success) {
    CashierToast.success(
      context,
      title,
      subtitle: message.trim().isNotEmpty && message.trim() != title.trim()
          ? message.trim()
          : null,
    );
    return true;
  }
  final navigator = Navigator.of(context, rootNavigator: true);
  final route = DialogRoute<bool>(
    context: context,
    barrierDismissible: barrierDismissible,
    barrierColor: const Color(0x66000000),
    builder: (_) => CashierConfirmDialogWidget(
      title: title,
      message: message,
      tone: tone._toFeedbackTone(),
      primaryLabel: primaryLabel,
      secondaryLabel: secondaryLabel,
      dialogKey: const Key('pos-notice-dialog'),
      toneKey: const Key('pos-notice-tone'),
      closeKey: const Key('pos-notice-close'),
      messageScrollKey: const Key('pos-notice-message-scroll'),
      primaryButtonKey: const Key('pos-notice-primary'),
      secondaryButtonKey: const Key('pos-notice-secondary'),
    ),
  );
  final result = await navigator.push<bool>(route);
  // A popped dialog route can complete before its modal barrier leaves the
  // overlay on Flutter Web. Wait through overlay cleanup before callers push
  // another route, otherwise the POS page can open behind a gray barrier.
  await route.completed;
  await Future<void>.delayed(Duration.zero);
  await WidgetsBinding.instance.endOfFrame;
  await WidgetsBinding.instance.endOfFrame;
  return result ?? false;
}

extension on PosNoticeTone {
  CashierFeedbackTone _toFeedbackTone() => switch (this) {
    PosNoticeTone.info => CashierFeedbackTone.info,
    PosNoticeTone.success => CashierFeedbackTone.success,
    PosNoticeTone.warning => CashierFeedbackTone.warning,
    PosNoticeTone.error => CashierFeedbackTone.danger,
  };
}
