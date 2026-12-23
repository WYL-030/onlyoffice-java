package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.comparison.WordComparisonPagePdf;
import com.onlyoffice.document.metadata.WordPropertyComparison;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.version.DocumentRevisionLibrary;
import com.onlyoffice.editor.ComparisonChangeTarget;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.MarkedComparisonPreviews;
import com.onlyoffice.editor.OnlyOfficeEditorService;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.web.DownloadResponses;
import com.onlyoffice.word.comparison.ComparisonExportService;
import com.onlyoffice.word.comparison.ComparisonNavigation;
import com.onlyoffice.word.comparison.ComparisonSearchWindow;
import com.onlyoffice.word.comparison.ComparisonTableDetail;
import com.onlyoffice.word.comparison.ComparisonTextContext;
import com.onlyoffice.word.comparison.WordTextStatisticsComparison;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletResponse;

/** 文档库中两份 Word 原稿与修订稿的在线比较、离线下载入口。@author WangYunL */
@RestController
@RequestMapping("/api/onlyoffice/compare")
class DocumentComparisonController {
    private static final MediaType TABLE_XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final int CONTEXT_BATCH_SIZE = 100;
    private static final int MAX_PAGE_PAIRS = 50;
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reportAccess;
    private final OnlyOfficeEditorService editor;
    private final ComparisonExportService export;
    private final MarkedComparisonPreviews markedPreviews;
    private final DocumentRevisionLibrary revisions;
    private final ComparisonReviewService review;
    private final ComparisonImagePreview imagePreview;
    private final ComparisonTablePreview tablePreview;
    private final ComparisonRecentService recent;
    private final ComparisonPositionService position;
    private final ComparisonChangeTarget changeTarget;
    private final ComparisonWorkbookExport workbookExport;
    private final ComparisonWorkbookImport workbookImport;
    private final WordComparisonPagePdf pagePdf;

    DocumentComparisonController(LocalDocumentStore store, ReportDocumentAccess reportAccess,
                                 OnlyOfficeEditorService editor, ComparisonExportService export,
                                 MarkedComparisonPreviews markedPreviews, DocumentRevisionLibrary revisions,
                                 ComparisonReviewService review, ComparisonImagePreview imagePreview,
                                 ComparisonTablePreview tablePreview, ComparisonRecentService recent,
                                 ComparisonPositionService position, ComparisonChangeTarget changeTarget,
                                 ComparisonWorkbookExport workbookExport, ComparisonWorkbookImport workbookImport,
                                 WordComparisonPagePdf pagePdf) {
        this.store = store;
        this.reportAccess = reportAccess;
        this.editor = editor;
        this.export = export;
        this.markedPreviews = markedPreviews;
        this.revisions = revisions;
        this.review = review;
        this.imagePreview = imagePreview;
        this.tablePreview = tablePreview;
        this.recent = recent;
        this.position = position;
        this.changeTarget = changeTarget;
        this.workbookExport = workbookExport;
        this.workbookImport = workbookImport;
        this.pagePdf = pagePdf;
    }

    /** 返回原稿编辑器配置及 setRequestedDocument 需要的修订稿参数。@author WangYunL */
    @PostMapping("/preview")
    public Map<String, Object> preview(@RequestBody JsonNode request) throws IOException {
        ComparisonDocuments documents = ComparisonDocuments.resolve(request, store, reportAccess, revisions);
        String username = SessionIdentity.username();
        Map<String, Object> result = editor.comparisonPreview(documents, username);
        result.put("recent", recent.opened(documents.selection, username));
        return result;
    }

    /** 以当前比较的两份原始快照建立新方向，个人最近比较仍按方向记录。@author WangYunL */
    @PostMapping("/reverse")
    public ResponseEntity<Map<String, Object>> reverse(@RequestBody JsonNode request) throws IOException {
        EditorSessions.PreviewPair pair = markedSources(request);
        String username = SessionIdentity.username();
        Map<String, Object> data = editor.reverseComparison(pair, username);
        data.put("recent", recent.opened(ComparisonSelection.from(request).reversed(), username));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(data);
    }

