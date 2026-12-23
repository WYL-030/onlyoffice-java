package com.onlyoffice.word.markdown;

import com.onlyoffice.word.xml.WordMarkPart;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 以 Word 正文可见文字的 UTF-16 偏移记录图片，只有实际输出时才登记媒体。
 *
 * @author WangYunL
 * @since 2026-12-20
 */
final class WordMarkdownPictures {
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String STRICT_REL = "http://purl.oclc.org/ooxml/officeDocument/relationships";
    private static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/";
    private static final String STRICT_DRAWING = "http://purl.oclc.org/ooxml/drawingml/";
    private static final String HOST = "wordprocessingDrawing";
    private static final String PICTURE = "picture";
    private static final String VML = "urn:schemas-microsoft-com:vml";
    private static final String OFFICE = "urn:schemas-microsoft-com:office:office";
    private static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String RUN = "r";
    private static final String PARAGRAPH = "p";
    private static final String TEXT_BOX = "txbxContent";
    private static final String DELETION = "del";
    private static final String MOVE_FROM = "moveFrom";
    private static final String ALTERNATE_CONTENT = "AlternateContent";
    private static final String WORD_DRAWING = "drawing";
    private static final String WORD_PICTURE = "pict";
    private static final String INLINE = "inline";
    private static final String ANCHOR = "anchor";
    private static final String PICTURE_NODE = "pic";
    private static final String SHAPE = "shape";
    private static final String BLIP = "blip";
    private static final String MAIN = "main";
    private static final String IMAGE_DATA = "imagedata";
    private static final int MAX_REFERENCES = 2000;
    private final Deque<Mark> pending = new ArrayDeque<>();
    private final WordMarkdownMedia media;
    private int offset;
    private int written;

    /**
     * 一份 Markdown 使用一条位置队列，章节之间可以共享同一媒体归档器。
     *
     * @param media 图文包的媒体归档器，普通文本导出传空
     * @author WangYunL
     * @since 2026-12-20
     */
    WordMarkdownPictures(WordMarkdownMedia media) {
        this.media = media;
    }

    /**
     * 重置段内坐标，纯文本模式不扫描绘图节点。
     *
     * @param paragraph 当前正文或表格中的段落
     * @author WangYunL
     * @since 2026-12-20
     */
    void read(Element paragraph) {
        pending.clear();
        if (media != null) {
            offset = 0;
            scan(paragraph, true, null);
        }
    }

    /**
     * 判断空文本段落是否还包含可展示的图片。
     *
     * @return 没有待写图片时为真
     * @author WangYunL
     * @since 2026-12-20
     */
    boolean isEmpty() {
        return pending.isEmpty();
    }

    /**
     * 取得下一处需要拆分原有文字样式的位置。
     *
     * @return 下一张图片的文字偏移，无图时返回大于任何段落长度的值
     * @author WangYunL
     * @since 2026-12-20
     */
    int nextOffset() {
        return pending.isEmpty() ? Integer.MAX_VALUE : pending.getFirst().position;
    }

