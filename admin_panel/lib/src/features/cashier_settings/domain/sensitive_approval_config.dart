/// 敏感功能二次授权与时效窗口配置领域模型 (WI-157)。
class SensitiveActionItem {
  const SensitiveActionItem({
    required this.permissionCode,
    required this.label,
    required this.description,
    required this.enabled,
  });

  factory SensitiveActionItem.fromJson(Map<String, Object?> json) {
    return SensitiveActionItem(
      permissionCode: (json['permissionCode'] ?? json['permission_code'] ?? '')
          .toString()
          .trim(),
      label: (json['label'] ?? '').toString().trim(),
      description: (json['description'] ?? '').toString().trim(),
      enabled: json['enabled'] == true,
    );
  }

  final String permissionCode;
  final String label;
  final String description;
  final bool enabled;

  SensitiveActionItem copyWith({bool? enabled}) {
    return SensitiveActionItem(
      permissionCode: permissionCode,
      label: label,
      description: description,
      enabled: enabled ?? this.enabled,
    );
  }
}

class SensitiveApprovalConfig {
  const SensitiveApprovalConfig({
    this.windowSeconds = 60,
    this.exemptSuperAdmin = false,
    this.sensitivePermissions = const {},
    this.items = const [],
  });

  factory SensitiveApprovalConfig.empty() => const SensitiveApprovalConfig(
        windowSeconds: 60,
        exemptSuperAdmin: false,
        sensitivePermissions: {},
        items: [
          SensitiveActionItem(
            permissionCode: 'order:operate:refund',
            label: '退菜 / 退款 / 全单退单',
            description: '收银端退菜、人工退款、全单退单及账单作废操作',
            enabled: false,
          ),
          SensitiveActionItem(
            permissionCode: 'order:operate:price',
            label: '菜品改价 / 赠菜',
            description: '收银台修改菜品单价或赠送菜品操作',
            enabled: false,
          ),
          SensitiveActionItem(
            permissionCode: 'order:operate:discount',
            label: '整单打折 / 优惠减免',
            description: '收银台整单打折、手动抹零或金额减免操作',
            enabled: false,
          ),
          SensitiveActionItem(
            permissionCode: 'order:operate:reopen',
            label: '反结账 / 重开单',
            description: '已结账订单撤销结账并恢复为未结账状态',
            enabled: false,
          ),
          SensitiveActionItem(
            permissionCode: 'order:operate:delete',
            label: '删除订单',
            description: '账单页永久删除订单记录的高危操作',
            enabled: false,
          ),
          SensitiveActionItem(
            permissionCode: 'order:operate:force_checkout',
            label: '强制结账',
            description: '跳过常规支付核验直接强制完结账单',
            enabled: false,
          ),
        ],
      );

  factory SensitiveApprovalConfig.fromJson(Map<String, Object?> json) {
    final rawWindow = json['windowSeconds'] ?? json['window_seconds'];
    final windowSeconds = rawWindow is num
        ? rawWindow.toInt()
        : int.tryParse('${rawWindow ?? ''}') ?? 60;
    final exemptSuperAdmin =
        (json['exemptSuperAdmin'] ?? json['exempt_super_admin']) == true;

    final perms = <String, bool>{};
    final rawPerms =
        json['sensitivePermissions'] ?? json['sensitive_permissions'];
    if (rawPerms is Map) {
      for (final entry in rawPerms.entries) {
        final key = entry.key.toString().trim();
        if (key.isNotEmpty) {
          perms[key] = entry.value == true;
        }
      }
    }

    final rawItems = json['items'];
    final items = <SensitiveActionItem>[];
    if (rawItems is List) {
      for (final item in rawItems.whereType<Map>()) {
        items.add(
          SensitiveActionItem.fromJson(item.cast<String, Object?>()),
        );
      }
    }

    return SensitiveApprovalConfig(
      windowSeconds: windowSeconds.clamp(0, 3600),
      exemptSuperAdmin: exemptSuperAdmin,
      sensitivePermissions: perms,
      items: items.isNotEmpty ? items : SensitiveApprovalConfig.empty().items,
    );
  }

  final int windowSeconds;
  final bool exemptSuperAdmin;
  final Map<String, bool> sensitivePermissions;
  final List<SensitiveActionItem> items;

  Map<String, Object?> toJson() {
    final perms = <String, bool>{...sensitivePermissions};
    for (final item in items) {
      perms[item.permissionCode] = item.enabled;
    }
    return {
      'windowSeconds': windowSeconds,
      'exemptSuperAdmin': exemptSuperAdmin,
      'sensitivePermissions': perms,
    };
  }

  SensitiveApprovalConfig copyWith({
    int? windowSeconds,
    bool? exemptSuperAdmin,
    Map<String, bool>? sensitivePermissions,
    List<SensitiveActionItem>? items,
  }) {
    return SensitiveApprovalConfig(
      windowSeconds: windowSeconds ?? this.windowSeconds,
      exemptSuperAdmin: exemptSuperAdmin ?? this.exemptSuperAdmin,
      sensitivePermissions: sensitivePermissions ?? this.sensitivePermissions,
      items: items ?? this.items,
    );
  }
}
