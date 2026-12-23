package com.onlyoffice.editor.comparison;

import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.editor.ComparisonChangeTarget;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.MarkedComparisonPreviews;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;

/** 从实际比较快照和差异内容确认续看位置，绑定当前用户与有序文档对。@author WangYunL */
@Service
class ComparisonPositionService {
    private final ComparisonRecentStore recent;
    private final MarkedComparisonPreviews marked;
    private final ComparisonChangeTarget target;

    ComparisonPositionService(ComparisonRecentStore recent, MarkedComparisonPreviews marked, ComparisonChangeTarget target) {
        this.recent = recent;
        this.marked = marked;
        this.target = target;
    }

    Map<String, String> restore(ComparisonSelection selection, EditorSessions.PreviewPair sources) throws IOException {
        ComparisonRecentStore.Position saved;
        try {
            saved = recent.position(user(), selection.pairKey());
        } catch (DataAccessException failure) {
            throw unavailable(failure);
        }
        if (saved == null || saved.changeId == null || saved.fingerprint == null) {
            return Collections.emptyMap();
        }
        EditorSessions.MarkedPair copies = marked.markedFiles(sources);
        Map<String, String> selected = ComparisonChangeTarget.locatable(copies.manifest.getChanges(), saved.changeId);
        if (selected == null || !saved.fingerprint.equals(target.fingerprint(sources, copies, selected))) {
            return Collections.singletonMap("status", "stale");
        }
        return Collections.singletonMap("changeId", saved.changeId);
    }

    void save(ComparisonSelection selection, EditorSessions.PreviewPair sources, String id) throws IOException {
        EditorSessions.MarkedPair copies = marked.markedFiles(sources);
        Map<String, String> change = ComparisonChangeTarget.locatable(copies.manifest.getChanges(), id);
        if (change == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该差异不属于此比较或无法定位");
        }
        String value = target.fingerprint(sources, copies, change);
        try {
            if (!recent.savePosition(user(), selection.pairKey(), id, value)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "最近比较记录已移除");
            }
        } catch (DataAccessException failure) {
            throw unavailable(failure);
        }
    }

    private static String user() {
        return DocumentDigest.sha256(SessionIdentity.username());
    }

    private static ResponseStatusException unavailable(DataAccessException cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "续看位置暂不可用，请检查数据库的续看迁移脚本", cause);
    }
}
