package com.onlyoffice.workbook.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.version.DocumentRevisionLibrary;
import com.onlyoffice.editor.WorkbookPreviewEditor;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.workbook.comparison.export.WorkbookDifferenceExportScope;
import com.onlyoffice.workbook.comparison.export.WorkbookDifferenceXlsx;
import com.onlyoffice.workbook.comparison.record.WorkbookRecordCheckCsv;
import com.onlyoffice.workbook.comparison.record.WorkbookRecordComparison;
import com.onlyoffice.workbook.comparison.record.WorkbookRecordOptions;
import com.onlyoffice.workbook.print.WorkbookPrintSources;

import org.apache.poi.ooxml.POIXMLException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;

/** 复用文档授权和快照读取，限制工作簿解包、解析及并发占用。@author WangYunL */
@Service
public class WorkbookComparisonService {
    private static final String ORIGINAL = "original";
    private static final String REVISED = "revised";
    private static final int MAX_SHEET_NAME_LENGTH = 31;
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reports;
    private final WorkbookPreviewEditor previewEditor;
    private final DocumentRevisionLibrary revisions;
    private final Semaphore processing = new Semaphore(1);

    WorkbookComparisonService(LocalDocumentStore store, ReportDocumentAccess reports, WorkbookPreviewEditor previewEditor,
                              DocumentRevisionLibrary revisions) {
        this.store = store;
        this.reports = reports;
        this.previewEditor = previewEditor;
        this.revisions = revisions;
    }

    /** 地址和编号模式共用快照与资源预算，按请求选择比较规则。@author WangYunL */
    WorkbookComparisonResult compare(JsonNode request) throws IOException {
        WorkbookComparisonOptions options = WorkbookComparisonOptions.read(request);
        return readComparisonPair(request, options, (left, right) -> {
            WorkbookComparisonResult result = changes(left, right, options);
            result.revision = revision(left, right, options);
            result.originalSheets.addAll(sheetNames(left));
            result.revisedSheets.addAll(sheetNames(right));
            return result;
        });
    }

    /** 读取已授权快照的表名，不生成差异或分配差异清单。@author WangYunL */
    Map<String, List<String>> sheetOptions(JsonNode request) throws IOException {
        return readPair(request, (left, right) -> {
            Map<String, List<String>> result = new LinkedHashMap<>(4);
            result.put("originalSheets", sheetNames(left));
            result.put("revisedSheets", sheetNames(right));
            return result;
        });
    }

    List<Map<String, String>> sheetPairSuggestions(JsonNode request) throws IOException {
        return readDistinctPair(request,
            (left, right) -> WorkbookSheetPairSuggestions.find(left.workbook, right.workbook));
    }

