package com.onlyoffice.pdf.compression;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** 在保留 PDF 内容对象及图像资源引用的情况下，重新编码适合的独立图像。@author WangYunL */
final class PdfCompressionImages {
    private static final int EIGHT_BITS = 8;
    private static final int MIN_EDGE = 300;
    private static final int MIN_ENCODED_BYTES = 24 * 1024;
    private static final long MAX_IMAGE_PIXELS = 18_000_000L;
    private static final long MAX_TOTAL_PIXELS = 100_000_000L;
    private static final COSName ALTERNATES = COSName.getPDFName("Alternates");
    private static final COSName DEFAULT_RGB = COSName.getPDFName("DefaultRGB");
    private static final COSName DEFAULT_GRAY = COSName.getPDFName("DefaultGray");

    private final Deque<PDResources> pending = new ArrayDeque<>();
    private final Set<COSDictionary> visited = identitySet();
    private final Set<COSStream> images = identitySet();
    private final Set<COSBase> masks = identitySet();
    private final List<PDImageXObject> candidates = new ArrayList<>();
    private boolean customRgb;
    private boolean customGray;

    int compress(PDDocument pdf, PdfCompressionProfile profile) throws IOException {
        for (PDPage page : pdf.getPages()) {
            queue(page.getResources());
        }
        collect();
        int replaced = 0;
        long availablePixels = MAX_TOTAL_PIXELS;
        for (PDImageXObject image : candidates) {
            long pixels = (long) image.getWidth() * image.getHeight();
            if (pixels <= availablePixels && eligible(image, pixels)) {
                availablePixels -= pixels;
                if (replace(image, profile)) {
                    replaced++;
                }
            }
        }
        return replaced;
    }

    private void queue(PDResources resources) {
        if (resources != null && visited.add(resources.getCOSObject())) {
            pending.add(resources);
        }
    }

    private void collect() throws IOException {
        while (!pending.isEmpty()) {
            PDResources resources = pending.removeFirst();
            COSDictionary colors = resources.getCOSObject().getCOSDictionary(COSName.COLORSPACE);
            if (colors != null) {
                customRgb |= colors.containsKey(DEFAULT_RGB);
                customGray |= colors.containsKey(DEFAULT_GRAY);
            }
            for (COSName name : resources.getXObjectNames()) {
                PDXObject item = resources.getXObject(name);
                if (item instanceof PDFormXObject) {
                    queue(((PDFormXObject) item).getResources());
                } else if (item instanceof PDImageXObject) {
                    collectImage((PDImageXObject) item);
                }
            }
        }
    }

    private void collectImage(PDImageXObject image) {
        COSStream stream = image.getCOSObject();
        if (images.add(stream)) {
            candidates.add(image);
            masks.add(stream.getDictionaryObject(COSName.MASK));
            masks.add(stream.getDictionaryObject(COSName.SMASK));
        }
    }

    private boolean eligible(PDImageXObject image, long pixels) {
        COSStream entry = image.getCOSObject();
        if (pixels <= 0 || pixels > MAX_IMAGE_PIXELS || image.getWidth() < MIN_EDGE || image.getHeight() < MIN_EDGE
            || entry.getLength() < MIN_ENCODED_BYTES || image.getBitsPerComponent() != EIGHT_BITS) {
            return false;
        }
        if (masks.contains(entry) || image.isStencil() || entry.containsKey(COSName.MASK) || entry.containsKey(COSName.SMASK)
            || entry.containsKey(COSName.SMASK_IN_DATA) || entry.containsKey(COSName.DECODE) || entry.containsKey(ALTERNATES)
            || entry.containsKey(COSName.F)) {
            return false;
        }
        COSBase device = entry.getDictionaryObject(COSName.COLORSPACE);
        boolean rgb = COSName.DEVICERGB.equals(device) && !customRgb;
        boolean gray = COSName.DEVICEGRAY.equals(device) && !customGray;
        return (rgb || gray) && basicFilter(entry.getFilters());
    }

    private static boolean basicFilter(COSBase filters) {
        COSBase filter = filters;
        if (filter instanceof COSArray && ((COSArray) filter).size() == 1) {
            filter = ((COSArray) filter).getObject(0);
        }
        return filter == null || COSName.DCT_DECODE.equals(filter) || COSName.FLATE_DECODE.equals(filter);
    }

    private boolean replace(PDImageXObject image, PdfCompressionProfile profile) throws IOException {
        COSStream target = image.getCOSObject();
        boolean gray = COSName.DEVICEGRAY.equals(target.getDictionaryObject(COSName.COLORSPACE));
        int sample = Math.max(1, Math.max(image.getWidth(), image.getHeight()) / profile.maximumEdge);
        Rectangle region = new Rectangle(0, 0, image.getWidth(), image.getHeight());
        BufferedImage decoded = image.getImage(region, sample);
        if (decoded == null) {
            return false;
        }
        BufferedImage output = null;
        try {
            if (decoded.getColorModel().hasAlpha()) {
                return false;
            }
            output = fit(decoded, profile.maximumEdge, gray);
            byte[] encoded = jpeg(output, profile.quality);
            if (encoded.length >= target.getLength()) {
                return false;
            }
            writeStream(target, output.getWidth(), output.getHeight(), encoded);
            return true;
        } finally {
            if (output != null && output != decoded) {
                output.flush();
            }
            decoded.flush();
        }
    }

    private static BufferedImage fit(BufferedImage source, int maximumEdge, boolean gray) {
        int width = source.getWidth();
        int height = source.getHeight();
        int currentEdge = Math.max(width, height);
        double scale = Math.min(1d, (double) maximumEdge / currentEdge);
        int type = gray ? BufferedImage.TYPE_BYTE_GRAY : BufferedImage.TYPE_3BYTE_BGR;
        if (currentEdge <= maximumEdge && source.getType() == type) {
            return source;
        }
        BufferedImage result = new BufferedImage(Math.max(1, (int) Math.round(width * scale)),
            Math.max(1, (int) Math.round(height * scale)), type);
        Graphics2D canvas = result.createGraphics();
        try {
            canvas.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            canvas.drawImage(source, 0, 0, result.getWidth(), result.getHeight(), null);
        } finally {
            canvas.dispose();
        }
        return result;
    }

    private static byte[] jpeg(BufferedImage image, float quality) throws IOException {
        Iterator<ImageWriter> codecs = ImageIO.getImageWritersByFormatName("JPEG");
        if (!codecs.hasNext()) {
            throw new IOException("当前运行环境未提供 JPEG 编码器");
        }
        ImageWriter writer = codecs.next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream target = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(target);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    /** 直接更新原有图像流，页面共享资源和原有绘制变换继续使用相同引用。@author WangYunL */
    private static void writeStream(COSStream stream, int width, int height, byte[] encoded) throws IOException {
        try (OutputStream target = stream.createRawOutputStream()) {
            target.write(encoded);
        }
        stream.setItem(COSName.FILTER, COSName.DCT_DECODE);
        stream.removeItem(COSName.DECODE_PARMS);
        stream.setInt(COSName.WIDTH, width);
        stream.setInt(COSName.HEIGHT, height);
    }

    private static <T> Set<T> identitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<T, Boolean>());
    }
}
