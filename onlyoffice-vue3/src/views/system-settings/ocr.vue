<template>
    <section class="workspace-content ocr-workspace" aria-labelledby="system-settings-title">
        <WorkspacePageHeader heading-id="system-settings-title" title="OCR 配置" icon="scan">
            <ElButton :disabled="Boolean(busy)" @click="load"><WorkspaceIcon name="refresh" />刷新</ElButton>
        </WorkspacePageHeader>
        <div class="ocr-workspace__grid">
            <form class="workspace-panel ocr-settings" aria-labelledby="ocr-setting-title" :aria-busy="Boolean(busy)" @submit.prevent="save">
                <div class="workspace-list-heading"><h2 id="ocr-setting-title">文字识别引擎</h2></div>
                <p v-if="settings">当前引擎 <strong>{{ ocrEngineLabels[settings.engine] }}</strong></p>
                <p v-else-if="busy === 'load'" role="status">正在读取系统设置…</p>
                <fieldset v-if="settings" class="ocr-settings__choices" :disabled="!settings.editable || Boolean(busy)">
                    <legend>选择全工作台的 OCR 引擎</legend>
                    <label v-for="option in options" :key="option.engine" class="ocr-settings__choice">
                        <input v-model="selected" type="radio" name="ocr-engine" :value="option.engine" />
                        <span><strong>{{ ocrEngineLabels[option.engine] }}</strong><small>{{ option.description }}</small></span>
                    </label>
                </fieldset>
                <p v-if="settings?.editable" class="form-help">默认引擎用于下一次图片、PDF 识别及可搜索 PDF 生成。</p>
                <div v-if="settings?.editable" class="ocr-settings__actions">
                    <ElButton native-type="submit" type="primary" class="workspace-action" :loading="busy === 'save'"
                        :disabled="Boolean(busy) || selected === settings.engine"><WorkspaceIcon v-if="busy !== 'save'" name="save" />保存默认引擎</ElButton>
                </div>
            </form>
            <form v-if="settings?.editable && draft" class="workspace-panel ocr-settings"
                aria-labelledby="ocr-connection-title" :aria-busy="Boolean(busy)" @submit.prevent="saveConnection">
                <div class="workspace-list-heading"><h2 id="ocr-connection-title">服务连接</h2></div>
                <fieldset class="ocr-settings__choices" :disabled="Boolean(busy)">
                    <legend>OCR 服务参数</legend>
                    <label class="ocr-settings__field">服务
                        <select v-model="service" @change="loadDraft">
                            <option v-for="option in services" :key="option.engine" :value="option.engine">
                                {{ ocrEngineLabels[option.engine] }}
                            </option>
                        </select>
                    </label>
                    <label class="ocr-settings__field">服务地址
                        <input v-model.trim="draft.address" type="url" required maxlength="1024" />
                    </label>
                    <label v-if="service === xiaomiOcr" class="ocr-settings__field">模型
                        <input v-model.trim="draft.model" required maxlength="200" />
                    </label>
                    <label class="ocr-settings__field">识别超时（秒）
                        <input v-model.number="draft.timeoutSeconds" type="number" required min="1" max="600" step="1" />
                    </label>
                    <p class="form-help">当前来源 {{ savedConnection.overridden ? '系统设置' : '部署默认值' }}</p>
                </fieldset>
                <p class="form-help">连接参数保存后对后续识别请求生效。新服务地址需在部署中允许。</p>
                <div class="ocr-settings__actions">
                    <ElButton native-type="submit" type="primary" class="workspace-action" :loading="busy === 'save-connection'"
                        :disabled="Boolean(busy) || !dirty || !validDraft"><WorkspaceIcon v-if="busy !== 'save-connection'" name="save" />保存连接</ElButton>
                    <ElButton native-type="button" class="workspace-action" :loading="busy === 'check'"
                        :disabled="Boolean(busy) || !validDraft" @click="check"><WorkspaceIcon v-if="busy !== 'check'" name="link" />测试连接</ElButton>
                    <ElButton native-type="button" class="workspace-action" :loading="busy === 'reset'"
                        :disabled="Boolean(busy) || !savedConnection.overridden" @click="restore"><WorkspaceIcon v-if="busy !== 'reset'" name="undo" />恢复部署默认值</ElButton>
                </div>
            </form>
        </div>
        <p v-if="error" class="ocr-workspace__feedback document-dialog__error" role="alert">{{ error }}</p>
        <p v-if="notice" class="ocr-workspace__feedback" role="status">{{ notice }}</p>
        <OcrSamplePanel v-if="settings?.editable" :default-engine="settings.engine" />
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { ElButton } from 'element-plus';
import { message } from '@/api/http.js';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import WorkspacePageHeader from '@/components/layout/WorkspacePageHeader.vue';
import OcrSamplePanel from '@/components/document/OcrSamplePanel.vue';
import '@/assets/styles/documents.css';
import {
    checkMineruOcr, checkPaddleOcr, checkXiaomiOcr, loadOcrSettings, mineruOcr, ocrEngineLabels,
    paddleOcr, resetOcrConnection, saveOcrConnection, saveOcrSettings, tesseractOcr, xiaomiOcr
} from '@/utils/workspaceOcr.js';

defineOptions({ name: 'WorkspaceOcrSettings' });

