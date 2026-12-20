package com.onlyoffice.report;

import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.Principal;
import java.util.Iterator;
import java.util.Map;

/** 管理当前登录人员的医生姓名和有效 PNG/JPEG 签名。@author WangYunL */
@RestController
@RequestMapping("/api/report-doctor")
@PreAuthorize("!hasRole('LOCAL') and hasAnyRole('WRITER', 'REVIEWER', 'ADMIN')")
class ReportDoctorController {
    private static final int MAX_SIGNATURE_SIZE = 2 * 1024 * 1024;
    private static final int MAX_SIGNATURE_DIMENSION = 2048;
    private static final String PNG = "png";
    private static final String JPEG = "jpeg";
    private final ReportDataStore data;

    ReportDoctorController(ReportDataStore data) {
        this.data = data;
    }

    @GetMapping
    public Map<String, Object> read(Principal user) throws IOException {
        return data.doctor(user.getName()).view();
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> register(Principal user, @RequestParam String name,
                                        @RequestParam(required = false) MultipartFile signature) throws IOException {
        synchronized (data) {
            ReportRecords.Doctor doctor = data.doctor(user.getName());
            doctor.name = ReportWorkflow.text(name, "医生姓名", 100, false);
            if (signature != null) {
                if (signature.getSize() > MAX_SIGNATURE_SIZE || signature.isEmpty()) {
                    throw new ServiceException("签名图片不能为空且大小不得超过 2 MB");
                }
                doctor.signature = signature.getBytes();
                verifySignature(doctor.signature);
            }
            data.saveDoctor(user.getName(), doctor);
            return doctor.view();
        }
    }

    private void verifySignature(byte[] bytes) {
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new ServiceException("无法读取签名图片");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input);
                String format = reader.getFormatName();
                if (!PNG.equalsIgnoreCase(format) && !JPEG.equalsIgnoreCase(format)) {
                    throw new ServiceException("签名图片只支持 PNG 或 JPEG");
                }
                if (reader.getWidth(0) > MAX_SIGNATURE_DIMENSION || reader.getHeight(0) > MAX_SIGNATURE_DIMENSION) {
                    throw new ServiceException("签名图片宽高不得超过 2048 像素");
                }
                reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new ServiceException("签名图片损坏或无法解析");
        }
    }
}
