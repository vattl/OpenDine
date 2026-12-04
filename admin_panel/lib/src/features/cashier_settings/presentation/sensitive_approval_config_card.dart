import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../cashier_shell/presentation/cashier_tokens.dart';
import '../data/cashier_settings_repository.dart';
import '../domain/sensitive_approval_config.dart';

/// 敏感功能二次授权与时效窗口配置卡片 (WI-157)。
///
/// - 默认全部功能关闭（账号有权限即直接执行，不弹窗）；
/// - 开启某功能后，收银端执行该功能将强制触发二次授权；
/// - 授权成功后在配置的时效窗口内（默认 60 秒）同类操作免重复弹窗。
class SensitiveApprovalConfigCard extends StatefulWidget {
  const SensitiveApprovalConfigCard({
    super.key,
    required this.repository,
    this.shopId,
    this.onSaved,
  });

  final SensitiveApprovalConfigRepository repository;
  final int? shopId;
  final void Function(String message)? onSaved;

  @override
  State<SensitiveApprovalConfigCard> createState() =>
      _SensitiveApprovalConfigCardState();
}

class _SensitiveApprovalConfigCardState
    extends State<SensitiveApprovalConfigCard> {
  static const _windowPresets = [
    (0, '每次授权'),
    (60, '1 分钟（推荐）'),
    (180, '3 分钟'),
    (300, '5 分钟'),
  ];

  final _windowController = TextEditingController(text: '60');
  SensitiveApprovalConfig _config = SensitiveApprovalConfig.empty();
  bool _loading = true;
  bool _saving = false;
  bool _dirty = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void dispose() {
    _windowController.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final loaded = await widget.repository.loadSensitiveApprovalConfig(
        shopId: widget.shopId,
      );
      if (!mounted) return;
      setState(() {
        _config = loaded;
        _windowController.text = '${loaded.windowSeconds}';
        _loading = false;
        _dirty = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = e.toString().replaceFirst('Exception: ', '');
        _loading = false;
      });
    }
  }

  void _toggleAction(String permissionCode, bool enabled) {
    final nextItems = _config.items
        .map(
          (item) => item.permissionCode == permissionCode
              ? item.copyWith(enabled: enabled)
              : item,
        )
        .toList(growable: false);
    final nextPerms = Map<String, bool>.from(_config.sensitivePermissions)
      ..[permissionCode] = enabled;
    setState(() {
      _config = _config.copyWith(
        items: nextItems,
        sensitivePermissions: nextPerms,
      );
      _dirty = true;
    });
  }

  void _setWindowSeconds(int seconds) {
    final clamped = seconds.clamp(0, 3600);
    setState(() {
      _config = _config.copyWith(windowSeconds: clamped);
      _windowController.text = '$clamped';
      _dirty = true;
    });
  }

  Future<void> _save() async {
    if (_saving) return;
    final parsedWindow = int.tryParse(_windowController.text.trim());
    if (parsedWindow == null || parsedWindow < 0 || parsedWindow > 3600) {
      setState(() => _error = '授权有效时长须为 0～3600 之间的整数秒');
      return;
    }
    setState(() {
      _saving = true;
      _error = null;
    });
    try {
      final saved = await widget.repository.saveSensitiveApprovalConfig(
        _config.copyWith(windowSeconds: parsedWindow),
        shopId: widget.shopId,
      );
      if (!mounted) return;
      setState(() {
        _config = saved;
        _windowController.text = '${saved.windowSeconds}';
        _saving = false;
        _dirty = false;
      });
      final msg =
          '敏感功能二次授权配置已保存（有效窗口 ${saved.windowSeconds} 秒）';
      widget.onSaved?.call(msg);
      if (widget.onSaved == null) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(msg)),
        );
      }
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = e.toString().replaceFirst('Exception: ', '');
        _saving = false;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final enabledCount = _config.items.where((i) => i.enabled).length;
    return Container(
      key: const Key('sensitive-approval-config-card'),
      padding: const EdgeInsets.all(18),
      decoration: BoxDecoration(
        color: context.cashier.surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: context.cashier.border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Container(
                padding: const EdgeInsets.all(8),
                decoration: BoxDecoration(
                  color: const Color(0xFFFEF3C7),
                  borderRadius: BorderRadius.circular(10),
                ),
                child: const Icon(
                  Icons.verified_user_outlined,
                  color: Color(0xFFB45309),
                  size: 20,
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Text(
                          '敏感功能二次授权',
                          style: TextStyle(
                            fontSize: 15.5,
                            fontWeight: FontWeight.w800,
                            color: context.cashier.ink,
                          ),
                        ),
                        const SizedBox(width: 8),
                        Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 8,
                            vertical: 2,
                          ),
                          decoration: BoxDecoration(
                            color: enabledCount > 0
                                ? const Color(0xFFFEE2E2)
                                : const Color(0xFFF1F5F9),
                            borderRadius: BorderRadius.circular(999),
                          ),
                          child: Text(
                            enabledCount > 0
                                ? '已开启 $enabledCount 项'
                                : '默认全关闭',
                            style: TextStyle(
                              fontSize: 11.5,
                              fontWeight: FontWeight.w700,
                              color: enabledCount > 0
                                  ? const Color(0xFFDC2626)
                                  : const Color(0xFF64748B),
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 3),
                    Text(
                      '关闭时有权限直接执行不弹窗；开启后收银端执行该功能将弹出二次授权，授权通过后在有效时长内免重复授权。',
                      style: TextStyle(
                        fontSize: 12.5,
                        color: context.cashier.inkMuted,
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(width: 12),
              FilledButton.icon(
                key: const Key('sensitive-approval-save-button'),
                onPressed: _loading || _saving ? null : _save,
                icon: _saving
                    ? const SizedBox(
                        width: 14,
                        height: 14,
                        child: CircularProgressIndicator(
                          strokeWidth: 2,
                          color: Colors.white,
                        ),
                      )
                    : const Icon(Icons.save_outlined, size: 16),
                label: Text(_dirty ? '保存设置 *' : '保存设置'),
              ),
            ],
          ),
          if (_error != null) ...[
            const SizedBox(height: 10),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
              decoration: BoxDecoration(
                color: const Color(0xFFFEF2F2),
                borderRadius: BorderRadius.circular(8),
                border: Border.all(color: const Color(0xFFFECACA)),
              ),
              child: Text(
                _error!,
                style: const TextStyle(fontSize: 12.5, color: Color(0xFFDC2626)),
              ),
            ),
          ],
          const SizedBox(height: 14),
          if (_loading)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 16),
              child: Center(child: CircularProgressIndicator(strokeWidth: 2)),
            )
          else ...[
            Wrap(
              spacing: 10,
              runSpacing: 10,
              children: [
                for (final item in _config.items)
                  SizedBox(
                    width: 280,
                    child: Container(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 12,
                        vertical: 8,
                      ),
                      decoration: BoxDecoration(
                        color: item.enabled
                            ? const Color(0xFFFFFBEB)
                            : context.cashier.row,
                        borderRadius: BorderRadius.circular(10),
                        border: Border.all(
                          color: item.enabled
                              ? const Color(0xFFF59E0B)
                              : context.cashier.border,
                        ),
                      ),
                      child: Row(
                        children: [
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  item.label,
                                  style: TextStyle(
                                    fontSize: 13.5,
                                    fontWeight: FontWeight.w700,
                                    color: context.cashier.ink,
                                  ),
                                ),
                                const SizedBox(height: 2),
                                Text(
                                  item.description,
                                  maxLines: 2,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(
                                    fontSize: 11.5,
                                    color: context.cashier.inkMuted,
                                  ),
                                ),
                              ],
                            ),
                          ),
                          Switch(
                            key: Key(
                              'sensitive-toggle-${item.permissionCode}',
                            ),
                            value: item.enabled,
                            onChanged: (v) =>
                                _toggleAction(item.permissionCode, v),
                          ),
                        ],
                      ),
                    ),
                  ),
              ],
            ),
            const SizedBox(height: 14),
            Divider(height: 1, color: context.cashier.border),
            const SizedBox(height: 12),
            Wrap(
              spacing: 12,
              runSpacing: 10,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Text(
                  '授权免重复有效时长（秒）：',
                  style: TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.w700,
                    color: context.cashier.ink,
                  ),
                ),
                SizedBox(
                  width: 96,
                  child: TextField(
                    key: const Key('sensitive-window-seconds-input'),
                    controller: _windowController,
                    keyboardType: TextInputType.number,
                    inputFormatters: [FilteringTextInputFormatter.digitsOnly],
                    decoration: const InputDecoration(
                      isDense: true,
                      border: OutlineInputBorder(),
                      contentPadding: EdgeInsets.symmetric(
                        horizontal: 10,
                        vertical: 8,
                      ),
                    ),
                    onChanged: (v) {
                      final parsed = int.tryParse(v.trim());
                      if (parsed != null) {
                        setState(() {
                          _config = _config.copyWith(windowSeconds: parsed);
                          _dirty = true;
                        });
                      }
                    },
                  ),
                ),
                for (final preset in _windowPresets)
                  ChoiceChip(
                    key: Key('sensitive-window-preset-${preset.$1}'),
                    label: Text(preset.$2),
                    selected: _config.windowSeconds == preset.$1,
                    onSelected: (_) => _setWindowSeconds(preset.$1),
                  ),
                Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Checkbox(
                      key: const Key('sensitive-exempt-super-checkbox'),
                      value: _config.exemptSuperAdmin,
                      onChanged: (v) => setState(() {
                        _config = _config.copyWith(
                          exemptSuperAdmin: v == true,
                        );
                        _dirty = true;
                      }),
                    ),
                    Text(
                      '超级管理员免二次授权',
                      style: TextStyle(
                        fontSize: 12.5,
                        color: context.cashier.ink,
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ],
        ],
      ),
    );
  }
}
