<template>
    <ElDialog v-model="visible" title="设置幻灯片放映显隐" class="document-dialog"
        width="min(640px, calc(100% - 24px))" append-to-body destroy-on-close @close="close">
        <div v-if="source" class="document-dialog__stack visibility-deck">
            <strong>{{ source.name }}</strong>
            <p role="status" class="form-help">已调整 {{ changes.size }} 张 · 标记为隐藏 {{ hiddenCount }} / {{ source.pages.length }} 张</p>
            <div class="visibility-deck__actions">
                <ElButton link :disabled="working || stale || !hiddenCount" @click="showAll">取消全部隐藏</ElButton>
                <ElButton link :disabled="working || stale || !changes.size" @click="resetChanges">重置调整</ElButton>
            </div>
            <ul aria-label="原始幻灯片显隐状态">
                <li v-for="page in source.pages" :key="page.number">
                    <label>
                        <input type="checkbox" :checked="hidden(page)" :disabled="working || stale"
                            :aria-label="`隐藏第 ${page.number} 张幻灯片`" @change="update(page, $event.target.checked)">
                        <span>第 {{ page.number }} 张 <strong v-if="page.title">{{ page.title }}</strong></span>
                        <small>{{ hidden(page) ? '隐藏' : '显示' }}</small>
                    </label>
                </li>
            </ul>
            <p class="form-help">勾选表示放映时隐藏。隐藏页的内容仍保存在 PPTX 中。</p>
            <p v-if="notice" role="status" class="form-help">{{ notice }}</p>
            <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="close">关闭</ElButton>
                <ElButton type="primary" :disabled="!changes.size || stale || working" :loading="working"
                    @click="download">下载放映显隐副本 PPTX</ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 草稿使用检查时的原始页列表和版本，只提交发生变化的显隐设置。@author WangYunL */
const visible = ref(false);
const source = shallowRef(null);
const changes = reactive(new Map());
const working = ref(false);
const stale = ref(false);
const error = ref('');
const notice = ref('');
let operation;
const hiddenCount = computed(() => source.value?.pages.filter(hidden).length ?? 0);

function hidden(page) {
    return changes.get(page.number) ?? page.hidden;
}

function update(page, value) {
    if (value === page.hidden) changes.delete(page.number);
    else changes.set(page.number, value);
    notice.value = '';
    error.value = '';
}

function showAll() {
    for (const page of source.value.pages) update(page, false);
}

function resetChanges() {
    changes.clear();
    notice.value = '';
    error.value = '';
}

function show(file, revision, pages) {
    close();
    source.value = { id: file.id, name: file.name, revision, pages: [...pages] };
    resetChanges();
    stale.value = false;
    visible.value = true;
}

function close() {
    operation?.abort();
    visible.value = false;
    working.value = false;
}

async function download() {
    if (!source.value || !changes.size || stale.value || working.value) return;
    const current = new AbortController();
    operation = current;
    working.value = true;
    notice.value = '';
    error.value = '';
    try {
        const selection = [...changes].map(([page, value]) => ({ page, hidden: value }));
        await downloadAttachment('onlyoffice/conversion/' + encode(source.value.id) + '/presentation-visibility-copy',
            'PPTX-放映显隐副本.pptx', current.signal, { method: 'POST', json: { revision: source.value.revision, changes: selection } });
        if (!current.signal.aborted) notice.value = '放映显隐副本已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法生成放映显隐副本');
        }
    } finally {
        if (!current.signal.aborted) working.value = false;
    }
}

onBeforeUnmount(close);
defineExpose({ show, close });
</script>

<style scoped>
.visibility-deck p { margin: 0; }
.visibility-deck ul { max-height: 46dvh; overflow: auto; list-style: none; margin: 0; padding: 0; }
.visibility-deck li { border-bottom: 1px solid var(--office-line); padding: 7px 0; }
.visibility-deck label { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; align-items: baseline; gap: 8px; }
.visibility-deck strong { overflow-wrap: anywhere; }
.visibility-deck small { color: var(--office-muted); }
.visibility-deck__actions { display: flex; flex-wrap: wrap; gap: 8px; }
.visibility-deck__actions :deep(.el-button) { margin: 0; }
</style>
