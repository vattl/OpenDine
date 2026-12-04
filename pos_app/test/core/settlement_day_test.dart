import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/core/app_state.dart';
import 'package:pos_app/src/core/settlement_day.dart';
import 'package:pos_app/src/features/auth/domain/auth_models.dart';

void main() {
  tearDown(() {
    ShopSettleTimeRegistry.instance.reset();
  });

  test('ShopSettleTimeRegistry resolves business anchor for custom settle_time', () {
    ShopSettleTimeRegistry.instance.update('06:00');
    expect(
      ShopSettleTimeRegistry.resolveBusinessAnchorDate(
        now: DateTime(2026, 11, 30, 5, 45),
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

  test('POS AppState parses and syncs settleTime across shop switches', () {
    final session = LoginSession.fromLoginData({
      'token': 'pos-token',
      'scope': 'HQ',
      'shops': [
        {'id': 1, 'code': 'S1', 'name': '一店', 'settleTime': '05:30'},
        {'id': 2, 'code': 'S2', 'name': '二店', 'settle_time': '01:00'},
      ],
    });
    final appState = AppState();
    appState.applySession(session);
    expect(appState.currentSettleTime, '05:30');
    expect(ShopSettleTimeRegistry.instance.currentSettleTime, '05:30');

    appState.selectShop(2);
    expect(appState.currentSettleTime, '01:00');
    expect(ShopSettleTimeRegistry.instance.currentSettleTime, '01:00');

    appState.updateShopSettleTime(2, '03:00');
    expect(appState.currentSettleTime, '03:00');
    expect(ShopSettleTimeRegistry.instance.currentSettleTime, '03:00');

    appState.logout();
    expect(ShopSettleTimeRegistry.instance.currentSettleTime, '04:00');
  });
}
