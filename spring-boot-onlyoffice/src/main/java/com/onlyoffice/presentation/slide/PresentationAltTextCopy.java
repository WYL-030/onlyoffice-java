package com.onlyoffice.presentation.slide;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;

/** 使用检查过的保存快照改写所选幻灯片部件并输出独立副本。@author WangYunL */
@Service
class PresentationAltTextCopy {
    private final ConversionSourceStore sources;
    private final Semaphore processing = new Semaphore(1);

    PresentationAltTextCopy(ConversionSourceStore sources) {
        this.sources = sources;
    }

    void write(LocalDocumentStore.Document file, PresentationAltTextPlan plan, Path output) throws IOException {
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有 PPTX 替代文字副本正在生成");
        }
        try (ConversionSourceStore.Source source = sources.registerDocument(file)) {
            if (!plan.revision.equals(DocumentDigest.sha256(source.path))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "演示文稿有新保存版本，请重新核对需要填写的对象");
            }
            PresentationSlideMap.validateArchive(source.path);
            // 继续使用原始页号与对象路径，共用 PPTX 页级写出流程。@author WangYunL
            PresentationSlideCopyPackage.write(source.path, output, slides -> {
                for (PresentationAltTextPlan.Entry entry : plan.entries) {
                    PresentationAltTextSlide.apply(slides.update(entry.page), entry);
                }
            });
        } catch (IOException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法生成带替代文字的 PPTX，请检查来源文件", failure);
        } finally {
            processing.release();
        }
    }

}
