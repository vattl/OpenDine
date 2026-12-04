import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:open_filex/open_filex.dart';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

/// AI 聊天区域中展示的多格式文件附件模型（支持 Excel / CSV / PDF / JSON / Markdown / 图片等）。
class AiFileAttachment {
  const AiFileAttachment({
    required this.fileName,
    required this.filePath,
    required this.extension,
    required this.sizeBytes,
    this.subtitle,
  });

  final String fileName;
  final String filePath;
  final String extension;
  final int sizeBytes;
  final String? subtitle;

  String get formatBadge => extension.replaceFirst('.', '').toUpperCase();

  String get formattedSize {
    if (sizeBytes < 1024) return '$sizeBytes B';
    if (sizeBytes < 1024 * 1024) {
      return '${(sizeBytes / 1024).toStringAsFixed(1)} KB';
    }
    return '${(sizeBytes / (1024 * 1024)).toStringAsFixed(2)} MB';
  }
}

/// 统一结构化表格数据模型（可由服务端 `readResult` 或 Markdown 表格提取，并一键导出为 `.xlsx` / `.csv`）。
class AiTableData {
  const AiTableData({
    required this.title,
    required this.headers,
    required this.rows,
    this.numericColumns = const <int>{},
    this.subtitle,
  });

  final String title;
  final List<String> headers;
  final List<List<String>> rows;
  final Set<int> numericColumns;
  final String? subtitle;

  bool get isEmpty => headers.isEmpty || rows.isEmpty;
}

class AiFileExporter {
  static Future<Directory> _exportDir() async {
    Directory base;
    try {
      base = await getApplicationDocumentsDirectory();
    } catch (_) {
      base = Directory.systemTemp;
    }
    final dir = Directory(p.join(base.path, 'OpenDine_AI_Exports'));
    if (!await dir.exists()) {
      await dir.create(recursive: true);
    }
    return dir;
  }

  static String _safeBaseName(String raw) {
    final cleaned = raw
        .replaceAll(RegExp(r'[\\/:*?"<>|\r\n]+'), '_')
        .replaceAll(RegExp(r'\s+'), '_')
        .replaceAll(RegExp(r'_+'), '_')
        .trim();
    if (cleaned.isEmpty) return 'opendine_ai_export';
    return cleaned.length > 42 ? cleaned.substring(0, 42) : cleaned;
  }

  static String _timestamp() {
    final now = DateTime.now();
    String two(int v) => v.toString().padLeft(2, '0');
    return '${now.year}${two(now.month)}${two(now.day)}_${two(now.hour)}${two(now.minute)}${two(now.second)}';
  }

  /// 生成标准 OOXML `.xlsx` 文件（微软 Excel / WPS 原生直接打开，含加粗表头样式与自动列宽）。
  static Future<AiFileAttachment> exportTableToXlsx(AiTableData table) async {
    final dir = await _exportDir();
    final fileName = '${_safeBaseName(table.title)}_${_timestamp()}.xlsx';
    final filePath = p.join(dir.path, fileName);
    final bytes = buildXlsxBytes(
      sheetName: table.title,
      headers: table.headers,
      rows: table.rows,
      numericColumns: table.numericColumns,
    );
    final file = File(filePath);
    await file.writeAsBytes(bytes, flush: true);
    return AiFileAttachment(
      fileName: fileName,
      filePath: filePath,
      extension: '.xlsx',
      sizeBytes: bytes.length,
      subtitle: 'Excel 工作簿 · ${table.rows.length} 行 × ${table.headers.length} 列',
    );
  }

  /// 生成 UTF-8 BOM `.csv` 文件（Excel 直接打开中文不乱码）。
  static Future<AiFileAttachment> exportTableToCsv(AiTableData table) async {
    final dir = await _exportDir();
    final fileName = '${_safeBaseName(table.title)}_${_timestamp()}.csv';
    final filePath = p.join(dir.path, fileName);
    final sb = StringBuffer('\uFEFF');
    sb.writeln(table.headers.map(_csvEscape).join(','));
    for (final row in table.rows) {
      sb.writeln(row.map(_csvEscape).join(','));
    }
    final bytes = utf8.encode(sb.toString());
    final file = File(filePath);
    await file.writeAsBytes(bytes, flush: true);
    return AiFileAttachment(
      fileName: fileName,
      filePath: filePath,
      extension: '.csv',
      sizeBytes: bytes.length,
      subtitle: 'CSV 表格 · ${table.rows.length} 行（UTF-8 BOM）',
    );
  }

