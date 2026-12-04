import 'package:flutter/material.dart';

/// 权限门禁组件，支持根据登录角色的权限集合或超级管理员身份动态显示/隐藏子组件。
///
/// 使用场景：
/// 1. 高危操作按钮或组件（如删除、分账路由、底层配置）：
///    ```dart
///    CashierPermissionGuard(
///      onlySuperAdmin: true,
///      permissions: permissions,
///      isSuperAdmin: isSuperAdmin,
///      child: DeleteButton(...),
///    )
///    ```
/// 2. 指定权限码控制组件：
///    ```dart
///    CashierPermissionGuard(
///      requiredPermission: 'dish:edit',
///      permissions: permissions,
///      child: EditDishButton(...),
///    )
///    ```
/// 3. 多权限任一满足：
///    ```dart
///    CashierPermissionGuard(
///      requiredAny: {'order:refund', 'admin:manage'},
///      permissions: permissions,
///      child: RefundButton(...),
///    )
///    ```
/// 4. 隐藏时渲染指定占位或默认完全折叠 (SizedBox.shrink())。
class CashierPermissionGuard extends StatelessWidget {
  const CashierPermissionGuard({
    super.key,
    required this.child,
    this.permissions = const {},
    this.isSuperAdmin = false,
    this.requiredPermission,
    this.requiredAny = const {},
    this.requiredAll = const {},
    this.onlySuperAdmin = false,
    this.fallback,
  });

  final Widget child;
  final Set<String> permissions;
  final bool isSuperAdmin;
  final String? requiredPermission;
  final Set<String> requiredAny;
  final Set<String> requiredAll;
  final bool onlySuperAdmin;
  final Widget? fallback;

  /// 判断当前上下文是否具备超级管理员权限
  static bool checkSuperAdmin({
    required Set<String> permissions,
    bool isSuperAdmin = false,
  }) {
    return isSuperAdmin || permissions.contains('admin:super');
  }

  /// 检查是否满足指定权限条件
  static bool check({
    required Set<String> permissions,
    bool isSuperAdmin = false,
    String? requiredPermission,
    Set<String> requiredAny = const {},
    Set<String> requiredAll = const {},
    bool onlySuperAdmin = false,
  }) {
    final hasSuper = checkSuperAdmin(
      permissions: permissions,
      isSuperAdmin: isSuperAdmin,
    );
    if (onlySuperAdmin) return hasSuper;
    if (hasSuper) return true;
    if (requiredPermission != null && !permissions.contains(requiredPermission)) {
      return false;
    }
    if (requiredAny.isNotEmpty && !requiredAny.any(permissions.contains)) {
      return false;
    }
    if (requiredAll.isNotEmpty && !requiredAll.every(permissions.contains)) {
      return false;
    }
    return true;
  }

  bool get isAllowed => check(
        permissions: permissions,
        isSuperAdmin: isSuperAdmin,
        requiredPermission: requiredPermission,
        requiredAny: requiredAny,
        requiredAll: requiredAll,
        onlySuperAdmin: onlySuperAdmin,
      );

  @override
  Widget build(BuildContext context) {
    if (isAllowed) return child;
    return fallback ?? const SizedBox.shrink();
  }
}
