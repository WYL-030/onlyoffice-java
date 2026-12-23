package com.onlyoffice.presentation.slide;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.document.storage.DocumentDigest;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.openxmlformats.schemas.presentationml.x2006.main.CTSlideSize;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/** 逐张读取源顺序、隐藏标志和标题锚点，仅把需要显示的隐藏页写入临时副本。@author WangYunL */
public final class PresentationSlideMap {
    private static final int MIB = 1024 * 1024;
    private static final int MAX_FILE_BYTES = 32 * MIB;
    private static final int MAX_UNZIP_BYTES = 96 * MIB;
    private static final int MAX_PARTS = 2048;
    /** 讲义指定页集合沿用源演示文稿的页数上限。@author WangYunL */
    public static final int MAX_SLIDES = 160;
    private static final int BUFFER_SIZE = 8192;
    private static final int TITLE_HASH_LENGTH = 16;
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}]+");
    private static final String UNREADABLE = "无法读取演示文稿，请检查 PPTX 是否已损坏或加密";
    /** 源演示文稿的幻灯片数，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final int count;
    final String header;
    final boolean normalized;
    final List<PresentationSpeakerNotes.Entry> notes;
    final List<PresentationSlideLinks.Sheet> links;
    @JsonIgnore
    public final List<PresentationSlideTransition> transitions;
    final List<PresentationSlideAnimation> animations;
    final List<PresentationSections.Section> sections;
    @JsonIgnore
    public final PresentationShowSettings showSettings;
    @JsonIgnore
    public final List<PresentationSlideInspection.Sheet> inspection;
    @JsonIgnore
    public final List<String> handoutText;
    @JsonIgnore
    public final BitSet hiddenSlides;

    private PresentationSlideMap(int count, String header, boolean normalized, List<PresentationSpeakerNotes.Entry> notes,
                                 List<PresentationSlideLinks.Sheet> links, List<PresentationSlideInspection.Sheet> inspection,
                                 List<String> handoutText, BitSet hiddenSlides, List<PresentationSlideTransition> transitions,
                                 PresentationShowSettings showSettings, List<PresentationSlideAnimation> animations,
                                 List<PresentationSections.Section> sections) {
        this.count = count;
        this.header = header;
        this.normalized = normalized;
        this.notes = notes;
        this.links = links;
        this.inspection = inspection;
        this.handoutText = handoutText;
        this.hiddenSlides = hiddenSlides;
        this.transitions = transitions;
        this.showSettings = showSettings;
        this.animations = animations;
        this.sections = sections;
    }

    /** 可选检查和预览沿用同一个受限的源包。@author WangYunL */
    public static PresentationSlideMap prepare(Path source, Path renderCopy, NotesMode notesMode, boolean includeLinks, boolean inspectSlides) {
        try {
            validateArchive(source);
        } catch (IOException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, UNREADABLE, failure);
        }
        try (InputStream input = Files.newInputStream(source); XMLSlideShow show = new XMLSlideShow(input)) {
            return inspect(show, renderCopy, notesMode, includeLinks, inspectSlides);
        } catch (IOException | IllegalArgumentException | org.apache.poi.ooxml.POIXMLException failure) {
            String detail = inspectSlides ? PresentationUnreadableMedia.describe(source) : "";
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, detail.isEmpty() ? UNREADABLE : detail, failure);
        }
    }

    private static PresentationSlideMap inspect(XMLSlideShow show, Path renderCopy, NotesMode notesMode, boolean includeLinks, boolean inspectSlides)
        throws IOException {
        List<XSLFSlide> slides = show.getSlides();
        if (slides.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "演示文稿中没有幻灯片");
        }
        if (slides.size() > MAX_SLIDES) {
            throw limit("单份演示文稿最多比较 160 张幻灯片");
        }
        StringJoiner labels = new StringJoiner(",");
        List<PresentationSpeakerNotes.Entry> notes = notesMode == NotesMode.PREVIEW ? new ArrayList<>(slides.size()) : Collections.emptyList();
        List<PresentationSlideTransition> transitions = notesMode == NotesMode.PREVIEW ? new ArrayList<>(slides.size()) : Collections.emptyList();
        List<PresentationSlideAnimation> animations = notesMode == NotesMode.PREVIEW ? new ArrayList<>(slides.size()) : Collections.emptyList();
        List<PresentationSlideLinks.Sheet> links = includeLinks ? new ArrayList<>(slides.size()) : Collections.emptyList();
        PresentationLinkTargets targets = includeLinks || inspectSlides ? new PresentationLinkTargets(slides) : null;
        List<PresentationSlideInspection.Sheet> inspection = inspectSlides ? new ArrayList<>(slides.size()) : Collections.emptyList();
        PresentationInspectionGeometry geometry = inspectSlides ? geometry(show) : null;
        boolean normalized = false;
        BitSet hiddenSlides = new BitSet(slides.size());
        List<String> handoutText = notesMode == NotesMode.HANDOUT || notesMode == NotesMode.OUTLINE
            ? new ArrayList<>(slides.size()) : Collections.emptyList();
        int index = 0;
        for (XSLFSlide slide : slides) {
            boolean hidden = slide.isHidden();
            labels.add((hidden ? "1:" : "0:") + titleKey(slide.getTitle()));
            // 备注、链接与原始序号都在隐藏状态规范化前取得。@author WangYunL
            if (notesMode == NotesMode.PREVIEW) {
                notes.add(PresentationSpeakerNotes.read(slide));
                transitions.add(PresentationSlideTransition.read(slide));
                animations.add(PresentationSlideAnimation.read(slide));
            } else if (notesMode == NotesMode.HANDOUT) {
                handoutText.add(PresentationSpeakerNotes.readBody(slide));
            } else if (notesMode == NotesMode.OUTLINE) {
                handoutText.add(PresentationOutlineText.read(slide));
            }
            if (includeLinks) {
                links.add(PresentationSlideLinks.read(slide, targets));
            }
            if (geometry != null) {
                inspection.add(PresentationSlideInspection.read(slide, geometry, targets));
            }
            if (hidden) {
                hiddenSlides.set(index);
                // 文字提纲无需渲染副本，只保留原稿的隐藏标志。@author WangYunL
                if (renderCopy != null) {
                    slide.setHidden(false);
                    normalized = true;
                }
            }
            index++;
        }
        if (normalized) {
            try (OutputStream output = Files.newOutputStream(renderCopy)) {
                show.write(output);
            }
        }
        return new PresentationSlideMap(slides.size(), labels.toString(), normalized, notes, links, inspection, handoutText,
            hiddenSlides, transitions, notesMode == NotesMode.PREVIEW ? PresentationShowSettings.read(show, slides) : null, animations,
            notesMode == NotesMode.PREVIEW ? PresentationSections.read(show) : null);
    }

    /** 标明当前读取用途，普通比较和检查不新增完整备注数据。@author WangYunL */
    public enum NotesMode {
        /** 无需读取备注。 */
        NONE,
        /** 受限的前端预览摘要。 */
        PREVIEW,
        /** PDF 讲义需要的完整备注。 */
        HANDOUT,
        /** 文字提纲从快照读取幻灯片文字。 */
        OUTLINE
    }

    private static PresentationInspectionGeometry geometry(XMLSlideShow show) {
        CTSlideSize size = show.getCTPresentation().getSldSz();
        if (size == null || size.getCx() <= 0 || size.getCy() <= 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法确认演示文稿的页面尺寸");
        }
        return new PresentationInspectionGeometry(size.getCx(), size.getCy());
    }

    private static String titleKey(String title) {
        if (title == null) {
            return "";
        }
        String normalized = SPACE.matcher(Normalizer.normalize(title, Normalizer.Form.NFKC)).replaceAll(" ").trim();
        return normalized.isEmpty() ? "" : DocumentDigest.sha256(normalized.toLowerCase(Locale.ROOT)).substring(0, TITLE_HASH_LENGTH);
    }

    /** 先读取实际解包字节再加载演示文稿，限制内存用量。@author WangYunL */
    public static void validateArchive(Path file) throws IOException {
        if (Files.size(file) > MAX_FILE_BYTES) {
            throw limit("单份演示文稿最多 32 MiB");
        }
        try (ZipSecureFile zip = new ZipSecureFile(file.toFile())) {
            Enumeration<ZipArchiveEntry> parts = zip.getEntries();
            byte[] buffer = new byte[BUFFER_SIZE];
            int total = 0;
            int count = 0;
            while (parts.hasMoreElements()) {
                ZipArchiveEntry entry = parts.nextElement();
                if (++count > MAX_PARTS) {
                    throw limit("演示文稿的内部部件过多");
                }
                if (!entry.isDirectory()) {
                    try (InputStream input = zip.getInputStream(entry)) {
                        int amount;
                        while ((amount = input.read(buffer)) != -1) {
                            total += amount;
                            if (total > MAX_UNZIP_BYTES) {
                                throw limit("演示文稿解包后超过 96 MiB");
                            }
                        }
                    }
                }
            }
        }
    }

    public static ResponseStatusException limit(String text) {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, text);
    }
}