  static Future<AiFileAttachment> exportJsonFile({
    required String title,
    required Object data,
  }) async {
    final dir = await _exportDir();
    final fileName = '${_safeBaseName(title)}_${_timestamp()}.json';
    final filePath = p.join(dir.path, fileName);
    final content = const JsonEncoder.withIndent('  ').convert(data);
    final bytes = utf8.encode(content);
    await File(filePath).writeAsBytes(bytes, flush: true);
    return AiFileAttachment(
      fileName: fileName,
      filePath: filePath,
      extension: '.json',
      sizeBytes: bytes.length,
      subtitle: '结构化 JSON 数据',
    );
  }

  static Future<AiFileAttachment> exportMarkdownFile({
    required String title,
    required String content,
  }) async {
    final dir = await _exportDir();
    final fileName = '${_safeBaseName(title)}_${_timestamp()}.md';
    final filePath = p.join(dir.path, fileName);
    final bytes = utf8.encode(content);
    await File(filePath).writeAsBytes(bytes, flush: true);
    return AiFileAttachment(
      fileName: fileName,
      filePath: filePath,
      extension: '.md',
      sizeBytes: bytes.length,
      subtitle: 'Markdown 经营报告',
    );
  }

  /// 调用系统默认应用打开文件（Windows 下自动调用 Excel / WPS / 浏览器 / PDF 阅读器）。
  static Future<String?> openFile(String filePath) async {
    final res = await OpenFilex.open(filePath);
    if (res.type == ResultType.done) return null;
    return res.message.isNotEmpty ? res.message : '无法打开文件：$filePath';
  }

  /// 在系统资源管理器中定位并选中文件。
  static Future<void> revealInFolder(String filePath) async {
    try {
      if (Platform.isWindows) {
        await Process.run('explorer.exe', ['/select,', filePath]);
      } else if (Platform.isMacOS) {
        await Process.run('open', ['-R', filePath]);
      } else {
        await Process.run('xdg-open', [p.dirname(filePath)]);
      }
    } catch (_) {}
  }

