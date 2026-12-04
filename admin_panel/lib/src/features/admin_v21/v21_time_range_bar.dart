import 'package:flutter/material.dart';

import '../../core/settlement_day.dart';
import 'admin_v21_theme.dart';

/// 全局统一时间范围预设（对应 WI-144 锁定原型 prototype.html）。
enum V21TimePreset {
  today,
  yesterday,
  days7,
  days30,
  days90,
  thisMonth,
  lastMonth,
  custom,
}

typedef V21TimeRangePreset = V21TimePreset;

/// 不可变时间范围值（纯日期 `yyyy-MM-dd` 营业日口径 + 秒级时间文本辅助属性）。
@immutable
class V21TimeRangeValue {
  V21TimeRangeValue({
    required this.preset,
    required DateTime startDate,
    required DateTime endDate,
  })  : startDate = _dateOnly(startDate),
        endDate = _dateOnly(endDate).isBefore(_dateOnly(startDate))
            ? _dateOnly(startDate)
            : _dateOnly(endDate);

  final V21TimePreset preset;
  final DateTime startDate;
  final DateTime endDate;

  static DateTime _dateOnly(DateTime dt) => DateTime(dt.year, dt.month, dt.day);

  /// 按门店营业日切日时间（默认 `04:00`）解析给定时刻所属的当前营业日。
  /// 例如：切日时间为 `04:00`，当时间为 `2026-11-30 00:30` 时，仍属于 `2026-11-29` 营业日；
  /// 到达 `2026-11-30 04:00` 起切入 `2026-11-30` 营业日。
  static DateTime resolveBusinessAnchorDate(
    DateTime dt, {
    String? settleTime,
  }) {
    final effective = (settleTime != null && settleTime.trim().isNotEmpty)
        ? ShopSettleTimeRegistry.normalizeSettleTime(
            settleTime,
            fallback: ShopSettleTimeRegistry.instance.currentSettleTime,
          )
        : ShopSettleTimeRegistry.instance.currentSettleTime;
    final parts = effective.split(':');
    final settleHour = int.parse(parts[0]);
    final settleMinute = int.parse(parts[1]);
    final baseDay = _dateOnly(dt);
    final currentMinutes = dt.hour * 60 + dt.minute;
    final settleMinutes = settleHour * 60 + settleMinute;
    if (currentMinutes < settleMinutes) {
      return baseDay.subtract(const Duration(days: 1));
    }
    return baseDay;
  }

  factory V21TimeRangeValue.fromPreset(
    V21TimePreset preset, {
    DateTime? now,
    String? settleTime,
  }) {
    final anchor = resolveBusinessAnchorDate(
      now ?? DateTime.now(),
      settleTime: settleTime,
    );
    switch (preset) {
      case V21TimePreset.today:
        return V21TimeRangeValue(
          preset: preset,
          startDate: anchor,
          endDate: anchor,
        );
      case V21TimePreset.yesterday:
        final y = anchor.subtract(const Duration(days: 1));
        return V21TimeRangeValue(
          preset: preset,
          startDate: y,
          endDate: y,
        );
      case V21TimePreset.days7:
        return V21TimeRangeValue(
          preset: preset,
          startDate: anchor.subtract(const Duration(days: 6)),
          endDate: anchor,
        );
      case V21TimePreset.days30:
        return V21TimeRangeValue(
          preset: preset,
          startDate: anchor.subtract(const Duration(days: 29)),
          endDate: anchor,
        );
      case V21TimePreset.days90:
        return V21TimeRangeValue(
          preset: preset,
          startDate: anchor.subtract(const Duration(days: 89)),
          endDate: anchor,
        );
      case V21TimePreset.thisMonth:
        return V21TimeRangeValue(
          preset: preset,
          startDate: DateTime(anchor.year, anchor.month, 1),
          endDate: anchor,
        );
      case V21TimePreset.lastMonth:
        final firstOfThis = DateTime(anchor.year, anchor.month, 1);
        final lastOfPrev = firstOfThis.subtract(const Duration(days: 1));
        return V21TimeRangeValue(
          preset: preset,
          startDate: DateTime(lastOfPrev.year, lastOfPrev.month, 1),
          endDate: lastOfPrev,
        );
      case V21TimePreset.custom:
        return V21TimeRangeValue(
          preset: preset,
          startDate: anchor.subtract(const Duration(days: 6)),
          endDate: anchor,
        );
    }
  }