    private static List<String> sheetNames(WorkbookComparisonSource source) {
        int count = source.workbook.getNumberOfSheets();
        List<String> names = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            names.add(source.workbook.getSheetName(index));
        }
        return names;
    }

    Map<String, Object> recordFields(JsonNode request) throws IOException {
        WorkbookRecordOptions options = WorkbookRecordOptions.inspect(request.path("records"));
        return readDistinctPair(request, (left, right) -> WorkbookRecordComparison.fields(left.workbook, right.workbook, options));
    }

    /** 预检使用和正式比较相同的账号权限、文件快照及并发预算。@author WangYunL */
    Map<String, Object> checkRecords(JsonNode request) throws IOException {
        WorkbookRecordOptions options = WorkbookRecordOptions.compare(request.path("records"));
        return readDistinctPair(request, (left, right) -> {
            Map<String, Object> result = WorkbookRecordComparison.check(left.workbook, right.workbook, options, null);
            result.put("revision", recordCheckRevision(left, right, options));
            return result;
        });
    }

    /** 只下载本次检查对应的保存版本，边扫描边写入临时文件。@author WangYunL */
    void exportRecordCheck(JsonNode request, Path output) throws IOException {
        WorkbookRecordOptions options = WorkbookRecordOptions.compare(request.path("records"));
        String expected = requiredVersion(request);
        readDistinctPair(request, (left, right) -> {
            if (!expected.equals(recordCheckRevision(left, right, options))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "工作簿或检查范围已变更，请重新检查编号");
            }
            try (Writer writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
                WorkbookRecordComparison.check(left.workbook, right.workbook, options,
                    new WorkbookRecordCheckCsv(writer, left.name, right.name));
            } catch (UncheckedIOException failure) {
                throw failure.getCause();
            }
            return null;
        });
    }

    /** 只签发当前问题所在侧的只读会话，要求两侧仍处于检查时的保存版本。@author WangYunL */
    Map<String, Object> previewRecordCheck(JsonNode request) throws IOException {
        WorkbookRecordOptions options = WorkbookRecordOptions.compare(request.path("records"));
        String expected = requiredVersion(request);
        String side = request.path("side").asText();
        if (!ORIGINAL.equals(side) && !REVISED.equals(side)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择要查看的工作簿");
        }
        return readDistinctPair(request, (left, right) -> {
            if (!expected.equals(recordCheckRevision(left, right, options))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "工作簿或检查范围已变更，请重新检查编号");
            }
            WorkbookComparisonSource source = ORIGINAL.equals(side) ? left : right;
            return previewEditor.openSingle(source.document(), source.snapshot);
        });
    }

    private static String recordCheckRevision(WorkbookComparisonSource left, WorkbookComparisonSource right,
                                              WorkbookRecordOptions options) throws IOException {
        return DocumentDigest.sha256("record-check\n" + left.revision() + '\n' + right.revision() + '\n' + options.revisionScope());
    }

    /** 先校验版本与匹配参数，再用该次比较的完整清单验证筛选索引。@author WangYunL */
    void markedArchive(JsonNode request, Path archive) throws IOException {
        withExportSelection(request, (left, right, result, selection) ->
            WorkbookMarkedPairArchive.write(archive, left, right, result, selection));
    }

    /** 导出的两侧名称和明细都取自服务端核验的保存版本。@author WangYunL */
    String differenceWorkbook(JsonNode request, Path output) throws IOException {
        WorkbookDifferenceExportScope scope = WorkbookDifferenceExportScope.read(request.path("exportScope"), request.has("changeIndexes"));
        return withExportSelection(request, (left, right, result, selection) -> {
            if (selection.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "当前比较没有可导出的差异");
            }
            WorkbookDifferenceXlsx.write(output, result, selection, scope);
        });
    }

    private String withExportSelection(JsonNode request, DifferenceExport export) throws IOException {
        String expected = requiredVersion(request);
        WorkbookComparisonOptions options = WorkbookComparisonOptions.read(request);
        return readComparisonPair(request, options, (left, right) -> {
            if (!expected.equals(revision(left, right, options))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "工作簿或比较范围已变更，请重新比较后下载");
            }
            WorkbookComparisonResult result = changes(left, right, options);
            export.write(left, right, result, WorkbookMarkSelection.select(request.get("changeIndexes"), result.changes));
            return result.revisedName;
        });
    }

    /** 两种附件共用版本和选区校验，各自实现写出格式。@author WangYunL */
    @FunctionalInterface
    private interface DifferenceExport {
        /**
         * 写出已验证的快照与差异选区。
         *
         * @param left 原表快照
         * @param right 新版快照
         * @param result 完整比较结果
         * @param selection 按导出顺序排列的差异
         * @throws IOException 生成附件失败
         * @author WangYunL
         */
        void write(WorkbookComparisonSource left, WorkbookComparisonSource right, WorkbookComparisonResult result,
                   List<WorkbookComparisonResult.Change> selection) throws IOException;
    }

    /** 版本和匹配范围与已显示的差异相符，才能打开原生工作簿以定位单元格。@author WangYunL */
    Map<String, Object> preview(JsonNode request) throws IOException {
        String expected = requiredVersion(request);
        WorkbookComparisonOptions options = WorkbookComparisonOptions.read(request);
        return readComparisonPair(request, options, (left, right) -> {
            if (!expected.equals(revision(left, right, options))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "工作簿或比较范围已变更，请重新比较后定位");
            }
            return previewEditor.open(left.document(), left.snapshot, right.document(), right.snapshot);
        });
    }

    private static String requiredVersion(JsonNode request) {
        String expected = request.path("revision").asText();
        if (!REVISION.matcher(expected).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少当前工作簿对照版本，请先比较");
        }
        return expected;
    }

    /** 打印两侧使用同一次授权、选表与版本检查，释放工作簿后才交给转换服务。@author WangYunL */
    public WorkbookPrintSources printSources(JsonNode request) throws IOException {
        String expected = requiredVersion(request);
        WorkbookComparisonOptions options = WorkbookComparisonOptions.read(request);
        String originalSheet = printSheet(request.get("originalSheet"));
        String revisedSheet = printSheet(request.get("revisedSheet"));
        if (originalSheet.isEmpty() && revisedSheet.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择至少一张要预览打印的工作表");
        }
        return readComparisonPair(request, options, (left, right) -> {
            if (!expected.equals(revision(left, right, options))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "工作簿或比较范围已变更，请重新比较后预览打印页");
            }
            return WorkbookPrintSources.prepare(left, right, originalSheet, revisedSheet);
        });
    }

    private static String printSheet(JsonNode selection) {
        if (selection == null || selection.isNull()) {
            return "";
        }
        if (!selection.isTextual() || selection.textValue().length() > MAX_SHEET_NAME_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "打印工作表名称无效");
        }
        return selection.textValue();
    }

    private static WorkbookComparisonResult changes(WorkbookComparisonSource left, WorkbookComparisonSource right,
                                                    WorkbookComparisonOptions options) throws IOException {
        if (options.records == null) {
            return WorkbookComparison.compare(left.name, right.name, left.workbook, right.workbook, options.pairing);
        }
        return WorkbookRecordComparison.compare(left.name, right.name, left.workbook, right.workbook, options.records);
    }

    private static String revision(WorkbookComparisonSource left, WorkbookComparisonSource right, WorkbookComparisonOptions options)
        throws IOException {
        return DocumentDigest.sha256(left.revision() + '\n' + right.revision() + '\n' + options.revisionScope());
    }

    private <T> T readComparisonPair(JsonNode request, WorkbookComparisonOptions options, PairReader<T> reader) throws IOException {
        if (sameWorkbook(request) && !options.pairing.allowsSameWorkbook()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "同一工作簿请选择不同的工作表配对");
        }
        return readPair(request, reader);
    }

    private <T> T readDistinctPair(JsonNode request, PairReader<T> reader) throws IOException {
        if (sameWorkbook(request)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择两份不同的 XLSX 工作簿");
        }
        return readPair(request, reader);
    }

    /** 同一文件的不同归档字节按两份工作簿处理，原有同版本配对仍共用一份冻结内容。@author WangYunL */
    private static boolean sameWorkbook(JsonNode request) {
        return request.path("originalId").asText().equals(request.path("revisedId").asText())
            && archiveDigest(request.get("originalRevisionId")).equals(archiveDigest(request.get("revisedRevisionId")));
    }

    private <T> T readPair(JsonNode request, PairReader<T> reader) throws IOException {
        String originalId = request.path("originalId").asText();
        String revisedId = request.path("revisedId").asText();
        if (originalId.isEmpty() || revisedId.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择 XLSX 工作簿");
        }
        boolean sameWorkbook = sameWorkbook(request);
        LocalDocumentStore.Document original = source(originalId, archiveDigest(request.get("originalRevisionId")));
        LocalDocumentStore.Document revised = sameWorkbook ? original : source(revisedId, archiveDigest(request.get("revisedRevisionId")));
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "另有工作簿正在比较，请稍后重试");
        }
        // 使用比较和公式检查共用的冻结工作簿。@author WangYunL
        try (WorkbookComparisonSource before = WorkbookComparisonSource.read(store, original);
             WorkbookComparisonSource after = sameWorkbook ? before.duplicate() : WorkbookComparisonSource.read(store, revised)) {
            return reader.read(before, after);
        } catch (POIXMLException | IllegalStateException | IllegalArgumentException failure) {
            throw WorkbookComparisonSource.unreadable(failure);
        } finally {
            processing.release();
        }
    }

    /** 无归档摘要时沿用现稿入口，指定摘要时必须成功读取该归档。@author WangYunL */
    private LocalDocumentStore.Document source(String id, String digest) throws IOException {
        LocalDocumentStore.Document file = digest.isEmpty() ? store.require(id) : revisions.source(id, digest);
        if (digest.isEmpty()) {
            SessionIdentity.requireRead(reports, id, file.isInternal());
        }
        if (file.format() != DocumentFormat.XLSX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "工作簿比较支持 XLSX 格式");
        }
        return file;
    }

    private static String archiveDigest(JsonNode value) {
        if (value == null || value.isNull()) {
            return "";
        }
        if (!value.isTextual()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "工作簿历史版本标识无效");
        }
        return value.asText();
    }

    /** 两份工作簿在同一个读取作用域内由具体操作消费。@author WangYunL */
    private interface PairReader<T> {
        /**
         * 读取两份已授权的工作簿，关闭由调用方负责。
         *
         * @param original 原表和它的只读快照
         * @param revised 新版和它的只读快照
         * @return 本次工作簿读取的结果
         * @throws IOException 文件读取或输出失败
         * @author WangYunL
         */
        T read(WorkbookComparisonSource original, WorkbookComparisonSource revised) throws IOException;
    }
}
