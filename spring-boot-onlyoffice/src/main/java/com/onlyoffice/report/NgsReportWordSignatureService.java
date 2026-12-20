package com.onlyoffice.report;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * 在厂商 Word 的原签名栏中分阶段写入院内签名。
 * @author WangYunL
 */
@Service
public class NgsReportWordSignatureService {

    /** 已提交的旧流程仍可校验两个空栏。@author WangYunL */
    public void validate(byte[] source) {
        try (XWPFDocument document = open(source)) {
            NgsReportSignatureSlots slots = NgsReportSignatureSlots.find(document, null, null);
            slots.verifyEmpty();
        } catch (IOException exception) {
            throw unreadable();
        }
    }

    /** 兼容升级前已提交但没有书写阶段签名的报告。@author WangYunL */
    public byte[] sign(byte[] source, byte[] detector, byte[] reviewer) {
        try (XWPFDocument document = open(source)) {
            NgsReportSignatureSlots slots = NgsReportSignatureSlots.find(document, null, null);
            slots.verifyEmpty();
            slots.correctLegacyReviewerLabel();
            writeDetector(slots, detector);
            writeReviewer(slots, reviewer);
            return write(document);
        } catch (IOException exception) {
            throw unreadable();
        }
    }

    /** 书写时在原栏写入检测签名，更换时只允许替换原来已确认的图片。@author WangYunL */
    public byte[] signDetector(byte[] source, byte[] detector, byte[] previousDetector,
                               String detectorLabel, String reviewerLabel) {
        try (XWPFDocument document = open(source)) {
            NgsReportSignatureSlots slots = NgsReportSignatureSlots.find(document, detectorLabel, reviewerLabel);
            slots.verifyReviewerEmpty();
            slots.removePreviousDetector(document, previousDetector);
            slots.correctLegacyReviewerLabel();
            writeDetector(slots, detector);
            return write(document);
        } catch (IOException exception) {
            throw unreadable();
        }
    }

    /** 校验当前保存稿仍含对应的检测签名，作为提交复核的前提。@author WangYunL */
    public void validateDetector(byte[] source, byte[] detector, String detectorLabel, String reviewerLabel) {
        try (XWPFDocument document = open(source)) {
            NgsReportSignatureSlots slots = NgsReportSignatureSlots.find(document, detectorLabel, reviewerLabel);
            slots.verifyDetector(document, detector);
            slots.verifyReviewerEmpty();
        } catch (IOException exception) {
            throw unreadable();
        }
    }

    /** 追加审核签名，并在正式副本上校正旧版页脚检测图的尺寸。@author WangYunL */
    public byte[] signReviewer(byte[] source, byte[] detector, byte[] reviewer,
                               String detectorLabel, String reviewerLabel) {
        try (XWPFDocument document = open(source)) {
            NgsReportSignatureSlots slots = NgsReportSignatureSlots.find(document, detectorLabel, reviewerLabel);
            slots.verifyDetector(document, detector);
            slots.verifyReviewerEmpty();
            slots.correctLegacyReviewerLabel();
            // 检测者已通过原图校验，旧版偏小或偏高的图都在同一栏按原图片重放。@author WangYunL
            if (slots.removeFooterDetectorIfSizeChanged(detector)) {
                writeDetector(slots, detector);
            }
            writeReviewer(slots, reviewer);
            return write(document);
        } catch (IOException exception) {
            throw unreadable();
        }
    }

    private void writeDetector(NgsReportSignatureSlots slots, byte[] image) {
        XWPFRun run = slots.createDetectorRun();
        NgsReportSignatureImage.write(run, image, "检测者", "ngsDetector");
        if (!slots.isTabbed()) {
            ReportSignatureLayout.keepInline(run);
        }
    }

    private void writeReviewer(NgsReportSignatureSlots slots, byte[] image) {
        XWPFRun run = slots.createReviewerRun();
        NgsReportSignatureImage.write(run, image, "审核者", "ngsReviewer");
        if (!slots.isTabbed()) {
            ReportSignatureLayout.keepInline(run);
        }
    }

    private XWPFDocument open(byte[] source) {
        if (source == null || source.length == 0) {
            throw new ServiceException("缺少厂商 Word 报告原件");
        }
        try (ByteArrayInputStream input = new ByteArrayInputStream(source)) {
            return new XWPFDocument(input);
        } catch (IOException | RuntimeException exception) {
            throw new ServiceException("厂商报告不是可读取的 DOCX 文件");
        }
    }

    private byte[] write(XWPFDocument document) throws IOException {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            document.write(output);
            return output.toByteArray();
        }
    }

    private ServiceException unreadable() {
        return new ServiceException("处理厂商 Word 签名失败，请检查报告文件与签名配置");
    }
}
