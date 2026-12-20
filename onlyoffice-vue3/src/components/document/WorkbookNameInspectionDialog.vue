<template>
    <ElDialog v-model="visible" title="Excel 名称检查" class="document-dialog"
        width="min(1080px, calc(100% - 24px))" append-to-body destroy-on-close @close="cancel">
        <p v-if="file" class="form-help">{{ file.name }}</p>
        <p v-if="loading" role="status">正在读取已保存的名称…</p>
        <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
        <section v-if="report" v-show="!target && !selectedName" aria-label="名称清单">
            <form v-if="report.sheets?.length" class="name-check__filters name-check__lookup" aria-label="按单元格查名称"
                @submit.prevent="lookupCell">
                <label>工作表
                    <select v-model="lookupSheet" aria-label="反查工作表">
                        <option v-for="sheet in report.sheets" :key="sheet" :value="sheet">{{ sheet }}</option>
                    </select>
                </label>
                <label>单元格 <input v-model.trim="lookupAddress" maxlength="12" placeholder="例如 B12" aria-label="反查单元格"></label>
                <ElButton native-type="submit" :disabled="!lookupSheet || !lookupAddress || lookupLoading || stale">
                    按单元格查名称
                </ElButton>
                <ElButton v-if="lookupReport || lookupLoading" @click="clearLookup">恢复全部名称</ElButton>
            </form>
            <p v-if="lookupLoading" role="status">正在查找覆盖该单元格的名称和表格…</p>
            <p v-if="lookupReport" role="status">
                {{ lookupReport.sheet }} / {{ lookupReport.address }} · {{ lookupReport.entries.length }} 个覆盖项
                <template v-if="!lookupReport.entries.length">。此位置没有匹配的直接范围。</template>
            </p>
            <div class="name-check__filters">
                <label>查找名称 <input v-model.trim="query" type="search" maxlength="255" aria-label="查找名称"></label>
                <label>显示范围
                    <select v-model="filter" aria-label="名称筛选">
                        <option value="all">全部名称</option>
                        <option value="table">表格名称</option>
                        <option value="built-in">内置名称</option>
                        <option value="broken">失效或不完整</option>
                        <option value="hidden">隐藏名称</option>
                        <option value="range">直接范围</option>
                        <option value="definition">其他定义</option>
                    </select>
                </label>
                <ElButton :disabled="!matched.length || stale || lookupLoading" @click="exportCsv">导出名称检查 CSV</ElButton>
            </div>
            <p role="status">匹配 {{ matched.length }} / {{ nameEntries.length }} 项 · 失效或不完整 {{ brokenCount }} 项</p>
            <p v-if="report.truncated" class="form-help">此工作簿名称较多，清单和导出仅覆盖前 {{ report.entries.length }} 项。</p>
            <div v-if="rows.length && !lookupLoading" class="name-check__table" role="region" aria-label="定义名称表" tabindex="0">
                <table>
                    <thead><tr><th scope="col">名称</th><th scope="col">作用域</th><th scope="col">引用或定义</th>
                        <th scope="col">状态</th><th scope="col">操作</th></tr></thead>
                    <tbody><tr v-for="row in rows" :key="row.number">
                        <th scope="row">{{ row.name || '未命名' }}<small>{{ categoryLabel(row) }}<template v-if="row.hidden"> · 隐藏</template></small></th>
                        <td>{{ scopeLabel(row) }}</td>
                        <td>{{ row.definition || '—' }}
                            <small v-if="row.category === 'table' && row.sheet">所在工作表 {{ row.sheet }}</small>
                            <small v-if="row.clipped">定义过长，显示节选</small>
                        </td>
                        <td>{{ kinds[row.kind] }}<small v-if="row.address && !row.locatable">目标工作表隐藏</small></td>
                        <td><ElButton v-if="row.locatable" link :disabled="stale"
                            :aria-label="`定位名称 ${row.name}`" @click="locate(row, $event)">定位</ElButton>
                            <ElButton v-if="row.name && !row.invalidScope" link :disabled="stale"
                                :aria-label="`查找引用 ${row.name}`" @click="showUsages(row, $event)">查找引用</ElButton></td>
                    </tr></tbody>
                </table>
            </div>
            <div v-if="pages > 1 && !lookupLoading" class="name-check__filters">
                <ElButton :disabled="page === 1" @click="page--">上一页</ElButton>
                <span>第 {{ page }} / {{ pages }} 页</span>
                <ElButton :disabled="page >= pages" @click="page++">下一页</ElButton>
            </div>
        </section>
        <section v-if="selectedName" v-show="!target" aria-label="名称引用">
            <h3>{{ selectedName.name }} · {{ scopeLabel(selectedName) }}</h3>
            <p v-if="usageLoading" role="status">正在查找已保存公式中的直接引用…</p>
            <template v-else-if="usageReport">
                <div class="name-check__filters">
                    <label>工作表
                        <select v-model="usageSheet" aria-label="引用工作表">
                            <option value="">全部工作表</option>
                            <option v-for="sheet in usageSheets" :key="sheet" :value="sheet">{{ sheet }}</option>
                        </select>
                    </label>
                    <label>地址或公式 <input v-model.trim="usageQuery" type="search" maxlength="255" aria-label="查找引用地址或公式"></label>
                    <ElButton :disabled="!matchedUsages.length || stale" @click="exportUsageCsv">导出引用 CSV</ElButton>
                </div>
                <p role="status">匹配 {{ matchedUsages.length }} / {{ usageReport.usages.length }} 处直接引用<template
                    v-if="usageReport.truncated">，仅列出前 2,000 处</template>。</p>
                <div v-if="visibleUsages.length" class="name-check__table" role="region" aria-label="名称引用表" tabindex="0">
                    <table>
                        <thead><tr><th scope="col">工作表</th><th scope="col">单元格</th><th scope="col">已保存公式</th><th scope="col">操作</th></tr></thead>
                        <tbody><tr v-for="row in visibleUsages" :key="`${row.sheet}/${row.address}`">
                            <td>{{ row.sheet }}</td><td>{{ row.address }}</td><td>{{ row.formula }}</td>
                            <td><ElButton v-if="row.locatable" link :disabled="stale"
                                :aria-label="`定位公式 ${row.sheet} ${row.address}`" @click="locate(row, $event)">定位</ElButton>
                                <span v-else>工作表隐藏</span></td>
                        </tr></tbody>
                    </table>
                </div>
                <div v-if="usagePages > 1" class="name-check__filters">
                    <ElButton :disabled="usagePage === 1" @click="usagePage--">上一页</ElButton>
                    <span>第 {{ usagePage }} / {{ usagePages }} 页</span>
                    <ElButton :disabled="usagePage >= usagePages" @click="usagePage++">下一页</ElButton>
                </div>
            </template>
        </section>
        <section v-if="target" aria-label="名称原文定位">
            <p role="status">{{ locating ? '正在打开只读工作簿…' : positionText }}</p>
            <div v-if="preview" class="name-check__viewer">
                <ComparisonDocumentViewer :server="preview.documentServerUrl" :config="preview.config"
                    label="名称检查只读工作簿" :workbook-target="target" @cell-status="updateLocation" @close="returnToList" />
            </div>
        </section>
        <template #footer>
            <ElButton v-if="target" @click="returnToList">{{ selectedName ? '返回引用清单' : '返回名称清单' }}</ElButton>
            <ElButton v-else-if="selectedName" @click="closeUsages">返回名称清单</ElButton>
            <ElButton v-if="error || stale" :disabled="loading" @click="load">重新检查</ElButton>
            <ElButton @click="visible = false">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import ComparisonDocumentViewer from '@/components/editor/ComparisonDocumentViewer.vue';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { workbookFormulaPreview } from '@/utils/workbookFormulaInspection.js';

