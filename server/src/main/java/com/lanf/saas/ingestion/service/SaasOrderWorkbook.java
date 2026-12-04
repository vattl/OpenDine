package com.lanf.saas.ingestion.service;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Reads a single values-only worksheet using the same columns and yuan amounts as CSV.
 * Archive checks and limits follow the stable SaaS workbook importer. */
public final class SaasOrderWorkbook {
    private static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_ROWS = 5000;
    private static final int MAX_COLUMNS = 64;
    private static final int MAX_ZIP_ENTRIES = 128;
    private static final int MAX_EXPANDED_BYTES = 12 * 1024 * 1024;
    private static final int MAX_ENTRY_BYTES = 6 * 1024 * 1024;
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private SaasOrderWorkbook() {}

    public static byte[] read(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (output.size() + count > MAX_BYTES) {
                throw tooLarge();
            }
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    static List<List<String>> rows(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw invalid("XLSX workbook is required");
        }
        if (bytes.length > MAX_BYTES) {
            throw tooLarge();
        }
        inspectPackage(bytes);
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            if (workbook.getNumberOfSheets() != 1 || workbook.isSheetHidden(0) || workbook.isSheetVeryHidden(0)) {
                throw invalid("XLSX requires one visible worksheet");
            }
            Sheet sheet = workbook.getSheetAt(0);
            Row header = sheet.getRow(0);
            if (header == null || header.getLastCellNum() < 1 || header.getLastCellNum() > MAX_COLUMNS
                    || sheet.getLastRowNum() < 1 || sheet.getLastRowNum() > MAX_ROWS) {
                throw invalid("XLSX requires a header, up to 64 columns and 1 to 5000 order rows");
            }
            List<List<String>> rows = new ArrayList<>();
            Map<String, Integer> columns = java.util.Collections.emptyMap();
            for (int i = 0; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row != null && row.getLastCellNum() > header.getLastCellNum()) {
                    throw invalid("XLSX row extends beyond header at row " + (i + 1));
                }
                List<String> cells = new ArrayList<>();
                for (int j = 0; j < header.getLastCellNum(); j++) {
                    Cell cell = row == null ? null : row.getCell(j);
                    if ((Integer.valueOf(j).equals(columns.get("order_no")) || Integer.valueOf(j).equals(columns.get("refund_id")))
                            && cell != null
                            && cell.getCellType() == CellType.NUMERIC) {
                        throw invalid("XLSX order numbers must be text at " + cell.getAddress());
                    }
                    cells.add(value(cell, i == 0, Integer.valueOf(j).equals(columns.get("business_date"))));
                }
                if (i == 0) {
                    columns = SaasImportService.resolveColumnIndexes(cells, null);
                }
                rows.add(cells);
            }
            return rows;
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw invalid("Invalid XLSX workbook");
        }
    }

    private static String value(Cell cell, boolean header, boolean day) {
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            return "";
        }
        if (cell.getCellType() == CellType.STRING) {
            return cell.getStringCellValue().trim();
        }
        if (!header && cell.getCellType() == CellType.NUMERIC) {
            if (DateUtil.isCellDateFormatted(cell)) {
                return day ? cell.getLocalDateTimeCellValue().toLocalDate().toString()
                        : DATE_TIME.format(cell.getLocalDateTimeCellValue());
            }
            return new BigDecimal(((XSSFCell) cell).getRawValue()).toString();
        }
        throw invalid("XLSX requires plain text, dates or numbers at " + cell.getAddress());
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

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException(message);
    }

    private static IllegalArgumentException tooLarge() {
        return invalid("XLSX exceeds file or expansion limits");
    }
}
