package com.onlyoffice.conversion;

import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.integration.documentserver.DocumentServerClient;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;

/** 使用不可变源快照生成可编辑副本，转换失败不发布文件。@author WangYunL */
@Service
class EditableCopyService {
    private final ConversionSourceStore sources;
    private final DocumentServerClient server;
    private final LocalDocumentStore documents;

    EditableCopyService(ConversionSourceStore sources, DocumentServerClient server, LocalDocumentStore documents) {
        this.sources = sources;
        this.server = server;
        this.documents = documents;
    }

    LocalDocumentStore.Document create(LocalDocumentStore.Document document) throws IOException {
        DocumentFormat target = document.format().editableCopyFormat();
        if (target == null) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "该格式没有可用的编辑副本转换");
        }
        return create(document, target, null);
    }

    /** 批量入口沿用现有签名取件、转换下载和文件库发布。@author WangYunL */
    LocalDocumentStore.Document create(LocalDocumentStore.Document document, DocumentFormat target, String resultId) throws IOException {
        try (Output output = prepare(document, target, resultId != null)) {
            return resultId == null ? documents.publishConvertedCopy(output.path, output.name, target)
                : documents.publishConvertedCopy(output.path, output.name, target, resultId);
        } catch (IOException | IllegalArgumentException failure) {
            String reason = resultId == null ? "文档服务未能生成可编辑副本" : "文档服务未能生成目标格式，请检查源文件";
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, reason);
        }
    }

    /** 临时下载及副本发布共用签名转换，成品由调用方按用途处理。@author WangYunL */
    Output prepare(LocalDocumentStore.Document document, DocumentFormat target, boolean validateSource) throws IOException {
        String name = document.getName().substring(0, document.getName().lastIndexOf('.'));
        String outputName = documents.conversionName(name, target);
        try (ConversionSourceStore.Source source = sources.registerDocument(document)) {
            // 电子书进入转换器前也核对其容器及包文档入口。@author WangYunL
            boolean validateOffice = validateSource && source.format.editable();
            if (source.format == DocumentFormat.EPUB || validateOffice) {
                documents.validateOfficeSource(source.path, source.format);
            }
            Path temp = target == DocumentFormat.PDF ? sources.createResultFile() : sources.createComparisonFile();
            boolean complete = false;
            try {
                String outputUrl = server.convert(source.key, sources.sourceUrl(source), source.format, target, outputName);
                server.download(outputUrl, (input, bytes) -> sources.copyLimited(input, temp, bytes));
                complete = true;
                return new Output(outputName, temp);
            } finally {
                if (!complete) {
                    sources.removeFile(temp);
                }
            }
        }
    }

    /** 生成后的临时文件随本次业务响应关闭，失败也清理。@author WangYunL */
    final class Output implements AutoCloseable {
        final String name;
        final Path path;

        private Output(String name, Path path) {
            this.name = name;
            this.path = path;
        }

        @Override
        public void close() {
            sources.removeFile(path);
        }
    }
}
