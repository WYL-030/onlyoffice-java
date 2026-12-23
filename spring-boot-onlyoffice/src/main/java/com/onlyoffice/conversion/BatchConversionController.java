package com.onlyoffice.conversion;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.DocumentConversionCatalog;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * 提供转换来源目录、版本固定和单项转换接口。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
@RestController
@RequestMapping("/api/onlyoffice/conversion/batch")
class BatchConversionController {
    private final DocumentConversionCatalog catalog;
    private final BatchConversionService conversions;

    /**
     * 注入来源目录和转换服务。
     *
     * @param catalog 文件库转换目录
     * @param conversions 单项转换与版本固定服务
     * @author WangYunL
     * @since 2026-12-19
     */
    BatchConversionController(DocumentConversionCatalog catalog, BatchConversionService conversions) {
        this.catalog = catalog;
        this.conversions = conversions;
    }

    /**
     * 列出可加入转换队列的文件及其输出格式。
     *
     * @return 每份来源的文件信息和可选目标格式
     * @throws IOException 读取文件目录失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @GetMapping("/sources")
    public List<Map<String, Object>> sources() throws IOException {
        return catalog.sources();
    }

    /**
     * 按给定目标和操作标识转换一份来源。省略源版本时读取执行时的现稿。
     *
     * @param id 队列所选源文件标识
     * @param body 目标格式、操作标识及可选的源版本引用
     * @return 本次生成或由同一次操作取回的文件库成品
     * @throws IOException 读取源文件或已发布成品失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @PostMapping("/{id}")
    @ResponseStatus(HttpStatus.CREATED)
    public LocalDocumentStore.Document convert(@PathVariable("id") String id, @RequestBody JsonNode body) throws IOException {
        BatchConversionRevision revision = body.has("sourceRevision") ? BatchConversionRevision.read(body.path("sourceRevision")) : null;
        return conversions.convert(id, body.path("target").asText(""), body.path("operationId").textValue(), revision);
    }

    /**
     * 核实并保留用户选定的保存版本，成功返回 HTTP 204 空响应。
     *
     * @param id 队列所选源文件标识
     * @param body 版本所属文件标识和完整内容摘要
     * @throws IOException 读取或保留版本快照失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @PostMapping("/{id}/source-revision")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void pin(@PathVariable("id") String id, @RequestBody JsonNode body) throws IOException {
        conversions.pin(id, BatchConversionRevision.read(body));
    }
}
