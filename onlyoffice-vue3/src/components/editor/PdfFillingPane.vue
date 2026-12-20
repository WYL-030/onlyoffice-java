<template>
    <section class="pdf-filling" aria-label="填写 PDF 表单">
        <header class="pdf-filling__tools">
            <ElButton :disabled="sending || draftPanel?.exitBlocked" @click="closeEditor">返回表单</ElButton>
            <h2>{{ file.name }}</h2>
            <template v-if="standard && !submitted && history.length">
                <ElButton :disabled="sending" @click="reuseDialog.show()">从我的提交带入</ElButton>
                <ElButton v-if="undoValues.size" link :disabled="sending" @click="undoReuse">撤销带入（{{ undoValues.size }}）</ElButton>
            </template>
            <a v-if="submitted" class="document-dialog__link" :href="downloadUrl">下载已填写 PDF</a>
            <ElButton v-if="submitted" :loading="Boolean(fixedDownloading)" @click="downloadFixed(formId)">下载固定版 PDF</ElButton>
        </header>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <p v-else role="status">{{ status }}</p>
        <p v-if="fixedError" class="document-dialog__error" role="alert">{{ fixedError }}</p>
        <PdfFormDraftPanel v-if="standard && !submitted" :key="formId" ref="draftPanel" :form-id="formId"
            :fields="fields" :values="values" :resume-draft="resumeDraft" :edited="Boolean(touched.size || undoValues.size)"
            :sending="sending" @restore="restoreDraft" @close="emit('close')" />
        <div v-if="standard" class="pdf-filling__standard">
            <PortablePdfPreview :url="previewUrl" />
            <form ref="fieldForm" class="pdf-filling__fields" @submit.prevent="submit">
                <div v-if="!submitted && requiredFields.length" class="pdf-filling__progress">
                    <span role="status">必填项已填 {{ requiredFields.length - missingFields.length }} / {{ requiredFields.length }}</span>
                    <ElButton v-if="missingFields.length" native-type="button" link type="primary" :disabled="sending"
                        @click="locateMissing">定位未填项</ElButton>
                </div>
                <label v-for="(field, index) in fields" :key="field.key" class="pdf-filling__field"
                    @input="edited(field.key)" @change="edited(field.key)">
                    <span>{{ field.label }} <small v-if="field.required">必填</small></span>
                    <input v-if="field.type === 'checkbox'" v-model="values[field.key]" type="checkbox"
                        :required="field.required" :disabled="sending || submitted">
                    <template v-else-if="field.editable">
                        <input v-model="values[field.key]" :list="'pdf-fill-options-' + index" :required="field.required" :disabled="sending || submitted">
                        <datalist :id="'pdf-fill-options-' + index">
                            <option v-for="option in field.options" :key="option.value" :value="option.value">{{ option.label }}</option>
                        </datalist>
                    </template>
                    <select v-else-if="field.type === 'choice'" v-model="values[field.key]" :multiple="field.multiple"
                        :required="field.required" :disabled="sending || submitted">
                        <option v-if="!field.multiple" value="">请选择</option>
                        <option v-for="option in field.options" :key="option.value" :value="option.value">{{ option.label }}</option>
                    </select>
                    <textarea v-else-if="field.multiline" v-model="values[field.key]" rows="3" :required="field.required"
                        :maxlength="field.maxLength > 0 ? field.maxLength : undefined" :disabled="sending || submitted"></textarea>
                    <input v-else v-model="values[field.key]" :required="field.required"
                        :maxlength="field.maxLength > 0 ? field.maxLength : undefined" :disabled="sending || submitted">
                </label>
                <ElButton v-if="!submitted" native-type="submit" type="primary" :loading="sending"
                    :disabled="draftPanel?.submitBlocked">提交表单</ElButton>
            </form>
        </div>
        <div v-else ref="host" class="pdf-filling__canvas" aria-label="ONLYOFFICE 表单填写器"></div>
        <PdfFormReuseDialog v-if="standard && !submitted && history.length" ref="reuseDialog" :source-id="file.id"
            :records="history" :fields="reuseFields" :values="values" :disabled="sending" @apply="applyReuse" />
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { ElButton } from 'element-plus';
import { apiUrl, encode, message, request } from '@/api/http.js';
import { loadDocsApi } from '@/utils/docsApiLoader.js';
import { usePdfFormFixedDownload } from '@/hooks/usePdfFormFixedDownload.js';
import PortablePdfPreview from '@/components/document/PortablePdfPreview.vue';
import PdfFormReuseDialog from './PdfFormReuseDialog.vue';
import PdfFormDraftPanel from './PdfFormDraftPanel.vue';

