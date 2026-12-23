package com.onlyoffice.document.storage;

import com.fasterxml.jackson.databind.JsonNode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 批量请求先校验整个清单，再复用逐文件回收和恢复规则，逐项报告结果。@author WangYunL */
@Service
class DocumentTrashBatch {
    private static final Logger LOG = LoggerFactory.getLogger(DocumentTrashBatch.class);
    private static final int MAX_FILES = 20;
    private final DocumentTrashService trash;

    DocumentTrashBatch(DocumentTrashService trash) {
        this.trash = trash;
    }

    List<Result> apply(JsonNode request, boolean restoring) {
        DocumentTrashService.requireAuthority();
        JsonNode files = validate(request, restoring);
        List<Result> results = new ArrayList<>(files.size());
        for (JsonNode item : files) {
            results.add(applyFile(item, restoring));
        }
        return results;
    }

    private static JsonNode validate(JsonNode request, boolean restoring) {
        JsonNode files = request.path("files");
        if (!files.isArray() || files.isEmpty() || files.size() > MAX_FILES) {
            throw invalid("批量操作需要选择 1 至 20 个文件");
        }
        Set<String> ids = new HashSet<>(files.size());
        for (JsonNode item : files) {
            String id = identifier(item.path("id"));
            if (!ids.add(id)) {
                throw invalid("批量文件标识重复，请重新选择");
            }
            if (restoring) {
                identifier(item.path("cycle"));
            } else {
                validateMove(item);
            }
        }
        return files;
    }

    private static void validateMove(JsonNode item) {
        identifier(item.path("operationId"));
        JsonNode name = item.path("expectedName");
        if (!name.isTextual() || name.asText().isEmpty() || name.asText().length() > LocalDocumentStore.MAX_FILENAME_LENGTH) {
            throw invalid("缺少有效的原文件名，请重新选择");
        }
        JsonNode cycle = item.path("expectedCycle");
        boolean emptyCycle = cycle.isTextual() && cycle.asText().isEmpty();
        if (!cycle.isMissingNode() && !emptyCycle) {
            identifier(cycle);
        }
    }

    private Result applyFile(JsonNode item, boolean restoring) {
        String id = item.path("id").asText();
        try {
            if (restoring) {
                trash.restore(id, item);
            } else {
                trash.move(id, item);
            }
            return new Result(id, HttpStatus.NO_CONTENT.value(), "");
        } catch (ResponseStatusException failure) {
            return new Result(id, failure.getStatus().value(), failure.getReason());
        } catch (IOException failure) {
            LOG.warn("批量回收站操作中的一个文件暂时无法读写");
            return new Result(id, HttpStatus.INTERNAL_SERVER_ERROR.value(), "暂时无法读写文件状态，请重试");
        }
    }

    private static String identifier(JsonNode node) {
        String value = node.asText("");
        if (!node.isTextual() || !LocalDocumentStore.validId(value)) {
            throw invalid("文件或回收周期标识无效，请重新选择");
        }
        return value;
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    /** 返回原顺序的处理结果，前端可按稳定文件标识保留失败项。@author WangYunL */
    static final class Result {
        public final String id;
        public final int status;
        public final String message;

        private Result(String id, int status, String message) {
            this.id = id;
            this.status = status;
            this.message = message;
        }
    }
}
