package com.onlyoffice.workbook.inspection;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.version.DocumentRevisionLibrary;
import com.onlyoffice.editor.WorkbookPreviewEditor;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.workbook.comparison.WorkbookComparisonSource;
import com.onlyoffice.workbook.copy.WorkbookClearInputRange;
import com.onlyoffice.workbook.copy.WorkbookFreezeCopy;
import com.onlyoffice.workbook.copy.WorkbookTabColorCopy;
import com.onlyoffice.workbook.copy.WorkbookTrimSpaces;
import com.onlyoffice.workbook.copy.WorkbookValuesCopy;
import com.onlyoffice.workbook.copy.WorkbookVisibilityCopy;
import com.onlyoffice.workbook.inspection.validation.WorkbookConditionalFormatInventory;
import com.onlyoffice.workbook.inspection.validation.WorkbookConditionalOverlap;
import com.onlyoffice.workbook.inspection.validation.WorkbookValidationCoverage;
import com.onlyoffice.workbook.inspection.validation.WorkbookValidationInventory;
import com.onlyoffice.workbook.inspection.validation.WorkbookValidationValueCheck;
import com.onlyoffice.workbook.print.WorkbookPrintBatchSources;
import com.onlyoffice.workbook.print.WorkbookPrintInspection;
import com.onlyoffice.workbook.print.WorkbookPrintLayoutCopy;
import com.onlyoffice.workbook.print.WorkbookPrintSources;
import com.onlyoffice.workbook.print.WorkbookTemporaryPrintLayout;

import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;

/** 负责检查授权、快照租用，以及预览与当前清单的版本核验。@author WangYunL */
@Service
public class WorkbookFormulaInspectionService {
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reports;
    private final WorkbookPreviewEditor viewer;
    private final DocumentRevisionLibrary revisions;
    private final Semaphore scanning = new Semaphore(1);

    WorkbookFormulaInspectionService(LocalDocumentStore store, ReportDocumentAccess reports, WorkbookPreviewEditor viewer,
                                     DocumentRevisionLibrary revisions) {
        this.store = store;
        this.reports = reports;
        this.viewer = viewer;
        this.revisions = revisions;
    }

    WorkbookFormulaReport inspect(String id) throws IOException {
        return scan(id, file -> WorkbookFormulaInspection.inspect(file.workbook, revision(file)));
    }

    /** 扫描已保存的缓存，供生成数值副本前核对。@author WangYunL */
    public WorkbookValuesCopy.Report valuesCopyReport(String id) throws IOException {
        return scan(id, file -> WorkbookValuesCopy.inspect(file.workbook, revision(file)));
    }

    /** 副本只从已确认的保存版本构建。@author WangYunL */
    public String valuesCopy(String id, String expected, Path output) throws IOException {
        return checkedScan(id, expected, file -> WorkbookValuesCopy.write(file, output));
    }

    /** 从已授权并通过版本检查的快照制作可见性副本。@author WangYunL */
    String visibilityCopy(String id, String expected, JsonNode changes, Path output) throws IOException {
        return checkedScan(id, expected, file -> WorkbookVisibilityCopy.write(file, changes, output));
    }

    /** 窗格设置从与结构清单一致的工作簿快照生成。@author WangYunL */
    String freezeCopy(String id, JsonNode settings, Path output) throws IOException {
        return checkedScan(id, settings.path("revision").asText(""), file -> WorkbookFreezeCopy.write(file, settings, output));
    }

    /** 标签颜色操作绑定结构清单使用的工作簿快照。@author WangYunL */
    String tabColorCopy(String id, JsonNode settings, Path output) throws IOException {
        return checkedScan(id, settings.path("revision").asText(""),
            file -> WorkbookTabColorCopy.write(file, settings.path("changes"), output));
    }

    /** 预览与下载使用同一保存快照的录入区规则。@author WangYunL */
    WorkbookClearInputRange.Report clearInputPreview(String id, JsonNode settings) throws IOException {
        return checkedScan(id, settings.path("revision").asText(""),
            file -> WorkbookClearInputRange.preview(file.workbook, settings));
    }

    String clearInputCopy(String id, JsonNode settings, Path output) throws IOException {
        return checkedScan(id, settings.path("revision").asText(""),
            file -> WorkbookClearInputRange.write(file, settings, output));
    }

