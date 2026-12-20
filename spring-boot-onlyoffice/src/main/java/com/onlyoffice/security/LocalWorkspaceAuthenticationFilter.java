package com.onlyoffice.security;

import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** 仅为本机浏览器请求建立工作区身份。@author WangYunL */
final class LocalWorkspaceAuthenticationFilter extends OncePerRequestFilter {
    private static final Pattern LOCAL_HOST = Pattern.compile("(?:localhost|127\\.0\\.0\\.1|\\[::1\\])(?::[0-9]{1,5})?",
        Pattern.CASE_INSENSITIVE);
    private static final Set<String> LOOPBACK_PEERS = new HashSet<>(Arrays.asList(
        "127.0.0.1", "::1", "0:0:0:0:0:0:0:1", "::ffff:127.0.0.1"));
    private static final String[] FORWARDING_HEADERS = {
        "Forwarded", "X-Forwarded-For", "X-Forwarded-Host", "X-Forwarded-Port", "X-Forwarded-Proto",
        "X-Forwarded-Prefix", "X-Real-IP"
    };

    private final UserDetails localPrincipal;
    private final RequestMatcher protocolRequests;

    LocalWorkspaceAuthenticationFilter(UserDetails localPrincipal, RequestMatcher protocolRequests) {
        this.localPrincipal = localPrincipal;
        this.protocolRequests = protocolRequests;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return protocolRequests.matches(request) || request.getHeader(HttpHeaders.AUTHORIZATION) != null
            || !isLoopbackConnection(request) || isForwarded(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(new UsernamePasswordAuthenticationToken(localPrincipal, null, localPrincipal.getAuthorities()));
            SecurityContextHolder.setContext(context);
        }
        chain.doFilter(request, response);
    }

    static boolean isLoopbackConnection(HttpServletRequest request) {
        String host = request.getHeader(HttpHeaders.HOST);
        return LOOPBACK_PEERS.contains(request.getRemoteAddr()) && host != null && LOCAL_HOST.matcher(host).matches();
    }

    private boolean isForwarded(HttpServletRequest request) {
        for (String header : FORWARDING_HEADERS) {
            if (request.getHeader(header) != null) {
                return true;
            }
        }
        return false;
    }
}
