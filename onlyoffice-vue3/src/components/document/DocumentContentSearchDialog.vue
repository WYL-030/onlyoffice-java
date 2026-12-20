<template>
    <ElDialog v-model="visible" title="搜索文档正文" class="document-dialog" width="min(790px, calc(100% - 28px))"
        append-to-body @close="stop" @closed="dispatchAfterClose">
        <form class="content-search__form" @submit.prevent="start">
            <ElInput ref="queryField" v-model="keyword" type="search" aria-label="正文关键词" placeholder="输入关键词或短语"
                maxlength="100" clearable />
            <select v-model="format" aria-label="检索文件类型">
                <option value="all">全部支持格式</option>
                <option v-for="choice in formats" :key="choice" :value="choice.toLowerCase()">{{ choice }}</option>
            </select>
            <ElButton type="primary" native-type="submit" :disabled="!keyword.trim()">搜索</ElButton>
            <fieldset v-if="context" class="content-search__scope">
                <legend>检索范围</legend>
                <div class="content-search__scope-options">
                    <label><input v-model="area" type="radio" name="content-search-area" value="current"> {{ context.id === libraryRoot ? '未归档' : '当前文件夹' }}</label>
                    <label><input v-model="area" type="radio" name="content-search-area" value="all"> 整个文件库</label>
                    <label v-if="area === 'current' && context.id !== libraryRoot">
                        <input v-model="includeSubfolders" type="checkbox"> 包含子目录
                    </label>
                </div>
                <p v-if="area === 'current' && context.id !== libraryRoot" class="form-help">{{ context.label }}</p>
            </fieldset>
        </form>
        <p v-if="!active" class="form-help">支持 DOCX、XLSX、PPTX、PDF 文字层、EPUB、TXT 和 CSV。</p>
        <template v-else>
            <div class="content-search__summary">
                <p class="form-help" role="status">{{ summary }}</p>
                <ElButton v-if="running" native-type="button" link @click="stop">停止搜索</ElButton>
                <ElButton v-else-if="!finished" native-type="button" link type="primary" @click="scan">继续搜索</ElButton>
                <WorkspaceActionMenu v-if="hits.length">
                    <ElButton native-type="button">导出命中 CSV</ElButton>
                    <template #items>
                        <ElDropdownItem @click="exportHits(false)">导出已取得的全部命中</ElDropdownItem>
                        <ElDropdownItem :disabled="!selection.size" @click="exportHits(true)">只导出已勾选的命中</ElDropdownItem>
                    </template>
                </WorkspaceActionMenu>
            </div>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-if="!hits.length && finished" class="content-search__empty">已检索的正文中没有匹配。</p>
            <div v-if="hits.length" class="content-search__summary">
                <span class="form-help" role="status">本次已选 {{ selection.size }} / 可追加 {{ remaining }} 个</span>
                <div class="content-search__actions">
                    <ElButton link :disabled="selection.size >= remaining || !hasUnselectedPageHits" @click="selectPage">勾选本页</ElButton>
                    <ElButton link :disabled="!selection.size" @click="selection.clear()">清除勾选</ElButton>
                    <ElButton type="primary" :disabled="!selection.size || !remaining" @click="appendSelected">加入文件库选择</ElButton>
                </div>
            </div>
            <ul v-if="hits.length" class="content-search__results" aria-label="正文检索结果">
                <li v-for="hit in visibleHits" :key="hit.file.id">
                    <div class="content-search__heading">
                        <div class="content-search__file">
                            <label class="content-search__pick">
                                <input type="checkbox" :aria-label="`勾选 ${hit.file.name}`"
                                    :checked="selection.has(hit.file.id) || existingIds.has(hit.file.id)"
                                    :disabled="!canSelect(hit.file.id) || (!selection.has(hit.file.id) && selection.size >= remaining)"
                                    @change="toggleSelected(hit.file.id, $event.target.checked)">
                                <strong>{{ hit.file.name }}</strong>
                            </label>
                            <span class="form-help">{{ hit.file.fileType.toUpperCase() }} · {{ hit.location }}</span>
                            <span v-if="hit.folderPath" class="form-help">{{ hit.folderPath }}</span>
                        </div>
                        <div class="content-search__actions">
                            <ElButton native-type="button" link :aria-label="`打开所在文件夹 ${hit.file.name}`" @click="locate(hit)">
                                打开所在文件夹
                            </ElButton>
                            <ElButton native-type="button" link type="primary" :aria-label="`打开 ${hit.file.name}`" @click="open(hit)">
                                {{ hit.page ? '查看命中页' : '打开文件' }}
                            </ElButton>
                        </div>
                    </div>
                    <p class="content-search__excerpt">{{ hit.before }}<mark>{{ hit.match }}</mark>{{ hit.after }}</p>
                </li>
            </ul>
            <div v-if="pageCount > 1" class="content-search__pages" role="group" aria-label="检索结果分页">
                <ElButton native-type="button" :disabled="page <= 1" @click="page--">上一页</ElButton>
                <span class="form-help">第 {{ page }} / {{ pageCount }} 页</span>
                <ElButton native-type="button" :disabled="page >= pageCount" @click="page++">下一页</ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, reactive, ref, shallowRef, watchEffect } from 'vue';
