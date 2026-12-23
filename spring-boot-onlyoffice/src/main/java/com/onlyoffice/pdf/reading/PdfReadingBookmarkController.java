package com.onlyoffice.pdf.reading;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;

/** 文件库个人页书签跟随工作台身份认证及写请求 CSRF 校验。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id:[0-9a-f-]{36}}/pdf-reading-bookmarks")
class PdfReadingBookmarkController {
    private final PdfReadingBookmarks bookmarks;

    PdfReadingBookmarkController(PdfReadingBookmarks bookmarks) {
        this.bookmarks = bookmarks;
    }

    @GetMapping
    List<PdfReadingBookmarkStore.Bookmark> list(@PathVariable("id") String id, @RequestParam("revision") String revision) throws IOException {
        return bookmarks.list(id, revision);
    }

    @PostMapping
    PdfReadingBookmarkStore.Bookmark save(@PathVariable("id") String id, @RequestBody JsonNode body) throws IOException {
        JsonNode title = body.path("label");
        if (!title.isMissingNode() && !title.isTextual()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入书签名称");
        }
        return bookmarks.save(id, body.path("revision").asText(""), page(body), title.asText(""));
    }

    @PostMapping("/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable("id") String id, @RequestBody JsonNode body) throws IOException {
        bookmarks.remove(id, body.path("revision").asText(""), page(body));
    }

    private static int page(JsonNode body) {
        JsonNode number = body.path("page");
        if (!number.isIntegralNumber() || !number.canConvertToInt() || number.intValue() < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "书签页码必须是正整数");
        }
        return number.intValue();
    }
}
