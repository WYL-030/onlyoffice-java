package com.onlyoffice.report;

import org.apache.poi.xwpf.usermodel.IBody;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFPicture;
import org.apache.poi.xwpf.usermodel.XWPFPictureData;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTText;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 从本地 DOCX 模板填充文本，并处理普通报告的审核签名。@author WangYunL */
@Component
class ReportWordTemplate {
    private static final int MAX_INPUT_FIELDS = 200;
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final String REVIEWER_SIGN_MARKER = "reviewerSignature";
    private static final String FIELD_NAME = "[\\p{L}][\\p{L}\\p{N}_]{0,63}(?:\\.[\\p{L}][\\p{L}\\p{N}_]{0,63}){0,9}";
    private static final Pattern MARKER = Pattern.compile("\\$\\{(" + FIELD_NAME + ")}"
        + "|\\{\\{(@?)(" + FIELD_NAME + ")}}");
    private static final Pattern REVIEW_LABEL = Pattern.compile("(?:审核|复核)[者人]\\s*[：:]");
    private static final Pattern REVIEW_KEY = Pattern.compile("(?i)(reviewer|auditor|review|audit).*(sign|image)|(?:审核|复核).*(?:签名|签字)");

    void validate(byte[] source) {
        try (XWPFDocument document = open(source)) {
            document.getBodyElements();
        } catch (IOException e) {
            throw unreadable();
        }
    }

    void validatePdf(byte[] source) {
        if (source.length < PDF_MAGIC.length || !Arrays.equals(PDF_MAGIC, Arrays.copyOf(source, PDF_MAGIC.length))) {
            throw new ServiceException("报告文件没有有效的 PDF 文件标识");
        }
    }

    Set<String> fields(byte[] source) {
        Set<String> names = new LinkedHashSet<>();
        try (XWPFDocument document = open(source)) {
            for (XWPFParagraph paragraph : paragraphs(document)) {
                Matcher match = MARKER.matcher(paragraph.getText());
                while (match.find()) {
                    String name = field(match);
                    if (!reviewKey(name)) {
                        names.add(name);
                    }
                }
            }
        } catch (IOException e) {
            throw unreadable();
        }
        return names;
    }

    /** 按匹配的文档运行区间替换，保留段落及其它文本的格式。@author WangYunL */
    byte[] fill(byte[] source, Map<String, String> values) {
        Map<String, String> input = values == null ? Collections.emptyMap() : values;
        if (input.size() > MAX_INPUT_FIELDS) {
            throw new ServiceException("模板输入字段不能超过 200 个");
        }
        try (XWPFDocument document = open(source)) {
            for (XWPFParagraph paragraph : paragraphs(document)) {
                fillParagraph(paragraph, input);
            }
            return write(document);
        } catch (IOException e) {
            throw unreadable();
        }
    }

    private void fillParagraph(XWPFParagraph paragraph, Map<String, String> values) {
        List<CTText> parts = textParts(paragraph);
        Matcher match = MARKER.matcher(join(parts));
        List<TextChange> changes = new ArrayList<>();
        while (match.find()) {
            String key = field(match);
            if (!reviewKey(key)) {
                if (!values.containsKey(key)) {
                    throw new ServiceException("模板字段缺少值：" + key);
                }
                String value = values.get(key);
                if (value == null || value.length() > 20000) {
                    throw new ServiceException("模板字段为空值或过长：" + key);
                }
                changes.add(new TextChange(match.start(), match.end(), value));
            }
        }
        for (int i = changes.size() - 1; i >= 0; i--) {
            replace(parts, changes.get(i));
        }
    }

