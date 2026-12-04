import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';

import 'package:admin_panel_flutter/src/features/admin_v21/ai_file_exporter.dart';

void main() {
  test('buildXlsxBytes produces valid OOXML ZIP archive with Chinese sheet and data', () {
    final bytes = AiFileExporter.buildXlsxBytes(
      sheetName: '11月热销菜品',
      headers: const ['排名', '菜品名称', '净销量(份)', '销售额(元)'],
      rows: const [
        ['1', '招牌羊肉串', '320', '2240.00'],
        ['2', '秘制烤茄子', '150', '1800.50'],
      ],
      numericColumns: const {0, 2, 3},
    );

    // ZIP local file header signature PK\x03\x04
    expect(bytes.length, greaterThan(500));
    expect(bytes[0], 0x50);
    expect(bytes[1], 0x4B);
    expect(bytes[2], 0x03);
    expect(bytes[3], 0x04);

    // Contains all required OOXML entries & UTF-8 Chinese strings
    final decoded = utf8.decode(bytes, allowMalformed: true);
    expect(decoded, contains('[Content_Types].xml'));
    expect(decoded, contains('xl/workbook.xml'));
    expect(decoded, contains('xl/styles.xml'));
    expect(decoded, contains('xl/worksheets/sheet1.xml'));
    expect(decoded, contains('招牌羊肉串'));
    expect(decoded, contains('<v>2240.0</v>'));
  });

  test('extractMarkdownTables parses pipe tables and detects numeric columns', () {
    const md = '''
以下是11月与10月对比：
| 指标 | 10月 | 11月 |
| --- | --- | --- |
| 实收净额 | 50000.00 | 59822.00 |
| 有效单数 | 510 | 600 |
''';
    final tables = AiFileExporter.extractMarkdownTables(md);
    expect(tables.length, 1);
    expect(tables.first.headers, ['指标', '10月', '11月']);
    expect(tables.first.rows.length, 2);
    expect(tables.first.numericColumns, containsAll([1, 2]));
  });

  test('extractTableFromReadResult converts report.overview.read with channels', () {
    final tbl = AiFileExporter.extractTableFromReadResult('report.overview.read', {
      'fromDate': '2026-11-01',
      'toDate': '2026-11-30',
      'settleTime': '07:00',
      'spanDays': 30,
      'orderCount': 600,
      'netSalesYuan': 59822.0,
      'grossSalesYuan': 59965.0,
      'refundYuan': 143.0,
      'discountYuan': 193.3,
      'avgTicketYuan': 99.7,
      'dailyAvgSalesYuan': 1994.07,
      'channels': {'wechatYuan': 57000.0, 'alipayYuan': 1500.0},
    });
    expect(tbl, isNotNull);
    expect(tbl!.rows.any((r) => r[0].contains('实收净额') && r[1] == '59822.00'), isTrue);
    expect(tbl.rows.any((r) => r[0] == '微信渠道实收'), isTrue);
  });
}
