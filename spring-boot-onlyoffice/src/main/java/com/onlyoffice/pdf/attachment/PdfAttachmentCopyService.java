package com.onlyoffice.pdf.attachment;

import com.onlyoffice.pdf.copy.PdfCopyService;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.concurrent.Semaphore;

/** 统一管理附件快照和最终 PDF 副本的生成额度。@author WangYunL */
@Service
class PdfAttachmentCopyService {
    private final PdfAttachmentSources sources;
    private final PdfCopyService copies;
    private final Semaphore transfers = new Semaphore(1);

    PdfAttachmentCopyService(PdfAttachmentSources sources, PdfCopyService copies) {
        this.sources = sources;
        this.copies = copies;
    }

    PdfCopyService.Download create(String id, PdfAttachmentRequest request) throws IOException {
        if (!transfers.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "其他 PDF 附件副本正在生成，请稍后重试");
        }
        try (PdfAttachmentSources.Snapshots attachments = sources.capture(id, request.entries)) {
            return copies.create(id, request.updatedAt, "-带附件副本",
                (pdf, target) -> PdfEmbeddedAttachmentWriter.write(pdf, target, attachments.entries));
        } finally {
            transfers.release();
        }
    }
}
