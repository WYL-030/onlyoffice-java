<template>
    <ElDialog v-model="visible" :title="'Excel ' + ruleName + '检查'" width="min(1040px, calc(100% - 24px))"
        class="document-dialog" append-to-body destroy-on-close @close="cancel">
        <p v-if="file" class="form-help">{{ file.name }}</p>
        <p v-if="loading" role="status">正在读取已保存的{{ ruleName }}{{ rulesMode ? '规则' : '' }}…</p>
        <p v-if="error" role="alert" class="document-dialog__error">{{ error }}</p>
        <div v-if="commentSearchError && !commentRow">
            <p role="alert" class="document-dialog__error">{{ commentSearchError }}</p>
            <ElButton v-if="!stale" @click="commentSearchRetry++">重新搜索</ElButton>
        </div>
        <section v-if="report" v-show="!target && !valueReport && !commentRow" :aria-label="ruleName + (rulesMode ? '规则清单' : '清单')">
            <div class="validation-check__filters">
                <label>工作表 <select v-model="sheet" :aria-label="fieldName + '工作表'">
                    <option value="">全部工作表</option>
                    <option v-for="name in sheets" :key="name" :value="name">{{ name }}</option>
                </select></label>
                <label>类型 <select v-model="type" :aria-label="fieldName + '类型'">
                    <option value="">全部类型</option>
                    <option v-for="name in types" :key="name" :value="name">{{ name }}</option>
                </select></label>
                <label>查找 <input v-model.trim="query" type="search" maxlength="200"
                    :aria-label="'查找' + fieldName + (rulesMode ? '规则' : '')"
                    :placeholder="searchPlaceholder"></label>
                <label v-if="conditional"><input v-model="brokenOnly" type="checkbox">仅失效引用</label>
                <label v-if="conditional"><input v-model="externalOnly" type="checkbox">仅外部工作簿引用</label>
                <ElButton :disabled="!matched.length || stale || cellBusy" @click="exportCsv">
                    导出{{ fieldName + (rulesMode ? '规则' : '清单') }} CSV</ElButton>
                <label v-if="hyperlinks">来源
                    <select v-model="linkSource" aria-label="筛选链接来源">
                        <option value="">全部来源</option>
                        <option value="插入链接">插入链接</option>
                        <option value="HYPERLINK 公式">HYPERLINK 公式</option>
                    </select>
                </label>
                <label v-if="comments"><input v-model="unresolvedOnly" type="checkbox">仅未解决讨论</label>
                <ElButton v-if="comments" :disabled="!matched.length || stale" :loading="commentExportBusy"
                    @click="exportFullComments">导出完整批注 CSV</ElButton>
                <template v-if="comments">
                    <label>作者或发起人 <select v-model="commentAuthor" aria-label="批注作者或发起人">
                        <option value="">全部</option>
                        <option v-for="name in commentAuthors" :key="name" :value="name">{{ name }}</option>
                    </select></label>
                    <label>活动日期（UTC） <input v-model="commentDate" type="date" aria-label="批注活动日期 UTC"></label>
                </template>
                <ElButton v-if="conditional" :disabled="stale || cellBusy" :loading="valueBusy" @click="checkSelectedSheets">查找重叠范围</ElButton>
                <ElButton v-else-if="rulesMode" :disabled="stale || cellBusy" :loading="valueBusy" @click="checkSelectedSheets">检查已填值</ElButton>
            </div>
            <WorkbookValidationCoverage v-if="visible && kind === 'validations' && report.revision"
                :path="rulePath()" :revision="report.revision" :sheet="sheet" :stale="stale" @stale="stale = true" />
            <form v-if="!comments" class="validation-check__filters" :aria-label="hyperlinks ? '按目标单元格反查' : '按单元格反查'" @submit.prevent="lookupCell">
                <label v-if="hyperlinks">目标工作表
                    <select v-model="targetLookupSheet" aria-label="链接目标工作表">
                        <option value="">请选择</option>
                        <option v-for="name in sheets" :key="name" :value="name">{{ name }}</option>
                    </select>
                </label>
                <label>单元格 <input v-model.trim="cell" type="text" maxlength="12"
                    :aria-label="hyperlinks ? '链接目标单元格地址' : (conditional ? '条件格式单元格地址' : '验证单元格地址')"
                    placeholder="例如 B5"></label>
                <ElButton native-type="submit" :disabled="!lookupSheet || !cell || stale" :loading="cellBusy">{{ hyperlinks ? '反查目标' : '反查规则' }}</ElButton>
                <ElButton v-if="cellReport || cellBusy" native-type="button" @click="clearCellLookup">退出单格反查</ElButton>
                <span v-if="!lookupSheet && !hyperlinks" class="form-help">先选择工作表</span>
            </form>
            <p v-if="cellReport" role="status">{{ cellReport.lookupSheet || sheet }} / {{ cellReport.address }} · 匹配 {{ matched.length }} / {{ source.length }} 条{{ itemName }}</p>
            <p v-else-if="commentSearchPending" role="status">正在搜索已保存的批注全文…</p>
            <p v-else-if="comments && query && report.truncated" role="status">匹配 {{ matched.length }} 条批注</p>
            <p v-else role="status">匹配 {{ matched.length }} / {{ comments ? report.entries.length : source.length }} 条{{ itemName }}</p>
            <p v-if="activeReport.truncated" class="form-help">仅显示和导出前 2,000 条{{ itemName }}范围内的结果。</p>
            <p v-if="conditional && cellReport && source.some(rule => rule.precedingStopPosition)" class="form-help">
                若前置停止规则命中，标记的后续规则会被跳过。
            </p>
            <div v-if="entries.length" class="validation-check__table" role="region" aria-label="规则表" tabindex="0">
                <table>
                    <thead><tr><th scope="col">工作表</th><th scope="col">适用范围</th><th scope="col">类型</th>
                        <th scope="col">{{ contentHeading }}</th><th scope="col">操作</th></tr></thead>
                    <tbody><tr v-for="(rule, index) in entries" :key="index">
                        <th scope="row">{{ rule.sheet }}<small>{{ visibilityLabel[rule.visibility] }}</small></th>
                        <td>{{ rule.range }}</td>
                        <td>{{ rule.type }}<small v-if="rule.source">{{ rule.source }}</small><small v-if="rule.resolved != null">{{ rule.resolved ? '已解决' : '未解决' }}</small>
                            <small v-if="rule.author">{{ rule.author }}</small>
                            <small v-if="rule.replies != null">回复 {{ rule.replies }} 条</small>
                            <small v-if="rule.lastActivity">{{ rule.lastActivity.replace('T', ' ').replace('Z', ' UTC') }}</small>
                            <small v-if="conditional">次序 {{ rule.position }} · 优先级 {{ rule.priority ?? '未保存' }}</small>
                            <small v-if="rule.stopIfTrue">命中后停止</small>
                            <small v-if="rule.precedingStopPosition">前置停止规则：次序 {{ rule.precedingStopPosition }}</small></td>
                        <td><small v-if="rule.referenceIssues?.length" class="validation-check__issue">失效引用 · {{ rule.referenceIssues.join('、') }}</small>
                            <small v-if="rule.externalDependencies?.length">外部工作簿引用<br>{{ rule.externalDependencies.join('\n') }}</small>
                            <ComparisonKeywordMark v-if="comments" :text="rule.settings" :query="query" />
                            <template v-else>{{ rule.settings }}</template>
                            <small v-if="rule.addressSourceCell">地址来源 {{ rule.addressSourceSheet }} / {{ rule.addressSourceCell }}</small>
                            <small v-if="rule.targetAnchor">内部目标 {{ rule.targetSheet }} / {{ rule.targetRange || rule.targetAnchor }}</small>
                            <small v-if="rule.clipped">仅显示节选</small>
                            <small v-if="rule.promptsDisabled">工作表禁用输入提示</small></td>
                        <td><ElButton v-if="rule.locatable" link :disabled="stale || cellBusy"
                            :aria-label="'定位 ' + rule.sheet + ' ' + rule.anchor" @click="locate(rule)">{{ hyperlinks ? '定位来源' : '定位' }}</ElButton>
                            <span v-else>工作表隐藏</span>
                            <ElButton v-if="rule.targetLocatable" link :disabled="stale"
                                :aria-label="'定位目标 ' + rule.targetSheet + ' ' + rule.targetAnchor"
                                @click="locate({ sheet: rule.targetSheet, anchor: rule.targetAnchor })">定位目标</ElButton>
                            <ElButton v-if="rule.addressSourceLocatable" link :disabled="stale"
                                :aria-label="'定位地址来源 ' + rule.addressSourceSheet + ' ' + rule.addressSourceCell"
                                @click="locate({ sheet: rule.addressSourceSheet, anchor: rule.addressSourceCell })">定位地址来源</ElButton>
                            <ElButton v-if="comments" link :disabled="stale" :aria-label="'查看批注 ' + rule.sheet + ' ' + rule.range + ' #' + rule.number"
                                @click="openComment(rule)">查看批注</ElButton></td>
                    </tr></tbody>
                </table>
            </div>
            <div v-if="pages > 1" class="validation-check__filters" role="group" aria-label="规则分页">
                <ElButton :disabled="page === 1" @click="page--">上一页</ElButton>
                <span>{{ page }} / {{ pages }}</span>
                <ElButton :disabled="page === pages" @click="page++">下一页</ElButton>
            </div>
        </section>
        <section v-if="commentRow" aria-label="批注详情">
            <h3>{{ commentRow.sheet }} / {{ commentRow.range }} · {{ commentRow.type }}</h3>
            <p v-if="commentLoading" class="form-help" role="status">正在读取保存的批注…</p>
            <template v-else-if="commentDetail">
                <p v-if="commentDetail.clipped" class="form-help" role="status">批注内容超过详情显示上限，可在源文件中查看其余内容。</p>
                <pre class="validation-check__comment">{{ commentDetail.text }}</pre>
            </template>
        </section>
        <WorkbookConditionalOverlapResults v-if="valueReport && conditional" v-show="!target" :report="valueReport"
            :file-name="file.name" :stale="stale" @locate="locate" />
        <WorkbookValidationValueResults v-else-if="valueReport" v-show="!target" :report="valueReport" :sheet="sheet"
            :file-name="file.name" :stale="stale" @locate="locate" />
        <section v-if="target" :aria-label="ruleName + '规则工作表定位'">
            <p role="status">{{ position }}</p>
            <div v-if="preview" class="validation-check__viewer">
                <ComparisonDocumentViewer :server="preview.documentServerUrl" :config="preview.config"
                    :label="ruleName + '只读工作簿'" :workbook-target="target" @cell-status="updatePosition" @close="returnToList" />
            </div>
        </section>
        <template #footer>
            <ElButton v-if="target" @click="returnToList">{{ valueReport ? resultBackLabel : '返回' + itemName + '清单' }}</ElButton>
            <ElButton v-else-if="commentRow" @click="returnToList">返回批注清单</ElButton>
            <ElButton v-else-if="valueReport" @click="valueReport = null">返回规则清单</ElButton>
            <ElButton v-if="error || stale" :disabled="loading" @click="load">重新检查</ElButton>
            <ElButton @click="visible = false">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { encode, message, request } from '@/api/http.js';
