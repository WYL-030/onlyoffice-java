<template>
    <ElDialog v-model="visible" :title="title" width="min(1080px, calc(100% - 24px))"
        top="4vh" append-to-body destroy-on-close class="document-dialog">
        <div class="selection-preview__toolbar" role="group" aria-label="选择要核对的文档">
            <ElButton v-for="entry in sides" :key="entry.key" :disabled="!files[entry.key]"
                :aria-pressed="side === entry.key" :type="side === entry.key ? 'primary' : 'default'"
                @click="switchSide(entry.key)">查看{{ entry.label }}</ElButton>
            <strong v-if="file" dir="auto">{{ file.name }}</strong>
        </div>
        <div class="selection-preview__canvas" :class="{ 'selection-preview__canvas--pdf': pdfUrl }">
            <PortablePdfPreview v-if="visible && pdfUrl" :key="pdfUrl" :url="pdfUrl" />
            <ComparisonDocumentViewer v-else-if="session" :key="session.config.document.key"
                :server="session.documentServerUrl" :config="session.config"
                :label="sideLabel + '只读预览'" refresh-on-retry @refresh="load" @close="visible = false" />
            <div v-else class="selection-preview__status">
                <p :role="error ? 'alert' : 'status'">{{ error || '正在打开只读文档…' }}</p>
                <ElButton v-if="error" @click="load">重试</ElButton>
            </div>
        </div>
        <template #footer>
            <ElButton @click="visible = false">返回选稿</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { apiUrl, encode, message, request } from '@/api/http.js';
import ComparisonDocumentViewer from '@/components/editor/ComparisonDocumentViewer.vue';

/** 用现有签名查看配置核对当前稿或归档稿，预览窗口独立于正式比较会话。@author WangYunL */
const props = defineProps({ fileType: { type: String, default: 'docx' } });
const formatNames = { docx: 'Word', xlsx: 'Excel', pptx: 'PPTX', pdf: 'PDF' };
const title = computed(() => formatNames[props.fileType] ? `核对 ${formatNames[props.fileType]} 选稿` : '核对选稿');
const PortablePdfPreview = defineAsyncComponent(() => import('./PortablePdfPreview.vue'));
const sides = [{ key: 'original', label: '原稿' }, { key: 'revised', label: '新版' }];
const visible = ref(false);
const side = ref('original');
const files = shallowRef({});
const session = shallowRef(null);
const error = ref('');
const file = computed(() => files.value[side.value]);
const pdfUrl = computed(() => file.value?.fileType === 'pdf'
    ? apiUrl(`documents/${encode(file.value.id)}/quick-preview`) : '');
const sideLabel = computed(() => sides.find(entry => entry.key === side.value)?.label);
let pending;

function clear() {
    pending?.abort();
    pending = undefined;
    session.value = null;
}

async function load() {
    clear();
    error.value = '';
    // PDF 沿用文件库的只读原件预览，Office 文件仍申请签名配置。@author WangYunL
    if (!visible.value || !file.value || pdfUrl.value) return;
    const current = new AbortController();
    pending = current;
    try {
        const result = await request('onlyoffice/config', {
            method: 'POST', json: { fileId: file.value.id, revisionId: file.value.revisionId, mode: 'view' }, signal: current.signal
        });
        if (pending !== current) return;
        if (result?.config?.editorConfig?.mode !== 'view' || !result.documentServerUrl || !result.config.document?.key) {
            throw new Error('未取得有效的只读预览配置。');
        }
        session.value = result;
    } catch (failure) {
        if (pending === current) error.value = message(failure, '暂时无法打开只读预览，请重试。');
    } finally {
        if (pending === current) pending = undefined;
    }
}

function switchSide(key) {
    if (key === side.value || !files.value[key]) return;
    side.value = key;
    void load();
}

function show(key, selected) {
    if (!selected[key]) return;
    files.value = { ...selected };
    side.value = key;
    visible.value = true;
    void load();
}

watch(visible, opened => { if (!opened) clear(); }, { flush: 'sync' });
onBeforeUnmount(clear);
defineExpose({ show });
</script>

<style scoped>
/* 长名称可换行，文档原版式在独立画布内浏览。@author WangYunL */
.selection-preview__toolbar { display: flex; align-items: baseline; flex-wrap: wrap; gap: 7px; margin-bottom: 8px; }
.selection-preview__toolbar strong { min-width: 0; flex: 1 1 190px; overflow-wrap: anywhere; }
.selection-preview__canvas { height: 62dvh; display: grid; grid-template: minmax(0, 1fr) / minmax(0, 1fr); }
.selection-preview__canvas--pdf { display: block; overflow: auto; }
.selection-preview__status { place-self: center; text-align: center; }
</style>
