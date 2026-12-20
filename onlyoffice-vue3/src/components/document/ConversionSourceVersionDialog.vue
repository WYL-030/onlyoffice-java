<template>
    <ElDialog v-model="visible" title="选择转换源版本" class="document-dialog" width="min(610px, calc(100% - 24px))"
        append-to-body destroy-on-close @close="cancel">
        <div v-if="file" class="document-dialog__stack conversion-version">
            <strong>{{ file.name }}</strong>
            <p v-if="loading" role="status">正在读取当前保存稿与版本历史…</p>
            <fieldset v-else class="version-list" :disabled="saving || downloading">
                <legend>转换源版本</legend>
                <label :class="{ 'is-selected': !selectedKey }">
                    <input v-model="selectedKey" type="radio" :name="groupId" value="" @change="error = ''">
                    <span>执行时的当前稿<small>每个输出在开始转换时读取当时已保存的内容。</small></span>
                </label>
                <div v-if="choices.length" ref="optionsList" class="version-list__items">
                    <label v-for="choice in choices" :key="choice.key" :class="{ 'is-selected': selectedKey === choice.key }">
                        <input v-model="selectedKey" type="radio" :name="groupId" :value="choice.key" @change="error = ''">
                        <span>
                            {{ choice.caption || choice.label }}
                            <small v-if="choice.caption">{{ choice.label }}</small>
                        </span>
                    </label>
                </div>
            </fieldset>
            <template v-if="!loading && selected">
                <p class="form-help">SHA-256 · {{ selected.digest }}</p>
                <div>
                    <ElButton link type="primary" :disabled="loading || saving" :loading="downloading"
                        @click="downloadRevision">下载所选版本核对</ElButton>
                </div>
            </template>
            <p v-if="count" class="form-help">将一起切换同一来源、同一版本的 {{ count }} 个未完成项。</p>
            <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
        </div>
        <template #footer>
            <ElButton @click="visible = false">取消</ElButton>
            <ElButton v-if="loadFailed" :disabled="loading || saving || downloading" @click="load">重新读取</ElButton>
            <ElButton type="primary" :disabled="loading || saving || downloading || (Boolean(selectedKey) && !selected)"
                :loading="saving" @click="confirm">应用源版本</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, useId } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';
import { archivedDocumentVersionChoices } from '@/utils/documentRevisionChoices.js';
import { formatDate } from '@/utils/format.js';
import { conversionRevisionLabel } from '@/utils/conversionQueuePlan.js';

/** 转换源版本选择器，兼顾当前保存稿与历史版本。@author WangYunL 2026-12-19 */
const props = defineProps({ apply: { type: Function, required: true } });
const visible = ref(false);
const file = shallowRef(null);
const choices = shallowRef([]);
const groupId = useId();
const optionsList = ref(null);
const selectedKey = ref('');
const selected = computed(() => choices.value.find(choice => choice.key === selectedKey.value));
const count = ref(0);
const loading = ref(false);
const saving = ref(false);
const downloading = ref(false);
const loadFailed = ref(false);
const error = ref('');
let operation;

/**
 * 终止版本读取或应用操作，解除按钮的忙碌状态。
 * @returns {void} 无返回值。
 * @author WangYunL 2026-12-19
 */
function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    saving.value = false;
    downloading.value = false;
}

/**
 * 打开选择器，保留原有选版以便核对。
 * @param {object} source 文件库来源。
 * @param {object|null} revision 已选摘要引用，空值表示跟随现稿。
 * @param {number} affectedCount 同步切换的未完成项数，新增时为零。
 * @returns {void} 无返回值。
 * @author WangYunL 2026-12-19
 */
function show(source, revision, affectedCount = 0) {
    cancel();
    file.value = source;
    count.value = affectedCount;
    const key = revision ? revision.fileId + '/' + revision.digest : '';
    choices.value = revision ? [{ ...revision, key, label: conversionRevisionLabel(revision) }] : [];
    selectedKey.value = key;
    visible.value = true;
    void load();
}