import ComparisonDocumentViewer from '@/components/editor/ComparisonDocumentViewer.vue';
import ComparisonKeywordMark from '@/components/editor/ComparisonKeywordMark.vue';
import WorkbookValidationValueResults from './WorkbookValidationValueResults.vue';
import WorkbookValidationCoverage from './WorkbookValidationCoverage.vue';
import WorkbookConditionalOverlapResults from './WorkbookConditionalOverlapResults.vue';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { visibilityLabel, workbookFormulaPreview } from '@/utils/workbookFormulaInspection.js';

/** 清单与定位使用同一检查版本，关闭时取消读取并释放编辑器。@author WangYunL */
const props = defineProps({ kind: { type: String, default: 'validations' } });
const conditional = computed(() => props.kind === 'conditional-formats');
const hyperlinks = computed(() => props.kind === 'hyperlinks');
const comments = computed(() => props.kind === 'comments');
const rulesMode = computed(() => !hyperlinks.value && !comments.value);
const ruleName = computed(() => ({ 'conditional-formats': '条件格式', hyperlinks: '链接', comments: '批注' })[props.kind] || '数据验证');
const fieldName = computed(() => props.kind === 'validations' ? '验证' : ruleName.value);
const itemName = computed(() => rulesMode.value ? '规则' : ruleName.value);
const contentHeading = computed(() => ({ hyperlinks: '链接目标与说明', comments: '批注内容' })[props.kind] || '规则设置');
const searchPlaceholder = computed(() => ({
    'conditional-formats': '范围、公式或样式', hyperlinks: '来源、目标或显示文字', comments: '地址、作者或内容'
})[props.kind] || '范围、公式或提示');
const resultBackLabel = computed(() => conditional.value ? '返回重叠范围结果' : '返回保存值结果');
const visible = ref(false);
const file = shallowRef(null);
const report = shallowRef(null);
const cellReport = shallowRef(null);
const valueReport = shallowRef(null);
const valueBusy = ref(false);
const target = shallowRef(null);
const preview = shallowRef(null);
const commentRow = shallowRef(null);
const commentDetail = shallowRef(null);
const commentSearchReport = shallowRef(null);
const commentSearchError = ref('');
const commentSearchPending = ref(false);
const commentSearchRetry = ref(0);
const commentLoading = ref(false);
const commentExportBusy = ref(false);
const error = ref('');
const stale = ref(false);
const loading = ref(false);
const position = ref('');
const sheet = ref('');
const targetLookupSheet = ref('');
const lookupSheet = computed(() => hyperlinks.value ? targetLookupSheet.value : sheet.value);
const type = ref('');
const linkSource = ref('');
const query = ref('');
const brokenOnly = ref(false);
const externalOnly = ref(false);
const unresolvedOnly = ref(false);
const commentAuthor = ref('');
const commentDate = ref('');
const cell = ref('');
const cellBusy = ref(false);
const page = ref(1);
const pageSize = 30;
let current;
let positionTimer;

