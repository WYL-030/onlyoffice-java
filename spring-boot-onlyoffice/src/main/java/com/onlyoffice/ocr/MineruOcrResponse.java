package com.onlyoffice.ocr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.parser.ParserDelegator;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;

/** 解码 MinerU 的状态和 HTML 附件，向浏览器只返回正文和可复制的表格文字。@author WangYunL */
final class MineruOcrResponse {
    private static final int MAX_STATUS_BYTES = 128 * 1024;
    private static final int MAX_HTML_BYTES = 32 * 1024 * 1024;
    private static final int MAX_TEXT_CHARS = 1024 * 1024;

    private MineruOcrResponse() {
    }

    static JsonNode readStatus(ObjectMapper json, InputStream input) throws IOException {
        return json.readTree(new LimitedInput(input, MAX_STATUS_BYTES));
    }

    static String readHtml(InputStream input) throws IOException {
        VisibleText content = new VisibleText();
        try (Reader reader = new InputStreamReader(new LimitedInput(input, MAX_HTML_BYTES), StandardCharsets.UTF_8)) {
            new ParserDelegator().parse(reader, content, true);
        }
        if (content.textOverLimit || content.text.length() > MAX_TEXT_CHARS) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "MinerU 识别文字超过容量，请缩小识别范围");
        }
        return content.text.toString().trim();
    }

    /** 附件中的样式和图片不参与 OCR 文本，表格使用换行和制表符保留行列。@author WangYunL */
    private static final class VisibleText extends HTMLEditorKit.ParserCallback {
        private static final char NEWLINE = '\n';
        private final StringBuilder text = new StringBuilder();
        private boolean body;
        private boolean cell;
        private boolean hidden;
        private boolean textOverLimit;
        private int cells;

        @Override
        public void handleStartTag(HTML.Tag tag, MutableAttributeSet attributes, int position) {
            if (tag == HTML.Tag.BODY) {
                body = true;
            } else if (tag == HTML.Tag.SCRIPT || tag == HTML.Tag.STYLE) {
                hidden = true;
            } else if (body && !hidden) {
                if (tag == HTML.Tag.TR) {
                    cells = 0;
                } else if (tag == HTML.Tag.TD || tag == HTML.Tag.TH) {
                    if (cells++ > 0) {
                        text.append('\t');
                    }
                    cell = true;
                } else if (tag.breaksFlow() && !cell) {
                    newLine();
                }
            }
        }

        @Override
        public void handleEndTag(HTML.Tag tag, int position) {
            if (tag == HTML.Tag.BODY) {
                body = false;
            } else if (tag == HTML.Tag.SCRIPT || tag == HTML.Tag.STYLE) {
                hidden = false;
            } else if (body && !hidden) {
                if (tag == HTML.Tag.TD || tag == HTML.Tag.TH) {
                    cell = false;
                } else {
                    boolean endsParagraph = tag.breaksFlow() && !cell;
                    if (tag == HTML.Tag.TR || endsParagraph) {
                        newLine();
                    }
                }
            }
        }

        @Override
        public void handleSimpleTag(HTML.Tag tag, MutableAttributeSet attributes, int position) {
            if (body && !hidden && tag == HTML.Tag.BR) {
                if (cell) {
                    text.append(' ');
                } else {
                    newLine();
                }
            }
        }

        @Override
        public void handleText(char[] data, int position) {
            if (body && !hidden && !textOverLimit) {
                if (data.length > MAX_TEXT_CHARS - text.length()) {
                    // 解析结果统一检查容量，超限时避免把部分文字返回给调用端。@author WangYunL
                    textOverLimit = true;
                    return;
                }
                text.append(data);
            }
        }

        private void newLine() {
            if (text.length() > 0 && text.charAt(text.length() - 1) != NEWLINE) {
                text.append(NEWLINE);
            }
        }
    }

    /** 限制流式响应，包含图片的 HTML 也按实际读取量计数。@author WangYunL */
    private static final class LimitedInput extends FilterInputStream {
        private int remaining;

        LimitedInput(InputStream input, int limit) {
            super(input);
            remaining = limit;
        }

        @Override
        public int read() throws IOException {
            int next = in.read();
            if (next >= 0) {
                consume(1);
            }
            return next;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int count = in.read(buffer, offset, Math.min(length, remaining + 1));
            if (count > 0) {
                consume(count);
            }
            return count;
        }

        private void consume(int count) throws IOException {
            if (count > remaining) {
                throw new IOException("MinerU 响应超过容量，请缩小识别范围");
            }
            remaining -= count;
        }
    }
}
