<template>
    <ElDialog v-model="visible" title="添加附件并下载 PDF 副本" class="document-dialog"
        width="min(620px, calc(100% - 24px))" append-to-body destroy-on-close @close="close">
        <div class="document-dialog__stack attachment-copy">
            <label>从文件库选择附件
                <ElSelect v-model="selectedIds" aria-label="从文件库选择附件" multiple filterable
                    :disabled="loading || saving || stale" :multiple-limit="10" popper-class="pdf-attachment-source-options"
                    placeholder="搜索文件名">
                    <ElOption v-for="file in sources" :key="file.id" :value="file.id" :label="file.name">
                        <span class="attachment-source-name">{{ file.name }}</span>
                        <small>{{ formatSize(file.size) }}</small>
                    </ElOption>
                </ElSelect>
            </label>
            <p v-if="loading" role="status">正在读取文件库…</p>
            <p v-else-if="!sources.length && !error" class="form-help">暂无可选的文件库附件。</p>
            <ul v-if="selected.length" aria-label="已选附件">
                <li v-for="file in selected" :key="file.id">
                    <strong>{{ file.name }}</strong>
                    <label>附件说明（可选）
                        <input :value="descriptions[file.id] || ''" :aria-label="file.name + '的说明'" maxlength="500"
                            :disabled="saving || stale" @input="descriptions[file.id] = $event.target.value">
                    </label>
                </li>
            </ul>
            <p v-if="selected.length" class="form-help" role="status">已选 {{ selected.length }} / 10 个 · {{ formatSize(bytes) }} / 32 MiB</p>
            <p v-if="tooLarge" role="alert" class="document-dialog__error">合计超过 32 MiB，请减少附件。</p>
            <p v-else class="form-help">保留原有附件。遇到同名附件时为新附件加编号。</p>
            <p v-if="notice" class="form-help" role="status">{{ notice }}</p>
            <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton @click="close">关闭</ElButton>
                <ElButton v-if="error && (!sources.length || stale)" :disabled="loading || saving" @click="load">重新读取文件</ElButton>
                <ElButton type="primary" :loading="saving" :disabled="!selected.length || loading || stale || tooLarge"
                    @click="download">下载带附件 PDF</ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElOption, ElSelect } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { formatSize } from '@/utils/format.js';

/** 附件以文件库中的保存版本为准，关闭预览时释放当前请求。@author WangYunL */
const props = defineProps({ copySource: { type: Object, required: true } });
const visible = ref(false);
const sources = shallowRef([]);
const selectedIds = ref([]);
const descriptions = ref({});
const loading = ref(false);
const saving = ref(false);
const stale = ref(false);
const error = ref('');
const notice = ref('');
const byId = computed(() => new Map(sources.value.map(item => [item.id, item])));
const selected = computed(() => selectedIds.value.map(id => byId.value.get(id)).filter(Boolean));
const bytes = computed(() => selected.value.reduce((sum, item) => sum + item.size, 0));
const tooLarge = computed(() => bytes.value > 32 * 1024 * 1024);
let source;
let task;

function endpoint() {
    return 'documents/' + encode(source.id) + '/pdf-attachment-copy';
}

function close() {
    task?.abort();
    loading.value = false;
    saving.value = false;
    visible.value = false;
}

function show() {
    source = { ...props.copySource };
    visible.value = true;
    void load();
}

async function load() {
    task?.abort();
    const current = new AbortController();
    task = current;
    loading.value = true;
    stale.value = false;
    error.value = '';
    notice.value = '';
    sources.value = [];
    selectedIds.value = [];
    descriptions.value = {};
    try {
        const files = await request(endpoint() + '/sources', { signal: current.signal });
        current.signal.throwIfAborted();
        sources.value = files;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法读取附件来源');
    } finally {
        if (!current.signal.aborted) loading.value = false;
    }
}

async function download() {
    if (saving.value || loading.value || stale.value || !selected.value.length || tooLarge.value) return;
    const current = new AbortController();
    task = current;
    saving.value = true;
    notice.value = '';
    error.value = '';
    try {
        const attachments = selected.value.map(({ id, updatedAt }) => ({ id, updatedAt, description: descriptions.value[id] || '' }));
        await downloadAttachment(endpoint(), '带附件副本.pdf', current.signal,
            { method: 'POST', json: { sourceUpdatedAt: source.updatedAt, attachments } });
        if (!current.signal.aborted) notice.value = '带附件的 PDF 已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法下载带附件的 PDF');
        }
    } finally {
        if (!current.signal.aborted) saving.value = false;
    }
}

onBeforeUnmount(close);
defineExpose({ show, close });
</script>

<style scoped>
.attachment-copy p { margin: 0; }
.attachment-copy ul { margin: 0; padding: 0; list-style: none; max-height: 35dvh; overflow: auto; }
.attachment-copy li { padding: 8px; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.attachment-copy label { display: grid; gap: 5px; }
.attachment-copy input { box-sizing: border-box; min-width: 0; padding: 5px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: inherit; }
/* 弹层中的长文件名在选项内完整换行。@author WangYunL */
:global(.pdf-attachment-source-options .el-select-dropdown__item) { height: auto; line-height: 1.4; padding-block: 6px; white-space: normal; }
:global(.pdf-attachment-source-options .attachment-source-name) { display: block; overflow-wrap: anywhere; }
</style>