/** 保存后端系统设置，远端引擎可分别检查对应服务。@author WangYunL */
const options = [
    { engine: tesseractOcr, description: '使用浏览器中的中英文模型完成识别。' },
    {
        engine: xiaomiOcr, description: '调用部署的 Ollama 识别扫描件和表格。',
        check: checkXiaomiOcr, available: '已连接 Ollama，并找到配置的小米 OCR 模型。'
    },
    {
        engine: mineruOcr, description: '调用自建 MinerU，提取扫描页的正文和表格。',
        check: checkMineruOcr, available: '已连接 MinerU，服务已开放 Basic 档位。'
    },
    {
        engine: paddleOcr, description: '整页识别文字和行框，可用于生成可搜索 PDF。',
        check: checkPaddleOcr, available: '已连接 PaddleOCR 服务。'
    }
];
const settings = ref(null);
const selected = ref('');
const services = options.filter(option => option.check);
const service = ref(xiaomiOcr);
const draft = ref(null);
const savedConnection = computed(() => settings.value?.connections?.[service.value]);
const dirty = computed(() => Object.keys(draft.value || {}).some(key => draft.value[key] !== savedConnection.value?.[key]));
const validDraft = computed(() => {
    const value = draft.value;
    return Boolean(value?.address && (service.value !== xiaomiOcr || value.model) &&
        Number.isInteger(value.timeoutSeconds) && value.timeoutSeconds >= 1 && value.timeoutSeconds <= 600);
});
const busy = ref('');
const error = ref('');
const notice = ref('');
const controller = new AbortController();

async function run(action, work, fallback) {
    if (busy.value) return;
    busy.value = action;
    error.value = '';
    notice.value = '';
    try {
        await work(controller.signal);
    } catch (failure) {
        if (!controller.signal.aborted) error.value = message(failure, fallback);
    } finally {
        busy.value = '';
    }
}

function load() {
    return run('load', async signal => {
        settings.value = await loadOcrSettings(signal);
        selected.value = settings.value.engine;
        service.value = settings.value.connections?.[selected.value] ? selected.value : xiaomiOcr;
        loadDraft();
    }, '无法读取 OCR 设置，请重试。');
}

function save() {
    if (!settings.value?.editable || selected.value === settings.value.engine) return;
    return run('save', async signal => {
        settings.value = await saveOcrSettings(selected.value, signal);
        selected.value = settings.value.engine;
        notice.value = `已切换到 ${ocrEngineLabels[selected.value]}。`;
    }, '无法保存 OCR 设置，请重试。');
}

/** 默认引擎和服务草稿独立编辑，切换服务时读取该项已保存的参数。@author WangYunL */
function loadDraft() {
    error.value = '';
    notice.value = '';
    const saved = savedConnection.value;
    if (!saved) {
        draft.value = null;
        return;
    }
    draft.value = { address: saved.address, timeoutSeconds: saved.timeoutSeconds };
    if (service.value === xiaomiOcr) draft.value.model = saved.model;
}

function check() {
    const option = services.find(item => item.engine === service.value);
    if (!validDraft.value || !option) return;
    return run('check', async signal => {
        await option.check(signal, draft.value);
        notice.value = option.available;
    }, `无法检查 ${ocrEngineLabels[option.engine]}，请确认服务已启动。`);
}

function saveConnection() {
    if (!dirty.value || !validDraft.value) return;
    return run('save-connection', async signal => {
        settings.value = await saveOcrConnection(service.value, draft.value, signal);
        loadDraft();
        notice.value = `已保存 ${ocrEngineLabels[service.value]} 的连接设置。`;
    }, '无法保存 OCR 连接，请检查服务设置。');
}

function restore() {
    if (!savedConnection.value?.overridden) return;
    return run('reset', async signal => {
        settings.value = await resetOcrConnection(service.value, signal);
        loadDraft();
        notice.value = `已恢复 ${ocrEngineLabels[service.value]} 的部署默认值。`;
    }, '无法恢复 OCR 部署默认值，请重试。');
}

onMounted(load);
onBeforeUnmount(() => controller.abort());
</script>

<style scoped>
/* 引擎选择和服务连接按实际宽度分栏，选中的引擎用主题色标记。@author WangYunL */
.ocr-workspace__grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 360px), 1fr)); align-items: start; gap: 14px; }
.ocr-workspace__feedback { margin: 12px 0 0; }
.ocr-settings { display: grid; gap: 12px; max-width: 48rem; }
.ocr-settings h2, .ocr-settings p { margin: 0; }
.ocr-settings__choices { display: grid; gap: 10px; margin: 0; padding: 10px 14px 14px; min-width: 0; border: 1px solid var(--office-line); border-radius: 8px; }
.ocr-settings__choices legend { padding: 0 5px; }
.ocr-settings__choice {
    display: flex; gap: 9px; align-items: flex-start; padding: 7px 8px;
    border: 1px solid var(--office-line); border-radius: var(--office-control-radius);
}
.ocr-settings__choice:has(input:checked) { background: var(--office-accent-soft); border-color: var(--office-accent); }
.ocr-settings__choice input { margin-top: 3px; accent-color: var(--office-accent); }
.ocr-settings__choice small { display: block; color: var(--office-muted); }
.ocr-settings__field { display: grid; gap: 5px; }
.ocr-settings__field input, .ocr-settings__field select {
    width: 100%; min-width: 0; padding: 6px 8px; color: var(--office-ink);
    background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 4px;
}
.ocr-settings__actions { display: flex; flex-wrap: wrap; gap: 8px; }
.ocr-settings__actions :deep(.el-button + .el-button) { margin-left: 0; }
</style>
