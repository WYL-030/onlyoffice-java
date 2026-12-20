package com.onlyoffice.integration.external;

import com.onlyoffice.config.OnlyOfficeProperties;

import org.apache.http.conn.DnsResolver;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;

/** 按原系统域名白名单校验外链，校验下载连接实际解析使用的 IP。@author WangYunL */
@Component
class ExternalUrlPolicy implements DnsResolver {
    private static final int IPV4_ADDRESS_LENGTH = 4;
    private final List<String> allowedHosts;

    ExternalUrlPolicy(OnlyOfficeProperties properties) {
        this.allowedHosts = properties.getExternalUrlAllowHosts().stream()
            .filter(Objects::nonNull)
            .map(ExternalUrlPolicy::normalizeHost)
            .filter(host -> !host.isEmpty())
            .collect(Collectors.toList());
    }

    /** 入口和每次跳转都校验协议、域名及全部解析地址。@author WangYunL */
    URI validate(URI address) {
        if (!OnlyOfficeProperties.isHttpAddress(address)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "外部 URL 必须是有效的 HTTP 或 HTTPS 地址");
        }
        if (allowedHosts.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "未配置外部 URL 白名单");
        }
        if (!isAllowedHost(address.getHost())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "外部 URL 未命中域名白名单");
        }
        try {
            resolve(address.getHost());
        } catch (UnknownHostException e) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "外部 URL 未解析到可访问的公网地址");
        }
        return address;
    }

    /** HTTP 客户端仅使用本方法返回的已验证地址建立连接。@author WangYunL */
    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        if (!isAllowedHost(host)) {
            throw new UnknownHostException("外链域名未获授权");
        }
        InetAddress[] addresses = InetAddress.getAllByName(host);
        for (InetAddress address : addresses) {
            if (!isPublic(address)) {
                throw new UnknownHostException("外链域名包含非公网地址");
            }
        }
        return addresses;
    }

    private boolean isAllowedHost(String host) {
        String normalized = normalizeHost(host);
        return allowedHosts.stream().anyMatch(allowed -> normalized.equals(allowed)
            || normalized.endsWith("." + allowed));
    }

    private static String normalizeHost(String host) {
        String normalized = host.trim().toLowerCase(Locale.ROOT);
        return normalized.endsWith(".") ? normalized.substring(0, normalized.length() - 1) : normalized;
    }

    /** 除私网外，拒绝共享地址、保留地址、测试网段及 IPv6 特殊过渡地址。@author WangYunL */
    private static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
            || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] ip = address.getAddress();
        if (ip.length == IPV4_ADDRESS_LENGTH) {
            return isPublicIpv4(ip);
        }
        int first = ip[0] & 0xff;
        int second = ip[1] & 0xff;
        int third = ip[2] & 0xff;
        int fourth = ip[3] & 0xff;
        return (first & 0xe0) == 0x20
            && !(first == 0x20 && second == 0x01 && (third <= 0x01 || (third == 0x0d && fourth == 0xb8)))
            && !(first == 0x20 && second == 0x02)
            && !(first == 0x3f && second == 0xff && third < 0x10);
    }

    private static boolean isPublicIpv4(byte[] ip) {
        int first = ip[0] & 0xff;
        int second = ip[1] & 0xff;
        int third = ip[2] & 0xff;
        return first > 0 && first < 224
            && !(first == 100 && second >= 64 && second <= 127)
            && !(first == 192 && second == 0 && (third == 0 || third == 2))
            && !(first == 192 && second == 88 && third == 99)
            && !(first == 198 && (second == 18 || second == 19 || (second == 51 && third == 100)))
            && !(first == 203 && second == 0 && third == 113);
    }
}
