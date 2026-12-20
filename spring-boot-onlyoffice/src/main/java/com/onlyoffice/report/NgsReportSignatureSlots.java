package com.onlyoffice.report;

import org.apache.poi.ooxml.POIXMLDocumentPart;
import org.apache.poi.openxml4j.opc.PackagePartName;
import org.apache.poi.xwpf.usermodel.IBody;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTHdrFtrRef;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTText;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 按实际标签和文档结构定位 NGS 厂商 Word 的一对签名栏。
 * @author WangYunL
 */
final class NgsReportSignatureSlots {
    private static final String WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String WORD_DRAWING_NS = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing";
    private static final String PICTURE_NS = "http://schemas.openxmlformats.org/drawingml/2006/picture";
    private static final String MC_NS = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String VML_NS = "urn:schemas-microsoft-com:vml";
    private static final Pattern SPACES = Pattern.compile("[\\s\\u00a0\\u3000]+");
    private static final Pattern DEFAULT_DETECTOR = Pattern.compile("检测[者人]");
    private static final Pattern DEFAULT_REVIEWER = Pattern.compile("(审核|复核)[者人]");
    /** 已支持的 Word 签名栏元素和版式参数。@author WangYunL */
    private static final String[] WORD_CELL_CHILDREN = {"tcPr", "p"};
    private static final String[] WORD_PARAGRAPH_CHILDREN = {"pPr", "r", "bookmarkStart", "bookmarkEnd", "proofErr"};
    private static final String[] WORD_TEXT_RUN_CHILDREN = {"rPr", "t"};
    private static final String WORD_DRAWING_NAME = "drawing";
    private static final String ALTERNATE_CONTENT_NAME = "AlternateContent";
    private static final String WIDTH_ATTRIBUTE = "cx";
    private static final String HEIGHT_ATTRIBUTE = "cy";
    private static final Pattern POSITIVE_EXTENT = Pattern.compile("[1-9]\\d*");
    private static final List<String> CROP_EDGES = Arrays.asList("l", "t", "r", "b");
    private static final List<String> XML_TRUE_VALUES = Arrays.asList("true", "1");
    private static final String DETECTOR_ROLE = "检测者";
    private static final String REVIEWER_ROLE = "审核者";
    private static final int LEGACY_TABLE_ROWS = 2;
    private static final int LEGACY_TABLE_COLUMNS = 3;
    private static final int TABBED_MINIMUM_FIELDS = 2;

    private final Slot detector;
    private final Slot reviewer;
    private final boolean legacyReviewerLabel;

    private NgsReportSignatureSlots(Slot detector, Slot reviewer, boolean legacyReviewerLabel) {
        this.detector = detector;
        this.reviewer = reviewer;
        this.legacyReviewerLabel = legacyReviewerLabel;
    }

    /** 根据角色标签在正文和实际引用的页脚中寻找唯一签名位置。@author WangYunL */
    static NgsReportSignatureSlots find(XWPFDocument document, String detectorLabel, String reviewerLabel) {
        String detectorName = explicitLabel(detectorLabel);
        String reviewerName = explicitLabel(reviewerLabel);
        if (!detectorName.isEmpty() && detectorName.equals(reviewerName)) {
            throw new ServiceException("检测者和审核者的栏位标签须能区分，请核对原文");
        }
        Pattern detector = detectorName.isEmpty() ? DEFAULT_DETECTOR : Pattern.compile(Pattern.quote(detectorName));
        Pattern reviewer = reviewerName.isEmpty() ? DEFAULT_REVIEWER : Pattern.compile(Pattern.quote(reviewerName));

        List<Supplier<NgsReportSignatureSlots>> candidates = new ArrayList<>();
        boolean allowLegacy = detectorName.isEmpty() && reviewerName.isEmpty();
        collectSlots(document, detector, reviewer, allowLegacy, candidates);
        for (XWPFFooter footer : referencedFooters(document)) {
            collectSlots(footer, detector, reviewer, allowLegacy, candidates);
        }
        if (candidates.isEmpty()) {
            throw new ServiceException("未找到检测签名栏和审核签名栏，请核对报告中的实际标签和版式");
        }
        if (candidates.size() != 1) {
            throw ambiguous();
        }
        return candidates.get(0).get();
    }

