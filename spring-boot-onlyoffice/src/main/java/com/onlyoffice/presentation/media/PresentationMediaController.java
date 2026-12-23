package com.onlyoffice.presentation.media;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.DocumentConversionCatalog;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.servlet.http.HttpServletResponse;

/** 文件库 PPTX 内嵌音视频的版本化清单及附件下载。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id:[0-9a-f-]{36}}/presentation-media")
class PresentationMediaController {
    private final DocumentConversionCatalog catalog;
    private final PresentationMediaExport media;

    PresentationMediaController(DocumentConversionCatalog catalog, PresentationMediaExport media) {
        this.catalog = catalog;
        this.media = media;
    }

    @GetMapping
    ResponseEntity<PresentationMediaCatalog.Report> inspect(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(media.inspect(catalog.requirePresentationMediaSource(id)));
    }

    @PostMapping("/download")
    void download(@PathVariable("id") String id, @RequestBody JsonNode selection, HttpServletResponse response) throws IOException {
        Path output = Files.createTempFile("presentation-media-", ".zip");
        try {
            media.export(catalog.requirePresentationMediaSource(id), selection, output);
            DownloadResponses.sendAttachment(response, "PPTX-内嵌音视频.zip", "application/zip", output);
        } finally {
            Files.deleteIfExists(output);
        }
    }
}
