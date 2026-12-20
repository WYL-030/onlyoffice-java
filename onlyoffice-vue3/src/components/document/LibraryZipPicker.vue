<template>
    <section class="zip-picker" aria-label="ZIP 文件预览" :aria-busy="working">
        <p class="form-help">导入位置 · {{ target?.path || '共享文件夹根目录' }}</p>
        <input id="zip-input" ref="input" type="file" accept=".zip,application/zip" class="document-upload-form__input"
            :disabled="working" @change="changeFile">
        <label v-if="!archive" for="zip-input" class="document-upload-form__drop" @dragover.prevent @drop.prevent="dropFile">
            <span class="document-upload-form__icon"><WorkspaceIcon name="upload" /></span>
            <span class="document-upload-form__name">点击选择或拖入 ZIP 压缩包</span>
            <small>在本机预览，仅上传勾选的文件</small>
        </label>
        <div v-else class="zip-picker__source">
            <strong>{{ archive.name }}</strong>
            <small>{{ formatSize(archive.size) }}</small>
            <ElButton link type="primary" :disabled="working" @click="input.click()">更换压缩包</ElButton>
        </div>
        <template v-if="rows.length">
            <label class="zip-picker__root">
                <span>导入文件夹名</span>
                <ElInput v-model="root" aria-label="导入文件夹名" :disabled="working" placeholder="输入目标文件夹名" />
            </label>
            <div class="zip-picker__tools">
                <ElInput v-model="query" clearable aria-label="搜索压缩包路径" :disabled="working" placeholder="搜索文件名或路径" />
                <ElButton link type="primary" :disabled="working || !canAppend" @click="appendMatches">勾选匹配项</ElButton>
                <ElButton link :disabled="working || !selected.size" @click="clearSelection">清空勾选</ElButton>
            </div>
            <div class="zip-picker__summary" role="status">
                <span>共 {{ rows.length }} 个文件 · {{ skipped }} 个不可选</span>
                <strong>已选 {{ selected.size }} 个 · {{ formatSize(total) }}</strong>
            </div>
            <ul v-if="filtered.length" ref="fileList" class="zip-picker__list" aria-label="压缩包文件">
                <li v-for="row in visibleRows" :key="row.entry.path">
                    <label :class="{ 'is-skipped': row.reason }">
                        <input v-model="selected" type="checkbox" :value="row.entry.path" :aria-label="row.entry.path"
                            :disabled="working || Boolean(row.reason)" @change="error = ''">
                        <span>{{ row.entry.path }}</span>
                        <small>{{ row.reason || (row.manifest ? '校验清单' : formatSize(row.entry.size)) }}</small>
                    </label>
                </li>
            </ul>
            <p v-else class="form-help">没有匹配的文件。清除搜索条件可查看全部内容。</p>
            <ElPagination v-if="filtered.length > pageSize" v-model:current-page="page" size="small" :pager-count="5"
                layout="prev, pager, next" :page-size="pageSize" :total="filtered.length" />
        </template>
        <p v-if="working" role="status" class="form-help">{{ progress }}</p>
        <p v-else-if="error || selectionError" class="document-dialog__error" role="alert">{{ error || selectionError }}</p>
        <p v-else-if="rows.length && !selectableCount" class="form-help">没有可导入的文件，请查看列表中的原因。</p>
        <p v-else-if="selectableCount > zipSelectionLimit && !chosen.length" class="form-help">压缩包内可选文件超过 200 个，请按路径搜索并分批勾选，每批最多 200 个。</p>
        <p v-else-if="rows.length" class="form-help">
            预览显示原路径。保留子目录，同名文件夹会复用，同名文件将另存。仅在下一步确认上传后写入文件库。
        </p>
        <p v-else class="form-help">支持不加密的 ZIP，压缩包和所选文件解压后合计各不超过 200 MB，单个文件不超过 100 MB，每批最多 200 个文件。</p>
        <div class="document-dialog__footer">
            <ElButton v-if="working" @click="stop">停止处理</ElButton>
            <ElButton v-else @click="emit('cancel')">取消</ElButton>
            <ElButton type="primary" :loading="working" :disabled="!chosen.length || Boolean(selectionError)" @click="prepare">
                校验并加入上传队列
            </ElButton>
        </div>
    </section>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElInput, ElPagination } from 'element-plus';
