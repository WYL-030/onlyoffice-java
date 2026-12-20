<template>
    <ElDialog v-model="visible" title="查找重复文件" width="min(760px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="cancel">
        <div class="document-dialog__stack">
            <div class="duplicate-scope">
                <label>检查范围
                    <select v-model="scope" :disabled="loading" aria-label="重复文件检查范围" @change="clearResult">
                        <option value="all">全部文件</option>
                        <option v-if="options.folderId" value="folder">当前目录 · {{ options.folderName }}</option>
                        <option v-if="options.fileIds.length >= 2" value="selected">已勾选文件（{{ options.fileIds.length }}）</option>
                    </select>
                </label>
                <label v-if="scope === 'folder' && options.folderId !== 'root'">
                    <input v-model="includeChildren" type="checkbox" :disabled="loading" @change="clearResult">包含子文件夹
                </label>
            </div>
            <p class="form-help">在指定范围内查找内容重复和同名异版的普通文件。</p>
            <p v-if="loading" class="form-help" role="status">正在检查文件内容…</p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <template v-if="result">
                <p class="form-help" role="status">{{ result.scopeLabel }} · 共 {{ result.total }} 份文件，大小相同的候选 {{ result.candidates }} 份，已核对 {{ result.checked }} 份。</p>
                <p v-if="result.skipped" class="form-help">有 {{ result.skipped }} 份候选因版本变化、读取失败或超出本次扫描容量而未完成检查。</p>
                <div class="duplicate-tabs" role="group" aria-label="检查结果">
                    <ElButton :aria-pressed="mode === 'duplicates'" @click="chooseMode('duplicates')">内容重复（{{ result.groups.length }}）</ElButton>
                    <ElButton :aria-pressed="mode === 'sameName'" @click="chooseMode('sameName')">同名异版（{{ result.sameNameGroups.length }}）</ElButton>
                    <ElButton :disabled="!groups.length" @click="exportCsv">导出当前清单 CSV</ElButton>
                </div>
                <p v-if="!groups.length" class="form-help">{{ mode === 'duplicates' ? '已检查的文件中未发现重复。' : '未发现已确认内容不同的同名文件。' }}</p>
                <div v-else class="duplicate-results">
                    <section v-for="group in pageGroups" :key="group[0].id">
                        <h3>{{ mode === 'duplicates' ? group.length + ' 份内容相同 · ' + formatSize(group[0].size) : group[0].name + ' · ' + group.length + ' 份同名文件' }}</h3>
                        <ul>
                            <li v-for="(file, index) in group" :key="file.id">
                                <div><strong>{{ mode === 'sameName' ? '第 ' + (index + 1) + ' 份 · ' + file.name : file.name }}</strong>
                                    <small>{{ formatLibraryUpdatedAt(file.updatedAt) }}{{ mode === 'sameName' ? ' · ' + formatSize(file.size) : '' }}</small>
                                    <small v-if="paths[file.id]">{{ paths[file.id] }}</small>
                                </div>
                                <ElButton link @click="locate(file)">定位</ElButton>
                            </li>
                        </ul>
                        <DocumentVariantPair v-if="mode === 'sameName' && comparable.includes(group[0].fileType)" :files="group" @compare="compare" />
                    </section>
                </div>
                <ElPagination v-if="groups.length > pageSize" v-model:current-page="page"
                    layout="prev, pager, next" :page-size="pageSize" :total="groups.length" />
            </template>
            <div class="document-dialog__footer">
                <ElButton @click="visible = false">关闭</ElButton>
                <ElButton type="primary" :loading="loading" @click="scan">{{ result ? '重新检查' : '开始检查' }}</ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue';
