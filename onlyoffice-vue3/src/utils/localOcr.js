import { createWorker, OEM, PSM } from 'tesseract.js';
import workerUrl from 'tesseract.js/dist/worker.min.js?url&no-inline';
import coreUrl from 'tesseract.js-core/tesseract-core-lstm.wasm.js?url&no-inline';
import { defaultOcrLanguage } from './ocrLanguageOptions.js';
import { cropOcrCanvas, largeOcrTextScale, resizeOcrCanvas } from './ocrRaster.js';
import { correctOcrYuan } from './ocrYuan.js';

/** 从已请求的版面块中按阅读顺序提取行框。@author WangYunL */
const textLines = data => (data.blocks || []).flatMap(block => block.paragraphs.flatMap(paragraph => paragraph.lines));

/** Worker 终止时，上游尚未完成的指令也必须释放本地任务。@author WangYunL */
async function untilStopped(promise, signal) {
    let rejectAbort;
    const stopped = new Promise((_, reject) => { rejectAbort = reject; });
    const abort = () => rejectAbort(signal.reason);
    signal.addEventListener('abort', abort, { once: true });
    if (signal.aborted) abort();
    try {
        return await Promise.race([promise, stopped]);
    } finally {
        signal.removeEventListener('abort', abort);
    }
}

/** 引擎加载指定的本地语言模型，未指定时沿用中英混合识别。@author WangYunL */
export async function createLocalOcr(signal, logger, language = defaultOcrLanguage) {
    signal.throwIfAborted();
    let worker;
    let closed = false;
    let initializationFailed;
    const initializationError = new Promise((_, reject) => { initializationFailed = reject; });
    const initializationTimeout = window.setTimeout(() => initializationFailed(new Error('文字识别初始化超时')), 45000);
    const cancel = () => {
        if (closed) return;
        closed = true;
        if (worker) void worker.terminate();
    };
    const startup = createWorker(language, OEM.LSTM_ONLY, {
        workerPath: new URL(workerUrl, document.baseURI).href,
        corePath: new URL(coreUrl, document.baseURI).href,
        langPath: new URL('./assets/ocr-models', document.baseURI).href,
        workerBlobURL: false,
        cacheMethod: 'none',
        logger,
        errorHandler: failure => initializationFailed(new Error(String(failure)))
    }).then((created) => {
        if (closed) void created.terminate();
        else worker = created;
    });
    signal.addEventListener('abort', cancel, { once: true });
    try {
        await untilStopped(Promise.race([startup, initializationError]), signal);
        signal.throwIfAborted();
        await untilStopped(worker.setParameters({ tessedit_pageseg_mode: PSM.AUTO }), signal);
        /** 仅将原画布的可疑区域送回同一个本地 Worker，局部失败时保留整页结果。@author WangYunL */
        const readRegion = async (canvas, box, mode) => {
            signal.throwIfAborted();
            let cropped;
            try {
                cropped = cropOcrCanvas(canvas, box);
                if (!cropped) return '';
                const { data } = await untilStopped(worker.recognize(cropped, { tessedit_pageseg_mode: mode }), signal);
                return data.text;
            } catch {
                signal.throwIfAborted();
                return '';
            } finally {
                if (cropped) {
                    cropped.width = 0;
                    cropped.height = 0;
                }
            }
        };
        const inspect = async canvas => {
            signal.throwIfAborted();
            const { data } = await untilStopped(worker.recognize(canvas, {}, { blocks: true, text: true }), signal);
            return correctOcrYuan(data.text, textLines(data), (box, mode) => readRegion(canvas, box, mode));
        };
        return {
            async recognize(canvas, renderSmaller) {
                const regular = await inspect(canvas);
                const scale = largeOcrTextScale(regular.lines);
                if (scale === 1) return regular.text;
                let resized;
                try {
                    resized = renderSmaller ? await renderSmaller(scale) : resizeOcrCanvas(canvas, scale);
                    const alternative = await inspect(resized);
                    return alternative.text && alternative.lines.length >= regular.lines.length ? alternative.text : regular.text;
                } catch {
                    signal.throwIfAborted();
                    return regular.text;
                } finally {
                    if (resized) {
                        resized.width = 0;
                        resized.height = 0;
                    }
                }
            },
            async recognizeLines(canvas) {
                return (await inspect(canvas)).lines;
            },
            close() {
                signal.removeEventListener('abort', cancel);
                cancel();
            }
        };
    } catch (failure) {
        signal.removeEventListener('abort', cancel);
        cancel();
        throw failure;
    } finally {
        window.clearTimeout(initializationTimeout);
    }
}