const activeReport = computed(() => cellReport.value || commentSearchReport.value || report.value);
const source = computed(() => comments.value && query.value.trim() && !commentSearchReport.value ? [] : (activeReport.value?.entries || []));
const sheets = computed(() => report.value?.sheets || []);
const types = computed(() => [...new Set([...(report.value?.entries || []), ...(cellReport.value?.entries || [])].map(rule => rule.type))]);
const commentAuthors = computed(() => [...new Set([commentAuthor.value, ...(report.value?.entries || []).map(item => item.author),
    ...(commentSearchReport.value?.entries || []).map(item => item.author)].filter(Boolean))]);
const matched = computed(() => {
    const keyword = query.value.toLocaleLowerCase();
    return source.value.filter(rule => (!brokenOnly.value || rule.referenceIssues?.length)
        && (!externalOnly.value || rule.externalDependencies?.length)
        && (!unresolvedOnly.value || rule.resolved === false)
        && (!commentAuthor.value || rule.author === commentAuthor.value)
        && (!commentDate.value || rule.lastActivity?.slice(0, 10) === commentDate.value)
        && (!linkSource.value || rule.source === linkSource.value)
        && (!sheet.value || sheet.value === rule.sheet) && (!type.value || type.value === rule.type)
        && (comments.value || !keyword || [rule.range, rule.settings, rule.author || '', rule.targetSheet || '', rule.targetRange || '',
            rule.addressSourceSheet || '', rule.addressSourceCell || '', ...(rule.externalDependencies || [])]
            .some(text => text.toLocaleLowerCase().includes(keyword))));
});
const pages = computed(() => Math.ceil(matched.value.length / pageSize));
const entries = computed(() => matched.value.slice((page.value - 1) * pageSize, page.value * pageSize));
watch([sheet, type, query, brokenOnly, externalOnly, linkSource, unresolvedOnly, commentAuthor, commentDate], () => { page.value = 1; });
watch(lookupSheet, () => {
    if (cellReport.value || cellBusy.value) clearCellLookup();
});
watch(sheet, () => {
    if (valueBusy.value) cancel();
});

