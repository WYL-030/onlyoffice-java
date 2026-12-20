package com.onlyoffice.security;

import com.onlyoffice.report.ReportDocumentAccess;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

/**
 * 文档资源授权统一使用 Spring Security 中的真实登录身份。
 *
 * @author WangYunL
 */
public final class SessionIdentity {
    private static final String ADMIN_AUTHORITY = "ROLE_ADMIN";
    private static final String REVIEW_AUTHORITY = "ROLE_REVIEWER";
    private static final String LOCAL_AUTHORITY = "ROLE_LOCAL";

    private SessionIdentity() {
    }

    public static String username() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication.getName();
    }

    public static boolean isAdmin() {
        return hasAuthority(ADMIN_AUTHORITY);
    }

    /** 共享文件状态由管理员或仅从本机建立的工作区身份维护。@author WangYunL */
    public static boolean canManageLibraryTrash() {
        return canManageSharedLibrary();
    }

    /** 管理员和本地工作区维护共享组织结构，其他工作台账号可按现有权限浏览。@author WangYunL */
    public static boolean canManageSharedLibrary() {
        return isAdmin() || hasAuthority(LOCAL_AUTHORITY);
    }

    /** 仅管理员和本机工作区身份能够修改全工作台设置。@author WangYunL */
    public static boolean canManageSystemSettings() {
        return isAdmin() || hasAuthority(LOCAL_AUTHORITY);
    }

    public static boolean isReviewer() {
        return hasAuthority(REVIEW_AUTHORITY);
    }

    /** 只有服务端建立的本地身份会带有该角色。@author WangYunL */
    public static boolean isLocal(Authentication authentication) {
        return hasAuthority(authentication, LOCAL_AUTHORITY);
    }

    private static boolean hasAuthority(String authority) {
        return hasAuthority(SecurityContextHolder.getContext().getAuthentication(), authority);
    }

    private static boolean hasAuthority(Authentication authentication, String authority) {
        return authentication != null && authentication.getAuthorities().stream().anyMatch(role -> authority.equals(role.getAuthority()));
    }

    public static void requireRead(ReportDocumentAccess access, String documentId, boolean internal) throws IOException {
        boolean unbound = internal && !access.isManagedDocument(documentId);
        if (unbound || !access.canRead(documentId, username(), isAdmin(), isReviewer())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号没有该报告文档的查看权限");
        }
    }
}
