package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.MarkedComparisonPreviews;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.word.comparison.ComparisonNavigation;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 核对记录绑定原稿、新版的内容与差异清单，重新打开同一份比较时可恢复。@author WangYunL */
@Service
public class ComparisonReviewService {
    private static final String ID = "id";
    private static final Pattern BOOKMARK_NAMESPACE = Pattern.compile("^OOcmp[0-9a-f]{16}");
    private final ComparisonReviewStore store;
    private final MarkedComparisonPreviews marked;
    private final ObjectMapper json;

    ComparisonReviewService(ComparisonReviewStore store, MarkedComparisonPreviews marked, ObjectMapper json) {
        this.store = store;
        this.marked = marked;
        this.json = json;
    }

    List<String> list(EditorSessions.PreviewPair source) throws IOException {
        EditorSessions.MarkedPair copies = marked.markedFiles(source);
        if (copies.manifest.getChanges().isEmpty()) {
            return java.util.Collections.emptyList();
        }
        try {
            String user = user();
            List<String> checked = new ArrayList<>();
            Set<String> groups = copies.manifest.getChanges().stream().map(ComparisonReviewService::group)
                .collect(Collectors.toCollection(LinkedHashSet::new));
            for (String group : groups) {
                checked.addAll(store.list(user, key(source, copies, group)));
            }
            return checked;
        } catch (BadSqlGrammarException failure) {
            throw unavailable(failure);
        }
    }

    void set(EditorSessions.PreviewPair source, JsonNode request) throws IOException {
        JsonNode state = request.path("reviewed");
        if (!state.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择本条差异的核对状态");
        }
        String id = request.path("changeId").asText("");
        EditorSessions.MarkedPair copies = marked.markedFiles(source);
        Map<String, String> selected = copies.manifest.getChanges().stream().filter(change -> id.equals(change.get(ID))).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "该差异不属于此比较清单"));
        try {
            store.set(user(), key(source, copies, group(selected)), id, state.asBoolean());
        } catch (BadSqlGrammarException failure) {
            throw unavailable(failure);
        }
    }

    /** 仅修改当前快照清单内的已选择项，任何无效标识都会让整批请求在写入前失败。@author WangYunL */
    void setBatch(EditorSessions.PreviewPair source, JsonNode request) throws IOException {
        JsonNode checked = request.path("reviewed");
        JsonNode selection = request.path("changeIds");
        if (!checked.isBoolean() || !selection.isArray() || selection.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择差异和核对状态");
        }
        Set<String> requested = new LinkedHashSet<>();
        for (JsonNode id : selection) {
            if (!id.isTextual() || id.textValue().isEmpty()) {
                throw invalidSelection();
            }
            requested.add(id.textValue());
        }
        EditorSessions.MarkedPair copies = marked.markedFiles(source);
        Map<String, List<String>> groups = new LinkedHashMap<>();
        int valid = 0;
        for (Map<String, String> change : copies.manifest.getChanges()) {
            String id = change.get(ID);
            if (requested.contains(id)) {
                groups.computeIfAbsent(group(change), ignored -> new ArrayList<>()).add(id);
                valid++;
            }
        }
        if (valid != requested.size()) {
            throw invalidSelection();
        }
        Map<String, List<String>> fingerprints = new TreeMap<>();
        for (Map.Entry<String, List<String>> entry : groups.entrySet()) {
            List<String> ids = entry.getValue();
            Collections.sort(ids);
            fingerprints.put(key(source, copies, entry.getKey()), ids);
        }
        String user = user();
        try {
            try {
                store.setBatch(user, fingerprints, checked.asBoolean());
            } catch (DuplicateKeyException concurrent) {
                // 事务已回滚，其他页面同时写入时重新读取现有记录后重试整批。@author WangYunL
                store.setBatch(user, fingerprints, checked.asBoolean());
            }
        } catch (BadSqlGrammarException failure) {
            throw unavailable(failure);
        }
    }

    private static ResponseStatusException invalidSelection() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "部分所选差异不属于此比较清单");
    }

    /** 原有差异及文字格式延续既有指纹规则，表格版式使用自己的范围。@author WangYunL */
    String key(EditorSessions.PreviewPair source, EditorSessions.MarkedPair copies, String group) throws IOException {
        synchronized (copies) {
            String key = copies.reviewKeys.get(group);
            if (key == null) {
                String header = json.writeValueAsString(Arrays.asList(
                    group, source.original.resourceId, source.revised.resourceId,
                    DocumentDigest.sha256(source.original.snapshot), DocumentDigest.sha256(source.revised.snapshot)));
                StringBuilder hashes = new StringBuilder(header).append('\n');
                for (Map<String, String> change : copies.manifest.getChanges()) {
                    if (group.equals(group(change))) {
                        hashes.append(DocumentDigest.sha256(json.writeValueAsString(stableChange(change))));
                    }
                }
                key = DocumentDigest.sha256(hashes.toString());
                copies.reviewKeys.put(group, key);
            }
            return key;
        }
    }

    static String group(Map<String, String> change) {
        switch (change.get("type")) {
            case ComparisonNavigation.FORMAT: return "word-review-format-v1";
            case ComparisonNavigation.TABLE_LAYOUT: return "word-review-table-layout-v1";
            case ComparisonNavigation.PAGE_LAYOUT: return "word-review-page-layout-v1";
            case ComparisonNavigation.HYPERLINK: return "word-review-hyperlink-v1";
            case ComparisonNavigation.NUMBERING: return "word-review-numbering-v1";
            case ComparisonNavigation.COMMENT: return "word-review-comment-v1";
            case ComparisonNavigation.PARAGRAPH_MOVE: return "word-review-paragraph-move-v1";
            // 域新增范围独立核对，已有类别的任务指纹继续有效。@author WangYunL
            case ComparisonNavigation.FIELD_CODE: return "word-review-field-code-v1";
            // 控件复用现有核对存储，并分配独立的指纹范围。@author WangYunL
            case ComparisonNavigation.CONTENT_CONTROL: return "word-review-content-control-v1";
            default: return "word-review-v1";
        }
    }

    /** 保留同一位置的定位序号，去除每次生成标记稿时分配的随机书签命名空间。@author WangYunL */
    public static List<String> stableChange(Map<String, String> change) {
        return Arrays.asList(change.get(ID), change.get("type"), change.get("label"), change.get("before"), change.get("after"),
            stableBookmark(change.get("originalBookmark")), stableBookmark(change.get("revisedBookmark")),
            stableBookmark(change.get("originalFallbackBookmark")), stableBookmark(change.get("revisedFallbackBookmark")));
    }

    private static String stableBookmark(String value) {
        return value == null ? null : BOOKMARK_NAMESPACE.matcher(value).replaceFirst("");
    }

    private String user() {
        return DocumentDigest.sha256(SessionIdentity.username());
    }

    private ResponseStatusException unavailable(Exception cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "核对记录暂不可用，请检查数据库的核对进度脚本", cause);
    }
}
