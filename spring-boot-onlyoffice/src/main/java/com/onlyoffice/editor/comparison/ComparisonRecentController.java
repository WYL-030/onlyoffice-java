package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** 提供个人最近比较和记录移除，预览恢复使用已经授权的原入口。@author WangYunL */
@RestController
@RequestMapping("/api/onlyoffice/compare/recent")
class ComparisonRecentController {
    private final ComparisonRecentService recent;

    ComparisonRecentController(ComparisonRecentService recent) {
        this.recent = recent;
    }

    @GetMapping
    List<Map<String, Object>> list() throws IOException {
        return recent.list();
    }

    @PostMapping("/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@RequestBody JsonNode body) {
        recent.remove(body.path("key").asText(""));
    }

    /** 显式布尔标志让重试保持幂等，不反转已保存状态。@author WangYunL */
    @PostMapping("/pin")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void pin(@RequestBody JsonNode body) {
        JsonNode pinned = body.path("pinned");
        if (!pinned.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "置顶状态须为布尔值");
        }
        recent.pin(body.path("key").asText(""), pinned.booleanValue());
    }
}
