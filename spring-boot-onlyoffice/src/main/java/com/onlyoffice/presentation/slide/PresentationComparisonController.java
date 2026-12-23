package com.onlyoffice.presentation.slide;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.version.DocumentRevisionLibrary;
import com.onlyoffice.presentation.playback.PresentationPlaybackCopies;
import com.onlyoffice.presentation.playback.PresentationPlaybackPlan;
import com.onlyoffice.presentation.playback.PresentationTimingCopies;
import com.onlyoffice.presentation.playback.PresentationTimingPlan;
import com.onlyoffice.presentation.playback.PresentationTimingReport;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletResponse;

/** 提供具备文件库权限校验的 PPTX 对照预览。@author WangYunL */
@RestController
@RequestMapping("/api/onlyoffice/conversion")
class PresentationComparisonController {
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;
    private final PresentationComparisonPreview previews;
    private final DocumentRevisionLibrary revisions;
    private final ObjectMapper json;
    private final PresentationNotesCopies notesCopies;
    private final PresentationFontInspection fontInspection;
    private final PresentationAltTextCopy altTextCopy;
    private final PresentationVisibilityCopy visibilityCopy;
    private final PresentationPlaybackCopies playbackCopies;
    private final PresentationTimingCopies timingCopies;

    PresentationComparisonController(LocalDocumentStore documents, ReportDocumentAccess reports, PresentationComparisonPreview previews,
                                     ObjectMapper json, DocumentRevisionLibrary revisions, PresentationNotesCopies notesCopies,
                                     PresentationFontInspection fontInspection, PresentationAltTextCopy altTextCopy,
                                     PresentationVisibilityCopy visibilityCopy, PresentationPlaybackCopies playbackCopies,
                                     PresentationTimingCopies timingCopies) {
        this.documents = documents;
        this.reports = reports;
        this.previews = previews;
        this.revisions = revisions;
        this.json = json;
        this.notesCopies = notesCopies;
        this.fontInspection = fontInspection;
        this.altTextCopy = altTextCopy;
        this.visibilityCopy = visibilityCopy;
        this.playbackCopies = playbackCopies;
        this.timingCopies = timingCopies;
    }

    /** 单份文稿检查可主动请求检查数据，已有对照继续取得原来的字段。@author WangYunL */
    @GetMapping("/{id:[0-9a-f-]{36}}/presentation-comparison")
    void open(@PathVariable("id") String id, @RequestParam(defaultValue = "false") boolean includeNotes,
              @RequestParam(defaultValue = "false") boolean includeLinks,
              @RequestParam(defaultValue = "false") boolean includeInspection,
              @RequestParam(value = "revisionId", defaultValue = "") String revisionId,
              HttpServletResponse response) throws IOException {
        LocalDocumentStore.Document source = requirePresentation(id, revisionId);
        try (PresentationComparisonPreview.Preview preview = previews.open(source, includeNotes, includeLinks, includeInspection)) {
            response.setHeader("X-Office-Slide-Map", preview.mapping.header);
            if (preview.revision != null) {
                response.setHeader("X-Office-Presentation-Revision", preview.revision);
            }
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            if (includeNotes || includeLinks || includeInspection) {
                writePackage(response, preview);
            } else {
                response.setContentType(MediaType.APPLICATION_PDF_VALUE);
                response.setContentLengthLong(Files.size(preview.pdf.path));
                Files.copy(preview.pdf.path, response.getOutputStream());
            }
        }
    }