    byte[] signReviewer(byte[] source, ReportRecords.Doctor doctor, byte[] previousSignature, String reviewerLabel) {
        try (XWPFDocument document = open(source)) {
            boolean written = false;
            boolean occupiedLabel = false;
            List<PictureAnchor> legacyAnchors = new ArrayList<>();
            for (XWPFParagraph paragraph : paragraphs(document)) {
                List<PictureAnchor> anchors = reviewerPictures(paragraph, previousSignature, doctor.signature, legacyAnchors);
                if (!anchors.isEmpty()) {
                    for (PictureAnchor anchor : anchors) {
                        replaceReviewerPicture(anchor, doctor);
                    }
                    written = true;
                } else if (removeReviewerPlaceholders(paragraph)) {
                    appendReviewer(paragraph, doctor);
                    written = true;
                } else if (isReviewerLabel(paragraph.getText(), reviewerLabel)) {
                    if (hasPictures(paragraph)) {
                        occupiedLabel = true;
                    } else {
                        appendReviewer(paragraph, doctor);
                        written = true;
                    }
                }
            }
            if (written) {
                return write(document);
            }
            if (legacyAnchors.size() > 1) {
                throw new ServiceException("历史复核签名图片在文档中多次出现，请配置明确的复核栏位");
            }
            if (legacyAnchors.isEmpty()) {
                if (occupiedLabel) {
                    throw new ServiceException("复核栏图片无法确认，请配置明确的复核签名图片位置");
                }
                return null;
            }
            replaceReviewerPicture(legacyAnchors.get(0), doctor);
            return write(document);
        } catch (IOException e) {
            throw unreadable();
        }
    }

    private boolean hasPictures(XWPFParagraph paragraph) {
        return paragraph.getRuns().stream().anyMatch(run -> !run.getEmbeddedPictures().isEmpty());
    }

    private List<PictureAnchor> reviewerPictures(XWPFParagraph paragraph, byte[] previous, byte[] current,
                                                  List<PictureAnchor> legacy) {
        List<PictureAnchor> anchors = new ArrayList<>();
        for (XWPFRun run : paragraph.getRuns()) {
            for (XWPFPicture picture : run.getEmbeddedPictures()) {
                String name = picture.getCTPicture().getNvPicPr().getCNvPr().getName();
                String description = picture.getDescription();
                PictureAnchor anchor = new PictureAnchor(paragraph, run, picture);
                if (reviewKey(name) || reviewKey(description)) {
                    anchors.add(anchor);
                } else if (matchesSavedImage(picture, previous, current)) {
                    legacy.add(anchor);
                }
            }
        }
        return anchors;
    }

    private boolean matchesSavedImage(XWPFPicture picture, byte[] previous, byte[] current) {
        if (previous == null && current == null) {
            return false;
        }
        XWPFPictureData data = picture.getPictureData();
        if (data == null) {
            return false;
        }
        byte[] original = data.getData();
        return matchesSignature(previous, original) || matchesSignature(current, original);
    }

    private boolean matchesSignature(byte[] expected, byte[] original) {
        return expected != null && NgsReportSignatureImage.same(expected, original);
    }

    /** 替换图片关系而保留原有图形、尺寸及同一行的其它图像。@author WangYunL */
    private void replaceReviewerPicture(PictureAnchor target, ReportRecords.Doctor doctor) throws IOException {
        XWPFParagraph paragraph = target.paragraph;
        XWPFRun replacement = paragraph.createRun();
        int index = paragraph.getRuns().size() - 1;
        byte[] image = doctor.signature == null ? transparentImage() : doctor.signature;
        try {
            NgsReportSignatureImage.write(replacement, image, "复核者", REVIEWER_SIGN_MARKER);
            XWPFPicture newPicture = replacement.getEmbeddedPictures().get(0);
            String imageId = newPicture.getCTPicture().getBlipFill().getBlip().getEmbed();
            target.picture.getCTPicture().getBlipFill().getBlip().setEmbed(imageId);
            target.picture.getCTPicture().getNvPicPr().getCNvPr().setDescr(REVIEWER_SIGN_MARKER);
        } finally {
            paragraph.removeRun(index);
        }
        if (doctor.signature == null) {
            target.run.setText(doctor.name);
        }
    }

