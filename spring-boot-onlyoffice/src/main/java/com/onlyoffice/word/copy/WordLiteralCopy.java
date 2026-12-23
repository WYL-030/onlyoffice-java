package com.onlyoffice.word.copy;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.comparison.ComparisonDocxPackage;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.word.inspection.WordOutlineInspection;
import com.onlyoffice.word.review.WordReviewPackage;
import com.onlyoffice.word.xml.WordComparisonScope;
import com.onlyoffice.word.xml.WordInspectionXml;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.concurrent.Semaphore;

/** 在同一保存快照上预览或另存正文文字替换，避免覆盖原稿。@author WangYunL */
@Service
public final class WordLiteralCopy {
    private final ConversionSourceStore sources;
    private final Semaphore slots = new Semaphore(1);

    WordLiteralCopy(ConversionSourceStore sources) {
        this.sources = sources;
    }

    public WordLiteralParagraphs.Report inspect(LocalDocumentStore.Document file, WordLiteralReplacement replacement) throws IOException {
        return process(file, replacement, null);
    }

    public void write(LocalDocumentStore.Document file, WordLiteralReplacement replacement, Path output) throws IOException {
        WordOutlineInspection.validateRevision(replacement.revision);
        process(file, replacement, output);
    }

    private WordLiteralParagraphs.Report process(LocalDocumentStore.Document file, WordLiteralReplacement replacement, Path output)
        throws IOException {
        if (!slots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "另一份正文文字替换正在处理");
        }
        try (ConversionSourceStore.Source source = sources.registerDocument(file)) {
            String revision = DocumentDigest.sha256(source.path);
            if (output != null && !revision.equals(replacement.revision)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "文档已保存新版本，请重新预览替换");
            }
            if (WordReviewPackage.inspect(source.path).protectedReview) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "原稿启用了编辑保护，请使用未受保护的文档");
            }
            try (ZipSecureFile original = new ZipSecureFile(source.path.toFile())) {
                WordXmlPartCopy.requireUnsigned(original);
                Document body = WordInspectionXml.body(original);
                WordLiteralParagraphs.Report report = WordLiteralParagraphs.scan(body, revision, replacement, output != null);
                if (output != null) {
                    writePackage(original, body, report.count, output);
                }
                return report;
            }
        } catch (IOException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法处理正文文字替换，请检查 DOCX", failure);
        } finally {
            slots.release();
        }
    }

    private static void writePackage(ZipSecureFile original, Document body, int count, Path output) throws IOException {
        if (count == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "正文没有可替换的文字");
        }
        WordXmlPartCopy.write(original, output, Collections.singletonMap(WordComparisonScope.BODY_PART, body));
        ComparisonDocxPackage.validate(output);
    }
}
