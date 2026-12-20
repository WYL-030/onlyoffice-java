package com.onlyoffice.security;

import com.onlyoffice.config.OnlyOfficeProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.header.writers.frameoptions.XFrameOptionsHeaderWriter;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.Arrays;
import java.util.Collections;

/** 仅允许文档服务读取固定的导航插件描述，并在受信任的画布内嵌入插件页面。@author WangYunL */
@Configuration
class NavigationPluginSecurity {
    private static final String BASE = "/api/comparison-navigation/";
    private static final String MANIFEST = BASE + "config.json";
    private static final String FRAME = BASE + "index.html";
    private static final String[] RESOURCES = {MANIFEST, FRAME, BASE + "plugin.js", BASE + "translations/langs.json"};

    /** 插件资源独立于文档数据接口，仅清单允许已配置的文档服务跨源读取。@author WangYunL */
    @Bean
    @Order(1)
    SecurityFilterChain comparisonNavigationResources(HttpSecurity http, OnlyOfficeProperties properties)
        throws Exception {
        String docsOrigin = browserOrigin(properties.getDocumentServerUrl());
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(Collections.singletonList(docsOrigin));
        cors.setAllowedMethods(Arrays.asList(HttpMethod.GET.name(), HttpMethod.HEAD.name()));
        UrlBasedCorsConfigurationSource corsSource = new UrlBasedCorsConfigurationSource();
        corsSource.registerCorsConfiguration(MANIFEST, cors);

        http.antMatcher(BASE + "**").authorizeRequests()
            .antMatchers(HttpMethod.GET, RESOURCES).permitAll()
            .antMatchers(HttpMethod.HEAD, RESOURCES).permitAll()
            .anyRequest().denyAll();
        http.cors().configurationSource(corsSource);
        http.sessionManagement().sessionCreationPolicy(SessionCreationPolicy.STATELESS);
        // 仅 iframe 页面可在工作台和 ONLYOFFICE 域内嵌入；其余资源仍使用默认拒绝嵌入策略。@author WangYunL
        AntPathRequestMatcher frame = new AntPathRequestMatcher(FRAME);
        http.headers().frameOptions().disable()
            .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(new NegatedRequestMatcher(frame),
                new XFrameOptionsHeaderWriter()))
            .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(frame,
                new StaticHeadersWriter("Content-Security-Policy", "frame-ancestors 'self' " + docsOrigin
                    + "; script-src 'self' 'unsafe-eval' " + docsOrigin + "; object-src 'none'; base-uri 'none'")));
        return http.build();
    }

    /** 浏览器 Origin 不含默认端口，也不含文档服务反向代理的路径前缀。@author WangYunL */
    private static String browserOrigin(URI endpoint) {
        int defaultPort = "https".equalsIgnoreCase(endpoint.getScheme()) ? 443 : 80;
        return UriComponentsBuilder.fromUri(endpoint).replacePath(null).replaceQuery(null)
            .fragment(null).userInfo(null).port(endpoint.getPort() == defaultPort ? -1 : endpoint.getPort())
            .build().toUriString();
    }
}