    /** 返回带目录和书签的两栏标记配置，导航清单与画布取自相同的快照。@author WangYunL */
    @PostMapping("/marked-originals")
    public Map<String, Object> markedOriginals(@RequestBody JsonNode request) throws IOException {
        String pluginConfigUrl = ServletUriComponentsBuilder.fromCurrentContextPath()
            .path("/api/comparison-navigation/config.json").build().toUriString();
        return markedPreviews.config(markedSources(request), pluginConfigUrl);
    }

    /** 文档属性使用比较会话已校验的有序原件快照，不依赖画布生成。@author WangYunL */
    @PostMapping("/properties")
    public ResponseEntity<WordPropertyComparison.Result> properties(@RequestBody JsonNode request) throws IOException {
        EditorSessions.PreviewPair pair = markedSources(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(WordPropertyComparison.compare(pair.original.snapshot, pair.revised.snapshot));
    }

    /** 按本次比较的顺序统计两份原件，不重新读取文件库中的现稿。@author WangYunL */
    @PostMapping("/text-statistics")
    public ResponseEntity<WordTextStatisticsComparison> textStatistics(@RequestBody JsonNode request) throws IOException {
        EditorSessions.PreviewPair pair = markedSources(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(WordTextStatisticsComparison.compare(pair.original.snapshot, pair.revised.snapshot));
    }

    /** 由当前比较快照重新计算章节范围并生成 Excel 文件。@author WangYunL */
    @PostMapping("/text-statistics/export-xlsx")
    public void exportChapterStatistics(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        EditorSessions.PreviewPair pair = markedSources(request);
        ComparisonChapterWorkbookExport.download(pair, markedPreviews.markedFiles(pair).manifest, request, response);
    }

    /** 展开序号仍绑定有序快照与读取权限，避免读到现稿属性。@author WangYunL */
    @PostMapping("/properties/detail")
    public ResponseEntity<WordPropertyComparison.Row> propertyDetail(@RequestBody JsonNode request) throws IOException {
        JsonNode number = request.path("number");
        if (!number.isIntegralNumber() || !number.canConvertToInt()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "属性序号须为整数");
        }
        EditorSessions.PreviewPair pair = markedSources(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(WordPropertyComparison.detail(pair.original.snapshot, pair.revised.snapshot, number.intValue()));
    }

    /** CSV 批量展开仍核验同一比较的文件、方向和当前账号。@author WangYunL */
    @PostMapping("/properties/details")
    public ResponseEntity<List<WordPropertyComparison.Row>> propertyDetails(@RequestBody JsonNode request) throws IOException {
        JsonNode entries = request.path("numbers");
        if (!entries.isArray() || entries.isEmpty() || entries.size() > WordPropertyComparison.MAX_COMPARED_PROPERTIES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "属性序号列表无效");
        }
        List<Integer> numbers = new ArrayList<>(entries.size());
        for (JsonNode entry : entries) {
            if (!entry.isIntegralNumber() || !entry.canConvertToInt()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "属性序号须为整数");
            }
            numbers.add(entry.intValue());
        }
        EditorSessions.PreviewPair pair = markedSources(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(WordPropertyComparison.details(pair.original.snapshot, pair.revised.snapshot, numbers));
    }

    /** 完整属性搜索沿用比较快照授权，返回命中项的原序号。@author WangYunL */
    @PostMapping("/properties/search")
    public ResponseEntity<List<Integer>> searchProperties(@RequestBody JsonNode request) throws IOException {
        JsonNode query = request.path("query");
        if (!query.isTextual()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "属性搜索词须为文字");
        }
        EditorSessions.PreviewPair pair = markedSources(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(WordPropertyComparison.search(pair.original.snapshot, pair.revised.snapshot, query.asText()));
    }

    /** 取件使用真实有序快照及差异编号，沿用原位比较的访问校验。@author WangYunL */
    @PostMapping("/image")
    public ResponseEntity<byte[]> image(@RequestBody JsonNode request) throws IOException {
        return imagePreview.image(markedSources(request), request);
    }

    /** 结构窗口使用本次双栏已解析的 Word 网格，仍沿用原位比较权限。@author WangYunL */
    @PostMapping("/table")
    public ComparisonTableDetail.Window table(@RequestBody JsonNode request) throws IOException {
        return tablePreview.table(markedSources(request), request);
    }

    /** 使用原位比较的授权快照取出一侧表格，用于前端 CSV 导出。@author WangYunL */
    @PostMapping("/table/export-rows")
    public ResponseEntity<List<List<String>>> tableExportRows(@RequestBody JsonNode request) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(tablePreview.exportRows(markedSources(request), request));
    }

