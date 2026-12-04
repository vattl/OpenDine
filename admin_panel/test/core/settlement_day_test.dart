import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/core/app_state.dart';
import 'package:admin_panel_flutter/src/core/settlement_day.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_time_range_bar.dart';
import 'package:admin_panel_flutter/src/features/auth/domain/auth_models.dart';

void main() {
  tearDown(() {
    ShopSettleTimeRegistry.instance.reset();
  });

  test('ShopSettleTimeRegistry normalizes and resolves non-default cutoff', () {
    expect(ShopSettleTimeRegistry.normalizeSettleTime('6:30:00'), '06:30');
    expect(ShopSettleTimeRegistry.normalizeSettleTime('营业日 02:15 切日'), '02:15');
    expect(ShopSettleTimeRegistry.normalizeSettleTime('invalid'), '04:00');

    ShopSettleTimeRegistry.instance.update('06:00');
    expect(
      ShopSettleTimeRegistry.resolveBusinessAnchorDate(
        now: DateTime(2026, 11, 30, 5, 30),
      ),
      DateTime(2026, 11, 29),
    );
    expect(
      ShopSettleTimeRegistry.resolveBusinessAnchorDate(
        now: DateTime(2026, 11, 30, 6, 0),
      ),
      DateTime(2026, 11, 30),
    );
  });

  test('AppState syncs ShopSettleTimeRegistry on login, shop switch, and update', () {
    final session = LoginSession.fromLoginData({
      'token': 'test-token',
      'scope': 'HQ',
      'shops': [
        {'id': 1, 'code': 'S1', 'name': '大鹏路店', 'settleTime': '06:00'},
        {'id': 2, 'code': 'S2', 'name': '夜宵店', 'settle_time': '02:30'},
      ],
    });
    final appState = AppState();
    appState.applySession(session);
    expect(appState.currentSettleTime, '06:00');
    expect(ShopSettleTimeRegistry.instance.currentSettleTime, '06:00');
    expect(
      V21TimeRangeValue.resolveBusinessAnchorDate(DateTime(2026, 11, 30, 5, 0)),
      DateTime(2026, 11, 29),
    );

    appState.selectShop(2);
    expect(appState.currentSettleTime, '02:30');
    expect(ShopSettleTimeRegistry.instance.currentSettleTime, '02:30');
    expect(
      V21TimeRangeValue.resolveBusinessAnchorDate(DateTime(2026, 11, 30, 3, 0)),
      DateTime(2026, 11, 30),
    );

    appState.updateShopSettleTime(2, '05:00');
    expect(appState.currentSettleTime, '05:00');
    expect(ShopSettleTimeRegistry.instance.currentSettleTime, '05:00');
    expect(
      V21TimeRangeValue.resolveBusinessAnchorDate(DateTime(2026, 11, 30, 4, 30)),
      DateTime(2026, 11, 29),
    );

    appState.logout();
    expect(ShopSettleTimeRegistry.instance.currentSettleTime, '04:00');
  });
}
