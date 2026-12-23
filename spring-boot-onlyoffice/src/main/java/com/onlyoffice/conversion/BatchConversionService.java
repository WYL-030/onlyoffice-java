package com.onlyoffice.conversion;

import com.onlyoffice.document.DocumentConversionCatalog;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.version.DocumentRevisionLibrary;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 核对批量转换的来源和版本，按用户、文件、版本、目标及操作标识复用已发布成品。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
@Service
class BatchConversionService {
    private static final Pattern OPERATION_ID = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final int LOCK_BUCKETS = 32;
    private final Object[] locks = new Object[LOCK_BUCKETS];
    private final DocumentConversionCatalog catalog;
    private final LocalDocumentStore store;
    private final EditableCopyService copies;
    private final DocumentRevisionLibrary revisions;

    /**
     * 装配源文件和成品服务，初始化同一转换操作共用的发布锁。
     *
     * @param catalog 来源资格与目标格式目录
     * @param store 已发布成品的本地文件库
     * @param copies 文档转换及副本发布服务
     * @param revisions 验证历史归属、权限和摘要的版本库
     * @author WangYunL
     * @since 2026-12-19
     */
    BatchConversionService(DocumentConversionCatalog catalog, LocalDocumentStore store, EditableCopyService copies,
                           DocumentRevisionLibrary revisions) {
        this.catalog = catalog;
        this.store = store;
        this.copies = copies;
        this.revisions = revisions;
        Arrays.setAll(locks, index -> new Object());
    }

    /**
     * 校验本次转换来源并发布成品，重复请求先核对读取资格再取回原结果。
     * 现稿沿用旧操作键，固定版本另计入归档文件标识和摘要。
     *
     * @param fileId 队列所选源文件标识
     * @param output 输出文件扩展名
     * @param operation 首次转换及重试沿用的操作标识
     * @param revision 固定版本引用，传入 null 时使用执行时的现稿
     * @return 新发布的成品或同次操作已发布的成品
     * @throws IOException 读取来源、版本或成品失败
     * @author WangYunL
     * @since 2026-12-19
     */
    LocalDocumentStore.Document convert(String fileId, String output, String operation, BatchConversionRevision revision) throws IOException {
        if (operation == null || !OPERATION_ID.matcher(operation).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "转换操作标识无效");
        }
        DocumentFormat target = DocumentFormat.fromName("conversion." + output);
        String seed = "batch-conversion\n" + SessionIdentity.username() + "\n" + fileId + "\n" + target.extension() + "\n" + operation;
        if (revision != null) {
            seed += "\nrevision\n" + revision.fileId + "\n" + revision.digest;
        }
        UUID resultId = UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
        synchronized (locks[Math.floorMod(resultId.hashCode(), locks.length)]) {
            LocalDocumentStore.Document source = catalog.require(fileId, target);
            if (revision != null) {
                source = revisions.timelineSource(source, revision.fileId, revision.digest);
            }
            LocalDocumentStore.Document actual = store.findConversionResult(resultId.toString());
            if (actual != null) {
                return actual;
            }
            return copies.create(source, target, resultId.toString());
        }
    }

    /**
     * 核对同一版本链中对应的快照，成功时保留指定内容，后续转换再次核对。
     *
     * @param fileId 队列所选源文件标识
     * @param revision 待固定版本的实际文件标识和摘要
     * @throws IOException 读取或保留版本快照失败
     * @author WangYunL
     * @since 2026-12-19
     */
    void pin(String fileId, BatchConversionRevision revision) throws IOException {
        revisions.timelineSource(catalog.requireOrdinary(fileId), revision.fileId, revision.digest);
    }
}
