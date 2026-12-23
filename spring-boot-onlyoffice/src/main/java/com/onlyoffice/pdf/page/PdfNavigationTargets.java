package com.onlyoffice.pdf.page;

import com.fasterxml.jackson.annotation.JsonIgnore;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNull;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.action.PDAction;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination;

import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** 解析同一 PDF 的命名或直接页目标，只将位置和显示参数重建到新文档。@author WangYunL */
public final class PdfNavigationTargets {
    private static final int PAGE_ARGUMENTS = 2;
    private final PDDocument source;
    private final Map<COSDictionary, Integer> numbers = new IdentityHashMap<>();

    public PdfNavigationTargets(PDDocument source) {
        this.source = source;
    }

    public Target resolve(PDDestination direct, PDAction action) throws IOException {
        PDDestination destination = direct;
        if (destination == null && action instanceof PDActionGoTo) {
            destination = ((PDActionGoTo) action).getDestination();
        }
        if (destination instanceof PDNamedDestination) {
            destination = source.getDocumentCatalog().findNamedDestinationPage((PDNamedDestination) destination);
        }
        if (!(destination instanceof PDPageDestination)) {
            return null;
        }
        PDPageDestination pageDestination = (PDPageDestination) destination;
        int number = index(pageDestination);
        return number < 1 ? null : Target.from(number, pageDestination.getCOSObject());
    }

    private int index(PDPageDestination destination) {
        PDPage page = destination.getPage();
        if (page == null) {
            int index = destination.getPageNumber();
            return index >= 0 && index < source.getNumberOfPages() ? index + 1 : 0;
        }
        if (numbers.isEmpty()) {
            int index = 0;
            for (PDPage candidate : source.getPages()) {
                numbers.put(candidate.getCOSObject(), ++index);
            }
        }
        return numbers.getOrDefault(page.getCOSObject(), 0);
    }

    /** 兼容标准内部目的地。页字典和动作始终从目标 PDF 新建，不复用源对象。@author WangYunL */
    public static final class Target {
        /** 导航目标的页序号，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final int number;
        private final COSName mode;
        private final List<COSBase> arguments;

        private Target(int number, COSName mode, List<COSBase> arguments) {
            this.number = number;
            this.mode = mode;
            this.arguments = arguments;
        }

        private static Target from(int page, COSArray original) {
            COSBase second = original.size() >= PAGE_ARGUMENTS ? original.getObject(1) : null;
            COSName mode = second instanceof COSName ? (COSName) second : null;
            int count = argumentCount(mode);
            if (count < 0) {
                return new Target(page, null, java.util.Collections.emptyList());
            }
            List<COSBase> position = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int index = i + PAGE_ARGUMENTS;
                COSBase item = index < original.size() ? original.getObject(index) : null;
                position.add(item instanceof COSNumber && Float.isFinite(((COSNumber) item).floatValue()) ? item : COSNull.NULL);
            }
            return new Target(page, mode, position);
        }

        public PDDestination on(PDPage page, PdfPaperPlacement placement) throws IOException {
            if (mode == null) {
                PDPageFitDestination fit = new PDPageFitDestination();
                fit.setPage(page);
                return fit;
            }
            COSArray rewritten = new COSArray();
            rewritten.add(page.getCOSObject());
            if (placement == null) {
                rewritten.add(mode);
                arguments.forEach(rewritten::add);
            } else {
                place(rewritten, placement);
            }
            return PDDestination.create(rewritten);
        }

        /** 坐标型书签和链接随目标纸张缩放，整页目标继续以整页显示。@author WangYunL */
        private void place(COSArray output, PdfPaperPlacement placement) {
            String fit = mode.getName();
            switch (fit) {
                case "XYZ":
                    placePoint(output, placement);
                    return;
                case "FitR":
                    placeRectangle(output, placement);
                    return;
                case "FitH":
                case "FitBH":
                    placeAxis(output, placement, true);
                    return;
                case "FitV":
                case "FitBV":
                    placeAxis(output, placement, false);
                    return;
                default:
                    output.add(mode);
                    break;
            }
        }

        private void placePoint(COSArray output, PdfPaperPlacement placement) {
            Float x = number(0);
            Float y = number(1);
            Float zoom = number(2);
            boolean swapped = placement.swapsSides();
            Float outputX = swapped ? y : x;
            Float outputY = swapped ? x : y;
            output.add(mode);
            output.add(outputX == null ? COSNull.NULL : coordinate(placement.x(orZero(x), orZero(y))));
            output.add(outputY == null ? COSNull.NULL : coordinate(placement.y(orZero(x), orZero(y))));
            output.add(zoom == null ? COSNull.NULL : coordinate(placement.zoom(zoom)));
        }

        private void placeRectangle(COSArray output, PdfPaperPlacement placement) {
            if (arguments.stream().anyMatch(item -> !(item instanceof COSNumber))) {
                output.add(COSName.getPDFName("Fit"));
                return;
            }
            PDRectangle area = placement.rectangle(number(0), number(1), number(2), number(3));
            output.add(mode);
            output.add(coordinate(area.getLowerLeftX()));
            output.add(coordinate(area.getLowerLeftY()));
            output.add(coordinate(area.getUpperRightX()));
            output.add(coordinate(area.getUpperRightY()));
        }

        private void placeAxis(COSArray output, PdfPaperPlacement placement, boolean horizontal) {
            boolean changedAxis = placement.swapsSides();
            boolean outputHorizontal = horizontal != changedAxis;
            String name = mode.getName();
            if (changedAxis) {
                name = name.substring(0, name.length() - 1) + (outputHorizontal ? "H" : "V");
            }
            output.add(COSName.getPDFName(name));
            Float argument = number(0);
            if (argument == null) {
                output.add(COSNull.NULL);
                return;
            }
            float left = horizontal ? 0 : argument;
            float top = horizontal ? argument : 0;
            output.add(coordinate(outputHorizontal ? placement.y(left, top) : placement.x(left, top)));
        }

        private Float number(int index) {
            COSBase value = arguments.get(index);
            return value instanceof COSNumber ? ((COSNumber) value).floatValue() : null;
        }

        private static float orZero(Float value) {
            return value == null ? 0 : value;
        }

        private static COSBase coordinate(float value) {
            return Float.isFinite(value) ? new COSFloat(value) : COSNull.NULL;
        }

        private static int argumentCount(COSName mode) {
            if (mode == null) {
                return -1;
            }
            switch (mode.getName()) {
                case "Fit":
                case "FitB": return 0;
                case "FitH":
                case "FitV":
                case "FitBH":
                case "FitBV": return 1;
                case "XYZ": return 3;
                case "FitR": return 4;
                default: return -1;
            }
        }
    }
}
