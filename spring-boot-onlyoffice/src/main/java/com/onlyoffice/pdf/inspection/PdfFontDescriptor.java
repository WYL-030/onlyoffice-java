package com.onlyoffice.pdf.inspection;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;

/** PDFType0 的字体文件由子字体字典引用，简单字体直接读取自己的描述。@author WangYunL */
final class PdfFontDescriptor {
    private PdfFontDescriptor() {
    }

    static COSDictionary read(COSDictionary font) {
        if (COSName.TYPE0.equals(font.getCOSName(COSName.SUBTYPE))) {
            COSBase descendants = font.getDictionaryObject(COSName.DESCENDANT_FONTS);
            if (descendants instanceof COSArray && ((COSArray) descendants).size() > 0) {
                font = PdfFontInventory.dictionary(((COSArray) descendants).getObject(0));
            }
        }
        return font == null ? null : PdfFontInventory.dictionary(font.getDictionaryObject(COSName.FONT_DESC));
    }

    static boolean embedded(COSDictionary descriptor) {
        if (descriptor == null) {
            return false;
        }
        return descriptor.getDictionaryObject(COSName.FONT_FILE) instanceof COSStream
            || descriptor.getDictionaryObject(COSName.FONT_FILE2) instanceof COSStream
            || descriptor.getDictionaryObject(COSName.FONT_FILE3) instanceof COSStream;
    }
}