    /**
     * 按结构检查的保存版本预览文本空格变化，沿用工作簿读取权限和并发上限。
     *
     * @param id 工作簿文件标识
     * @param settings 版本、工作表、范围与清理规则
     * @return 待确认的单元格位置、前后文本及跳过统计
     * @throws IOException 快照读取失败
     * @author WangYunL
     * @since 2026-12-20
     */
    WorkbookTrimSpaces.Report trimSpacesPreview(String id, JsonNode settings) throws IOException {
        return checkedScan(id, settings.path("revision").asText(""),
            file -> WorkbookTrimSpaces.preview(file.workbook, settings));
    }

    /**
     * 从相同版本重新核对选中的地址，生成独立附件并在交付前复核读取权限。
     *
     * @param id 工作簿文件标识
     * @param settings 预览规则、版本及选中地址
     * @param output 当前请求的临时附件
     * @return 建议的 XLSX 文件名
     * @throws IOException 快照或副本读写失败
     * @author WangYunL
     * @since 2026-12-20
     */
    String trimSpacesCopy(String id, JsonNode settings, Path output) throws IOException {
        String name = checkedScan(id, settings.path("revision").asText(""),
            file -> WorkbookTrimSpaces.write(file, settings, output));
        source(id);
        return name;
    }

    /** 定义名称使用相同的读取权限、工作簿快照和定位版本。@author WangYunL */
    WorkbookDefinedNameInventory.Report names(String id) throws IOException {
        return scan(id, file -> WorkbookDefinedNameInventory.inspect(file.workbook, revision(file)));
    }

    /** 反查结果与已有名称序号绑定到同一保存版本。@author WangYunL */
    WorkbookDefinedNameInventory.Report namesAtCell(String id, String expected, String sheet, String address) throws IOException {
        return checkedScan(id, expected, file -> WorkbookDefinedNameInventory.atCell(file.workbook, expected, sheet, address));
    }

    /** 规则清单使用既有授权、快照与解包限制。@author WangYunL */
    WorkbookValidationInventory.Report validations(String id) throws IOException {
        return scan(id, file -> WorkbookValidationInventory.inspect(file.workbook, revision(file)));
    }

    /** 条件格式清单使用既有工作簿检查权限和快照。@author WangYunL */
    WorkbookConditionalFormatInventory.Report conditionalFormats(String id) throws IOException {
        return scan(id, file -> WorkbookConditionalFormatInventory.inspect(file.workbook, revision(file)));
    }

    /** 链接检查与工作簿结构检查使用相同的授权和保存快照。@author WangYunL */
    WorkbookHyperlinkInventory.Report hyperlinks(String id) throws IOException {
        return scan(id, file -> WorkbookHyperlinkInventory.inspect(file.workbook, revision(file)));
    }

    /** 批注清单仅读取当前账户有权限的已保存工作簿快照。@author WangYunL */
    WorkbookCommentInventory.Report comments(String id) throws IOException {
        return scan(id, file -> WorkbookCommentInventory.inspect(file.workbook, revision(file)));
    }

    /** 在原清单快照上查找完整批注。@author WangYunL */
    WorkbookCommentInventory.Report searchComments(String id, String expected, String query) throws IOException {
        return checkedScan(id, expected, file -> WorkbookCommentInventory.search(file.workbook, expected, query));
    }

    /** 批注详情只能读取列表所对应的保存版本。@author WangYunL */
    WorkbookCommentInventory.Detail commentDetail(String id, String expected, String sheet, String address, int number) throws IOException {
        return checkedScan(id, expected, file -> WorkbookCommentInventory.detail(file.workbook, sheet, address, number));
    }

    /** 读取完整批注之前校验清单的保存版本。@author WangYunL */
    List<String> commentExport(String id, WorkbookCommentExport selection) throws IOException {
        return checkedScan(id, selection.revision, file -> selection.read(file.workbook));
    }

    /** 目标反查校验链接清单对应的工作簿保存版本。@author WangYunL */
    WorkbookHyperlinkInventory.Report hyperlinksTo(String id, String expected, String sheet, String address) throws IOException {
        return checkedScan(id, expected, file -> WorkbookHyperlinkInventory.incoming(file.workbook, expected, sheet, address));
    }

    /** 条件格式反查使用相同快照及定位版本。@author WangYunL */
    WorkbookConditionalFormatInventory.Report conditionalFormatsAt(String id, String expected, String sheet, String address) throws IOException {
        return checkedScan(id, expected, file -> WorkbookConditionalFormatInventory.atCell(file.workbook, expected, sheet, address));
    }

    /** 重叠范围和只读定位使用同一保存版本。@author WangYunL */
    WorkbookConditionalOverlap.Report conditionalOverlaps(String id, String expected, String sheet) throws IOException {
        return checkedScan(id, expected, file -> WorkbookConditionalOverlap.inspect(file.workbook, sheet));
    }

