package com.onlyoffice.word.copy;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.comparison.ComparisonDocxPackage;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.word.inspection.WordOutlineInspection;
import com.onlyoffice.word.review.WordReviewPackage;
import com.onlyoffice.word.xml.WordInspectionXml;
import com.onlyoffice.word.xml.WordSectionStories;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;

/** 从授权 Word 快照预览字体替换，并只写出发生变动的 XML。@author WangYunL */
@Service
public final class WordFontCopies {
    private final ConversionSourceStore sources;
    private final Semaphore slot = new Semaphore(1);

    WordFontCopies(ConversionSourceStore sources) {
        this.sources = sources;
    }

    public WordFontReplacementScan.Report preview(LocalDocumentStore.Document file, WordFontReplacement plan) throws IOException {
        return process(file, plan, null);
    }

    public void write(LocalDocumentStore.Document file, WordFontReplacement plan, Path output) throws IOException {
        WordOutlineInspection.validateRevision(plan.revision);
        process(file, plan, output);
    }

    private WordFontReplacementScan.Report process(LocalDocumentStore.Document file, WordFontReplacement plan, Path output) throws IOException {
        if (!slot.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有 Word 文档正在核对字体替换");
        }
        try (ConversionSourceStore.Source source = sources.registerDocument(file)) {
            String revision = DocumentDigest.sha256(source.path);
            if (output != null && !revision.equals(plan.revision)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "文档已保存新版本，请重新预览字体替换");
            }
            if (WordReviewPackage.inspect(source.path).protectedReview) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "原稿启用了编辑保护，请使用未受保护的文档");
            }
            try (ZipSecureFile zip = new ZipSecureFile(source.path.toFile())) {
                WordXmlPartCopy.requireUnsigned(zip);
                Document main = WordInspectionXml.body(zip);
                Document relationships = WordInspectionXml.xml(zip, WordSectionStories.RELS);
                WordFontReplacementScan scan = new WordFontReplacementScan(plan, output != null, revision);
                Map<String, Document> replacements = new LinkedHashMap<>(16);
                WordOutlineInspection.visitFontContent(zip, main, relationships, (name, part, scope) -> {
                    if (scan.process(part, scope) && output != null) {
                        replacements.put(name, part);
                    }
                });
                if (output != null) {
                    writePackage(zip, output, replacements);
                }
                return scan.report;
            }
        } catch (IOException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法处理 DOCX 字体替换", failure);
        } finally {
            slot.release();
        }
    }

    private static void writePackage(ZipSecureFile zip, Path output, Map<String, Document> replacements) throws IOException {
        if (replacements.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "没有可替换的直接字体声明");
        }
        WordXmlPartCopy.write(zip, output, replacements);
        ComparisonDocxPackage.validate(output);
    }
}
