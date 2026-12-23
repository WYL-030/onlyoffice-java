package com.onlyoffice.document.image;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.apache.pdfbox.util.Matrix;

import java.io.IOException;

/** 保留单图版式，并按从左到右、从上到下的顺序排列多图。@author WangYunL */
final class ImagePdfLayout {
    private static final float MARGIN = 20;
    private static final float GAP = 12;
    private static final int HALF_TURN = 180;
    private final PDDocument output;
    private final PDRectangle paper;
    private final int imagesPerPage;
    private final boolean landscape;
    private PDPage sheet;
    private int index;

    ImagePdfLayout(PDDocument output, ImagePdfRequest request) {
        this.output = output;
        paper = request.paper;
        imagesPerPage = request.imagesPerPage;
        landscape = request.landscape;
    }

    PDPageDestination draw(PDImageXObject image, JpegExifOrientation orientation, int rotation) throws IOException {
        int width = orientation.swapsDimensions() ? image.getHeight() : image.getWidth();
        int height = orientation.swapsDimensions() ? image.getWidth() : image.getHeight();
        if (imagesPerPage == 1) {
            return single(image, orientation, rotation, width, height);
        }
        return grid(image, orientation, rotation, width, height);
    }

    /** 单张模式沿用自动纸张方向、整页旋转与旧书签目标。@author WangYunL */
    private PDPageDestination single(PDImageXObject image, JpegExifOrientation orientation, int rotation, int width, int height)
        throws IOException {
        PDPage page = newPage(width > height);
        page.setRotation(rotation);
        float paperWidth = page.getMediaBox().getWidth();
        float paperHeight = page.getMediaBox().getHeight();
        float factor = Math.min((paperWidth - MARGIN * 2) / width, (paperHeight - MARGIN * 2) / height);
        float drawnWidth = width * factor;
        float drawnHeight = height * factor;
        try (PDPageContentStream stream = new PDPageContentStream(output, page)) {
            stream.drawImage(image, orientation.placement((paperWidth - drawnWidth) / 2, (paperHeight - drawnHeight) / 2,
                drawnWidth, drawnHeight));
        }
        PDPageFitDestination destination = new PDPageFitDestination();
        destination.setPage(page);
        return destination;
    }

    /** 手动旋转作用于当前格位内的图片，整张纸和其他格位的方向不受影响。@author WangYunL */
    private PDPageDestination grid(PDImageXObject image, JpegExifOrientation orientation, int rotation, int width, int height)
        throws IOException {
        int slot = index++ % imagesPerPage;
        if (slot == 0) {
            sheet = newPage(landscape);
        }
        boolean stacked = imagesPerPage == ImagePdfRequest.TWO_PER_SHEET && !landscape;
        int columns = stacked ? 1 : 2;
        int rows = imagesPerPage / columns;
        float paperWidth = sheet.getMediaBox().getWidth();
        float paperHeight = sheet.getMediaBox().getHeight();
        float slotWidth = (paperWidth - MARGIN * 2 - GAP * (columns - 1)) / columns;
        float slotHeight = (paperHeight - MARGIN * 2 - GAP * (rows - 1)) / rows;
        float left = MARGIN + slot % columns * (slotWidth + GAP);
        float top = paperHeight - MARGIN - slot / columns * (slotHeight + GAP);
        boolean turned = rotation % HALF_TURN != 0;
        float factor = Math.min(slotWidth / (turned ? height : width), slotHeight / (turned ? width : height));
        float drawnWidth = width * factor;
        float drawnHeight = height * factor;
        try (PDPageContentStream stream = new PDPageContentStream(output, sheet, PDPageContentStream.AppendMode.APPEND, true, true)) {
            stream.saveGraphicsState();
            stream.transform(Matrix.getRotateInstance(Math.toRadians(-rotation), left + slotWidth / 2, top - slotHeight / 2));
            stream.drawImage(image, orientation.placement(-drawnWidth / 2, -drawnHeight / 2, drawnWidth, drawnHeight));
            stream.restoreGraphicsState();
        }
        PDPageXYZDestination destination = new PDPageXYZDestination();
        destination.setPage(sheet);
        destination.setLeft(Math.round(left));
        destination.setTop(Math.round(top));
        return destination;
    }

    private PDPage newPage(boolean wide) {
        PDRectangle size = wide ? new PDRectangle(paper.getHeight(), paper.getWidth())
            : new PDRectangle(paper.getWidth(), paper.getHeight());
        PDPage page = new PDPage(size);
        output.addPage(page);
        return page;
    }
}