    /** 单格反查只接受正在查看的检查版本。@author WangYunL */
    WorkbookValidationInventory.Report validationAt(String id, String expected, String sheet, String address) throws IOException {
        return checkedScan(id, expected, file -> WorkbookValidationInventory.atCell(file.workbook, expected, sheet, address));
    }

    /** 保存值检查仍绑定规则清单版本。@author WangYunL */
    WorkbookValidationValueCheck.Report validationValues(String id, String expected, String sheet) throws IOException {
        return checkedScan(id, expected, file -> WorkbookValidationValueCheck.inspect(file.workbook, sheet));
    }

    /** 覆盖检查复用规则清单授权与版本，直接核对原始范围。@author WangYunL */
    WorkbookValidationCoverage.Report validationCoverage(String id, String expected, String sheet, String range) throws IOException {
        return checkedScan(id, expected, file -> WorkbookValidationCoverage.inspect(file.workbook, sheet, range));
    }

    /** 名称序号只对来源清单的同一工作簿版本有效。@author WangYunL */
    WorkbookNameUsages.Result nameUsages(String id, String expected, int number) throws IOException {
        return checkedScan(id, expected, file -> WorkbookNameUsages.find(file.workbook, expected, number));
    }

    /** 工作表检查和公式检查共用只读快照、解包预算与并发限制。@author WangYunL */
    Structure structure(String id) throws IOException {
        return scan(id, file -> new Structure(WorkbookStructureInspection.inspect(file.workbook), revision(file)));
    }

    /** 表头检查与工作表结构页面使用同一个源版本和读取权限。@author WangYunL */
    WorkbookHeaderInspection.Report headers(String id, String revision, String sheet, String range) throws IOException {
        return checkedScan(id, revision, file -> WorkbookHeaderInspection.inspect(file.workbook, sheet, range));
    }

    /** 查重使用与工作表结构清单相同的授权快照。@author WangYunL */
    WorkbookDuplicateRows.Report duplicateRows(String id, String revision, String sheet, String range,
                                             String columns, boolean header) throws IOException {
        return checkedScan(id, revision, file -> WorkbookDuplicateRows.inspect(file.workbook, sheet, range, columns, header));
    }

    /** 只在当前授权的工作簿结构快照上检查必填列。@author WangYunL */
    WorkbookRequiredColumns.Report requiredColumns(String id, String revision, String sheet, String range,
                                                   String columns, boolean header, boolean includeEmpty) throws IOException {
        return checkedScan(id, revision, file -> WorkbookRequiredColumns.inspect(file.workbook, sheet, range, columns, header, includeEmpty));
    }

    /** 从工作簿结构检查所对应的快照统计列值。@author WangYunL */
    WorkbookColumnProfile.Report columnProfile(String id, String revision, String sheet, String range,
                                               boolean header, boolean excludeHidden) throws IOException {
        return checkedScan(id, revision, file -> WorkbookColumnProfile.inspect(file.workbook, sheet, range, header, excludeHidden));
    }

    /** 打印清单与只读 PDF 取自同一保存版本。@author WangYunL */
    public WorkbookPrintInspection printSettings(String id, String archive) throws IOException {
        return scan(id, archive, file -> WorkbookPrintInspection.inspect(file.workbook, revision(file)));
    }

    /** 读个人预设前仍校验工作簿格式和读取权限。@author WangYunL */
    public void requirePrintPresetAccess(String id) throws IOException {
        source(id);
    }

