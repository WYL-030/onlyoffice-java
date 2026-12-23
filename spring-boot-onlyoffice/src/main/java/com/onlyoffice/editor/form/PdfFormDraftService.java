package com.onlyoffice.editor.form;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.PdfFormService;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 将本人草稿绑定到普通 PDF 填写会话，访问和正式提交共用会话锁。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
@Service
class PdfFormDraftService {
    private final PdfFormService forms;
    private final PdfFormSources sources;
    private final PdfFormDraftStore store;
    private final ObjectMapper json;

    /**
     * 装配会话、授权来源目录及个人草稿存储。
     *
     * @param forms 原表单填写服务
     * @param sources 当前账号可用的 PDF 来源
     * @param store 个人草稿数据访问
     * @param json 工作台统一 JSON 读写器
     * @author WangYunL
     * @since 2026-12-19
     */
    PdfFormDraftService(PdfFormService forms, PdfFormSources sources, PdfFormDraftStore store, ObjectMapper json) {
        this.forms = forms;
        this.sources = sources;
        this.store = store;
        this.json = json;
    }

    /**
     * 使用填写页同一份可用模板目录过滤个人摘要，隐藏已回收和转入报告管理的来源。
     *
     * @return 按保存时间排列的可访问草稿摘要
     * @throws IOException 读取可用文件库来源失败
     * @author WangYunL
     * @since 2026-12-19
     */
    List<PdfFormDraftStore.Summary> list() throws IOException {
        List<PdfFormDraftStore.Summary> drafts = store.list(PdfFormService.currentOwner());
        if (drafts.isEmpty()) {
            return drafts;
        }
        Set<String> available = sources.list().stream().map(LocalDocumentStore.Document::getId).collect(Collectors.toSet());
        return drafts.stream().filter(item -> available.contains(item.sourceId)).collect(Collectors.toList());
    }

    /**
     * 按当前填写快照核对草稿版本，旧版本仅提供轮次和时间。
     *
     * @param key 本人填写会话的标识
     * @return 现有草稿信息，无草稿时返回 null
     * @throws IOException 读取模板、计算摘要或解析已有草稿失败
     * @author WangYunL
     * @since 2026-12-19
     */
    Draft get(String key) throws IOException {
        EditorSessions.Session session = forms.ownedForm(key);
        synchronized (session) {
            forms.requireDraftAccess(session);
            PdfFormDraftStore.Row row = store.find(PdfFormService.currentOwner(), session.document.getId(),
                DocumentDigest.sha256(session.snapshot));
            return row == null ? null : new Draft(row, row.values == null ? null : json.readTree(row.values));
        }
    }

    /**
     * 为当前模板创建或按轮次更新个人草稿。
     *
     * @param key 本人填写会话的标识
     * @param body 上次读取的轮次和本次要保存的字段对象
     * @return 保存后的轮次、时间、兼容状态与填写值
     * @throws IOException 读取或校验模板失败
     * @author WangYunL
     * @since 2026-12-19
     */
    Draft save(String key, JsonNode body) throws IOException {
        EditorSessions.Session session = forms.ownedForm(key);
        synchronized (session) {
            forms.requireDraftAccess(session);
            String expected = PdfFormDraftValues.revision(body, true);
            JsonNode values = body.path("values");
            String serialized = PdfFormDraftValues.checked(session.snapshot, values, json);
            PdfFormDraftStore.Row row = store.save(PdfFormService.currentOwner(), session.document.getId(),
                DocumentDigest.sha256(session.snapshot), expected, serialized);
            return new Draft(row, values);
        }
    }

    /**
     * 按本人明确指定的轮次丢弃草稿，允许在模板更新后丢弃不兼容的旧稿。
     *
     * @param key 本人填写会话的标识
     * @param body 含待删除轮次的请求正文
     * @throws IOException 再次检查来源读取资格失败
     * @author WangYunL
     * @since 2026-12-19
     */
    void remove(String key, JsonNode body) throws IOException {
        EditorSessions.Session session = forms.ownedForm(key);
        synchronized (session) {
            forms.requireDraftAccess(session);
            store.remove(PdfFormService.currentOwner(), session.document.getId(), PdfFormDraftValues.revision(body, false), null);
        }
    }

    /**
     * 个人草稿响应，模板内容变化时省略填写值。
     *
     * @author WangYunL
     * @since 2026-12-19
     */
    static final class Draft {
        public final String revision;
        public final Instant updatedAt;
        public final boolean compatible;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public final JsonNode values;

        /**
         * 组装已核对过来源版本的个人草稿响应。
         *
         * @param row 草稿轮次及保存时间
         * @param values 兼容模板的字段对象，旧模板传 null
         * @author WangYunL
         * @since 2026-12-19
         */
        Draft(PdfFormDraftStore.Row row, JsonNode values) {
            this.revision = row.revision;
            this.updatedAt = Instant.ofEpochMilli(row.updatedAt);
            this.compatible = values != null;
            this.values = values;
        }
    }
}