import { ElButton, ElDialog, ElDropdownItem, ElInput } from 'element-plus';
import { useRouter } from 'vue-router';
import { message, request } from '@/api/http.js';
import { libraryRoot } from '@/hooks/useLibraryFolders.js';
import { canQuickPreview } from '@/utils/documentFormats.js';
import { encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { saveDownload } from '@/utils/attachmentDownload.js';
import { libraryFileAddress } from '@/utils/libraryFileLink.js';
import { pdfPageAddress } from '@/utils/pdfPageLink.js';
import WorkspaceActionMenu from '@/components/layout/WorkspaceActionMenu.vue';

/** 请求逐批推进并可中断，已取得的结果保留到发起下一次查询。@author WangYunL */
const props = defineProps({
    eligibleIds: { type: Set, required: true },
    existingIds: { type: Set, required: true },
    remaining: { type: Number, required: true }
});
const emit = defineEmits(['open', 'locate', 'append-selection']);
const router = useRouter();
const visible = ref(false);
const queryField = ref(null);
const keyword = ref('');
const format = ref('all');
// EPUB 命中显示阅读顺序及章节标题，不沿用 PDF 的物理页码。@author WangYunL
const formats = ['DOCX', 'XLSX', 'PPTX', 'PDF', 'EPUB', 'TXT', 'CSV'];
const context = shallowRef(null);
const area = ref('all');
const includeSubfolders = ref(true);
const active = shallowRef(null);
const activeScopeLabel = ref('');
const hits = ref([]);
const running = ref(false);
const finished = ref(false);
const checked = ref(0);
const total = ref(null);
const skipped = ref(0);
const partial = ref(0);
const error = ref('');
const cursor = ref('');
const page = ref(1);
const pageSize = 12;
const matchedIds = new Set();
const selection = reactive(new Set());
let operation;
let pendingAction;

const summary = computed(() => {
    const progress = total.value === null ? '尚未取得文件列表' : `已检查 ${checked.value} / ${total.value} 个文件`;
    const unavailable = skipped.value ? ` · ${skipped.value} 个文件无法检索` : '';
    const incomplete = partial.value ? ` · ${partial.value} 个文件只检索了部分正文` : '';
    return `“${active.value?.keyword}” · ${activeScopeLabel.value} · ${progress} · ${hits.value.length} 个匹配${incomplete}${unavailable}`;
});
const pageCount = computed(() => Math.ceil(hits.value.length / pageSize));
const visibleHits = computed(() => hits.value.slice((page.value - 1) * pageSize, page.value * pageSize));
const hasUnselectedPageHits = computed(() => visibleHits.value.some(({ file }) => canSelect(file.id) && !selection.has(file.id)));

/** 文件状态变化时更新临时勾选，保留最早选中的可用文件。@author WangYunL */
watchEffect(() => {
    const eligible = [...selection].filter(canSelect).slice(0, props.remaining);
    if (eligible.length === selection.size) return;
    selection.clear();
    for (const id of eligible) selection.add(id);
});

function stop() {
    operation?.abort();
    operation = null;
    running.value = false;
}

/** 发起搜索时固定范围，继续上一批时沿用同一目录与子目录选项。@author WangYunL */
function start() {
    if (!keyword.value.trim()) return;
    stop();
    active.value = { keyword: keyword.value.trim(), format: format.value };
    activeScopeLabel.value = '整个文件库';
    if (area.value === 'current' && context.value) {
        const includeChildren = context.value.id !== libraryRoot && includeSubfolders.value;
        active.value = { ...active.value, folderId: context.value.id, includeSubfolders: includeChildren };
        activeScopeLabel.value = context.value.label + (includeChildren ? '（含子目录）' : '');
    }
    hits.value = [];
    matchedIds.clear();
    selection.clear();
    page.value = 1;
    cursor.value = '';
    checked.value = 0;
    total.value = null;
    skipped.value = 0;
    partial.value = 0;
    finished.value = false;
    void scan();
}

async function scan() {
    if (running.value || !active.value || finished.value) return;
    const current = new AbortController();
    operation = current;
    running.value = true;
    error.value = '';
    try {
        do {
            const data = await request('documents/content-search', {
                method: 'POST', json: { ...active.value, after: cursor.value }, signal: current.signal
            });
            if (current.signal.aborted) return;
            if (!Array.isArray(data?.matches) || (data.next && data.next === cursor.value)) {
                throw new Error('正文检索结果无效，请重新搜索。');
            }
            for (const hit of data.matches) {
                if (matchedIds.has(hit.file.id)) continue;
                matchedIds.add(hit.file.id);
                hits.value.push(hit);
            }
            checked.value += data.checked;
            total.value = data.total;
            partial.value += data.partial;
            skipped.value += data.skipped;
            cursor.value = data.next || '';
            finished.value = !data.next;
        } while (cursor.value && !current.signal.aborted);
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法搜索正文。');
    } finally {
        if (operation === current) {
            running.value = false;
            operation = null;
        }
    }
}

function open(hit) {
    if (!canQuickPreview(hit.file.fileType)) visible.value = false;
    emit('open', hit.file, hit.page);
}

/** 在导出时固定已查范围，PDF 命中链接定位物理页，接收方仍走原有权限校验。@author WangYunL */
function exportHits(selectedOnly) {
    if (!active.value) return;
    const matches = selectedOnly ? hits.value.filter(hit => selection.has(hit.file.id)) : hits.value;
    if (!matches.length) return;
    const status = finished.value ? '已扫描完指定范围' : (running.value ? '检索进行中' : '未检索完成');
    const formatLabel = active.value.format === 'all' ? '全部支持格式' : active.value.format.toUpperCase();
    const coverage = [active.value.keyword, activeScopeLabel.value, formatLabel, status,
        checked.value, total.value, skipped.value, partial.value, hits.value.length];
    const headings = ['文件名', '文件格式', '文件夹', '命中位置', 'PDF 物理页', '上下文', '内部查看链接',
        '检索词', '检索范围', '格式条件', '检索进度', '已检查文件数', '候选文件总数', '无法检索文件数',
        '只检查部分正文的文件数', '已取得的命中文件数'];
    const rows = matches.map(hit => {
        const { file } = hit;
        const physicalPage = file.fileType === 'pdf' && Number.isInteger(hit.page) && hit.page > 0 ? hit.page : '';
        const address = physicalPage ? pdfPageAddress(router, file.id, physicalPage) : libraryFileAddress(router, file.id);
        return [file.name, file.fileType.toUpperCase(), hit.folderPath, hit.location, physicalPage,
            (hit.before || '') + (hit.match || '') + (hit.after || ''), address, ...coverage];
    });
    const csv = new Blob([encodeComparisonCsv([headings, ...rows])], { type: 'text/csv;charset=utf-8' });
    saveDownload(csv, selectedOnly ? '正文检索-已勾选命中.csv' : '正文检索-已取得命中.csv');
}

/** 等搜索弹窗释放焦点后，再让文件库定位并聚焦文件。@author WangYunL */
function locate(hit) {
    pendingAction = { id: hit.file.id };
    visible.value = false;
}

/** 有效命中可跨页追加，已在批量列表或正在保存的文件跳过。@author WangYunL */
function canSelect(id) {
    return props.eligibleIds.has(id) && !props.existingIds.has(id);
}

function toggleSelected(id, checked) {
    if (!checked) selection.delete(id);
    else if (canSelect(id) && selection.size < props.remaining) selection.add(id);
}

function selectPage() {
    for (const { file } of visibleHits.value) toggleSelected(file.id, true);
}

function appendSelected() {
    const ids = [...selection].filter(canSelect).slice(0, props.remaining);
    if (!ids.length) return;
    pendingAction = { ids };
    selection.clear();
    visible.value = false;
}

function dispatchAfterClose() {
    const action = pendingAction;
    pendingAction = undefined;
    if (action?.id) emit('locate', action.id);
    if (action?.ids) emit('append-selection', action.ids);
}

/** 从不同目录打开时，旧结果不沿用到新目录；同目录重新打开仍可继续。@author WangYunL */
function show(initial = '', location = null) {
    if (context.value?.id !== location?.id) {
        stop();
        active.value = null;
        selection.clear();
        area.value = location ? 'current' : 'all';
        includeSubfolders.value = true;
    }
    context.value = location;
    if (!active.value && initial) keyword.value = initial;
    visible.value = true;
    void nextTick(() => queryField.value?.focus());
}

onBeforeUnmount(stop);
defineExpose({ show });
</script>

<style scoped>
/* 摘要和完整文件名自然换行，长列表在弹窗内滚动。@author WangYunL */
.content-search__form { display: grid; grid-template-columns: minmax(0, 1fr) auto auto; gap: 8px; }
.content-search__form select { min-height: 32px; color: var(--office-ink); background: var(--office-surface); }
.content-search__scope { grid-column: 1 / -1; min-width: 0; margin: 0; padding: 8px 12px; border: 1px solid var(--office-line); border-radius: 6px; }
.content-search__scope-options { display: flex; flex-wrap: wrap; gap: 5px 16px; }
.content-search__scope-options label { display: flex; align-items: center; gap: 4px; cursor: pointer; }
.content-search__scope .form-help { margin: 6px 0 0; overflow-wrap: anywhere; }
.content-search__summary, .content-search__heading { display: flex; gap: 8px; align-items: center; justify-content: space-between; }
.content-search__summary { margin-block: 8px; flex-wrap: wrap; }
.content-search__summary p, .content-search__file { min-width: 0; overflow-wrap: anywhere; }
.content-search__file { display: grid; gap: 2px; }
.content-search__pick { display: flex; gap: 7px; align-items: baseline; }
.content-search__actions { display: flex; flex: 0 0 auto; flex-wrap: wrap; gap: 6px 10px; }
.content-search__actions .el-button { margin: 0; }
.content-search__empty { padding: 20px 8px; color: var(--office-muted); text-align: center; }
.content-search__results { list-style: none; padding: 0; margin: 0; max-height: 49dvh; overflow: auto; }
.content-search__results li { padding: 11px 6px; border-block-start: 1px solid var(--office-line); }
.content-search__pages { display: flex; justify-content: end; align-items: center; gap: 8px; margin-top: 10px; }
.content-search__excerpt { margin: 6px 0 0; line-height: 1.5; overflow-wrap: anywhere; }
.content-search__excerpt mark { background: var(--el-color-warning-light-8); color: var(--office-ink); font-weight: 650; }
@media (max-width: 570px) {
    .content-search__form { grid-template-columns: minmax(0, 1fr) auto; }
    .content-search__form :deep(.el-input) { grid-column: 1 / -1; }
    .content-search__heading { flex-wrap: wrap; }
}
</style>
