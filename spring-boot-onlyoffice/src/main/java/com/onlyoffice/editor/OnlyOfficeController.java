package com.onlyoffice.editor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.template.DocumentTemplateLibrary;
import com.onlyoffice.document.version.DocumentRevisionLibrary;
import com.onlyoffice.integration.documentserver.DocumentServerClient;
import com.onlyoffice.integration.external.ExternalDocumentSource;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.web.DownloadResponses;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;

/** ONLYOFFICE 配置、状态、回调和签名文件路由。@author WangYunL */
@RestController
@RequestMapping("/api/onlyoffice")
class OnlyOfficeController {
    private static final Logger LOG = LoggerFactory.getLogger(OnlyOfficeController.class);
    private static final int MAX_CALLBACK_LENGTH = 1048576;
    private static final String USERNAME_FIELD = "username";
    private static final String SAVE_MODE_FIELD = "saveMode";
    private final OnlyOfficeEditorService editor;
    private final DocumentServerClient documentServer;
    private final OnlyOfficeProperties properties;
    private final ObjectMapper json;
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reportAccess;
    private final ExternalDocumentSource external;
    private final DocumentTemplateLibrary templates;
    private final DocumentRevisionLibrary revisions;
    private static final String TEMPLATE_ID_FIELD = "templateId";
    private static final String SOURCE_URL_FIELD = "url";
    private static final String REVISION_ID_FIELD = "revisionId";

    OnlyOfficeController(OnlyOfficeEditorService editor, DocumentServerClient documentServer,
                         OnlyOfficeProperties properties, ObjectMapper json, LocalDocumentStore store,
                         ReportDocumentAccess reportAccess, ExternalDocumentSource external, DocumentTemplateLibrary templates,
                         DocumentRevisionLibrary revisions) {
        this.editor = editor;
        this.documentServer = documentServer;
        this.properties = properties;
        this.json = json;
        this.store = store;
        this.reportAccess = reportAccess;
        this.external = external;
        this.templates = templates;
        this.revisions = revisions;
    }

    @PostMapping("/config")
    public Map<String, Object> config(@RequestBody JsonNode request) throws IOException {
        String fileId = request.path("fileId").asText();
        String mode = request.path("mode").asText();
        String saveMode = request.path(SAVE_MODE_FIELD).asText();
        String userName = SessionIdentity.username();
        if (request.has(REVISION_ID_FIELD)) {
            if (fileId.isEmpty() || request.has(TEMPLATE_ID_FIELD) || request.hasNonNull(SOURCE_URL_FIELD)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择一份文件的历史版本");
            }
            return editor.configRevision(revisions.source(fileId, request.path(REVISION_ID_FIELD).asText()), mode, userName);
        }
        // 个人模板只支持签名查看，按模板所有者重新验证每次请求。@author WangYunL
        if (request.has(TEMPLATE_ID_FIELD)) {
            if (!fileId.isEmpty() || request.hasNonNull(SOURCE_URL_FIELD)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择一种文档来源");
            }
            return editor.configTemplate(templates, request.path(TEMPLATE_ID_FIELD).asText(), mode, userName);
        }
        if (!fileId.isEmpty()) {
            requireReadable(fileId);
            Map<String, Object> response = editor.config(fileId, mode, saveMode, userName);
            // 只读入口提供原生版本时间线，编辑会话继续沿用现有保存周期。@author WangYunL
            if (!OnlyOfficeEditorService.MODE_EDIT.equals(mode) && revisions.timelineAvailable(store.require(fileId))) {
                response.put("versionHistoryEnabled", true);
            }
            return response;
        }
        ExternalDocumentSource.Source source = external.resolve(request.path(SOURCE_URL_FIELD).asText(),
            request.path("externalResourceId").asText(), request.path("fileType").asText(),
            request.path("title").asText(), mode, saveMode);
        return editor.configExternal(source, mode, saveMode, userName, external);
    }

    @GetMapping("/file/{key}")
    public ResponseEntity<FileSystemResource> file(@PathVariable("key") String key,
                                                   @RequestParam(value = "expireAt", defaultValue = "0") long expireAt,
                                                   @RequestParam(value = "signature", required = false) String signature)
        throws IOException {
        EditorSessions.Session session = editor.source(key, expireAt, signature);
        return DownloadResponses.attachment(session.document.getName(), session.document.format().mediaType(),
            session.snapshot);
    }

    /** 按 Document Server 协议返回错误码，包括请求体解析失败的情况。@author WangYunL */
    @PostMapping("/callback")
    public Map<String, Integer> callback(@RequestBody(required = false) String body,
                                         @RequestParam(value = "ticket", required = false) String ticket,
                                         HttpServletRequest request) {
        if (body != null && body.length() <= MAX_CALLBACK_LENGTH) {
            try {
                JsonNode value = json.readTree(body);
                if (value != null && value.isObject()
                    && editor.callback(value, ticket, request.getHeader(properties.getJwtHeader()))) {
                    return Collections.singletonMap("error", 0);
                }
            } catch (IOException | RuntimeException e) {
                LOG.debug("Document Server 回调解析或校验失败，type={}", e.getClass().getSimpleName());
            }
        }
        return Collections.singletonMap("error", 1);
    }

    @GetMapping("/status/{key}")
    public Map<String, Object> status(@PathVariable("key") String key) throws IOException {
        Map<String, Object> state = editor.status(key);
        requireReadableSession(state);
        return state;
    }

    @PostMapping("/force-save/{key}")
    public Map<String, Object> forceSave(@PathVariable("key") String key) throws IOException {
        Map<String, Object> state = editor.status(key);
        requireReadableSession(state);
        Object fileId = state.get("sourceFileId");
        if (fileId != null) {
            reportAccess.checkEdit(fileId.toString(), SessionIdentity.username());
        }
        return editor.forceSave(key);
    }

    private void requireReadableSession(Map<String, Object> state) throws IOException {
        // PDF 填写周期属于本人，普通文件的可读权限不会共享填写状态。@author WangYunL
        if (PdfFormService.FILL_FORM.equals(state.get(SAVE_MODE_FIELD)) && !SessionIdentity.username().equals(state.get(USERNAME_FIELD))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号无权访问该表单会话");
        }
        Object id = state.get("sourceFileId");
        if (id != null) {
            requireReadable(id.toString());
        } else if (state.get(USERNAME_FIELD) != null && !state.get(USERNAME_FIELD).equals(SessionIdentity.username())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号无权访问该编辑会话");
        }
    }

    private void requireReadable(String id) throws IOException {
        SessionIdentity.requireRead(reportAccess, id, store.require(id).isInternal());
    }

    @GetMapping("/health")
    public Map<String, Boolean> health() {
        return Collections.singletonMap("available", documentServer.available());
    }
}
