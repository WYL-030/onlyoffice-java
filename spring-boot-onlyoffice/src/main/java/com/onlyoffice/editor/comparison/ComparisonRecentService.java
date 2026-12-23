package com.onlyoffice.editor.comparison;

import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 历史记录按认证账号隔离，显示和打开仍走当前文件访问权限。@author WangYunL */
@Service
class ComparisonRecentService {
    private static final Logger LOG = LoggerFactory.getLogger(ComparisonRecentService.class);
    private static final Pattern KEY = Pattern.compile("[0-9a-f]{64}");
    private final ComparisonRecentStore recent;
    private final ComparisonRecentPinStore pins;
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess access;

    ComparisonRecentService(ComparisonRecentStore recent, ComparisonRecentPinStore pins,
                            LocalDocumentStore documents, ReportDocumentAccess access) {
        this.recent = recent;
        this.pins = pins;
        this.documents = documents;
        this.access = access;
    }

    /** 比较已创建快照后再记入历史。外部数据库尚未建表时仍可比较。@author WangYunL */
    Map<String, Object> opened(ComparisonSelection selection, String username) {
        String user = DocumentDigest.sha256(username);
        try {
            recent.opened(user, selection, System.currentTimeMillis());
            return pinState(user, selection.pairKey());
        } catch (DataAccessException failure) {
            LOG.warn("写入最近 Word 比较记录失败，请检查数据库配置及建表脚本。错误类型 {}", failure.getClass().getSimpleName());
            return Collections.emptyMap();
        }
    }

    /** 已配置置顶且记录存在时，把同一有序对的操作键交回当前比较页。@author WangYunL */
    private Map<String, Object> pinState(String user, String key) {
        try {
            Boolean pinned = pins.pinned(user, key);
            if (pinned != null) {
                Map<String, Object> state = new LinkedHashMap<>(4);
                state.put("key", key);
                state.put("pinned", pinned);
                return state;
            }
        } catch (BadSqlGrammarException legacySchema) {
            // 旧版外部数据库可继续打开比较，置顶入口随迁移启用。@author WangYunL
            ComparisonRecentStore.requireMissingPinColumn(legacySchema);
        }
        return Collections.emptyMap();
    }

    List<Map<String, Object>> list() throws IOException {
        String user = userKey();
        List<ComparisonRecentStore.Row> rows;
        try {
            rows = recent.list(user);
        } catch (DataAccessException failure) {
            throw unavailable(failure);
        }
        Set<String> resumable = positions(user);
        List<Map<String, Object>> result = new ArrayList<>(rows.size());
        for (ComparisonRecentStore.Row row : rows) {
            try {
                Map<String, Object> item = describe(row, resumable.contains(row.key));
                if (item != null) {
                    result.add(item);
                }
            } catch (ResponseStatusException unavailable) {
                HttpStatus status = unavailable.getStatus();
                if (status != HttpStatus.NOT_FOUND && status != HttpStatus.FORBIDDEN && status != HttpStatus.UNSUPPORTED_MEDIA_TYPE) {
                    throw unavailable;
                }
            } catch (NoSuchFileException ignored) {
                // 文件整理和最近记录并行时，跳过刚被移除的文件。@author WangYunL
            }
        }
        return result;
    }

    private Set<String> positions(String user) {
        try {
            return new HashSet<>(recent.positionKeys(user));
        } catch (BadSqlGrammarException ignored) {
            // 外部库未执行续看迁移时，最近比较继续提供普通打开。@author WangYunL
            return Collections.emptySet();
        }
    }

    private Map<String, Object> describe(ComparisonRecentStore.Row row, boolean hasPosition) throws IOException {
        ComparisonSelection ids = row.selection;
        String original = name(ids.originalFileId, ids.originalRevisionId);
        String revised = name(ids.revisedFileId, ids.revisedRevisionId);
        if (original == null || revised == null) {
            return null;
        }
        Map<String, Object> item = new LinkedHashMap<>(12);
        item.put("key", row.key);
        item.put("originalFileId", ids.originalFileId);
        item.put("originalRevisionId", ids.originalRevisionId);
        item.put("originalName", original);
        item.put("revisedFileId", ids.revisedFileId);
        item.put("revisedRevisionId", ids.revisedRevisionId);
        item.put("revisedName", revised);
        item.put("openedAt", row.openedAt);
        item.put("hasPosition", hasPosition);
        if (row.pinned != null) {
            item.put("pinned", row.pinned);
        }
        return item;
    }

    private String name(String id, String revision) throws IOException {
        LocalDocumentStore.Document file = ComparisonDocuments.readableFile(id, documents, access);
        boolean mayUseHistory = revision.isEmpty() || (!file.isInternal() && !access.isManagedDocument(id));
        return mayUseHistory ? file.getName() : null;
    }

    void remove(String key) {
        if (!KEY.matcher(key).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "比较记录标识无效");
        }
        try {
            recent.remove(userKey(), key);
        } catch (DataAccessException failure) {
            throw unavailable(failure);
        }
    }

    /** 置顶仅修改认证账号已有的比较记录。@author WangYunL */
    void pin(String key, boolean pinned) {
        if (!KEY.matcher(key).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "比较记录标识无效");
        }
        try {
            pins.change(userKey(), key, pinned, System.currentTimeMillis());
        } catch (DataAccessException failure) {
            throw unavailable(failure);
        }
    }

    private static String userKey() {
        return DocumentDigest.sha256(SessionIdentity.username());
    }

    private static ResponseStatusException unavailable(DataAccessException cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "最近比较暂不可用，请检查对应数据库的建表脚本", cause);
    }
}
