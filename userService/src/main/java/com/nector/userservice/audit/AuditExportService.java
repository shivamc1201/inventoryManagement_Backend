package com.nector.userservice.audit;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** Builds CSV and Excel files of audit events. Text that a spreadsheet could run as a formula is defused. */
@Service
public class AuditExportService {

    static final int MAX_ROWS = 50_000;

    private static final String[] HEADERS = {"Timestamp (UTC)", "User", "Name", "Role", "Account type", "Action",
            "Module", "Event", "Entity", "Entity ID", "Description", "Comments", "IP address", "Status", "Severity",
            "Request ID"};
    private static final String[] KEYS = {"occurredAt", "actorUsername", "actorName", "actorRole", "actorType",
            "action", "module", "eventType", "entityType", "entityId", "description", "comments", "ip", "status",
            "severity", "requestId"};

    byte[] csv(List<Map<String, Object>> rows) {
        StringBuilder out = new StringBuilder("﻿");
        appendCsvRow(out, List.of(HEADERS));
        for (Map<String, Object> row : rows) {
            List<String> cells = new java.util.ArrayList<>();
            for (String key : KEYS) {
                cells.add(safe(row.get(key)));
            }
            appendCsvRow(out, cells);
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    byte[] xlsx(List<Map<String, Object>> rows) throws IOException {
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(200); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Audit log");
            Row header = sheet.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) {
                header.createCell(i).setCellValue(HEADERS[i]);
            }
            int index = 1;
            for (Map<String, Object> row : rows) {
                Row excelRow = sheet.createRow(index++);
                for (int i = 0; i < KEYS.length; i++) {
                    excelRow.createCell(i).setCellValue(safe(row.get(KEYS[i])));
                }
            }
            workbook.write(out);
            workbook.dispose();
            return out.toByteArray();
        }
    }

    /** A cell that starts with = + - @ is run as a formula by Excel; a leading apostrophe makes it plain text. */
    static String safe(Object value) {
        if (value == null) {
            return "";
        }
        String text = String.valueOf(value);
        if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
            return "'" + text;
        }
        return text;
    }

    private static void appendCsvRow(StringBuilder out, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            String cell = cells.get(i);
            out.append('"').append(cell.replace("\"", "\"\"")).append('"');
        }
        out.append("\r\n");
    }
}