/** 定位复用单工作簿只读预览，导出使用当前查找结果。@author WangYunL */
const visible = ref(false);
const file = shallowRef(null);
const report = shallowRef(null);
const preview = shallowRef(null);
const target = shallowRef(null);
const loading = ref(false);
const locating = ref(false);
const error = ref('');
const stale = ref(false);
const location = ref('');
const query = ref('');
const filter = ref('all');
const page = ref(1);
const lookupSheet = ref('');
const lookupAddress = ref('');
const lookupReport = shallowRef(null);
const lookupLoading = ref(false);
const selectedName = shallowRef(null);
const usageReport = shallowRef(null);
const usageLoading = ref(false);
const usagePage = ref(1);
const usageSheet = ref('');
const usageQuery = ref('');
const pageSize = 30;
const kinds = { broken: '失效或不完整', range: '直接范围', definition: '其他定义' };
const categories = { defined: '定义名称', 'built-in': '内置名称', table: '表格名称' };
let current;
let opener;
let usageOpener;
let locateTimer;

const nameEntries = computed(() => lookupReport.value?.entries ?? report.value?.entries ?? []);
const matched = computed(() => {
    const keyword = query.value.toLocaleLowerCase();
    return nameEntries.value.filter(row => {
        const matchesFilter = filter.value === 'all' || filter.value === row.kind || filter.value === row.category ||
            (filter.value === 'hidden' && row.hidden);
        return matchesFilter && (!keyword || [row.name, categoryLabel(row), scopeLabel(row), row.definition, row.sheet, row.address]
            .some(value => value?.toLocaleLowerCase().includes(keyword)));
    });
});
const brokenCount = computed(() => nameEntries.value.filter(row => row.kind === 'broken').length);
const pages = computed(() => Math.ceil(matched.value.length / pageSize));
const rows = computed(() => matched.value.slice((page.value - 1) * pageSize, page.value * pageSize));
const usageEntries = computed(() => usageReport.value?.usages ?? []);
const usageSheets = computed(() => [...new Set(usageEntries.value.map(row => row.sheet))]);
const matchedUsages = computed(() => {
    const keyword = usageQuery.value.toLocaleLowerCase();
    return usageEntries.value.filter(row => (!usageSheet.value || row.sheet === usageSheet.value) &&
        (!keyword || row.address.toLocaleLowerCase().includes(keyword) || row.formula.toLocaleLowerCase().includes(keyword)));
});
const usagePages = computed(() => Math.ceil(matchedUsages.value.length / pageSize));
const visibleUsages = computed(() => matchedUsages.value.slice((usagePage.value - 1) * pageSize, usagePage.value * pageSize));
const positionText = computed(() => {
    if (!target.value) return '';
    if (location.value === 'moved') return `已定位到 ${target.value.sheet} / ${target.value.address}`;
    if (location.value === 'unavailable' || location.value === 'hidden') return '暂时无法定位，可在只读工作簿中手动查看。';
    return locating.value || preview.value ? '正在定位名称目标…' : '';
});

