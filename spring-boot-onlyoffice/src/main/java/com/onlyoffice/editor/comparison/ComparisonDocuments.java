package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.version.DocumentRevisionLibrary;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.OnlyOfficeEditorService;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

/** 比较使用的有序文档对，统一校验文件标识、访问权限与格式。@author WangYunL */
public final class ComparisonDocuments {
    /** 预览响应和快照下载请求共同使用的预览标识字段。@author WangYunL */
    public static final String PREVIEW_KEY_FIELD = "previewKey";
    /** 本次比较选定的原稿，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final LocalDocumentStore.Document original;
    @JsonIgnore
    public final LocalDocumentStore.Document revised;
    final ComparisonSelection selection;

    private ComparisonDocuments(LocalDocumentStore.Document original, LocalDocumentStore.Document revised, ComparisonSelection selection) {
        this.original = original;
        this.revised = revised;
        this.selection = selection;
    }

    /** 导出服务使用的有序签名地址，两者均由服务端签发。@author WangYunL */
    public static final class SnapshotUrls {
        final String original;
        final String revised;

        public SnapshotUrls(String original, String revised) {
            this.original = original;
            this.revised = revised;
        }
    }

    /** 两份源文档都通过校验后才允许创建快照或发起导出。@author WangYunL */
    static ComparisonDocuments resolve(JsonNode request, LocalDocumentStore store, ReportDocumentAccess access,
                                       DocumentRevisionLibrary history)
        throws IOException {
        ComparisonSelection selection = ComparisonSelection.from(request);
        if (selection.originalFileId.isEmpty() || selection.revisedFileId.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择原稿和修订稿");
        }
        if (selection.originalFileId.equals(selection.revisedFileId) && selection.originalRevisionId.equals(selection.revisedRevisionId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择不同的文件或版本");
        }
        LocalDocumentStore.Document original = requireSource(selection.originalFileId, selection.originalRevisionId, store, access, history);
        LocalDocumentStore.Document revised = requireSource(selection.revisedFileId, selection.revisedRevisionId, store, access, history);
        return new ComparisonDocuments(original, revised, selection);
    }

    /** 原位比较附属请求共用文件授权、预览身份和方向校验。@author WangYunL */
    static EditorSessions.PreviewPair previewSources(JsonNode request, LocalDocumentStore store, ReportDocumentAccess access,
                                                     DocumentRevisionLibrary history, OnlyOfficeEditorService editor) throws IOException {
        ComparisonDocuments documents = resolve(request, store, access, history);
        return editor.comparisonSessions(request.path(PREVIEW_KEY_FIELD).asText(""), documents, SessionIdentity.username());
    }

    /** 两侧均可指向当前文件或已归档的摘要，权限和格式校验对称。@author WangYunL */
    private static LocalDocumentStore.Document requireSource(String id, String revision, LocalDocumentStore store,
        ReportDocumentAccess access, DocumentRevisionLibrary history) throws IOException {
        if (!revision.isEmpty()) {
            return requireDocx(history.source(id, revision));
        }
        return readableFile(id, store, access);
    }

    /** 列出历史比较时只读取文件当前元数据和权限，打开时再核验归档字节。@author WangYunL */
    static LocalDocumentStore.Document readableFile(String id, LocalDocumentStore store, ReportDocumentAccess access)
        throws IOException {
        LocalDocumentStore.Document document = store.require(id);
        SessionIdentity.requireRead(access, document.getId(), document.isInternal());
        return requireDocx(document);
    }

    private static LocalDocumentStore.Document requireDocx(LocalDocumentStore.Document document) {
        if (document.format() != DocumentFormat.DOCX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "文档比较仅支持 DOCX 文件");
        }
        return document;
    }
}