/** 通用表单支持个人草稿、历史值带入与独立提交。@author WangYunL @date 2026-12-19 */
const props = defineProps({
    file: { type: Object, required: true },
    submissions: { type: Array, default: () => [] },
    resumeDraft: Boolean
});
const emit = defineEmits(['close']);
const host = ref(null);
const status = ref('正在加载 PDF 表单…');
const error = ref('');
const submitted = ref(false);
const standard = ref(false);
const fields = ref([]);
const values = ref(Object.create(null));
const draftPanel = ref(null);
const fieldForm = ref(null);
// 必填项进度随手工修改、恢复草稿和撤销带入实时更新。@author WangYunL 2026-12-19
const requiredFields = computed(() => fields.value.filter(field => field.required));
const missingFields = computed(() => requiredFields.value.filter(field => {
    const value = values.value[field.key];
    if (field.type === 'checkbox') return value !== true;
    if (field.multiple) return !value?.length;
    return !value?.trim();
}));
const reuseDialog = ref(null);
const touched = reactive(new Set());
const undoValues = reactive(new Map());
const history = computed(() => props.submissions.filter(record => record.sourceId === props.file.id));
const reuseFields = computed(() => fields.value.map(field => ({ ...field, touched: touched.has(field.key) })));
const sending = ref(false);
const formId = ref('');
const { fixedDownloading, fixedError, downloadFixed } = usePdfFormFixedDownload();
const abort = new AbortController();
const downloadUrl = computed(() => apiUrl(`pdf-forms/${encode(formId.value)}/download`));
const previewUrl = computed(() => apiUrl(`pdf-forms/${encode(formId.value)}/preview`));
let editor;
let timer;
let interval = 2000;

/**
 * 通用表单交由草稿面板确认未保存修改，原生表单和已提交记录直接返回。
 * @returns {void} 请求确认或退出本次填写。
 * @author WangYunL 2026-12-19
 */
function closeEditor() {
    if (sending.value) return;
    if (draftPanel.value) draftPanel.value.requestClose();
    else emit('close');
}

/**
 * 按模板顺序定位首个空白必填项，避免使用字段名构造选择器。
 * @returns {void} 将焦点移到对应的输入框、下拉框或复选框。
 * @author WangYunL 2026-12-19
 */
function locateMissing() {
    const index = fields.value.indexOf(missingFields.value[0]);
    const label = fieldForm.value?.querySelectorAll('.pdf-filling__field')[index];
    label?.control?.focus();
}

/**
 * 保留手工输入的优先级，清除上次提交提示，撤销时跳过带入后又被编辑的字段。
 * @param {string} key 当前模板的完整字段键。
 * @returns {void} 更新编辑和撤销范围。
 * @author WangYunL 2026-12-19
 */
function edited(key) {
    error.value = '';
    touched.add(key);
    undoValues.delete(key);
}

/**
 * 将用户勾选的历史值写入本次草稿，仅保留最近一次带入前的值。
 * @param {Array<{key:string, value:string|boolean|string[]}>} selected 已确认且符合当前模板的历史字段。
 * @returns {void} 更新表单草稿以及本轮可撤销字段。
 * @author WangYunL 2026-12-19
 */
function applyReuse(selected) {
    if (sending.value || submitted.value || !selected.length) return;
    undoValues.clear();
    for (const { key, value } of selected) {
        const before = values.value[key];
        undoValues.set(key, Array.isArray(before) ? [...before] : before);
        values.value[key] = Array.isArray(value) ? [...value] : value;
    }
    error.value = '';
    status.value = `已带入 ${selected.length} 个字段，请核对后提交。`;
}

/**
 * 恢复上一次带入前的草稿内容，后续手工编辑保持原值。
 * @returns {void} 恢复可撤销的字段并结束本轮撤销。
 * @author WangYunL 2026-12-19
 */
function undoReuse() {
    if (sending.value || submitted.value || !undoValues.size) return;
    const count = undoValues.size;
    for (const [key, value] of undoValues) values.value[key] = value;
    undoValues.clear();
    status.value = `已撤销 ${count} 个字段的带入。`;
}

/**
 * 采用本人草稿时重置原输入关联的撤销范围，保留草稿中主动清空的字段。
 * @param {object} restored 已按本次模板核对并复制的草稿值。
 * @returns {void} 替换填写值，将与模板初始值不同的字段标记为已编辑。
 * @author WangYunL
 * @date 2026-12-19
 */
function restoreDraft(restored) {
    if (sending.value || submitted.value) return;
    undoValues.clear();
    touched.clear();
    for (const field of fields.value) {
        if (JSON.stringify(restored[field.key]) !== JSON.stringify(field.value)) touched.add(field.key);
    }
    values.value = restored;
    error.value = '';
    status.value = '请核对填写内容后提交。';
}

/**
 * 查询 ONLYOFFICE 原生填写器的提交状态，并在会话结束时停止轮询。
 * @returns {Promise<void>} 更新提交结果或显示会话异常。
 * @author WangYunL 2026-12-19
 */