    private byte[] transparentImage() throws IOException {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
            ImageIO.write(image, "PNG", output);
            return output.toByteArray();
        }
    }

    private boolean isReviewerLabel(String original, String reviewerLabel) {
        String text = original.trim();
        if (reviewerLabel == null) {
            return REVIEW_LABEL.matcher(text).matches();
        }
        String label = reviewerLabel.trim().replaceFirst("[：:]$", "");
        return (label + "：").equals(text) || (label + ":").equals(text);
    }

    private boolean removeReviewerPlaceholders(XWPFParagraph paragraph) {
        List<CTText> parts = textParts(paragraph);
        Matcher match = MARKER.matcher(join(parts));
        List<TextChange> changes = new ArrayList<>();
        while (match.find()) {
            if (reviewKey(field(match))) {
                changes.add(new TextChange(match.start(), match.end(), ""));
            }
        }
        for (int i = changes.size() - 1; i >= 0; i--) {
            replace(parts, changes.get(i));
        }
        return !changes.isEmpty();
    }

    private void appendReviewer(XWPFParagraph paragraph, ReportRecords.Doctor doctor) {
        XWPFRun run = paragraph.createRun();
        if (doctor.signature == null) {
            run.setText(doctor.name);
        } else {
            NgsReportSignatureImage.write(run, doctor.signature, "复核者", REVIEWER_SIGN_MARKER);
            run.getEmbeddedPictures().get(0).getCTPicture().getNvPicPr().getCNvPr().setDescr(REVIEWER_SIGN_MARKER);
            ReportSignatureLayout.keepInline(run);
        }
    }

    private static List<CTText> textParts(XWPFParagraph paragraph) {
        List<CTText> parts = new ArrayList<>();
        for (XWPFRun run : paragraph.getRuns()) {
            parts.addAll(run.getCTR().getTList());
        }
        return parts;
    }

    private static String join(List<CTText> parts) {
        StringBuilder text = new StringBuilder();
        for (CTText part : parts) {
            text.append(part.getStringValue());
        }
        return text.toString();
    }

    private static void replace(List<CTText> parts, TextChange change) {
        int position = 0;
        boolean inserted = false;
        for (CTText part : parts) {
            String current = part.getStringValue();
            int next = position + current.length();
            if (next > change.start && position < change.end) {
                int from = Math.max(0, change.start - position);
                int to = Math.min(current.length(), change.end - position);
                String value = current.substring(0, from) + (inserted ? "" : change.value) + current.substring(to);
                part.setStringValue(value);
                inserted = true;
            }
            if (next >= change.end) {
                return;
            }
            position = next;
        }
    }

    private static List<XWPFParagraph> paragraphs(XWPFDocument document) {
        List<XWPFParagraph> result = new ArrayList<>();
        collect(document, result);
        document.getHeaderList().forEach(header -> collect(header, result));
        document.getFooterList().forEach(footer -> collect(footer, result));
        return result;
    }

    private static void collect(IBody body, List<XWPFParagraph> paragraphs) {
        paragraphs.addAll(body.getParagraphs());
        for (XWPFTable table : body.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    collect(cell, paragraphs);
                }
            }
        }
    }

    private static String field(Matcher match) {
        return match.group(1) != null ? match.group(1) : match.group(3);
    }

    private static boolean reviewKey(String key) {
        return key != null && !key.startsWith("report-person-signature:") && REVIEW_KEY.matcher(key).find();
    }

    private static XWPFDocument open(byte[] source) {
        try {
            return new XWPFDocument(new ByteArrayInputStream(source));
        } catch (IOException | RuntimeException e) {
            throw unreadable();
        }
    }

    private static byte[] write(XWPFDocument document) throws IOException {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            document.write(output);
            return output.toByteArray();
        }
    }

    private static ServiceException unreadable() {
        return new ServiceException("报告不是可读取的 DOCX 文件");
    }

    /** 文本占位符在段落中的范围。@author WangYunL */
    private static final class TextChange {
        private final int start;
        private final int end;
        private final String value;

        private TextChange(int start, int end, String value) {
            this.start = start;
            this.end = end;
            this.value = value;
        }
    }

    /** 保留原图片所在运行节点，以便图像或姓名占用原有位置。@author WangYunL */
    private static final class PictureAnchor {
        private final XWPFParagraph paragraph;
        private final XWPFRun run;
        private final XWPFPicture picture;

        private PictureAnchor(XWPFParagraph paragraph, XWPFRun run, XWPFPicture picture) {
            this.paragraph = paragraph;
            this.run = run;
            this.picture = picture;
        }
    }
}
