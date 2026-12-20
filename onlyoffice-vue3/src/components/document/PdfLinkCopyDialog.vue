<template>
    <ElDialog v-model="visible" :title="profile.title" width="min(680px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="cancel">
        <p v-if="file" class="link-copy-source">{{ file.name }}</p>
        <p v-if="loading" role="status">{{ profile.loading }}</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <template v-if="pages">
            <p v-if="!pages.length" role="status">{{ profile.empty }}</p>
            <template v-else>
                <p class="form-help">{{ profile.help }}</p>
                <p v-if="!availablePages.length" class="form-help" role="status">此文档中的批注均保留为原标记。</p>
                <div class="link-copy-actions">
                    <ElButton :disabled="stale || downloading || selected.size === availablePages.length" @click="selectAll">选择全部</ElButton>
                    <ElButton :disabled="stale || downloading || !selected.size" @click="selected = new Set()">清空选择</ElButton>
                    <span role="status">已选 {{ selected.size }} / {{ availablePages.length }} 页 · {{ selectedCount }} {{ profile.unit }}</span>
                </div>
                <p v-if="missingRelated.length" class="form-help" role="status">
                    还需勾选关联页：{{ missingRelated.join('、') }}
                </p>
                <div class="link-copy-table" role="region" :aria-label="profile.title + '清单'" tabindex="0">
                    <table>
                        <thead><tr><th scope="col">来源页</th><th v-for="column in profile.columns" :key="column.key" scope="col">{{ column.label }}</th></tr></thead>
                        <tbody><tr v-for="entry in pages" :key="entry.page">
                            <th scope="row"><label>
                                <input type="checkbox" :checked="selected.has(entry.page)" :disabled="stale || downloading || !profile.count(entry)"
                                    @change="toggle(entry.page)">第 {{ entry.page }} 页
                            </label></th>
                            <td v-for="column in profile.columns" :key="column.key">
                                {{ column.key === 'related' ? entry.related.join('、') || '—' : entry[column.key] }}
                            </td>
                        </tr></tbody>
                    </table>
                </div>
            </template>
        </template>
        <p v-if="notice" role="status">{{ notice }}</p>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="error && !stale" :disabled="loading || downloading" @click="load">重新检查</ElButton>
            <ElButton type="primary" :loading="downloading" :disabled="stale || !selected.size || loading || downloading || !!missingRelated.length"
                @click="download">下载{{ profile.suffix }}</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 三种 PDF 副本共用按页选择，具体处理范围由每种检查结果决定。@author WangYunL */
const props = defineProps({ mode: { type: String, default: 'links' } });
const profiles = {
    flatten: {
        path: 'pdf-annotation-flatten', title: 'PDF 批注固定副本', suffix: '批注固定副本', unit: '个可固定标记',
        loading: '正在检查可固定的 PDF 批注…', empty: '没有可检查的页面标记。',
        help: '按物理页码选择。可固定的批注外观会写入页面，其余标记及评论保留。固定后的标记作为页面内容显示。',
        columns: [{ key: 'eligible', label: '可固定' }, { key: 'skipped', label: '保留原标记' }],
        count: entry => entry.eligible
    },
    cleanup: {
        path: 'pdf-review-cleanup', title: 'PDF 审阅批注清理副本', suffix: '审阅批注清理副本', unit: '项可清理批注或弹窗',
        loading: '正在检查 PDF 审阅批注…', empty: '没有可列出的审阅批注。',
        help: '按物理页码选择。清理范围包括便签、高亮、手绘和图章等审阅批注，相关回复与弹窗须随关联页一同处理。',
        columns: [{ key: 'eligible', label: '可清理' }, { key: 'retained', label: '保留原批注' }, { key: 'related', label: '须同选的页' }],
        count: entry => entry.eligible
    },
    links: {
        path: 'pdf-link-copy', title: '取消 PDF 外链副本', suffix: '取消外链副本', unit: '个外链',
        loading: '正在检查可取消的外链…', empty: '没有网址或外部 PDF 跳转链接。',
        help: '按物理页码选择。所选页的可点击网址和外部 PDF 跳转将从副本移除，正文、文档内跳转和其它批注保留。',
        columns: [{ key: 'web', label: '网址' }, { key: 'remote', label: '外部 PDF 跳转' }],
        count: entry => entry.web + entry.remote
    }
};
const profile = computed(() => profiles[props.mode]);
const visible = ref(false);
const file = shallowRef(null);
const pages = shallowRef(null);
const selected = ref(new Set());
const loading = ref(false);
const downloading = ref(false);
const error = ref('');
const notice = ref('');
const stale = ref(false);
const availablePages = computed(() => (pages.value || []).filter(entry => profile.value.count(entry) > 0));
const selectedCount = computed(() => availablePages.value.reduce((total, page) =>
    selected.value.has(page.page) ? total + profile.value.count(page) : total, 0));
const missingRelated = computed(() => [...new Set(availablePages.value.filter(entry => selected.value.has(entry.page))
    .flatMap(entry => entry.related ?? []).filter(page => !selected.value.has(page)))].sort((first, second) => first - second));
let operation;

function endpoint() {
    return profile.value.path + '/' + encode(file.value.id);
}

function cancel() {
    operation?.abort();
    operation = undefined;
    loading.value = false;
    downloading.value = false;
}

function show(source) {
    file.value = source;
    visible.value = true;
    void load();
}

async function load() {
    cancel();
    error.value = '';
    notice.value = '';
    stale.value = false;
    pages.value = null;
    selected.value = new Set();
    const current = new AbortController();
    operation = current;
    loading.value = true;
    try {
        const data = await request(endpoint() + '?sourceUpdatedAt=' + encode(file.value.updatedAt), { signal: current.signal });
        if (!current.signal.aborted) pages.value = data;
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法检查这份 PDF。');
        }
    } finally {
        if (operation === current) loading.value = false;
    }
}

function selectAll() {
    selected.value = new Set(availablePages.value.map(entry => entry.page));
}

function toggle(page) {
    if (!selected.value.delete(page)) selected.value.add(page);
}

async function download() {
    if (!selected.value.size || stale.value || downloading.value || missingRelated.value.length) return;
    error.value = '';
    notice.value = '';
    const current = new AbortController();
    operation = current;
    downloading.value = true;
    try {
        await downloadAttachment(endpoint(), 'PDF-' + profile.value.suffix + '.pdf', current.signal,
            { method: 'POST', json: { sourceUpdatedAt: file.value.updatedAt, pages: Array.from(selected.value) } });
        if (!current.signal.aborted) notice.value = profile.value.suffix + '已开始下载。';
    } catch (failure) {
        if (!current.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法下载' + profile.value.suffix + '。');
        }
    } finally {
        if (operation === current) downloading.value = false;
    }
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.link-copy-source { overflow-wrap: anywhere; }
.link-copy-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 8px; }
.link-copy-actions :deep(.el-button) { margin: 0; }
.link-copy-table { max-height: 42dvh; overflow: auto; border: 1px solid var(--office-line); border-radius: 8px; }
.link-copy-table table { width: 100%; border-collapse: separate; border-spacing: 0; }
.link-copy-table th, .link-copy-table td { padding: 7px 8px; text-align: start; border-bottom: 1px solid var(--office-line); }
.link-copy-table thead th { position: sticky; top: 0; background: var(--el-bg-color); }
</style>
