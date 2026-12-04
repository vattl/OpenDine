import '../domain/cashier_settings.dart';
import 'cashier_settings_shared.dart';

/// Shared discoverability. Operations and the server still enforce permissions.
List<SettingsDestination> visibleSettingsDestinations(
  CashierSettingsOverview overview,
  Set<String> permissions, {
  bool isSuperAdmin = false,
}) {
  final hasSuper = isSuperAdmin || permissions.contains('admin:super');
  return [
    for (final destination in const [
      SettingsDestination.store,
      SettingsDestination.payment,
      SettingsDestination.receivable,
      SettingsDestination.delivery,
      SettingsDestination.marketing,
      SettingsDestination.coupon,
      SettingsDestination.inventory,
      SettingsDestination.employee,
      SettingsDestination.report,
      SettingsDestination.kds,
      SettingsDestination.printer,
      SettingsDestination.notification,
      SettingsDestination.log,
      SettingsDestination.version,
      SettingsDestination.apiConsole,
    ])
      if (switch (destination) {
        SettingsDestination.version ||
        SettingsDestination.apiConsole ||
        SettingsDestination.log ||
        SettingsDestination.employee =>
          hasSuper,
        SettingsDestination.receivable =>
          hasSuper ||
              permissions.contains('receivable:view') ||
              permissions.contains('admin:manage'),
        SettingsDestination.kds ||
        SettingsDestination.delivery ||
        SettingsDestination.marketing => true,
        _ => overview.module(destination.backendModule)?.permitted != false,
      })
        destination,
  ];
}
