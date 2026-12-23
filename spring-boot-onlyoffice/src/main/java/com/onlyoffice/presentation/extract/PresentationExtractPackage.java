package com.onlyoffice.presentation.extract;

import com.onlyoffice.presentation.slide.PresentationSlideMap;

import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackagePartName;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.springframework.http.HttpStatus;
import org.springframework.util.StreamUtils;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;

/**
 * 从演示主部件出发重建选页副本，只复制仍可达的依赖，保留原部件名和关系编号。
 * @author WangYunL
 * @since 2026-12-20
 */
final class PresentationExtractPackage {
    private static final String ROOT = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument";
    private static final String SLIDE = "application/vnd.openxmlformats-officedocument.presentationml.slide+xml";
    private static final String SIGNATURE = "http://schemas.openxmlformats.org/package/2006/relationships/digital-signature/origin";
    private static final String SIGNED_PART = "/_xmlsignatures/";
    private static final String NOTES = "/notesSlide";
    private static final String NOTES_MASTER = "/notesMaster";
    private static final String VIEW = "/viewProps";
    private static final String SHOW = "/presProps";
    private static final String THUMBNAIL = "/thumbnail";
    private final Set<PackagePartName> selected = new HashSet<>();
    private final Set<PackagePartName> scheduled = new HashSet<>();
    private final Queue<PackagePart> pending = new ArrayDeque<>();
    private final boolean keepNotes;

    /**
     * 核对实际页数和签名，按原稿物理页号确定允许复制的幻灯片。
     * @param show 原稿
     * @param pages 输出页序
     * @param notes 是否保留演讲者备注
     * @throws OpenXML4JException 包关系损坏
     * @author WangYunL 2026-12-20
     */
    private PresentationExtractPackage(XMLSlideShow show, List<Integer> pages, boolean notes) throws OpenXML4JException {
        keepNotes = notes;
        OPCPackage source = show.getPackage();
        if (source.getRelationshipsByType(SIGNATURE).size() > 0
            || source.getParts().stream().anyMatch(part -> part.getPartName().getName().startsWith(SIGNED_PART))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "演示文稿带有签名，请使用未签名的原稿");
        }
        List<XSLFSlide> slides = show.getSlides();
        if (slides.size() > PresentationSlideMap.MAX_SLIDES) {
            throw PresentationSlideMap.limit("最多处理 160 张幻灯片");
        }
        if (show.getCTPresentation().getSldIdLst() == null || show.getCTPresentation().getSldIdLst().sizeOfSldIdArray() != slides.size()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "原稿的幻灯片列表不完整");
        }
        for (int number : pages) {
            if (number > slides.size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选页码超出原稿范围");
            }
            selected.add(slides.get(number - 1).getPackagePart().getPartName());
        }
        if (selected.size() != pages.size()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "原稿中存在重复幻灯片引用");
        }
    }

    /**
     * 创建新 OPC 容器，原稿的属性摘要、预览缩略图和旧放映范围不带入副本。
     * @param source 原始快照
     * @param output 临时副本
     * @param pages 经过校验且无重复的物理页号
     * @param keepNotes 是否保留备注
     * @throws IOException 无法读取或生成演示文件
     * @author WangYunL 2026-12-20
     */
    static void write(Path source, Path output, List<Integer> pages, boolean keepNotes) throws IOException {
        try (InputStream input = Files.newInputStream(source); XMLSlideShow show = new XMLSlideShow(input);
             OutputStream out = Files.newOutputStream(output); OPCPackage target = OPCPackage.create(out)) {
            PresentationExtractPackage plan = new PresentationExtractPackage(show, pages, keepNotes);
            PackagePart main = show.getPackagePart();
            target.addRelationship(main.getPartName(), TargetMode.INTERNAL, ROOT);
            plan.enqueue(main);
            while (!plan.pending.isEmpty()) {
                PackagePart part = plan.pending.remove();
                plan.copy(part, target, part == main ? pages : null);
            }
        } catch (OpenXML4JException invalid) {
            throw new IOException("演示文稿关系无法解析", invalid);
        }
    }

    /**
     * 依赖按名称去重，防止母版与版式或备注与幻灯片的循环引用。
     * @param part 仍需复制的包部件
     * @author WangYunL 2026-12-20
     */
    private void enqueue(PackagePart part) {
        if (scheduled.add(part.getPartName())) {
            pending.add(part);
        }
    }

    /**
     * 按关系保留选中页的素材及外部链接定义，外部目标不发起请求。
     * @param original 来源部件
     * @param target 输出包
     * @param pages 主文稿需要写入的页序，其他部件为空
     * @throws IOException 部件损坏或写入失败
     * @throws OpenXML4JException 包关系无效
     * @author WangYunL 2026-12-20
     */
    private void copy(PackagePart original, OPCPackage target, List<Integer> pages) throws IOException, OpenXML4JException {
        PackagePart copy = target.createPart(original.getPartName(), original.getContentType());
        Set<String> removed = new HashSet<>();
        for (PackageRelationship rel : original.getRelationships()) {
            String type = rel.getRelationshipType();
            if (skip(type)) {
                removed.add(rel.getId());
            } else if (rel.getTargetMode() == TargetMode.EXTERNAL) {
                copy.addExternalRelationship(rel.getTargetURI().toString(), type, rel.getId());
            } else {
                PackagePart child = original.getRelatedPart(rel);
                if (SLIDE.equals(child.getContentType()) && !selected.contains(child.getPartName())) {
                    removed.add(rel.getId());
                    continue;
                }
                copy.addRelationship(child.getPartName(), TargetMode.INTERNAL, type, rel.getId());
                enqueue(child);
            }
        }
        try (InputStream input = original.getInputStream(); OutputStream out = copy.getOutputStream()) {
            if (pages != null || !removed.isEmpty() || SLIDE.equals(original.getContentType())) {
                PresentationExtractXml.write(input, out, pages, removed, keepNotes);
            } else {
                StreamUtils.copy(input, out);
            }
        }
    }

    /**
     * 删除依赖原稿页序的视图、放映范围及不需要的备注。
     * @param type 关系类型
     * @return 是否跳过
     * @author WangYunL 2026-12-20
     */
    private boolean skip(String type) {
        boolean note = type.endsWith(NOTES) || type.endsWith(NOTES_MASTER);
        boolean global = type.endsWith(VIEW) || type.endsWith(SHOW) || type.endsWith(THUMBNAIL);
        return global || !keepNotes && note;
    }
}
