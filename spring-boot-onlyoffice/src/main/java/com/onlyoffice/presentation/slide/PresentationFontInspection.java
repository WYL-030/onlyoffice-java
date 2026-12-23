package com.onlyoffice.presentation.slide;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.concurrent.Semaphore;

/** 在已授权演示文稿的临时快照上检查字体声明，无需渲染幻灯片。@author WangYunL */
@Service
class PresentationFontInspection {
    private final ConversionSourceStore sources;
    private final Semaphore scanning = new Semaphore(1);

    PresentationFontInspection(ConversionSourceStore sources) {
        this.sources = sources;
    }

    PresentationFontInventory.Report inspect(LocalDocumentStore.Document file) throws IOException {
        if (!scanning.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有演示文稿正在检查字体");
        }
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            PresentationSlideMap.validateArchive(snapshot.path);
            try (InputStream input = Files.newInputStream(snapshot.path); XMLSlideShow slides = new XMLSlideShow(input)) {
                return PresentationFontInventory.inspect(slides);
            }
        } catch (IOException | IllegalArgumentException | POIXMLException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "暂时无法读取演示文稿的字体声明", failure);
        } finally {
            scanning.release();
        }
    }
}
