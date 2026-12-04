import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:pos_app/src/features/cashier_settings/data/cashier_settings_repository.dart';
import 'package:pos_app/src/features/cashier_settings/domain/sensitive_approval_config.dart';
import 'package:pos_app/src/features/cashier_settings/presentation/sensitive_approval_config_card.dart';

class _FakeSensitiveConfigRepo implements SensitiveApprovalConfigRepository {
  SensitiveApprovalConfig stored = SensitiveApprovalConfig.empty();
  SensitiveApprovalConfig? lastSaved;

  @override
  Future<SensitiveApprovalConfig> loadSensitiveApprovalConfig({
    int? shopId,
  }) async {
    return stored;
  }

  @override
  Future<SensitiveApprovalConfig> saveSensitiveApprovalConfig(
    SensitiveApprovalConfig config, {
    int? shopId,
  }) async {
    lastSaved = config;
    stored = config;
    return config;
  }
}

void main() {
  testWidgets('toggles refund sensitive approval and saves 60s window config', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(1440, 900);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final repo = _FakeSensitiveConfigRepo();
    String? savedMessage;

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: SingleChildScrollView(
            child: SensitiveApprovalConfigCard(
              repository: repo,
              onSaved: (msg) => savedMessage = msg,
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.byKey(const Key('sensitive-approval-config-card')), findsOneWidget);
    expect(find.text('默认全关闭'), findsOneWidget);

    // Toggle refund sensitive approval ON
    await tester.tap(find.byKey(const Key('sensitive-toggle-order:operate:refund')));
    await tester.pumpAndSettle();
    expect(find.text('已开启 1 项'), findsOneWidget);

    // Verify default 60s window and save
    await tester.tap(find.byKey(const Key('sensitive-approval-save-button')));
    await tester.pumpAndSettle();

    expect(repo.lastSaved, isNotNull);
    expect(repo.lastSaved!.windowSeconds, 60);
    expect(repo.lastSaved!.toJson()['sensitivePermissions'], containsPair('order:operate:refund', true));
    expect(savedMessage, contains('60 秒'));
  });
}
