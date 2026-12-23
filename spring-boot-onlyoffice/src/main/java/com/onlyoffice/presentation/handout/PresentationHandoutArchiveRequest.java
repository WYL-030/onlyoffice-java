package com.onlyoffice.presentation.handout;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 校验批量范围和待随包交付的筛选清单。@author WangYunL */
final class PresentationHandoutArchiveRequest {
    private static final int MAX_FILES = 20;
    private static final int MAX_CSV_CHARS = 8 * 1024 * 1024;
    private static final int CSV_WIDTH = 12;
    private static final Pattern ID = Pattern.compile("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}");
    private static final Pattern FORMULA = Pattern.compile("^[\\s\\p{Z}\\uFEFF]*[=+@-]");
    /** 批量纸面设置复用单份讲义的参数校验。@author WangYunL */
    private static final String[] SHARED_SETTINGS = {"layout", "paper", "orientation", "slideOrder", "showSlideFrames",
        "showSlideNumbers", "headerText", "footerText", "showPageNumbers", "shortEdgeMm", "longEdgeMm", "margins"};
    final List<Item> items;
    final String checklist;

    private PresentationHandoutArchiveRequest(List<Item> items, String checklist) {
        this.items = items;
        this.checklist = checklist;
    }

    static PresentationHandoutArchiveRequest read(JsonNode request) {
        JsonNode files = request.path("files");
        if (!files.isArray() || files.isEmpty() || files.size() > MAX_FILES) {
            throw invalid("请选择 1 至 20 份有匹配问题的 PPTX");
        }
        List<Item> items = new ArrayList<>(files.size());
        ObjectNode settings = settings(request.path("options"));
        Set<String> seen = new HashSet<>(MAX_FILES);
        for (JsonNode options : files) {
            String id = options.path("id").asText();
            if (!ID.matcher(id).matches() || !seen.add(id)) {
                throw invalid("批量讲义包含无效或重复的文件标识");
            }
            if (!options.path("pages").isArray() || !options.has("expectedRevision")) {
                throw invalid("批量讲义需要问题页号和原稿版本");
            }
            ObjectNode layout = settings.deepCopy();
            layout.set("pages", options.path("pages"));
            layout.set("expectedRevision", options.path("expectedRevision"));
            layout.set("includeHidden", options.path("includeHidden"));
            items.add(new Item(id, PresentationHandoutRequest.read(layout)));
        }
        return new PresentationHandoutArchiveRequest(items, checklist(request.path("checklist")));
    }

    /** 统一归档纸面设置，缺省时继续沿用原版式。@author WangYunL */
    private static ObjectNode settings(JsonNode options) {
        if (!options.isMissingNode() && !options.isObject()) {
            throw invalid("归档讲义设置格式无效");
        }
        ObjectNode settings = JsonNodeFactory.instance.objectNode();
        settings.put("layout", "twoSlides");
        settings.put("paper", "a4");
        settings.put("orientation", "portrait");
        for (String key : SHARED_SETTINGS) {
            if (options.has(key)) {
                settings.set(key, options.get(key));
            }
        }
        return settings;
    }

    private static String checklist(JsonNode rows) {
        if (!rows.isArray() || rows.isEmpty()) {
            throw invalid("缺少批量检查清单");
        }
        StringBuilder csv = new StringBuilder("\uFEFF");
        for (JsonNode row : rows) {
            if (!row.isArray() || row.size() != CSV_WIDTH) {
                throw invalid("批量检查清单列数无效");
            }
            String[] cells = new String[CSV_WIDTH];
            for (int i = 0; i < cells.length; i++) {
                JsonNode cell = row.get(i);
                if (!cell.isTextual() && !cell.isIntegralNumber()) {
                    throw invalid("批量检查清单单元格无效");
                }
                cells[i] = cell.asText();
            }
            appendRow(csv, cells);
            if (csv.length() > MAX_CSV_CHARS) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "检查清单过大，请缩小筛选范围后分批导出");
            }
        }
        return csv.toString();
    }

    /** 服务端按字段转义，首字符可能被表格软件当作公式时保留为文本。@author WangYunL */
    static void appendRow(StringBuilder csv, String... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                csv.append(',');
            }
            String text = cells[i];
            csv.append('"');
            if (FORMULA.matcher(text).find()) {
                csv.append('\'');
            }
            csv.append(text.replace("\"", "\"\"")).append('"');
        }
        csv.append("\r\n");
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** 一份原稿使用独立的检查版本和页码。@author WangYunL */
    static final class Item {
        final String id;
        final PresentationHandoutRequest options;

        private Item(String id, PresentationHandoutRequest options) {
            this.id = id;
            this.options = options;
        }
    }
}
