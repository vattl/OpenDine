import 'package:admin_panel_flutter/src/features/admin_v21/ai_write_confirmation_dialog.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  testWidgets(
      'AiWriteConfirmationDialog loads preview proof, shows readable details, and confirms cleanly',
      (tester) async {
    Map<String, dynamic>? confirmedPreview;
    final initial = <String, dynamic>{
      'id': '12345678-aaaa-bbbb-cccc-1234567890ab',
      'actionId': 'dish.aiProfile.batchSet',
      'version': 1,
      'arguments': {
        'reason': '批量初始化门店烧烤菜品配餐画像',
        'profiles': [
          {
            'dishId': 114,
            'dishName': '油边王',
            'nonSpicyAvailable': true,
            'spiceOptions': ['不辣', '微辣', '中辣'],
            'verifiedAllergens': ['芝麻'],
            'isSuitableFitness': false,
            'caloriesKcal': 280,
            'proteinG': 22,
            'fatG': 18,
            'edibleWeightG': 110,
          },
        ],
      },
    };

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: Builder(
            builder: (ctx) => ElevatedButton(
              onPressed: () {
                showDialog<void>(
                  context: ctx,
                  builder: (_) => AiWriteConfirmationDialog(
                    initialProposal: initial,
                    storeLabel: '老肥家烧烤(大鹏路店)',
                    actionLabel: '批量更新菜品配餐画像',
                    risk: 'LOW',
                    onLoadPreview: (id) async => {
                      ...initial,
                      'confirmationDigest': 'a' * 64,
                      'confirmationProof': 'signed-session-proof-jwt',
                    },
                    onConfirm: (preview) async {
                      confirmedPreview = preview;
                      return {...preview, 'status': 'EXECUTED'};
                    },
                    onReject: (preview) async =>
                        {...preview, 'status': 'REJECTED'},
                  ),
                );
              },
              child: const Text('OPEN'),
            ),
          ),
        ),
      ),
    );

    await tester.tap(find.text('OPEN'));
    await tester.pumpAndSettle();

    expect(find.textContaining('确认写入操作 · 批量更新菜品配餐画像'), findsOneWidget);
    expect(find.textContaining('以下数据变更目前尚未写入数据库'), findsOneWidget);
    expect(find.textContaining('油边王 (#114)'), findsOneWidget);
    expect(find.text('确认写入数据库'), findsOneWidget);

    await tester.tap(find.byKey(const Key('ai-write-confirm-submit-btn')));
    await tester.pumpAndSettle();

    expect(confirmedPreview, isNotNull);
    expect(confirmedPreview!['confirmationProof'], 'signed-session-proof-jwt');
    expect(confirmedPreview!['confirmationDigest'], 'a' * 64);
  });
}
