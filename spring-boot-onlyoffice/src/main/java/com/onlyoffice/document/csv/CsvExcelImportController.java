package com.onlyoffice.document.csv;

import com.onlyoffice.document.folder.LibraryFolderIntakeService;
import com.onlyoffice.document.folder.LibraryFolderRequests;
import com.onlyoffice.document.folder.LibraryFolderStore;
import com.onlyoffice.document.storage.BlankOfficeFiles;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** 文件库 CSV 分列预览和普通 XLSX 新建接口。@author WangYunL */
@RestController
@RequestMapping("/api/documents/csv-excel")
class CsvExcelImportController {
    private final LibraryFolderIntakeService intake;

    CsvExcelImportController(LibraryFolderIntakeService intake) {
        this.intake = intake;
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    CsvImportRecordWidths.Preview preview(@RequestParam("file") MultipartFile file, @RequestParam("encoding") String encoding,
                                        @RequestParam("separator") String separator,
                                        @RequestParam(value = "firstRow", defaultValue = "1") int firstRow) throws IOException {
        CsvExcelImportSource source = CsvExcelImportSource.read(file, encoding, separator).startingAt(firstRow);
        return CsvImportRecordWidths.preview(source, firstRow);
    }

    /** 预览和发布采用同一条起始记录，并按实际选中的数据范围校验列。@author WangYunL */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    LocalDocumentStore.Document create(@RequestParam("file") MultipartFile file, @RequestParam("encoding") String encoding,
                                       @RequestParam("separator") String separator, @RequestParam("name") String inputName,
                                       @RequestParam("operationId") String inputOperation,
                                       @RequestParam(value = "folderId", defaultValue = "root") String inputFolder,
                                       @RequestParam(value = "header", defaultValue = "true") boolean header,
                                       @RequestParam(value = "firstRow", defaultValue = "1") int firstRow,
                                       @RequestParam(value = "strictRecordWidths", defaultValue = "false") boolean strictRecordWidths,
                                       @RequestParam(value = "columnOrder", required = false) List<Integer> columnOrder,
                                       @RequestParam(value = "numericColumns", required = false) List<Integer> selected) throws IOException {
        String operation = LibraryFolderRequests.uuid(inputOperation);
        String name = BlankOfficeFiles.fileName(inputName, DocumentFormat.XLSX);
        String folder = LibraryFolderStore.ROOT.equals(inputFolder) ? inputFolder : LibraryFolderRequests.uuid(inputFolder);
        if (!LibraryFolderStore.ROOT.equals(folder)) {
            LibraryFolderIntakeService.requireAuthority();
        }
        Set<Integer> numeric = new TreeSet<>();
        if (selected != null) {
            numeric.addAll(selected);
        }
        CsvExcelImportSource source = CsvExcelImportSource.read(file, encoding, separator).startingAt(firstRow);
        if (strictRecordWidths) {
            CsvImportRecordWidths.requireConsistent(source, firstRow);
        }
        CsvExcelImportWriter.validateColumns(source, numeric);
        CsvExcelImportColumns columns = CsvExcelImportColumns.read(columnOrder, source.columns);
        columns.validateNumeric(numeric);
        return intake.csvWorkbook(folder, operation, name, source, numeric, header, columns);
    }
}
