package com.onlyoffice.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 从部署配置建立独立账号目录，报告使用同一套认证身份识别书写者和复核者。
 *
 * @author WangYunL
 */
@Configuration
public class WorkspaceAccounts {
    private static final String LOCAL_USERNAME = "onlyoffice-local-workspace";
    private final List<UserDetails> accounts;
    private final UserDetails localPrincipal;

    public WorkspaceAccounts(SecurityProperties security, WorkspaceAccessMode accessMode,
            @Value("${workspace.accounts.writer.name}") String writer,
            @Value("${workspace.accounts.writer.password}") String writerPassword,
            @Value("${workspace.accounts.reviewer.name}") String reviewer,
            @Value("${workspace.accounts.reviewer.password}") String reviewerPassword) {
        SecurityProperties.User administrator = security.getUser();
        boolean configuredAdministrator = !administrator.isPasswordGenerated() && StringUtils.hasText(administrator.getPassword());
        if (!configuredAdministrator && !accessMode.isLocalEnabled()) {
            throw new IllegalArgumentException("请配置工作台密码 SPRING_SECURITY_USER_PASSWORD");
        }
        PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
        List<UserDetails> users = new ArrayList<>(4);
        if (configuredAdministrator) {
            users.add(account(encoder, administrator.getName(), administrator.getPassword(), "ADMIN", "WRITER", "REVIEWER"));
        }
        if (StringUtils.hasText(writerPassword)) {
            users.add(account(encoder, writer, writerPassword, "WRITER"));
        }
        if (StringUtils.hasText(reviewerPassword)) {
            users.add(account(encoder, reviewer, reviewerPassword, "REVIEWER"));
        }
        Set<String> unique = new HashSet<>();
        for (UserDetails user : users) {
            if (!unique.add(user.getUsername().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("管理员、书写者和复核者需要独立的账号名");
            }
        }
        if (accessMode.isLocalEnabled()) {
            // 本地身份可参与书写人分配，但始终禁用口令登录。@author WangYunL
            this.localPrincipal = User.withUsername(LOCAL_USERNAME)
                .password(encoder.encode(UUID.randomUUID().toString())).disabled(true).roles("WRITER", "LOCAL").build();
            users.add(localPrincipal);
        } else {
            this.localPrincipal = null;
        }
        this.accounts = Collections.unmodifiableList(users);
    }

    private UserDetails account(PasswordEncoder encoder, String name, String password, String... roles) {
        if (!StringUtils.hasText(name)) {
            throw new IllegalArgumentException("工作台用户需要账号名");
        }
        String normalized = name.trim();
        if (LOCAL_USERNAME.equalsIgnoreCase(normalized)) {
            throw new IllegalArgumentException("工作台账号名不能使用本地访问保留名称");
        }
        return User.withUsername(normalized).password(encoder.encode(password)).roles(roles).build();
    }

    UserDetails localPrincipal() {
        return localPrincipal;
    }

    @Bean
    public InMemoryUserDetailsManager users() {
        return new InMemoryUserDetailsManager(accounts);
    }

    /** 仅公开可分配账号名，密码及其摘要均不进入接口响应。 */
    public List<String> namesWithRole(String role) {
        List<String> result = new ArrayList<>(accounts.size());
        for (UserDetails user : accounts) {
            if (user.getAuthorities().stream().anyMatch(item -> item.getAuthority().equals("ROLE_" + role))) {
                result.add(user.getUsername());
            }
        }
        return result;
    }
}
