package com.onlyoffice.document.view;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 工作台常用视图使用现有认证与写请求 CSRF。@author WangYunL */
@RestController
@RequestMapping("/api/library-saved-views")
class LibrarySavedViewController {
    private final LibrarySavedViews views;

    LibrarySavedViewController(LibrarySavedViews views) {
        this.views = views;
    }

    @GetMapping
    ResponseEntity<List<LibrarySavedViews.View>> list() throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(views.list());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    LibrarySavedViews.View create(@RequestBody JsonNode input) throws IOException {
        return views.create(input);
    }

    @PostMapping("/{id}/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable("id") String id) {
        views.remove(id);
    }

    /** 旧外置数据库可补装该功能脚本，文件库其它操作照常使用。@author WangYunL */
    @ExceptionHandler(BadSqlGrammarException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    Map<String, String> unavailable() {
        return Collections.singletonMap("message", "常用视图暂不可用，请检查数据库中的常用视图脚本");
    }
}
