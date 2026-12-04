package com.lanf.saas.analytics;

import com.lanf.common.ApiException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Strict XLSX order template. Raw compressed and expanded contents are bounded before POI opens them. */
final class SaasAnalyticsXlsx {
    private static final int MAX_ZIP_ENTRIES = 128;
    private static final int MAX_EXPANDED_BYTES = 12 * 1024 * 1024;
    private static final int MAX_ENTRY_BYTES = 6 * 1024 * 1024;
    private static final String[] HEADER = SaasAnalyticsCsv.HEADER.split(",");

    private SaasAnalyticsXlsx() {}

    static byte[] normalize(byte[] contents) {
        if (contents == null || contents.length > SaasAnalyticsCsv.MAX_BYTES) {
            throw tooLarge();
        }
        inspectPackage(contents);
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(contents))) {
            if (workbook.getNumberOfSheets() != 1 || workbook.isSheetHidden(0) || workbook.isSheetVeryHidden(0)) {
                throw invalid("Excel 文件须只包含一张可见工作表");
            }
            Sheet sheet = workbook.getSheetAt(0);
            Row header = sheet.getRow(0);
            if (header == null || header.getLastCellNum() != HEADER.length
                    || sheet.getLastRowNum() < 1 || sheet.getLastRowNum() > SaasAnalyticsCsv.MAX_ROWS) {
                throw invalid("Excel 表头须匹配模板，且须有 1 至 5000 条订单");
            }
            for (int i = 0; i < HEADER.length; i++) {
                if (!HEADER[i].equals(text(header.getCell(i)))) {
                    throw invalid("Excel 表头须匹配订单模板");
                }
            }

            StringBuilder csv = new StringBuilder(SaasAnalyticsCsv.HEADER).append('\n');
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null || row.getLastCellNum() > HEADER.length) {
                    throw invalidLine(i);
                }
                try {
                    csv.append(text(row.getCell(0))).append(',')
                            .append(OffsetDateTime.parse(text(row.getCell(1))).toInstant()).append(',')
                            .append(amount(row.getCell(2), false)).append(',')
                            .append(amount(row.getCell(3), false)).append(',')
                            .append(amount(row.getCell(4), true)).append('\n');
                } catch (IllegalArgumentException | DateTimeParseException e) {
                    throw invalidLine(i);
                }
                if (csv.length() > SaasAnalyticsCsv.MAX_BYTES) {
                    throw tooLarge();
                }
            }
            byte[] normalized = csv.toString().getBytes(StandardCharsets.UTF_8);
            if (normalized.length > SaasAnalyticsCsv.MAX_BYTES) {
                throw tooLarge();
            }
            return normalized;
        } catch (ApiException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw invalid("无法读取符合订单模板的 XLSX 文件");
        }
    }

    private static String text(Cell cell) {
        if (cell == null || cell.getCellType() != CellType.STRING) {
            throw new IllegalArgumentException("String cell required");
        }
        String value = cell.getStringCellValue();
        if (value.length() > 128 || value.indexOf(',') >= 0 || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid text cell");
        }
        return value;
    }

    private static String amount(Cell cell, boolean optional) {
        if (optional && (cell == null || cell.getCellType() == CellType.BLANK)) {
            return "";
        }
        if (cell != null && cell.getCellType() == CellType.NUMERIC) {
            double value = cell.getNumericCellValue();
            if (value >= 0 && value <= 999999999999L && value == Math.rint(value)) {
                return Long.toString((long) value);
            }
            throw new IllegalArgumentException("Integer fen required");
        }
        String value = text(cell);
        if (optional && value.isEmpty() || value.matches("[0-9]{1,12}")) {
            return value;
        }
        throw new IllegalArgumentException("Integer fen required");
    }

    private static void inspectPackage(byte[] contents) {
        Set<String> names = new HashSet<>();
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setXMLResolver((publicId, systemId, baseUri, namespace) -> {
            throw new XMLStreamException("External XML resource");
        });
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(contents))) {
            byte[] buffer = new byte[8192];
            int expanded = 0;
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (!names.add(name) || names.size() > MAX_ZIP_ENTRIES) {
                    throw tooLarge();
                }
                if (name.contains("..") || name.startsWith("/") || name.contains("\\") || name.contains("//")
                        || name.startsWith("xl/externallinks/") || name.startsWith("xl/embeddings/")
                        || name.startsWith("xl/macrosheets/") || name.startsWith("xl/querytables/")
                        || name.startsWith("xl/activex/") || name.contains("vbaproject") || name.equals("xl/connections.xml")) {
                    throw invalid("Excel 外部链接、嵌入对象和宏不可导入");
                }
                ByteArrayOutputStream xml = name.endsWith(".xml") || name.endsWith(".rels")
                        ? new ByteArrayOutputStream() : null;
                int length = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    expanded += count;
                    length += count;
                    if (length > MAX_ENTRY_BYTES || expanded > MAX_EXPANDED_BYTES) {
                        throw tooLarge();
                    }
                    if (xml != null) {
                        xml.write(buffer, 0, count);
                    }
                }
                if (xml != null) {
                    inspectXml(factory, xml.toByteArray());
                }
                input.closeEntry();
            }
            if (!names.contains("[content_types].xml") || !names.contains("xl/workbook.xml")) {
                throw invalid("仅支持 XLSX 工作簿");
            }
        } catch (IOException | XMLStreamException e) {
            throw invalid("XLSX 包结构或 XML 无效");
        }
    }

    private static void inspectXml(XMLInputFactory factory, byte[] xml) throws XMLStreamException {
        XMLStreamReader reader = factory.createXMLStreamReader(new ByteArrayInputStream(xml));
        try {
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.DTD || event == XMLStreamConstants.ENTITY_REFERENCE) {
                    throw new XMLStreamException("DTD or XML entity");
                }
                if (event == XMLStreamConstants.START_ELEMENT && "Relationship".equals(reader.getLocalName())) {
                    String target = reader.getAttributeValue(null, "Target");
                    if ("External".equalsIgnoreCase(reader.getAttributeValue(null, "TargetMode"))
                            || (target != null && (target.startsWith("//") || target.matches("[A-Za-z][A-Za-z0-9+.-]*:.*")))) {
                        throw invalid("Excel 外部链接不可导入");
                    }
                }
            }
        } finally {
            reader.close();
        }
    }

    private static ApiException invalidLine(int zeroBasedRow) {
        return invalid("第 " + (zeroBasedRow + 1) + " 行须使用文本订单号、带时区时间和整数分金额");
    }

    private static ApiException invalid(String message) {
        return new ApiException(400, "SAAS_INVALID_XLSX", message);
    }

    private static ApiException tooLarge() {
        return new ApiException(413, "SAAS_XLSX_TOO_LARGE", "XLSX 文件超过允许的大小或展开限制");
    }
}
