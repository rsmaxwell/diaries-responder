package com.rsmaxwell.diaries.responder.migration.migration0028;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict RFC-4180 CSV reader: embedded CR/LF and doubled quotes are supported. */
public final class RfcCsv {
    private RfcCsv() { }

    public static List<Map<String, String>> read(Path path, List<String> expectedHeader) throws Exception {
        String data = Files.readString(path, StandardCharsets.UTF_8);
        if (data.startsWith("\uFEFF")) data = data.substring(1);
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuote = false, endedQuote = false, fieldStarted = false;
        for (int pos = 0; pos < data.length(); pos++) {
            char c = data.charAt(pos);
            if (inQuote) {
                if (c == '"') {
                    if (pos + 1 < data.length() && data.charAt(pos + 1) == '"') {
                        field.append('"'); pos++;
                    } else { inQuote = false; endedQuote = true; }
                } else field.append(c);
            } else if (c == ',') {
                row.add(field.toString()); field.setLength(0); fieldStarted = false; endedQuote = false;
            } else if (c == '\r' || c == '\n') {
                row.add(field.toString()); field.setLength(0); fieldStarted = false; endedQuote = false;
                rows.add(row); row = new ArrayList<>();
                if (c == '\r' && pos + 1 < data.length() && data.charAt(pos + 1) == '\n') pos++;
            } else if (c == '"' && !fieldStarted && field.length() == 0 && !endedQuote) {
                inQuote = true; fieldStarted = true;
            } else {
                if (c == '"' || endedQuote) throw new IllegalArgumentException("Malformed CSV quote in " + path.getFileName());
                field.append(c); fieldStarted = true;
            }
        }
        if (inQuote) throw new IllegalArgumentException("Unterminated quoted CSV field");
        if (!row.isEmpty() || field.length() != 0 || endedQuote || fieldStarted) {
            row.add(field.toString()); rows.add(row);
        }
        if (rows.isEmpty()) throw new IllegalArgumentException("Empty CSV: " + path);
        List<String> header = rows.remove(0);
        if (!header.equals(expectedHeader) || new HashSet<>(header).size() != header.size())
            throw new IllegalArgumentException("Unexpected CSV schema/header in " + path.getFileName());
        List<Map<String, String>> result = new ArrayList<>();
        for (List<String> values : rows) {
            if (values.size() != header.size()) throw new IllegalArgumentException("Wrong CSV column count in " + path.getFileName());
            Map<String, String> item = new LinkedHashMap<>();
            for (int index = 0; index < header.size(); index++) item.put(header.get(index), values.get(index));
            result.add(Map.copyOf(item));
        }
        return List.copyOf(result);
    }
}
