package com.onlyoffice.report;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** 正式打印入口，与 Word/PDF 的查看和历史文件下载区分。@author WangYunL */
@RestController
@RequestMapping("/api/reports")
class ReportPrintController {
    private final ReportPrintWorkflow printing;

    ReportPrintController(ReportPrintWorkflow printing) {
        this.printing = printing;
    }

    @GetMapping("/print")
    public List<Map<String, Object>> list(@RequestParam(required = false) String printStatus,
                                         Authentication user) throws IOException {
        return printing.list(printStatus, user);
    }

    @GetMapping("/{id}/print/context")
    public ResponseEntity<Map<String, Object>> context(@PathVariable String id, Authentication user) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(printing.context(id, user));
    }

    @GetMapping(value = "/{id}/print/file", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> file(@PathVariable String id, @RequestParam String fileId,
                                      @RequestParam Integer version, Authentication user) throws IOException {
        ReportPrintWorkflow.PrintFile file = printing.file(id, fileId, version, user);
        ResponseEntity<byte[]> pdf = ReportController.pdf(file.pdf, file.title);
        return ResponseEntity.ok().headers(pdf.getHeaders()).cacheControl(CacheControl.noStore()).body(pdf.getBody());
    }

    @PostMapping("/{id}/print/confirm")
    public Map<String, Object> confirm(@PathVariable String id, @RequestBody Confirmation request,
                                       Authentication user) throws IOException {
        return printing.confirm(id, request, user);
    }

    /** 登录身份作为操作人，请求只提交快照和幂等键。@author WangYunL */
    static final class Confirmation {
        public String fileId;
        public Integer version;
        public String requestId;
    }
}
