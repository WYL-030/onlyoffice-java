package com.onlyoffice.document.image;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.folder.LibraryFolderRequests;
import com.onlyoffice.pdf.page.PdfUniformPaper;

import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 校验图片页顺序和显式旋转角度。@author WangYunL */
final class ImagePdfRequest {
    private static final int MAX_IMAGES = 20;
    private static final int QUARTER_TURN = 90;
    private static final int FULL_TURN = 360;
    static final int TWO_PER_SHEET = 2;
    private static final int FOUR_PER_SHEET = 4;
    final List<Page> pages;
    final PDRectangle paper;
    final boolean bookmarks;
    final int imagesPerPage;
    final boolean landscape;

    private ImagePdfRequest(List<Page> pages, PDRectangle paper, boolean bookmarks, int imagesPerPage, boolean landscape) {
        this.pages = pages;
        this.paper = paper;
        this.bookmarks = bookmarks;
        this.imagesPerPage = imagesPerPage;
        this.landscape = landscape;
    }

    static ImagePdfRequest read(JsonNode body) {
        JsonNode items = body.path("pages");
        if (!items.isArray() || items.isEmpty() || items.size() > MAX_IMAGES) {
            throw invalid("一次请选择 1 至 20 张图片");
        }
        Set<String> ids = new HashSet<>();
        List<Page> pages = new ArrayList<>(items.size());
        for (JsonNode item : items) {
            String id = LibraryFolderRequests.uuid(item.path("fileId").asText());
            if (!ids.add(id)) {
                throw invalid("同一张图片不能重复加入");
            }
            int rotation = item.has("rotation") ? rotation(item.get("rotation")) : 0;
            pages.add(new Page(id, rotation));
        }
        return new ImagePdfRequest(pages, paper(body.path("paper")), flag(body.path("bookmarks"), "书签设置须为布尔值"),
            imagesPerPage(body.path("imagesPerPage")), flag(body.path("landscape"), "横向排版设置须为布尔值"));
    }

    /** 默认 A4 且不生成书签，保留已有调用方的成品行为。@author WangYunL */
    private static PDRectangle paper(JsonNode setting) {
        if (setting.isMissingNode()) {
            return PDRectangle.A4;
        }
        return PdfUniformPaper.standardSize(setting.asText());
    }

    private static boolean flag(JsonNode setting, String reason) {
        if (!setting.isMissingNode() && !setting.isBoolean()) {
            throw invalid(reason);
        }
        return setting.asBoolean(false);
    }

    private static int imagesPerPage(JsonNode setting) {
        if (setting.isMissingNode()) {
            return 1;
        }
        int count = setting.asInt();
        if (!setting.isIntegralNumber() || !setting.canConvertToInt()) {
            throw invalid("每页图片数量须为整数");
        }
        if (count != 1 && count != TWO_PER_SHEET && count != FOUR_PER_SHEET) {
            throw invalid("每页可放 1 张、2 张或 4 张图片");
        }
        return count;
    }

    private static int rotation(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw invalid("请选择有效的旋转角度");
        }
        int degrees = value.intValue();
        if (degrees < 0 || degrees >= FULL_TURN || degrees % QUARTER_TURN != 0) {
            throw invalid("请选择有效的旋转角度");
        }
        return degrees;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** 一张来源图片带独立的旋转设置。@author WangYunL */
    static final class Page {
        final String fileId;
        final int rotation;

        Page(String fileId, int rotation) {
            this.fileId = fileId;
            this.rotation = rotation;
        }
    }
}