  /// 从后端 `readResult` 自动提取标准表格数据，用于聊天卡片渲染与一键导出 Excel/CSV。
  static AiTableData? extractTableFromReadResult(
    String actionId,
    Map<String, dynamic>? data,
  ) {
    if (data == null || data.isEmpty) return null;

    if (actionId == 'report.topDishes.read') {
      final rawItems = data['items'];
      if (rawItems is List && rawItems.isNotEmpty) {
        final rows = <List<String>>[];
        for (var i = 0; i < rawItems.length; i++) {
          final item = rawItems[i];
          if (item is! Map) continue;
          rows.add([
            '${i + 1}',
            '${item['dishName'] ?? item['name'] ?? '-'}',
            '${item['netQty'] ?? 0}',
            _fmtMoney(item['salesTotal']),
          ]);
        }
        final period = _periodLabel(data['fromDate'], data['toDate']);
        return AiTableData(
          title: '菜品销量排行_$period',
          subtitle: period,
          headers: const ['排名', '菜品名称', '净销量(份)', '销售额(元)'],
          rows: rows,
          numericColumns: const {0, 2, 3},
        );
      }
    }

    if (actionId == 'order.recent.read') {
      final rawOrders = data['orders'];
      if (rawOrders is List && rawOrders.isNotEmpty) {
        final rows = <List<String>>[];
        for (final item in rawOrders) {
          if (item is! Map) continue;
          final sett = _toDouble(item['settAmount']);
          final ref = _toDouble(item['refundAmount']);
          final net = (sett - ref).clamp(0.0, double.infinity);
          rows.add([
            '${item['orderNo'] ?? '-'}',
            '${item['tableNumber'] ?? '-'}',
            net.toStringAsFixed(2),
            ref > 0 ? ref.toStringAsFixed(2) : '0.00',
            _shortTime('${item['bizTime'] ?? ''}'),
          ]);
        }
        final period = _periodLabel(data['fromDate'], data['toDate']);
        final prefix = data['refundOnly'] == true ? '退款订单' : '门店订单明细';
        return AiTableData(
          title: '${prefix}_$period',
          subtitle: '$period · 共 ${rows.length} 笔',
          headers: const ['订单号', '桌号', '实收净额(元)', '已退(元)', '时间'],
          rows: rows,
          numericColumns: const {2, 3},
        );
      }
    }

    if (actionId == 'dish.catalog.search') {
      final rawItems = data['items'];
      if (rawItems is List && rawItems.isNotEmpty) {
        final rows = <List<String>>[];
        for (final item in rawItems) {
          if (item is! Map) continue;
          final stock = _toInt(item['stock']);
          rows.add([
            '#${item['dishId'] ?? '-'}',
            '${item['name'] ?? '-'}',
            _fmtMoney(item['priceYuan']),
            stock < 0 ? '不限' : '$stock',
            item['onSale'] == true ? '在售' : '停售',
          ]);
        }
        return AiTableData(
          title: '门店菜品目录',
          subtitle: '共 ${rows.length} 个菜品',
          headers: const ['菜品ID', '菜品名称', '售价(元)', '库存', '状态'],
          rows: rows,
          numericColumns: const {2, 3},
        );
      }
    }

    if (actionId == 'inventory.stock.read') {
      final rawMaterials = data['materials'];
      if (rawMaterials is List && rawMaterials.isNotEmpty) {
        final rows = <List<String>>[];
        for (final item in rawMaterials) {
          if (item is! Map) continue;
          final stock = _toDouble(item['stockQty']);
          final minStock = _toDouble(item['minStockQty']);
          rows.add([
            '#${item['materialId'] ?? '-'}',
            '${item['name'] ?? '-'}',
            '${item['stockQty'] ?? 0} ${item['unit'] ?? ''}'.trim(),
            '${item['minStockQty'] ?? 0}',
            stock <= minStock ? '低库存预警' : '正常',
          ]);
        }
        return AiTableData(
          title: '门店原料库存清单',
          subtitle: '共 ${rows.length} 项原料',
          headers: const ['编号', '原料名称', '当前库存', '预警线', '状态'],
          rows: rows,
          numericColumns: const {2, 3},
        );
      }
    }

    if (actionId == 'report.overview.read') {
      final period = _periodLabel(data['fromDate'], data['toDate']);
      final rows = <List<String>>[
        ['有效成交单数', '${data['orderCount'] ?? 0}', '单'],
        ['实收净额（扣除退款）', _fmtMoney(data['netSalesYuan']), '元'],
        ['折后实收总额', _fmtMoney(data['grossSalesYuan']), '元'],
        ['累计退款金额', _fmtMoney(data['refundYuan']), '元'],
        ['累计优惠让利', _fmtMoney(data['discountYuan']), '元'],
        ['客单价', _fmtMoney(data['avgTicketYuan']), '元'],
        if ((_toInt(data['spanDays'])) > 1)
          ['日均实收（${data['spanDays']}天）', _fmtMoney(data['dailyAvgSalesYuan']), '元'],
      ];
      final channels = data['channels'];
      if (channels is Map) {
        final mapLabels = const <String, String>{
          'wechatYuan': '微信渠道实收',
          'alipayYuan': '支付宝渠道实收',
          'balanceYuan': '会员余额实收',
          'cashYuan': '现金实收',
          'giftYuan': '赠金/券抵扣',
        };
        for (final e in mapLabels.entries) {
          final v = _toDouble(channels[e.key]);
          if (v > 0) {
            rows.add([e.value, v.toStringAsFixed(2), '元']);
          }
        }
      }
      return AiTableData(
        title: '营业概览_$period',
        subtitle: '$period · 切日 ${data['settleTime'] ?? '--'}',
        headers: const ['经营指标', '数值', '单位'],
        rows: rows,
        numericColumns: const {1},
      );
    }

    if (actionId == 'daily.close.read') {
      final day = '${data['statDate'] ?? '最近营业日'}';
      final rows = <List<String>>[
        ['营业日', day],
        ['日结状态', '${data['closeState'] ?? '-'}'],
        ['快照编号', '${data['snapshotNo'] ?? '-'}'],
        ['有效订单数', '${data['orderCount'] ?? 0} 单'],
        ['实收净额', '¥${_fmtMoney(data['netSalesYuan'])}'],
        ['财务交叉核验', data['allChecksPassed'] == true ? '5 项全部通过（平账）' : '存在核验异常'],
        ['渠道-订单差额', '¥${_fmtMoney(data['channelVsNetSalesDiffYuan'])}'],
        ['孤立支付流水', '¥${_fmtMoney(data['unlinkedPaymentNetYuan'])}'],
      ];
      return AiTableData(
        title: '日结核查_$day',
        subtitle: day,
        headers: const ['核查项', '结果'],
        rows: rows,
      );
    }

    return null;
  }

