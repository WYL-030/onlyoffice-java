package com.onlyoffice.pdf.page;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.navigation.PdfExtractBookmarks;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Semaphore;

/** 从已授权文件库快照提取有序源页，生成独立下载文件。@author WangYunL */
@Service
final class PdfPageExtractService {
    private final PdfCopyService copies;
    private final Semaphore slots = new Semaphore(1);

    PdfPageExtractService(PdfCopyService copies) {
        this.copies = copies;
    }

    /** 目录导航、页码标签和选中的个人书签独立保留。@author WangYunL */
    PdfCopyService.Download extract(String id, Instant version, String range, boolean navigation, boolean pageLabels, JsonNode selection)
        throws IOException {
        List<Integer> pages = PdfPagePlan.extractPages(range);
        PdfExtractBookmarks bookmarks = PdfExtractBookmarks.read(selection, pages);
        if (!slots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有 PDF 正在提取页面，请稍后重试");
        }
        try {
            return copies.create(id, version, "-提取页面",
                (source, output) -> PdfPageSelectionWriter.write(source, output, pages, navigation, pageLabels, bookmarks));
        } finally {
            slots.release();
        }
    }

}
