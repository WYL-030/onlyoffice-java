package com.onlyoffice.document;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/** 打包文件库中已经检查过的 Office 属性清理副本。@author WangYunL */
@RestController
@RequestMapping("/api/documents/office-properties")
class OfficePropertiesBatchController {
    private final OfficePropertiesBatchService batch;

    OfficePropertiesBatchController(OfficePropertiesBatchService batch) {
        this.batch = batch;
    }

    @PostMapping("/batch-download")
    void download(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        batch.download(request, response);
    }
}