    /** 保存预设时校验当前快照和可见表，应用时仍由实际打印入口重新校验。@author WangYunL */
    public void validatePrintPreset(String id, String expected, List<WorkbookPrintBatchSources.Selection> sheets) throws IOException {
        checkedScan(id, expected, file -> {
            for (WorkbookPrintBatchSources.Selection item : sheets) {
                int index = file.workbook.getSheetIndex(item.name);
                if (index < 0 || file.workbook.getSheetVisibility(index) != SheetVisibility.VISIBLE) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "预设中的工作表不存在或已隐藏");
                }
            }
            return null;
        });
    }

    public WorkbookPrintSources.Sheet printSource(String id, String archive, String expected, String sheet, CellRangeAddress area,
                                           WorkbookTemporaryPrintLayout layout) throws IOException {
        if (sheet.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择要预览的工作表");
        }
        return checkedScan(id, archive, expected, file -> WorkbookPrintSources.Sheet.prepare(file, sheet, area, layout));
    }

    /** 在同一个版本校验内准备整个批次，避免各表在保存前后取到不同版本。@author WangYunL */
    public WorkbookPrintBatchSources printBatchSources(String id, String archive, String expected, List<WorkbookPrintBatchSources.Selection> sheets)
        throws IOException {
        return checkedScan(id, archive, expected, file -> WorkbookPrintBatchSources.prepare(file, sheets));
    }

    /** 从已经核验的工作簿版本生成用完即弃的 XLSX 附件。@author WangYunL */
    public String printLayoutCopy(String id, String expected, List<WorkbookPrintBatchSources.Selection> sheets, Path output)
        throws IOException {
        return checkedScan(id, expected, file -> WorkbookPrintLayoutCopy.write(file, sheets, output));
    }

    /** 导出复用检查权限，并核对点选时的版本。@author WangYunL */
    WorkbookSheetCsv.Export csv(String id, int sheet, String expected, String range, boolean includeHidden, char delimiter) throws IOException {
        return checkedScan(id, expected, file -> WorkbookSheetCsv.export(file.workbook, sheet, range, includeHidden, delimiter));
    }

    /** 整个批次读取同一份工作簿快照，避免页签之间混用不同版本。@author WangYunL */
    int csvArchive(String id, WorkbookSheetCsvArchive batch, Path target, ObjectMapper json) throws IOException {
        return checkedScan(id, batch.revision, file -> batch.write(file.workbook, target, json));
    }

    private <T> T checkedScan(String id, String expected, Inspection<T> work) throws IOException {
        return checkedScan(id, "", expected, work);
    }

    private <T> T checkedScan(String id, String archive, String expected, Inspection<T> work) throws IOException {
        if (!REVISION.matcher(expected).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少本次检查的工作簿版本");
        }
        return scan(id, archive, file -> {
            if (!expected.equals(revision(file))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "工作簿已变更，请重新检查后导出");
            }
            return work.read(file);
        });
    }

    /** 用同一次只读快照提供界面结构与导出凭据。@author WangYunL */
    static final class Structure {
        final List<WorkbookStructureInspection.Sheet> sheets;
        final String revision;

        Structure(List<WorkbookStructureInspection.Sheet> sheets, String revision) {
            this.sheets = sheets;
            this.revision = revision;
        }
    }

    private <T> T scan(String id, Inspection<T> inspection) throws IOException {
        return scan(id, "", inspection);
    }

    private <T> T scan(String id, String archive, Inspection<T> inspection) throws IOException {
        LocalDocumentStore.Document document = source(id, archive);
        if (!scanning.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有工作簿正在检查，请稍后重试");
        }
        try (WorkbookComparisonSource file = WorkbookComparisonSource.read(store, document)) {
            return inspection.read(file);
        } catch (POIXMLException | IllegalStateException | IllegalArgumentException failure) {
            throw WorkbookComparisonSource.unreadable(failure);
        } finally {
            scanning.release();
        }
    }

    Map<String, Object> preview(String id, String expected) throws IOException {
        LocalDocumentStore.Document document = source(id);
        if (!REVISION.matcher(expected).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少本次检查的工作簿版本");
        }
        try (WorkbookComparisonSource file = WorkbookComparisonSource.read(store, document)) {
            if (!expected.equals(revision(file))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "工作簿已变更，请重新检查后定位");
            }
            return viewer.openSingle(file.document(), file.snapshot);
        } catch (POIXMLException | IllegalStateException | IllegalArgumentException failure) {
            throw WorkbookComparisonSource.unreadable(failure);
        }
    }

    private LocalDocumentStore.Document source(String id) throws IOException {
        return source(id, "");
    }

    /** 打印设置及预览共用同一份已授权的现稿或归档。@author WangYunL */
    private LocalDocumentStore.Document source(String id, String archive) throws IOException {
        LocalDocumentStore.Document file = archive.isEmpty() ? store.require(id) : revisions.source(id, archive);
        if (archive.isEmpty()) {
            SessionIdentity.requireRead(reports, id, file.isInternal());
        }
        if (file.format() != DocumentFormat.XLSX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "工作簿检查支持 XLSX 文件");
        }
        return file;
    }

    private static String revision(WorkbookComparisonSource file) throws IOException {
        return DocumentDigest.sha256("formula-inspection\n" + file.revision());
    }

    /** 在同一个已授权工作簿快照内执行具体检查。@author WangYunL */
    @FunctionalInterface
    private interface Inspection<T> {
        /**
         * 检查工作簿。
         *
         * @param file 已授权快照
         * @return 检查结果
         * @throws IOException 读取失败
         * @author WangYunL
         */
        T read(WorkbookComparisonSource file) throws IOException;
    }
}
