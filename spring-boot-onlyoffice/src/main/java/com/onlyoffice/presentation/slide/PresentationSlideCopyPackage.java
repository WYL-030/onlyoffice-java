package com.onlyoffice.presentation.slide;

import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.springframework.http.HttpStatus;
import org.springframework.util.StreamUtils;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.xml.transform.TransformerException;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/** PPTX 页级副本共用原始页序、签名检查和未改部件复制。@author WangYunL */
public final class PresentationSlideCopyPackage {
    private static final String SIGNATURE_ORIGIN = "http://schemas.openxmlformats.org/package/2006/relationships/digital-signature/origin";

    private PresentationSlideCopyPackage() {
    }

    public static void write(Path source, Path output, Edit edit) throws IOException {
        Map<String, Document> updates = new HashMap<>(16);
        try (InputStream input = Files.newInputStream(source); XMLSlideShow show = new XMLSlideShow(input)) {
            if (show.getPackage().getRelationshipsByType(SIGNATURE_ORIGIN).size() > 0) {
                throw signed();
            }
            List<XSLFSlide> slides = show.getSlides();
            if (slides.size() > PresentationSlideMap.MAX_SLIDES) {
                throw PresentationSlideMap.limit("最多处理 160 张幻灯片");
            }
            edit.apply(new Slides(slides, updates));
        }
        save(source, output, updates, Collections.emptyMap());
    }

    /** 原样复制其余部件，仅替换或新增调用方明确指定的 XML。@author WangYunL */
    public static void save(Path source, Path output, Map<String, Document> updates, Map<String, Document> added) throws IOException {
        try (ZipFile original = new ZipFile(source.toFile());
             ZipOutputStream target = new ZipOutputStream(Files.newOutputStream(output))) {
            Enumeration<? extends ZipEntry> entries = original.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.getName().startsWith("_xmlsignatures/")) {
                    throw signed();
                }
                target.putNextEntry(new ZipEntry(entry.getName()));
                Document replacement = updates.remove(entry.getName());
                if (replacement != null) {
                    XMLHelper.newTransformer().transform(new DOMSource(replacement), new StreamResult(target));
                } else if (!entry.isDirectory()) {
                    try (InputStream bytes = original.getInputStream(entry)) {
                        StreamUtils.copy(bytes, target);
                    }
                }
                target.closeEntry();
            }
            for (Map.Entry<String, Document> entry : added.entrySet()) {
                if (original.getEntry(entry.getKey()) != null) {
                    throw new IOException("PPTX 部件名称已存在");
                }
                target.putNextEntry(new ZipEntry(entry.getKey()));
                XMLHelper.newTransformer().transform(new DOMSource(entry.getValue()), new StreamResult(target));
                target.closeEntry();
            }
        } catch (TransformerException failure) {
            throw new IOException("无法写出幻灯片部件", failure);
        }
        if (!updates.isEmpty()) {
            throw new IOException("PPTX 缺少目标幻灯片部件");
        }
    }

    private static ResponseStatusException signed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "演示文稿含数字签名，请使用未签名的原稿");
    }

    /** 仅在原始 PPTX 包仍打开时读取将要改写的页面。@author WangYunL */
    @FunctionalInterface
    public interface Edit {
        /**
         * 检查原始页状态并更新变更中的页。
         * @param slides 原始页序及其可编辑的 XML 副本
         * @throws IOException 无法读取目标页
         */
        void apply(Slides slides) throws IOException;
    }

    /** 按实际放映文稿中的物理顺序解析页码，每页只解析一次。@author WangYunL */
    public static final class Slides {
        private final List<XSLFSlide> ordered;
        private final Map<String, Document> updates;

        Slides(List<XSLFSlide> ordered, Map<String, Document> updates) {
            this.ordered = ordered;
            this.updates = updates;
        }

        boolean hidden(int page) {
            return original(page).isHidden();
        }

        /** 核对原有换片属性时无需将页加入改写清单。@author WangYunL */
        public PresentationSlideTransition transition(int page) {
            return PresentationSlideTransition.read(original(page));
        }

        public Element update(int page) throws IOException {
            PackagePart part = original(page).getPackagePart();
            String name = part.getPartName().getName().substring(1);
            Document xml = updates.get(name);
            if (xml == null) {
                try (InputStream input = part.getInputStream()) {
                    xml = XMLHelper.newDocumentBuilder().parse(input);
                    updates.put(name, xml);
                } catch (SAXException failure) {
                    throw new IOException("无法读取所选幻灯片", failure);
                }
            }
            return xml.getDocumentElement();
        }

        private XSLFSlide original(int page) {
            if (page < 1 || page > ordered.size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选幻灯片超出原稿页数");
            }
            return ordered.get(page - 1);
        }
    }
}
