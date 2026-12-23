package com.onlyoffice.editor.form;

import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** PDF 表单填写入口限定在普通文件库。@author WangYunL */
@Service
public class PdfFormSources {
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;

    PdfFormSources(LocalDocumentStore documents, ReportDocumentAccess reports) {
        this.documents = documents;
        this.reports = reports;
    }

    public List<LocalDocumentStore.Document> list() throws IOException {
        Set<String> managed = reports.managedDocumentIds();
        return documents.list().stream()
            .filter(file -> file.format() == DocumentFormat.PDF && !file.isInternal() && !managed.contains(file.getId()))
            .collect(Collectors.toList());
    }

    /** 打开前再次按文件身份、格式和报告权限校验。@author WangYunL */
    public LocalDocumentStore.Document require(String id) throws IOException {
        LocalDocumentStore.Document source = documents.require(id);
        SessionIdentity.requireRead(reports, id, source.isInternal());
        if (source.isInternal() || reports.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "报告文件请沿用报告流程");
        }
        if (source.format() != DocumentFormat.PDF) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "请选择可填写的 PDF 表单");
        }
        return source;
    }
}
