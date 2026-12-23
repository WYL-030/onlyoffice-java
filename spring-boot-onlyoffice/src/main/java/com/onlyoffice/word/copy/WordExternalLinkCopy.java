package com.onlyoffice.word.copy;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.comparison.ComparisonDocxPackage;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.word.inspection.WordOutlineInspection;
import com.onlyoffice.word.review.WordReviewPackage;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;

/** 对与大纲一致的保存快照生成取消外链的独立附件。@author WangYunL */
@Service
public class WordExternalLinkCopy {
    private final ConversionSourceStore sources;
    private final Semaphore slots = new Semaphore(1);

    WordExternalLinkCopy(ConversionSourceStore sources) {
        this.sources = sources;
    }

    public int write(LocalDocumentStore.Document file, String revision, Path target) throws IOException {
        WordOutlineInspection.validateRevision(revision);
        if (!slots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "另一份去除外链副本正在生成");
        }
        try (ConversionSourceStore.Source source = sources.registerDocument(file)) {
            WordOutlineInspection.requireRevision(source, revision);
            if (WordReviewPackage.inspect(source.path).protectedReview) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "原稿启用了编辑保护，请解除保护后生成副本");
            }
            int removed = WordExternalLinkPackage.write(source.path, target);
            if (removed == 0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "没有可取消的外部超链接");
            }
            ComparisonDocxPackage.validate(target);
            return removed;
        } catch (IOException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法生成去除外链副本，请检查 DOCX", failure);
        } finally {
            slots.release();
        }
    }
}