    /** 文件库批量入口逐份取得受权限保护的检查清单，报告只包含讲稿是否存在。@author WangYunL */
    @GetMapping("/{id:[0-9a-f-]{36}}/presentation-inspection-report")
    ResponseEntity<InspectionReport> inspectionReport(@PathVariable("id") String id) throws IOException {
        PresentationComparisonPreview.InspectionSnapshot snapshot = previews.inspectOnly(requirePresentation(id, ""));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new InspectionReport(snapshot));
    }

    /** 放映计时读取原稿快照，无需调用渲染或启动放映。@author WangYunL */
    @GetMapping("/{id:[0-9a-f-]{36}}/presentation-timings")
    ResponseEntity<PresentationTimingReport> timings(@PathVariable("id") String id) throws IOException {
        PresentationComparisonPreview.InspectionSnapshot snapshot = previews.inspectOnly(requirePresentation(id, ""));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new PresentationTimingReport(snapshot.mapping, snapshot.revision));
    }

    /** 修改与计时清单同版本的所选原始页，作为独立 PPTX 下载。@author WangYunL */
    @PostMapping("/{id:[0-9a-f-]{36}}/presentation-timings-copy")
    void timingCopy(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        LocalDocumentStore.Document file = requirePresentation(id, "");
        PresentationTimingPlan plan = PresentationTimingPlan.read(request);
        Path output = Files.createTempFile("pptx-slide-timing-", ".pptx");
        try {
            timingCopies.write(file, plan, output);
            String stem = file.getName().substring(0, file.getName().lastIndexOf('.'));
            DownloadResponses.sendAttachment(response, stem + "-换片计时副本.pptx", DocumentFormat.PPTX.mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /** 仅检查备注部件和快照版本，不请求放映画布。@author WangYunL */
    @GetMapping("/{id:[0-9a-f-]{36}}/presentation-notes-copy")
    ResponseEntity<PresentationNotesCopies.Summary> notesSummary(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(notesCopies.summary(requirePresentation(id, "")));
    }

    /** 从已确认的同一快照另存可编辑 PPTX。@author WangYunL */
    @PostMapping("/{id:[0-9a-f-]{36}}/presentation-notes-copy")
    void notesCopy(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        notesCopies.download(requirePresentation(id, ""), request.path("revision").asText(), response);
    }

    /** 读取当前 PPTX 的字体声明清单，不打开编辑器或调用转换。@author WangYunL */
    @GetMapping("/{id:[0-9a-f-]{36}}/presentation-fonts")
    ResponseEntity<PresentationFontInventory.Report> fonts(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(fontInspection.inspect(requirePresentation(id, "")));
    }

    /** 按放映前检查的问题位置填写说明并下载独立的 PPTX。@author WangYunL */
    @PostMapping("/{id:[0-9a-f-]{36}}/presentation-alt-text-copy")
    void altTextCopy(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        Path output = Files.createTempFile("pptx-alt-text-", ".pptx");
        try {
            altTextCopy.write(requirePresentation(id, ""), PresentationAltTextPlan.read(request), output);
            DownloadResponses.sendAttachment(response, "补充替代文字副本.pptx", DocumentFormat.PPTX.mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /** 同一检查版本的放映显隐设置另存为 PPTX 附件。@author WangYunL */
    @PostMapping("/{id:[0-9a-f-]{36}}/presentation-visibility-copy")
    void visibilityCopy(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        Path output = Files.createTempFile("pptx-visibility-", ".pptx");
        try {
            visibilityCopy.write(requirePresentation(id, ""), PresentationVisibilityPlan.read(request), output);
            DownloadResponses.sendAttachment(response, "PPTX-放映显隐副本.pptx", DocumentFormat.PPTX.mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /** 直接读取保存的放映设置，无需生成预览。@author WangYunL */
    @GetMapping("/{id:[0-9a-f-]{36}}/presentation-playback-copy")
    ResponseEntity<PresentationPlaybackCopies.Summary> playbackSummary(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(playbackCopies.summary(requirePresentation(id, "")));
    }

    /** 只把已修改的全局放映开关写入独立附件。@author WangYunL */
    @PostMapping("/{id:[0-9a-f-]{36}}/presentation-playback-copy")
    void playbackCopy(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        LocalDocumentStore.Document file = requirePresentation(id, "");
        PresentationPlaybackPlan plan = PresentationPlaybackPlan.read(request);
        Path output = Files.createTempFile("pptx-playback-", ".pptx");
        try {
            playbackCopies.write(file, plan, output);
            String stem = file.getName().substring(0, file.getName().lastIndexOf('.'));
            DownloadResponses.sendAttachment(response, stem + "-放映设置副本.pptx", DocumentFormat.PPTX.mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /** 指定版本时只从已授权的历史归档读取，现稿仍使用原来的读取校验。@author WangYunL */
    private LocalDocumentStore.Document requirePresentation(String id, String revisionId) throws IOException {
        LocalDocumentStore.Document source = revisionId.isEmpty() ? documents.require(id) : revisions.source(id, revisionId);
        if (revisionId.isEmpty()) {
            SessionIdentity.requireRead(reports, id, source.isInternal());
        }
        if (source.format() != DocumentFormat.PPTX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "幻灯片比较支持 PPTX 文件");
        }
        return source;
    }

    /** 同一原稿快照的页序、检查问题与讲稿状态。@author WangYunL */
    static final class InspectionReport {
        public final String slideMap;
        public final String revision;
        public final List<PresentationSlideInspection.Sheet> inspection;
        public final List<Boolean> hasNotes;

        private InspectionReport(PresentationComparisonPreview.InspectionSnapshot snapshot) {
            PresentationSlideMap data = snapshot.mapping;
            slideMap = data.header;
            revision = snapshot.revision;
            inspection = data.inspection;
            hasNotes = data.notes.stream().map(note -> note.truncated || !PresentationDrawingText.blank(note.text))
                .collect(Collectors.toList());
        }
    }

    /** 只附带请求的来源数据，继续支持原有 PDF 或备注响应。@author WangYunL */
    private void writePackage(HttpServletResponse response, PresentationComparisonPreview.Preview preview) throws IOException {
        String boundary = "office-presentation-" + UUID.randomUUID();
        byte[] notes = jsonPart(preview.mapping.notes);
        byte[] links = jsonPart(preview.mapping.links);
        byte[] inspection = jsonPart(preview.mapping.inspection);
        // 切换和换片来自同一份原始 PPTX，不从渲染 PDF 推测。@author WangYunL
        byte[] transitions = jsonPart(preview.mapping.transitions);
        byte[] showSettings = preview.mapping.showSettings == null ? null : json.writeValueAsBytes(preview.mapping.showSettings);
        response.setContentType("multipart/form-data; boundary=" + boundary);
        OutputStream output = response.getOutputStream();
        writeJson(output, boundary, "notes", notes);
        writeJson(output, boundary, "links", links);
        writeJson(output, boundary, "inspection", inspection);
        writeJson(output, boundary, "transitions", transitions);
        writeJson(output, boundary, "show-settings", showSettings);
        // 动画时间线内容只读自源稿，与 PDF 和源页号一并交付。@author WangYunL
        writeJson(output, boundary, "animations", jsonPart(preview.mapping.animations));
        // 空章节清单与未读取的章节部件含义不同。@author WangYunL
        if (preview.mapping.sections != null) {
            writeJson(output, boundary, "sections", json.writeValueAsBytes(preview.mapping.sections));
        }
        writePart(output, boundary, "preview", "slides.pdf", MediaType.APPLICATION_PDF_VALUE);
        Files.copy(preview.pdf.path, output);
        output.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
    }

    private byte[] jsonPart(List<?> data) throws IOException {
        return data.isEmpty() ? null : json.writeValueAsBytes(data);
    }

    private static void writeJson(OutputStream output, String boundary, String name, byte[] bytes) throws IOException {
        if (bytes != null) {
            writePart(output, boundary, name, name + ".json", MediaType.APPLICATION_JSON_VALUE);
            output.write(bytes);
            output.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        }
    }

    private static void writePart(OutputStream output, String boundary, String name, String file, String type) throws IOException {
        String header = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name
            + "\"; filename=\"" + file + "\"\r\nContent-Type: " + type + "\r\n\r\n";
        output.write(header.getBytes(StandardCharsets.US_ASCII));
    }
}
