package com.onlyoffice.integration.external;

import com.onlyoffice.config.OnlyOfficeProperties;

import org.apache.http.Header;
import org.apache.http.HttpEntity;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.annotation.PreDestroy;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.net.URI;
import java.util.Locale;

/** 外链取件使用有界流，跳转逐次校验且不携带本系统凭据。@author WangYunL */
@Component
class ExternalDocumentDownloader {
    private static final int MAX_REDIRECTS = 5;
    private static final String IDENTITY_ENCODING = "identity";

    private final ExternalUrlPolicy urlPolicy;
    private final long maxFileSizeBytes;
    private final CloseableHttpClient client;

    ExternalDocumentDownloader(ExternalUrlPolicy urlPolicy, OnlyOfficeProperties properties) {
        this.urlPolicy = urlPolicy;
        this.maxFileSizeBytes = properties.maxFileSizeBytes();
        int connectMillis = properties.getExternalDownloadConnectTimeoutSeconds() * 1000;
        RequestConfig requestConfig = RequestConfig.custom()
            .setConnectionRequestTimeout(connectMillis)
            .setConnectTimeout(connectMillis)
            .setSocketTimeout(properties.getExternalDownloadReadTimeoutSeconds() * 1000)
            .build();
        this.client = HttpClients.custom()
            .setDnsResolver(urlPolicy)
            .setDefaultRequestConfig(requestConfig)
            .disableAutomaticRetries()
            .disableRedirectHandling()
            .disableCookieManagement()
            .disableAuthCaching()
            .disableContentCompression()
            .build();
    }

    /** 响应关闭前把经过限制的输入流交给文件存储，由调用方完成原子落盘。@author WangYunL */
    <T> T download(URI url, Receiver<T> receiver) throws IOException {
        URI target = url;
        for (int redirectCount = 0; redirectCount <= MAX_REDIRECTS; redirectCount++) {
            urlPolicy.validate(target);
            try (CloseableHttpResponse response = open(target)) {
                int status = response.getStatusLine().getStatusCode();
                if (isRedirect(status)) {
                    if (redirectCount == MAX_REDIRECTS) {
                        throw badGateway("外部文档下载重定向次数超过限制");
                    }
                    target = redirectedAddress(target, response.getFirstHeader("Location"));
                    continue;
                }
                if (status != 200) {
                    throw badGateway("外部文档服务返回 HTTP " + status);
                }
                return receive(response.getEntity(), receiver);
            }
        }
        throw badGateway("外部文档下载重定向次数超过限制");
    }

    private CloseableHttpResponse open(URI url) {
        try {
            return client.execute(new HttpGet(url));
        } catch (IOException e) {
            // URL 可能含外部临时签名，转换异常时不携带原始地址或响应。@author WangYunL
            throw badGateway("无法连接外部文档服务");
        }
    }

    private <T> T receive(HttpEntity entity, Receiver<T> receiver) throws IOException {
        if (entity == null || entity.getContentLength() == 0L) {
            throw badGateway("外部文档内容为空");
        }
        if (entity.getContentLength() > maxFileSizeBytes) {
            throw oversized();
        }
        Header contentEncoding = entity.getContentEncoding();
        Header contentType = entity.getContentType();
        boolean encoded = contentEncoding != null && !IDENTITY_ENCODING.equalsIgnoreCase(contentEncoding.getValue().trim());
        boolean errorPage = contentType != null && isErrorPage(contentType.getValue());
        if (encoded || errorPage) {
            throw badGateway("外部服务返回的内容不是可下载文档");
        }
        try (PushbackInputStream input = new PushbackInputStream(
            new LimitedRemoteStream(openStream(entity), maxFileSizeBytes, entity.getContentLength()))) {
            int first = input.read();
            if (first < 0) {
                throw badGateway("外部文档内容为空");
            }
            input.unread(first);
            return receiver.receive(input);
        }
    }

    private static InputStream openStream(HttpEntity entity) {
        try {
            return entity.getContent();
        } catch (IOException e) {
            throw badGateway("无法读取外部文档");
        }
    }

    private static boolean isErrorPage(String value) {
        String mediaType = value.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        return "text/html".equals(mediaType) || "application/xhtml+xml".equals(mediaType)
            || "application/json".equals(mediaType);
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static URI redirectedAddress(URI previous, Header location) {
        if (location == null || location.getValue().trim().isEmpty()) {
            throw badGateway("外部文档服务未返回重定向地址");
        }
        try {
            return previous.resolve(location.getValue().trim());
        } catch (IllegalArgumentException e) {
            throw badGateway("外部文档服务返回的重定向地址无效");
        }
    }

    private static ResponseStatusException oversized() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "外部文档超过大小限制");
    }

    private static ResponseStatusException badGateway(String message) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, message);
    }

    @PreDestroy
    public void close() throws IOException {
        client.close();
    }

    /** 下载响应中的源文件只在接收回调期间有效。@author WangYunL */
    @FunctionalInterface
    interface Receiver<T> {
        /**
         * 在响应仍可读时完整消费文件流。
         *
         * @param input 外部文件流
         * @return 文件落盘或预览准备结果
         * @throws IOException 文件交接失败
         * @author WangYunL
         */
        T receive(InputStream input) throws IOException;
    }

    /** 对未声明长度的响应仍逐块计数，声明长度不足也不允许落盘。@author WangYunL */
    private static final class LimitedRemoteStream extends FilterInputStream {
        private final long maximum;
        private final long expected;
        private long received;

        private LimitedRemoteStream(InputStream input, long maximum, long expected) {
            super(input);
            this.maximum = maximum;
            this.expected = expected;
        }

        @Override
        public int read() {
            int value;
            try {
                value = in.read();
            } catch (IOException e) {
                throw badGateway("外部文档读取中断");
            }
            measure(value < 0 ? -1 : 1);
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            int count;
            try {
                count = in.read(buffer, offset, length);
            } catch (IOException e) {
                throw badGateway("外部文档读取中断");
            }
            measure(count);
            return count;
        }

        private void measure(int count) {
            if (count < 0) {
                if (expected >= 0 && expected != received) {
                    throw badGateway("外部文档下载不完整");
                }
                return;
            }
            received += count;
            if (received > maximum) {
                throw oversized();
            }
        }
    }
}