function cancel() {
    current?.abort();
    clearTimeout(locateTimer);
    opener = undefined;
    usageOpener = undefined;
    selectedName.value = null;
    usageReport.value = null;
    usageLoading.value = false;
    lookupReport.value = null;
    lookupLoading.value = false;
    target.value = null;
    preview.value = null;
    loading.value = false;
    locating.value = false;
}

function show(document) {
    file.value = document;
    filter.value = 'all';
    query.value = '';
    visible.value = true;
    void load();
}

async function load() {
    cancel();
    report.value = null;
    lookupSheet.value = '';
    lookupAddress.value = '';
    page.value = 1;
    stale.value = false;
    error.value = '';
    loading.value = true;
    const operation = new AbortController();
    current = operation;
    try {
        const result = await request('documents/' + encode(file.value.id) + '/formula-inspection/names', { signal: operation.signal });
        operation.signal.throwIfAborted();
        report.value = result;
        lookupSheet.value = result.sheets?.[0] ?? '';
    } catch (failure) {
        if (!operation.signal.aborted) error.value = message(failure, '无法读取工作簿的定义名称。');
    } finally {
        if (!operation.signal.aborted) loading.value = false;
    }
}

/** 反查成功后保留已提交的位置，输入框后续编辑不改变当前结果。@author WangYunL */
async function lookupCell() {
    if (lookupLoading.value || stale.value || !report.value || !lookupSheet.value || !lookupAddress.value) return;
    const sheet = lookupSheet.value;
    const address = lookupAddress.value.toUpperCase();
    const params = new URLSearchParams({ revision: report.value.revision, sheet, address });
    const operation = new AbortController();
    current = operation;
    lookupLoading.value = true;
    error.value = '';
    try {
        const result = await request('documents/' + encode(file.value.id) + '/formula-inspection/names/cell?' + params, {
            signal: operation.signal
        });
        operation.signal.throwIfAborted();
        lookupReport.value = { entries: result.entries, sheet, address };
        page.value = 1;
    } catch (failure) {
        if (!operation.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法查找该单元格覆盖的名称。');
        }
    } finally {
        if (!operation.signal.aborted) lookupLoading.value = false;
    }
}

/** 恢复原有名称清单，保留独立的关键词和类型筛选。@author WangYunL */
function clearLookup() {
    if (lookupLoading.value) current?.abort();
    lookupLoading.value = false;
    lookupReport.value = null;
    lookupAddress.value = '';
    page.value = 1;
    if (!stale.value) error.value = '';
}

/** 只按当前快照中的名称序号查找，引用清单与原名称筛选互不重置。@author WangYunL */
async function showUsages(row, event) {
    usageOpener = event.currentTarget;
    selectedName.value = row;
    usageReport.value = null;
    usageLoading.value = true;
    usagePage.value = 1;
    usageSheet.value = '';
    usageQuery.value = '';
    error.value = '';
    const operation = new AbortController();
    current = operation;
    const params = new URLSearchParams({ revision: report.value.revision, number: row.number });
    try {
        const result = await request('documents/' + encode(file.value.id) + '/formula-inspection/names/usages?' + params, { signal: operation.signal });
        operation.signal.throwIfAborted();
        usageReport.value = result;
    } catch (failure) {
        if (!operation.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法查找名称引用。');
        }
    } finally {
        if (!operation.signal.aborted) usageLoading.value = false;
    }
}

