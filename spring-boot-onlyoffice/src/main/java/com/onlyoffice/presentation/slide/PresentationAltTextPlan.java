package com.onlyoffice.presentation.slide;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.conversion.image.AlternativeText;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 将检查清单的问题项、源摘要及手工填写的文字绑定到一次副本请求。@author WangYunL */
final class PresentationAltTextPlan {
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern PATH = Pattern.compile("[1-9][0-9]{0,6}(?:\\.[1-9][0-9]{0,6}){0,127}");
    private static final int MAX_ITEMS = 40;
    private static final int MAX_PATH = 1023;
    final String revision;
    final List<Entry> entries;

    private PresentationAltTextPlan(String revision, List<Entry> entries) {
        this.revision = revision;
        this.entries = entries;
    }

    static PresentationAltTextPlan read(JsonNode request) {
        String revision = request.path("revision").asText("");
        if (!REVISION.matcher(revision).matches()) {
            throw invalid("请先重新读取放映前检查");
        }
        JsonNode changes = request.path("changes");
        if (!changes.isArray() || changes.isEmpty() || changes.size() > MAX_ITEMS) {
            throw invalid("请选择 1 至 40 项替代文字修改");
        }
        List<Entry> entries = new ArrayList<>(changes.size());
        Set<String> seen = new HashSet<>(changes.size());
        for (JsonNode change : changes) {
            Entry entry = entry(change);
            if (!seen.add(entry.page + ":" + entry.path)) {
                throw invalid("每个幻灯片对象只能填写一次");
            }
            entries.add(entry);
        }
        return new PresentationAltTextPlan(revision, entries);
    }

    private static Entry entry(JsonNode change) {
        JsonNode number = change.path("page");
        int page = number.asInt(0);
        String path = change.path("path").asText("");
        if (!number.isIntegralNumber() || !number.canConvertToInt() || page < 1 || page > PresentationSlideMap.MAX_SLIDES) {
            throw invalid("请选择有效的原始幻灯片");
        }
        if (path.length() > MAX_PATH || !PATH.matcher(path).matches()) {
            throw invalid("请选择检查清单中的有效对象编号");
        }
        String code = change.path("code").asText("");
        return new Entry(page, path, code, AlternativeText.read(change.path("description")));
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** 位置采用放映前检查显示的原始页号及层级路径。@author WangYunL */
    static final class Entry {
        final int page;
        final String path;
        final String code;
        final String description;

        Entry(int page, String path, String code, String description) {
            this.page = page;
            this.path = path;
            this.code = code;
            this.description = description;
        }
    }
}
