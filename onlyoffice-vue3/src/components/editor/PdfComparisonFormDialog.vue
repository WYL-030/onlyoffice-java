<template>
    <ElDialog v-model="visible" title="PDF 表单字段对照" class="document-dialog"
        width="min(900px, calc(100% - 24px))" append-to-body destroy-on-close @closed="afterClosed">
        <p v-if="loading" role="status">正在读取两份 PDF 的表单字段…</p>
        <p v-else-if="failed" class="document-dialog__error" role="alert">暂时无法读取表单字段，请关闭后重试。</p>
        <p v-else-if="report?.restricted" role="status">至少一份 PDF 的权限设置限制复制内容，无法比较表单字段。</p>
        <template v-else-if="report">
            <p v-if="report.partial" role="alert">部分页内控件未能读取，必填设置与位置可能不完整。</p>
            <p v-if="report.rows.length" role="status">{{ changeCount }} 项有变化<span v-if="uncertainCount">，{{ uncertainCount }} 项含未核对的值</span></p>
            <div v-if="report.rows.length" class="form-compare-tools">
                <label>查找字段 <input v-model.trim="query" type="search" maxlength="160"></label>
                <label><input v-model="changedOnly" type="checkbox"> 隐藏相同字段</label>
            </div>
            <p v-if="notice" role="status">{{ notice }}</p>
            <p v-if="hasSignature" class="form-help">签名栏仅比较字段信息。</p>
            <div v-if="rows.length" class="form-compare-scroll">
                <table class="form-compare-table" aria-label="原稿和新版 PDF 表单字段">
                    <thead>
                        <tr>
                            <th scope="col">字段</th>
                            <th v-for="file in files" :key="file.key" scope="col">{{ file.label }}<small>{{ file.name }}</small></th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr v-for="row in rows" :key="row.name">
                            <th scope="row">{{ row.name || '未命名字段' }}<small>{{ row.status }}</small></th>
                            <td v-for="file in files" :key="file.key">
                                <template v-if="row[file.key].count">
                                    <dl>
                                        <template v-for="detail in row.details" :key="detail.label">
                                            <dt>{{ detail.label }}</dt>
                                            <dd :class="{ 'field-compare-changed': detail.changed }">{{ detail[file.key] || '—' }}</dd>
                                        </template>
                                    </dl>
                                    <div class="form-compare-pages" :class="{ 'field-compare-changed': row.locationsChanged }">
                                        <span>控件 {{ row[file.key].count }} 个</span>
                                        <button v-for="page in row[file.key].pages" :key="page" type="button" class="button button--quiet"
                                            :aria-label="file.label + '第 ' + page + ' 页'" @click="go(file.key, page)">第 {{ page }} 页</button>
                                    </div>
                                </template>
                                <span v-else>—</span>
                            </td>
                        </tr>
                    </tbody>
                </table>
            </div>
            <p v-else-if="report.rows.length">没有符合条件的字段。</p>
            <p v-else>两份 PDF 均未发现可对照的 AcroForm 字段。</p>
        </template>
        <template #footer>
            <ElButton v-if="hasSummary" @click="backToSummary">返回检查汇总</ElButton>
            <ElButton @click="visible = false">{{ loading ? '取消' : '关闭' }}</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, ref } from 'vue';
import { usePdfInspectionDetail } from '@/hooks/usePdfInspectionDetail.js';
import { ElButton, ElDialog } from 'element-plus';
import { comparePdfForms } from '@/utils/pdfFormComparison.js';

/** 弹窗复用当前 PDF 快照，定位按钮回到页对。@author WangYunL */
const props = defineProps({ locate: { type: Function, required: true } });
const { visible, loading, failed, files, report, hasSummary, showDetail, backToSummary, afterClosed } =
    usePdfInspectionDetail(comparePdfForms);
const changedOnly = ref(false);
const query = ref('');
const notice = ref('');
const changeCount = computed(() => report.value?.rows?.filter(row => ['新增', '删除', '修改'].includes(row.status)).length || 0);
const uncertainCount = computed(() => report.value?.rows?.filter(row => row.uncertain).length || 0);
const hasSignature = computed(() => report.value?.rows?.some(row => row.details.some(detail =>
    detail.label === '类型' && (detail.left.includes('签名栏') || detail.right.includes('签名栏')))));
const rows = computed(() => {
    const needle = query.value.toLocaleLowerCase();
    return (report.value?.rows || []).filter(row =>
        (!changedOnly.value || row.status !== '相同') && row.name.toLocaleLowerCase().includes(needle));
});
function show(sides, documents, pagePairs, summary) {
    changedOnly.value = false;
    query.value = '';
    notice.value = '';
    return showDetail(sides, documents, pagePairs, summary);
}

function go(side, page) {
    if (props.locate(side, page)) visible.value = false;
    else notice.value = '该字段所在页不在当前比较页段内。';
}

defineExpose({ show });
</script>

<style scoped>
/* 字段内容完整换行，各侧保留型号、填值和页码。@author WangYunL */
.form-compare-tools, .form-compare-pages { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; }
.form-compare-tools { margin-bottom: 8px; }
.form-compare-tools input[type=search] { max-width: 45vw; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); }
.form-compare-scroll { max-height: 52dvh; overflow: auto; border: 1px solid var(--office-line); }
.form-compare-table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.form-compare-table :is(th, td) { padding: 7px; text-align: start; vertical-align: top; border-bottom: 1px solid var(--office-line); overflow-wrap: anywhere; }
.form-compare-table thead th { position: sticky; top: 0; background: var(--office-surface); }
.form-compare-table thead th:first-child { width: 20%; }
.form-compare-table small { display: block; color: var(--office-muted); }
.form-compare-table dl { display: grid; grid-template-columns: auto minmax(0, 1fr); gap: 3px 6px; margin: 0 0 6px; }
.form-compare-table dd { margin: 0; white-space: pre-wrap; }
.field-compare-changed { background: var(--el-color-primary-light-9); }
</style>