function cancel() {
    current?.abort();
    clearTimeout(positionTimer);
    target.value = null;
    preview.value = null;
    cellBusy.value = false;
    valueBusy.value = false;
    commentRow.value = null;
    commentDetail.value = null;
    commentLoading.value = false;
    commentExportBusy.value = false;
}

function show(document) {
    file.value = document;
    sheet.value = '';
    targetLookupSheet.value = '';
    type.value = '';
    linkSource.value = '';
    query.value = '';
    brokenOnly.value = false;
    externalOnly.value = false;
    unresolvedOnly.value = false;
    commentAuthor.value = '';
    commentDate.value = '';
    cell.value = '';
    visible.value = true;
    void load();
}

/** 两类只读规则共用筛选体验，但取件路由各自绑定实际规则。@author WangYunL */
function rulePath() {
    return 'documents/' + encode(file.value.id) + '/workbook-structure/' + props.kind;
}

/** 搜索与详情分别管理请求，逐字输入和关闭时取消旧搜索。@author WangYunL */
watch([visible, () => report.value?.revision, () => query.value.trim(), commentSearchRetry], ([open, revision, keyword], _, cleanup) => {
    if (!comments.value) return;
    commentSearchReport.value = null;
    commentSearchError.value = '';
    commentSearchPending.value = Boolean(open && revision && keyword && !stale.value);
    if (!commentSearchPending.value) return;
    const operation = new AbortController();
    const path = rulePath() + '/search?' + new URLSearchParams({ revision, query: keyword });
    const timer = window.setTimeout(async () => {
        try {
            const result = await request(path, { signal: operation.signal });
            if (!operation.signal.aborted) commentSearchReport.value = result;
        } catch (failure) {
            if (!operation.signal.aborted) {
                stale.value = failure?.status === 409;
                commentSearchError.value = message(failure, '无法搜索批注全文。');
            }
        } finally {
            if (!operation.signal.aborted) commentSearchPending.value = false;
        }
    }, 250);
    cleanup(() => {
        operation.abort();
        window.clearTimeout(timer);
    });
});