  String get startIso => v21DateIso(startDate);
  String get endIso => v21DateIso(endDate);
  String get startDateTimeText => '$startIso 00:00:00';
  String get endDateTimeText => '$endIso 23:59:59';
  int get daySpan => endDate.difference(startDate).inDays + 1;

  V21TimeRangeValue copyWith({
    V21TimePreset? preset,
    DateTime? startDate,
    DateTime? endDate,
  }) {
    return V21TimeRangeValue(
      preset: preset ?? this.preset,
      startDate: startDate ?? this.startDate,
      endDate: endDate ?? this.endDate,
    );
  }

  @override
  bool operator ==(Object other) {
    return other is V21TimeRangeValue &&
        other.preset == preset &&
        other.startDate == startDate &&
        other.endDate == endDate;
  }

  @override
  int get hashCode => Object.hash(preset, startDate, endDate);
}

/// 全局可复用时间范围筛选栏（严格对齐 prototype.html & MEASURED_UI_SPEC.md §3）。
/// - 置于各业务内容区内部顶部（彻底告别右上角 L2 拥挤工具栏与全屏原生 DateRangePicker）
/// - 自适应 Wrap 布局，在 1440x900 与 1280x800 下零溢出
class V21TimeRangeBar extends StatelessWidget {
  const V21TimeRangeBar({
    super.key,
    required this.value,
    required this.onChanged,
    this.presets = const [
      V21TimePreset.today,
      V21TimePreset.yesterday,
      V21TimePreset.days7,
      V21TimePreset.days30,
      V21TimePreset.thisMonth,
    ],
    this.todayLabel = '今天',
    this.presetLabels,
    this.settlementWindowLabel,
    this.trailing,
    this.onRefresh,
    this.loading = false,
    this.maxSpanDays,
    this.referenceNow,
  });

  final V21TimeRangeValue value;
  final ValueChanged<V21TimeRangeValue> onChanged;
  final List<V21TimePreset> presets;
  final String todayLabel;
  final Map<V21TimePreset, String>? presetLabels;
  final String? settlementWindowLabel;
  final Widget? trailing;
  final VoidCallback? onRefresh;
  final bool loading;
  final int? maxSpanDays;
  final DateTime? referenceNow;

  String get _effectiveSettlementWindowLabel =>
      settlementWindowLabel ?? ShopSettleTimeRegistry.instance.currentWindowLabel;

  String _labelFor(V21TimePreset p) {
    final override = presetLabels?[p];
    if (override != null && override.isNotEmpty) return override;
    return switch (p) {
      V21TimePreset.today => todayLabel,
      V21TimePreset.yesterday => '昨天',
      V21TimePreset.days7 => '近7天',
      V21TimePreset.days30 => '近30天',
      V21TimePreset.days90 => '近90天',
      V21TimePreset.thisMonth => '本月',
      V21TimePreset.lastMonth => '上月',
      V21TimePreset.custom => '自定义',
    };
  }

  Future<void> _openDualCalendar(BuildContext context) async {
    final picked = await V21DualCalendarRangeDialog.show(
      context,
      initialValue: value,
      maxSpanDays: maxSpanDays,
      referenceNow: referenceNow,
      settleTime: _effectiveSettlementWindowLabel,
    );
    if (picked != null) {
      onChanged(picked);
    }
  }

