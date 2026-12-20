<template>
    <ElDialog v-model="visible" title="PDF 页面顺序检查" class="document-dialog"
        width="min(720px, calc(100% - 24px))" append-to-body destroy-on-close>
        <p role="status">唯一匹配 {{ result.matched }} 页，{{ result.rows.length }} 页的相对顺序有变化。</p>
        <p>以整份 PDF 中画面、尺寸和文字一致的唯一页面为依据，跳过空白页和重复页。</p>
        <p v-if="notice" role="status">{{ notice }}</p>
        <div v-if="result.rows.length" class="pdf-order-scroll">
            <table class="pdf-order-table" aria-label="页面顺序变化">
                <thead>
                    <tr>
                        <th v-for="file in files" :key="file.key" scope="col">{{ file.label }}<small>{{ file.name }}</small></th>
                        <th scope="col">先后关系反转</th>
                        <th scope="col">操作</th>
                    </tr>
                </thead>
                <tbody>
                    <tr v-for="row in result.rows" :key="row.left">
                        <td>第 {{ row.left }} 页</td>
                        <td>第 {{ row.right }} 页</td>
                        <td>{{ row.crossings }} 页</td>
                        <td>
                            <button type="button" class="button button--quiet"
                                :aria-label="`并排核对原稿第 ${row.left} 页和新版第 ${row.right} 页`"
                                @click="openPair(row)">并排核对</button>
                        </td>
                    </tr>
                </tbody>
            </table>
        </div>
        <p v-else-if="result.matched < 2">可匹配的页面不足，无法判断相对顺序。</p>
        <p v-else>匹配页的相对顺序一致。</p>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton :disabled="!result.rows.length" @click="download">下载顺序变化 CSV</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { comparePdfPageOrder } from '@/utils/pdfPageOrderComparison.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 复用当前快照的页面摘要和正文对照入口。@author WangYunL */
const props = defineProps({ locate: { type: Function, required: true } });
const visible = ref(false);
const notice = ref('');
const files = shallowRef([]);
const result = shallowRef({ matched: 0, rows: [] });

function show(sides, stamps) {
    notice.value = '';
    files.value = sides;
    result.value = comparePdfPageOrder(stamps);
    visible.value = true;
}

function openPair(row) {
    if (props.locate(row)) visible.value = false;
    else notice.value = '该页对超出当前比较页段，调整比较页段后可并排核对。';
}

function download() {
    const [original, revised] = files.value;
    const cells = [['原稿文件', '原稿物理页', '新版文件', '新版物理页', '先后关系反转页数'],
        ...result.value.rows.map(row => [original.name, row.left, revised.name, row.right, row.crossings])];
    downloadComparisonBlob(new Blob([encodeComparisonCsv(cells)], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(revised.name, '-PDF页面顺序变化.csv'));
}

defineExpose({ show });
</script>

<style scoped>
/* 文件名可换行，表格在窄屏幕内横向滚动。@author WangYunL */
.pdf-order-scroll { max-height: 50dvh; overflow: auto; border: 1px solid var(--office-line); }
.pdf-order-table { width: 100%; min-width: 380px; border-collapse: separate; border-spacing: 0; }
.pdf-order-table :is(th, td) { padding: 8px; text-align: start; overflow-wrap: anywhere; border-bottom: 1px solid var(--office-line); }
.pdf-order-table thead th { position: sticky; top: 0; background: var(--office-surface); }
.pdf-order-table td:last-child { white-space: nowrap; }
.pdf-order-table small { display: block; color: var(--office-muted); }
</style>
