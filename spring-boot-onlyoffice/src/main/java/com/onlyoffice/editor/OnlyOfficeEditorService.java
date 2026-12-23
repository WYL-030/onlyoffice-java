package com.onlyoffice.editor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onlyoffice.document.comparison.ComparisonDocxPackage;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.template.DocumentTemplateLibrary;
import com.onlyoffice.editor.comparison.ComparisonDocuments;
import com.onlyoffice.integration.documentserver.DocumentServerClient;
import com.onlyoffice.integration.external.ExternalDocumentSource;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.OnlyOfficeTokens;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** 协调编辑入口、保存回调和命令结果，文件和运行配置由独立组件负责。@author WangYunL */
@Service
public class OnlyOfficeEditorService {
    public static final String OVERWRITE = "overwrite";
    static final String NEW_VERSION = "newVersion";
    static final String MODE_EDIT = "edit";
    private static final String MODE_VIEW = "view";
    private static final String FORCE_PENDING = "PENDING";
    private static final Logger LOG = LoggerFactory.getLogger(OnlyOfficeEditorService.class);
    private static final long FORCE_SAVE_TIMEOUT_MILLIS = 90000;
    private static final int COMMAND_OK = 0;
    private static final int COMMAND_NO_CHANGES = 4;
    private static final int COMMAND_UNREACHABLE = -1;
    private static final int CALLBACK_EDITING = 1;
    private static final int CALLBACK_FINAL_SAVE = 2;
    private static final int CALLBACK_FINAL_FAILURE = 3;
    private static final int CALLBACK_UNCHANGED = 4;
    private static final int CALLBACK_FORCE_SAVE = 6;
    private static final int CALLBACK_FORCE_FAILURE = 7;

    private final LocalDocumentStore store;
    private final EditorSessions sessions;
    private final EditorConfigBuilder configBuilder;
    private final DocumentServerClient documentServer;
    private final OnlyOfficeTokens tokens;
    private final DocumentVersionStore versions;
    private final ReportDocumentAccess reportAccess;
    private final ObjectMapper json;

    OnlyOfficeEditorService(LocalDocumentStore store, EditorSessions sessions, EditorConfigBuilder configBuilder,
                            DocumentServerClient documentServer, OnlyOfficeTokens tokens, DocumentVersionStore versions,
                            ReportDocumentAccess reportAccess, ObjectMapper json) {
        this.store = store;
        this.sessions = sessions;
        this.configBuilder = configBuilder;
        this.documentServer = documentServer;
        this.tokens = tokens;
        this.versions = versions;
        this.reportAccess = reportAccess;
        this.json = json;
    }

