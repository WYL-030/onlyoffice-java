package com.onlyoffice.security;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 为工作台提供当前认证用户和可分配的报告岗位。
 *
 * @author WangYunL
 */
@RestController
public class SessionController {
    private final WorkspaceAccounts accounts;

    public SessionController(WorkspaceAccounts accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/api/session")
    public Map<String, Object> session(Authentication authentication) {
        Map<String, Object> result = new LinkedHashMap<>(8);
        result.put("username", authentication.getName());
        result.put("accessMode", SessionIdentity.isLocal(authentication) ? WorkspaceAccessMode.LOCAL : WorkspaceAccessMode.BASIC);
        result.put("libraryTrashAllowed", SessionIdentity.canManageLibraryTrash());
        // 文件锁定与共享目录管理使用同一组工作台权限。@author WangYunL
        result.put("libraryEditLockAllowed", SessionIdentity.canManageSharedLibrary());
        result.put("roles", authentication.getAuthorities().stream()
            .map(role -> role.getAuthority().substring("ROLE_".length())).collect(Collectors.toList()));
        result.put("registeredWriterNames", accounts.namesWithRole("WRITER"));
        result.put("reviewerNames", accounts.namesWithRole("REVIEWER"));
        return result;
    }
}