async function closeUsages() {
    if (usageLoading.value) current?.abort();
    usageLoading.value = false;
    selectedName.value = null;
    usageReport.value = null;
    if (!stale.value) error.value = '';
    await nextTick();
    usageOpener?.focus();
    usageOpener = undefined;
}

async function locate(row, event) {
    opener = event.currentTarget;
    target.value = { sheet: row.sheet, address: row.address.split(':')[0] };
    updateLocation('opening');
    error.value = '';
    if (preview.value) return;
    const operation = new AbortController();
    current = operation;
    locating.value = true;
    try {
        const config = await workbookFormulaPreview(file.value, report.value.revision, operation.signal);
        operation.signal.throwIfAborted();
        preview.value = config;
    } catch (failure) {
        if (!operation.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '暂时无法打开名称定位预览。');
        }
    } finally {
        if (!operation.signal.aborted) locating.value = false;
    }
}

async function returnToList() {
    if (locating.value) current?.abort();
    clearTimeout(locateTimer);
    locating.value = false;
    target.value = null;
    await nextTick();
    opener?.focus();
    opener = undefined;
}

/** 使用原生工作簿回执更新状态，超时后可继续手动查看。@author WangYunL */
function updateLocation(status) {
    clearTimeout(locateTimer);
    location.value = status;
    if (status === 'opening' || status === 'moving') {
        locateTimer = setTimeout(() => { location.value = 'unavailable'; }, 12000);
    }
}

function scopeLabel(row) {
    return row.invalidScope ? '无效的工作表作用域' : (row.scope ?? '工作簿');
}

/** 旧版接口未返回来源时，定义名称仍能在清单中读取。@author WangYunL */
function categoryLabel(row) {
    return categories[row.category] ?? categories.defined;
}

function exportCsv() {
    const heading = ['序号', '名称', '来源', '作用域', '引用或定义', '隐藏', '状态', '目标工作表', '目标范围', '定义节选', '清单截断'];
    const values = matched.value.map(row => [row.number, row.name, categoryLabel(row), scopeLabel(row), row.definition, row.hidden ? '是' : '否',
        kinds[row.kind], row.sheet, row.address, row.clipped ? '是' : '否', report.value.truncated ? '是' : '否']);
    if (lookupReport.value) {
        heading.push('查询工作表', '查询单元格');
        values.forEach(row => row.push(lookupReport.value.sheet, lookupReport.value.address));
    }
    const csv = new Blob([encodeComparisonCsv([heading, ...values])], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(csv, comparisonExportName(file.value.name, '-名称检查.csv'));
}

/** 导出分页前的匹配引用，保留名称作用域和公式文本保护。@author WangYunL */
function exportUsageCsv() {
    const name = selectedName.value;
    if (!name || !matchedUsages.value.length || stale.value) return;
    const heading = ['文件', '名称序号', '名称', '来源', '作用域', '引用工作表', '单元格', '已保存公式', '定位状态', '清单截断'];
    const values = matchedUsages.value.map(row => [file.value.name, name.number, name.name, categoryLabel(name), scopeLabel(name),
        row.sheet, row.address, row.formula, row.locatable ? '可定位' : '工作表隐藏', usageReport.value.truncated ? '是' : '否']);
    const csv = new Blob([encodeComparisonCsv([heading, ...values])], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(csv, comparisonExportName(file.value.name, `-${name.number}-名称引用.csv`));
}

watch([query, filter], () => { page.value = 1; });
watch([usageSheet, usageQuery], () => { usagePage.value = 1; });
onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
.name-check__filters { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; margin: 8px 0; }
.name-check__lookup { padding-bottom: 8px; border-bottom: 1px solid var(--office-line); }
.name-check__lookup input { width: 8em; }
.name-check__filters input { max-width: 50vw; }
.name-check__filters select { max-width: 50vw; }
.name-check__table { max-height: 53dvh; overflow: auto; }
.name-check__table table { width: 100%; min-width: 540px; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.name-check__table th:nth-child(3) { width: 36%; }
.name-check__table :is(th, td) { padding: 7px; border-bottom: 1px solid var(--office-line); text-align: start; overflow-wrap: anywhere; }
.name-check__table thead th { position: sticky; top: 0; background: var(--el-bg-color); }
.name-check__table small { display: block; color: var(--office-muted); }
.name-check__viewer { height: min(65dvh, 680px); min-height: 200px; }
</style>
