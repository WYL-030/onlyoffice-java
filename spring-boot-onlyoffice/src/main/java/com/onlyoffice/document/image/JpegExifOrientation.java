package com.onlyoffice.document.image;

import org.apache.pdfbox.util.Matrix;
import org.w3c.dom.NodeList;

import java.awt.geom.AffineTransform;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;

/** 读取 JPEG 的 EXIF 方向，并将原始像素映射到 PDF 的左下角坐标系。@author WangYunL */
public enum JpegExifOrientation {
    /** 1：按原方向显示。 */
    NORMAL(1, 0, 0, 1, 0, 0),
    /** 2：水平镜像。 */
    MIRROR_HORIZONTAL(-1, 0, 0, 1, 1, 0),
    /** 3：旋转 180 度。 */
    ROTATE_180(-1, 0, 0, -1, 1, 1),
    /** 4：垂直镜像。 */
    MIRROR_VERTICAL(1, 0, 0, -1, 0, 1),
    /** 5：沿左上至右下对角线镜像。 */
    TRANSPOSE(0, -1, -1, 0, 1, 1),
    /** 6：顺时针旋转 90 度。 */
    CLOCKWISE(0, -1, 1, 0, 0, 1),
    /** 7：沿右上至左下对角线镜像。 */
    TRANSVERSE(0, 1, 1, 0, 0, 0),
    /** 8：逆时针旋转 90 度。 */
    COUNTERCLOCKWISE(0, 1, -1, 0, 1, 0);

    private static final String JPEG_METADATA = "javax_imageio_jpeg_image_1.0";
    private static final byte[] EXIF_SIGNATURE = { 'E', 'x', 'i', 'f', 0, 0 };
    private static final int TIFF_HEADER_BYTES = 8;
    private static final int TIFF_MAGIC = 42;
    private static final int LITTLE_ENDIAN_MARK = 0x4949;
    private static final int BIG_ENDIAN_MARK = 0x4d4d;
    private static final int ENTRY_BYTES = 12;
    private static final int ORIENTATION_TAG = 0x0112;
    private static final int TIFF_SHORT = 3;
    private static final int BYTE_ORDER_OFFSET = 0;
    private static final int TIFF_MAGIC_OFFSET = 2;
    private static final int DIRECTORY_OFFSET = 4;
    private static final int TYPE_OFFSET = 2;
    private static final int COUNT_OFFSET = 4;
    private static final int VALUE_OFFSET = 8;
    private static final JpegExifOrientation[] ORIENTATIONS = values();
    private final int a;
    private final int b;
    private final int c;
    private final int d;
    private final int offsetX;
    private final int offsetY;

    /** 把 PDF 的左下坐标变换转换为左上为原点的缩略图像素坐标。@author WangYunL */
    public AffineTransform rasterPlacement(double width, double height, double targetWidth, double targetHeight) {
        return new AffineTransform(a * targetWidth / width, -b * targetHeight / width,
            -c * targetWidth / height, d * targetHeight / height,
            (c + offsetX) * targetWidth, (1 - d - offsetY) * targetHeight);
    }

    JpegExifOrientation(int a, int b, int c, int d, int offsetX, int offsetY) {
        this.a = a;
        this.b = b;
        this.c = c;
        this.d = d;
        this.offsetX = offsetX;
        this.offsetY = offsetY;
    }

    /** APP1 元数据由已有解码器提供；缺失、损坏或不支持时沿用像素原方向。@author WangYunL */
    public static JpegExifOrientation read(ImageReader reader) {
        try {
            IIOMetadata metadata = reader.getImageMetadata(0);
            if (metadata == null || !JPEG_METADATA.equals(metadata.getNativeMetadataFormatName())) {
                return NORMAL;
            }
            IIOMetadataNode tree = (IIOMetadataNode) metadata.getAsTree(JPEG_METADATA);
            NodeList markers = tree.getElementsByTagName("unknown");
            for (int index = 0; index < markers.getLength(); index++) {
                Object segment = ((IIOMetadataNode) markers.item(index)).getUserObject();
                if (segment instanceof byte[]) {
                    int orientation = orientationCode((byte[]) segment);
                    if (orientation >= 1 && orientation <= ORIENTATIONS.length) {
                        return ORIENTATIONS[orientation - 1];
                    }
                }
            }
        } catch (IOException | IllegalArgumentException ignored) {
            return NORMAL;
        }
        return NORMAL;
    }

    private static int orientationCode(byte[] segment) {
        if (segment.length < EXIF_SIGNATURE.length + TIFF_HEADER_BYTES) {
            return 0;
        }
        for (int index = 0; index < EXIF_SIGNATURE.length; index++) {
            if (segment[index] != EXIF_SIGNATURE[index]) {
                return 0;
            }
        }
        ByteBuffer tiff = ByteBuffer.wrap(segment, EXIF_SIGNATURE.length, segment.length - EXIF_SIGNATURE.length).slice();
        int order = tiff.getShort(BYTE_ORDER_OFFSET);
        if (order == LITTLE_ENDIAN_MARK) {
            tiff.order(ByteOrder.LITTLE_ENDIAN);
        } else if (order != BIG_ENDIAN_MARK) {
            return 0;
        }
        if (tiff.getShort(TIFF_MAGIC_OFFSET) != TIFF_MAGIC) {
            return 0;
        }
        long offset = Integer.toUnsignedLong(tiff.getInt(DIRECTORY_OFFSET));
        if (offset < TIFF_HEADER_BYTES || offset > tiff.limit() - Short.BYTES) {
            return 0;
        }
        int directory = (int) offset;
        int count = Short.toUnsignedInt(tiff.getShort(directory));
        int first = directory + Short.BYTES;
        if (count > (tiff.limit() - first) / ENTRY_BYTES) {
            return 0;
        }
        for (int index = 0; index < count; index++) {
            int entry = first + index * ENTRY_BYTES;
            if (tiff.getShort(entry) == ORIENTATION_TAG
                    && tiff.getShort(entry + TYPE_OFFSET) == TIFF_SHORT && tiff.getInt(entry + COUNT_OFFSET) == 1) {
                return Short.toUnsignedInt(tiff.getShort(entry + VALUE_OFFSET));
            }
        }
        return 0;
    }

    public boolean swapsDimensions() {
        return a == 0;
    }

    public Matrix placement(float x, float y, float width, float height) {
        return new Matrix(a * width, b * height, c * width, d * height, x + offsetX * width, y + offsetY * height);
    }
}
