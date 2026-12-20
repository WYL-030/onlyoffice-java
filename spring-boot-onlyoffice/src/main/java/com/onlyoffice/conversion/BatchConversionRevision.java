package com.onlyoffice.conversion;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.regex.Pattern;

/**
 * 校验批量转换引用的归档文件标识与完整内容摘要。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
final class BatchConversionRevision {
    private static final Pattern FILE_ID = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    final String fileId;
    final String digest;

    /**
     * 保存通过格式校验的源版本引用。
     *
     * @param fileId 版本实际所属的文件标识
     * @param digest 该版本已保存内容的 SHA-256 摘要
     * @author WangYunL
     * @since 2026-12-19
     */
    private BatchConversionRevision(String fileId, String digest) {
        this.fileId = fileId;
        this.digest = digest;
    }

    /**
     * 解析用户显式指定的源版本，缺字段或格式错误时拒绝请求。
     *
     * @param reference 包含文件标识与摘要的请求节点
     * @return 供版本库复核权限、归属和内容的版本引用
     * @throws ResponseStatusException 引用无效时返回 HTTP 400
     * @author WangYunL
     * @since 2026-12-19
     */
    static BatchConversionRevision read(JsonNode reference) {
        String id = reference.path("fileId").textValue();
        String hash = reference.path("digest").textValue();
        if (id == null || hash == null || !FILE_ID.matcher(id).matches() || !DIGEST.matcher(hash).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择包含完整文件标识和摘要的源版本");
        }
        return new BatchConversionRevision(id, hash);
    }
}