import { ElButton, ElDialog, ElPagination } from 'element-plus';
import { message, request } from '@/api/http.js';
import { formatSize } from '@/utils/format.js';
import { formatLibraryUpdatedAt } from '@/utils/libraryUpdatedDates.js';
import { encodeComparisonCsv, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import DocumentVariantPair from './DocumentVariantPair.vue';

/** 检查期间只读文件，关闭时终止浏览器等待。@author WangYunL */
const emit = defineEmits(['locate', 'compare']);
const props = defineProps({ folderPath: { type: Function, required: true } });
const visible = ref(false);
const loading = ref(false);
const error = ref('');
const result = shallowRef(null);
const paths = shallowRef({});
const options = shallowRef({ folderId: '', folderName: '', fileIds: [] });
const scope = ref('all');
const includeChildren = ref(false);
const mode = ref('duplicates');
const comparable = ['docx', 'xlsx', 'pptx', 'pdf'];
const page = ref(1);
const pageSize = 8;
const groups = computed(() => (mode.value === 'duplicates' ? result.value?.groups : result.value?.sameNameGroups) || []);
const pageGroups = computed(() => groups.value.slice((page.value - 1) * pageSize, page.value * pageSize));
let operation;

function cancel() {
    operation?.abort();
    loading.value = false;
}

function show(selection) {
    options.value = selection;
    scope.value = selection.folderId ? 'folder' : 'all';
    includeChildren.value = false;
    visible.value = true;
    chooseMode('duplicates');
    void scan();
}

function clearResult() {
    result.value = null;
    paths.value = {};
    error.value = '';
}

function scanRequest() {
    if (scope.value === 'folder') return { scope: 'folder', folderId: options.value.folderId, includeChildren: includeChildren.value };
    if (scope.value === 'selected') return { scope: 'selected', fileIds: options.value.fileIds };
    return { scope: 'all' };
}

function chooseMode(next) {
    mode.value = next;
    page.value = 1;
}

function compare(original, revised) {
    visible.value = false;
    emit('compare', original, revised);
}

async function scan() {
    cancel();
    const current = new AbortController();
    operation = current;
    clearResult();
    page.value = 1;
    loading.value = true;
    try {
        const response = await request('documents/duplicates', { method: 'POST', json: scanRequest(), signal: current.signal });
        current.signal.throwIfAborted();
        const entries = new Set([...response.groups, ...response.sameNameGroups].flat().map(file => file.id));
        paths.value = Object.fromEntries([...entries].map(id => [id, props.folderPath(id)]));
        result.value = response;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法检查重复文件');
    } finally {
        if (!current.signal.aborted) loading.value = false;
    }
}

/** CSV 使用同一批检查结果，按当前检查类型输出所有组。@author WangYunL */
function exportCsv() {
    if (!result.value || !groups.value.length) return;
    const type = mode.value === 'duplicates' ? '内容重复' : '同名异版';
    const headings = ['检查范围', '结果类型', '组号', '文件名', '目录', '格式', '大小（字节）', '更新时间（北京时间）', '文件 ID', '未完成检查数'];
    const rows = groups.value.flatMap((group, index) => group.map(file => [result.value.scopeLabel, type, index + 1,
        file.name, paths.value[file.id], file.fileType.toUpperCase(), file.size, formatLibraryUpdatedAt(file.updatedAt), file.id, result.value.skipped]));
    const blob = new Blob([encodeComparisonCsv([headings, ...rows])], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(blob, type + '清单.csv');
}

function locate(file) {
    visible.value = false;
    emit('locate', file.id);
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.duplicate-results { display: grid; max-height: 48vh; gap: 10px; overflow: auto; }
.duplicate-results section { min-width: 0; border: 1px solid var(--office-line); border-radius: 8px; padding: 8px 12px; }
.duplicate-results h3 { margin: 0 0 5px; font-size: 14px; }
.duplicate-results ul { list-style: none; margin: 0; padding: 0; }
.duplicate-results li { display: flex; justify-content: space-between; gap: 10px; border-top: 1px solid var(--office-line); padding: 8px 0; overflow-wrap: anywhere; }
.duplicate-results small { display: block; color: var(--office-muted); }
.duplicate-tabs { display: flex; flex-wrap: wrap; gap: 6px; }
.duplicate-tabs :deep(.el-button) { margin: 0; }
.duplicate-tabs :deep([aria-pressed="true"]) { color: var(--el-color-primary); border-color: var(--el-color-primary); }
.duplicate-scope { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 14px; }
.duplicate-scope label { display: flex; align-items: center; flex-wrap: wrap; gap: 5px; }
.duplicate-scope select { max-width: min(330px, 65vw); padding: 5px; color: var(--office-ink); background: var(--office-surface); }
</style>
