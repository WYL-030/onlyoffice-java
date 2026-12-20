<template>
    <ElDialog v-model="visible" title="PDF 页面版式对照" class="document-dialog"
        width="min(850px, calc(100% - 24px))" append-to-body destroy-on-close @closed="afterClosed">
        <p v-if="loading" role="status">正在检查页面版式（{{ scanned }} / {{ total }} 页）…</p>
        <p v-else-if="failed" class="document-dialog__error" role="alert">暂时无法读取版式，请关闭后重试。</p>
        <template v-else-if="report">
            <p v-if="report.partial" role="alert">部分页面或页码标签无法读取，相关条目标为待核对。</p>
            <p role="status">{{ changed }} 组有版式变化<span v-if="uncertain">，{{ uncertain }} 组待核对</span></p>
            <div class="layout-compare-filters">
                <label><input v-model="hideSame" type="checkbox"> 隐藏相同版式</label>
                <label>变化项
                    <select v-model="kind" aria-label="筛选页面版式变化项">
                        <option value="">全部变化项</option>
                        <option v-for="option in kindOptions" :key="option.label" :value="option.label" :disabled="!option.count">
                            {{ option.label }}（{{ option.count }}）
                        </option>
                    </select>
                </label>
            </div>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div v-if="rows.length" class="layout-compare-scroll">
                <table class="layout-compare-table" aria-label="原稿和新版 PDF 页面版式">
                    <thead>
                        <tr>
                            <th scope="col">变化</th>
                            <th v-for="file in files" :key="file.key" scope="col">{{ file.label }}<small>{{ file.name }}</small></th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr v-for="row in shown" :key="(row.original?.number || '') + ':' + (row.revised?.number || '')">
                            <th scope="row">{{ row.status }}<small v-if="row.changed.length">{{ row.changed.join('、') }}</small></th>
                            <td v-for="(side, index) in comparisonKeys" :key="side">
                                <template v-if="row[side]">
                                    <button type="button" class="button button--quiet"
                                        :aria-label="files[index].label + '第 ' + row[side].number + ' 页'"
                                        @click="go(files[index].key, row[side].number)">第 {{ row[side].number }} 页</button>
                                    <span v-if="row[side].label">标签 {{ row[side].label }}</span>
                                    <template v-if="row[side].readable">
                                        <div>{{ row[side].format }} · {{ pageOrientations[row[side].orientation] }}</div>
                                        <small>可视尺寸 {{ mm(row[side].width) }} × {{ mm(row[side].height) }} mm · 旋转 {{ row[side].rotation }}°</small>
                                        <small v-if="row[side].origin">可视框原点 {{ row[side].origin.map(mm).join('、') }} mm</small>
                                        <small>页单位 {{ row[side].userUnit }}</small>
                                    </template>
                                    <small v-else>版式不可读取</small>
                                </template>
                                <span v-else>—</span>
                            </td>
                        </tr>
                    </tbody>
                </table>
            </div>
            <div v-if="pageCount > 1" class="layout-compare-pages" role="group" aria-label="版式差异分页">
                <ElButton :disabled="index <= 1" @click="index--">上一组</ElButton>
                <span>{{ index }} / {{ pageCount }}</span>
                <ElButton :disabled="index >= pageCount" @click="index++">下一组</ElButton>
            </div>
            <p v-if="!rows.length">没有符合条件的版式差异。</p>
        </template>
        <template #footer>
            <ElButton v-if="hasSummary" @click="backToSummary">返回检查汇总</ElButton>
            <ElButton @click="visible = false">{{ loading ? '取消' : '关闭' }}</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { usePdfInspectionDetail } from '@/hooks/usePdfInspectionDetail.js';
import { pageOrientations } from '@/utils/pdfPageLayout.js';
import { comparePdfPageLayouts, pdfLayoutChangeKinds } from '@/utils/pdfPageLayoutComparison.js';

/** 版式按正文页对检查，按页定位并与专项汇总共用结果。@author WangYunL */
const props = defineProps({ locate: { type: Function, required: true } });
const { visible, loading, failed, files, report, scanned, total, hasSummary, showDetail, backToSummary, afterClosed } =
    usePdfInspectionDetail(comparePdfPageLayouts);
const comparisonKeys = ['original', 'revised'];
const hideSame = ref(true);
const kind = ref('');
const notice = ref('');
const index = ref(1);
const pageSize = 25;
/** 按已确认的变化项计数，同一页对可同时命中多个变化项。@author WangYunL */
const kindOptions = computed(() => Object.values(pdfLayoutChangeKinds).map(label => ({
    label, count: report.value?.rows.filter(row => row.changed.includes(label)).length || 0
})));
const rows = computed(() => (report.value?.rows || []).filter(row =>
    (!hideSame.value || row.status !== '相同') && (!kind.value || row.changed.includes(kind.value))));
const changed = computed(() => report.value?.rows.filter(row => ['新增', '删除', '修改'].includes(row.status)).length || 0);
const uncertain = computed(() => report.value?.rows.filter(row => row.uncertain).length || 0);
const pageCount = computed(() => Math.ceil(rows.value.length / pageSize));
const shown = computed(() => rows.value.slice((index.value - 1) * pageSize, index.value * pageSize));
watch([hideSame, kind], () => { index.value = 1; });

function mm(value) { return value.toFixed(2); }

function show(sides, documents, pagePairs, summary) {
    hideSame.value = true;
    kind.value = '';
    index.value = 1;
    notice.value = '';
    return showDetail(sides, documents, pagePairs, summary);
}

function go(side, page) {
    if (props.locate(side, page)) visible.value = false;
    else notice.value = '该页不在当前比较页段内。';
}

defineExpose({ show });
</script>

<style scoped>
/* 列表在弹窗内部滚动，物理页与有效可视框在同一列展示。@author WangYunL */
.layout-compare-filters { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 16px; }
.layout-compare-filters select { max-width: 100%; padding: 4px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 5px; }
.layout-compare-scroll { max-height: 52dvh; overflow: auto; margin-top: 8px; border: 1px solid var(--office-line); }
.layout-compare-table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.layout-compare-table :is(th, td) { padding: 7px; text-align: start; vertical-align: top; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.layout-compare-table thead th { position: sticky; top: 0; background: var(--office-surface); }
.layout-compare-table thead th:first-child { width: 18%; }
.layout-compare-table small { display: block; color: var(--office-muted); }
.layout-compare-pages { display: flex; justify-content: center; align-items: center; gap: 8px; margin-top: 8px; }
</style>
