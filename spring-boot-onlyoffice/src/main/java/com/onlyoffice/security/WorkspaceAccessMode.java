package com.onlyoffice.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 工作台访问模式，保留部署账号认证并可显式启用本地工作区身份。@author WangYunL */
@Component
class WorkspaceAccessMode {
    static final String BASIC = "basic";
    static final String LOCAL = "local";

    private final String mode;

    WorkspaceAccessMode(@Value("${workspace.access-mode:basic}") String configuredMode) {
        String value = configuredMode.trim();
        if (!BASIC.equalsIgnoreCase(value) && !LOCAL.equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("ONLYOFFICE_ACCESS_MODE 必须为 local 或 basic");
        }
        this.mode = value;
    }

    boolean isLocalEnabled() {
        return LOCAL.equalsIgnoreCase(mode);
    }
}
