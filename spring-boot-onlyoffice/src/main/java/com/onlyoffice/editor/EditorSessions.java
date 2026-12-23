package com.onlyoffice.editor;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.template.DocumentTemplateLibrary;
import com.onlyoffice.integration.external.ExternalDocumentSource;
import com.onlyoffice.word.comparison.ComparisonNavigation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 管理活动编辑周期、只读会话和源文件快照。@author WangYunL */
@Component
public class EditorSessions {
    private static final Logger LOG = LoggerFactory.getLogger(EditorSessions.class);
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Map<String, Session> activeEditors = new ConcurrentHashMap<>();
    private final LocalDocumentStore store;
    private final long ttlMillis;

    EditorSessions(LocalDocumentStore store, OnlyOfficeProperties properties) {
        this.store = store;
        this.ttlMillis = properties.getSessionTtlSeconds() * 1000L;
    }

    /** 同一文档在同一编辑周期复用 key，预览使用独立文件版本。@author WangYunL */
    public synchronized Session open(LocalDocumentStore.Document document, boolean edit, String saveMode, String userName)
        throws IOException {
        Session active = edit ? activeEditors.get(document.getId()) : null;
        if (edit && active != null && !active.finished && live(active)) {
            active.touch(ttlMillis);
            return active;
        }
        String key = newKey();
        return register(new Session(key, document, resourceId(document), edit, saveMode, userName, store.snapshot(document, key)));
    }

    /** 使用比较已经核验的字节，避免新的只读会话误读后来更新的工作簿。@author WangYunL */
    synchronized Session openPreparedViewer(LocalDocumentStore.Document document, Path snapshot, String userName) throws IOException {
        String key = newKey();
        return register(new Session(key, document, resourceId(document), false, OnlyOfficeEditorService.OVERWRITE,
            userName, store.snapshot(snapshot, key)));
    }

    /** 普通文档用文件 ID，归档内容用包含摘要的只读资源标识。@author WangYunL */
    static String resourceId(LocalDocumentStore.Document document) {
        return document.getId() == null ? document.familyId() : document.getId();
    }

    synchronized Session openExternal(ExternalDocumentSource.Source source, boolean edit, String saveMode,
                                      String userName, ExternalDocumentSource external) throws IOException {
        String resourceId = source.getResourceKey();
        Session active = activeEditors.get(resourceId);
        if (edit && active != null && !active.finished && live(active)) {
            active.touch(ttlMillis);
            return active;
        }
        String key = newKey();
        LocalDocumentStore.Document document = external.download(source, input -> store.externalSnapshot(source, key, input));
        return register(new Session(key, document, resourceId, edit, saveMode, userName, document.content()));
    }

    /** 模板预览注册为独立只读会话，沿用原有签名取件和到期清理。@author WangYunL */
    Session openTemplate(DocumentTemplateLibrary templates, String templateId, String username) throws IOException {
        String key = newKey();
        LocalDocumentStore.Document document = templates.preview(templateId, username, key);
        return register(new Session(key, document, document.familyId(), false, OnlyOfficeEditorService.OVERWRITE,
            username, document.content()));
    }

    private Session register(Session session) {
        session.touch(ttlMillis);
        sessions.put(session.key, session);
        if (session.edit) {
            activeEditors.put(session.resourceId, session);
        }
        return session;
    }

    /** 为原位标记单独预留文件和只读会话；生成两份文件前均不对外提供取件。@author WangYunL */
    Session prepareMarkedCopy(Session source) throws IOException {
        String key = newKey();
        // 独占创建目标，避免同名文件被覆盖或在失败清理时误删。@author WangYunL
        Path output = Files.createFile(source.snapshot.resolveSibling(key + ".snapshot"));
        return new Session(key, source.document, source.resourceId, false, source.saveMode, source.userName, output);
    }

    /** 在两个文件及对应清单都生成后同时发布，并延长输入快照期限。@author WangYunL */
    void publishMarkedPair(PreviewPair sources, MarkedPair copies) {
        register(copies.original);
        register(copies.revised);
        sources.original.touch(ttlMillis);
        sources.revised.touch(ttlMillis);
        sources.original.markedPair = copies;
    }

    public Session get(String key) {
        Session session = sessions.get(key);
        return session != null && live(session) ? session : null;
    }

    /** 撤销尚未交给浏览器的比较快照，删除失败则由到期清理任务重试。@author WangYunL */
    void discardPreview(Session session) {
        if (session != null) {
            synchronized (session) {
                session.expiresAt = 0L;
                try {
                    Files.deleteIfExists(session.snapshot);
                    sessions.remove(session.key, session);
                } catch (IOException e) {
                    // 尚未发布的标记文件删除失败时，也要交给过期清理任务重试。@author WangYunL
                    sessions.putIfAbsent(session.key, session);
                    LOG.warn("未能清理比较快照，将在到期任务中重试，key={}", session.key);
                }
            }
        }
    }

