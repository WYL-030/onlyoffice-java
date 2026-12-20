package com.onlyoffice.report;

import org.apache.poi.ooxml.POIXMLDocumentPart;
import org.apache.poi.util.Units;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFPicture;
import org.apache.poi.xwpf.usermodel.XWPFPictureData;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Iterator;

/**
 * 处理报告中嵌入的签名图片及重新保存后的图片核验。
 * @author WangYunL
 */
final class NgsReportSignatureImage {
    static final String DRAWING_NS = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String RELATION_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    /** 像素核验只用于图片重新编码时，限制同时解码的内存开销。@author WangYunL */
    private static final int PIXEL_COMPARISON_LIMIT = 4_000_000;
    private static final String EXTERNAL_LINK_ATTRIBUTE = "link";
    private static final String PNG_FORMAT = "png";
    private static final String JPEG_FORMAT = "jpeg";
    private static final String UNRECOGNIZED_FORMAT = "签名图格式无法识别";

    private NgsReportSignatureImage() { }

    /** 从正文或页脚自身的嵌入关系读取图片，拒绝链接及意外的复合对象。@author WangYunL */
    static byte[] readEmbedded(POIXMLDocumentPart part, Element drawing) {
        NodeList blips = drawing.getElementsByTagNameNS(DRAWING_NS, "blip");
        if (blips.getLength() != 1) {
            return null;
        }
        Element blip = (Element) blips.item(0);
        if (blip.hasAttributeNS(RELATION_NS, EXTERNAL_LINK_ATTRIBUTE)) {
            return null;
        }
        return readBlip(part, blip);
    }

    static byte[] readBlip(POIXMLDocumentPart part, Element blip) {
        return readRelation(part, blip.getAttributeNS(RELATION_NS, "embed"));
    }

    /** 检查移动到旧式 VML 栏的历史图，签署时仍按 Word 内嵌图定位。@author WangYunL */
    static byte[] readVmlImage(POIXMLDocumentPart part, Element image) {
        return readRelation(part, image.getAttributeNS(RELATION_NS, "id"));
    }

    private static byte[] readRelation(POIXMLDocumentPart part, String id) {
        if (id.isEmpty()) {
            return null;
        }
        POIXMLDocumentPart relation = part.getRelationById(id);
        return relation instanceof XWPFPictureData ? ((XWPFPictureData) relation).getData() : null;
    }

    /** 保留图片的角色标记以便识别，业务复核仍以实际图片内容为准。@author WangYunL */
    static String pictureName(String key) {
        return ReportSignatureFieldPolicy.personSignaturePictureName(key);
    }

    static void write(XWPFRun run, byte[] image, String role, String key) {
        if (image == null || image.length == 0) {
            throw new ServiceException(role + "未配置签名图片");
        }
        try (ImageInputStream stream = imageStream(image)) {
            ImageReader reader = imageReader(stream);
            try {
                String format = reader.getFormatName();
                boolean png = PNG_FORMAT.equalsIgnoreCase(format);
                if (!png && !JPEG_FORMAT.equalsIgnoreCase(format)) {
                    throw new IOException("签名图片格式应为 PNG 或 JPEG");
                }
                reader.setInput(stream);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                // 页脚使用受控的放大尺寸，保留图片比例。@author WangYunL
                XWPFParagraph paragraph = ReportSignatureLayout.paragraphOf(run);
                int[] size = paragraph.getPart() instanceof XWPFFooter
                    ? ReportSignatureLayout.fitFooterSignature(paragraph, width, height)
                    : ReportSignatureLayout.fit(width, height);
                reader.read(0);
                int pictureType = png ? XWPFDocument.PICTURE_TYPE_PNG : XWPFDocument.PICTURE_TYPE_JPEG;
                String name = pictureName(key);
                run.setText(" ");
                XWPFPicture picture = run.addPicture(new ByteArrayInputStream(image), pictureType,
                    name + (png ? ".png" : ".jpg"), Units.pixelToEMU(size[0]), Units.pixelToEMU(size[1]));
                picture.getCTPicture().getNvPicPr().getCNvPr().setName(name);
                picture.getCTPicture().getNvPicPr().getCNvPr().setDescr(name);
                run.getCTR().getDrawingArray(0).getInlineArray(0).getDocPr().setDescr(name);
            } finally {
                reader.dispose();
            }
        } catch (Exception exception) {
            throw new ServiceException(role + "签名图片无法写入，请核对档案中的 PNG 或 JPEG 签名");
        }
    }

    /** 用已核验的原签名判断本栏尺寸是否合适，保留允许范围内的书写微调。@author WangYunL */
    static boolean matchesFooterSize(XWPFParagraph paragraph, Element extent, byte[] image) {
        try (ImageInputStream stream = imageStream(image)) {
            ImageReader reader = imageReader(stream);
            try {
                reader.setInput(stream);
                int[] size = ReportSignatureLayout.fitFooterSignature(paragraph, reader.getWidth(0), reader.getHeight(0));
                return ReportSignatureLayout.matchesFooterSignatureSize(size,
                    Long.parseLong(extent.getAttribute("cx")), Long.parseLong(extent.getAttribute("cy")));
            } finally {
                reader.dispose();
            }
        } catch (NumberFormatException ignored) {
            return false;
        } catch (IOException exception) {
            throw new ServiceException("页脚检测者签名尺寸读取失败，请核对签名图片");
        }
    }

    /** ONLYOFFICE 另存会调整图片关系或编码，允许保留完全相同的可见像素。@author WangYunL */
    static boolean same(byte[] expected, byte[] actual) {
        if (expected == null || actual == null || expected.length == 0 || actual.length == 0) {
            return false;
        }
        if (Arrays.equals(expected, actual)) {
            return true;
        }
        try (ImageInputStream source = imageStream(expected); ImageInputStream stored = imageStream(actual)) {
            ImageReader first = imageReader(source);
            try {
                ImageReader second = imageReader(stored);
                try {
                    first.setInput(source);
                    second.setInput(stored);
                    int width = first.getWidth(0);
                    int height = first.getHeight(0);
                    if ((long) width * height > PIXEL_COMPARISON_LIMIT
                            || width != second.getWidth(0) || height != second.getHeight(0)) {
                        return false;
                    }
                    return pixelsEqual(first.read(0), second.read(0), width, height);
                } finally {
                    second.dispose();
                }
            } finally {
                first.dispose();
            }
        } catch (IOException | RuntimeException exception) {
            return false;
        }
    }

    private static boolean pixelsEqual(BufferedImage first, BufferedImage second, int width, int height) {
        int[] firstRow = new int[width];
        int[] secondRow = new int[width];
        for (int y = 0; y < height; y++) {
            first.getRGB(0, y, width, 1, firstRow, 0, width);
            second.getRGB(0, y, width, 1, secondRow, 0, width);
            if (!Arrays.equals(firstRow, secondRow)) {
                return false;
            }
        }
        return true;
    }

    private static ImageInputStream imageStream(byte[] image) {
        return new MemoryCacheImageInputStream(new ByteArrayInputStream(image));
    }

    private static ImageReader imageReader(ImageInputStream stream) throws IOException {
        Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
        if (!readers.hasNext()) {
            throw new IOException(UNRECOGNIZED_FORMAT);
        }
        return readers.next();
    }
}
