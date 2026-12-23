package com.onlyoffice.editor;

import com.onlyoffice.word.comparison.ComparisonNavigation;
import com.onlyoffice.word.comparison.MarkedDocxPair;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** 管理同一次原版式比较的标记副本和访问配置，副本随只读会话过期清理。@author WangYunL */
@Service
public class MarkedComparisonPreviews {
    private final EditorSessions sessions;
    private final EditorConfigBuilder configs;

    MarkedComparisonPreviews(EditorSessions sessions, EditorConfigBuilder configs) {
        this.sessions = sessions;
        this.configs = configs;
    }

    /** 为画布重新签发配置，差异清单直接取自该对标记副本。@author WangYunL */
    public Map<String, Object> config(EditorSessions.PreviewPair sources, String pluginConfigUrl) throws IOException {
        EditorSessions.MarkedPair copies = markedFiles(sources);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("originalConfig", configs.buildMarkedViewer(copies.original, pluginConfigUrl));
        result.put("revisedConfig", configs.buildMarkedViewer(copies.revised, pluginConfigUrl));
        result.put("manifest", copies.manifest);
        return result;
    }

    /** ZIP 和画布按同一把会话锁取文件，两侧副本在当前比较内只生成一次。@author WangYunL */
    public EditorSessions.MarkedPair markedFiles(EditorSessions.PreviewPair sources) throws IOException {
        synchronized (sources.original) {
            synchronized (sources.revised) {
                if (!sessions.retainComparison(sources.original, sources.revised)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "比较预览已过期，请重新预览");
                }
                EditorSessions.MarkedPair cached = sources.original.markedPair;
                if (cached != null && sessions.retainComparison(cached.original, cached.revised)) {
                    return cached;
                }
                return generate(sources);
            }
        }
    }

    /** 两个新键对应两个独立文件。生成文件或清单失败时一起撤销，允许下次重新请求。@author WangYunL */
    private EditorSessions.MarkedPair generate(EditorSessions.PreviewPair sources) throws IOException {
        EditorSessions.Session originalCopy = sessions.prepareMarkedCopy(sources.original);
        EditorSessions.Session revisedCopy = null;
        boolean published = false;
        try {
            revisedCopy = sessions.prepareMarkedCopy(sources.revised);
            ComparisonNavigation manifest = MarkedDocxPair.write(sources.original.snapshot, sources.revised.snapshot,
                originalCopy.snapshot, revisedCopy.snapshot);
            EditorSessions.MarkedPair copies = new EditorSessions.MarkedPair(originalCopy, revisedCopy, manifest);
            sessions.publishMarkedPair(sources, copies);
            published = true;
            return copies;
        } finally {
            if (!published) {
                sessions.discardPreview(originalCopy);
                sessions.discardPreview(revisedCopy);
            }
        }
    }

}
