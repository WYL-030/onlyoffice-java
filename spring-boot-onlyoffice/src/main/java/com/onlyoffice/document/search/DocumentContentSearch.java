package com.onlyoffice.document.search;

import com.onlyoffice.document.folder.LibraryFolderScope;
import com.onlyoffice.document.folder.LibraryFolderService;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 对普通文件库分批检索，并缓存经文件状态验证的文本供重复查询。@author WangYunL */
@Service
class DocumentContentSearch {
    private static final int BATCH_SIZE = 16;
    private static final long BATCH_TIME_NANOS = TimeUnit.SECONDS.toNanos(2);
    private static final int CACHE_FILES = 48;
    private static final int KEYWORD_LIMIT = 100;
    private static final String ALL_TYPES = "all";
    private static final Pattern ID = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reports;
    private final LibraryFolderService library;
    private final Semaphore scan = new Semaphore(1);
    private final Map<String, Entry> cache = new LinkedHashMap<>(CACHE_FILES, 0.75f, true);

    DocumentContentSearch(LocalDocumentStore store, ReportDocumentAccess reports, LibraryFolderService library) {
        this.store = store;
        this.reports = reports;
        this.library = library;
    }

    /** 同一批候选先按目录和格式筛选，再沿用正文缓存、进度与游标。@author WangYunL */
    Map<String, Object> find(String phrase, String format, String after, String folder, boolean includeSubfolders) throws IOException {
        String keyword = SearchableDocumentText.normalize(phrase);
        if (keyword.isEmpty() || keyword.length() > KEYWORD_LIMIT || keyword.codePoints().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 " + KEYWORD_LIMIT + " 个字符的关键词");
        }
        if (!ALL_TYPES.equals(format) && !DocumentSearchExtractor.supports(format)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选文件类型不支持正文检索");
        }
        if (!after.isEmpty() && !ID.matcher(after).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "检索位置无效，请重新搜索");
        }
        if (!scan.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "正文检索正在处理另一批文件，请稍后继续");
        }
        try {
            Pattern literal = Pattern.compile(Pattern.quote(keyword), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            LibraryFolderScope scope = folder.isEmpty() ? null : library.readScope(folder, includeSubfolders);
            return scan(literal, format, after, scope);
        } finally {
            scan.release();
        }
    }

    private Map<String, Object> scan(Pattern phrase, String format, String after, LibraryFolderScope scope) throws IOException {
        List<LocalDocumentStore.Document> candidates = library.sharedDocuments().stream()
            .filter(file -> scope == null || scope.pathFor(file.getId()) != null)
            .filter(file -> DocumentSearchExtractor.supports(file.format()))
            .filter(file -> ALL_TYPES.equals(format) || format.equals(file.getFileType()))
            .sorted(Comparator.comparing(LocalDocumentStore.Document::getId))
            .collect(Collectors.toList());
        int previous = 0;
        while (previous < candidates.size() && candidates.get(previous).getId().compareTo(after) <= 0) {
            previous++;
        }
        int limit = Math.min(previous + BATCH_SIZE, candidates.size());
        int scanned = previous;
        int partial = 0;
        int skipped = 0;
        List<Map<String, Object>> hits = new ArrayList<>();
        long start = System.nanoTime();
        while (scanned < limit) {
            LocalDocumentStore.Document file = candidates.get(scanned++);
            SearchableDocumentText found = textFor(file);
            if (found.unavailable || reports.isManagedDocument(file.getId())) {
                skipped++;
            } else {
                if (found.partial) {
                    partial++;
                }
                Map<String, Object> hit = found.match(phrase);
                if (hit != null) {
                    hit.put("file", file);
                    if (scope != null) {
                        hit.put("folderPath", scope.pathFor(file.getId()));
                    }
                    hits.add(hit);
                }
            }
            if (System.nanoTime() - start >= BATCH_TIME_NANOS) {
                break;
            }
        }
        Map<String, Object> result = new LinkedHashMap<>(6);
        result.put("matches", hits);
        result.put("total", candidates.size());
        result.put("checked", scanned - previous);
        result.put("partial", partial);
        result.put("skipped", skipped);
        result.put("next", scanned < candidates.size() ? candidates.get(scanned - 1).getId() : null);
        return result;
    }

    /** 更新后按照时间、长度与文件标识重提取，只为已验证的当前原件入缓存。@author WangYunL */
    private SearchableDocumentText textFor(LocalDocumentStore.Document file) {
        try {
            BasicFileAttributes before = attributes(file);
            Entry saved = cache.get(file.getId());
            if (saved != null && sameFile(before, saved.attributes)) {
                return saved.text;
            }
            if (before.size() <= DocumentSearchExtractor.MAX_FILE_BYTES) {
                Path snapshot = store.snapshot(file, UUID.randomUUID().toString().replace("-", ""));
                try {
                    SearchableDocumentText text = DocumentSearchExtractor.read(snapshot, file.format());
                    if (sameFile(before, attributes(file))) {
                        cache.put(file.getId(), new Entry(before, text));
                        if (cache.size() > CACHE_FILES) {
                            cache.remove(cache.keySet().iterator().next());
                        }
                        return text;
                    }
                } finally {
                    Files.deleteIfExists(snapshot);
                }
            }
        } catch (IOException failure) {
            // 当前文件暂时不可用，保留批次中的其他结果。@author WangYunL
        }
        SearchableDocumentText unavailable = new SearchableDocumentText();
        unavailable.unavailable = true;
        return unavailable;
    }

    private static BasicFileAttributes attributes(LocalDocumentStore.Document file) throws IOException {
        return Files.readAttributes(file.content(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static boolean sameFile(BasicFileAttributes first, BasicFileAttributes second) {
        return first.size() == second.size() && first.lastModifiedTime().equals(second.lastModifiedTime())
            && first.creationTime().equals(second.creationTime()) && Objects.equals(first.fileKey(), second.fileKey());
    }

    /** 缓存只保留文件属性及文本，照片和文档原件仍由文件库存放。@author WangYunL */
    private static final class Entry {
        final BasicFileAttributes attributes;
        final SearchableDocumentText text;

        Entry(BasicFileAttributes attributes, SearchableDocumentText text) {
            this.attributes = attributes;
            this.text = text;
        }
    }
}
