package com.onlyoffice.conversion.image;

import com.onlyoffice.document.storage.DocumentFormat;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 从 Office 主部件遍历包内关系，仅收集被引用的图片部件。@author WangYunL */
final class OfficeImageParts {
    private static final int MAX_PARTS = 2048;
    private static final int MAX_IMAGES = 160;
    private static final String IMAGE_RELATION = "/image";
    private static final Map<String, String> EXTENSIONS = extensions();

    private OfficeImageParts() {
    }

    static List<Image> collect(OPCPackage file, DocumentFormat format) throws InvalidFormatException {
        List<PackagePart> main = file.getPartsByContentType(mainType(format));
        if (main.size() != 1) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法识别 Office 文档的主部件");
        }
        Deque<PackagePart> pending = new ArrayDeque<>();
        Set<String> visited = new HashSet<>(16);
        Map<String, Image> images = new LinkedHashMap<>(16);
        pending.add(main.get(0));
        visited.add(main.get(0).getPartName().getName());
        while (!pending.isEmpty()) {
            PackagePart owner = pending.removeFirst();
            String source = owner.getPartName().getName();
            for (PackageRelationship relation : owner.getRelationships()) {
                if (relation.getTargetMode() != TargetMode.INTERNAL) {
                    continue;
                }
                PackagePart target = owner.getRelatedPart(relation);
                if (target == null || target.isRelationshipPart()) {
                    continue;
                }
                if (relation.getRelationshipType().endsWith(IMAGE_RELATION)) {
                    addImage(images, target, source);
                } else if (visited.add(target.getPartName().getName())) {
                    if (visited.size() > MAX_PARTS) {
                        throw limit("Office 文档的内部组成部件过多");
                    }
                    pending.addLast(target);
                }
            }
        }
        if (images.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "文档中没有可单独导出的内嵌图片");
        }
        return new ArrayList<>(images.values());
    }

    private static void addImage(Map<String, Image> images, PackagePart part, String source) {
        String extension = EXTENSIONS.get(part.getContentType().toLowerCase(Locale.ROOT));
        if (extension == null) {
            return;
        }
        String path = part.getPartName().getName();
        Image found = images.get(path);
        if (found == null) {
            if (images.size() >= MAX_IMAGES) {
                throw limit("单份文件最多导出 160 个图片部件");
            }
            found = new Image(part, "image-" + (images.size() + 1) + "." + extension);
            images.put(path, found);
        }
        found.sources.add(source);
    }

    private static String mainType(DocumentFormat format) {
        switch (format) {
            case DOCX: return "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";
            case XLSX: return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml";
            case PPTX: return "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml";
            default: throw new IllegalArgumentException("不支持的图片导出格式");
        }
    }

    private static Map<String, String> extensions() {
        Map<String, String> types = new LinkedHashMap<>(16);
        types.put("image/png", "png");
        types.put("image/jpeg", "jpg");
        types.put("image/gif", "gif");
        types.put("image/bmp", "bmp");
        types.put("image/tiff", "tif");
        types.put("image/webp", "webp");
        types.put("image/svg+xml", "svg");
        types.put("image/x-emf", "emf");
        types.put("image/emf", "emf");
        types.put("image/x-wmf", "wmf");
        types.put("image/wmf", "wmf");
        return types;
    }

    private static ResponseStatusException limit(String message) {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, message);
    }

    /** 同一图片部件导出一次，保留所有引用部件。@author WangYunL */
    static final class Image {
        final PackagePart part;
        final String filename;
        final Set<String> sources = new LinkedHashSet<>();

        Image(PackagePart part, String filename) {
            this.part = part;
            this.filename = filename;
        }
    }
}