    /** 为本次下载保留两份预览快照，避免在 Builder 取件前被到期清理。@author WangYunL */
    boolean retainComparison(Session original, Session revised) {
        // 原稿与新版均为该次预览专有的会话，锁顺序始终为原稿、新版。@author WangYunL
        synchronized (original) {
            synchronized (revised) {
                if (!live(original) || !live(revised)) {
                    return false;
                }
                original.touch(ttlMillis);
                revised.touch(ttlMillis);
                return true;
            }
        }
    }

    /** 报告送审需要确认编辑关闭，读取活动状态时不持有会话监视器。@author WangYunL */
    public boolean hasActiveEditor(String documentId) {
        Session session = activeEditors.get(documentId);
        return session != null && !session.finished && live(session);
    }

    synchronized boolean keepActive(Session session, boolean saving) {
        if (session.finished || activeEditors.get(session.resourceId) != session || !live(session)) {
            return false;
        }
        session.saving = saving;
        session.touch(ttlMillis);
        return true;
    }

    void close(Session session) {
        session.touch(Math.min(ttlMillis, 3600000L));
        session.finished = true;
    }

    @Scheduled(fixedDelay = 60000)
    void purge() {
        for (Session session : sessions.values()) {
            if (live(session)) {
                continue;
            }
            synchronized (session) {
                if (!live(session)) {
                    try {
                        Files.deleteIfExists(session.snapshot);
                        sessions.remove(session.key, session);
                        activeEditors.remove(session.resourceId, session);
                    } catch (IOException e) {
                        LOG.warn("会话快照清理失败，稍后重试，key={}", session.key);
                    }
                }
            }
        }
    }

    public static String newKey() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private boolean live(Session session) {
        return session.expiresAt >= System.currentTimeMillis() || session.saving;
    }

    /** 一次比较的有序会话对，只读源文件与生成的标记文件分别持有自己的键。@author WangYunL */
    public static class PreviewPair {
        /** 比较预览中的原稿会话，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final Session original;
        @JsonIgnore
        public final Session revised;

        PreviewPair(Session original, Session revised) {
            this.original = original;
            this.revised = revised;
        }
    }

    /** 在同一个缓存项内持有画布、书签及差异清单，供界面和下载共同使用。@author WangYunL */
    public static final class MarkedPair extends PreviewPair {
        @JsonIgnore
        public final ComparisonNavigation manifest;
        /** 比较正文与差异清单的稳定指纹，首次读取时在本对象锁内计算。@author WangYunL */
        @JsonIgnore
        public final Map<String, String> reviewKeys = new HashMap<>(4);
        /** 续看使用的快照指纹在当前标记稿缓存锁内计算。@author WangYunL */
        String positionSourceKey;

        MarkedPair(Session original, Session revised, ComparisonNavigation manifest) {
            super(original, revised);
            this.manifest = manifest;
        }
    }

    /** 保存周期状态，复合变更由会话锁保护。@author WangYunL */
    public static final class Session {
        @JsonIgnore
        public final String key;
        final String ticket = newKey();
        @JsonIgnore
        public final LocalDocumentStore.Document document;
        @JsonIgnore
        public final String resourceId;
        @JsonIgnore
        public final boolean edit;
        final String saveMode;
        @JsonIgnore
        public final String userName;
        final String resultVersionId = UUID.randomUUID().toString();
        @JsonIgnore
        public final Path snapshot;
        /** 原稿只读会话绑定同一次比较的新版快照。@author WangYunL */
        volatile String comparisonTargetKey;
        /** 标记结果由原稿会话持有，读写均受该次比较的会话锁保护。@author WangYunL */
        MarkedPair markedPair;
        final Set<String> savedForceCallbacks = new HashSet<>();
        volatile long expiresAt;
        volatile boolean finished;
        volatile boolean saving;
        boolean nativePdfForm;
        String status;
        String forceSaveStatus;
        String forceSaveRequestId;
        long forceRequestedAt;
        String errorMessage;
        String newFileId;
        long revisionNo;
        Instant updatedAt = Instant.now();

        Session(String key, LocalDocumentStore.Document document, String resourceId, boolean edit, String saveMode,
                String userName, Path snapshot) {
            this.key = key;
            this.document = document;
            this.resourceId = resourceId;
            this.edit = edit;
            this.saveMode = saveMode;
            this.userName = userName;
            this.snapshot = snapshot;
            this.status = edit ? "EDITING" : "VIEWING";
        }

        void touch(long duration) {
            expiresAt = System.currentTimeMillis() + duration;
        }
    }
}
