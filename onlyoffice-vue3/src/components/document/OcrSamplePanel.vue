<template>
    <section class="workspace-panel ocr-sample" aria-labelledby="ocr-sample-title">
        <div class="workspace-list-heading"><h2 id="ocr-sample-title">样图试识别</h2></div>
        <p class="form-help">选择 PNG、JPEG 或 WebP 样图（最多 10 MiB）。远端引擎会把样图发送到已保存的 OCR 服务。</p>
        <form @submit.prevent="recognize">
            <fieldset class="ocr-sample__controls" :disabled="running">
                <label>样图 <input type="file" accept="image/png,image/jpeg,image/webp,.png,.jpg,.jpeg,.webp" aria-label="选择 OCR 样图" @change="chooseImage"></label>
                <label>试识别引擎
                    <select v-model="engine" aria-label="试识别引擎">
                        <option v-for="(label, id) in ocrEngineLabels" :key="id" :value="id">{{ label }}</option>
                    </select>
                </label>
                <label v-if="engine === tesseractOcr">识别语言
                    <select v-model="language" aria-label="试识别语言">
                        <option v-for="item in ocrLanguageOptions" :key="item.value" :value="item.value">{{ item.label }}</option>
                    </select>
                </label>
            </fieldset>
            <div class="workspace-actions">
                <ElButton v-if="running" @click="cancel()">取消试识别</ElButton>
                <ElButton v-else type="primary" native-type="submit" :disabled="!url">开始试识别</ElButton>
                <ElButton v-if="results.size" link :disabled="running" @click="clearResults">清空识别结果</ElButton>
            </div>
        </form>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
        <div v-if="url" class="ocr-sample__result">
            <figure>
                <img :key="url" ref="preview" :src="url" alt="所选 OCR 样图" @error="imageError">
                <figcaption>{{ fileName }}</figcaption>
            </figure>
        </div>
        <div v-if="results.size" class="ocr-sample__comparison" role="group" aria-label="样图识别结果对照">
            <article v-for="[key, result] in results" :key="key" class="ocr-sample__entry">
                <header>
                    <strong>{{ result.label }}</strong>
                    <small>{{ result.seconds }} 秒</small>
                </header>
                <textarea :aria-label="`${result.label} 试识别文字`" :value="result.text" readonly rows="6"
                    :placeholder="result.text.trim() ? undefined : '未识别到文字'"></textarea>
                <ElButton link :disabled="!result.text.trim()" :aria-label="`复制 ${result.label} 识别文字`"
                    @click="copyText(result, $event)">复制识别文字</ElButton>
            </article>
        </div>
    </section>
</template>

<script setup>
import { onBeforeUnmount, reactive, ref, watch } from 'vue';
import { ElButton } from 'element-plus';
import { message } from '@/api/http.js';
import { defaultOcrLanguage, ocrLanguageOptions } from '@/utils/ocrLanguageOptions.js';
import { rasterImage } from '@/utils/ocrRaster.js';
import { ocrEngineLabels, serverOcrRecognizers, tesseractOcr } from '@/utils/workspaceOcr.js';

/** 测试使用工作台现有识别链路，文件与结果只在当前页面保存。@author WangYunL */
const props = defineProps({ defaultEngine: { type: String, required: true } });
const maxBytes = 10 * 1024 * 1024;
const sampleTypes = new Set(['image/png', 'image/jpeg', 'image/webp']);
const engine = ref(tesseractOcr);
const language = ref(defaultOcrLanguage);
const url = ref('');
const fileName = ref('');
const preview = ref(null);
const running = ref(false);
const notice = ref('');
const error = ref('');
const results = reactive(new Map());
let task;

function clearFeedback() {
    notice.value = '';
    error.value = '';
}

/** 识别结果按本次样图隔离，切换引擎仍可保留同一样图的历史结果。@author WangYunL */
function clearResults() {
    results.clear();
    clearFeedback();
}

function releaseImage() {
    if (url.value) URL.revokeObjectURL(url.value);
    url.value = '';
    fileName.value = '';
}

function chooseImage(event) {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file || running.value) return;
    clearResults();
    releaseImage();
    if (!sampleTypes.has(file.type) && (file.type || !/\.(png|jpe?g|webp)$/iu.test(file.name))) {
        error.value = '请选择 PNG、JPEG 或 WebP 图片。';
        return;
    }
    if (!file.size || file.size > maxBytes) {
        error.value = '请选择不超过 10 MiB 的有效图片。';
        return;
    }
    url.value = URL.createObjectURL(file);
    fileName.value = file.name;
}

