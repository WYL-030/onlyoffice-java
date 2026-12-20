package com.onlyoffice.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.www.BasicAuthenticationEntryPoint;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import javax.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;

/**
 * 文件库支持基本认证及本地工作区身份，文档服务协议独立校验凭据和签名。
 *
 * @author WangYunL
 */
@Configuration
@EnableGlobalMethodSecurity(prePostEnabled = true)
public class BrowserSecurityConfiguration {

    private static final String DOCUMENT_SERVER_FILE = "/api/onlyoffice/file/*";
    private static final String DOCUMENT_SERVER_CALLBACK = "/api/onlyoffice/callback";
    private static final String PDF_FORM_CALLBACK = "/api/pdf-forms/callback";
    private static final String CONVERSION_SOURCE = "/api/onlyoffice/conversion/source/*";
    private static final String ERROR = "/error";
    private static final String[] PUBLIC_SHARE = {"/share.html", "/assets/**", "/api/public/document-share",
        "/api/public/document-share/pdf", "/api/public/document-share/download"};

    /**
     * 浏览器写请求携带 CSRF 请求头，文档服务仅在指定路径和方法下使用协议认证。
     */
    @Bean
    public SecurityFilterChain onlyOfficeSecurityFilterChain(HttpSecurity http, WorkspaceAccessMode accessMode,
                                                             WorkspaceAccounts accounts) throws Exception {
        AntPathRequestMatcher callback = new AntPathRequestMatcher(DOCUMENT_SERVER_CALLBACK, HttpMethod.POST.name());
        AntPathRequestMatcher pdfFormCallback = new AntPathRequestMatcher(PDF_FORM_CALLBACK, HttpMethod.POST.name());
        http.authorizeRequests()
            .antMatchers(ERROR).permitAll()
            .antMatchers(HttpMethod.GET, DOCUMENT_SERVER_FILE, CONVERSION_SOURCE).permitAll()
            .antMatchers(HttpMethod.HEAD, DOCUMENT_SERVER_FILE, CONVERSION_SOURCE).permitAll()
            .antMatchers(HttpMethod.GET, PUBLIC_SHARE).permitAll()
            .antMatchers(HttpMethod.HEAD, PUBLIC_SHARE).permitAll()
            .requestMatchers(callback, pdfFormCallback).permitAll()
            .anyRequest().authenticated();
        http.csrf()
            .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
            .ignoringRequestMatchers(callback, pdfFormCallback);
        http.sessionManagement().sessionCreationPolicy(SessionCreationPolicy.STATELESS);
        if (accessMode.isLocalEnabled()) {
            RequestMatcher protocolRequests = new OrRequestMatcher(
                new AntPathRequestMatcher("/api/onlyoffice/file/**"),
                new AntPathRequestMatcher("/api/onlyoffice/callback/**"),
                new AntPathRequestMatcher("/api/onlyoffice/conversion/source/**"), pdfFormCallback, new AntPathRequestMatcher(ERROR));
            http.addFilterBefore(new LocalWorkspaceAuthenticationFilter(accounts.localPrincipal(), protocolRequests),
                AnonymousAuthenticationFilter.class);
            http.httpBasic().authenticationEntryPoint(localEntryPoint());
        } else {
            http.httpBasic();
        }
        return http.build();
    }

    private AuthenticationEntryPoint localEntryPoint() {
        BasicAuthenticationEntryPoint basic = new BasicAuthenticationEntryPoint();
        basic.setRealmName("Realm");
        basic.afterPropertiesSet();
        return (request, response, error) -> {
            if (!LocalWorkspaceAuthenticationFilter.isLoopbackConnection(request)) {
                basic.commence(request, response, error);
                return;
            }
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"message\":\"当前请求未通过认证\"}");
        };
    }
}