async function load() {
    cancel();
    report.value = null;
    cellReport.value = null;
    valueReport.value = null;
    page.value = 1;
    stale.value = false;
    loading.value = true;
    error.value = '';
    const operation = new AbortController();
    current = operation;
    try {
        const result = await request(rulePath(), { signal: operation.signal });
        if (!operation.signal.aborted) report.value = result;
    } catch (failure) {
        if (!operation.signal.aborted) error.value = message(failure, '无法读取工作簿的' + ruleName.value + (rulesMode.value ? '规则。' : '。'));
    } finally {
        if (!operation.signal.aborted) loading.value = false;
    }
}

/** 单格反查基于完整的保存范围；显示原查询报告直到取得完整回执。@author WangYunL */
async function lookupCell() {
    if (!lookupSheet.value || !cell.value || !report.value || stale.value || cellBusy.value) return;
    cancel();
    error.value = '';
    cellBusy.value = true;
    const operation = new AbortController();
    current = operation;
    const params = new URLSearchParams({ sheet: lookupSheet.value, address: cell.value, revision: report.value.revision });
    try {
        const path = hyperlinks.value ? '/target?' : '/cell?';
        const result = await request(rulePath() + path + params, { signal: operation.signal });
        if (!operation.signal.aborted) {
            cellReport.value = result;
            page.value = 1;
        }
    } catch (failure) {
        if (!operation.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '无法反查此单元格的' + ruleName.value + '规则。');
        }
    } finally {
        if (!operation.signal.aborted) cellBusy.value = false;
    }
}

/** 使用同一版本检查所选工作表的保存值或条件格式重叠。@author WangYunL */
async function checkSelectedSheets() {
    if (!report.value || stale.value || cellBusy.value || valueBusy.value) return;
    cancel();
    error.value = '';
    valueBusy.value = true;
    const operation = new AbortController();
    current = operation;
    const params = new URLSearchParams({ sheet: sheet.value, revision: report.value.revision });
    try {
        const action = conditional.value ? 'overlaps' : 'values';
        const result = await request(rulePath() + '/' + action + '?' + params, { signal: operation.signal });
        if (!operation.signal.aborted) valueReport.value = result;
    } catch (failure) {
        if (!operation.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, conditional.value ? '无法检查条件格式的重叠范围。' : '无法检查工作表的保存值。');
        }
    } finally {
        if (!operation.signal.aborted) valueBusy.value = false;
    }
}

function clearCellLookup() {
    cancel();
    cellReport.value = null;
    page.value = 1;
    if (!stale.value) error.value = '';
}

