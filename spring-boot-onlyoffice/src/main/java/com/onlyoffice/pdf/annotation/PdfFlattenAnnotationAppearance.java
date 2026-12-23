package com.onlyoffice.pdf.annotation;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.util.Matrix;

import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** PDF 标记的正常外观按其矩阵及边界映射到页面矩形。@author WangYunL */
final class PdfFlattenAnnotationAppearance {
    private static final Set<String> MARKUPS = new HashSet<>(Arrays.asList(
        "Highlight", "Underline", "StrikeOut", "Squiggly", "FreeText", "Ink", "Square", "Circle", "Line", "Polygon", "PolyLine", "Stamp"));
    private static final COSName REPLY = COSName.getPDFName("IRT");
    private static final COSName POPUP = COSName.getPDFName("Popup");
    private static final COSName STRUCT_PARENT = COSName.getPDFName("StructParent");
    private final PDAppearanceStream appearance;
    private final Matrix placement;

    private PdfFlattenAnnotationAppearance(PDAppearanceStream appearance, Matrix placement) {
        this.appearance = appearance;
        this.placement = placement;
    }

    static boolean isMarkup(PDAnnotation annotation) {
        return MARKUPS.contains(annotation.getSubtype());
    }

    static PdfFlattenAnnotationAppearance read(PDAnnotation annotation) {
        if (!isMarkup(annotation) || unsupportedVisibility(annotation) || interactive(annotation)) {
            return null;
        }
        PDAppearanceStream normal = annotation.getNormalAppearanceStream();
        PDRectangle rect = annotation.getRectangle();
        if (normal == null || rect == null || normal.getBBox() == null) {
            return null;
        }
        Rectangle2D bounds = normal.getBBox().transform(normal.getMatrix()).getBounds2D();
        float width = (float) bounds.getWidth();
        float height = (float) bounds.getHeight();
        if (width <= 0 || height <= 0 || rect.getWidth() <= 0 || rect.getHeight() <= 0) {
            return null;
        }
        float sx = rect.getWidth() / width;
        float sy = rect.getHeight() / height;
        float x = rect.getLowerLeftX() - (float) (sx * bounds.getX());
        float y = rect.getLowerLeftY() - (float) (sy * bounds.getY());
        boolean finite = Float.isFinite(sx) && Float.isFinite(sy) && Float.isFinite(x) && Float.isFinite(y);
        return finite && sx > 0 && sy > 0 ? new PdfFlattenAnnotationAppearance(normal, new Matrix(sx, 0, 0, sy, x, y)) : null;
    }

    private static boolean unsupportedVisibility(PDAnnotation mark) {
        boolean hidden = mark.isHidden() || mark.isNoView() || mark.isInvisible();
        return hidden || mark.isNoZoom() || mark.isNoRotate();
    }

    private static boolean interactive(PDAnnotation mark) {
        boolean related = mark.getCOSObject().containsKey(REPLY) || mark.getCOSObject().containsKey(POPUP)
            || mark.getCOSObject().containsKey(STRUCT_PARENT);
        return related || mark.getCOSObject().containsKey(COSName.OC) || mark.getCOSObject().containsKey(COSName.AA)
            || mark.getCOSObject().containsKey(COSName.A);
    }

    /** 使用现有矢量外观资源，不重新生成图片或文字。@author WangYunL */
    void draw(PDPageContentStream stream) throws IOException {
        stream.saveGraphicsState();
        stream.transform(placement);
        stream.drawForm(new PDFormXObject(appearance.getCOSObject()));
        stream.restoreGraphicsState();
    }
}
