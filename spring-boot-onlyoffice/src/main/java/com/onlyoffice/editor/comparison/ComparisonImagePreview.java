package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.MarkedComparisonPreviews;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Path;

/** 按差异编号和侧边从已核验的源快照读取对应图片。@author WangYunL */
@Service
class ComparisonImagePreview {
    private static final long MAX_BYTES = 16 * 1024L * 1024;
    private static final String REVISED = "revised";
    private final MarkedComparisonPreviews marked;

    ComparisonImagePreview(MarkedComparisonPreviews marked) {
        this.marked = marked;
    }

    ResponseEntity<byte[]> image(EditorSessions.PreviewPair sources, JsonNode request) throws IOException {
        String side = request.path("side").asText("");
        boolean original = "original".equals(side);
        if (!original && !REVISED.equals(side)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择图片所在文档");
        }
        String change = request.path("changeId").asText("");
        if (change.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择图片差异");
        }
        EditorSessions.MarkedPair copies = marked.markedFiles(sources);
        String entry = copies.manifest.imagePart(change, original);
        if (entry == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该侧没有可直接对照的内嵌图片");
        }
        Path snapshot = (original ? sources.original : sources.revised).snapshot;
        byte[] bytes = read(snapshot, entry);
        MediaType type = ComparisonImageFormat.read(bytes);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header("X-Content-Type-Options", "nosniff").contentType(type).contentLength(bytes.length).body(bytes);
    }

    private byte[] read(Path snapshot, String name) throws IOException {
        try (ZipFile input = new ZipFile(snapshot.toFile())) {
            ZipArchiveEntry entry = input.getEntry(name);
            if (entry == null || entry.isDirectory() || entry.getSize() < 1) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该图片在比较快照中不可用");
            }
            if (entry.getSize() > MAX_BYTES) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "图片文件超过对照上限，可在 Word 中查看");
            }
            byte[] bytes = new byte[(int) entry.getSize()];
            try (DataInputStream image = new DataInputStream(input.getInputStream(entry))) {
                image.readFully(bytes);
                if (image.read() >= 0) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "图片部件长度异常");
                }
            }
            return bytes;
        }
    }
}