    /** 在返回附件之前完整生成表格工作簿，保留合并范围。@author WangYunL */
    @PostMapping("/table/export-xlsx")
    public ResponseEntity<byte[]> tableExportWorkbook(@RequestBody JsonNode request) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(TABLE_XLSX)
            .body(tablePreview.exportWorkbook(markedSources(request), request));
    }

    /** 复验两侧授权和会话后返回指定差异的原段落窗口。@author WangYunL */
    @PostMapping("/text-context")
    public Map<String, Map<String, Object>> textContext(@RequestBody JsonNode request) throws IOException {
        String id = request.path("changeId").asText("");
        if (id.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择文字差异");
        }
        ComparisonNavigation manifest = markedPreviews.markedFiles(markedSources(request)).manifest;
        return requiredContext(manifest, id).window();
    }

    /** 定向搜索沿用原位比较的来源、顺序和会话校验。@author WangYunL */
    @PostMapping("/search-changes")
    public Map<String, Map<String, ComparisonSearchWindow>> searchChanges(@RequestBody JsonNode request) throws IOException {
        ComparisonNavigation manifest = markedPreviews.markedFiles(markedSources(request)).manifest;
        return ComparisonChangeSearch.find(manifest, request);
    }

    /** 只有当前会话中有读取权的两份文档才可以生成核对表。@author WangYunL */
    @PostMapping("/export-xlsx")
    public void exportWorkbook(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        workbookExport.download(markedSources(request), request, response);
    }

    /** 先预览文件中的可导入记录，确认接口另行校验所选条目。@author WangYunL */
    @PostMapping(value = "/import-xlsx/preview", consumes = "multipart/form-data")
    public List<Map<String, Object>> previewWorkbookImport(@RequestPart("comparison") JsonNode comparison,
                                                          @RequestPart("file") MultipartFile file) throws IOException {
        return workbookImport.preview(markedSources(comparison), file);
    }

    @PostMapping("/import-xlsx/apply")
    public Map<String, Integer> applyWorkbookImport(@RequestBody JsonNode request) throws IOException {
        return workbookImport.apply(markedSources(request), request);
    }

    /** 每批共用一次授权和同一份标记清单，便于离线报告按所选条目读取。@author WangYunL */
    @PostMapping("/text-context/batch")
    public Map<String, Object> textContextBatch(@RequestBody JsonNode request) throws IOException {
        JsonNode ids = request.path("changeIds");
        if (!ids.isArray() || ids.isEmpty() || ids.size() > CONTEXT_BATCH_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每批请选择 1 至 100 处文字差异");
        }
        ComparisonNavigation manifest = markedPreviews.markedFiles(markedSources(request)).manifest;
        Map<String, Object> result = new LinkedHashMap<>(ids.size());
        for (JsonNode node : ids) {
            if (!node.isTextual() || node.textValue().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文字差异编号无效");
            }
            String id = node.textValue();
            result.put(id, requiredContext(manifest, id).window());
        }
        return result;
    }

    private static ComparisonTextContext requiredContext(ComparisonNavigation manifest, String id) {
        ComparisonTextContext context = manifest.context(id);
        if (context == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该差异没有可读取的前后文");
        }
        return context;
    }

    /** 核对状态从已授权的预览读取，普通 Word 画布不依赖该接口。@author WangYunL */
    @PostMapping("/review-progress")
    public Map<String, List<String>> reviewProgress(@RequestBody JsonNode request) throws IOException {
        return Collections.singletonMap("reviewedIds", review.list(markedSources(request)));
    }

    /** 设置个人核对状态，清单内容与原始 Word 沿用只读快照。@author WangYunL */
    @PostMapping("/review-progress/change")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reviewChange(@RequestBody JsonNode request) throws IOException {
        review.set(markedSources(request), request);
    }

    /** 使用同一只读快照批量修改个人核对状态。@author WangYunL */
    @PostMapping("/review-progress/batch")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reviewBatch(@RequestBody JsonNode request) throws IOException {
        review.setBatch(markedSources(request), request);
    }

    /** 使用当前的已授权比较检查最近记录，文档变化后由页面回到清单开头。@author WangYunL */
    @PostMapping("/recent/position")
    public Map<String, String> comparisonPosition(@RequestBody JsonNode request) throws IOException {
        return position.restore(ComparisonSelection.from(request), markedSources(request));
    }

    /** 仅接受本次比较清单中可以定位的差异项。@author WangYunL */
    @PostMapping("/recent/position/save")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void saveComparisonPosition(@RequestBody JsonNode request) throws IOException {
        position.save(ComparisonSelection.from(request), markedSources(request), request.path("changeId").asText(""));
    }

    /** 差异链接仅携带定位引用，取件仍使用访问者自己的有序比较会话。@author WangYunL */
    @PostMapping("/difference-link")
    public Map<String, String> differenceLink(@RequestBody JsonNode request) throws IOException {
        EditorSessions.PreviewPair sources = markedSources(request);
        return changeTarget.link(sources, markedPreviews.markedFiles(sources), request);
    }

    /** 使用访问者自己的有序原件预览计算页对版本。@author WangYunL */
    @PostMapping("/page-link")
    public ResponseEntity<Map<String, String>> pageLink(@RequestBody JsonNode request) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
            Collections.singletonMap("fingerprint", ComparisonPageLink.fingerprint(markedSources(request), request)));
    }

    /** 使用当前画布同一对快照按选定方向生成离线 PDF。@author WangYunL */
    @PostMapping("/page-pair-pdf")
    public void pagePairPdf(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        List<WordComparisonPagePdf.PagePair> pages = pagePairs(request);
        WordComparisonPagePdf.Paper paper = pagePairPaper(request.path("paper"));
        WordComparisonPagePdf.Layout layout = pagePairLayout(request.path("layout"));
        boolean marked = ComparisonPageLink.marked(request.path("view"));
        EditorSessions.PreviewPair sources = markedSources(request);
        EditorSessions.PreviewPair pair = marked ? markedPreviews.markedFiles(sources) : sources;
        Path output = Files.createTempFile("office-word-page-pair-", ".pdf");
        try {
            pagePdf.write(pair.original.snapshot, pair.revised.snapshot, pages, paper, layout, output);
            DownloadResponses.sendAttachment(response, marked ? "Word标记稿页对.pdf" : "Word原文页对.pdf", "application/pdf", output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /** 缺省保持 A4 纸型，非法设置在转换前拒绝。@author WangYunL */
    private static WordComparisonPagePdf.Paper pagePairPaper(JsonNode paper) {
        if (paper.isMissingNode()) {
            return WordComparisonPagePdf.Paper.A4;
        }
        try {
            return WordComparisonPagePdf.Paper.valueOf(paper.asText(""));
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Word 页对 PDF 纸型须为 A4 或 A3");
        }
    }

    /** 旧请求继续用左右排版，显式排版值必须匹配枚举。@author WangYunL */
    private static WordComparisonPagePdf.Layout pagePairLayout(JsonNode layout) {
        if (layout.isMissingNode()) {
            return WordComparisonPagePdf.Layout.SIDE_BY_SIDE;
        }
        try {
            return WordComparisonPagePdf.Layout.valueOf(layout.asText(""));
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Word 页对 PDF 排版须为左右或上下");
        }
    }

    /** 保留原单组请求格式，多组按提交顺序逐一验证。@author WangYunL */
    private static List<WordComparisonPagePdf.PagePair> pagePairs(JsonNode request) {
        JsonNode pairs = request.path("pagePairs");
        if (pairs.isMissingNode()) {
            return Collections.singletonList(new WordComparisonPagePdf.PagePair(
                ComparisonPageLink.page(request.path("originalPage")), ComparisonPageLink.page(request.path("revisedPage"))));
        }
        if (!pairs.isArray() || pairs.isEmpty() || pairs.size() > MAX_PAGE_PAIRS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择 1 至 50 组 Word 页对");
        }
        List<WordComparisonPagePdf.PagePair> pages = new ArrayList<>(pairs.size());
        for (JsonNode pair : pairs) {
            pages.add(pagePair(pair));
        }
        return pages;
    }

    private static WordComparisonPagePdf.PagePair pagePair(JsonNode pair) {
        Integer original = optionalPage(pair.path("originalPage"));
        Integer revised = optionalPage(pair.path("revisedPage"));
        if (original == null && revised == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每组 Word 页对至少需要一侧页码");
        }
        return new WordComparisonPagePdf.PagePair(original, revised);
    }

    /** 批量导出用显式空值表示该侧无对应页，缺失字段仍按非法页码处理。@author WangYunL */
    private static Integer optionalPage(JsonNode page) {
        return page.isNull() ? null : ComparisonPageLink.page(page);
    }

    /** 在重新校验读取权限和快照顺序后打包与两侧画布完全相同的 DOCX。@author WangYunL */
    @PostMapping("/download-marked-pair")
    public void downloadMarkedPair(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        ComparisonPairArchive.write(markedPreviews.markedFiles(markedSources(request)), "左右标记稿.zip", response);
    }

    /** 从当前有序会话取两份未改写的 DOCX，包含选择的历史稿。@author WangYunL */
    @PostMapping("/download-source-pair")
    public void downloadSourcePair(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        ComparisonPairArchive.write(markedSources(request), "比较原件.zip", response);
    }

    /** 清单和打包入口使用相同的来源验证，预览过期或更换文件时需重新预览。@author WangYunL */
    private EditorSessions.PreviewPair markedSources(JsonNode request) throws IOException {
        return ComparisonDocuments.previewSources(request, store, reportAccess, revisions, editor);
    }

    /** 复用已有预览的原稿与新版快照，按 Word 修订生成左右对照数据。@author WangYunL */
    @PostMapping("/side-by-side")
    public Map<String, Object> sideBySide(@RequestBody JsonNode request) throws IOException {
        ComparisonDocuments documents = ComparisonDocuments.resolve(request, store, reportAccess, revisions);
        ComparisonDocuments.SnapshotUrls snapshots = previewSnapshots(request, documents);
        return export.sideBySide(snapshots.original, snapshots.revised);
    }

    /** 返回包含修订标记的独立 DOCX 文件，与双栏共用预览凭据校验。@author WangYunL */
    @PostMapping("/download")
    public void download(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        ComparisonDocuments documents = ComparisonDocuments.resolve(request, store, reportAccess, revisions);
        if (request.has(ComparisonDocuments.PREVIEW_KEY_FIELD)) {
            ComparisonDocuments.SnapshotUrls snapshots = previewSnapshots(request, documents);
            export.writeComparison(snapshots.original, snapshots.revised, documents.revised.getName(), response);
            return;
        }
        export.writeComparison(documents.original, documents.revised, response);
    }

    /** 仅允许基于当前账号已经建立的有序快照生成对照清稿。@author WangYunL */
    @PostMapping("/download-clean")
    public void downloadClean(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        EditorSessions.PreviewPair pair = markedSources(request);
        export.requireCleanSources(pair.original.snapshot, pair.revised.snapshot);
        ComparisonDocuments.SnapshotUrls snapshots = editor.comparisonSnapshotUrls(pair);
        export.writeCleanComparison(snapshots.original, snapshots.revised, pair.revised.document.getName(), request, response);
    }

    /** 预览标识必须属于当前用户，文件顺序必须与创建会话时一致。@author WangYunL */
    private ComparisonDocuments.SnapshotUrls previewSnapshots(JsonNode request, ComparisonDocuments documents) {
        String key = request.path(ComparisonDocuments.PREVIEW_KEY_FIELD).asText("");
        return editor.comparisonSnapshots(key, documents, SessionIdentity.username());
    }
}
