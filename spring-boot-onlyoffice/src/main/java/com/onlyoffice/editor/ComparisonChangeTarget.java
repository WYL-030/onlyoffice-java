package com.onlyoffice.editor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.editor.comparison.ComparisonReviewService;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 以授权快照及清单条目核验定位目标，复用原有续看指纹。@author WangYunL */
@Component
public final class ComparisonChangeTarget {
    private static final String ID = "id";
    private static final String FINGERPRINT = "fingerprint";
    private static final Pattern CHANGE_ID = Pattern.compile("[A-Za-z0-9_-]{1,80}");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final String[] BOOKMARKS = {"originalBookmark", "revisedBookmark", "originalFallbackBookmark", "revisedFallbackBookmark"};
    private final ObjectMapper json;

    ComparisonChangeTarget(ObjectMapper json) {
        this.json = json;
    }

    /** 已经验证文件权限和会话归属的调用方才可以签出或核对差异指纹。@author WangYunL */
    public Map<String, String> link(EditorSessions.PreviewPair sources, EditorSessions.MarkedPair copies, JsonNode request) throws IOException {
        JsonNode idNode = request.path("changeId");
        String id = idNode.isTextual() ? idNode.textValue() : "";
        JsonNode expectedNode = request.path(FINGERPRINT);
        boolean opening = !expectedNode.isMissingNode();
        String expected = expectedNode.isTextual() ? expectedNode.textValue() : "";
        boolean invalidFingerprint = opening && !SHA256.matcher(expected).matches();
        if (!CHANGE_ID.matcher(id).matches() || invalidFingerprint) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "差异链接参数无效");
        }
        Map<String, String> change = locatable(copies.manifest.getChanges(), id);
        if (change == null) {
            if (opening) {
                throw staleLink();
            }
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该差异不属于此比较或无法定位");
        }
        String value = fingerprint(sources, copies, change);
        if (opening && !expected.equals(value)) {
            throw staleLink();
        }
        return Collections.singletonMap(FINGERPRINT, value);
    }

    public static Map<String, String> locatable(List<Map<String, String>> changes, String id) {
        for (Map<String, String> change : changes) {
            if (id.equals(change.get(ID)) && hasBookmark(change)) {
                return change;
            }
        }
        return null;
    }

    private static boolean hasBookmark(Map<String, String> change) {
        for (String field : BOOKMARKS) {
            String bookmark = change.get(field);
            if (bookmark != null && !bookmark.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** 继续使用已保存的指纹格式并去除每次生成的随机书签前缀。@author WangYunL */
    public String fingerprint(EditorSessions.PreviewPair sources, EditorSessions.MarkedPair copies, Map<String, String> change)
        throws IOException {
        synchronized (copies) {
            if (copies.positionSourceKey == null) {
                copies.positionSourceKey = DocumentDigest.sha256(json.writeValueAsString(Arrays.asList(
                    "word-position-v1", sources.original.resourceId, sources.revised.resourceId,
                    DocumentDigest.sha256(sources.original.snapshot), DocumentDigest.sha256(sources.revised.snapshot))));
            }
            return DocumentDigest.sha256(json.writeValueAsString(Arrays.asList(copies.positionSourceKey,
                ComparisonReviewService.stableChange(change))));
        }
    }

    private static ResponseStatusException staleLink() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "文档或目标差异已更新，此链接无法定位。可以继续查看当前比较。");
    }
}
