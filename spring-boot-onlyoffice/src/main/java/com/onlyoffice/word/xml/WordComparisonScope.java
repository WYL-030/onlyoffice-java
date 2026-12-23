package com.onlyoffice.word.xml;

import org.w3c.dom.Node;

/** 使用 Word 部件和实际段落确定清单条目的文档位置。@author WangYunL */
public enum WordComparisonScope {
    /** 正文中的非表格位置。 */
    BODY("body", "正文"),
    /** 主文档中的表格。 */
    TABLE("table", "正文表格"),
    /** 任一节的页眉部件。 */
    HEADER("header", "页眉"),
    /** 任一节的页脚部件。 */
    FOOTER("footer", "页脚"),
    /** 脚注部件。 */
    FOOTNOTE("footnote", "脚注"),
    /** 尾注部件。 */
    ENDNOTE("endnote", "尾注");

    public static final String BODY_PART = "word/document.xml";
    private static final String HEADER_PATH = "word/header";
    private static final String FOOTER_PATH = "word/footer";
    private static final String FOOTNOTE_PART = "word/footnotes.xml";
    public final String key;
    public final String label;

    WordComparisonScope(String key, String label) {
        this.key = key;
        this.label = label;
    }

    public static WordComparisonScope part(String name) {
        if (BODY_PART.equals(name)) {
            return BODY;
        }
        if (name.startsWith(HEADER_PATH)) {
            return HEADER;
        }
        if (name.startsWith(FOOTER_PATH)) {
            return FOOTER;
        }
        return FOOTNOTE_PART.equals(name) ? FOOTNOTE : ENDNOTE;
    }

    /** 非正文部件以部件为准，主文档中单个单元格的段落也属于表格。@author WangYunL */
    public WordComparisonScope at(WordMarkPart part, int index) {
        if (this != BODY || index < 0 || index >= part.paragraphCount()) {
            return this;
        }
        for (Node node = part.paragraphElement(index).getParentNode(); node != null; node = node.getParentNode()) {
            if ("tbl".equals(WordMarkPart.wordName(node))) {
                return TABLE;
            }
        }
        return BODY;
    }

    public WordComparisonScope table() {
        return this == BODY ? TABLE : this;
    }
}