function imageError() {
    releaseImage();
    clearResults();
    error.value = '无法读取这张样图，请重新选择。';
}

function cancel(report = true) {
    task?.abort();
    task = undefined;
    running.value = false;
    if (report) notice.value = '已取消试识别。';
}

/** 本地语言模型按需加载；远端识别沿用同源接口和保存后的参数。@author WangYunL */
async function recognize() {
    if (running.value || !url.value) return;
    clearFeedback();
    const selected = engine.value;
    const chosenLanguage = language.value;
    const local = selected === tesseractOcr;
    const key = local ? `${selected}/${chosenLanguage}` : selected;
    const label = local ? ocrEngineLabels[selected] + ' · ' + ocrLanguageOptions.find(item => item.value === chosenLanguage).label
        : ocrEngineLabels[selected];
    const current = new AbortController();
    task = current;
    const { signal } = current;
    const started = performance.now();
    running.value = true;
    notice.value = `正在准备 ${ocrEngineLabels[selected]} 试识别…`;
    let canvas;
    let worker;
    try {
        canvas = await rasterImage(preview.value, signal);
        const recognizeOnServer = serverOcrRecognizers[selected];
        if (!recognizeOnServer) {
            const { createLocalOcr } = await import('@/utils/localOcr.js');
            worker = await createLocalOcr(signal, ({ status, progress }) => {
                if (!signal.aborted && status === 'recognizing text') {
                    notice.value = `Tesseract 正在识别样图 · ${Math.round(progress * 100)}%`;
                }
            }, chosenLanguage);
        }
        notice.value = `${ocrEngineLabels[selected]} 正在识别样图…`;
        const result = recognizeOnServer ? await recognizeOnServer(canvas, signal) : await worker.recognize(canvas);
        signal.throwIfAborted();
        const seconds = ((performance.now() - started) / 1000).toFixed(1);
        results.set(key, { label, seconds, text: result });
        notice.value = `${label} ${result.trim() ? '识别完成' : '未识别到文字'}。`;
    } catch (failure) {
        if (!signal.aborted) {
            error.value = message(failure, '样图识别失败，请重试。');
            notice.value = '';
        }
    } finally {
        worker?.close();
        if (canvas) {
            canvas.width = 0;
            canvas.height = 0;
        }
        if (current === task) cancel(false);
    }
}

async function copyText(result, event) {
    const field = event.currentTarget.closest('article')?.querySelector('textarea');
    try {
        await navigator.clipboard.writeText(result.text);
        if (field?.isConnected) notice.value = `已复制 ${result.label} 识别文字。`;
    } catch {
        field?.focus();
        field?.select();
    }
}

watch(() => props.defaultEngine, value => {
    cancel(false);
    engine.value = Object.hasOwn(ocrEngineLabels, value) ? value : tesseractOcr;
}, { immediate: true });
watch([engine, language], clearFeedback);
onBeforeUnmount(() => { cancel(false); releaseImage(); });
</script>

<style scoped>
.ocr-sample { margin-top: 14px; }
.ocr-sample form, .ocr-sample__entry { display: grid; gap: 8px; }
.ocr-sample__controls { display: flex; flex-wrap: wrap; align-items: end; gap: 8px 14px; min-width: 0; padding: 0; border: 0; }
.ocr-sample__controls label { display: grid; gap: 5px; min-width: 0; }
.ocr-sample__controls :is(input, select), .ocr-sample textarea { max-width: 100%; padding: 6px; border: 1px solid var(--office-line); border-radius: 4px; color: inherit; background: var(--office-surface); }
.ocr-sample__result, .ocr-sample__comparison { margin-top: 10px; }
.ocr-sample__comparison { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 250px), 1fr)); gap: 10px; }
.ocr-sample__entry { min-width: 0; padding: 10px; border: 1px solid var(--office-line); border-radius: 6px; }
.ocr-sample__entry header { display: flex; justify-content: space-between; align-items: baseline; flex-wrap: wrap; gap: 4px 8px; }
.ocr-sample__entry small { color: var(--office-muted); }
.ocr-sample__entry button { justify-self: start; }
.ocr-sample__result img { display: block; max-width: 100%; max-height: 40vh; object-fit: contain; }
.ocr-sample__result figure { min-width: 0; margin: 0; overflow-wrap: anywhere; }
</style>
