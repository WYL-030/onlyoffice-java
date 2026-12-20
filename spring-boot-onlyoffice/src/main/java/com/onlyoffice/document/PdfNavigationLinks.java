package com.onlyoffice.document;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 以输出页重建 PDF 内部链接，保留可选的点击区域并排除外部动作。@author WangYunL */
final class PdfNavigationLinks {
    private static final int QUAD_POINT_VALUES = 8;
    private static final int MAX_QUAD_VALUES = 256;
    private final PDDocument source;
    private final PdfNavigationTargets destinations;

    PdfNavigationLinks(PDDocument source, PdfNavigationTargets destinations) {
        this.source = source;
        this.destinations = destinations;
    }

    void copyGroup(List<Integer> originals, List<PDPage> output, Map<Integer, PDPage> firstCopies,
                   Map<PDPage, PdfPaperPlacement> locations) throws IOException {
        Map<Integer, PDPage> localCopies = new LinkedHashMap<>(originals.size());
        for (int i = 0; i < originals.size(); i++) {
            localCopies.putIfAbsent(originals.get(i), output.get(i));
        }
        for (int i = 0; i < originals.size(); i++) {
            int page = originals.get(i);
            PDPage target = output.get(i);
            for (PDAnnotation annotation : source.getPage(page - 1).getAnnotations()) {
                if (annotation instanceof PDAnnotationLink) {
                    copyLink((PDAnnotationLink) annotation, page, target, localCopies, firstCopies, locations);
                }
            }
        }
    }

    private void copyLink(PDAnnotationLink link, int sourcePage, PDPage page, Map<Integer, PDPage> localCopies,
                          Map<Integer, PDPage> firstCopies, Map<PDPage, PdfPaperPlacement> locations) throws IOException {
        if (link.isHidden() || link.isNoView() || link.isInvisible()) {
            return;
        }
        PdfNavigationTargets.Target destination = resolve(link);
        if (destination == null) {
            return;
        }
        // 自链接始终停留在当前副本，组内页优先，其余链接使用该源页第一次出现的位置。@author WangYunL
        PDPage target = destination.number == sourcePage ? page : localCopies.getOrDefault(destination.number, firstCopies.get(destination.number));
        PDRectangle hotspot = link.getRectangle();
        if (target == null || !valid(hotspot)) {
            return;
        }
        PdfPaperPlacement placement = locations.get(page);
        PDRectangle visible = placement == null
            ? new PDRectangle(hotspot.getLowerLeftX(), hotspot.getLowerLeftY(), hotspot.getWidth(), hotspot.getHeight())
            : placement.visibleRectangle(hotspot);
        if (!valid(visible)) {
            return;
        }
        PDAnnotationLink result = new PDAnnotationLink();
        result.setRectangle(visible);
        result.setDestination(destination.on(target, locations.get(target)));
        result.setPage(page);
        COSArray noBorder = new COSArray();
        noBorder.add(COSInteger.ZERO);
        noBorder.add(COSInteger.ZERO);
        noBorder.add(COSInteger.ZERO);
        result.setBorder(noBorder);
        float[] points = link.getQuadPoints();
        if (valid(points)) {
            float[] placed = placement == null ? points : placement.quadPoints(points);
            if (placed != null) {
                result.setQuadPoints(placed);
            }
        }
        page.getAnnotations().add(result);
    }

    private PdfNavigationTargets.Target resolve(PDAnnotationLink link) {
        try {
            return destinations.resolve(link.getDestination(), link.getAction());
        } catch (IOException ignored) {
            // 损坏或缺失的目标不出现在结果中。@author WangYunL
            return null;
        }
    }

    private static boolean valid(PDRectangle rectangle) {
        if (rectangle == null) {
            return false;
        }
        boolean dimensions = rectangle.getWidth() > 0 && rectangle.getHeight() > 0;
        return dimensions && Float.isFinite(rectangle.getLowerLeftX()) && Float.isFinite(rectangle.getLowerLeftY())
            && Float.isFinite(rectangle.getUpperRightX()) && Float.isFinite(rectangle.getUpperRightY());
    }

    private static boolean valid(float[] points) {
        if (points == null || points.length == 0 || points.length > MAX_QUAD_VALUES || points.length % QUAD_POINT_VALUES != 0) {
            return false;
        }
        for (float point : points) {
            if (!Float.isFinite(point)) {
                return false;
            }
        }
        return true;
    }
}
