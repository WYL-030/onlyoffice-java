package com.onlyoffice.word.xml;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.net.URI;

/** 从主文档关系表解析比较使用的包内数据部件，支持非标准文件名。@author WangYunL */
public final class WordComparisonPartPaths {
    private static final URI BODY = URI.create("/word/document.xml");

    private WordComparisonPartPaths() {
    }

    public static String relatedPart(Document relations, String type) {
        if (relations == null) {
            return null;
        }
        String suffix = "/" + type;
        for (Node node = relations.getDocumentElement().getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element)) {
                continue;
            }
            Element relation = (Element) node;
            if (!relation.getAttribute("Type").endsWith(suffix) || "External".equals(relation.getAttribute("TargetMode"))) {
                continue;
            }
            String resolved = internalTarget(relation.getAttribute("Target"));
            if (resolved != null) {
                return resolved;
            }
        }
        return null;
    }

    private static String internalTarget(String target) {
        try {
            URI path = BODY.resolve(target).normalize();
            boolean internal = !path.isAbsolute() && path.getAuthority() == null;
            boolean plain = path.getQuery() == null && path.getFragment() == null;
            String name = path.getPath();
            boolean rooted = name != null && name.startsWith("/") && name.length() > 1;
            return internal && plain && rooted ? name.substring(1) : null;
        } catch (IllegalArgumentException ignored) {
            // 无法解析的关系继续保留在源文件中。@author WangYunL
            return null;
        }
    }
}
