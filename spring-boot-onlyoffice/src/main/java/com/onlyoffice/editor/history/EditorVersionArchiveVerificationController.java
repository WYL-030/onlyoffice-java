package com.onlyoffice.editor.history;

import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.version.DocumentRevisionLibrary;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import javax.servlet.http.HttpServletRequest;

/** 接收原始 ZIP 流，避免文件库上传限额低于两份原稿的打包大小。@author WangYunL */
@RestController
@RequestMapping("/api/onlyoffice/version-archives")
class EditorVersionArchiveVerificationController {
    private final EditorVersionArchiveVerifier verifier;
    private final DocumentRevisionLibrary revisions;

    EditorVersionArchiveVerificationController(EditorVersionArchiveVerifier verifier, DocumentRevisionLibrary revisions) {
        this.verifier = verifier;
        this.revisions = revisions;
    }

    @PostMapping(value = "/verify", consumes = "application/zip")
    public EditorVersionArchiveVerifier.Verification verify(HttpServletRequest request) throws IOException {
        return verifier.verify(request.getInputStream());
    }

    /** 仅在用户确认稿件和新文件名后发布独立副本。@author WangYunL */
    @PostMapping(value = "/restore", consumes = "application/zip")
    @ResponseStatus(HttpStatus.CREATED)
    public LocalDocumentStore.Document restore(HttpServletRequest request, @RequestParam("side") String side,
                                                @RequestParam("name") String name,
                                                @RequestParam(value = "operationId", defaultValue = "") String operationId)
        throws IOException {
        return verifier.restore(request.getInputStream(), side,
            (input, file) -> revisions.restoreArchivedCopy(name, file.entry, input, file.expectedBytes, file.expectedSha256, operationId));
    }

    /** 验证和恢复共用原始包，按包内的原稿、新版顺序返回副本。@author WangYunL */
    @PostMapping(value = "/restore-pair", consumes = "application/zip")
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentRevisionLibrary.ArchivedPair restorePair(HttpServletRequest request, @RequestParam("operationId") String operationId)
        throws IOException {
        return verifier.restorePair(request.getInputStream(), (original, left, revised, right) ->
            revisions.restoreArchivedPair(
                new DocumentRevisionLibrary.ArchiveDraft(original, left.entry, left.expectedBytes, left.expectedSha256),
                new DocumentRevisionLibrary.ArchiveDraft(revised, right.entry, right.expectedBytes, right.expectedSha256), operationId));
    }
}
