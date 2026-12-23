package com.onlyoffice.editor.history;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletResponse;

/** 当前只读会话的原生版本时间线接口。@author WangYunL */
@RestController
@RequestMapping("/api/onlyoffice/editor-history/{key}")
class EditorVersionHistoryController {
    private final EditorVersionHistory history;
    private final ObjectMapper json;
    private final EditorVersionArchiveSigner signer;

    EditorVersionHistoryController(EditorVersionHistory history, ObjectMapper json, EditorVersionArchiveSigner signer) {
        this.history = history;
        this.json = json;
        this.signer = signer;
    }

    @GetMapping
    public List<Map<String, Object>> entries(@PathVariable("key") String key) throws IOException {
        return history.entries(key, SessionIdentity.username());
    }

    @GetMapping("/data")
    public Map<String, Object> data(@PathVariable("key") String key, @RequestParam("version") int version,
                                    @RequestParam(value = "fileId", defaultValue = "") String fileId,
                                    @RequestParam(value = "digest", defaultValue = "") String digest) throws IOException {
        return history.data(key, SessionIdentity.username(), fileId, digest, version);
    }

    /** 完整生成并校验两个 ZIP 条目后才开始响应，失败时立即删除临时包。@author WangYunL */
    @PostMapping("/bundle")
    public void bundle(@PathVariable("key") String key, @RequestBody JsonNode request,
                       HttpServletResponse response) throws IOException {
        EditorVersionArchive.Pair sources = history.bundleSources(key, SessionIdentity.username(), request);
        Path output = Files.createTempFile("office-history-bundle-", ".zip");
        try {
            EditorVersionArchive.write(output, sources, json, signer);
            DownloadResponses.sendAttachment(response, "版本留档.zip", "application/zip", output);
        } finally {
            Files.deleteIfExists(output);
        }
    }
}
