<template>
    <ElDropdown trigger="click" :disabled="!original && !revised" @command="preview">
        <button type="button" class="button button--quiet" :disabled="!original && !revised">查看所选版本</button>
        <template #dropdown>
            <!-- 版本查看动作复用工作台预览图标。@author WangYunL -->
            <ElDropdownMenu>
                <ElDropdownItem v-if="original" command="original"><WorkspaceIcon name="eye" />查看原稿 · {{ versionLabel(original) }}</ElDropdownItem>
                <ElDropdownItem v-if="revised" command="revised"><WorkspaceIcon name="eye" />查看新版 · {{ versionLabel(revised) }}</ElDropdownItem>
            </ElDropdownMenu>
        </template>
    </ElDropdown>
    <ElDialog v-model="visible" :title="titles[fileType] || titles.docx"
        width="min(1060px, calc(100% - 24px))" top="4vh" append-to-body>
        <p v-if="selected" class="history-preview__title">{{ selected.label }}</p>
        <div class="history-preview__frame">
            <ComparisonDocumentViewer v-if="visible && configuration" :server="configuration.documentServerUrl"
                :config="configuration.config" label="文档版本预览" refresh-on-retry @refresh="load" @close="visible = false" />
            <div v-else class="history-preview__message" role="status">
                <p>{{ error || '正在加载版本快照…' }}</p>
                <ElButton v-if="error" @click="load">重试</ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { ElButton, ElDialog, ElDropdown, ElDropdownItem, ElDropdownMenu } from 'element-plus';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { message, request } from '@/api/http.js';
import ComparisonDocumentViewer from './ComparisonDocumentViewer.vue';

/** 通过选中快照的标识打开独立只读画布，关闭后回到原来浏览的时间线。@author WangYunL */
const props = defineProps({ original: Object, revised: Object, title: String, fileType: String });
const titles = { docx: '查看 Word 版本', xlsx: '查看 Excel 版本', pptx: '查看 PPT 版本' };
const visible = ref(false);
const selected = shallowRef(null);
const configuration = shallowRef(null);
const error = ref('');
let operation;

function versionLabel(option) {
    return option.version ? `版本 ${option.version}` : '当前打开的版本';
}

function preview(side) {
    const option = side === 'original' ? props.original : props.revised;
    if (!option) return;
    selected.value = { ...option, label: `${versionLabel(option)} · ${option.name || props.title}` };
    visible.value = true;
    void load();
}

async function load() {
    const snapshot = selected.value;
    if (!visible.value || !snapshot) return;
    operation?.abort();
    const current = new AbortController();
    operation = current;
    configuration.value = null;
    error.value = '';
    try {
        const data = await request('onlyoffice/config', {
            method: 'POST',
            json: { fileId: snapshot.fileId, revisionId: snapshot.digest, mode: 'view' },
            signal: current.signal
        });
        if (!current.signal.aborted) configuration.value = data;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '无法打开此版本，请重试。');
    } finally {
        if (operation === current) operation = undefined;
    }
}

function clear() {
    operation?.abort();
    operation = undefined;
    configuration.value = null;
}

watch(visible, (open) => { if (!open) clear(); }, { flush: 'sync' });
onBeforeUnmount(clear);
</script>

<style scoped>
.history-preview__title {
    margin: 0 0 10px;
    color: var(--office-ink);
    overflow-wrap: anywhere;
}
.history-preview__frame {
    height: min(72vh, 900px);
    min-height: 220px;
    display: grid;
    grid-template: minmax(0, 1fr) / minmax(0, 1fr);
    border: 1px solid var(--office-line);
}
.history-preview__message {
    display: grid;
    place-content: center;
    justify-items: center;
    gap: 8px;
    color: var(--office-muted);
}
</style>
