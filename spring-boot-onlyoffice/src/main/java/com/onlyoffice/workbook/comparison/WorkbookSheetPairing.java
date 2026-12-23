package com.onlyoffice.workbook.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDigest;

import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 先处理显式配对，再为剩余工作表保留同名匹配。@author WangYunL */
final class WorkbookSheetPairing {
    private static final int MAX_PAIRS = 80;
    private static final int MAX_NAME = 31;
    private final Map<String, String> manual;
    private final boolean selectedOnly;

    private WorkbookSheetPairing(Map<String, String> manual, boolean selectedOnly) {
        this.manual = manual;
        this.selectedOnly = selectedOnly;
    }

    static WorkbookSheetPairing read(JsonNode request, JsonNode selectedOnly) {
        Map<String, String> manual = new TreeMap<>();
        if (selectedOnly != null && !selectedOnly.isBoolean()) {
            throw invalid("工作表比较范围无效");
        }
        boolean restricted = selectedOnly != null && selectedOnly.booleanValue();
        if (request == null) {
            return create(manual, restricted);
        }
        if (!request.isArray() || request.size() > MAX_PAIRS) {
            throw invalid("工作表配对格式无效");
        }
        Set<String> revised = new HashSet<>(MAX_PAIRS);
        for (JsonNode pair : request) {
            String before = name(pair.path("original"));
            String after = name(pair.path("revised"));
            if (manual.putIfAbsent(before, after) != null || !revised.add(after)) {
                throw invalid("同一侧的工作表只能配对一次");
            }
        }
        return create(manual, restricted);
    }

    private static WorkbookSheetPairing create(Map<String, String> manual, boolean selectedOnly) {
        if (selectedOnly && manual.isEmpty()) {
            throw invalid("仅比较指定工作表时，请至少添加一组配对");
        }
        return new WorkbookSheetPairing(manual, selectedOnly);
    }

    boolean selectedOnly() {
        return selectedOnly;
    }

    boolean allowsSameWorkbook() {
        return selectedOnly && manual.entrySet().stream().noneMatch(pair -> pair.getKey().equals(pair.getValue()));
    }

    private static String name(JsonNode value) {
        if (!value.isTextual() || value.textValue().isEmpty() || value.textValue().length() > MAX_NAME) {
            throw invalid("工作表配对名称无效");
        }
        return value.textValue().toLowerCase(Locale.ROOT);
    }

    String revisionScope() {
        StringBuilder scope = new StringBuilder(selectedOnly ? "address:selected" : "address");
        manual.forEach((left, right) -> scope.append('\n').append(DocumentDigest.sha256(left))
            .append(':').append(DocumentDigest.sha256(right)));
        return scope.toString();
    }

    List<Entry> plan(Map<String, XSSFSheet> original, Map<String, XSSFSheet> revised) {
        Map<String, String> pairs = match(original, revised);
        Set<String> matched = new HashSet<>(pairs.values());
        Map<String, Integer> positions = new HashMap<>(MAX_PAIRS);
        for (String key : revised.keySet()) {
            if (matched.contains(key)) {
                positions.put(key, positions.size());
            }
        }
        List<Entry> result = new ArrayList<>(original.size() + revised.size());
        int position = 0;
        for (Map.Entry<String, XSSFSheet> item : original.entrySet()) {
            String target = pairs.get(item.getKey());
            if (target != null) {
                result.add(new Entry(item.getValue(), revised.get(target), position++, positions.get(target)));
            } else if (!selectedOnly) {
                result.add(new Entry(item.getValue(), null, -1, -1));
            }
        }
        for (Map.Entry<String, XSSFSheet> item : revised.entrySet()) {
            if (!selectedOnly && !matched.contains(item.getKey())) {
                result.add(new Entry(null, item.getValue(), -1, -1));
            }
        }
        return result;
    }

    private Map<String, String> match(Map<String, XSSFSheet> original, Map<String, XSSFSheet> revised) {
        Map<String, String> pairs = new LinkedHashMap<>(manual);
        Set<String> reserved = new HashSet<>(manual.values());
        for (Map.Entry<String, String> entry : manual.entrySet()) {
            if (!original.containsKey(entry.getKey()) || !revised.containsKey(entry.getValue())) {
                throw invalid("配对的工作表不存在，请重新选择");
            }
        }
        if (selectedOnly) {
            return pairs;
        }
        for (String key : original.keySet()) {
            if (!pairs.containsKey(key) && revised.containsKey(key) && !reserved.contains(key)) {
                pairs.put(key, key);
            }
        }
        return pairs;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    static final class Entry {
        final XSSFSheet original;
        final XSSFSheet revised;
        final int oldPosition;
        final int newPosition;

        private Entry(XSSFSheet original, XSSFSheet revised, int oldPosition, int newPosition) {
            this.original = original;
            this.revised = revised;
            this.oldPosition = oldPosition;
            this.newPosition = newPosition;
        }
    }
}
