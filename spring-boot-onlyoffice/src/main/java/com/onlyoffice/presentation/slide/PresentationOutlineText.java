package com.onlyoffice.presentation.slide;

import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.XSLFGroupShape;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;

import java.util.List;
import java.util.StringJoiner;

/** 只读取源幻灯片中保存的标题和文本形状，按形状顺序保留内容。@author WangYunL */
final class PresentationOutlineText {
    private PresentationOutlineText() {
    }

    static String read(XSLFSlide slide) {
        StringJoiner outline = new StringJoiner("\n");
        String title = slide.getTitle();
        if (title != null) {
            append(outline, title);
        }
        collect(slide.getShapes(), outline);
        return outline.toString();
    }

    private static void collect(List<XSLFShape> shapes, StringJoiner outline) {
        for (XSLFShape shape : shapes) {
            if (shape instanceof XSLFGroupShape) {
                collect(((XSLFGroupShape) shape).getShapes(), outline);
            } else if (shape instanceof XSLFTextShape) {
                XSLFTextShape text = (XSLFTextShape) shape;
                if (body(text.getPlaceholder())) {
                    append(outline, text.getText());
                }
            }
        }
    }

    private static boolean body(Placeholder type) {
        return type != Placeholder.TITLE && type != Placeholder.CENTERED_TITLE
            && type != Placeholder.HEADER && type != Placeholder.FOOTER
            && type != Placeholder.DATETIME && type != Placeholder.SLIDE_NUMBER;
    }

    private static void append(StringJoiner outline, String value) {
        String text = value.replace("\r\n", "\n").replace('\r', '\n').replace('\u000b', '\n').trim();
        if (!text.isEmpty()) {
            outline.add(text);
        }
    }
}
