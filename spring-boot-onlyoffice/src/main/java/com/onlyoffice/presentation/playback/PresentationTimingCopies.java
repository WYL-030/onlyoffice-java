package com.onlyoffice.presentation.playback;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.presentation.slide.PresentationSlideCopyPackage;
import com.onlyoffice.presentation.slide.PresentationSlideMap;
import com.onlyoffice.presentation.slide.PresentationSlideTransition;

import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Semaphore;

/** 写出同一保存版本的换片设置副本，逐页复核选中的新配置。@author WangYunL */
@Service
public final class PresentationTimingCopies {
    private final ConversionSourceStore sources;
    private final Semaphore slot = new Semaphore(1);

    PresentationTimingCopies(ConversionSourceStore sources) {
        this.sources = sources;
    }

    public void write(LocalDocumentStore.Document file, PresentationTimingPlan plan, Path output) throws IOException {
        if (!slot.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有演示文稿正在生成换片计时副本");
        }
        try (ConversionSourceStore.Source source = sources.registerDocument(file)) {
            if (!plan.revision.equals(DocumentDigest.sha256(source.path))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "演示文稿已更新，请重新读取放映计时清单");
            }
            PresentationSlideMap.validateArchive(source.path);
            PresentationSlideCopyPackage.write(source.path, output, slides -> apply(slides, plan));
            verify(output, plan);
        } catch (IOException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法生成 PPTX 换片计时副本", failure);
        } finally {
            slot.release();
        }
    }

    private static void apply(PresentationSlideCopyPackage.Slides slides, PresentationTimingPlan plan) throws IOException {
        boolean changed = false;
        for (Map.Entry<Integer, PresentationTimingPlan.Setting> entry : plan.changes.entrySet()) {
            int page = entry.getKey();
            if (!matches(slides.transition(page), entry.getValue())) {
                PresentationTimingSlide.apply(slides.update(page), entry.getValue());
                changed = true;
            }
        }
        if (!changed) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "换片设置没有变化");
        }
    }

    private static void verify(Path output, PresentationTimingPlan plan) throws IOException {
        try (InputStream input = Files.newInputStream(output); XMLSlideShow written = new XMLSlideShow(input)) {
            for (Map.Entry<Integer, PresentationTimingPlan.Setting> entry : plan.changes.entrySet()) {
                int page = entry.getKey();
                if (page > written.getSlides().size() || !matches(PresentationSlideTransition.read(written.getSlides().get(page - 1)),
                    entry.getValue())) {
                    throw new IOException("换片计时副本复核失败");
                }
            }
        }
    }

    private static boolean matches(PresentationSlideTransition before, PresentationTimingPlan.Setting setting) {
        return before.onClick == setting.click && Objects.equals(before.advanceAfter, setting.delay);
    }
}
