package com.onlyoffice.pdf.attachment;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDescription;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfPagePlan;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 校验添加到 PDF 副本的文件、读取版本和可选说明。@author WangYunL */
final class PdfAttachmentRequest {
    private static final int MAX_FILES = 10;
    private static final int MAX_NOTE = 500;
    final Instant updatedAt;
    final List<Entry> entries;

    private PdfAttachmentRequest(Instant updatedAt, List<Entry> entries) {
        this.updatedAt = updatedAt;
        this.entries = entries;
    }

    static PdfAttachmentRequest read(JsonNode body) {
        Instant source = PdfCopyService.sourceVersion(body.path("sourceUpdatedAt").asText(""));
        JsonNode selection = body.path("attachments");
        if (!selection.isArray() || selection.isEmpty() || selection.size() > MAX_FILES) {
            throw PdfPagePlan.invalid("请选择 1 至 10 个附件");
        }
        List<Entry> entries = new ArrayList<>(selection.size());
        Set<String> ids = new HashSet<>(selection.size());
        for (JsonNode row : selection) {
            String id = row.path("id").asText("");
            if (!LocalDocumentStore.validId(id) || !ids.add(id)) {
                throw PdfPagePlan.invalid("附件编号无效或重复");
            }
            String description = row.has("description") ? DocumentDescription.input(row.path("description")) : "";
            if (description.length() > MAX_NOTE) {
                throw PdfPagePlan.invalid("附件说明最多 500 个字符");
            }
            Instant revision = PdfCopyService.sourceVersion(row.path("updatedAt").asText(""));
            entries.add(new Entry(id, revision, description));
        }
        return new PdfAttachmentRequest(source, entries);
    }

    /** 请求选择一份普通文件及选择时的保存版本。@author WangYunL */
    static final class Entry {
        final String id;
        final Instant updatedAt;
        final String description;

        Entry(String id, Instant updatedAt, String description) {
            this.id = id;
            this.updatedAt = updatedAt;
            this.description = description;
        }
    }
}
