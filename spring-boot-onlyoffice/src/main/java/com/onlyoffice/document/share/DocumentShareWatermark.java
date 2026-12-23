package com.onlyoffice.document.share;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 组装 Document Server 转换水印，正文和下载始终取自同一 PDF。@author WangYunL */
final class DocumentShareWatermark {
    private DocumentShareWatermark() {
    }

    static ObjectNode create(String text) {
        ObjectNode mark = JsonNodeFactory.instance.objectNode();
        mark.put("type", "rect").put("align", 1).put("width", 134).put("height", 43)
            .put("rotate", -28).put("transparent", 0.22);
        mark.putArray("margins").add(4).add(4).add(4).add(4);
        ArrayNode paragraphs = mark.putArray("paragraphs");
        ObjectNode run = paragraphs.addObject().put("align", 2).putArray("runs").addObject();
        run.put("text", text).put("font-family", "Arial").put("font-size", 23).put("bold", true);
        run.putArray("fill").add(45).add(65).add(94);
        return mark;
    }
}