    /** 正文与每个页脚部件使用同样的表格和段落定位规则。@author WangYunL */
    private static void collectSlots(IBody body, Pattern detector, Pattern reviewer, boolean allowLegacy,
            List<Supplier<NgsReportSignatureSlots>> candidates) {
        for (XWPFTable table : body.getTables()) {
            if (allowLegacy && isLegacyTable(table)) {
                candidates.add(() -> new NgsReportSignatureSlots(
                    requireCell(table.getRow(0).getCell(1), detector, DETECTOR_ROLE),
                    requireCell(table.getRow(0).getCell(2), detector, REVIEWER_ROLE), true));
                continue;
            }
            collectTableSlots(table, detector, reviewer, candidates);
        }
        collectParagraphSlots(body, detector, reviewer, candidates);
    }

    /** 只读取节引用的页脚。同一部件由多个区段共享时只检查一次。@author WangYunL */
    private static Collection<XWPFFooter> referencedFooters(XWPFDocument document) {
        Map<PackagePartName, XWPFFooter> footers = new LinkedHashMap<>();
        for (XWPFParagraph paragraph : document.getParagraphs()) {
            CTPPr properties = paragraph.getCTP().getPPr();
            if (properties != null) {
                collectSectionFooters(document, properties.getSectPr(), footers);
            }
        }
        collectSectionFooters(document, document.getDocument().getBody().getSectPr(), footers);
        return footers.values();
    }

    private static void collectSectionFooters(XWPFDocument document, CTSectPr section,
            Map<PackagePartName, XWPFFooter> footers) {
        if (section == null) {
            return;
        }
        for (CTHdrFtrRef reference : section.getFooterReferenceList()) {
            POIXMLDocumentPart part = document.getRelationById(reference.getId());
            if (part instanceof XWPFFooter) {
                footers.putIfAbsent(part.getPackagePart().getPartName(), (XWPFFooter) part);
            }
        }
    }

    private static void collectTableSlots(XWPFTable table, Pattern detector, Pattern reviewer,
            List<Supplier<NgsReportSignatureSlots>> candidates) {
        for (XWPFTableRow row : table.getRows()) {
            List<XWPFTableCell> cells = row.getTableCells();
            int[] indexes = roleIndexes(cells.stream().map(XWPFTableCell::getText).toArray(String[]::new),
                detector, reviewer);
            if (indexes != null) {
                candidates.add(() -> new NgsReportSignatureSlots(
                    requireCell(cells.get(indexes[0]), detector, DETECTOR_ROLE),
                    requireCell(cells.get(indexes[1]), reviewer, REVIEWER_ROLE), false));
            }
        }
    }

    private static void collectParagraphSlots(IBody body, Pattern detector, Pattern reviewer,
            List<Supplier<NgsReportSignatureSlots>> candidates) {
        List<XWPFParagraph> block = new ArrayList<>();
        for (IBodyElement element : body.getBodyElements()) {
            if (element instanceof XWPFParagraph) {
                XWPFParagraph paragraph = (XWPFParagraph) element;
                String value = paragraph.getText();
                String[] fields = value.split("\\t", -1);
                int[] indexes = roleIndexes(fields, detector, reviewer);
                if (indexes != null) {
                    addParagraphBlock(block, detector, reviewer, candidates);
                    block.clear();
                    candidates.add(() -> new NgsReportSignatureSlots(
                        requireParagraph(paragraph, indexes[0], true, detector, DETECTOR_ROLE),
                        requireParagraph(paragraph, indexes[1], true, reviewer, REVIEWER_ROLE), false));
                    continue;
                }
                boolean singleRoleField = fields.length == 1
                    && (matchesLabel(value, detector) || matchesLabel(value, reviewer));
                if (singleRoleField) {
                    block.add(paragraph);
                    continue;
                }
                if (normalize(value).isEmpty() && isEmptyParagraph(paragraph)) {
                    continue;
                }
            }
            addParagraphBlock(block, detector, reviewer, candidates);
            block.clear();
        }
        addParagraphBlock(block, detector, reviewer, candidates);
    }

    private static void addParagraphBlock(List<XWPFParagraph> block, Pattern detector, Pattern reviewer,
            List<Supplier<NgsReportSignatureSlots>> candidates) {
        int[] indexes = roleIndexes(block.stream().map(XWPFParagraph::getText).toArray(String[]::new),
            detector, reviewer);
        if (indexes == null) {
            return;
        }
        XWPFParagraph detectorParagraph = block.get(indexes[0]);
        XWPFParagraph reviewerParagraph = block.get(indexes[1]);
        candidates.add(() -> new NgsReportSignatureSlots(
            requireParagraph(detectorParagraph, 0, false, detector, DETECTOR_ROLE),
            requireParagraph(reviewerParagraph, 0, false, reviewer, REVIEWER_ROLE), false));
    }

