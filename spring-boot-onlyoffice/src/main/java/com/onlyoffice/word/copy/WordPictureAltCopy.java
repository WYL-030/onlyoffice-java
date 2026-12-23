package com.onlyoffice.word.copy;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.conversion.image.AlternativeText;
import com.onlyoffice.document.comparison.ComparisonDocxPackage;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.word.inspection.WordOutlineInspection;
import com.onlyoffice.word.inspection.WordPictureInventory;
import com.onlyoffice.word.review.WordReviewPackage;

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

/** 按已核对的图片编号给缺少说明的对象写入替代文字。@author WangYunL */
@Service
public class WordPictureAltCopy {
    private static final int MAX_ITEMS = 40;
    private final ConversionSourceStore sources;
    private final Semaphore processing = new Semaphore(1);

    WordPictureAltCopy(ConversionSourceStore sources) {
        this.sources = sources;
    }

    public void write(LocalDocumentStore.Document file, JsonNode request, Path output) throws IOException {
        String revision = request.path("revision").asText("");
        WordOutlineInspection.validateRevision(revision);
        Map<Integer, String> descriptions = parse(request.path("changes"));
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有 Word 替代文字副本正在生成");
        }
        try (ConversionSourceStore.Source source = sources.registerDocument(file)) {
            WordOutlineInspection.requireRevision(source, revision);
            if (WordReviewPackage.inspect(source.path).protectedReview) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "原稿已启用编辑保护，请先在原应用核对设置");
            }
            try (ZipSecureFile original = new ZipSecureFile(source.path.toFile())) {
                WordXmlPartCopy.requireUnsigned(original);
                WordPictureInventory inventory = WordOutlineInspection.readPictures(original);
                WordXmlPartCopy.write(original, output, apply(inventory, descriptions));
            }
            ComparisonDocxPackage.validate(output);
        } catch (IOException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法生成带替代文字的 DOCX，请检查原文件", failure);
        } finally {
            processing.release();
        }
    }

    private static Map<Integer, String> parse(JsonNode entries) {
        if (!entries.isArray() || entries.isEmpty() || entries.size() > MAX_ITEMS) {
            throw invalid("请选择 1 至 40 张图片填写说明");
        }
        Map<Integer, String> descriptions = new LinkedHashMap<>(entries.size());
        for (JsonNode entry : entries) {
            JsonNode number = entry.path("number");
            int index = number.asInt(0);
            if (!number.isIntegralNumber() || !number.canConvertToInt() || index < 1 || descriptions.containsKey(index)) {
                throw invalid("图片编号无效或重复");
            }
            descriptions.put(index, AlternativeText.read(entry.path("description")));
        }
        return descriptions;
    }

    private static Map<String, Document> apply(WordPictureInventory inventory, Map<Integer, String> descriptions) {
        Map<String, Document> updates = new LinkedHashMap<>(descriptions.size());
        for (Map.Entry<Integer, String> item : descriptions.entrySet()) {
            int number = item.getKey();
            if (number > inventory.entries.size()) {
                throw invalid("图片超出当前检查范围，请重新读取清单");
            }
            WordPictureInventory.Entry picture = inventory.entries.get(number - 1);
            if (!picture.canEditDescription) {
                throw invalid("所选图片已含说明、属于装饰对象或缺少可写入的属性");
            }
            picture.descriptor.setAttribute("descr", item.getValue());
            updates.put(picture.part, picture.descriptor.getOwnerDocument());
        }
        return updates;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