async function locate(rule) {
    cancel();
    error.value = '';
    position.value = '正在打开只读工作簿…';
    target.value = { sheet: rule.sheet, address: rule.anchor };
    const operation = new AbortController();
    current = operation;
    try {
        const config = await workbookFormulaPreview(file.value, report.value.revision, operation.signal);
        if (!operation.signal.aborted) {
            preview.value = config;
            updatePosition('opening');
        }
    } catch (failure) {
        if (!operation.signal.aborted) {
            stale.value = failure?.status === 409;
            target.value = null;
            error.value = message(failure, '无法打开' + ruleName.value + '的定位预览。');
        }
    }
}

/** 详情随当前列表版本读取，离开后丢弃等待中的响应。@author WangYunL */
async function openComment(rule) {
    if (!report.value || stale.value) return;
    cancel();
    error.value = '';
    commentRow.value = rule;
    commentLoading.value = true;
    const operation = new AbortController();
    current = operation;
    const params = new URLSearchParams({ revision: report.value.revision, sheet: rule.sheet, address: rule.range, number: rule.number });
    try {
        const result = await request(rulePath() + '/detail?' + params, { signal: operation.signal });
        if (!operation.signal.aborted) commentDetail.value = result;
    } catch (failure) {
        if (!operation.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '无法打开已保存的批注。');
        }
    } finally {
        if (!operation.signal.aborted) commentLoading.value = false;
    }
}

/** 等待只读工作簿位置回执，超时仍保留手动查看画布。@author WangYunL */
function updatePosition(status) {
    clearTimeout(positionTimer);
    if (!target.value) return;
    position.value = status === 'moved' ? '已定位到 ' + target.value.sheet + ' / ' + target.value.address
        : status === 'unavailable' || status === 'hidden' ? '暂时无法自动定位，可在工作簿中手动查看。' : '正在定位单元格…';
    if (status === 'opening' || status === 'moving') {
        positionTimer = setTimeout(() => updatePosition('unavailable'), 12000);
    }
}

function returnToList() {
    cancel();
    if (!stale.value) error.value = '';
}

