package com.onlyoffice.document.search;

import com.onlyoffice.document.storage.DocumentFormat;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Set;
import javax.xml.stream.XMLStreamException;

/** 在后端读取原件的文字层，保留 PDF 可跳转的页码。@author WangYunL */
final class DocumentSearchExtractor {
    static final long MAX_FILE_BYTES = 24 * 1024L * 1024;
    private static final int MAX_PDF_PAGES = 300;
    private static final char UTF8_BOM = '\uFEFF';
    private static final Charset GB18030 = Charset.forName("GB18030");
    private static final Set<DocumentFormat> FORMATS = EnumSet.of(
        DocumentFormat.DOCX, DocumentFormat.XLSX, DocumentFormat.PPTX,
        DocumentFormat.PDF, DocumentFormat.TXT, DocumentFormat.CSV, DocumentFormat.EPUB);

    private DocumentSearchExtractor() {
    }

    static boolean supports(DocumentFormat format) {
        return FORMATS.contains(format);
    }

    static boolean supports(String format) {
        return FORMATS.stream().anyMatch(fileType -> fileType.extension().equals(format));
    }

    static SearchableDocumentText read(Path snapshot, DocumentFormat format) {
        SearchableDocumentText text = new SearchableDocumentText();
        try {
            if (Files.size(snapshot) > MAX_FILE_BYTES) {
                text.unavailable = true;
            } else if (format == DocumentFormat.PDF) {
                readPdf(snapshot, text);
            } else if (format == DocumentFormat.TXT || format == DocumentFormat.CSV) {
                readPlain(snapshot, text);
            } else if (format == DocumentFormat.EPUB) {
                EpubSearchText.read(snapshot, text);
            } else {
                readOffice(snapshot, format, text);
            }
        } catch (SearchOfficePackage.SearchLimitException limited) {
            text.partial = true;
        } catch (XMLStreamException failure) {
            text.partial = failure.getNestedException() instanceof SearchOfficePackage.SearchLimitException;
            text.unavailable = !text.partial;
        } catch (IOException | RuntimeException failure) {
            // 单份无法打开的文档不影响其余文件的检索，也不返回该文档正文。@author WangYunL
            text.unavailable = true;
        }
        return text;
    }

    private static void readOffice(Path snapshot, DocumentFormat format, SearchableDocumentText text)
        throws IOException, XMLStreamException {
        try (SearchOfficePackage office = new SearchOfficePackage(snapshot)) {
            switch (format) {
                case DOCX: OfficeSearchText.word(office, text); break;
                case XLSX: SpreadsheetSearchText.read(office, text); break;
                case PPTX: OfficeSearchText.slides(office, text); break;
                default: throw new IllegalArgumentException("不支持的 Office 正文格式");
            }
        }
    }

    private static void readPlain(Path snapshot, SearchableDocumentText text) throws IOException {
        byte[] bytes = Files.readAllBytes(snapshot);
        String decoded;
        try {
            decoded = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException ignored) {
            decoded = GB18030.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        }
        if (!decoded.isEmpty() && decoded.charAt(0) == UTF8_BOM) {
            decoded = decoded.substring(1);
        }
        try (BufferedReader reader = new BufferedReader(new StringReader(decoded))) {
            String line;
            int number = 0;
            while (!text.partial && (line = reader.readLine()) != null) {
                text.add(line, "第 " + (++number) + " 行", 0);
            }
        }
    }

    private static void readPdf(Path snapshot, SearchableDocumentText text) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(snapshot.toFile(), IOUtils.createTempFileOnlyStreamCache());
             PageBuffer output = new PageBuffer(text)) {
            if (pdf.isEncrypted() || !pdf.getCurrentAccessPermission().canExtractContent()) {
                text.unavailable = true;
                return;
            }
            PageStripper stripper = new PageStripper(output);
            stripper.setSortByPosition(true);
            stripper.setEndPage(MAX_PDF_PAGES);
            try {
                stripper.writeText(pdf, output);
            } catch (SearchOfficePackage.SearchLimitException limited) {
                output.finish();
                text.partial = true;
            }
            text.partial |= pdf.getNumberOfPages() > MAX_PDF_PAGES;
        }
    }

    /** PDFBox 按页写出阅读顺序中的文本，索引中保留独立页码。@author WangYunL */
    private static final class PageStripper extends PDFTextStripper {
        private final PageBuffer buffer;

        PageStripper(PageBuffer buffer) {
            this.buffer = buffer;
        }

        @Override
        protected void startPage(PDPage page) {
            buffer.page = getCurrentPageNo();
        }

        @Override
        protected void endPage(PDPage page) throws IOException {
            if (!buffer.finish()) {
                throw new SearchOfficePackage.SearchLimitException();
            }
        }
    }

    /** 限制 PDF 单页写出量，扫描件的空文字层自然没有匹配。@author WangYunL */
    private static final class PageBuffer extends Writer {
        private final SearchableDocumentText text;
        private final StringBuilder chars = new StringBuilder();
        private int page;

        PageBuffer(SearchableDocumentText text) {
            this.text = text;
        }

        @Override
        public void write(char[] source, int offset, int length) throws IOException {
            int keep = Math.min(length, SearchableDocumentText.MAX_CHARACTERS - chars.length());
            chars.append(source, offset, keep);
            if (keep < length) {
                int end = chars.length();
                if (end > 0 && Character.isHighSurrogate(chars.charAt(end - 1))) {
                    chars.setLength(end - 1);
                }
                throw new SearchOfficePackage.SearchLimitException();
            }
        }

        boolean finish() {
            boolean complete = text.add(chars.toString(), "第 " + page + " 页", page);
            chars.setLength(0);
            return complete;
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
