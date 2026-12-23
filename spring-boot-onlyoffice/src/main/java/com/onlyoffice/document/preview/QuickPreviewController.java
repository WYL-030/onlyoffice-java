package com.onlyoffice.document.preview;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.csv.CsvDuplicateRequest;
import com.onlyoffice.document.csv.CsvDuplicateRows;
import com.onlyoffice.document.csv.CsvExcelImportColumns;
import com.onlyoffice.document.csv.CsvExcelImportSource;
import com.onlyoffice.document.csv.CsvExcelImportWriter;
import com.onlyoffice.document.csv.CsvPreviewSearch;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;

/**
 * 处理文件库快速预览、CSV 记录检查和所选记录的 Excel 下载，统一核验来源读取权限。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
@RestController
@RequestMapping("/api/documents")
class QuickPreviewController {
    private static final long MAX_TEXT_BYTES = 1024 * 1024;
    private static final String CSV_REVISION_HEADER = "X-Office-CSV-Revision";
    /** 选列导出单独确认协议及实际写出参数，避免混合部署时旧服务忽略列序。@author WangYunL 2026-12-20 */
    private static final String CSV_PROJECTION_HEADER = "X-Office-CSV-Projection";
    private static final String CSV_PROJECTION_VERSION = "v1";
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reportAccess;

    /**
     * 配置快速预览的文件来源和访问规则。
     *
     * @param store 文件库
     * @param reportAccess 报告文件读取检查服务
     * @author WangYunL
     * @since 2026-12-19
     */
    QuickPreviewController(LocalDocumentStore store, ReportDocumentAccess reportAccess) {
        this.store = store;
        this.reportAccess = reportAccess;
    }

    /**
     * 通过权限和格式校验后生成图片缩略图。
     *
     * @param id 文件库中的图片标识
     * @return 禁止缓存的 PNG 缩略图
     * @throws IOException 读取或缩放图片失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @GetMapping("/{id}/quick-preview/thumbnail")
    ResponseEntity<byte[]> thumbnail(@PathVariable("id") String id) throws IOException {
        LocalDocumentStore.Document file = readableDocument(id);
        if (!file.format().imagePreview()) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "只有图片可读取缩略图");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
            .header("X-Content-Type-Options", "nosniff").body(LibraryImageThumbnail.png(file));
    }

    /**
     * 为浏览器提供文本、图片及 PDF 的内联预览。
     *
     * @param id 待预览的文件标识
     * @return 带原文件名和媒体类型的文件资源
     * @throws IOException 读取文件或检查权限失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @GetMapping("/{id}/quick-preview")
    public ResponseEntity<FileSystemResource> view(@PathVariable("id") String id) throws IOException {
        LocalDocumentStore.Document file = readableDocument(id);
        DocumentFormat format = file.format();
        boolean text = format == DocumentFormat.TXT || format == DocumentFormat.CSV;
        if (!text && !format.imagePreview() && format != DocumentFormat.PDF) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "该格式请使用 Office 查看器");
        }
        if (text) {
            checkTextSize(file.getSize());
        }
        MediaType mediaType = text ? MediaType.TEXT_PLAIN : MediaType.parseMediaType(format.mediaType());
        String disposition = ContentDisposition.inline().filename(file.getName(), StandardCharsets.UTF_8).build().toString();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(mediaType)
            .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
            .header("X-Content-Type-Options", "nosniff")
            .header("X-Frame-Options", "SAMEORIGIN")
            .header("Content-Security-Policy", "default-src 'none'; frame-ancestors 'self'")
            .body(new FileSystemResource(file.content()));
    }

    /**
     * 读取 CSV 的指定逻辑记录页，响应头返回同次解析的源版本供跨页核对。
     *
     * @param id 文件库中的 CSV 标识
     * @param encoding 源文件编码
     * @param separator 字段分隔符名称
     * @param firstRow 从 1 起算的起始逻辑记录号
     * @return 带源版本的表格预览页
     * @throws IOException 读取源文件失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @GetMapping("/{id}/quick-preview/csv")
    ResponseEntity<CsvExcelImportSource.TablePage> csvTable(@PathVariable("id") String id,
            @RequestParam(value = "encoding", defaultValue = "UTF-8") String encoding,
            @RequestParam(value = "separator", defaultValue = "comma") String separator,
            @RequestParam(value = "firstRow", defaultValue = "1") int firstRow) throws IOException {
        CsvExcelImportSource source = csvSource(id, encoding, separator);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(CSV_REVISION_HEADER, source.fingerprint).body(source.tablePage(firstRow));
    }

    /**
     * 在完整 CSV 数据中按请求条件查找记录。
     *
     * @param id 文件库中的 CSV 标识
     * @param request 分列设置、搜索词和查找范围
     * @return 带源版本的命中记录号列表
     * @throws IOException 读取源文件失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @PostMapping("/{id}/quick-preview/csv/search")
    ResponseEntity<List<Integer>> searchCsv(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        CsvPreviewSearch search = new CsvPreviewSearch(request);
        CsvExcelImportSource source = csvSource(id, search.encoding, search.separator);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(CSV_REVISION_HEADER, source.fingerprint).body(search.matches(source));
    }

    /**
     * 先按原列执行查找，选列导出在成品响应中确认已校验的列序及表头状态。
     *
     * @param id 文件库中的 CSV 标识
     * @param request 查找条件及预期源版本
     * @return 包含全部命中记录的 XLSX 附件
     * @throws IOException 读取源文件或生成工作簿失败
     * @author WangYunL
     * @since 2026-12-20
     */
    @PostMapping("/{id}/quick-preview/csv/search/xlsx")
    ResponseEntity<byte[]> exportCsvSearch(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        CsvPreviewSearch search = new CsvPreviewSearch(request);
        CsvExcelImportSource source = checkedSearch(id, request, search);
        CsvExcelImportColumns columns = search.outputColumns(request, source.columns);
        boolean headings = search.outputHeader(request);
        JsonNode order = request.path("columnOrder");
        String name = order.isMissingNode() ? "CSV-命中记录.xlsx" : "CSV-命中记录选列.xlsx";
        ResponseEntity<byte[]> result = csvWorkbook(source, search.matches(source), headings, name, columns, order.size());
        if (order.isMissingNode()) {
            return result;
        }
        String projection = CSV_PROJECTION_VERSION + ":" + headings + ":" + order;
        return ResponseEntity.ok().headers(result.getHeaders()).header(CSV_PROJECTION_HEADER, projection).body(result.getBody());
    }

    /**
     * 读取完整命中字段，并通过响应头告知浏览器能否核对选列导出。
     *
     * @param id 文件库中的 CSV 标识
     * @param request 查找参数和预期源版本
     * @return 按原始顺序排列的记录，启用表头时首项为原表头
     * @throws IOException 来源文件读取失败
     * @author WangYunL
     * @since 2026-12-20
     */
    @PostMapping("/{id}/quick-preview/csv/search/records")
    ResponseEntity<List<List<String>>> matchedRecords(@PathVariable("id") String id, @RequestBody JsonNode request)
        throws IOException {
        CsvPreviewSearch search = new CsvPreviewSearch(request);
        CsvExcelImportSource source = checkedSearch(id, request, search);
        CsvExcelImportSource selected = source.selectMatches(search.matches(source), search.headings);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(CSV_PROJECTION_HEADER, CSV_PROJECTION_VERSION)
            .header(CSV_REVISION_HEADER, source.fingerprint).body(selected.rows);
    }

    /**
     * 复制和导出复用登录权限、解析参数及最近查找版本。
     *
     * @param id 文件标识
     * @param request 原始请求
     * @param search 已解析的查找选项
     * @return 原版本的完整分列内容
     * @throws IOException 读取文件失败
     * @author WangYunL
     * @since 2026-12-20
     */
    private CsvExcelImportSource checkedSearch(String id, JsonNode request, CsvPreviewSearch search) throws IOException {
        CsvExcelImportSource source = csvSource(id, search.encoding, search.separator);
        String expectedRevision = request.path("expectedRevision").asText();
        if (!source.fingerprint.equals(expectedRevision)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CSV 内容已更新，请重新查找后导出");
        }
        return source;
    }

    /**
     * 根据一列或多列的完整字段值检查重复记录。
     *
     * @param id 文件库中的 CSV 标识
     * @param request 编码、分隔符、表头设置及查重列号
     * @return 带源版本、各项计数和重复记录号的查重报告
     * @throws IOException 读取源文件失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @PostMapping("/{id}/quick-preview/csv/duplicates")
    ResponseEntity<CsvDuplicateRows> csvDuplicates(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        CsvDuplicateRequest options = new CsvDuplicateRequest(request);
        CsvExcelImportSource source = csvSource(id, options.encoding, options.separator);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(CSV_REVISION_HEADER, source.fingerprint).body(new CsvDuplicateRows(source, options));
    }

    /**
     * 校验源版本并重新查重，按用户指定模式生成重复组或去重副本。
     *
     * @param id 文件库中的 CSV 标识
     * @param request 查重条件、预期源版本及导出模式
     * @return 按原稿顺序生成的 XLSX 附件
     * @throws IOException 读取源文件或生成工作簿失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @PostMapping("/{id}/quick-preview/csv/duplicates/xlsx")
    ResponseEntity<byte[]> exportCsvDuplicates(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        CsvDuplicateRequest options = new CsvDuplicateRequest(request);
        CsvExcelImportSource source = csvSource(id, options.encoding, options.separator);
        boolean duplicatesOnly = CsvDuplicateRequest.duplicatesOnly(request, source.fingerprint);
        CsvDuplicateRows report = new CsvDuplicateRows(source, options);
        String name = duplicatesOnly ? "CSV-重复组.xlsx" : "CSV-去重副本.xlsx";
        return csvWorkbook(source, report.selection(duplicatesOnly), options.headings, name,
            CsvExcelImportColumns.read(null, source.columns), 0);
    }

    /**
     * 从同一次解析的原始记录生成文本类型工作簿，按指定顺序输出各列及可选表头。
     *
     * @param source 完整的 CSV 数据
     * @param records 从 1 起算的源记录号列表
     * @param headings 是否保留并冻结表头
     * @param name 下载文件名
     * @param columns 经过检查的列映射
     * @param outputWidth 选列导出的目标宽度，零表示使用原有布局
     * @return 附带源版本和文件名的 XLSX 响应
     * @throws IOException 写入工作簿失败
     * @author WangYunL
     * @since 2026-12-20
     */
    private static ResponseEntity<byte[]> csvWorkbook(CsvExcelImportSource source, List<Integer> records,
                                                       boolean headings, String name, CsvExcelImportColumns columns, int outputWidth)
        throws IOException {
        CsvExcelImportSource selection = source.selectMatches(records, headings);
        byte[] workbook = CsvExcelImportWriter.write(selection, Collections.emptySet(), headings, columns, outputWidth);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(MediaType.parseMediaType(DocumentFormat.XLSX.mediaType()))
            .header(CSV_REVISION_HEADER, source.fingerprint)
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
            .body(workbook);
    }

    /**
     * 校验 CSV 来源权限及预览大小，解析完整逻辑记录。
     *
     * @param id 文件库中的 CSV 标识
     * @param encoding 源文件编码
     * @param separator 字段分隔符名称
     * @return 与预览、查找和查重共用的源数据及其版本
     * @throws IOException 读取文件或检查权限失败
     * @author WangYunL
     * @since 2026-12-19
     */
    private CsvExcelImportSource csvSource(String id, String encoding, String separator) throws IOException {
        LocalDocumentStore.Document file = readableDocument(id);
        if (file.format() != DocumentFormat.CSV) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "请选择 CSV 文件进行表格预览");
        }
        checkTextSize(Files.size(file.content()));
        byte[] bytes = Files.readAllBytes(file.content());
        checkTextSize(bytes.length);
        return CsvExcelImportSource.read(bytes, encoding, separator);
    }

    /**
     * 校验当前账号对指定文件的读取资格。
     *
     * @param id 文件库标识
     * @return 当前账号可读取的文件
     * @throws IOException 读取文件或检查权限失败
     * @author WangYunL
     * @since 2026-12-19
     */
    private LocalDocumentStore.Document readableDocument(String id) throws IOException {
        LocalDocumentStore.Document file = store.require(id);
        SessionIdentity.requireRead(reportAccess, id, file.isInternal());
        return file;
    }

    /**
     * 检查文本预览大小，符合上限时正常返回。
     *
     * @param size 源文件的字节数
     * @throws ResponseStatusException 超过预览大小上限时返回 HTTP 413
     * @author WangYunL
     * @since 2026-12-19
     */
    private static void checkTextSize(long size) {
        if (size > MAX_TEXT_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "快速预览支持 1 MB 以内的文本，请下载查看");
        }
    }
}