import { formatSize } from '@/utils/format.js';
import { readLibraryZip, extractLibraryZipFile } from '@/utils/libraryZipReader.js';
import { planLibraryZip, zipSelectionError, zipSelectionLimit } from '@/utils/libraryZipPlan.js';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';

/** 仅在本机读取 ZIP，所有选中成员通过校验后交给共享目录上传队列。@author WangYunL 2026-12-19 */
const props = defineProps({ target: { type: Object, default: null } });
const emit = defineEmits(['prepared', 'cancel']);
const archive = shallowRef(null);
const input = ref(null);
const root = ref('');
const rows = shallowRef([]);
const selected = ref(new Set());
const query = ref('');
const page = ref(1);
const fileList = ref(null);
const pageSize = 30;
const progress = ref('');
const error = ref('');
const working = computed(() => Boolean(progress.value));
const skipped = computed(() => rows.value.filter(row => row.reason).length);
const selectableCount = computed(() => rows.value.length - skipped.value);
const chosen = computed(() => rows.value.filter(row => !row.reason && selected.value.has(row.entry.path)));
const total = computed(() => chosen.value.reduce((sum, row) => sum + row.entry.size, 0));
const selectionError = computed(() => rows.value.length ? zipSelectionError(root.value, chosen.value) : '');
const filtered = computed(() => {
    const text = query.value.trim().toLowerCase();
    return text ? rows.value.filter(row => row.entry.path.toLowerCase().includes(text)) : rows.value;
});
const canAppend = computed(() => filtered.value.some(row => !row.reason && !selected.value.has(row.entry.path)));
const visibleRows = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize));
let operation;
watch(query, () => { page.value = 1; });
// 翻页或过滤后从本页第一项开始核对。@author WangYunL 2026-12-19
watch([page, query], () => { if (fileList.value) fileList.value.scrollTop = 0; });
watch(root, () => { error.value = ''; });

/**
 * 停止本机处理，保留已完成的目录预览和勾选供重新校验。
 * @returns {void} 取消未完成的读取或提取任务。
 * @author WangYunL 2026-12-19
 */
function stop() {
    operation?.abort();
    operation = undefined;
    progress.value = '';
}

/**
 * 一次勾选当前检索命中的全部可用文件，保留其他页的选择。
 * @returns {void} 更新勾选集合，超限时由校验提示用户调整。
 * @author WangYunL 2026-12-19
 */
function appendMatches() {
    for (const row of filtered.value) {
        if (!row.reason) selected.value.add(row.entry.path);
    }
    error.value = '';
}

/**
 * 清空全部已选路径，保留检索条件和浏览位置。
 * @returns {void} 清空勾选及上一次校验错误。
 * @author WangYunL 2026-12-19
 */
function clearSelection() {
    selected.value = new Set();
    error.value = '';
}

/**
 * 同步核对清单里主动移出的文件，返回上一步后不重新勾选。
 * @param {string} path 压缩包内的原始相对路径。
 * @returns {void} 移除相应的本机勾选。
 * @author WangYunL 2026-12-19
 */
function deselect(path) {
    selected.value.delete(path);
}

/**
 * 读取本机目录，排除系统文件及不支持的文件。超出单批数量时让用户自行选择。
 * @param {File[]} files 文件选择器或拖放区提供的文件。
 * @returns {Promise<void>} 展示压缩包清单和默认导入路径，不访问上传接口。
 * @author WangYunL 2026-12-19
 */
async function inspect(files) {
    if (working.value || !files.length) return;
    rows.value = [];
    archive.value = null;
    query.value = '';
    page.value = 1;
    clearSelection();
    if (files.length !== 1 || !/\.zip$/iu.test(files[0].name)) {
        error.value = '请一次选择一个 ZIP 压缩包。';
        return;
    }
    const task = new AbortController();
    operation = task;
    progress.value = '正在读取压缩包目录…';
    try {
        const [file] = files;
        const entries = await readLibraryZip(file, task.signal);
        if (task.signal.aborted) return;
        if (!entries.length) throw new Error('压缩包没有文件，空目录不会导入。');
        const plan = planLibraryZip(file.name, entries, props.target?.depth ?? 0);
        archive.value = file;
        root.value = plan.root;
        rows.value = plan.rows;
        const defaults = plan.rows.filter(row => !row.reason && !row.manifest);
        if (defaults.length <= zipSelectionLimit) selected.value = new Set(defaults.map(row => row.entry.path));
    } catch (failure) {
        if (!task.signal.aborted) error.value = failure.message || '无法读取压缩包目录。';
    } finally {
        if (operation === task) stop();
    }
}