  @override
  Widget build(BuildContext context) {
    const brandBlue = Color(0xff1890ff);
    final pillGroupBg =
        context.isDarkV21 ? context.v21Subtle : const Color(0xfff3f4f6);
    final triggerBorder =
        context.isDarkV21 ? context.v21Border : const Color(0xffd1d5db);

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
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
      child: Wrap(
        spacing: 10,
        runSpacing: 8,
        alignment: WrapAlignment.spaceBetween,
        crossAxisAlignment: WrapCrossAlignment.center,
        children: [
          Wrap(
            spacing: 8,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(
                    Icons.date_range_rounded,
                    size: 15,
                    color: context.v21Ink2,
                  ),
                  const SizedBox(width: 5),
                  Text(
                    '时间范围',
                    style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w700,
                      color: context.v21Ink2,
                    ),
                  ),
                ],
              ),
              Container(
                padding: const EdgeInsets.all(3),
                decoration: BoxDecoration(
                  color: pillGroupBg,
                  borderRadius: BorderRadius.circular(8),
                ),
                child: Wrap(
                  spacing: 2,
                  runSpacing: 2,
                  children: [
                    for (final p in presets)
                      _PresetPillButton(
                        label: _labelFor(p),
                        active: value.preset == p,
                        brandBlue: brandBlue,
                        onTap: () => onChanged(
                          V21TimeRangeValue.fromPreset(
                            p,
                            now: referenceNow,
                            settleTime: _effectiveSettlementWindowLabel,
                          ),
                        ),
                      ),
                  ],
                ),
              ),
              InkWell(
                key: const Key('v21-timebar-date-trigger'),
                onTap: () => _openDualCalendar(context),
                borderRadius: BorderRadius.circular(8),
                child: Container(
                  padding:
                      const EdgeInsets.symmetric(horizontal: 12, vertical: 5),
                  decoration: BoxDecoration(
                    color: context.v21Surface,
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(
                      color: value.preset == V21TimePreset.custom
                          ? brandBlue
                          : triggerBorder,
                    ),
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      const Icon(
                        Icons.calendar_month_outlined,
                        size: 14,
                        color: brandBlue,
                      ),
                      const SizedBox(width: 6),
                      Text(
                        '${value.startIso} ~ ${value.endIso}',
                        style: TextStyle(
                          fontSize: 12.5,
                          fontWeight: FontWeight.w600,
                          color: context.v21Ink,
                          fontFeatures: const [FontFeature.tabularFigures()],
                        ),
                      ),
                      const SizedBox(width: 8),
                      Text(
                        '双月日历 ▾',
                        style: TextStyle(
                          fontSize: 11,
                          color: context.v21Ink3,
                        ),
                      ),
                    ],
                  ),
                ),
              ),
              if (_effectiveSettlementWindowLabel.isNotEmpty)
                Container(
                  padding:
                      const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
                  decoration: BoxDecoration(
                    color: context.v21Subtle,
                    borderRadius: BorderRadius.circular(6),
                    border: Border.all(color: context.v21Border),
                  ),
                  child: Text(
                    _effectiveSettlementWindowLabel,
                    style: TextStyle(
                      fontSize: 11,
                      color: context.v21Ink3,
                    ),
                  ),
                ),
            ],
          ),
          Wrap(
            spacing: 8,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              if (trailing != null) trailing!,
              OutlinedButton.icon(
                key: const Key('v21-timebar-refresh-btn'),
                onPressed:
                    loading ? null : (onRefresh ?? () => onChanged(value)),
                icon: const Icon(Icons.refresh_rounded, size: 15),
                label: const Text('刷新数据'),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

class _PresetPillButton extends StatelessWidget {
  const _PresetPillButton({
    required this.label,
    required this.active,
    required this.brandBlue,
    required this.onTap,
  });

  final String label;
  final bool active;
  final Color brandBlue;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(6),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 5),
        decoration: BoxDecoration(
          color: active ? context.v21Surface : Colors.transparent,
          borderRadius: BorderRadius.circular(6),
          boxShadow: active && !context.isDarkV21
              ? const [
                  BoxShadow(
                    color: Color(0x14000000),
                    blurRadius: 2,
                    offset: Offset(0, 1),
                  ),
                ]
              : null,
        ),
        child: Text(
          label,
          style: TextStyle(
            fontSize: 12,
            fontWeight: FontWeight.w600,
            color: active ? brandBlue : context.v21Ink2,
          ),
        ),
      ),
    );
  }
}

/// 660px 双月日历范围选择浮层（136px 左侧快捷栏 + ISO 起止输入框 + 左右双月日历网格 + 04:00 切日说明）。
class V21DualCalendarRangeDialog extends StatefulWidget {
  const V21DualCalendarRangeDialog({
    super.key,
    required this.initialValue,
    this.maxSpanDays,
    this.referenceNow,
    this.settleTime,
  });

  final V21TimeRangeValue initialValue;
  final int? maxSpanDays;
  final DateTime? referenceNow;
  final String? settleTime;

