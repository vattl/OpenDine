import 'package:flutter/material.dart';

import '../../../core/admin_api_client.dart';
import '../../../core/app_config.dart';
import '../../cashier_payment/data/cashier_payment_repository.dart';
import '../../cashier_shell/presentation/cashier_change_password_dialog.dart';
import '../../cashier_shell/presentation/cashier_tokens.dart';
import '../../kds_local/runtime/cashier_kds_runtime.dart';
import '../../version_upgrade/data/app_version_service.dart';
import '../../version_upgrade/presentation/version_upgrade_dialog.dart';
import '../data/cashier_settings_repository.dart';
import 'cashier_permission_guard.dart';

/// 收银端系统设置页面。
///
/// 业务管理模块（店铺、支付、员工、库存、营销、报表等）已统一收归在左侧导航「管理」模块中；
/// 本页面专职负责收银端客户端系统设置、账号安全、版本升级与硬件运行环境诊断。
class CashierSettingsPage extends StatefulWidget {
  const CashierSettingsPage({
    super.key,
    required this.repository,
    required this.paymentRepository,
    required this.storeName,
    required this.kdsAvailable,
    this.client,
    this.permissions = const {},
    this.isSuperAdmin = false,
    this.currentShopId,
    this.onPasswordChanged,
    this.onOpenKdsDiagnostics,
    this.kdsRuntime,
    this.onNavigateToManage,
  });

  final CashierSettingsRepository repository;
  final CashierPaymentRepository paymentRepository;
  final String storeName;
  final bool kdsAvailable;
  final AdminApiClient? client;
  final Set<String> permissions;
  final bool isSuperAdmin;
  final int? currentShopId;
  final VoidCallback? onPasswordChanged;
  final VoidCallback? onOpenKdsDiagnostics;
  final CashierKdsRuntime? kdsRuntime;
  final VoidCallback? onNavigateToManage;

  @override
  State<CashierSettingsPage> createState() => _CashierSettingsPageState();
}

class _CashierSettingsPageState extends State<CashierSettingsPage> {
  bool _checkingUpdate = false;

  bool get _isSuperAdmin =>
      widget.isSuperAdmin || widget.permissions.contains('admin:super');

