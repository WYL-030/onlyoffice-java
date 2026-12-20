package com.onlyoffice.ocr;

import java.util.Arrays;
import java.util.Optional;

/** 工作台持久化并下发的 OCR 引擎标识。@author WangYunL */
enum OcrEngine {
    /** 浏览器内置的 Tesseract.js 引擎。@author WangYunL */
    TESSERACT("tesseract"),
    /** 由 Ollama 提供的 Xiaomi-OCR-0 模型。@author WangYunL */
    XIAOMI("xiaomi-ocr-0"),
    /** 使用 MinerU Basic 档解析扫描页。@author WangYunL */
    MINERU("mineru"),
    /** 使用 PaddleOCR 通用引擎按页返回文字和坐标。@author WangYunL */
    PADDLE("paddleocr");

    final String id;

    OcrEngine(String id) {
        this.id = id;
    }

    static Optional<OcrEngine> find(String id) {
        return Arrays.stream(values()).filter(engine -> engine.id.equals(id)).findFirst();
    }
}