  static Future<V21TimeRangeValue?> show(
    BuildContext context, {
    required V21TimeRangeValue initialValue,
    int? maxSpanDays,
    DateTime? referenceNow,
    String? settleTime,
  }) {
    return showDialog<V21TimeRangeValue>(
      context: context,
      builder: (_) => V21DualCalendarRangeDialog(
        initialValue: initialValue,
        maxSpanDays: maxSpanDays,
        referenceNow: referenceNow,
        settleTime: settleTime,
      ),
    );
  }

  @override
  State<V21DualCalendarRangeDialog> createState() =>
      _V21DualCalendarRangeDialogState();
}

class _V21DualCalendarRangeDialogState
    extends State<V21DualCalendarRangeDialog> {
  static const Color _brandBlue = Color(0xff1890ff);
  static const Color _brandBlueSoft = Color(0xffe6f7ff);

  late V21TimePreset _preset;
  late DateTime _start;
  late DateTime _end;
  late DateTime _leftMonth; // Always normalized to day 1 of left visible month
  bool _awaitingSecondClick = false;
  String? _validationError;

  late final TextEditingController _startCtrl;
  late final TextEditingController _endCtrl;

  @override
  void initState() {
    super.initState();
    _preset = widget.initialValue.preset;
    _start = widget.initialValue.startDate;
    _end = widget.initialValue.endDate;
    // Show previous month on left and endDate's month on right so current & prior month are visible together
    _leftMonth = DateTime(_end.year, _end.month - 1, 1);
    _startCtrl = TextEditingController(text: v21DateIso(_start));
    _endCtrl = TextEditingController(text: v21DateIso(_end));
  }

  @override
  void dispose() {
    _startCtrl.dispose();
    _endCtrl.dispose();
    super.dispose();
  }

  DateTime get _rightMonth => DateTime(_leftMonth.year, _leftMonth.month + 1, 1);

  void _pickQuickShortcut(V21TimePreset preset) {
    final next = V21TimeRangeValue.fromPreset(
      preset,
      now: widget.referenceNow,
      settleTime: widget.settleTime,
    );
    setState(() {
      _preset = preset;
      _start = next.startDate;
      _end = next.endDate;
      _awaitingSecondClick = false;
      _validationError = null;
      _startCtrl.text = v21DateIso(_start);
      _endCtrl.text = v21DateIso(_end);
      _leftMonth = DateTime(_end.year, _end.month - 1, 1);
    });
  }

  void _shiftMonth(int delta) {
    setState(() {
      _leftMonth = DateTime(_leftMonth.year, _leftMonth.month + delta, 1);
    });
  }

  void _onDayTap(DateTime day) {
    setState(() {
      _validationError = null;
      if (!_awaitingSecondClick) {
        _start = day;
        _end = day;
        _preset = V21TimePreset.custom;
        _awaitingSecondClick = true;
      } else {
        if (day.isBefore(_start)) {
          _end = _start;
          _start = day;
        } else {
          _end = day;
        }
        _preset = V21TimePreset.custom;
        _awaitingSecondClick = false;
      }
      _startCtrl.text = v21DateIso(_start);
      _endCtrl.text = v21DateIso(_end);
    });
  }

  DateTime? _parseIsoDate(String raw) {
    final trimmed = raw.trim();
    final match = RegExp(r'^(\d{4})-(\d{1,2})-(\d{1,2})$').firstMatch(trimmed);
    if (match == null) return null;
    final y = int.tryParse(match.group(1)!);
    final m = int.tryParse(match.group(2)!);
    final d = int.tryParse(match.group(3)!);
    if (y == null || m == null || d == null) return null;
    if (m < 1 || m > 12 || d < 1 || d > 31) return null;
    final candidate = DateTime(y, m, d);
    if (candidate.year != y || candidate.month != m || candidate.day != d) {
      return null;
    }
    return candidate;
  }

  void _syncFromInputs() {
    final s = _parseIsoDate(_startCtrl.text);
    final e = _parseIsoDate(_endCtrl.text);
    if (s == null || e == null) return;
    setState(() {
      if (e.isBefore(s)) {
        _start = e;
        _end = s;
      } else {
        _start = s;
        _end = e;
      }
      _preset = V21TimePreset.custom;
      _awaitingSecondClick = false;
      _validationError = null;
      _leftMonth = DateTime(_end.year, _end.month - 1, 1);
    });
  }

  void _apply() {
    final parsedStart = _parseIsoDate(_startCtrl.text);
    final parsedEnd = _parseIsoDate(_endCtrl.text);
    if (parsedStart == null || parsedEnd == null) {
      setState(() => _validationError = '请输入合法的 yyyy-MM-dd 起止日期');
      return;
    }
    if (parsedEnd.isBefore(parsedStart)) {
      setState(() => _validationError = '结束营业日不能早于开始营业日');
      return;
    }
    final maxDays = widget.maxSpanDays;
    final span = parsedEnd.difference(parsedStart).inDays + 1;
    if (maxDays != null && span > maxDays) {
      setState(() => _validationError = '单次查询跨度不能超过 $maxDays 天（当前已选 $span 天）');
      return;
    }
    final unchanged = parsedStart == widget.initialValue.startDate &&
        parsedEnd == widget.initialValue.endDate &&
        _preset == widget.initialValue.preset;
    Navigator.of(context).pop(
      V21TimeRangeValue(
        preset: unchanged ? widget.initialValue.preset : _preset,
        startDate: parsedStart,
        endDate: parsedEnd,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final shortcuts = <(V21TimePreset, String)>[
      (V21TimePreset.today, '今天 (当天)'),
      (V21TimePreset.yesterday, '昨天'),
      (V21TimePreset.days7, '近 7 天'),
      (V21TimePreset.days30, '近 30 天'),
      (V21TimePreset.thisMonth, '本月累计'),
      (V21TimePreset.lastMonth, '上月整月'),
    ];

    return Dialog(
      insetPadding: const EdgeInsets.symmetric(horizontal: 20, vertical: 20),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(14),
        side: BorderSide(color: context.v21Border),
      ),
      clipBehavior: Clip.antiAlias,
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 660),
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              // Header
              Container(
                padding:
                    const EdgeInsets.symmetric(horizontal: 18, vertical: 14),
                decoration: BoxDecoration(
                  color: context.v21Surface,
                  border: Border(bottom: BorderSide(color: context.v21Border)),
                ),
                child: Row(
                  children: [
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            '选择查询时间范围（营业日口径）',
                            style: TextStyle(
                              fontSize: 14,
                              fontWeight: FontWeight.w700,
                              color: context.v21Ink,
                            ),
                          ),
                          const SizedBox(height: 2),
                          Text(
                            '支持一键快捷预设或点击双月日历选择任意起止营业日（最长支持 ${widget.maxSpanDays ?? 92} 天连续窗口）',
                            style: TextStyle(
                              fontSize: 11.5,
                              color: context.v21Ink3,
                            ),
                          ),
                        ],
                      ),
                    ),
                    IconButton(
                      tooltip: '关闭',
                      onPressed: () => Navigator.of(context).pop(),
                      icon: const Icon(Icons.close, size: 18),
                    ),
                  ],
                ),
              ),

              // Body: Left shortcut rail (136px) + Right dual-month grid
              IntrinsicHeight(
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Container(
                      width: 136,
                      padding: const EdgeInsets.symmetric(
                        horizontal: 10,
                        vertical: 12,
                      ),
                      decoration: BoxDecoration(
                        color: context.v21Subtle,
                        border: Border(
                          right: BorderSide(color: context.v21Border),
                        ),
                      ),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          for (final (preset, label) in shortcuts)
                            Padding(
                              padding: const EdgeInsets.only(bottom: 4),
                              child: InkWell(
                                onTap: () => _pickQuickShortcut(preset),
                                borderRadius: BorderRadius.circular(7),
                                child: Container(
                                  padding: const EdgeInsets.symmetric(
                                    horizontal: 10,
                                    vertical: 7,
                                  ),
                                  decoration: BoxDecoration(
                                    color: _preset == preset
                                        ? (context.isDarkV21
                                            ? context.v21AccentBg
                                            : _brandBlueSoft)
                                        : Colors.transparent,
                                    borderRadius: BorderRadius.circular(7),
                                  ),
                                  child: Text(
                                    label,
                                    style: TextStyle(
                                      fontSize: 12,
                                      fontWeight: FontWeight.w600,
                                      color: _preset == preset
                                          ? _brandBlue
                                          : context.v21Ink2,
                                    ),
                                  ),
                                ),
                              ),
                            ),
                        ],
                      ),
                    ),
                    Expanded(
                      child: Padding(
                        padding: const EdgeInsets.fromLTRB(16, 14, 16, 14),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.stretch,
                          children: [
                            Row(
                              children: [
                                Expanded(
                                  child: TextField(
                                    key: const Key('v21-cal-start-input'),
                                    controller: _startCtrl,
                                    onSubmitted: (_) => _syncFromInputs(),
                                    onEditingComplete: _syncFromInputs,
                                    style: const TextStyle(
                                      fontSize: 12.5,
                                      fontWeight: FontWeight.w600,
                                    ),
                                    decoration: const InputDecoration(
                                      labelText: '开始营业日',
                                      hintText: 'YYYY-MM-DD',
                                    ),
                                  ),
                                ),
                                Padding(
                                  padding:
                                      const EdgeInsets.symmetric(horizontal: 8),
                                  child: Text(
                                    '至',
                                    style: TextStyle(
                                      fontWeight: FontWeight.w700,
                                      color: context.v21Ink3,
                                    ),
                                  ),
                                ),
                                Expanded(
                                  child: TextField(
                                    key: const Key('v21-cal-end-input'),
                                    controller: _endCtrl,
                                    onSubmitted: (_) => _syncFromInputs(),
                                    onEditingComplete: _syncFromInputs,
                                    style: const TextStyle(
                                      fontSize: 12.5,
                                      fontWeight: FontWeight.w600,
                                    ),
                                    decoration: const InputDecoration(
                                      labelText: '结束营业日',
                                      hintText: 'YYYY-MM-DD',
                                    ),
                                  ),
                                ),
                              ],
                            ),
                            if (_validationError != null) ...[
                              const SizedBox(height: 8),
                              Text(
                                _validationError!,
                                style: TextStyle(
                                  fontSize: 11.5,
                                  fontWeight: FontWeight.w600,
                                  color: context.v21Danger,
                                ),
                              ),
                            ],
                            const SizedBox(height: 12),
                            Row(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Expanded(
                                  child: _MonthGrid(
                                    month: _leftMonth,
                                    start: _start,
                                    end: _end,
                                    onDayTap: _onDayTap,
                                    leadingNav: IconButton(
                                      key: const Key('v21-cal-prev-month'),
                                      visualDensity: VisualDensity.compact,
                                      tooltip: '上一月',
                                      onPressed: () => _shiftMonth(-1),
                                      icon: const Icon(
                                        Icons.chevron_left,
                                        size: 18,
                                      ),
                                    ),
                                  ),
                                ),
                                const SizedBox(width: 16),
                                Expanded(
                                  child: _MonthGrid(
                                    month: _rightMonth,
                                    start: _start,
                                    end: _end,
                                    onDayTap: _onDayTap,
                                    trailingNav: IconButton(
                                      key: const Key('v21-cal-next-month'),
                                      visualDensity: VisualDensity.compact,
                                      tooltip: '下一月',
                                      onPressed: () => _shiftMonth(1),
                                      icon: const Icon(
                                        Icons.chevron_right,
                                        size: 18,
                                      ),
                                    ),
                                  ),
                                ),
                              ],
                            ),
                          ],
                        ),
                      ),
                    ),
                  ],
                ),
              ),

              // Footer
              Container(
                padding:
                    const EdgeInsets.symmetric(horizontal: 18, vertical: 12),
                decoration: BoxDecoration(
                  color: context.v21Subtle,
                  border: Border(top: BorderSide(color: context.v21Border)),
                ),
                child: Wrap(
                  spacing: 12,
                  runSpacing: 8,
                  alignment: WrapAlignment.spaceBetween,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    Text(
                      '当前门店结算切日时间：${ShopSettleTimeRegistry.normalizeSettleTime(widget.settleTime, fallback: ShopSettleTimeRegistry.instance.currentSettleTime)}（含起始时刻，不含结束时刻）',
                      style: TextStyle(
                        fontSize: 11.5,
                        color: context.v21Ink3,
                      ),
                    ),
                    Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        OutlinedButton(
                          onPressed: () => Navigator.of(context).pop(),
                          child: const Text('取消'),
                        ),
                        const SizedBox(width: 8),
                        FilledButton(
                          key: const Key('v21-cal-apply-btn'),
                          style: FilledButton.styleFrom(
                            backgroundColor: _brandBlue,
                            foregroundColor: Colors.white,
                          ),
                          onPressed: _apply,
                          child: const Text('应用时间范围'),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _MonthGrid extends StatelessWidget {
  const _MonthGrid({
    required this.month,
    required this.start,
    required this.end,
    required this.onDayTap,
    this.leadingNav,
    this.trailingNav,
  });

  final DateTime month;
  final DateTime start;
  final DateTime end;
  final ValueChanged<DateTime> onDayTap;
  final Widget? leadingNav;
  final Widget? trailingNav;

  static const _dows = ['一', '二', '三', '四', '五', '六', '日'];
  static const Color _brandBlue = Color(0xff1890ff);
  static const Color _brandBlueDark = Color(0xff0c60d1);
  static const Color _brandBlueSoft = Color(0xffe6f7ff);

  @override
  Widget build(BuildContext context) {
    final firstDay = DateTime(month.year, month.month, 1);
    final daysInMonth = DateTime(month.year, month.month + 1, 0).day;
    final leadingBlanks = firstDay.weekday - 1; // Monday = 0 .. Sunday = 6

    final cells = <Widget>[
      for (final dow in _dows)
        Padding(
          padding: const EdgeInsets.symmetric(vertical: 4),
          child: Center(
            child: Text(
              dow,
              style: TextStyle(
                fontSize: 11,
                fontWeight: FontWeight.w600,
                color: context.v21Ink3,
              ),
            ),
          ),
        ),
      for (var i = 0; i < leadingBlanks; i++) const SizedBox.shrink(),
      for (var d = 1; d <= daysInMonth; d++)
        Builder(
          builder: (context) {
            final dt = DateTime(month.year, month.month, d);
            final isEdge = dt == start || dt == end;
            final inRange = dt.isAfter(start) && dt.isBefore(end);
            return InkWell(
              key: ValueKey('v21-cal-day-${v21DateIso(dt)}'),
              onTap: () => onDayTap(dt),
              borderRadius: BorderRadius.circular(isEdge ? 6 : 0),
              child: Container(
                padding: const EdgeInsets.symmetric(vertical: 6),
                decoration: BoxDecoration(
                  color: isEdge
                      ? _brandBlue
                      : inRange
                          ? (context.isDarkV21
                              ? context.v21AccentBg
                              : _brandBlueSoft)
                          : Colors.transparent,
                  borderRadius: BorderRadius.circular(isEdge ? 6 : 0),
                ),
                alignment: Alignment.center,
                child: Text(
                  '$d',
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: isEdge ? FontWeight.w700 : FontWeight.w500,
                    color: isEdge
                        ? Colors.white
                        : inRange
                            ? (context.isDarkV21
                                ? context.v21Accent
                                : _brandBlueDark)
                            : context.v21Ink,
                  ),
                ),
              ),
            );
          },
        ),
    ];

    final rows = <Widget>[];
    for (var i = 0; i < cells.length; i += 7) {
      final slice = cells.sublist(i, (i + 7).clamp(0, cells.length));
      rows.add(
        Padding(
          padding: const EdgeInsets.only(bottom: 3),
          child: Row(
            children: [
              for (var c = 0; c < 7; c++)
                Expanded(
                  child: c < slice.length ? slice[c] : const SizedBox.shrink(),
                ),
            ],
          ),
        ),
      );
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        SizedBox(
          height: 28,
          child: Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              SizedBox(width: 28, child: leadingNav),
              Text(
                '${month.year} 年 ${month.month} 月',
                style: TextStyle(
                  fontSize: 13,
                  fontWeight: FontWeight.w700,
                  color: context.v21Ink,
                ),
              ),
              SizedBox(width: 28, child: trailingNav),
            ],
          ),
        ),
        const SizedBox(height: 4),
        ...rows,
      ],
    );
  }
}
