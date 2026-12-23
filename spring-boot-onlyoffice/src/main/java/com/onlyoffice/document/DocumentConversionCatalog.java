package com.onlyoffice.document;

import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 工作台转换只列出普通文件，由服务端统一核对来源资格和可用目标。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
@Service
public class DocumentConversionCatalog {
    /** DOCX 专用的图文归档下载标识，不作为 Office 转换格式或文件扩展名。@author WangYunL 2026-12-20 */
    public static final String MARKDOWN_ARCHIVE = "md-zip";
    /** 文档服务支持的文本到 EPUB 来源，电子书自身可转回 DOCX。@author WangYunL */
    private static final Set<DocumentFormat> EPUB_SOURCES = EnumSet.of(DocumentFormat.DOCX, DocumentFormat.DOC, DocumentFormat.ODT,
        DocumentFormat.RTF, DocumentFormat.TXT);
    private final LocalDocumentStore store;
    private final ReportDocumentAccess access;

    /**
     * 注入本地文件库和报告文件访问规则。
     *
     * @param store 本地文件库
     * @param access 报告文件归属和访问检查服务
     * @author WangYunL
     * @since 2026-12-19
     */
    DocumentConversionCatalog(LocalDocumentStore store, ReportDocumentAccess access) {
        this.store = store;
        this.access = access;
    }

    /**
     * 汇总可供批量转换的普通文件及其目标格式。
     *
     * @return 具有可用输出格式的普通文件清单
     * @throws IOException 读取文件库或报告关联信息失败
     * @author WangYunL
     * @since 2026-12-19
     */
    public List<Map<String, Object>> sources() throws IOException {
        Set<String> managed = access.managedDocumentIds();
        List<Map<String, Object>> result = new ArrayList<>();
        for (LocalDocumentStore.Document document : store.list()) {
            if (document.isInternal() || managed.contains(document.getId())) {
                continue;
            }
            List<DocumentFormat> available = targets(document.format());
            if (!available.isEmpty()) {
                Map<String, Object> row = new LinkedHashMap<>(5);
                row.put("id", document.getId());
                row.put("name", document.getName());
                row.put("fileType", document.getFileType());
                row.put("size", document.getSize());
                row.put("targets", available.stream().map(DocumentFormat::extension).collect(Collectors.toList()));
                result.add(row);
            }
        }
        return result;
    }

    /**
     * 在发起转换时重新核对读取权限和输出格式。
     *
     * @param id 队列中的源文件标识
     * @param target 待输出的文件格式
     * @return 可供指定目标格式转换的源文件
     * @throws IOException 读取文件或报告关联信息失败
     * @author WangYunL
     * @since 2026-12-19
     */
    public LocalDocumentStore.Document require(String id, DocumentFormat target) throws IOException {
        LocalDocumentStore.Document document = requireOrdinary(id);
        if (!targets(document.format()).contains(target)) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "源文件不支持所选目标格式");
        }
        return document;
    }

    /**
     * 查询单文件下载支持的目标格式，DOCX 可导出单个 Markdown 或带图压缩包。
     *
     * @param id 待下载文件的标识
     * @return 单文件下载支持的格式标识
     * @throws IOException 读取文件或报告关联信息失败
     * @author WangYunL
     * @since 2026-12-20
     */
    public List<String> targetsFor(String id) throws IOException {
        DocumentFormat source = requireOrdinary(id).format();
        List<String> formats = targets(source).stream().map(DocumentFormat::extension).collect(Collectors.toList());
        if (source == DocumentFormat.DOCX) {
            formats.add("md");
            formats.add(MARKDOWN_ARCHIVE);
        }
        return formats;
    }

    /**
     * 核对 Word 单次导出 Markdown 的来源。
     *
     * @param id 源文件标识
     * @return 已授权的 DOCX 文件
     * @throws IOException 读取文件或报告关联信息失败
     * @author WangYunL
     * @since 2026-12-19
     */
    public LocalDocumentStore.Document requireMarkdownSource(String id) throws IOException {
        LocalDocumentStore.Document document = requireOrdinary(id);
        if (document.format() != DocumentFormat.DOCX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Markdown 导出支持 DOCX");
        }
        return document;
    }

    /**
     * 核对导出内嵌图片的 Office 文件类型和读取权限。
     *
     * @param id 源文件标识
     * @return 已授权的 DOCX、XLSX 或 PPTX 文件
     * @throws IOException 读取文件或报告关联信息失败
     * @author WangYunL
     * @since 2026-12-19
     */
    public LocalDocumentStore.Document requireOfficeImageSource(String id) throws IOException {
        LocalDocumentStore.Document document = requireOrdinary(id);
        DocumentFormat format = document.format();
        if (format != DocumentFormat.DOCX && format != DocumentFormat.XLSX && format != DocumentFormat.PPTX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "图片导出支持 DOCX、XLSX 和 PPTX");
        }
        return document;
    }

    /**
     * 核对演示文稿媒体清单、音视频及幻灯片提取共用的文件来源。
     *
     * @param id 演示文稿标识
     * @return 已授权的 PPTX 文件
     * @throws IOException 读取文件或报告关联信息失败
     * @author WangYunL
     * @since 2026-12-20
     */
    public LocalDocumentStore.Document requirePresentationMediaSource(String id) throws IOException {
        LocalDocumentStore.Document source = requireOrdinary(id);
        if (source.format() != DocumentFormat.PPTX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "幻灯片和音视频提取支持 PPTX 文件");
        }
        return source;
    }

    /**
     * 转换及固定源版本共用普通文件库读取检查，排除内部文件和受报告管理的文档。
     *
     * @param id 待核对的源文件标识
     * @return 当前账号可读取的普通库文件
     * @throws IOException 读取文件或报告关联信息失败
     * @author WangYunL
     * @since 2026-12-19
     */
    public LocalDocumentStore.Document requireOrdinary(String id) throws IOException {
        LocalDocumentStore.Document document = store.require(id);
        SessionIdentity.requireRead(access, id, document.isInternal());
        if (document.isInternal() || access.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "报告文件请使用报告下载或打印");
        }
        return document;
    }

    /**
     * 根据源格式确定批量转换可用目标和默认顺序。
     *
     * @param source 当前文件格式
     * @return 可选的输出格式列表，无可用格式时返回空列表
     * @author WangYunL
     * @since 2026-12-19
     */
    private static List<DocumentFormat> targets(DocumentFormat source) {
        if (source.imagePreview() || source == DocumentFormat.PDF) {
            return Collections.emptyList();
        }
        List<DocumentFormat> result = new ArrayList<>(2);
        result.add(DocumentFormat.PDF);
        DocumentFormat target = source.editableCopyFormat();
        if (target == null) {
            switch (source) {
                case DOCX: target = DocumentFormat.ODT; break;
                case XLSX: target = DocumentFormat.ODS; break;
                case PPTX: target = DocumentFormat.ODP; break;
                case TXT: target = DocumentFormat.DOCX; break;
                case CSV: target = DocumentFormat.XLSX; break;
                default: break;
            }
        }
        if (target != null) {
            result.add(target);
        }
        if (EPUB_SOURCES.contains(source)) {
            result.add(DocumentFormat.EPUB);
        }
        return result;
    }
}