  /// 从 Markdown 文本中提取所有 `| A | B |` 表格。
  static List<AiTableData> extractMarkdownTables(String text, {String defaultTitle = 'AI 数据表'}) {
    final lines = text.split('\n');
    final tables = <AiTableData>[];
    var i = 0;
    while (i < lines.length) {
      final line = lines[i].trim();
      if (_isPipeRow(line) &&
          i + 1 < lines.length &&
          _isSeparatorRow(lines[i + 1].trim())) {
        final headers = _splitPipeRow(line);
        final rows = <List<String>>[];
        i += 2;
        while (i < lines.length && _isPipeRow(lines[i].trim())) {
          final cells = _splitPipeRow(lines[i].trim());
          if (cells.isNotEmpty) {
            while (cells.length < headers.length) {
              cells.add('');
            }
            rows.add(cells.take(headers.length).toList(growable: false));
          }
          i++;
        }
        if (headers.isNotEmpty && rows.isNotEmpty) {
          final numCols = <int>{};
          for (var c = 0; c < headers.length; c++) {
            final allNum = rows.every((r) {
              final v = r[c].replaceAll(RegExp(r'[¥￥,%+\-\s]'), '');
              return v.isNotEmpty && double.tryParse(v) != null;
            });
            if (allNum) numCols.add(c);
          }
          tables.add(AiTableData(
            title: tables.isEmpty ? defaultTitle : '${defaultTitle}_${tables.length + 1}',
            headers: headers,
            rows: rows,
            numericColumns: numCols,
          ));
        }
      } else {
        i++;
      }
    }
    return tables;
  }

  static bool _isPipeRow(String line) =>
      line.contains('|') && line.replaceAll('|', '').trim().isNotEmpty;

  static bool _isSeparatorRow(String line) {
    if (!line.contains('|') || !line.contains('-')) return false;
    final stripped = line.replaceAll(RegExp(r'[\|\-:\s]'), '');
    return stripped.isEmpty;
  }

  static List<String> _splitPipeRow(String line) {
    var s = line.trim();
    if (s.startsWith('|')) s = s.substring(1);
    if (s.endsWith('|')) s = s.substring(0, s.length - 1);
    return s.split('|').map((c) => c.trim()).toList();
  }

  static String _csvEscape(String value) {
    if (value.contains(',') || value.contains('"') || value.contains('\n')) {
      return '"${value.replaceAll('"', '""')}"';
    }
    return value;
  }

  static String _periodLabel(Object? from, Object? to) {
    final f = '${from ?? ''}'.trim();
    final t = '${to ?? ''}'.trim();
    if (f.isEmpty && t.isEmpty) return '当前';
    if (f == t || t.isEmpty) return f;
    return '${f}_至_$t';
  }

  static String _shortTime(String raw) {
    if (raw.length >= 16) return raw.substring(5, 16).replaceFirst('T', ' ');
    return raw;
  }

  static double _toDouble(Object? v) {
    if (v is num) return v.toDouble();
    return double.tryParse('${v ?? ''}'.trim()) ?? 0.0;
  }

  static int _toInt(Object? v) {
    if (v is num) return v.toInt();
    return int.tryParse('${v ?? ''}'.trim()) ?? 0;
  }

  static String _fmtMoney(Object? v) => _toDouble(v).toStringAsFixed(2);

  // ==================== Pure-Dart OOXML (.xlsx) Generator ====================

