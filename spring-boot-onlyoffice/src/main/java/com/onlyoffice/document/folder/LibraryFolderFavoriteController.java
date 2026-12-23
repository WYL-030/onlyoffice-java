package com.onlyoffice.document.folder;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 目录个人收藏使用独立接口，收藏表缺失时目录浏览可继续使用。@author WangYunL */
@RestController
@RequestMapping("/api/document-folders")
class LibraryFolderFavoriteController {
    private final LibraryFolderFavorites favorites;

    LibraryFolderFavoriteController(LibraryFolderFavorites favorites) {
        this.favorites = favorites;
    }

    @GetMapping("/favorites")
    List<String> list() {
        return favorites.list();
    }

    @PostMapping("/{id}/favorite")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void set(@PathVariable("id") String id, @RequestBody JsonNode request) {
        JsonNode favorite = request.path("favorite");
        if (!favorite.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "favorite 必须为布尔值");
        }
        favorites.set(LibraryFolderRequests.uuid(id), favorite.asBoolean());
    }

    @ExceptionHandler(BadSqlGrammarException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    Map<String, String> unavailable() {
        return Collections.singletonMap("message", "文件夹收藏暂不可用，请执行对应数据库的文件夹收藏脚本");
    }
}