    Map<String, Object> config(String fileId, String mode, String saveMode, String userName) throws IOException {
        boolean edit = editMode(mode);
        String requestedSaveMode = saveMode(saveMode);
        synchronized (reportAccess.writeLock()) {
            // 打开编辑和移动到回收站共用写锁，避免用已过期的可见状态创建编辑会话。@author WangYunL
            LocalDocumentStore.Document document = store.require(fileId);
            if (document.format().imagePreview()) {
                throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "图片请使用文件库的快速预览");
            }
            if (edit && !document.isEditable()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该文件格式仅支持查看");
            }
            if (edit) {
                reportAccess.checkEdit(fileId, userName);
                document.requireUnlocked();
            }
            return buildConfig(sessions.open(document, edit, requestedSaveMode, userName), userName);
        }
    }

    Map<String, Object> configExternal(ExternalDocumentSource.Source source, String mode, String saveMode,
                                       String userName, ExternalDocumentSource external) throws IOException {
        return buildConfig(sessions.openExternal(source, editMode(mode), saveMode(saveMode), userName, external), userName);
    }

    /** 模板只签发预览配置，编辑必须先创建独立文档。@author WangYunL */
    Map<String, Object> configTemplate(DocumentTemplateLibrary templates, String id, String mode, String username)
        throws IOException {
        if (editMode(mode)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "模板仅可预览，请先使用模板创建文档");
        }
        return buildConfig(sessions.openTemplate(templates, id, username), username);
    }

    /** 历史查看器始终使用不可变快照，恢复编辑走独立文件。@author WangYunL */
    Map<String, Object> configRevision(LocalDocumentStore.Document revision, String mode, String username) throws IOException {
        if (editMode(mode)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "历史内容只能查看，请恢复为新文件后编辑");
        }
        return buildConfig(sessions.open(revision, false, OVERWRITE, username), username);
    }

    private Map<String, Object> buildConfig(EditorSessions.Session session, String userName) {
        Map<String, Object> config = configBuilder.build(session, userName);
        config.put("saveMode", session.saveMode);
        config.put("sourceFileId", session.document.getId());
        return config;
    }

    /** 为同一对快照分别签发原版查看配置，并保留合并修订视图使用的比较参数。@author WangYunL */
    public Map<String, Object> comparisonPreview(ComparisonDocuments documents, String userName) throws IOException {
        synchronized (reportAccess.writeLock()) {
            EditorSessions.Session original = sessions.open(documents.original, false, OVERWRITE, userName);
            EditorSessions.Session revised = null;
            try {
                ComparisonDocxPackage.requireSource(original.snapshot);
                revised = sessions.open(documents.revised, false, OVERWRITE, userName);
                ComparisonDocxPackage.requireSource(revised.snapshot);
                return comparisonConfig(original, revised, userName);
            } catch (IOException | RuntimeException failure) {
                sessions.discardPreview(revised);
                sessions.discardPreview(original);
                throw failure;
            }
        }
    }

    /** 反向比较复制已核验的不可变字节，现稿即使随后保存也不会进入本次比较。@author WangYunL */
    public Map<String, Object> reverseComparison(EditorSessions.PreviewPair pair, String userName) throws IOException {
        EditorSessions.Session original = sessions.openPreparedViewer(pair.revised.document, pair.revised.snapshot, userName);
        EditorSessions.Session revised = null;
        try {
            revised = sessions.openPreparedViewer(pair.original.document, pair.original.snapshot, userName);
            return comparisonConfig(original, revised, userName);
        } catch (IOException | RuntimeException failure) {
            sessions.discardPreview(revised);
            sessions.discardPreview(original);
            throw failure;
        }
    }

    /** 正向与反向比较采用相同的签名配置和会话关联方式。@author WangYunL */
    private Map<String, Object> comparisonConfig(EditorSessions.Session original, EditorSessions.Session revised, String userName) {
        original.comparisonTargetKey = revised.key;
        Map<String, Object> response = buildConfig(original, userName);
        response.put("revisedConfig", configBuilder.build(revised, userName).get("config"));
        Map<String, Object> originals = new LinkedHashMap<>();
        originals.put("original", configBuilder.buildComparisonOriginalViewer(original));
        originals.put("revised", configBuilder.buildComparisonOriginalViewer(revised));
        response.put("originalsConfig", originals);
        response.put("requestedDocument", configBuilder.comparisonTarget(revised));
        response.put(ComparisonDocuments.PREVIEW_KEY_FIELD, original.key);
        return response;
    }

    /** 核对预览持有人及输入顺序，下载时重新签发同一对不可变快照的地址。@author WangYunL */
    public ComparisonDocuments.SnapshotUrls comparisonSnapshots(String previewKey, ComparisonDocuments documents,
                                                         String userName) {
        EditorSessions.PreviewPair pair = comparisonSessions(previewKey, documents, userName);
        return comparisonSnapshotUrls(pair);
    }

    /** 已校验的预览会话可同时取文件路径和生成下载地址。@author WangYunL */
    public ComparisonDocuments.SnapshotUrls comparisonSnapshotUrls(EditorSessions.PreviewPair pair) {
        return new ComparisonDocuments.SnapshotUrls(configBuilder.sourceUrl(pair.original),
            configBuilder.sourceUrl(pair.revised));
    }

    /** 检查比较持有人、文件顺序与期限，供签名下载及原位标记共用。@author WangYunL */
    public EditorSessions.PreviewPair comparisonSessions(String previewKey, ComparisonDocuments documents, String userName) {
        EditorSessions.Session original = sessions.get(previewKey);
        EditorSessions.Session revised = original == null || original.comparisonTargetKey == null ? null
            : sessions.get(original.comparisonTargetKey);
        if (revised == null || !EditorSessions.resourceId(documents.original).equals(original.resourceId)
            || !EditorSessions.resourceId(documents.revised).equals(revised.resourceId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "比较预览已过期或文档不匹配，请重新预览");
        }
        if (!userName.equals(original.userName)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号无权使用该比较预览");
        }
        if (!sessions.retainComparison(original, revised)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "比较预览已过期，请重新预览");
        }
        return new EditorSessions.PreviewPair(original, revised);
    }

    private boolean editMode(String mode) {
        if (!MODE_VIEW.equals(mode) && !MODE_EDIT.equals(mode)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "打开模式必须是 view 或 edit");
        }
        return MODE_EDIT.equals(mode);
    }

    private String saveMode(String mode) {
        if (mode.isEmpty()) {
            return OVERWRITE;
        }
        if (!OVERWRITE.equals(mode) && !NEW_VERSION.equals(mode)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "保存模式必须是 overwrite 或 newVersion");
        }
        return mode;
    }

    EditorSessions.Session source(String key, long expireAt, String signature) throws IOException {
        if (!tokens.validDownload(key, expireAt, signature)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "文档下载签名无效或已过期");
        }
        EditorSessions.Session session = sessions.get(key);
        if (session == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "文档会话不存在或已过期");
        }
        // 已签发的本地文件取件地址也遵循当前回收状态。@author WangYunL
        if (session.document.getId() != null) {
            store.require(session.document.getId());
        }
        return session;
    }

    public Map<String, Object> status(String key) {
        EditorSessions.Session session = sessions.get(key);
        if (session == null) {
            try {
                ObjectNode record = versions.status(key);
                if (record != null) {
                    return asStatus(record);
                }
            } catch (IOException e) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "无法读取文档版本记录", e);
            }
            Map<String, Object> expired = new LinkedHashMap<>();
            expired.put("key", key);
            expired.put("status", "EXPIRED");
            return expired;
        }
        synchronized (session) {
            expirePendingForceSave(session);
            return state(session);
        }
    }

    private Map<String, Object> asStatus(ObjectNode record) {
        Map<String, Object> result = json.convertValue(record,
            new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { });
        result.put("documentId", result.get("sourceFileId"));
        result.put("username", result.get("operatorName"));
        result.put("edit", true);
        result.put("persisted", result.get("newFileId") != null);
        return result;
    }

    /** 同一会话只发出一个待完成的强制保存请求，通过 userdata 匹配返回结果。@author WangYunL */
    Map<String, Object> forceSave(String key) {
        EditorSessions.Session session = sessions.get(key);
        if (session == null || !session.edit) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "当前会话无法强制保存");
        }
        String requestId;
        synchronized (session) {
            if (!sessions.keepActive(session, false)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "编辑会话已结束或过期");
            }
            expirePendingForceSave(session);
            if (FORCE_PENDING.equals(session.forceSaveStatus)) {
                return state(session);
            }
            requestId = EditorSessions.newKey();
            session.forceSaveRequestId = requestId;
            session.forceSaveStatus = FORCE_PENDING;
            session.forceRequestedAt = System.currentTimeMillis();
            session.errorMessage = null;
        }

        int error;
        try {
            error = documentServer.forceSave(key, requestId);
        } catch (IOException e) {
            error = COMMAND_UNREACHABLE;
            LOG.warn("Document Server 强制保存命令通信失败，key={}", key);
        }
        synchronized (session) {
            if (requestId.equals(session.forceSaveRequestId) && FORCE_PENDING.equals(session.forceSaveStatus)) {
                if (error == COMMAND_NO_CHANGES) {
                    session.forceSaveStatus = "NO_CHANGES";
                } else if (error != COMMAND_OK) {
                    session.forceSaveStatus = "FAILED";
                    session.errorMessage = error == COMMAND_UNREACHABLE ? "无法连接 Document Server 的保存命令接口"
                        : "Document Server 拒绝强制保存（错误码 " + error + "）";
                }
            }
            return state(session);
        }
    }

    /** 对回调先校验 JWT 和会话凭证，再处理状态。@author WangYunL */
    boolean callback(JsonNode posted, String ticket, String authorization) throws IOException {
        JsonNode payload = tokens.verifiedCallback(posted, authorization);
        String key = payload.path("key").asText();
        EditorSessions.Session session = sessions.get(key);
        if (session == null) {
            return versions.completedCallback(key, ticket);
        }
        if (!session.edit || !OnlyOfficeTokens.same(session.ticket, ticket)) {
            return false;
        }
        int code = payload.path("status").asInt();
        String requestId = payload.path("userdata").asText();
        if (session.document.getId() != null) {
            // 报告工作流先锁业务状态再读取编辑周期，回调沿用一致的锁顺序。@author WangYunL
            synchronized (reportAccess.writeLock()) {
                return processCallback(session, payload, code, requestId);
            }
        }
        return processCallback(session, payload, code, requestId);
    }

    private boolean processCallback(EditorSessions.Session session, JsonNode payload, int code, String requestId)
        throws IOException {
        synchronized (session) {
            boolean writesFile = code == CALLBACK_FINAL_SAVE || code == CALLBACK_FORCE_SAVE;
            if (session.finished || !sessions.keepActive(session, writesFile)) {
                // 已结束的周期允许确认 Document Server 重试，但不能写入当前文件。@author WangYunL
                return session.finished;
            }
            try {
                switch (code) {
                    case CALLBACK_EDITING:
                        return true;
                    case CALLBACK_FINAL_SAVE:
                    case CALLBACK_FORCE_SAVE:
                        return saveCallback(session, payload, code, requestId);
                    case CALLBACK_FINAL_FAILURE:
                        session.status = "FAILED";
                        session.errorMessage = "Document Server 报告关闭保存失败";
                        completePending(session, "FAILED");
                        versions.record(session, session.status, null);
                        sessions.close(session);
                        return true;
                    case CALLBACK_UNCHANGED:
                        session.status = "NO_CHANGES";
                        session.errorMessage = null;
                        completePending(session, "NO_CHANGES");
                        versions.record(session, session.status, null);
                        sessions.close(session);
                        return true;
                    case CALLBACK_FORCE_FAILURE:
                        if (requestId.equals(session.forceSaveRequestId) || session.forceSaveRequestId == null) {
                            session.forceSaveStatus = "FAILED";
                            session.errorMessage = "Document Server 报告强制保存失败";
                        }
                        return true;
                    default:
                        return false;
                }
            } finally {
                session.saving = false;
            }
        }
    }

    private boolean saveCallback(EditorSessions.Session session, JsonNode payload, int code, String requestId) {
        boolean copy = NEW_VERSION.equals(session.saveMode) || session.document.getId() == null;
        boolean finalSave = code == CALLBACK_FINAL_SAVE || copy;
        String url = payload.path("url").asText();
        String type = payload.path("filetype").asText();
        String callbackId = requestId + "\n" + url;
        boolean staleForceSave = session.savedForceCallbacks.contains(callbackId) || supersededForceSave(session, requestId);
        if (code == CALLBACK_FORCE_SAVE && staleForceSave) {
            return true;
        }
        try {
            boolean wrongType = !type.isEmpty() && !type.equalsIgnoreCase(session.document.getFileType());
            if (url.isEmpty() || wrongType) {
                throw new IllegalArgumentException("回调文件地址或类型无效");
            }
            session.status = "SAVING";
            if (session.document.getId() != null) {
                // 迟到的保存回调必须核对文件仍可写回。@author WangYunL
                store.require(session.document.getId()).requireUnlocked();
                reportAccess.checkEdit(session.document.getId(), session.userName);
            }
            String resultId = copy ? session.resultVersionId : session.document.getId();
            // 报告延续独立业务版本；普通文档在同一写锁内保留覆盖前的已保存内容。@author WangYunL
            boolean keepRevision = !copy && !session.document.isInternal() && !reportAccess.isManagedDocument(resultId);
            documentServer.download(url, (input, size) -> {
                if (copy) {
                    store.publishVersion(session.document, input, resultId, size);
                } else {
                    store.replace(session.document, input, size, keepRevision);
                }
            });
            session.newFileId = resultId;
            session.updatedAt = Instant.now();
            session.errorMessage = null;
            if (finalSave) {
                versions.record(session, "SAVED", store.require(resultId));
                session.status = "SAVED";
                completePending(session, "SAVED");
                sessions.close(session);
            } else {
                session.savedForceCallbacks.add(callbackId);
                session.status = "EDITING";
                if (requestId.equals(session.forceSaveRequestId) || session.forceSaveRequestId == null) {
                    session.forceSaveStatus = "SAVED";
                }
            }
            return true;
        } catch (IOException | RuntimeException e) {
            session.status = finalSave ? "FAILED" : "EDITING";
            session.errorMessage = "无法保存 Document Server 返回的文档";
            if (finalSave) {
                completePending(session, "FAILED");
            } else if (requestId.equals(session.forceSaveRequestId) || session.forceSaveRequestId == null) {
                session.forceSaveStatus = "FAILED";
            }
            // 文件地址中含临时下载凭证，日志只记录会话键、状态和异常类型。@author WangYunL
            LOG.warn("保存回调失败，key={}, status={}, type={}", session.key, code, e.getClass().getSimpleName());
            return false;
        }
    }

    private boolean supersededForceSave(EditorSessions.Session session, String requestId) {
        return !requestId.isEmpty() && session.forceSaveRequestId != null && !requestId.equals(session.forceSaveRequestId);
    }

    private void expirePendingForceSave(EditorSessions.Session session) {
        if (FORCE_PENDING.equals(session.forceSaveStatus)
            && System.currentTimeMillis() - session.forceRequestedAt >= FORCE_SAVE_TIMEOUT_MILLIS) {
            session.forceSaveStatus = "FAILED";
            session.errorMessage = "等待强制保存回调超时";
        }
    }

    private void completePending(EditorSessions.Session session, String status) {
        if (FORCE_PENDING.equals(session.forceSaveStatus)) {
            session.forceSaveStatus = status;
        }
    }

    private Map<String, Object> state(EditorSessions.Session session) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("key", session.key);
        result.put("status", session.status);
        result.put("forcesaveStatus", session.forceSaveStatus);
        result.put("forcesaveRequestId", session.forceSaveRequestId);
        result.put("errorMessage", session.errorMessage);
        result.put("sourceFileId", session.document.getId());
        result.put("documentId", session.document.getId());
        result.put("username", session.userName);
        result.put("edit", session.edit);
        result.put("persisted", session.newFileId != null);
        result.put("saveMode", session.saveMode);
        result.put("newFileId", session.newFileId);
        result.put("newUrl", DocumentVersionStore.downloadUrl(session.newFileId));
        result.put("revisionNo", session.revisionNo == 0L ? null : session.revisionNo);
        result.put("updateTime", session.updatedAt.toString());
        return result;
    }
}
