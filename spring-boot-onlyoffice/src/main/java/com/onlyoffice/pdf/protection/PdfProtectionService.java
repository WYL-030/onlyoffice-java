package com.onlyoffice.pdf.protection;

import com.onlyoffice.pdf.copy.PdfCopyService;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;
import javax.crypto.Cipher;

/** 普通 PDF 以独立快照生成加密附件，用户密码只用于当前请求。@author WangYunL */
@Service
final class PdfProtectionService {
    private static final float PDF_WITH_AES = 1.7f;
    private final PdfCopyService copies;

    PdfProtectionService(PdfCopyService copies) {
        this.copies = copies;
    }

    /** 旧版 Java 8 的有限密钥策略仍可使用真正的 AES-128，不修改 JVM 配置。@author WangYunL */
    int keyBits() {
        try {
            int allowed = Cipher.getMaxAllowedKeyLength("AES");
            if (allowed >= PdfProtectionRequest.AES_256) {
                return PdfProtectionRequest.AES_256;
            }
            if (allowed >= PdfProtectionRequest.AES_128) {
                return PdfProtectionRequest.AES_128;
            }
        } catch (NoSuchAlgorithmException ignored) {
            // 使用一致的业务提示，下载前即可获知该运行环境没有可用的 AES。@author WangYunL
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "当前 Java 环境未提供可用的 AES 加密");
    }

    PdfCopyService.Download protect(String id, PdfProtectionRequest request, int bits) throws IOException {
        return copies.create(id, request.updatedAt, "-加密副本", (source, target) -> write(source, target, request.password, bits));
    }

    private void write(PDDocument pdf, Path target, String password, int bits) throws IOException {
        try {
            // 所有者密码由服务器随机生成，仅用于本次加密。@author WangYunL
            StandardProtectionPolicy policy = new StandardProtectionPolicy(key() + key(), password, new AccessPermission());
            policy.setEncryptionKeyLength(bits);
            policy.setPreferAES(true);
            pdf.setVersion(Math.max(pdf.getVersion(), PDF_WITH_AES));
            pdf.protect(policy);
            pdf.save(target.toFile());
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "PDF 打开密码包含当前加密规格不支持的字符");
        }
        verifyPasswordRequired(target);
    }

    /** PDF 的 Unicode 密码规范化可能丢弃不可见字符，发送前确认空密码无法打开。@author WangYunL */
    private void verifyPasswordRequired(Path target) throws IOException {
        try (PDDocument opened = Loader.loadPDF(target.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            if (opened.isEncrypted()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "密码规范化后为空，请使用可见字符");
            }
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "PDF 加密检查未通过");
        } catch (InvalidPasswordException expected) {
            // 空密码被拒绝，允许交付加密副本。@author WangYunL
        }
    }

    private static String key() {
        return UUID.randomUUID().toString().replace("-", "");
    }

}
