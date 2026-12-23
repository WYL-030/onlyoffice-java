package com.onlyoffice.presentation.slide;

import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.web.DownloadResponses;

import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import javax.servlet.http.HttpServletResponse;

/** 从授权后的 PPTX 快照核对备注页数量，并在版本一致时交付副本。@author WangYunL */
@Service
final class PresentationNotesCopies {
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    private final LocalDocumentStore documents;
    private final Semaphore processing = new Semaphore(1);

    PresentationNotesCopies(LocalDocumentStore documents) {
        this.documents = documents;
    }

    Summary summary(LocalDocumentStore.Document document) throws IOException {
        return fromSnapshot(document, (path, notes) -> new Summary(DocumentDigest.sha256(path), notes.count(), notes.signed()));
    }

    void download(LocalDocumentStore.Document document, String expected, HttpServletResponse response) throws IOException {
        if (!REVISION.matcher(expected).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先读取演示文稿备注信息");
        }
        Path output = fromSnapshot(document, (path, notes) -> {
            if (!expected.equals(DocumentDigest.sha256(path))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "演示文稿已更新，请重新检查备注");
            }
            if (notes.signed()) {
                throw new ResponseStatusException(HttpStatus.LOCKED, "演示文稿含包级数字签名，修改备注会使签名失效");
            }
            if (notes.count() == 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "此演示文稿没有可移除的备注页");
            }
            return write(notes, path.getParent());
        });
        try {
            String stem = document.getName().substring(0, document.getName().lastIndexOf('.'));
            DownloadResponses.sendAttachment(response, stem + "-无演讲者备注.pptx", document.format().mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    private Path write(PresentationNotesCopyPackage notes, Path directory) throws IOException, OpenXML4JException {
        Path output = Files.createTempFile(directory, "pptx-notes-copy-", ".snapshot");
        boolean ready = false;
        try {
            notes.write(output);
            try (InputStream input = Files.newInputStream(output); OPCPackage verified = OPCPackage.open(input)) {
                if (!new PresentationNotesCopyPackage(verified).clean()) {
                    throw new IOException("产物仍含备注部件");
                }
            }
            ready = true;
            return output;
        } finally {
            if (!ready) {
                Files.deleteIfExists(output);
            }
        }
    }

    /** 快照可能是硬链接，从输入流载入，显式放弃 OPC 内存更改。@author WangYunL */
    private <T> T fromSnapshot(LocalDocumentStore.Document document, Work<T> work) throws IOException {
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有演示文稿正在处理备注，请稍后重试");
        }
        try {
            Path path = documents.snapshot(document, UUID.randomUUID().toString().replace("-", ""));
            try {
                PresentationSlideMap.validateArchive(path);
                try (InputStream input = Files.newInputStream(path)) {
                    OPCPackage source = OPCPackage.open(input);
                    try {
                        return work.apply(path, new PresentationNotesCopyPackage(source));
                    } finally {
                        source.revert();
                    }
                }
            } catch (OpenXML4JException | IOException | IllegalArgumentException failure) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法处理此演示文稿的备注页", failure);
            } finally {
                Files.deleteIfExists(path);
            }
        } finally {
            processing.release();
        }
    }

    /** 报告仅提供数量、快照版本和签名状态。@author WangYunL */
    static final class Summary {
        public final String revision;
        public final int notesPages;
        public final boolean signed;

        private Summary(String revision, int notesPages, boolean signed) {
            this.revision = revision;
            this.notesPages = notesPages;
            this.signed = signed;
        }
    }

    /** 在受控快照上执行读取或另存操作。@author WangYunL */
    @FunctionalInterface
    private interface Work<T> {
        /**
         * 使用本次快照及其备注部件执行操作。
         *
         * @param path 已冻结的源文件
         * @param notes 已载入的备注部件
         * @return 摘要或已验证副本
         * @throws IOException 读取或写入文件失败
         * @throws OpenXML4JException 无法解析包部件
         */
        T apply(Path path, PresentationNotesCopyPackage notes) throws IOException, OpenXML4JException;
    }
}
