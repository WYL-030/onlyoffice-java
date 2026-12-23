package com.onlyoffice.pdf.page;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.version.DocumentRevisionArchive;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

/** 从普通文件库读取稳定的 PDF 快照，按用户指定的顺序发布独立文件。@author WangYunL */
@Service
class PdfPageAssembly {
    private static final String PDF_SUFFIX = ".pdf";
    private static final char PATH_SEPARATOR = '/';
    private static final char WINDOWS_PATH_SEPARATOR = '\\';
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reports;
    private final OnlyOfficeProperties properties;
    private final PdfPrintedContents printedDirectory;
    private final Semaphore processing = new Semaphore(1);

    PdfPageAssembly(LocalDocumentStore store, ReportDocumentAccess reports, OnlyOfficeProperties properties,
                    PdfPrintedContents printedDirectory) {
        this.store = store;
        this.reports = reports;
        this.properties = properties;
        this.printedDirectory = printedDirectory;
    }

    List<LocalDocumentStore.Document> sources() throws IOException {
        Set<String> managed = reports.managedDocumentIds();
        return store.list().stream()
            .filter(file -> file.format() == DocumentFormat.PDF && !file.isInternal() && !managed.contains(file.getId()))
            .collect(Collectors.toList());
    }

    Map<String, Object> describe(String id) throws IOException {
        LocalDocumentStore.Document source = requireSource(id);
        verifyBytes(source.getSize());
        Path snapshot = snapshot(source);
        try (PDDocument pdf = PdfPageContent.open(snapshot)) {
            verifyBytes(Files.size(snapshot));
            int pages = PdfPageContent.requirePageCount(pdf);
            Map<String, Object> meta = new LinkedHashMap<>(4);
            meta.put("pageCount", pages);
            meta.put("revision", DocumentDigest.sha256(snapshot));
            addChapters(pdf, pages, meta);
            return meta;
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }

    /** 缩略图只读取与当前选页清单版本一致的快照，调用者在响应完成后清理。@author WangYunL */
    Path previewSnapshot(String id, String revision) throws IOException {
        if (!DocumentRevisionArchive.validDigest(revision)) {
            throw PdfPagePlan.invalid("请重新读取来源 PDF 的页数");
        }
        LocalDocumentStore.Document source = requireSource(id);
        verifyBytes(source.getSize());
        Path file = snapshot(source);
        boolean ready = false;
        try {
            verifyBytes(Files.size(file));
            PdfPageSnapshots.requireRevision(revision, DocumentDigest.sha256(file));
            ready = true;
            return file;
        } finally {
            if (!ready) {
                Files.deleteIfExists(file);
            }
        }
    }

    /** 章节读取失败时仍允许手工选页和关闭导航保留后整理。@author WangYunL */
    private void addChapters(PDDocument pdf, int pages, Map<String, Object> meta) {
        try {
            PdfNavigationOutlines outlines = new PdfNavigationOutlines(new PdfNavigationTargets(pdf));
            meta.put("chapters", PdfNavigationOutlines.chapters(outlines.read(pdf), pages));
        } catch (IOException | ResponseStatusException ignored) {
            meta.put("outlineNotice", "源目录无法读取，可手工选页并关闭目录保留。");
        }
    }

    AssemblyResult assemble(JsonNode request) throws IOException {
        String operation = PdfPagePlan.requireUuid(request.path("operationId"), "页面整理操作标识无效");
        return merge(request, plan -> publish(operation, plan));
    }

    /** 临时下载与保存使用相同的来源验证及排版。@author WangYunL */
    String download(JsonNode request, Path target) throws IOException {
        return merge(request, plan -> {
            renderMerged(target, plan);
            return plan.name;
        });
    }

    private <T> T merge(JsonNode request, MergeDestination<T> destination) throws IOException {
        String name = resultName(request.path("name").asText());
        boolean preserveNavigation = PdfPagePlan.preserveNavigation(request);
        boolean groupBookmarks = PdfPagePlan.groupBookmarks(request);
        boolean printedContents = PdfPagePlan.printedContents(request);
        boolean duplexFront = PdfPagePlan.duplexFront(request);
        PdfUniformPaper paper = PdfUniformPaper.read(request);
        PdfPageNumbering numbering = PdfPageNumbering.read(request);
        List<PdfPagePlan.Group> selected = PdfPagePlan.groups(request);
        PdfScanInterleave interleave = PdfScanInterleave.read(request, selected);
        if (duplexFront && interleave != null) {
            throw PdfPagePlan.invalid("正反面交错与每组来源从正面开始只能选择一项");
        }
        List<PdfPagePlan.Group> groups = interleave == null ? selected : interleave.groups;
        Map<String, List<Integer>> slotsBySource = slotsBySource(groups);
        acquire();
        try {
            List<LocalDocumentStore.Document> sources = checkedSources(slotsBySource.keySet());
            List<String> titles = groupBookmarks || printedContents ? PdfAssemblyOutline.titles(groups, sources) : Collections.emptyList();
            PdfAssemblyOutline outline = new PdfAssemblyOutline(preserveNavigation, titles, groupBookmarks, printedContents);
            int total = groups.stream().mapToInt(PdfPagePlan.Group::count).sum();
            OutputOptions options = new OutputOptions(outline, numbering.file(0, total), duplexFront, paper, interleave);
            return destination.write(new MergePlan(name, groups, slotsBySource, sources, numbering, options));
        } finally {
            processing.release();
        }
    }

    /** 按原组或成品页数生成 PDF，共用经过授权且冻结的来源。@author WangYunL */
    String split(JsonNode request, Path target) throws IOException {
        if (PdfScanInterleave.requested(request)) {
            throw PdfPagePlan.invalid("正反面交错仅用于合并 PDF");
        }
        if (PdfPagePlan.duplexFront(request)) {
            throw PdfPagePlan.invalid("双面正面起始设置仅用于合并 PDF");
        }
        String name = PdfPageSplitArchive.name(request.path("name").asText(""));
        boolean preserveNavigation = PdfPagePlan.preserveNavigation(request);
        PdfPageNumbering numbering = PdfPageNumbering.read(request);
        PdfUniformPaper paper = PdfUniformPaper.read(request);
        List<PdfPagePlan.Group> groups = PdfPagePlan.groups(request);
        int total = groups.stream().mapToInt(PdfPagePlan.Group::count).sum();
        List<PdfOutputPartitions.Part> parts = PdfOutputPartitions.read(request, groups, total);
        acquire();
        try (PdfPageSnapshots files = new PdfPageSnapshots(store, properties.maxFileSizeBytes())) {
            files.capture(checkedSources(slotsBySource(groups).keySet()));
            List<PDRectangle> sizes = PdfBlankPages.sizes(groups, files);
            List<String> titles = parts.stream().map(part -> part.title).collect(Collectors.toList());
            PdfPageSplitArchive.write(target, name, titles, properties.maxFileSizeBytes(), (index, path) -> {
                PdfOutputPartitions.Part part = parts.get(index);
                render(path, part.groups, slotsBySource(part.groups), files, part.sizes(sizes),
                    new OutputOptions(new PdfAssemblyOutline(preserveNavigation, Collections.emptyList(), false, false),
                        numbering.file(part.offset, total), false, paper, null));
            });
            return name;
        } finally {
            processing.release();
        }
    }

    private Map<String, List<Integer>> slotsBySource(List<PdfPagePlan.Group> groups) {
        Map<String, List<Integer>> slotsBySource = new LinkedHashMap<>();
        for (int index = 0; index < groups.size(); index++) {
            PdfPagePlan.Group group = groups.get(index);
            if (group.blank == null) {
                slotsBySource.computeIfAbsent(group.id, key -> new ArrayList<>()).add(index);
            }
        }
        return slotsBySource;
    }

    private void acquire() {
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "PDF 整理正在处理，请稍后重试");
        }
    }

    private AssemblyResult publish(String operation, MergePlan plan) throws IOException {
        OutputOptions options = plan.options;
        String id = resultId(operation, plan.name, plan.groups, options.outline, plan.numbering,
            options.duplexFront, options.paper, options.interleave);
        LocalDocumentStore.Document existing = store.findConversionResult(id);
        if (existing != null) {
            try (PDDocument saved = PdfPageContent.open(existing.content())) {
                return new AssemblyResult(existing, saved.getNumberOfPages());
            }
        }
        Path staged = Files.createTempFile("office-pdf-pages-", PDF_SUFFIX);
        try {
            int pagesWritten = renderMerged(staged, plan);
            LocalDocumentStore.Document document = store.publishConvertedCopy(staged, plan.name, DocumentFormat.PDF, id);
            return new AssemblyResult(document, pagesWritten);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private int renderMerged(Path target, MergePlan plan) throws IOException {
        try (PdfPageSnapshots files = new PdfPageSnapshots(store, properties.maxFileSizeBytes())) {
            files.capture(plan.sources);
            int pagesWritten = render(target, plan.groups, plan.slots, files, PdfBlankPages.sizes(plan.groups, files), plan.options);
            verifyBytes(Files.size(target));
            return pagesWritten;
        }
    }

    private List<LocalDocumentStore.Document> checkedSources(Set<String> ids) throws IOException {
        List<LocalDocumentStore.Document> sources = new ArrayList<>(ids.size());
        long total = 0;
        for (String sourceId : ids) {
            LocalDocumentStore.Document source = requireSource(sourceId);
            total += source.getSize();
            verifyBytes(total);
            sources.add(source);
        }
        return sources;
    }

    /** 同一个输出中的各组按原始清单顺序组装，源页缓存按来源释放。@author WangYunL */
    private int render(Path path, List<PdfPagePlan.Group> groups, Map<String, List<Integer>> slotsBySource,
                       PdfPageSnapshots sources, List<PDRectangle> blankSizes, OutputOptions options) throws IOException {
        List<List<PDPage>> output = new ArrayList<>(groups.size());
        for (int slot = 0; slot < groups.size(); slot++) {
            output.add(new ArrayList<>());
        }
        try (PDDocument target = new PDDocument(IOUtils.createTempFileOnlyStreamCache())) {
            for (Map.Entry<String, List<Integer>> entry : slotsBySource.entrySet()) {
                PdfPageSnapshots.Source source = sources.get(entry.getKey());
                String section = slotsBySource.size() > 1 ? source.name : null;
                copySource(target, source, groups, entry.getValue(), output, section, options);
            }
            PdfPrintedContents.Prepared directory = printedDirectory.prepare(target, options.outline.printTitles(), groups,
                options.numbers, options.paper);
            PdfAssemblyPlacement placement;
            if (options.interleave == null) {
                placement = new PdfAssemblyPlacement(groups, directory.pageCount(), options.duplexFront);
                assemblePages(target, groups, output, blankSizes, placement, directory, options.paper);
            } else {
                placement = options.interleave.placement(directory.pageCount());
                options.interleave.assemble(target, output, placement, directory);
            }
            options.outline.publish(target, output);
            options.numbers.apply(target, placement);
            directory.prepend(target, output, placement, options.numbers);
            target.save(path.toFile());
            return target.getNumberOfPages();
        }
    }

    /** 补页追加在前一张实体纸的背面，并使用前页可视尺寸。@author WangYunL */
    private void assemblePages(PDDocument target, List<PdfPagePlan.Group> groups, List<List<PDPage>> output,
                               List<PDRectangle> blankSizes, PdfAssemblyPlacement placement,
                               PdfPrintedContents.Prepared directory, PdfUniformPaper paper) {
        PDPage previous = null;
        for (int index = 0; index < groups.size(); index++) {
            PdfPagePlan.Group group = groups.get(index);
            List<PDPage> pages = output.get(index);
            if (placement.paddingBefore(index)) {
                PDPage back = previous == null ? directory.blankBackingPage() : new PDPage(PdfBlankPages.visualPaper(previous, 0));
                target.addPage(back);
            }
            if (group.blank != null) {
                PDRectangle size = blankSizes.get(index);
                if (paper != null) {
                    size = paper.size(size.getWidth() > size.getHeight());
                }
                for (int page = 0; page < group.blank.count; page++) {
                    pages.add(new PDPage(new PDRectangle(size.getWidth(), size.getHeight())));
                }
            }
            pages.forEach(target::addPage);
            previous = pages.get(pages.size() - 1);
        }
    }

    private void copySource(PDDocument target, PdfPageSnapshots.Source source, List<PdfPagePlan.Group> groups, List<Integer> slots,
                            List<List<PDPage>> output, String section, OutputOptions options) throws IOException {
        try (PDDocument reader = PdfPageContent.open(source.path)) {
            int pageCount = PdfPageContent.requirePageCount(reader);
            target.setVersion(Math.max(target.getVersion(), reader.getVersion()));
            PdfPageContent copier = new PdfPageContent(target);
            PdfPaperFitter fitter = options.paper == null ? null : new PdfPaperFitter(target, options.paper);
            Map<PDPage, PdfPaperPlacement> locations = new IdentityHashMap<>();
            Map<Integer, PDPage> firstCopies = new LinkedHashMap<>();
            for (int slot : slots) {
                PdfPagePlan.Group group = groups.get(slot);
                source.requireRevision(group.revision);
                for (int page : group.pages) {
                    if (page > pageCount) {
                        throw PdfPagePlan.invalid("第 " + page + " 页超出源 PDF 的 " + pageCount + " 页");
                    }
                    PDPage sourcePage = reader.getPage(page - 1);
                    PDPage copy = fitter == null ? copier.copy(sourcePage, page, group.rotation)
                        : fitter.copy(reader, sourcePage, page, group.rotation, locations);
                    output.get(slot).add(copy);
                    firstCopies.putIfAbsent(page, copy);
                }
            }
            PDOutlineNode outline = options.outline.originals();
            if (outline != null) {
                if (options.interleave != null && slots.size() > 1) {
                    firstCopies = options.interleave.firstCopies(output);
                }
                retainNavigation(reader, groups, slots, output, outline, section, firstCopies, locations);
            }
        }
    }

    /** 所有选中页都就位后回填跳转，避免链接指向未复制或错误的页。@author WangYunL */
    private void retainNavigation(PDDocument reader, List<PdfPagePlan.Group> groups, List<Integer> slots,
                                  List<List<PDPage>> output, PDOutlineNode outline, String section,
                                  Map<Integer, PDPage> firstCopies, Map<PDPage, PdfPaperPlacement> locations) throws IOException {
        PdfNavigationTargets destinations = new PdfNavigationTargets(reader);
        PdfNavigationLinks links = new PdfNavigationLinks(reader, destinations);
        for (int slot : slots) {
            links.copyGroup(groups.get(slot).pages, output.get(slot), firstCopies, locations);
        }
        PdfNavigationOutlines.attach(outline, new PdfNavigationOutlines(destinations).read(reader), firstCopies, section, locations);
    }

    private LocalDocumentStore.Document requireSource(String id) throws IOException {
        LocalDocumentStore.Document source = store.require(id);
        SessionIdentity.requireRead(reports, id, source.isInternal());
        if (source.isInternal() || reports.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "报告文件请沿用报告流程");
        }
        if (source.format() != DocumentFormat.PDF) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "页面整理仅支持 PDF 文件");
        }
        return source;
    }

    private void verifyBytes(long size) {
        if (size > properties.maxFileSizeBytes()) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "源 PDF 总大小和结果大小均须在文件库大小上限内");
        }
    }

    private Path snapshot(LocalDocumentStore.Document document) throws IOException {
        return store.snapshot(document, UUID.randomUUID().toString().replace("-", ""));
    }

    private String resultName(String requested) {
        String name = requested.trim();
        if (name.toLowerCase(Locale.ROOT).endsWith(PDF_SUFFIX)) {
            name = name.substring(0, name.length() - PDF_SUFFIX.length()).trim();
        }
        if (name.isEmpty() || name.indexOf(PATH_SEPARATOR) >= 0 || name.indexOf(WINDOWS_PATH_SEPARATOR) >= 0
            || name.codePoints().anyMatch(Character::isISOControl)
            || name.length() + PDF_SUFFIX.length() > LocalDocumentStore.MAX_FILENAME_LENGTH) {
            throw PdfPagePlan.invalid("请填写有效的结果文件名");
        }
        return name + PDF_SUFFIX;
    }

    /** 本次操作与页面内容共同确定结果 ID，重试时取回已有结果。@author WangYunL */
    private String resultId(String operation, String name, List<PdfPagePlan.Group> groups, PdfAssemblyOutline outline,
                            PdfPageNumbering numbers, boolean duplexFront, PdfUniformPaper paper, PdfScanInterleave interleave) {
        StringBuilder identity = new StringBuilder("pdf-pages\n").append(SessionIdentity.username()).append('\n')
            .append(operation).append('\n').append(name);
        for (PdfPagePlan.Group group : groups) {
            if (group.blank == null) {
                identity.append('\n').append(group.id).append('/').append(group.revision).append('/')
                    .append(group.rotation).append('/').append(group.pages);
            } else {
                group.blank.appendIdentity(identity);
            }
        }
        outline.appendIdentity(identity);
        numbers.appendIdentity(identity);
        if (duplexFront) {
            identity.append("\nduplex-front");
        }
        if (paper != null) {
            paper.appendIdentity(identity);
        }
        if (interleave != null) {
            interleave.appendIdentity(identity);
        }
        return UUID.nameUUIDFromBytes(identity.toString().getBytes(StandardCharsets.UTF_8)).toString();
    }

    /** 保存和下载取得同一套已校验的合并配置。@author WangYunL */
    private static final class MergePlan {
        final String name;
        final List<PdfPagePlan.Group> groups;
        final Map<String, List<Integer>> slots;
        final List<LocalDocumentStore.Document> sources;
        final PdfPageNumbering numbering;
        final OutputOptions options;

        MergePlan(String name, List<PdfPagePlan.Group> groups, Map<String, List<Integer>> slots,
                  List<LocalDocumentStore.Document> sources, PdfPageNumbering numbering, OutputOptions options) {
            this.name = name;
            this.groups = groups;
            this.slots = slots;
            this.sources = sources;
            this.numbering = numbering;
            this.options = options;
        }
    }

    /** 在同一处理配额内生成并交付合并结果。@author WangYunL */
    private interface MergeDestination<T> {
        /**
         * 按合并计划返回文件库记录或附件名称。
         *
         * @param plan 已验证的合并设置
         * @return 请求对应的结果
         * @throws IOException 读写合并文件失败
         * @author WangYunL
         */
        T write(MergePlan plan) throws IOException;
    }

    /** 合并和拆分共用的成品设置，各流程单独决定文档内导航范围。@author WangYunL */
    private static final class OutputOptions {
        final PdfAssemblyOutline outline;
        final PdfPageNumbering.FileSequence numbers;
        final boolean duplexFront;
        final PdfUniformPaper paper;
        final PdfScanInterleave interleave;

        OutputOptions(PdfAssemblyOutline outline, PdfPageNumbering.FileSequence numbers, boolean duplexFront,
                      PdfUniformPaper paper, PdfScanInterleave interleave) {
            this.outline = outline;
            this.numbers = numbers;
            this.duplexFront = duplexFront;
            this.paper = paper;
            this.interleave = interleave;
        }
    }

    /** 成品响应延续文件库字段，另带实际保存的物理页数。@author WangYunL */
    static final class AssemblyResult {
        @JsonUnwrapped
        public final LocalDocumentStore.Document document;
        public final int pageCount;

        AssemblyResult(LocalDocumentStore.Document document, int pageCount) {
            this.document = document;
            this.pageCount = pageCount;
        }
    }
}