  static Uint8List buildXlsxBytes({
    required String sheetName,
    required List<String> headers,
    required List<List<String>> rows,
    Set<int> numericColumns = const <int>{},
  }) {
    final safeSheet = sheetName
        .replaceAll(RegExp(r'[\\/*?:\[\]]'), ' ')
        .trim();
    final finalSheetName = safeSheet.isEmpty
        ? 'Sheet1'
        : (safeSheet.length > 28 ? safeSheet.substring(0, 28) : safeSheet);

    final colWidths = List<double>.generate(headers.length, (c) {
      var maxLen = _displayWidth(headers[c]);
      for (final row in rows) {
        if (c < row.length) {
          final w = _displayWidth(row[c]);
          if (w > maxLen) maxLen = w;
        }
      }
      return (maxLen + 4).clamp(10, 44).toDouble();
    });

    final sheetXml = StringBuffer()
      ..write('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>')
      ..write('<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">')
      ..write('<cols>');
    for (var c = 0; c < colWidths.length; c++) {
      sheetXml.write(
        '<col min="${c + 1}" max="${c + 1}" width="${colWidths[c].toStringAsFixed(1)}" customWidth="1"/>',
      );
    }
    sheetXml.write('</cols><sheetData>');

    // Header Row (Row 1, style 1 = bold tinted header)
    sheetXml.write('<row r="1" ht="22" customHeight="1">');
    for (var c = 0; c < headers.length; c++) {
      final ref = '${_colLetter(c)}1';
      sheetXml.write('<c r="$ref" s="1" t="inlineStr"><is><t>${_xmlEscape(headers[c])}</t></is></c>');
    }
    sheetXml.write('</row>');

    // Data Rows
    for (var r = 0; r < rows.length; r++) {
      final rowIdx = r + 2;
      final row = rows[r];
      sheetXml.write('<row r="$rowIdx">');
      for (var c = 0; c < headers.length; c++) {
        final raw = c < row.length ? row[c] : '';
        final ref = '${_colLetter(c)}$rowIdx';
        final parsedNum = numericColumns.contains(c)
            ? double.tryParse(raw.replaceAll(',', '').trim())
            : null;
        if (parsedNum != null && parsedNum.isFinite) {
          sheetXml.write('<c r="$ref" s="2"><v>$parsedNum</v></c>');
        } else {
          sheetXml.write('<c r="$ref" s="2" t="inlineStr"><is><t>${_xmlEscape(raw)}</t></is></c>');
        }
      }
      sheetXml.write('</row>');
    }
    sheetXml.write('</sheetData></worksheet>');

    const contentTypesXml =
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
        '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
        '<Default Extension="xml" ContentType="application/xml"/>'
        '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>'
        '<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>'
        '<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>'
        '</Types>';

    const rootRelsXml =
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
        '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>'
        '</Relationships>';

    final workbookXml =
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" '
        'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">'
        '<sheets><sheet name="${_xmlEscape(finalSheetName)}" sheetId="1" r:id="rId1"/></sheets>'
        '</workbook>';

    const workbookRelsXml =
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
        '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>'
        '<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>'
        '</Relationships>';

    const stylesXml =
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">'
        '<fonts count="2">'
        '<font><sz val="11"/><name val="Microsoft YaHei"/></font>'
        '<font><b/><sz val="11"/><color rgb="FF1E293B"/><name val="Microsoft YaHei"/></font>'
        '</fonts>'
        '<fills count="3">'
        '<fill><patternFill patternType="none"/></fill>'
        '<fill><patternFill patternType="gray125"/></fill>'
        '<fill><patternFill patternType="solid"><fgColor rgb="FFEAF1FB"/></patternFill></fill>'
        '</fills>'
        '<borders count="2">'
        '<border><left/><right/><top/><bottom/><diagonal/></border>'
        '<border>'
        '<left style="thin"><color rgb="FFD8E1EC"/></left>'
        '<right style="thin"><color rgb="FFD8E1EC"/></right>'
        '<top style="thin"><color rgb="FFD8E1EC"/></top>'
        '<bottom style="thin"><color rgb="FFD8E1EC"/></bottom>'
        '<diagonal/>'
        '</border>'
        '</borders>'
        '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>'
        '<cellXfs count="3">'
        '<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>'
        '<xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center"/></xf>'
        '<xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment vertical="center"/></xf>'
        '</cellXfs>'
        '</styleSheet>';

    return _buildZipArchive(<String, Uint8List>{
      '[Content_Types].xml': Uint8List.fromList(utf8.encode(contentTypesXml)),
      '_rels/.rels': Uint8List.fromList(utf8.encode(rootRelsXml)),
      'xl/workbook.xml': Uint8List.fromList(utf8.encode(workbookXml)),
      'xl/_rels/workbook.xml.rels': Uint8List.fromList(utf8.encode(workbookRelsXml)),
      'xl/styles.xml': Uint8List.fromList(utf8.encode(stylesXml)),
      'xl/worksheets/sheet1.xml': Uint8List.fromList(utf8.encode(sheetXml.toString())),
    });
  }