/**
 * 读取版本记录和保存稿摘要，按文件标识与摘要合并相同的候选项。
 * @returns {Promise<void>} 更新版本列表或读取错误。
 * @author WangYunL 2026-12-19
 */
async function load() {
    cancel();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    loadFailed.value = false;
    error.value = '';
    const fileId = file.value.id;
    const base = 'documents/' + encode(fileId);
    try {
        const [history, checksum] = await Promise.all([
            request(base + '/versions', { signal: current.signal }),
            request(base + '/checksum', { signal: current.signal })
        ]);
        current.signal.throwIfAborted();
        // 队列使用记录时间，避免保存后仍显示会过期的“与现稿相同”。@author WangYunL 2026-12-19
        const archived = archivedDocumentVersionChoices(history.map(row => ({ ...row, currentContent: false })));
        const digest = checksum.sha256;
        const key = fileId + '/' + digest;
        const label = archived.find(item => item.key === key)?.label || `保存稿 · ${formatDate(checksum.sourceUpdatedAt)} · ${digest.slice(0, 12)}`;
        const options = [{ fileId, digest, key, label, caption: '固定当前保存稿' }, ...archived.filter(item => item.key !== key)];
        if (selected.value && !options.some(item => item.key === selectedKey.value)) options.push(selected.value);
        choices.value = options;
    } catch (failure) {
        if (!current.signal.aborted) {
            loadFailed.value = true;
            error.value = message(failure, '暂时无法读取源版本。');
        }
    } finally {
        if (operation === current) {
            loading.value = false;
            await nextTick();
            if (operation === current) optionsList.value?.querySelector('.is-selected')?.scrollIntoView({ block: 'nearest' });
        }
    }
}

/**
 * 下载候选项所指向的确切版本，让使用者在选版前核对原文。
 * @returns {Promise<void>} 触发下载或显示错误，队列在用户确认时更新。
 * @author WangYunL 2026-12-19
 */
async function downloadRevision() {
    if (loading.value || saving.value || downloading.value || !selected.value) return;
    const current = new AbortController();
    operation = current;
    downloading.value = true;
    error.value = '';
    const { fileId, digest } = selected.value;
    try {
        await downloadAttachment(`documents/${encode(fileId)}/versions/${encode(digest)}/download`, file.value.name, current.signal);
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法下载所选版本。');
    } finally {
        if (operation === current) downloading.value = false;
    }
}

/**
 * 提交当前选择，校验成功后关闭窗口。失败时保留选择和提示。
 * @returns {Promise<void>} 等待来源绑定完成。
 * @author WangYunL 2026-12-19
 */
async function confirm() {
    if (saving.value || loading.value || downloading.value || (selectedKey.value && !selected.value)) return;
    const current = new AbortController();
    operation = current;
    saving.value = true;
    error.value = '';
    const item = selected.value;
    const revision = item ? { fileId: item.fileId, digest: item.digest, label: item.label } : null;
    try {
        await props.apply(file.value.id, revision, current.signal);
        if (!current.signal.aborted) visible.value = false;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法使用该源版本。');
    } finally {
        if (operation === current) saving.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.conversion-version { min-width: 0; overflow-wrap: anywhere; }
.version-list { min-width: 0; margin: 0; padding: 0; border: 0; }
.version-list legend { margin-bottom: 6px; padding: 0; }
.version-list label { display: flex; gap: 8px; align-items: baseline; min-width: 0; padding: 8px 10px;
    border-radius: 6px; border: 1px solid transparent; cursor: pointer; }
.version-list label:hover { background: var(--office-table-head); }
.version-list label.is-selected { border-color: var(--office-accent); background: var(--office-accent-soft); }
.version-list input { flex: none; margin: 0; accent-color: var(--office-accent); }
.version-list span { min-width: 0; }
.version-list small { display: block; color: var(--office-muted); margin-top: 2px; font-size: 12px; }
.version-list__items { overflow: auto; max-height: min(31dvh, 320px); margin-top: 4px; }
.conversion-version p { margin: 0; }
</style>