    private static int[] roleIndexes(String[] values, Pattern detector, Pattern reviewer) {
        List<Integer> detectors = new ArrayList<>();
        List<Integer> reviewers = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            if (matchesLabel(values[i], detector)) {
                detectors.add(i);
            }
            if (matchesLabel(values[i], reviewer)) {
                reviewers.add(i);
            }
        }
        if (detectors.isEmpty() || reviewers.isEmpty()) {
            return null;
        }
        if (detectors.size() != 1 || reviewers.size() != 1 || detectors.get(0).equals(reviewers.get(0))) {
            throw ambiguous();
        }
        return new int[] {detectors.get(0), reviewers.get(0)};
    }

    /** 仅在已验证的旧三列表格形态下兼容右栏误写为检测者。@author WangYunL */
    private static boolean isLegacyTable(XWPFTable table) {
        if (table.getNumberOfRows() != LEGACY_TABLE_ROWS) {
            return false;
        }
        List<XWPFTableCell> people = table.getRow(0).getTableCells();
        List<XWPFTableCell> dates = table.getRow(1).getTableCells();
        if (people.size() != LEGACY_TABLE_COLUMNS || dates.size() != LEGACY_TABLE_COLUMNS) {
            return false;
        }
        String orderer = normalize(people.get(0).getText());
        return (orderer.startsWith("送检医师:") || orderer.startsWith("送检医生:"))
            && matchesLabel(people.get(1).getText(), DEFAULT_DETECTOR)
            && matchesLabel(people.get(2).getText(), DEFAULT_DETECTOR)
            && normalize(dates.get(0).getText()).startsWith("接收时间:")
            && normalize(dates.get(2).getText()).startsWith("报告时间:");
    }

    private static Slot requireCell(XWPFTableCell cell, Pattern label, String role) {
        if (!hasOnlyWordChildren(cell.getCTTc().getDomNode(), WORD_CELL_CHILDREN)) {
            throw occupied(role);
        }
        Slot selected = null;
        for (XWPFParagraph paragraph : cell.getParagraphs()) {
            if (isEmptyParagraph(paragraph)) {
                continue;
            }
            if (selected != null) {
                throw occupied(role);
            }
            selected = requireParagraph(paragraph, 0, false, label, role);
        }
        if (selected == null) {
            throw occupied(role);
        }
        return selected;
    }

    private static Slot requireParagraph(XWPFParagraph paragraph, int index, boolean tabbed, Pattern label, String role) {
        List<Field> fields = readFields(paragraph);
        if (fields.isEmpty() || index >= fields.size() || (tabbed ? fields.size() < TABBED_MINIMUM_FIELDS : fields.size() != 1)) {
            throw occupied(role);
        }
        Field field = fields.get(index);
        if (!label.matcher(explicitLabel(field.text.toString())).matches() || field.images.size() > 1) {
            throw occupied(role);
        }
        Element image = field.images.isEmpty() ? null : field.images.get(0);
        if (image != null && embeddedDrawing(image) == null) {
            throw occupied(role);
        }
        return new Slot(paragraph, index, fields.size(), image);
    }

    private static boolean isEmptyParagraph(XWPFParagraph paragraph) {
        List<Field> fields = readFields(paragraph);
        return fields.size() == 1
            && normalize(fields.get(0).text.toString()).isEmpty() && fields.get(0).images.isEmpty();
    }

    /** 通过实际 Word 制表符区分图片所在栏，图片名称被另存改写也能核对。@author WangYunL */
    private static List<Field> readFields(XWPFParagraph paragraph) {
        List<Field> fields = new ArrayList<>();
        if (!hasOnlyWordChildren(paragraph.getCTP().getDomNode(), WORD_PARAGRAPH_CHILDREN)) {
            return fields;
        }
        Field current = new Field();
        fields.add(current);
        for (XWPFRun run : paragraph.getRuns()) {
            for (Node item = run.getCTR().getDomNode().getFirstChild(); item != null; item = item.getNextSibling()) {
                if (item.getNodeType() != Node.ELEMENT_NODE) {
                    continue;
                }
                if (named(item, WORD_NS, "tab")) {
                    current = new Field();
                    fields.add(current);
                } else if (named(item, WORD_NS, "t")) {
                    for (Node value = item.getFirstChild(); value != null; value = value.getNextSibling()) {
                        if (value.getNodeValue() != null) {
                            current.text.append(value.getNodeValue());
                        }
                    }
                } else if (named(item, WORD_NS, WORD_DRAWING_NAME) || named(item, MC_NS, ALTERNATE_CONTENT_NAME)) {
                    current.images.add((Element) item);
                } else if (!named(item, WORD_NS, "rPr")) {
                    return new ArrayList<>();
                }
            }
        }
        return fields;
    }

    /** 允许 ONLYOFFICE 保存的单一图片 Choice，避免移除含其他元素的兼容分支。@author WangYunL */
    private static Element embeddedDrawing(Element image) {
        Element drawing = image;
        if (named(image, MC_NS, ALTERNATE_CONTENT_NAME)) {
            Element choice = null;
            for (Node child = image.getFirstChild(); child != null; child = child.getNextSibling()) {
                if (!named(child, MC_NS, "Choice")) {
                    continue;
                }
                if (choice != null) {
                    return null;
                }
                choice = (Element) child;
            }
            if (choice == null || !hasOnlyWordChildren(choice, WORD_DRAWING_NAME)) {
                return null;
            }
            NodeList drawings = choice.getElementsByTagNameNS(WORD_NS, WORD_DRAWING_NAME);
            if (drawings.getLength() != 1) {
                return null;
            }
            drawing = (Element) drawings.item(0);
        }
        NodeList inline = drawing.getElementsByTagNameNS(WORD_DRAWING_NS, "inline");
        if (inline.getLength() != 1
            || drawing.getElementsByTagNameNS(WORD_DRAWING_NS, "anchor").getLength() != 0
            || drawing.getElementsByTagNameNS(PICTURE_NS, "pic").getLength() != 1) {
            return null;
        }
        return isVisible((Element) inline.item(0), drawing) ? drawing : null;
    }

    /** 签名允许保持可见的缩放，裁剪或隐藏的图片不能作为已签依据。@author WangYunL */
    private static boolean isVisible(Element inline, Element drawing) {
        NodeList sizes = inline.getElementsByTagNameNS(WORD_DRAWING_NS, "extent");
        if (sizes.getLength() != 1) {
            return false;
        }
        Element size = (Element) sizes.item(0);
        if (!POSITIVE_EXTENT.matcher(size.getAttribute(WIDTH_ATTRIBUTE)).matches()
            || !POSITIVE_EXTENT.matcher(size.getAttribute(HEIGHT_ATTRIBUTE)).matches()) {
            return false;
        }
        NodeList crop = drawing.getElementsByTagNameNS(NgsReportSignatureImage.DRAWING_NS, "srcRect");
        if (crop.getLength() > 0) {
            Element edges = (Element) crop.item(0);
            for (String edge : CROP_EDGES) {
                if (!edges.getAttribute(edge).matches("(?:0(?:\\.0+)?%?)?")) {
                    return false;
                }
            }
        }
        NodeList properties = inline.getElementsByTagNameNS(WORD_DRAWING_NS, "docPr");
        if (properties.getLength() == 1) {
            String hidden = ((Element) properties.item(0)).getAttribute("hidden");
            if (XML_TRUE_VALUES.contains(hidden)) {
                return false;
            }
        }
        return true;
    }

    void verifyEmpty() {
        if (detector.image != null) {
            throw occupied(DETECTOR_ROLE);
        }
        verifyReviewerEmpty();
    }

    void verifyReviewerEmpty() {
        if (reviewer.image != null) {
            throw occupied(REVIEWER_ROLE);
        }
    }

    /** 复核校验后移除旧尺寸的页脚图，供同一签名按当前尺寸原位写回。@author WangYunL */
    boolean removeFooterDetectorIfSizeChanged(byte[] picture) {
        if (!(detector.paragraph.getPart() instanceof XWPFFooter) || detector.image == null) {
            return false;
        }
        Element drawing = embeddedDrawing(detector.image);
        Element extent = (Element) drawing.getElementsByTagNameNS(WORD_DRAWING_NS, "extent").item(0);
        if (NgsReportSignatureImage.matchesFooterSize(detector.paragraph, extent, picture)) {
            return false;
        }
        removeDetectorImage();
        return true;
    }

    void verifyDetector(XWPFDocument document, byte[] expected) {
        if (detector.image == null || !sameDetector(expected) || detectorElsewhere(document, expected)) {
            throw new ServiceException("检测签名已变更、移位或缺失，请返回书写重新填写");
        }
    }

    /** 仅替换当前栏的已确认签名，旧签若仍在文档别处则提示核对。@author WangYunL */
    void removePreviousDetector(XWPFDocument document, byte[] expected) {
        if (detectorElsewhere(document, expected)) {
            throw new ServiceException("原检测签名仍在报告其他栏位，请清除旧签名、保存后重新填写");
        }
        if (detector.image == null) {
            return;
        }
        if (!sameDetector(expected)) {
            throw occupied(DETECTOR_ROLE);
        }
        removeDetectorImage();
    }

    /** 页脚原签名去除后清理仅剩空白且带旧基线偏移的图片 run。@author WangYunL */
    private void removeDetectorImage() {
        Node imageRun = detector.image.getParentNode();
        imageRun.removeChild(detector.image);
        if (!(detector.paragraph.getPart() instanceof XWPFFooter) || !hasOnlyWordChildren(imageRun, WORD_TEXT_RUN_CHILDREN)) {
            return;
        }
        List<XWPFRun> runs = detector.paragraph.getRuns();
        for (int i = 0; i < runs.size(); i++) {
            CTR run = runs.get(i).getCTR();
            if (run.getDomNode() == imageRun && run.getTList().stream()
                .allMatch(text -> normalize(text.getStringValue()).isEmpty())) {
                detector.paragraph.removeRun(i);
                return;
            }
        }
    }

    private boolean sameDetector(byte[] expected) {
        return NgsReportSignatureImage.same(expected,
            NgsReportSignatureImage.readEmbedded(detector.paragraph.getPart(), embeddedDrawing(detector.image)));
    }

    private boolean detectorElsewhere(XWPFDocument document, byte[] expected) {
        if (expected == null || expected.length == 0) {
            return false;
        }
        Element body = (Element) document.getDocument().getBody().getDomNode();
        if (detectorElsewhere(document, body, expected)) {
            return true;
        }
        for (XWPFFooter footer : referencedFooters(document)) {
            Element footerXml = (Element) footer._getHdrFtr().getDomNode();
            if (detectorElsewhere(footer, footerXml, expected)) {
                return true;
            }
        }
        return false;
    }

    /** 正文及页脚分别解析自身的图片关系，避免不同部件的关系 ID 相互串用。@author WangYunL */
    private boolean detectorElsewhere(POIXMLDocumentPart part, Element xml, byte[] expected) {
        NodeList images = xml.getElementsByTagNameNS(NgsReportSignatureImage.DRAWING_NS, "blip");
        for (int i = 0; i < images.getLength(); i++) {
            Element image = (Element) images.item(i);
            if (!isInside(image, detector.image)
                && NgsReportSignatureImage.same(expected, NgsReportSignatureImage.readBlip(part, image))) {
                return true;
            }
        }
        NodeList legacyImages = xml.getElementsByTagNameNS(VML_NS, "imagedata");
        for (int i = 0; i < legacyImages.getLength(); i++) {
            Element image = (Element) legacyImages.item(i);
            if (!isInside(image, detector.image)
                && NgsReportSignatureImage.same(expected, NgsReportSignatureImage.readVmlImage(part, image))) {
                return true;
            }
        }
        return false;
    }

    private boolean isInside(Node node, Node enclosing) {
        for (Node parent = node; parent != null; parent = parent.getParentNode()) {
            if (parent == enclosing) {
                return true;
            }
        }
        return false;
    }

    /** 仅按既有确认更正旧模板右栏标签，按实际输入标签定位的版式保留原字样。@author WangYunL */
    void correctLegacyReviewerLabel() {
        if (!legacyReviewerLabel) {
            return;
        }
        String replacement = REVIEWER_ROLE;
        int offset = 0;
        for (XWPFRun run : reviewer.paragraph.getRuns()) {
            for (CTText text : run.getCTR().getTList()) {
                StringBuilder result = new StringBuilder(text.getStringValue());
                for (int i = 0; i < result.length() && offset < replacement.length(); i++) {
                    if (!SPACES.matcher(String.valueOf(result.charAt(i))).matches()) {
                        result.setCharAt(i, replacement.charAt(offset++));
                    }
                }
                text.setStringValue(result.toString());
                if (offset == replacement.length()) {
                    return;
                }
            }
        }
    }

    XWPFRun createDetectorRun() {
        return createSignatureRun(detector);
    }

    XWPFRun createReviewerRun() {
        return createSignatureRun(reviewer);
    }

    boolean isTabbed() {
        return detector.paragraph == reviewer.paragraph;
    }

    private XWPFRun createSignatureRun(Slot slot) {
        if (slot.index == slot.fieldCount - 1) {
            return slot.paragraph.createRun();
        }
        int tabIndex = slot.index;
        List<XWPFRun> runs = slot.paragraph.getRuns();
        for (int i = 0; i < runs.size(); i++) {
            CTR original = runs.get(i).getCTR();
            if (tabIndex < original.sizeOfTabArray()) {
                return splitBeforeTab(slot.paragraph, i, original, tabIndex);
            }
            tabIndex -= original.sizeOfTabArray();
        }
        throw new ServiceException("厂商 Word 报告未找到签名栏后的制表符");
    }

    /** 制表符和文字有时在同一 run，按 XML 节点拆分并保留两段字符样式。@author WangYunL */
    private XWPFRun splitBeforeTab(XWPFParagraph paragraph, int runIndex, CTR original, int tabIndex) {
        CTR prefix = (CTR) original.copy();
        Node prefixNode = prefix.getDomNode();
        for (Node node = prefix.getTabArray(tabIndex).getDomNode(); node != null; ) {
            Node next = node.getNextSibling();
            prefixNode.removeChild(node);
            node = next;
        }
        Node originalNode = original.getDomNode();
        Node boundary = original.getTabArray(tabIndex).getDomNode();
        boolean hasPrefix = false;
        for (Node node = originalNode.getFirstChild(); node != null && node != boundary; ) {
            Node next = node.getNextSibling();
            if (node.getNodeType() == Node.ELEMENT_NODE && !named(node, WORD_NS, "rPr")) {
                originalNode.removeChild(node);
                hasPrefix = true;
            }
            node = next;
        }
        if (hasPrefix) {
            paragraph.insertNewRun(runIndex++).getCTR().set(prefix);
        }
        return paragraph.insertNewRun(runIndex);
    }

    private static boolean matchesLabel(String value, Pattern label) {
        String normalized = normalize(value);
        int colon = normalized.indexOf(':');
        return label.matcher(colon < 0 ? normalized : normalized.substring(0, colon)).matches();
    }

    private static String explicitLabel(String value) {
        String normalized = normalize(value);
        return normalized.endsWith(":") ? normalized.substring(0, normalized.length() - 1) : normalized;
    }

    private static String normalize(String value) {
        return value == null ? "" : SPACES.matcher(value).replaceAll("").replace('：', ':');
    }

    private static boolean hasOnlyWordChildren(Node node, String... allowed) {
        List<String> names = Arrays.asList(allowed);
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            if (!WORD_NS.equals(child.getNamespaceURI()) || !names.contains(child.getLocalName())) {
                return false;
            }
        }
        return true;
    }

    private static boolean named(Node node, String namespace, String name) {
        return namespace.equals(node.getNamespaceURI()) && name.equals(node.getLocalName());
    }

    private static ServiceException ambiguous() {
        return new ServiceException("报告里找到多组或重复的签名栏，请核对两处有效标签");
    }

    private static ServiceException occupied(String role) {
        return new ServiceException("报告的" + role + "栏已有其他内容或包含复杂对象，请核对报告");
    }

    /** 按实际制表符分割出的单个文本栏。@author WangYunL */
    private static final class Field {
        private final StringBuilder text = new StringBuilder();
        private final List<Element> images = new ArrayList<>();
    }

    /** 一个已定位的原始 Word 栏位及其已有图片节点。@author WangYunL */
    private static final class Slot {
        private final XWPFParagraph paragraph;
        private final int index;
        private final int fieldCount;
        private final Element image;

        private Slot(XWPFParagraph paragraph, int index, int fieldCount, Element image) {
            this.paragraph = paragraph;
            this.index = index;
            this.fieldCount = fieldCount;
            this.image = image;
        }
    }
}
