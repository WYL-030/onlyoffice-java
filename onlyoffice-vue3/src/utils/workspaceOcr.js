import { request } from '@/api/http.js';
import { resizeOcrCanvas } from './ocrRaster.js';

/** 工作台识别入口与系统设置共用同一组后端引擎标识。@author WangYunL */
export const tesseractOcr = 'tesseract';
export const xiaomiOcr = 'xiaomi-ocr-0';
export const mineruOcr = 'mineru';
export const paddleOcr = 'paddleocr';
export const ocrEngineLabels = {
    [tesseractOcr]: 'Tesseract', [xiaomiOcr]: 'Xiaomi-OCR-0', [mineruOcr]: 'MinerU', [paddleOcr]: 'PaddleOCR'
};
const settingsPath = 'system-settings/ocr';
const maxImageEdge = 2048;

export function loadOcrSettings(signal) {
    return request(settingsPath, { signal });
}

export function saveOcrSettings(engine, signal) {
    return request(settingsPath, { method: 'POST', json: { engine }, signal });
}

/** 连接检查可读取已保存参数，也可试用表单草稿。@author WangYunL */
export function checkXiaomiOcr(signal, json) {
    return request(`${settingsPath}/check-xiaomi`, { method: 'POST', json, signal });
}

/** 由工作台后端检查内网 MinerU 实例和 Basic 档位。@author WangYunL */
export function checkMineruOcr(signal, json) {
    return request(`${settingsPath}/check-mineru`, { method: 'POST', json, signal });
}

/** 由工作台后端检查 PaddleOCR 服务。@author WangYunL */
export function checkPaddleOcr(signal, json) {
    return request(`${settingsPath}/check-paddle`, { method: 'POST', json, signal });
}

/** 单独保存或恢复一个服务的参数，默认识别引擎保持独立。@author WangYunL */
export function saveOcrConnection(engine, json, signal) {
    return request(`${settingsPath}/connections/${encodeURIComponent(engine)}`, { method: 'POST', json, signal });
}

export function resetOcrConnection(engine, signal) {
    return request(`${settingsPath}/connections/${encodeURIComponent(engine)}/reset`, { method: 'POST', signal });
}

/** 保持小米引擎的整页和单行调用返回文本。@author WangYunL */
export async function recognizeXiaomiCanvas(canvas, signal, scope = 'page') {
    const result = await recognizeServerCanvas(canvas, signal, scope, 'ocr/xiaomi', '小米 OCR');
    return result.text;
}

/** 保持 MinerU 引擎的整页和单行调用返回文本。@author WangYunL */
export async function recognizeMineruCanvas(canvas, signal, scope = 'page') {
    const result = await recognizeServerCanvas(canvas, signal, scope, 'ocr/mineru', 'MinerU');
    return result.text;
}

/** 一次读取 PaddleOCR 整页文字和已归一化的坐标。@author WangYunL */
export async function recognizePaddlePage(canvas, signal) {
    const result = await recognizeServerCanvas(canvas, signal, 'page', 'ocr/paddle', 'PaddleOCR');
    if (!Array.isArray(result.lines)) throw new Error('PaddleOCR 返回了无效的文字行坐标。');
    return result;
}

/** 预览入口只读取文本，可搜索 PDF 可另外使用 PaddleOCR 的整页行框。@author WangYunL */
export const serverOcrRecognizers = {
    [xiaomiOcr]: recognizeXiaomiCanvas,
    [mineruOcr]: recognizeMineruCanvas,
    [paddleOcr]: async (canvas, signal) => (await recognizePaddlePage(canvas, signal)).text
};

/** 栅格图按请求送至同源接口，缩小后的临时画布由本次请求释放。@author WangYunL */
async function recognizeServerCanvas(canvas, signal, scope, path, engine) {
    signal.throwIfAborted();
    const longest = Math.max(canvas.width, canvas.height);
    const scaled = longest > maxImageEdge ? resizeOcrCanvas(canvas, maxImageEdge / longest) : null;
    try {
        const image = await new Promise(resolve => (scaled || canvas).toBlob(resolve, 'image/png'));
        signal.throwIfAborted();
        if (!image) throw new Error('无法生成识别图像。');
        const body = new FormData();
        body.set('image', image, 'ocr.png');
        body.set('scope', scope);
        const result = await request(path, { method: 'POST', body, signal });
        if (typeof result?.text !== 'string') throw new Error(`${engine} 返回了无效的识别结果。`);
        return result;
    } finally {
        if (scaled) {
            scaled.width = 0;
            scaled.height = 0;
        }
    }
}
