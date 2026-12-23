package com.onlyoffice.pdf.page;

import com.fasterxml.jackson.databind.JsonNode;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

import java.io.IOException;

/** 校验页码选项，以实际输出顺序计算各文件的首尾编号。@author WangYunL */
final class PdfPageNumbering {
    private static final int MAX_START = 999999;
    private static final String START = "start";
    private static final String POSITION = "position";
    private static final String FORMAT = "format";
    private static final String SKIP_FIRST = "skipFirst";
    private static final String CONTINUOUS = "continuous";
    private static final PdfPageNumbering DISABLED = new PdfPageNumbering(1, null, null, false, false);

    private final int start;
    private final PdfPageNumberStamp.Position position;
    private final Format format;
    private final boolean skipFirst;
    private final boolean continuous;

    private PdfPageNumbering(int start, PdfPageNumberStamp.Position position, Format format, boolean skipFirst, boolean continuous) {
        this.start = start;
        this.position = position;
        this.format = format;
        this.skipFirst = skipFirst;
        this.continuous = continuous;
    }

    static PdfPageNumbering read(JsonNode request) {
        JsonNode value = request.path("pageNumbers");
        if (value.isMissingNode() || value.isNull()) {
            return DISABLED;
        }
        if (!value.isObject()) {
            throw PdfPagePlan.invalid("页码选项须为对象");
        }
        JsonNode start = value.path(START);
        if (!start.isIntegralNumber() || !start.canConvertToInt() || start.intValue() < 1 || start.intValue() > MAX_START) {
            throw PdfPagePlan.invalid("起始页码须为 1 至 " + MAX_START + " 的整数");
        }
        return new PdfPageNumbering(start.intValue(),
            option(value, POSITION, PdfPageNumberStamp.Position.class, "页码位置无效"),
            option(value, FORMAT, Format.class, "页码格式无效"),
            flag(value, SKIP_FIRST), flag(value, CONTINUOUS));
    }

    private static <T extends Enum<T>> T option(JsonNode value, String key, Class<T> type, String message) {
        try {
            return Enum.valueOf(type, value.path(key).asText(""));
        } catch (IllegalArgumentException failure) {
            throw PdfPagePlan.invalid(message);
        }
    }

    private static boolean flag(JsonNode value, String key) {
        JsonNode node = value.path(key);
        if (!node.isMissingNode() && !node.isBoolean()) {
            throw PdfPagePlan.invalid("页码开关须为布尔值");
        }
        return node.asBoolean(false);
    }

    /** 仅启用页码时参与合并结果去重，使原请求仍能恢复旧结果。@author WangYunL */
    void appendIdentity(StringBuilder identity) {
        if (position != null) {
            // 合并只有一个文件，跨文件编号选项不会改变合并内容。@author WangYunL
            identity.append("\npage-numbers/").append(start).append('/').append(position).append('/').append(format).append('/').append(skipFirst);
        }
    }

    FileSequence file(int precedingPages, int totalPages) {
        return new FileSequence(precedingPages, totalPages);
    }

    /** 仅省略整批输出的第一张封面；独立编号的后续文件仍从第一页开始。@author WangYunL */
    final class FileSequence {
        private final int precedingPages;
        private final int totalPages;

        private FileSequence(int precedingPages, int totalPages) {
            this.precedingPages = precedingPages;
            this.totalPages = totalPages;
        }

        void apply(PDDocument document, PdfAssemblyPlacement placement) throws IOException {
            if (position == null) {
                return;
            }
            PdfPageNumberStamp stamp = new PdfPageNumberStamp(document, position);
            int index = 0;
            int sequence = 0;
            for (PDPage page : document.getPages()) {
                if (!placement.padding(index)) {
                    String text = label(sequence++, placement.sequencePages);
                    if (text != null && !placement.blank(index)) {
                        stamp.write(page, text);
                    }
                }
                index++;
            }
        }

        /** 可打印目录读取与正文完全相同的编号，封面仍留空。@author WangYunL */
        String label(int page, int documentPages) {
            if (position == null) {
                return null;
            }
            int index = page + (continuous ? precedingPages : 0);
            int count = continuous ? totalPages : documentPages;
            int omitted = skipFirst && (continuous || precedingPages == 0) ? 1 : 0;
            if (index < omitted) {
                return null;
            }
            int current = start + index - omitted;
            int last = start + count - omitted - 1;
            return format == Format.FRACTION ? current + " / " + last : Integer.toString(current);
        }
    }

    /** 页码可显示当前编号或当前编号与末页编号。@author WangYunL */
    private enum Format {
        /** 仅写当前编号。 */
        NUMBER,
        /** 同时写入末页编号。 */
        FRACTION
    }
}
