package com.onlyoffice.presentation.slide;

import com.onlyoffice.document.storage.DocumentDigest;

import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFNotesMaster;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.openxmlformats.schemas.presentationml.x2006.main.CTPlaceholder;
import org.openxmlformats.schemas.presentationml.x2006.main.CTShape;
import org.openxmlformats.schemas.presentationml.x2006.main.STPlaceholderType;

import java.util.Objects;
import java.util.StringJoiner;

/** 从每张原始幻灯片所关联备注页提取演讲者正文。@author WangYunL */
final class PresentationSpeakerNotes {
    private static final int MAX_PREVIEW_CHARACTERS = 12000;
    private static final Entry EMPTY = new Entry("", "", false);

    private PresentationSpeakerNotes() {
    }

    static Entry read(XSLFSlide slide) {
        return entry(readBody(slide));
    }

    /** 讲义需要完整正文，预览入口仍沿用原有摘要上限。@author WangYunL */
    static String readBody(XSLFSlide slide) {
        XSLFNotes notes = slide.getNotes();
        if (notes == null) {
            return "";
        }
        Long masterIndex = bodyIndex(notes);
        StringJoiner result = new StringJoiner("\n");
        for (XSLFShape part : notes.getShapes()) {
            CTPlaceholder tag = placeholder(part);
            if (part instanceof XSLFTextShape && isBody(tag, masterIndex)) {
                String text = ((XSLFTextShape) part).getText().replace("\r\n", "\n").replace('\r', '\n').replace('\u000b', '\n');
                if (!text.trim().isEmpty()) {
                    result.add(text);
                }
            }
        }
        return result.toString();
    }

    private static CTPlaceholder placeholder(XSLFShape shape) {
        if (!(shape.getXmlObject() instanceof CTShape)) {
            return null;
        }
        CTShape source = (CTShape) shape.getXmlObject();
        return source.getNvSpPr() == null || source.getNvSpPr().getNvPr() == null
            ? null : source.getNvSpPr().getNvPr().getPh();
    }

    private static boolean isBody(CTPlaceholder tag, Long masterIndex) {
        if (tag == null) {
            return false;
        }
        return tag.isSetType() ? STPlaceholderType.BODY.equals(tag.getType()) : tag.isSetIdx() && Objects.equals(masterIndex, tag.getIdx());
    }

    /** 模板继承只使用正文占位符索引，页脚、日期及编号留在备注版式中。@author WangYunL */
    private static Long bodyIndex(XSLFNotes notes) {
        return notes.getRelations().stream().filter(XSLFNotesMaster.class::isInstance).map(XSLFNotesMaster.class::cast)
            .flatMap(master -> master.getShapes().stream()).map(PresentationSpeakerNotes::placeholder).filter(Objects::nonNull)
            .filter(tag -> tag.isSetIdx() && STPlaceholderType.BODY.equals(tag.getType())).map(CTPlaceholder::getIdx)
            .findFirst().orElse(null);
    }

    private static Entry entry(String text) {
        if (text.isEmpty()) {
            return EMPTY;
        }
        String fingerprint = DocumentDigest.sha256(text);
        if (text.length() <= MAX_PREVIEW_CHARACTERS) {
            return new Entry(text, fingerprint, false);
        }
        int length = MAX_PREVIEW_CHARACTERS;
        if (Character.isHighSurrogate(text.charAt(length - 1))) {
            length--;
        }
        return new Entry(text.substring(0, length), fingerprint, true);
    }

    /** 摘要覆盖完整备注，预览过长时仍能发现预览末尾以外的变化。@author WangYunL */
    static final class Entry {
        public final String text;
        public final String fingerprint;
        public final boolean truncated;

        Entry(String text, String fingerprint, boolean truncated) {
            this.text = text;
            this.fingerprint = fingerprint;
            this.truncated = truncated;
        }
    }
}