function exportCsv() {
    if (comments.value) {
        exportCommentCsv();
        return;
    }
    if (hyperlinks.value) {
        exportHyperlinkCsv();
        return;
    }
    if (conditional.value) {
        exportConditionalCsv();
        return;
    }
    const rows = [['工作表', '表状态', '适用范围', '验证类型', '规则设置', '工作表禁用输入提示', '清单截断']];
    const address = cellReport.value?.address;
    if (address) rows[0].push('查询单元格');
    for (const rule of matched.value) {
        const row = [rule.sheet, visibilityLabel[rule.visibility], rule.range, rule.type,
            rule.settings, rule.promptsDisabled ? '是' : '否', activeReport.value.truncated ? '是' : '否'];
        if (address) row.push(address);
        rows.push(row);
    }
    const output = new Blob([encodeComparisonCsv(rows)], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(output, comparisonExportName(file.value.name, '-数据验证规则.csv'));
}

/** 批注导出保留来源、解决状态和已保存的正文。@author WangYunL */
function exportCommentCsv(entries = matched.value, full, truncated = activeReport.value.truncated) {
    const rows = [['工作表', '表状态', '单元格', '批注类型', '解决状态', '批注内容', '清单截断', '作者或发起人', '回复数', '最近活动时间（UTC）']];
    for (const [index, item] of entries.entries()) rows.push([item.sheet, visibilityLabel[item.visibility], item.range, item.type,
        item.resolved == null ? '' : (item.resolved ? '已解决' : '未解决'), full?.[index] ?? item.settings, truncated ? '是' : '否',
        item.author, item.replies ?? '', item.lastActivity]);
    const output = new Blob([encodeComparisonCsv(rows)], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(output, comparisonExportName(file.value.name, full ? '-完整批注清单.csv' : '-批注清单.csv'));
}

/** 固定点击时的条目顺序，正文全部返回后才生成 CSV。@author WangYunL */
async function exportFullComments() {
    if (!report.value || !matched.value.length || stale.value || commentExportBusy.value) return;
    const entries = matched.value;
    const truncated = activeReport.value.truncated;
    const revision = report.value.revision;
    const rows = entries.map(item => ({ sheet: item.sheet, address: item.range, number: item.number }));
    cancel();
    error.value = '';
    commentExportBusy.value = true;
    const operation = new AbortController();
    current = operation;
    try {
        const full = await request(rulePath() + '/export', { method: 'POST', json: { revision, rows }, signal: operation.signal });
        if (operation.signal.aborted) return;
        if (!Array.isArray(full) || full.length !== entries.length || full.some(text => typeof text !== 'string')) {
            throw new Error('返回的完整批注与筛选条目不一致，请重试。');
        }
        exportCommentCsv(entries, full, truncated);
    } catch (failure) {
        if (!operation.signal.aborted) {
            stale.value = failure?.status === 409;
            error.value = message(failure, '无法导出完整批注。');
        }
    } finally {
        if (!operation.signal.aborted) commentExportBusy.value = false;
    }
}

/** 导出显式链接目标文本与来源，遵循通用 CSV 转义。@author WangYunL */
function exportHyperlinkCsv() {
    const rows = [['来源工作表', '表状态', '来源范围', '链接类型', '链接来源', '链接目标与说明', '目标工作表', '目标首格',
        '地址来源工作表', '地址来源单元格', '目标范围', '清单截断']];
    const lookup = cellReport.value;
    if (lookup) rows[0].push('查询目标工作表', '查询目标单元格');
    for (const item of matched.value) {
        const row = [item.sheet, visibilityLabel[item.visibility], item.range, item.type, item.source, item.settings,
            item.targetSheet, item.targetAnchor, item.addressSourceSheet, item.addressSourceCell, item.targetRange,
            activeReport.value.truncated ? '是' : '否'];
        if (lookup) row.push(lookup.lookupSheet, lookup.address);
        rows.push(row);
    }
    const output = new Blob([encodeComparisonCsv(rows)], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(output, comparisonExportName(file.value.name, '-链接清单.csv'));
}

/** 条件格式导出包含每表的实际顺序和保存的优先级。@author WangYunL */
function exportConditionalCsv() {
    const rows = [['工作表', '表状态', '适用范围', '规则类型', '执行次序', '优先级', '命中后停止', '前置停止规则次序',
        '规则设置', '失效引用位置', '外部工作簿引用', '清单截断']];
    const address = cellReport.value?.address;
    if (address) rows[0].push('查询单元格');
    for (const rule of matched.value) {
        const row = [rule.sheet, visibilityLabel[rule.visibility], rule.range, rule.type, rule.position, rule.priority,
            rule.stopIfTrue ? '是' : '否', rule.precedingStopPosition ?? '', rule.settings, rule.referenceIssues?.join('、') ?? '',
            rule.externalDependencies?.join('\n') ?? '', activeReport.value.truncated ? '是' : '否'];
        if (address) row.push(address);
        rows.push(row);
    }
    const output = new Blob([encodeComparisonCsv(rows)], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(output, comparisonExportName(file.value.name, '-条件格式规则.csv'));
}

onBeforeUnmount(cancel);
defineExpose({ show });
</script>

<style scoped>
/* 表格在窄屏独立滚动，验证条件保留原有换行。@author WangYunL */
.validation-check__filters { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 12px; margin: 8px 0; }
.validation-check__filters label { display: inline-flex; align-items: center; gap: 5px; }
.validation-check__filters input, .validation-check__filters select { max-width: 12rem; min-width: 0; }
.validation-check__table { overflow: auto; max-height: min(52vh, 520px); }
.validation-check__table table { width: 100%; min-width: 560px; border-collapse: collapse; }
.validation-check__table th, .validation-check__table td { padding: 6px 8px; text-align: start; vertical-align: top; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; white-space: pre-wrap; }
.validation-check__table td:last-child { min-width: 72px; }
.validation-check__table small { display: block; color: var(--office-muted); }
.validation-check__table .validation-check__issue { color: var(--el-color-danger); }
.validation-check__viewer { height: min(58vh, 660px); min-height: 240px; }
.validation-check__comment { max-height: 56vh; overflow: auto; padding: 10px; border: 1px solid var(--office-line); border-radius: 6px; white-space: pre-wrap; overflow-wrap: anywhere; font: inherit; }
</style>