  static String _colLetter(int idx) {
    var n = idx;
    var out = '';
    while (n >= 0) {
      out = String.fromCharCode(65 + (n % 26)) + out;
      n = (n ~/ 26) - 1;
    }
    return out;
  }

  static int _displayWidth(String s) {
    var w = 0;
    for (final rune in s.runes) {
      w += rune > 127 ? 2 : 1;
    }
    return w;
  }

  static String _xmlEscape(String s) => s
      .replaceAll('&', '&amp;')
      .replaceAll('<', '&lt;')
      .replaceAll('>', '&gt;')
      .replaceAll('"', '&quot;')
      .replaceAll("'", '&apos;');

  static Uint8List _buildZipArchive(Map<String, Uint8List> files) {
    final out = BytesBuilder(copy: false);
    final centralDir = BytesBuilder(copy: false);
    var offset = 0;
    var count = 0;

    for (final entry in files.entries) {
      final nameBytes = utf8.encode(entry.key);
      final data = entry.value;
      final crc = _crc32(data);

      // Local File Header (30 bytes + name)
      final lfh = ByteData(30);
      lfh.setUint32(0, 0x04034b50, Endian.little);
      lfh.setUint16(4, 20, Endian.little); // version needed
      lfh.setUint16(6, 0x0800, Endian.little); // UTF-8 flag
      lfh.setUint16(8, 0, Endian.little); // STORE
      lfh.setUint16(10, 0, Endian.little);
      lfh.setUint16(12, 0, Endian.little);
      lfh.setUint32(14, crc, Endian.little);
      lfh.setUint32(18, data.length, Endian.little);
      lfh.setUint32(22, data.length, Endian.little);
      lfh.setUint16(26, nameBytes.length, Endian.little);
      lfh.setUint16(28, 0, Endian.little);

      out.add(lfh.buffer.asUint8List());
      out.add(nameBytes);
      out.add(data);

      // Central Directory Header (46 bytes + name)
      final cdh = ByteData(46);
      cdh.setUint32(0, 0x02014b50, Endian.little);
      cdh.setUint16(4, 20, Endian.little);
      cdh.setUint16(6, 20, Endian.little);
      cdh.setUint16(8, 0x0800, Endian.little);
      cdh.setUint16(10, 0, Endian.little);
      cdh.setUint16(12, 0, Endian.little);
      cdh.setUint16(14, 0, Endian.little);
      cdh.setUint32(16, crc, Endian.little);
      cdh.setUint32(20, data.length, Endian.little);
      cdh.setUint32(24, data.length, Endian.little);
      cdh.setUint16(28, nameBytes.length, Endian.little);
      cdh.setUint16(30, 0, Endian.little);
      cdh.setUint16(32, 0, Endian.little);
      cdh.setUint16(34, 0, Endian.little);
      cdh.setUint16(36, 0, Endian.little);
      cdh.setUint32(38, 0, Endian.little);
      cdh.setUint32(42, offset, Endian.little);

      centralDir.add(cdh.buffer.asUint8List());
      centralDir.add(nameBytes);

      offset += 30 + nameBytes.length + data.length;
      count++;
    }

    final cdBytes = centralDir.takeBytes();
    out.add(cdBytes);

    // End of Central Directory (22 bytes)
    final eocd = ByteData(22);
    eocd.setUint32(0, 0x06054b50, Endian.little);
    eocd.setUint16(4, 0, Endian.little);
    eocd.setUint16(6, 0, Endian.little);
    eocd.setUint16(8, count, Endian.little);
    eocd.setUint16(10, count, Endian.little);
    eocd.setUint32(12, cdBytes.length, Endian.little);
    eocd.setUint32(16, offset, Endian.little);
    eocd.setUint16(20, 0, Endian.little);
    out.add(eocd.buffer.asUint8List());

    return out.takeBytes();
  }

  static final List<int> _crcTable = List<int>.generate(256, (n) {
    var c = n;
    for (var k = 0; k < 8; k++) {
      c = (c & 1) != 0 ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
    }
    return c;
  });

  static int _crc32(Uint8List bytes) {
    var c = 0xffffffff;
    for (var i = 0; i < bytes.length; i++) {
      c = _crcTable[(c ^ bytes[i]) & 0xff] ^ (c >>> 8);
    }
    return (c ^ 0xffffffff) & 0xffffffff;
  }
}