    /**
     * 按原顺序写出同一偏移的连续图片，未入选的段落不会触发图片归档。
     *
     * @param output 正在拼接的行内内容
     * @param position 当前文字边界
     * @author WangYunL
     * @since 2026-12-20
     */
    void appendAt(StringBuilder output, int position) {
        while (!pending.isEmpty() && pending.getFirst().position == position) {
            written++;
            if (written > MAX_REFERENCES) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "单份 Markdown 最多包含 2000 处图片引用");
            }
            Mark mark = pending.removeFirst();
            output.append(media.reference(mark.relationship, mark.alt));
        }
    }

    /**
     * 仅计算可见游程直接子节点产生的文字。兼容分支中选择第一个含图片的分支，
     * 其余分支只推进既有文字投影使用的坐标，避免双写现代图和旧版预览图。
     *
     * @param parent 当前扫描的内容容器
     * @param capture 当前兼容分支是否允许采集图片
     * @param alt 当前图形的替代文字，尚未进入图形时为 null
     * @author WangYunL
     * @since 2026-12-20
     */
    private void scan(Element parent, boolean capture, String alt) {
        boolean run = RUN.equals(WordMarkPart.wordName(parent));
        boolean alternate = MC.equals(parent.getNamespaceURI()) && ALTERNATE_CONTENT.equals(parent.getLocalName());
        int before = pending.size();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element)) {
                continue;
            }
            String word = WordMarkPart.wordName(node);
            boolean nestedParagraph = PARAGRAPH.equals(word) || TEXT_BOX.equals(word);
            boolean hidden = DELETION.equals(word) || MOVE_FROM.equals(word);
            if (nestedParagraph || hidden) {
                continue;
            }
            String text = run ? WordMarkPart.childText(node) : null;
            if (text != null) {
                offset += text.length();
                continue;
            }
            Element element = (Element) node;
            boolean active = capture && (!alternate || before == pending.size());
            String nested = active ? description(element, word, alt) : null;
            if (nested != null) {
                record(element, nested);
            }
            scan(element, active, nested);
        }
    }

    /**
     * 从当前绘图容器读取图片说明，优先采用宿主的说明或标题，再看图片自身的属性。
     *
     * @param element 当前 XML 元素
     * @param word 当前 Word 元素名称
     * @param inherited 已从外层图形取得的说明
     * @return 当前子树采用的说明，图形外为 null
     * @author WangYunL
     * @since 2026-12-20
     */
    private static String description(Element element, String word, String inherited) {
        if (WORD_DRAWING.equals(word) || WORD_PICTURE.equals(word)) {
            return "";
        }
        if (inherited == null || !inherited.isEmpty()) {
            return inherited;
        }
        String local = element.getLocalName();
        boolean host = INLINE.equals(local) || ANCHOR.equals(local);
        if (host && drawing(element, HOST)) {
            return altOf(child(element, HOST, "docPr"));
        }
        if (PICTURE_NODE.equals(local) && drawing(element, PICTURE)) {
            return altOf(child(child(element, PICTURE, "nvPicPr"), PICTURE, "cNvPr"));
        }
        if (VML.equals(element.getNamespaceURI()) && SHAPE.equals(local)) {
            return element.getAttribute("alt").trim();
        }
        return inherited;
    }

    /**
     * 识别 DrawingML 位图和旧式 VML 图片，不读取外链地址。
     *
     * @param element 当前绘图子节点
     * @param alt 外层图形的替代文字
     * @author WangYunL
     * @since 2026-12-20
     */
    private void record(Element element, String alt) {
        String local = element.getLocalName();
        if (BLIP.equals(local) && drawing(element, MAIN)) {
            String id = relationship(element, "embed");
            pending.addLast(new Mark(offset, id.isEmpty() ? relationship(element, "link") : id, alt));
        } else if (IMAGE_DATA.equals(local) && VML.equals(element.getNamespaceURI())) {
            String title = alt.isEmpty() ? element.getAttributeNS(OFFICE, "title") : alt;
            pending.addLast(new Mark(offset, relationship(element, "id"), title));
        }
    }

    /**
     * 读取兼容版或严格版 OOXML 图片关系标识。
     *
     * @param node 图片引用节点
     * @param key 关系属性名
     * @return 关系标识，缺失时交由归档器输出占位
     * @author WangYunL
     * @since 2026-12-20
     */
    private static String relationship(Element node, String key) {
        String value = node.getAttributeNS(REL, key);
        return value.isEmpty() ? node.getAttributeNS(STRICT_REL, key) : value;
    }

    /**
     * 查找指定的直接子元素，避免跨入嵌套图形或文本框。
     *
     * @param parent 宿主元素
     * @param kind 绘图命名空间后缀
     * @param name 所需属性元素名称
     * @return 首个匹配元素，缺失时为空
     * @author WangYunL
     * @since 2026-12-20
     */
    private static Element child(Element parent, String kind, String name) {
        for (Node node = parent == null ? null : parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (name.equals(node.getLocalName()) && drawing(node, kind)) {
                return (Element) node;
            }
        }
        return null;
    }

    /**
     * 判断节点是否属于兼容或严格版绘图命名空间。
     *
     * @param node 待识别节点
     * @param kind 命名空间后缀
     * @return 命名空间匹配时为真
     * @author WangYunL
     * @since 2026-12-20
     */
    private static boolean drawing(Node node, String kind) {
        String namespace = node.getNamespaceURI();
        return (DRAWING + kind).equals(namespace) || (STRICT_DRAWING + kind).equals(namespace);
    }

    /**
     * 优先采用替代文字，缺少说明时再采用标题。
     *
     * @param properties 图形属性节点
     * @return 已去除首尾空格的图片说明
     * @author WangYunL
     * @since 2026-12-20
     */
    private static String altOf(Element properties) {
        if (properties == null) {
            return "";
        }
        String description = properties.getAttribute("descr").trim();
        return description.isEmpty() ? properties.getAttribute("title").trim() : description;
    }

    /**
     * 单个可见图片的原始位置和引用信息，不保存图片字节。
     *
     * @author WangYunL
     * @since 2026-12-20
     */
    private static final class Mark {
        final int position;
        final String relationship;
        final String alt;

        /**
         * 记录图片所在的可见文字边界。
         *
         * @param position 段内 UTF-16 偏移
         * @param relationship 当前正文图片关系编号
         * @param alt 替代文字
         * @author WangYunL
         * @since 2026-12-20
         */
        private Mark(int position, String relationship, String alt) {
            this.position = position;
            this.relationship = relationship;
            this.alt = alt;
        }
    }
}
