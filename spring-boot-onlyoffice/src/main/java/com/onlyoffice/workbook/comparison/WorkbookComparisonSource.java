package com.onlyoffice.workbook.comparison;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.workbook.xml.WorkbookArchiveBudget;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** 工作簿和它实际读取的快照共用生命周期，源变更时不混用两个版本。@author WangYunL */
public final class WorkbookComparisonSource implements Closeable {
    private static final int MAX_SOURCE_BYTES = 16 * WorkbookArchiveBudget.MIB;
    private static final int MAX_EXPANDED_MEGABYTES = 40;
    /** 源工作簿名称，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final String name;
    @JsonIgnore
    public final XSSFWorkbook workbook;
    @JsonIgnore
    public final Path snapshot;
    private final LocalDocumentStore.Document file;
    private final boolean ownsSnapshot;

    WorkbookComparisonSource(LocalDocumentStore.Document file, XSSFWorkbook workbook, Path snapshot) {
        this(file, workbook, snapshot, true);
    }

    private WorkbookComparisonSource(LocalDocumentStore.Document file, XSSFWorkbook workbook, Path snapshot, boolean ownsSnapshot) {
        this.file = file;
        this.name = file.getName();
        this.workbook = workbook;
        this.snapshot = snapshot;
        this.ownsSnapshot = ownsSnapshot;
    }

    /** 比较和公式检查使用同一套大小、解包预算与快照生命周期。@author WangYunL */
    public static WorkbookComparisonSource read(LocalDocumentStore store, LocalDocumentStore.Document file) throws IOException {
        Path snapshot = store.snapshot(file, UUID.randomUUID().toString().replace("-", ""));
        boolean ready = false;
        try {
            if (Files.size(snapshot) > MAX_SOURCE_BYTES) {
                throw WorkbookComparisonResult.tooLarge("单份 XLSX 工作簿最多 16 MB");
            }
            WorkbookArchiveBudget.check(snapshot, MAX_EXPANDED_MEGABYTES);
            XSSFWorkbook workbook;
            try (InputStream input = Files.newInputStream(snapshot)) {
                workbook = new XSSFWorkbook(input);
            }
            ready = true;
            return new WorkbookComparisonSource(file, workbook, snapshot);
        } catch (IOException failure) {
            throw unreadable(failure);
        } finally {
            if (!ready) {
                Files.deleteIfExists(snapshot);
            }
        }
    }

    public static ResponseStatusException unreadable(Throwable failure) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取工作簿，请检查文件是否受密码保护或已损坏", failure);
    }

    /** 同一工作簿使用一次冻结的内容，两侧各自持有独立工作簿对象。@author WangYunL */
    WorkbookComparisonSource duplicate() throws IOException {
        try (InputStream input = Files.newInputStream(snapshot)) {
            return new WorkbookComparisonSource(file, new XSSFWorkbook(input), snapshot, false);
        } catch (IOException failure) {
            throw unreadable(failure);
        }
    }

    /** 只读表格视图沿用源文件的显示名称与格式。@author WangYunL */
    public LocalDocumentStore.Document document() {
        return file;
    }

    public String revision() throws IOException {
        // 历史资源以包含文件标识和摘要的版本标识参与指纹，现稿计算口径保持一致。@author WangYunL
        String sourceId = file.getId() == null ? file.familyId() : file.getId();
        return sourceId + '\n' + DocumentDigest.sha256(name) + '\n' + DocumentDigest.sha256(snapshot);
    }

    @Override
    public void close() throws IOException {
        try {
            workbook.close();
        } finally {
            if (ownsSnapshot) {
                Files.deleteIfExists(snapshot);
            }
        }
    }
}