/**
 * 处理系统文件选择结果，重置输入以便再次选择同一文件。
 * @param {Event} event 文件选择事件。
 * @returns {void} 发起本机预览。
 * @author WangYunL 2026-12-19
 */
function changeFile(event) {
    void inspect([...event.target.files]);
    event.target.value = '';
}

/**
 * 处理拖入的本地文件。
 * @param {DragEvent} event 拖放事件。
 * @returns {void} 发起与选择器相同的预览流程。
 * @author WangYunL 2026-12-19
 */
function dropFile(event) {
    void inspect([...event.dataTransfer.files]);
}

/**
 * 仅解出本批勾选的文件。全部校验成功前保留在本地，取消或错误时不提交部分结果。
 * @returns {Promise<void>} 交出文件与可确认的目标路径，失败则保留选择。
 * @author WangYunL 2026-12-19
 */
async function prepare() {
    if (working.value || !chosen.value.length || selectionError.value) return;
    const task = new AbortController();
    operation = task;
    error.value = '';
    const items = [];
    const batch = chosen.value;
    let path = '';
    try {
        for (const row of batch) {
            path = row.entry.path;
            progress.value = '正在校验 ' + (items.length + 1) + ' / ' + batch.length + ' · ' + path;
            const file = await extractLibraryZipFile(archive.value, row.entry, task.signal);
            if (task.signal.aborted) return;
            const parts = [root.value, ...row.folders];
            items.push({ file, parts, sourcePath: path, key: [...parts, file.name].join('/') });
        }
        emit('prepared', items);
    } catch (failure) {
        if (!task.signal.aborted) {
            const reason = failure.message || '文件校验失败，请取消勾选或更换压缩包。';
            error.value = reason.includes(path) ? reason : path + ' · ' + reason;
        }
    } finally {
        if (operation === task) stop();
    }
}

onBeforeUnmount(stop);
defineExpose({ inspect, deselect });
</script>

<style scoped>
/* 长路径和校验原因分别换行，勾选与合计在窄屏保持可见。@author WangYunL 2026-12-19 */
.zip-picker { display: grid; grid-template-columns: minmax(0, 1fr); gap: 12px; overflow-wrap: anywhere; }
.zip-picker :is(p, ul) { margin: 0; }
.zip-picker :is(small, .is-skipped) { color: var(--office-muted); }
.zip-picker__source, .zip-picker__summary, .zip-picker__tools, .zip-picker__root { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; }
.zip-picker__source strong, .zip-picker__tools .el-input, .zip-picker__root .el-input { flex: 1 1 154px; min-width: 0; }
.zip-picker__tools :deep(.el-button) { margin: 0; }
.zip-picker__summary { font-size: 13px; justify-content: space-between; }
.zip-picker__list { border: 1px solid var(--office-line); border-radius: 8px; list-style: none; padding: 0; max-height: min(31dvh, 300px); overflow: auto; }
.zip-picker__list li + li { border-top: 1px solid var(--office-line); }
.zip-picker__list label { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; gap: 8px; align-items: center; padding: 9px 10px; cursor: pointer; }
.zip-picker__list label:not(.is-skipped):hover { background: var(--office-table-head); }
.zip-picker__list .is-skipped { cursor: default; }
.zip-picker__list input { margin: 0; accent-color: var(--office-accent); }
.zip-picker__list small { max-width: 138px; }
.zip-picker :deep(.el-pagination) { justify-content: flex-end; flex-wrap: wrap; }
@media (max-width: 500px) {
    .zip-picker__list label { grid-template-columns: auto minmax(0, 1fr); gap: 3px 8px; }
    .zip-picker__list small { grid-column: 2; max-width: none; }
}
</style>
