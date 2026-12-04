import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/features/pos/domain/pos_models.dart';
import 'package:pos_app/src/features/pos/presentation/pos_ordering_view.dart';
import 'package:pos_app/src/features/tables/domain/dining_table.dart';

void main() {
  final cases = <String, Size>{
    'desktop': const Size(1900, 1033),
    'tablet': const Size(1024, 768),
    'medium tablet': const Size(960, 768),
    'compact': const Size(390, 845),
  };
  for (final entry in cases.entries) {
    testWidgets('V10 cart ratio and +/- amounts at ${entry.key}', (
      tester,
    ) async {
      tester.view.physicalSize = entry.value;
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      const name = '招牌厚切五花肉';
      final price = switch (entry.key) {
        'tablet' => 123456.50,
        'compact' => 5.0,
        _ => 15.0,
      };
      String displayedPrice(int quantity) =>
          '¥${(price * quantity).toStringAsFixed(2)}';
      final workspace = PosWorkspace(
        table: DiningTable.fromJson({'number': '99', 'status': 0}),
        categories: const [],
        dishes: [
          PosDish(
            id: 1,
            name: name,
            categoryId: 1,
            price: price,
            unit: '份',
            stock: 99,
            onSale: true,
            soldOut: false,
            specGroups: [],
          ),
        ],
        currentOrder: null,
        paymentMethods: const [],
      );
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: PosOrderingView(
              workspace: workspace,
              tableNumber: '99',
              submitting: false,
              addingDishes: false,
              onBack: () {},
              onSubmit:
                  ({
                    required int diners,
                    required String remark,
                    required List<PosCartLine> lines,
                  }) async {
                    fail('Layout tests must not submit an order');
                  },
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text(name).first);
      await tester.pumpAndSettle();
      if (entry.key == 'compact') {
        for (var i = 0; i < 11; i++) {
          await tester.tap(find.text(name).first);
          await tester.pump();
        }
        await tester.tap(find.byIcon(Icons.shopping_bag_outlined));
        await tester.pumpAndSettle();
      }
      final panel = find.byKey(const Key('pos-cart-panel'));
      if (entry.key != 'compact') {
        expect(panel, findsOneWidget);
        final title = find.text('· 点单小票（1件）');
        final diners = find.byKey(const Key('pos-cart-diners-button'));
        final clear = find.byKey(const Key('clear-cart'));
        final back = find.byKey(const Key('pos-cart-back-button'));
        expect(
          tester.getRect(title).right,
          lessThan(tester.getRect(clear).left),
        );
        expect(
          tester.getRect(clear).right,
          lessThan(tester.getRect(back).left),
        );
        expect(
          tester.getRect(back).right,
          lessThan(tester.getRect(panel).right),
        );
        expect(tester.getRect(diners).top, greaterThan(tester.getRect(title).bottom));
        await tester.tap(diners);
        await tester.pumpAndSettle();
        expect(find.byKey(const Key('diners-dialog')), findsOneWidget);
        await tester.tap(find.byKey(const Key('diners-cancel')));
        await tester.pumpAndSettle();
        if (entry.key == 'medium tablet') {
          expect(tester.getSize(panel).width, inInclusiveRange(350, 380));
        }
      }
      final line = find.byKey(const Key('cart-row-1'));
      final strip = find.byKey(const Key('cart-quantity-1'));
      final row = tester.getRect(line);
      final controls = tester.getRect(strip);
      expect(controls.width, greaterThan(150));
      expect(controls.height, greaterThanOrEqualTo(44));

      // 验证外部调节器独立置于菜品行列表下方且不显示选中菜名
      final extBar = find.byKey(const Key('cart-external-quantity-bar'));
      expect(extBar, findsOneWidget);
      expect(
        tester.getRect(extBar).top,
        greaterThanOrEqualTo(row.bottom - 1.0),
      );
      expect(find.byKey(const Key('cart-selected-dish-name')), findsNothing);

      final increase = find.byKey(const Key('cart-quantity-increase-1'));
      final decrease = find.byKey(const Key('cart-quantity-decrease-1'));
      final feedback = find.byKey(
        const Key('cart-quantity-increase-feedback-1'),
      );
      final add = tester.getRect(increase);
      final remove = tester.getRect(decrease);

      // 验证菜品行结构：左边菜名、中间小计金额、右边数量
      final title = find.descendant(of: line, matching: find.text(name));
      final subtotal = find.descendant(
        of: line,
        matching: find.byKey(const Key('cart-row-subtotal-1')),
      );
      final rowQuantity = find.descendant(
        of: line,
        matching: find.byKey(const Key('cart-row-quantity-1')),
      );
      expect(title, findsOneWidget);
      expect(subtotal, findsOneWidget);
      expect(rowQuantity, findsOneWidget);
      expect(
        tester.getRect(title).left,
        lessThan(tester.getRect(subtotal).left),
      );
      expect(
        tester.getRect(subtotal).right,
        lessThanOrEqualTo(tester.getRect(rowQuantity).left),
      );

      final paragraph = tester.renderObject<RenderParagraph>(title);
      final boxes = paragraph.getBoxesForSelection(
        const TextSelection(baseOffset: 0, extentOffset: 7),
      );
      expect(boxes.map((box) => box.top).toSet(), hasLength(1));
      expect(add.height, greaterThanOrEqualTo(44));
      expect(remove.height, greaterThanOrEqualTo(44));
      expect(add.width, greaterThanOrEqualTo(60));
      expect(remove.width, greaterThanOrEqualTo(60));
      expect(remove.right, lessThan(add.left));
      final tap = await tester.startGesture(Offset(add.center.dx, add.top + 3));
      await tester.pump(const Duration(milliseconds: 120));
      final pressed = tester.widget<ColoredBox>(feedback);
      expect(pressed.color, isNot(Colors.transparent));
      await tap.cancel();
      await tester.pump();
      final neutral = tester.widget<ColoredBox>(feedback);
      expect(neutral.color, Colors.transparent);
      if (entry.key == 'compact') {
        final qty = find.descendant(of: strip, matching: find.text('12'));
        expect(qty, findsOneWidget);
        expect(tester.getRect(qty).left, greaterThanOrEqualTo(remove.right));
        expect(tester.getRect(qty).right, lessThanOrEqualTo(add.left));
        expect(tester.widget<Text>(subtotal).data, displayedPrice(12));
        expect(tester.takeException(), isNull);
        return;
      }
      expect(tester.widget<Text>(subtotal).data, displayedPrice(1));
      for (var i = 0; i < 11; i++) {
        await tester.tapAt(Offset(add.center.dx, add.bottom - 3));
        await tester.pump();
      }
      final qty = find.descendant(of: strip, matching: find.text('12'));
      expect(qty, findsOneWidget);
      expect(tester.getRect(qty).left, greaterThanOrEqualTo(remove.right));
      expect(tester.getRect(qty).right, lessThanOrEqualTo(add.left));
      expect(tester.widget<Text>(subtotal).data, displayedPrice(12));
      await tester.tapAt(Offset(remove.center.dx, remove.bottom - 3));
      await tester.pumpAndSettle();
      expect(
        find.descendant(of: strip, matching: find.text('11')),
        findsOneWidget,
      );
      expect(tester.widget<Text>(subtotal).data, displayedPrice(11));
      expect(tester.takeException(), isNull);
    });
  }
}
