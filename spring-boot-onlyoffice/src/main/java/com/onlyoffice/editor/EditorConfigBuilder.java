package com.onlyoffice.editor;

import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.editor.form.PdfFormController;
import com.onlyoffice.security.OnlyOfficeTokens;

import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 从本地会话组装只读或编辑器配置，签发 Document Server 文件地址。@author WangYunL */
@Component
public class EditorConfigBuilder {
    private static final String NAVIGATION_GUID = "asc.{FC7CD938-6D8A-4F93-A308-ADC9FD1EE8CE}";
    /** 入口加入资源版本，防止旧清单继续加载不含滚动适配器的页面。@author WangYunL */
    private static final String NAVIGATION_PATH = "/sdkjs-plugins/office-compare-navigation/config.json?v=1.4.2";
    /** 比较工作簿内含逗号或引号的工作表时加载表内坐标定位版本。@author WangYunL */
    private static final String WORKBOOK_PATH = "/sdkjs-plugins/office-compare-navigation/workbook/config.json?v=1.0.1";
    private static final String WORKBOOK_GUID = "asc.{D7F6DBB5-50F5-48D6-A4E1-1AFF65DA789D}";
    private static final String FILL_FORMS_FIELD = "fillForms";
    private static final String SUBMIT_FORM_FIELD = "submitForm";
    private final OnlyOfficeProperties properties;
    private final OnlyOfficeTokens tokens;

    EditorConfigBuilder(OnlyOfficeProperties properties, OnlyOfficeTokens tokens) {
        this.properties = properties;
        this.tokens = tokens;
    }

    /** 普通编辑与比较预览使用相同的签名快照地址。@author WangYunL */
    Map<String, Object> build(EditorSessions.Session session, String userName) {
        return build(session, userName, null);
    }

    /** 只有原位标记窗口需要书签桥，插件来源与文档一起纳入 JWT。@author WangYunL */
    Object buildMarkedViewer(EditorSessions.Session session, String pluginConfigUrl) {
        return build(session, session.userName, pluginConfigUrl == null ? null : NAVIGATION_PATH).get("config");
    }

    /** 未标记原文启用同一个只读视口插件，继续签发原始快照。@author WangYunL */
    Object buildComparisonOriginalViewer(EditorSessions.Session session) {
        return build(session, session.userName, NAVIGATION_PATH).get("config");
    }

    /** 表格差异使用独立的只读单元格定位插件。@author WangYunL */
    Map<String, Object> buildWorkbookViewer(EditorSessions.Session session) {
        return build(session, session.userName, WORKBOOK_PATH);
    }

    /** 大纲定位副本不提供下载，避免把临时书签交付为原件。@author WangYunL */
    Map<String, Object> buildOutlineViewer(EditorSessions.Session session) {
        return build(session, session.userName, NAVIGATION_PATH, false);
    }

    /** 组装配置后统一签名，普通文档使用原有编辑和预览设置。@author WangYunL */
    private Map<String, Object> build(EditorSessions.Session session, String userName, String pluginPath) {
        return build(session, userName, pluginPath, true);
    }

    private Map<String, Object> build(EditorSessions.Session session, String userName, String pluginPath, boolean download) {
        String base = OnlyOfficeProperties.base(properties.getCallbackBaseUrl()) + "/api/onlyoffice";
        boolean filling = PdfFormService.FILL_FORM.equals(session.saveMode);
        Map<String, Object> permissions = new LinkedHashMap<>();
        permissions.put("edit", session.edit);
        permissions.put("download", download);
        permissions.put("print", true);
        if (filling) {
            permissions.put(FILL_FORMS_FIELD, true);
        }

        Map<String, Object> document = new LinkedHashMap<>();
        document.put("fileType", session.document.getFileType());
        document.put("key", session.key);
        document.put("title", session.document.getName());
        document.put("url", sourceUrl(session));
        document.put("permissions", permissions);

        Map<String, Object> customization = new LinkedHashMap<>();
        // 独立新版本通过工作台按钮固化，避免原生保存按钮提前终结当前版本。@author WangYunL
        boolean nativeForceSave = session.edit && session.document.getId() != null
            && OnlyOfficeEditorService.OVERWRITE.equals(session.saveMode);
        customization.put("forcesave", nativeForceSave);
        customization.put("compactToolbar", !session.edit);
        customization.put("compactHeader", !session.edit);
        if (filling) {
            customization.put(SUBMIT_FORM_FIELD, true);
        }

        Map<String, Object> user = new LinkedHashMap<>();
        user.put("id", userName);
        user.put("name", userName);

        Map<String, Object> editor = new LinkedHashMap<>();
        editor.put("mode", session.edit || filling ? "edit" : "view");
        editor.put("lang", "zh-CN");
        editor.put("customization", customization);
        editor.put("user", user);
        if (pluginPath != null) {
            Map<String, Object> plugins = new LinkedHashMap<>();
            plugins.put("autostart", Collections.singletonList(WORKBOOK_PATH.equals(pluginPath) ? WORKBOOK_GUID : NAVIGATION_GUID));
            // 同源导航插件从官方目录读取视口，避免普通脚本命令使只读画布跳回光标。@author WangYunL
            plugins.put("pluginsData", Collections.singletonList(
                OnlyOfficeProperties.base(properties.getDocumentServerUrl()) + pluginPath));
            editor.put("plugins", plugins);
        }
        if (session.edit) {
            editor.put("callbackUrl", base + "/callback?ticket=" + session.ticket);
        }
        if (filling) {
            editor.put("callbackUrl", OnlyOfficeProperties.base(properties.getCallbackBaseUrl())
                + PdfFormController.CALLBACK_PATH + "?ticket=" + session.ticket);
        }

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("type", "desktop");
        config.put("width", "100%");
        config.put("height", "100%");
        // PDF 交给 Document Server 根据扩展名识别，兼容未定义 pdf 类型的版本。@author WangYunL
        if (filling) {
            config.put("documentType", "pdf");
        } else if (session.document.format().documentType() != null) {
            config.put("documentType", session.document.format().documentType());
        }
        config.put("document", document);
        config.put("editorConfig", editor);
        config.put("token", tokens.jwt(config));

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("key", session.key);
        response.put("documentServerUrl", OnlyOfficeProperties.base(properties.getDocumentServerUrl()));
        response.put("statusPollIntervalMillis", properties.getStatusPollIntervalMillis());
        response.put("forceSaveEnabled", session.edit);
        response.put("config", config);
        return response;
    }

    /** 比较目标单独签发 JWT，签名字段与传给编辑器的比较参数一致。@author WangYunL */
    Map<String, Object> comparisonTarget(EditorSessions.Session revised) {
        Map<String, Object> target = new LinkedHashMap<>();
        target.put("c", "compare");
        target.put("fileType", revised.document.getFileType());
        target.put("url", sourceUrl(revised));
        target.put("token", tokens.jwt(target));
        return target;
    }

    /** 生成 Document Server 可以读取的限时快照地址。@author WangYunL */
    public String sourceUrl(EditorSessions.Session session) {
        long expireAt = System.currentTimeMillis() + properties.getSessionTtlSeconds() * 1000L;
        return OnlyOfficeProperties.base(properties.getCallbackBaseUrl()) + "/api/onlyoffice/file/" + session.key
            + "?expireAt=" + expireAt + "&signature=" + tokens.downloadSignature(session.key, expireAt);
    }
}