  Future<void> _checkUpdate(BuildContext context) async {
    if (widget.client == null) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('客户端未连接网络，无法检查版本更新')),
      );
      return;
    }
    setState(() => _checkingUpdate = true);
    try {
      final service = AppVersionService(client: widget.client!);
      final info = await service.checkUpdate(shopId: widget.currentShopId);
      if (!mounted) return;
      if (info.hasUpdate) {
        await showVersionUpgradeDialog(
          context,
          info: info,
          service: service,
        );
      } else {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text('当前已是最新版本 (v${AppConfig.version})'),
            behavior: SnackBarBehavior.floating,
          ),
        );
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text('检查更新失败: $e'),
            behavior: SnackBarBehavior.floating,
          ),
        );
      }
    } finally {
      if (mounted) {
        setState(() => _checkingUpdate = false);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final theme = context.cashier;

    return ColoredBox(
      color: theme.canvas,
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 880),
          child: ListView(
            padding: const EdgeInsets.symmetric(horizontal: 32, vertical: 28),
            children: [
              // 页面标题栏
              Row(
                children: [
                  Text(
                    '系统设置',
                    style: TextStyle(
                      fontSize: 26,
                      fontWeight: FontWeight.w700,
                      color: theme.ink,
                    ),
                  ),
                  const SizedBox(width: 12),
                  Text(
                    '收银端客户端设置与设备诊断',
                    style: TextStyle(
                      fontSize: 13,
                      color: theme.inkMuted,
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 24),

              // 1. 业务中台配置导流卡片
              _buildManageNoticeCard(theme),
              const SizedBox(height: 20),

              // 2. 账号与门店卡片
              _buildAccountCard(theme),
              const SizedBox(height: 20),

              // 3. 客户端版本与升级
              _buildVersionCard(theme),
              const SizedBox(height: 20),

              // 4. 硬件与运行环境诊断
              _buildHardwareCard(theme),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildManageNoticeCard(CashierTokens theme) {
    return Container(
      decoration: BoxDecoration(
        color: theme.surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: theme.border),
      ),
      padding: const EdgeInsets.all(20),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Container(
            width: 44,
            height: 44,
            decoration: BoxDecoration(
              color: const Color(0xffeff6ff),
              borderRadius: BorderRadius.circular(10),
            ),
            child: const Icon(
              Icons.hub_outlined,
              color: Color(0xff2563eb),
              size: 24,
            ),
          ),
          const SizedBox(width: 16),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '业务管理模块已集中移至「管理」中心',
                  style: TextStyle(
                    fontSize: 15,
                    fontWeight: FontWeight.w700,
                    color: theme.ink,
                  ),
                ),
                const SizedBox(height: 6),
                Text(
                  '店铺信息、支付配置、员工权限、菜品库存、外卖对接、数据报表等所有中台业务配置，已统一收归在左侧导航的「管理」页面中。',
                  style: TextStyle(
                    fontSize: 13,
                    color: theme.inkSecondary,
                    height: 1.45,
                  ),
                ),
              ],
            ),
          ),
          if (widget.onNavigateToManage != null) ...[
            const SizedBox(width: 16),
            FilledButton.icon(
              key: const Key('settings-go-manage-button'),
              style: FilledButton.styleFrom(
                backgroundColor: theme.selected,
                foregroundColor: Colors.white,
                padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(8),
                ),
              ),
              onPressed: widget.onNavigateToManage,
              icon: const Icon(Icons.arrow_forward_rounded, size: 16),
              label: const Text('前往管理'),
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildAccountCard(CashierTokens theme) {
    return Container(
      decoration: BoxDecoration(
        color: theme.surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: theme.border),
      ),
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(Icons.person_outline_rounded, size: 20, color: theme.ink),
              const SizedBox(width: 8),
              Text(
                '账户与门店信息',
                style: TextStyle(
                  fontSize: 15,
                  fontWeight: FontWeight.w700,
                  color: theme.ink,
                ),
              ),
            ],
          ),
          const SizedBox(height: 16),
          Row(
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '当前所属门店',
                      style: TextStyle(fontSize: 12, color: theme.inkMuted),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      widget.storeName.isEmpty ? '默认门店' : widget.storeName,
                      style: TextStyle(
                        fontSize: 15,
                        fontWeight: FontWeight.w600,
                        color: theme.ink,
                      ),
                    ),
                  ],
                ),
              ),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '操作员权限级别',
                      style: TextStyle(fontSize: 12, color: theme.inkMuted),
                    ),
                    const SizedBox(height: 4),
                    Row(
                      children: [
                        Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 8,
                            vertical: 3,
                          ),
                          decoration: BoxDecoration(
                            color: _isSuperAdmin
                                ? const Color(0xfffef3c7)
                                : theme.subtle,
                            borderRadius: BorderRadius.circular(6),
                            border: Border.all(
                              color: _isSuperAdmin
                                  ? const Color(0xfff59e0b)
                                  : theme.border,
                            ),
                          ),
                          child: Text(
                            _isSuperAdmin ? '超级管理员 (admin:super)' : '标准操作员',
                            style: TextStyle(
                              fontSize: 12,
                              fontWeight: FontWeight.w600,
                              color: _isSuperAdmin
                                  ? const Color(0xffb45309)
                                  : theme.inkSecondary,
                            ),
                          ),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
              if (widget.client != null)
                OutlinedButton.icon(
                  key: const Key('settings-modify-password-button'),
                  style: OutlinedButton.styleFrom(
                    foregroundColor: const Color(0xffed3d08),
                    side: const BorderSide(color: Color(0xffffd0c2)),
                    padding: const EdgeInsets.symmetric(
                      horizontal: 16,
                      vertical: 12,
                    ),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(8),
                    ),
                  ),
                  onPressed: () async {
                    final changed = await showCashierChangePasswordDialog(
                      context: context,
                      client: widget.client!,
                      currentShopId: widget.currentShopId,
                    );
                    if (changed == true && context.mounted) {
                      ScaffoldMessenger.of(context).showSnackBar(
                        const SnackBar(
                          content: Text('密码修改成功，请使用新密码重新登录'),
                          behavior: SnackBarBehavior.floating,
                          duration: Duration(seconds: 3),
                        ),
                      );
                      widget.onPasswordChanged?.call();
                    }
                  },
                  icon: const Icon(Icons.lock_reset_rounded, size: 18),
                  label: const Text('修改密码'),
                ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildVersionCard(CashierTokens theme) {
    return Container(
      decoration: BoxDecoration(
        color: theme.surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: theme.border),
      ),
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(Icons.system_update_alt_rounded, size: 20, color: theme.ink),
              const SizedBox(width: 8),
              Text(
                '软件版本与更新',
                style: TextStyle(
                  fontSize: 15,
                  fontWeight: FontWeight.w700,
                  color: theme.ink,
                ),
              ),
            ],
          ),
          const SizedBox(height: 16),
          Row(
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '收银端客户端版本',
                      style: TextStyle(fontSize: 12, color: theme.inkMuted),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      'OpenDine收银系统 · v${AppConfig.version}',
                      style: TextStyle(
                        fontSize: 15,
                        fontWeight: FontWeight.w600,
                        color: theme.ink,
                      ),
                    ),
                  ],
                ),
              ),
              if (widget.client != null)
                FilledButton.tonalIcon(
                  key: const Key('cashier-settings-check-update-button'),
                  style: FilledButton.styleFrom(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 16,
                      vertical: 12,
                    ),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(8),
                    ),
                  ),
                  onPressed: _checkingUpdate ? null : () => _checkUpdate(context),
                  icon: _checkingUpdate
                      ? const SizedBox(
                          width: 16,
                          height: 16,
                          child: CircularProgressIndicator(strokeWidth: 2),
                        )
                      : const Icon(Icons.refresh_rounded, size: 18),
                  label: Text(_checkingUpdate ? '正在检查...' : '检查更新'),
                ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildHardwareCard(CashierTokens theme) {
    return Container(
      decoration: BoxDecoration(
        color: theme.surface,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: theme.border),
      ),
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(Icons.devices_other_rounded, size: 20, color: theme.ink),
              const SizedBox(width: 8),
              Text(
                '硬件与运行环境诊断',
                style: TextStyle(
                  fontSize: 15,
                  fontWeight: FontWeight.w700,
                  color: theme.ink,
                ),
              ),
            ],
          ),
          const SizedBox(height: 16),
          // 厨房 KDS 状态
          Container(
            padding: const EdgeInsets.all(14),
            decoration: BoxDecoration(
              color: theme.subtle,
              borderRadius: BorderRadius.circular(8),
            ),
            child: Row(
              children: [
                Icon(
                  Icons.kitchen_outlined,
                  size: 22,
                  color: widget.kdsAvailable ? theme.success : theme.warning,
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        '厨房 KDS 局域网服务',
                        style: TextStyle(
                          fontSize: 14,
                          fontWeight: FontWeight.w600,
                          color: theme.ink,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        widget.kdsAvailable ? '局域网运行正常' : '需要检查设备连接',
                        style: TextStyle(
                          fontSize: 12,
                          color: widget.kdsAvailable
                              ? theme.success
                              : theme.warning,
                        ),
                      ),
                    ],
                  ),
                ),
                if (widget.onOpenKdsDiagnostics != null)
                  OutlinedButton.icon(
                    style: OutlinedButton.styleFrom(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 12,
                        vertical: 8,
                      ),
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(6),
                      ),
                    ),
                    onPressed: widget.onOpenKdsDiagnostics,
                    icon: const Icon(Icons.troubleshoot_rounded, size: 16),
                    label: const Text('网络诊断'),
                  ),
              ],
            ),
          ),
          const SizedBox(height: 12),
          // 本地打印机环境
          Container(
            padding: const EdgeInsets.all(14),
            decoration: BoxDecoration(
              color: theme.subtle,
              borderRadius: BorderRadius.circular(8),
            ),
            child: Row(
              children: [
                Icon(
                  Icons.print_outlined,
                  size: 22,
                  color: theme.success,
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        '本地打印机终端支持',
                        style: TextStyle(
                          fontSize: 14,
                          fontWeight: FontWeight.w600,
                          color: theme.ink,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        '打印机服务已就绪，已关联当前收银终端',
                        style: TextStyle(
                          fontSize: 12,
                          color: theme.success,
                        ),
                      ),
                    ],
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
