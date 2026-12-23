package com.onlyoffice.document.folder;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

/** 校验文件夹选择器提交的目录段，路径只用于工作台目录关系。@author WangYunL */
final class LibraryFolderUploadPaths {
    private static final int MAX_PATHS = 200;
    final String parentId;
    final List<List<String>> paths;

    LibraryFolderUploadPaths(JsonNode request) {
        parentId = LibraryFolderRequests.folder(request.path("parentId"));
        JsonNode entries = request.path("paths");
        if (!entries.isArray() || entries.isEmpty() || entries.size() > MAX_PATHS) {
            throw invalid("文件夹上传需要 1 至 200 个文件归属路径");
        }
        paths = new ArrayList<>(entries.size());
        String root = null;
        for (JsonNode entry : entries) {
            if (!entry.isArray() || entry.isEmpty() || entry.size() > LibraryFolderTree.MAX_DEPTH) {
                throw invalid("上传的目录路径应包含 1 至 8 层");
            }
            List<String> path = new ArrayList<>(entry.size());
            for (JsonNode segment : entry) {
                path.add(segment(segment));
            }
            if (root == null) {
                root = path.get(0);
            } else if (!root.equals(path.get(0))) {
                throw invalid("一次请选择一个本地文件夹");
            }
            paths.add(path);
        }
    }

    private static String segment(JsonNode node) {
        String name = LibraryFolderRequests.name(node);
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFKC).trim();
        boolean dot = ".".equals(normalized) || "..".equals(normalized);
        if (dot || !name.equals(node.asText())) {
            throw invalid("目录路径包含无效名称，请检查文件夹名称");
        }
        return name;
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
