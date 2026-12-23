package com.onlyoffice.presentation.media;

import com.onlyoffice.presentation.slide.PresentationInspectionGeometry;
import com.onlyoffice.presentation.slide.PresentationMediaDependencies;
import com.onlyoffice.presentation.slide.PresentationSlideMap;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.util.XMLHelper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 按原稿顺序识别幻灯片实际引用的包内音视频，重复部件共用一条记录。@author WangYunL */
final class PresentationMediaCatalog {
    private static final String PRESENTATION = "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml";
    private static final String SLIDE = "/slide";
    private static final String MEDIA = "/media";
    private static final String AUDIO_RELATION = "/audio";
    private static final String VIDEO_RELATION = "/video";
    private static final String AUDIO = "audio";
    private static final String VIDEO = "video";
    private static final String OCTET_STREAM = "application/octet-stream";
    private static final char SLASH = '/';
    private static final int MIB = 1024 * 1024;
    private static final int MAX_PART_XML = 4 * MIB;
    private static final int MAX_XML = 24 * MIB;
    private static final int MAX_MEDIA = 160;
    private static final int MAX_PACKAGE_PARTS = 4096;
    private static final int BUFFER_SIZE = 8192;
    private static final Map<String, String> FORMATS = formats();
    private final Map<String, Entry> media = new LinkedHashMap<>(16);
    private int xmlBytes;
    private int external;
    private int unavailable;

    static Report read(OPCPackage archive, String revision) throws IOException, InvalidFormatException {
        PresentationMediaCatalog catalog = new PresentationMediaCatalog();
        catalog.scan(archive);
        return new Report(revision, new ArrayList<>(catalog.media.values()), catalog.external, catalog.unavailable);
    }

