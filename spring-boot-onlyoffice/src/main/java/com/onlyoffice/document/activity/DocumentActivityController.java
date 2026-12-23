package com.onlyoffice.document.activity;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.DocumentLibraryQuery;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 个人记录绑定认证账号，读写均以文件库当前权限为准。@author WangYunL */
@RestController
@RequestMapping("/api/documents")
class DocumentActivityController {
    private final DocumentActivityStore activity;
    private final DocumentLibraryQuery library;
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reportAccess;

    DocumentActivityController(DocumentActivityStore activity, DocumentLibraryQuery library,
                               LocalDocumentStore documents, ReportDocumentAccess reportAccess) {
        this.activity = activity;
        this.library = library;
        this.documents = documents;
        this.reportAccess = reportAccess;
    }

    @GetMapping("/activity")
    public Map<String, List<String>> list() throws IOException {
        String account = SessionIdentity.username();
        Set<String> readable = library.visible().stream().map(LocalDocumentStore.Document::getId).collect(Collectors.toSet());
        Map<String, List<String>> output = new LinkedHashMap<>();
        output.put("favorites", activity.favorites(account).stream().filter(readable::contains).collect(Collectors.toList()));
        output.put("recent", activity.recent(account, readable));
        return output;
    }

    @PostMapping("/{id}/favorite")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void favorite(@PathVariable("id") String id, @RequestBody JsonNode body) throws IOException {
        requireRead(id);
        JsonNode favorite = body.path("favorite");
        if (!favorite.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "favorite 必须为布尔值");
        }
        activity.favorite(SessionIdentity.username(), id, favorite.asBoolean());
    }

    @PostMapping("/{id}/opened")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void opened(@PathVariable("id") String id) throws IOException {
        requireRead(id);
        activity.opened(SessionIdentity.username(), id, System.currentTimeMillis());
    }

    private void requireRead(String id) throws IOException {
        SessionIdentity.requireRead(reportAccess, id, documents.require(id).isInternal());
    }
}
