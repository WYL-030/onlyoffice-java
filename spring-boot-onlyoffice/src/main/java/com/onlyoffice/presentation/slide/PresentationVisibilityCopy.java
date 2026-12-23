package com.onlyoffice.presentation.slide;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Element;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Semaphore;

/** 只更新发生变化的幻灯片显隐属性，放映副本保持原稿页序。@author WangYunL */
@Service
class PresentationVisibilityCopy {
    private static final String SHOW = "show";
    private final ConversionSourceStore sources;
    private final Semaphore processing = new Semaphore(1);

    PresentationVisibilityCopy(ConversionSourceStore sources) {
        this.sources = sources;
    }

    void write(LocalDocumentStore.Document file, PresentationVisibilityPlan plan, Path output) throws IOException {
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有 PPTX 放映副本正在生成");
        }
        try (ConversionSourceStore.Source source = sources.registerDocument(file)) {
            if (!plan.revision.equals(DocumentDigest.sha256(source.path))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "演示文稿已更新，请重新核对幻灯片显隐");
            }
            PresentationSlideMap.validateArchive(source.path);
            PresentationSlideCopyPackage.write(source.path, output, slides -> apply(slides, plan.changes));
        } catch (IOException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法生成放映显隐副本，请检查 PPTX", failure);
        } finally {
            processing.release();
        }
    }

    private static void apply(PresentationSlideCopyPackage.Slides slides, Map<Integer, Boolean> choices) throws IOException {
        boolean modified = false;
        for (Map.Entry<Integer, Boolean> choice : choices.entrySet()) {
            int page = choice.getKey();
            boolean hidden = choice.getValue();
            if (slides.hidden(page) != hidden) {
                Element slide = slides.update(page);
                if (hidden) {
                    slide.setAttribute(SHOW, "0");
                } else {
                    slide.removeAttribute(SHOW);
                }
                modified = true;
            }
        }
        if (!modified) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选幻灯片的放映状态没有变化");
        }
    }
}
