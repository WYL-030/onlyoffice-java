package com.onlyoffice.presentation.handout;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** 按原始页号交付可编辑的幻灯片文字提纲。@author WangYunL */
public final class PresentationOutlineMarkdown {
    private PresentationOutlineMarkdown() {
    }

    /**
     * 以缩进文本块保留幻灯片文字，避免其中的链接、标签和标题被渲染为 Markdown 指令。
     * @param slides 已按原稿顺序选定的幻灯片
     * @return UTF-8 提纲
     */
    public static byte[] encode(List<PresentationHandoutPdf.Slide> slides) {
        StringBuilder output = new StringBuilder("# 幻灯片文字提纲\n");
        for (PresentationHandoutPdf.Slide slide : slides) {
            output.append("\n## 第 ").append(slide.number).append(" 张幻灯片");
            if (slide.hidden) {
                output.append("（隐藏）");
            }
            output.append("\n\n");
            if (slide.notes.isEmpty()) {
                output.append("（无文本）\n");
            } else {
                output.append("    ").append(slide.notes.replace("\n", "\n    ")).append('\n');
            }
        }
        return output.toString().getBytes(StandardCharsets.UTF_8);
    }
}