    private void scan(OPCPackage archive) throws IOException, InvalidFormatException {
        if (archive.getParts().size() > MAX_PACKAGE_PARTS) {
            throw PresentationSlideMap.limit("PPTX 内部组成部件过多");
        }
        List<PackagePart> main = archive.getPartsByContentType(PRESENTATION);
        if (main.size() != 1) {
            throw unreadable("无法识别 PPTX 的主部件");
        }
        PackagePart document = main.get(0);
        Element order = PresentationInspectionGeometry.child(xml(document), "sldIdLst");
        int page = 0;
        for (Node node = order == null ? null : order.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element) || !"sldId".equals(node.getLocalName())) {
                continue;
            }
            if (++page > PresentationSlideMap.MAX_SLIDES) {
                throw PresentationSlideMap.limit("最多检查 160 张幻灯片的音视频");
            }
            PackageRelationship relation = document.getRelationship(PresentationMediaDependencies.relationship((Element) node, "id"));
            if (!internalSlide(relation)) {
                throw unreadable("幻灯片顺序缺少有效的包内页面关系");
            }
            PackagePart slide = document.getRelatedPart(relation);
            if (slide == null) {
                throw unreadable("PPTX 缺少幻灯片部件");
            }
            readSlide(slide, page);
        }
    }

    private static boolean internalSlide(PackageRelationship relation) {
        return relation != null && relation.getTargetMode() == TargetMode.INTERNAL && relation.getRelationshipType().endsWith(SLIDE);
    }

    private void readSlide(PackagePart slide, int page) throws IOException {
        Set<String> ids = new LinkedHashSet<>();
        PresentationMediaDependencies.references(xml(slide), (id, label) -> {
            if (!id.isEmpty() && !PresentationMediaDependencies.IMAGE_LABEL.equals(label)) {
                ids.add(id);
            }
        });
        for (String id : ids) {
            PackageRelationship relation = slide.getRelationship(id);
            if (relation == null) {
                unavailable++;
            } else if (relation.getTargetMode() == TargetMode.EXTERNAL) {
                external++;
            } else {
                add(slide, relation, page);
            }
        }
    }

    private void add(PackagePart slide, PackageRelationship relation, int page) {
        PackagePart target = relatedMedia(slide, relation);
        if (target == null || target.getSize() == 0) {
            unavailable++;
            return;
        }
        String path = target.getPartName().getName();
        Entry entry = media.get(path);
        if (entry == null) {
            String actualName = URI.create(path).getPath();
            String name = actualName.substring(actualName.lastIndexOf('/') + 1);
            String extension = mediaExtension(target, name);
            String type = FORMATS.get(extension);
            if (type == null) {
                unavailable++;
                return;
            }
            if (media.size() >= MAX_MEDIA) {
                throw PresentationSlideMap.limit("单份 PPTX 最多导出 160 个音视频部件");
            }
            entry = new Entry(media.size() + 1, name, type, extension, target);
            media.put(path, entry);
        }
        entry.pages.add(page);
    }

    /** Office 也可能为媒体使用通用的包内后缀，此时用已知的声明格式命名下载文件。@author WangYunL */
    private static String mediaExtension(PackagePart target, String name) {
        String mime = target.getContentType().toLowerCase(Locale.ROOT);
        String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String type = FORMATS.get(extension);
        boolean matching = OCTET_STREAM.equals(mime) || mime.startsWith(type + SLASH);
        if (type != null && matching) {
            return extension;
        }
        int separator = mime.indexOf(SLASH);
        if (separator < 0) {
            return "";
        }
        String kind = mime.substring(0, separator);
        String subtype = mime.substring(separator + 1);
        String inferred = inferredExtension(kind, subtype);
        return kind.equals(FORMATS.get(inferred)) ? inferred : "";
    }

    private static String inferredExtension(String kind, String subtype) {
        switch (subtype) {
            case "mpeg": return AUDIO.equals(kind) ? "mp3" : "mpeg";
            case "mp4": return AUDIO.equals(kind) ? "m4a" : "mp4";
            case "quicktime": return "mov";
            case "x-msvideo": return "avi";
            case "x-ms-wma": return "wma";
            case "x-ms-wmv": return "wmv";
            case "vnd.wave": return "wav";
            default: return subtype.startsWith("x-") ? subtype.substring(2) : subtype;
        }
    }

    private static PackagePart relatedMedia(PackagePart slide, PackageRelationship relation) {
        String suffix = relation.getRelationshipType();
        if (!(suffix.endsWith(AUDIO_RELATION) || suffix.endsWith(VIDEO_RELATION) || suffix.endsWith(MEDIA))) {
            return null;
        }
        try {
            return slide.getRelatedPart(relation);
        } catch (InvalidFormatException | IllegalArgumentException ignored) {
            return null;
        }
    }

    private Element xml(PackagePart part) throws IOException {
        try (InputStream input = part.getInputStream()) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[BUFFER_SIZE];
            int count;
            while ((count = input.read(buffer)) != -1) {
                xmlBytes += count;
                if (data.size() + count > MAX_PART_XML || xmlBytes > MAX_XML) {
                    throw PresentationSlideMap.limit("PPTX 幻灯片结构超过媒体清单的读取上限");
                }
                data.write(buffer, 0, count);
            }
            return XMLHelper.newDocumentBuilder().parse(new ByteArrayInputStream(data.toByteArray())).getDocumentElement();
        } catch (SAXException failure) {
            throw unreadable("无法读取幻灯片媒体引用");
        }
    }

    private static Map<String, String> formats() {
        Map<String, String> formats = new LinkedHashMap<>(16);
        for (String extension : new String[] {"aac", "aif", "aiff", "flac", "m4a", "mp3", "oga", "ogg", "opus", "wav", "wma"}) {
            formats.put(extension, AUDIO);
        }
        for (String extension : new String[] {"avi", "m4v", "mkv", "mov", "mp4", "mpeg", "mpg", "ogv", "webm", "wmv"}) {
            formats.put(extension, VIDEO);
        }
        return formats;
    }

    private static ResponseStatusException unreadable(String message) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }

    /** 公开清单只暴露名称、类型和页码，包内部件仅供服务端写出附件。@author WangYunL */
    static final class Entry {
        public final int id;
        public final String sourceName;
        public final String kind;
        public final String filename;
        public final Set<Integer> pages = new LinkedHashSet<>();
        final PackagePart part;

        Entry(int id, String sourceName, String kind, String extension, PackagePart part) {
            this.id = id;
            this.sourceName = sourceName;
            this.kind = kind;
            this.filename = kind + '-' + id + '.' + extension;
            this.part = part;
        }
    }

    /** 外链及缺失或无法识别的引用统计均按页内关系计数。@author WangYunL */
    static final class Report {
        public final String revision;
        public final List<Entry> entries;
        public final int externalReferences;
        public final int unavailableReferences;

        Report(String revision, List<Entry> entries, int externalReferences, int unavailableReferences) {
            this.revision = revision;
            this.entries = entries;
            this.externalReferences = externalReferences;
            this.unavailableReferences = unavailableReferences;
        }
    }
}
