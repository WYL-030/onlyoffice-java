package com.onlyoffice.presentation.extract;

import org.apache.poi.util.XMLHelper;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.xml.transform.TransformerException;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/**
 * 按原稿物理顺序挑选幻灯片节点，移除依赖旧放映及已删页面的跳转。
 * @author WangYunL
 * @since 2026-12-20
 */
final class PresentationExtractXml {
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String ID = "id";
    private static final String SLIDES = "sldIdLst";
    private static final String SLIDE = "sldId";
    private static final String CUSTOM = "custShowLst";
    private static final String SECTION = "sectionLst";
    private static final String EXTENSION = "ext";
    private static final String NOTES = "notesMasterIdLst";
    private static final String CLICK = "hlinkClick";
    private static final String HOVER = "hlinkHover";
    private static final String CUSTOM_ACTION = "ppaction://customshow";

    /** 工具类不创建实例。@author WangYunL 2026-12-20 */
    private PresentationExtractXml() {
    }

    /**
     * 使用受限 XML 解析器修正原部件，非主文稿只调整跳转。
     * @param input 原 XML
     * @param out 输出流
     * @param pages 主文稿的目标页序
     * @param removed 当前部件已删除的关系编号
     * @param keepNotes 是否保留备注母版
     * @throws IOException 无法重建部件
     * @author WangYunL 2026-12-20
     */
    static void write(InputStream input, OutputStream out, List<Integer> pages, Set<String> removed, boolean keepNotes)
        throws IOException {
        try {
            Document document = XMLHelper.newDocumentBuilder().parse(input);
            Element root = document.getDocumentElement();
            if (pages != null) {
                reorder(root, pages);
            }
            clean(root, removed, pages != null, keepNotes);
            XMLHelper.newTransformer().transform(new DOMSource(document), new StreamResult(out));
        } catch (SAXException | TransformerException invalid) {
            throw new IOException("无法处理幻灯片 XML", invalid);
        }
    }

    /**
     * 只重排主部件直属列表，保留原幻灯片 ID 与引用编号。
     * @param root 文稿根元素
     * @param pages 目标序号
     * @throws IOException 原稿页序缺失
     * @author WangYunL 2026-12-20
     */
    private static void reorder(Element root, List<Integer> pages) throws IOException {
        for (Node list = root.getFirstChild(); list != null; list = list.getNextSibling()) {
            if (!SLIDES.equals(list.getLocalName())) {
                continue;
            }
            List<Node> slides = new ArrayList<>();
            while (list.hasChildNodes()) {
                Node child = list.removeChild(list.getFirstChild());
                if (SLIDE.equals(child.getLocalName())) {
                    slides.add(child);
                }
            }
            for (int page : pages) {
                if (page > slides.size()) {
                    throw new IOException("幻灯片页号不一致");
                }
                list.appendChild(slides.get(page - 1));
            }
            return;
        }
        throw new IOException("缺少幻灯片页序");
    }

    /**
     * 移除旧节列表、自定义放映及失效的点击或悬停动作，保留图形和原文字。
     * @param parent 待检查容器
     * @param removed 原部件中已移除的关系标识
     * @param main 是否主文稿
     * @param keepNotes 是否保留备注
     * @throws IOException 存在无法安全删除的引用
     * @author WangYunL 2026-12-20
     */
    private static void clean(Element parent, Set<String> removed, boolean main, boolean keepNotes) throws IOException {
        for (Node node = parent.getFirstChild(); node != null;) {
            Node current = node;
            node = node.getNextSibling();
            if (!(current instanceof Element)) {
                continue;
            }
            Element element = (Element) current;
            String name = element.getLocalName();
            boolean sectionExtension = main && EXTENSION.equals(name) && element.getElementsByTagNameNS("*", SECTION).getLength() > 0;
            boolean obsolete = CUSTOM.equals(name) || SECTION.equals(name) || !keepNotes && NOTES.equals(name);
            boolean jump = CLICK.equals(name) || HOVER.equals(name);
            boolean absent = removed.contains(element.getAttributeNS(REL, ID));
            boolean oldShow = element.getAttribute("action").startsWith(CUSTOM_ACTION);
            boolean removeLink = jump && (absent || oldShow);
            boolean removeSetting = main && (obsolete || sectionExtension);
            if (removeSetting || removeLink) {
                parent.removeChild(element);
            } else if (absent) {
                throw new IOException("所选页面含无法独立提取的跨页引用");
            } else {
                clean(element, removed, main, keepNotes);
            }
        }
    }
}
