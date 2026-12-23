package com.onlyoffice.conversion.image;

import com.onlyoffice.document.DocumentConversionCatalog;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.servlet.http.HttpServletResponse;

/** 统一提供 Word、Excel 和 PowerPoint 的原始内嵌图片 ZIP 下载。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id:[0-9a-f-]{36}}/office-images")
class OfficeImagesExportController {
    private final DocumentConversionCatalog catalog;
    private final OfficeImagesExport export;

    OfficeImagesExportController(DocumentConversionCatalog catalog, OfficeImagesExport export) {
        this.catalog = catalog;
        this.export = export;
    }

    @GetMapping
    void download(@PathVariable("id") String id, HttpServletResponse response) throws IOException {
        LocalDocumentStore.Document source = catalog.requireOfficeImageSource(id);
        Path output = Files.createTempFile("office-images-", ".zip");
        try {
            export.write(source, output);
            catalog.requireOfficeImageSource(id);
            String name = source.getName();
            String filename = name.substring(0, name.lastIndexOf('.')) + "-内嵌图片.zip";
            DownloadResponses.sendAttachment(response, filename, "application/zip", output);
        } finally {
            Files.deleteIfExists(output);
        }
    }
}
