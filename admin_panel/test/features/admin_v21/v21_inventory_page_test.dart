import 'package:flutter_test/flutter_test.dart';
import 'package:admin_panel_flutter/src/features/admin_v21/v21_inventory_support.dart';

void main() {
  group('v21_inventory_support pure calculators', () {
    test('calculateTotalValuation sums stock * unitCost accurately', () {
      final mats = [
        V21MaterialItem.fromJson({
          'id': 1,
          'name': '鲜切肥牛卷',
          'unit': 'kg',
          'stock': 6.5,
          'alert_threshold': 15.0,
          'unit_cost': 56.0,
        }),
        V21MaterialItem.fromJson({
          'id': 2,
          'name': '青花椒底料',
          'unit': '袋',
          'stock': 8.0,
          'alert_threshold': 12.0,
          'unit_cost': 14.5,
        }),
      ];

      expect(mats[0].isLowStock, isTrue);
      expect(calculateTotalValuation(mats), closeTo(6.5 * 56.0 + 8.0 * 14.5, 0.001));
    });

    test('calculateBomCost and calculateGrossMarginPct compute real dish margin', () {
      final materialsById = {
        1: V21MaterialItem.fromJson({
          'id': 1,
          'name': '鲜切肥牛卷',
          'unit': 'kg',
          'stock': 10,
          'alert_threshold': 5,
          'unit_cost': 56.0,
        }),
        2: V21MaterialItem.fromJson({
          'id': 2,
          'name': '青花椒底料',
          'unit': '袋',
          'stock': 10,
          'alert_threshold': 5,
          'unit_cost': 14.5,
        }),
      };
      final bom = V21BomVersion.fromJson({
        'id': 10,
        'dishId': 100,
        'versionNo': 2,
        'status': 'ACTIVE',
        'items': [
          {'materialId': 1, 'qty': 0.35, 'unit': 'kg'},
          {'materialId': 2, 'qty': 1.0, 'unit': '袋'},
        ],
      });

      final cost = calculateBomCost(bom, materialsById);
      expect(cost, closeTo(0.35 * 56.0 + 14.5, 0.001));
      final margin = calculateGrossMarginPct(88.0, cost);
      expect(margin, isNotNull);
      expect(margin!, closeTo(((88.0 - 34.1) / 88.0) * 100.0, 0.01));
      expect(calculateGrossMarginPct(0, cost), isNull);
    });

    test('classifyBatchExpiry classifies expired, expiringSoon, normal, and none', () {
      final ref = DateTime(2026, 12, 2);
      expect(classifyBatchExpiry(null, now: ref).$1, V21ExpiryStatus.none);
      expect(
        classifyBatchExpiry('2026-12-01', now: ref),
        (V21ExpiryStatus.expired, -1),
      );
      expect(
        classifyBatchExpiry('2026-12-05', now: ref),
        (V21ExpiryStatus.expiringSoon, 3),
      );
      expect(
        classifyBatchExpiry('2026-12-20', now: ref),
        (V21ExpiryStatus.normal, 18),
      );
    });

    test('buildFefoRankMap honors server fefoOrder and falls back to expiry asc', () {
      final batches = [
        V21BatchItem.fromJson({
          'id': 20,
          'materialId': 1,
          'warehouseId': 1,
          'batchNo': 'B20',
          'qty': 10,
          'expiryDate': '2026-12-22',
        }),
        V21BatchItem.fromJson({
          'id': 10,
          'materialId': 1,
          'warehouseId': 1,
          'batchNo': 'B10',
          'qty': 5,
          'expiryDate': '2026-12-05',
        }),
      ];

      final fallbackRanks = buildFefoRankMap(batches, const {});
      expect(fallbackRanks[10], 1);
      expect(fallbackRanks[20], 2);

      final serverRanks = buildFefoRankMap(batches, {
        1: [20, 10],
      });
      expect(serverRanks[20], 1);
      expect(serverRanks[10], 2);
    });

    test('generatePurchaseCommandKey matches backend regex', () {
      final key = generatePurchaseCommandKey();
      expect(RegExp(r'^[A-Za-z0-9._:-]{1,100}$').hasMatch(key), isTrue);
    });
  });
}
