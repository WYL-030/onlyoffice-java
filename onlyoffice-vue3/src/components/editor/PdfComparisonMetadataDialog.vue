<template>
    <ElDialog v-model="visible" :title="options.title" class="document-dialog"
        width="min(840px, calc(100% - 24px))" append-to-body destroy-on-close @closed="afterClosed">
        <p v-if="loading" role="status">正在读取两份 PDF 的属性…</p>
        <p v-else-if="failed" class="document-dialog__error" role="alert">暂时无法读取完整的 PDF 属性，请关闭后重试。</p>
        <template v-else>
            <p v-if="mode === 'print-preferences'">这里显示 PDF 保存的打印预设，实际打印选项由阅读器和设备决定。</p>
            <div class="metadata-tools">
                <p role="status">{{ differenceCount ? differenceCount + ' 项属性有差异' : '未发现属性差异' }}<span v-if="uncertainCount">，{{ uncertainCount }} 项待核对</span></p>
                <label><input v-model="changedOnly" type="checkbox"> 只看变化属性</label>
            </div>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div v-if="visibleRows.length" class="metadata-scroll">
                <table class="metadata-table" aria-label="原稿和新版 PDF 属性">
                    <thead>
                        <tr>
                            <th scope="col">属性</th>
                            <th v-for="file in files" :key="file.key" scope="col">{{ file.label }}<small>{{ file.name }}</small></th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr v-for="row in visibleRows" :key="row.key || row.label" :class="{ 'metadata-changed': differs(row) }">
                            <th scope="row">{{ row.label }} <small v-if="differs(row)">{{ row.status }}</small></th>
                            <td>{{ row.left || '—' }}
                                <button v-if="row.originalPage" type="button" class="button button--quiet"
                                    @click="go('left', row.originalPage)">定位原稿{{ options.target }}</button>
                            </td>
                            <td>{{ row.right || '—' }}
                                <button v-if="row.revisedPage" type="button" class="button button--quiet"
                                    @click="go('right', row.revisedPage)">定位新版{{ options.target }}</button>
                            </td>
                        </tr>
                    </tbody>
                </table>
            </div>
            <p v-else-if="changedOnly">当前没有变化属性。</p>
            <p v-else>未读取到可对照的属性。</p>
        </template>
        <template #footer>
            <ElButton v-if="hasSummary" @click="backToSummary">返回检查汇总</ElButton>
            <ElButton @click="visible = false">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, ref } from 'vue';
import { usePdfInspectionDetail } from '@/hooks/usePdfInspectionDetail.js';
import { ElButton, ElDialog } from 'element-plus';
import { comparePdfDocumentMetadata } from '@/utils/pdfDocumentMetadata.js';
import { comparePdfInitialView } from '@/utils/pdfInitialViewComparison.js';
import { comparePdfPrintPreferences } from '@/utils/pdfPrintPreferencesComparison.js';

/** 按物理 PDF 快照读取属性，比较结果独立于页段和画面筛选。@author WangYunL */
const props = defineProps({ mode: { type: String, default: 'metadata' }, locate: Function });
const detail = {
    metadata: { title: 'PDF 文档属性对照', read: comparePdfDocumentMetadata },
    'initial-view': { title: 'PDF 打开方式对照', target: '打开页', read: comparePdfInitialView },
    'print-preferences': { title: 'PDF 打印首选项对照', target: '打印起始页', read: comparePdfPrintPreferences }
};
const options = detail[props.mode];
const { visible, loading, failed, files, report, hasSummary, showDetail, backToSummary, afterClosed } =
    usePdfInspectionDetail(options.read);
const changedOnly = ref(false);
const notice = ref('');
const rows = computed(() => report.value?.rows || report.value || []);
const differs = row => Boolean(row.status && row.status !== '相同');
const differenceCount = computed(() => rows.value.filter(row => differs(row) && row.status !== '待核对').length);
const uncertainCount = computed(() => rows.value.filter(row => row.status === '待核对').length);
const visibleRows = computed(() => changedOnly.value ? rows.value.filter(differs) : rows.value);
function show(sides, documents, pagePairs, summary) {
    changedOnly.value = false;
    notice.value = '';
    return showDetail(sides, documents, pagePairs, summary);
}

/** 页面跳转仍按物理页进行，打开动作和视图只作为比较数据展示。@author WangYunL */
function go(side, page) {
    if (props.locate?.(side, page)) visible.value = false;
    else notice.value = '该页不在当前比较页段内。';
}

defineExpose({ show });
</script>

<style scoped>
/* 并排显示完整属性值，长内容可换行，标题在弹窗内滚动时保持可见。@author WangYunL */
.metadata-tools { display: flex; justify-content: space-between; align-items: baseline; gap: 8px; flex-wrap: wrap; }
.metadata-tools p { margin: 0 0 8px; }
.metadata-scroll { max-height: 52dvh; overflow: auto; border: 1px solid var(--office-line); }
.metadata-table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.metadata-table :is(th, td) { padding: 7px; text-align: start; vertical-align: top; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.metadata-table thead th { position: sticky; top: 0; background: var(--office-surface); }
.metadata-table thead th:first-child { width: 22%; }
.metadata-table thead small { display: block; color: var(--office-muted); }
.metadata-table tbody th small { color: var(--office-accent); }
.metadata-table td { white-space: pre-wrap; }
.metadata-table .metadata-changed { background: var(--el-color-primary-light-9); }
</style>