async function poll() {
    if (abort.signal.aborted || submitted.value) return;
    try {
        const result = await request(`pdf-forms/${encode(formId.value)}/status`, { signal: abort.signal });
        if (abort.signal.aborted) return;
        if (result.status === 'SUBMITTED') {
            error.value = '';
            status.value = '已提交，可下载已填写 PDF。';
            submitted.value = true;
        } else if (result.status === 'FAILED') {
            error.value = '本次提交未能保存，可在表单里再次提交。';
        }
    } catch (failure) {
        if (abort.signal.aborted) return;
        if (failure.status === 404) {
            error.value = '填写会话已过期，请返回后重新打开。';
            return;
        }
    }
    if (!submitted.value) timer = window.setTimeout(poll, interval);
}

/**
 * 建立独立的模板快照，按表单类型加载工作台字段或原生填写器。
 * @returns {Promise<void>} 初始化当前表单并显示加载状态。
 * @author WangYunL 2026-12-19
 */
async function openEditor() {
    try {
        const launch = await request('pdf-forms/open', { method: 'POST', json: { fileId: props.file.id }, signal: abort.signal });
        if (abort.signal.aborted) return;
        formId.value = launch.key;
        if (!launch.nativeForm) {
            fields.value = launch.fields;
            values.value = Object.assign(Object.create(null), Object.fromEntries(launch.fields.map(field => [field.key, field.value])));
            standard.value = true;
            status.value = '请参照原页填写表单，未填完时可保存草稿。';
            return;
        }
        interval = Math.max(1000, Number(launch.statusPollIntervalMillis) || 2000);
        const api = await loadDocsApi(launch.documentServerUrl);
        if (abort.signal.aborted) return;
        const slot = document.createElement('div');
        slot.id = 'workspace-pdf-filling-editor';
        host.value.replaceChildren(slot);
        editor = new api.DocEditor(slot.id, { ...launch.config, events: {
            onDocumentReady() {
                if (abort.signal.aborted) return;
                status.value = '填写完成后，请在编辑器内提交表单。';
                void poll();
            },
            onError(event) {
                if (!abort.signal.aborted) error.value = event?.data?.errorDescription || 'PDF 表单暂时无法打开。';
            }
        } });
    } catch (failure) {
        if (!abort.signal.aborted) error.value = message(failure, '无法打开 PDF 表单。');
    }
}

/**
 * 将最终确认的通用 PDF 字段提交到本次填写快照，仅关联本地已恢复或已保存的草稿轮次。
 * @returns {Promise<void>} 成功后显示下载入口，失败时保留草稿。
 * @author WangYunL 2026-12-19
 */
async function submit() {
    if (sending.value || submitted.value || draftPanel.value?.submitBlocked) return;
    if (missingFields.value.length) {
        error.value = '请先补全必填项。';
        locateMissing();
        return;
    }
    sending.value = true;
    error.value = '';
    const revision = draftPanel.value?.activeRevision;
    const query = revision ? '?draftRevision=' + encode(revision) : '';
    try {
        await request(`pdf-forms/${encode(formId.value)}/submit` + query, { method: 'POST', json: values.value, signal: abort.signal });
        if (abort.signal.aborted) return;
        submitted.value = true;
        undoValues.clear();
        status.value = '已提交，可下载已填写 PDF。';
    } catch (failure) {
        if (abort.signal.aborted) return;
        if (revision && failure?.status === 409) draftPanel.value?.conflict();
        error.value = message(failure, '暂时无法提交表单。');
    } finally {
        sending.value = false;
    }
}

onMounted(openEditor);
onBeforeUnmount(() => {
    abort.abort();
    window.clearTimeout(timer);
    editor?.destroyEditor();
});
</script>

<style scoped>
/* 填写画布保留充足高度，状态和下载位于画布上方。@author WangYunL */
.pdf-filling { display: grid; gap: 9px; }
.pdf-filling__tools { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
.pdf-filling__tools h2 { margin: 0; font-size: 16px; overflow-wrap: anywhere; }
.pdf-filling p { margin: 0; }
.pdf-filling__canvas { min-height: 360px; height: 70dvh; }
.pdf-filling__standard { display: grid; grid-template-columns: minmax(0, 1fr) minmax(230px, 340px); gap: 13px; align-items: start; }
.pdf-filling__fields { display: grid; gap: 11px; padding: 12px; border: 1px solid var(--office-line); border-radius: 8px; }
.pdf-filling__progress { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 6px; padding-bottom: 8px; border-bottom: 1px solid var(--office-line); font-size: 14px; }
.pdf-filling__field { display: grid; gap: 4px; }
.pdf-filling__field small { color: var(--office-muted); }
.pdf-filling__field input:not([type='checkbox']), .pdf-filling__field textarea, .pdf-filling__field select { width: 100%; padding: 6px 8px; border: 1px solid var(--office-line); border-radius: 5px; color: var(--office-ink); background: var(--office-surface); font: inherit; }
@media (max-width: 790px) { .pdf-filling__standard { grid-template-columns: minmax(0, 1fr); } }
</style>
