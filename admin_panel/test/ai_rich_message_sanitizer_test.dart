import 'package:admin_panel_flutter/src/features/admin_v21/ai_rich_message_view.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('sanitizeDisplayText unwraps JSON envelope, code fences, and English ids', () {
    const leaked =
        r'{"status":"ANSWER","reply":"## 今日采购预算\n\n| 指标 | 数值 |\n|---|---|\n| **今日预计营业额** | **约 ¥2,006.99** |\n\n```json\n{\"raw\":1}\n```\n已调用 `skill.load.read` 加载 `inventory-demand-planning`，并检查 materialId 和 warehouseId。"}';
    final cleaned = AiRichMessageView.sanitizeDisplayText(leaked);
    expect(cleaned.contains('"status"'), isFalse);
    expect(cleaned.contains('```'), isFalse);
    expect(cleaned.contains('`'), isFalse);
    expect(cleaned.contains('skill.load.read'), isFalse);
    expect(cleaned.contains('inventory-demand-planning'), isFalse);
    expect(cleaned.contains('materialId'), isFalse);
    expect(cleaned.contains('warehouseId'), isFalse);
    expect(cleaned.contains('## 今日采购预算'), isTrue);
    expect(cleaned.contains('| **今日预计营业额** | **约 ¥2,006.99** |'), isTrue);
    expect(cleaned.contains('库存与需求预测指南'), isTrue);
    expect(cleaned.contains('原料编号'), isTrue);
    expect(cleaned.contains('仓库编号'), isTrue);
  });

  test('sanitizeDisplayText recovers truncated JSON reply with literal newlines', () {
    const truncated =
        r'{"status":"ANSWER","reply":"### 一、今日结论\n- 预算控制上限 ¥700';
    final cleaned = AiRichMessageView.sanitizeDisplayText(truncated);
    expect(cleaned, startsWith('### 一、今日结论\n- 预算控制上限 ¥700'));
  });
}
