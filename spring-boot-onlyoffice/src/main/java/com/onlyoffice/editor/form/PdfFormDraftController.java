package com.onlyoffice.editor.form;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;

/**
 * 普通 PDF 表单的个人草稿接口，响应禁止缓存。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
@RestController
@RequestMapping("/api/pdf-forms")
class PdfFormDraftController {
    private final PdfFormDraftService drafts;

    /**
     * 装配个人草稿服务。
     *
     * @param drafts 表单会话和个人草稿服务
     * @author WangYunL
     * @since 2026-12-19
     */
    PdfFormDraftController(PdfFormDraftService drafts) {
        this.drafts = drafts;
    }

    /**
     * 查询本人可继续填写的草稿来源。
     *
     * @return 来源文件标识和最近保存时间
     * @throws IOException 核对模板目录失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @GetMapping("/drafts")
    ResponseEntity<List<PdfFormDraftStore.Summary>> list() throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(drafts.list());
    }

    /**
     * 在本人当前会话中读取指定来源的草稿。
     *
     * @param key 填写会话标识
     * @return 草稿信息，无草稿时返回 HTTP 204
     * @throws IOException 读取模板或草稿失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @GetMapping("/{key}/draft")
    ResponseEntity<PdfFormDraftService.Draft> get(@PathVariable("key") String key) throws IOException {
        PdfFormDraftService.Draft draft = drafts.get(key);
        if (draft == null) {
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(draft);
    }

    /**
     * 校验后保存个人草稿。
     *
     * @param key 填写会话标识
     * @param body 原草稿轮次与本次填写值
     * @return 本次保存的草稿及其新轮次
     * @throws IOException 读取模板或校验字段失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @PostMapping("/{key}/draft")
    ResponseEntity<PdfFormDraftService.Draft> save(@PathVariable("key") String key, @RequestBody JsonNode body) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(drafts.save(key, body));
    }

    /**
     * 移除本人确认的单个草稿轮次。
     *
     * @param key 填写会话标识
     * @param body 要移除的草稿轮次
     * @return 成功后返回 HTTP 204
     * @throws IOException 核对模板读取资格失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @PostMapping("/{key}/draft/remove")
    ResponseEntity<Void> remove(@PathVariable("key") String key, @RequestBody JsonNode body) throws IOException {
        drafts.remove(key, body);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
