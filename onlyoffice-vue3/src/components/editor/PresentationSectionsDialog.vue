<template>
    <ElDialog v-model="visible" title="幻灯片章节对照" class="document-dialog"
        width="min(900px, calc(100% - 24px))" append-to-body destroy-on-close>
        <p v-if="rows === null" role="status">有一侧的章节不能完整读取，请核对源演示文稿。</p>
        <template v-else>
            <p role="status">{{ changes }} 处章节变化，共 {{ rows.length }} 组。</p>
            <label><input v-model="hideSame" type="checkbox"> 只看变化</label>
            <p v-if="notice" role="status">{{ notice }}</p>
            <div v-if="shown.length" class="section-compare-scroll">
                <table class="section-compare-table" aria-label="原稿和新版章节">
                    <thead>
                        <tr><th scope="col">变化</th><th v-for="file in files" :key="file.key" scope="col">
                            {{ file.label }}<small>{{ file.name }}</small>
                        </th></tr>
                    </thead>
                    <tbody>
                        <tr v-for="(row, index) in shown" :key="index">
                            <th scope="row">{{ row.status }}<small v-if="row.changes.length">{{ row.changes.join('、') }}</small></th>
                            <td v-for="file in files" :key="file.key">
                                <template v-if="row[file.key]">
                                    <div>{{ sectionName(row[file.key]) }}</div>
                                    <div v-if="row[file.key].pages.length" class="section-compare-pages">
                                        <button v-for="page in row[file.key].pages" :key="page" type="button"
                                            class="button button--quiet" :aria-label="file.label + '第 ' + page + ' 张幻灯片'"
                                            @click="go(file.key, page)">{{ page }}</button>
                                    </div>
                                    <small v-else>空章节</small>
                                </template>
                                <span v-else>—</span>
                            </td>
                        </tr>
                    </tbody>
                </table>
            </div>
            <p v-else>没有符合条件的章节。</p>
        </template>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton :disabled="!shown.length" @click="download">下载当前章节清单 CSV</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { comparePresentationSections } from '@/utils/presentationSections.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 章节清单共享全篇配页，点击源页码打开实际幻灯片对。@author WangYunL */
const props = defineProps({ locate: { type: Function, required: true } });
const visible = ref(false);
const hideSame = ref(true);
const notice = ref('');
const files = shallowRef([]);
const rows = shallowRef(null);
const changes = computed(() => rows.value?.filter(row => row.status !== '相同').length || 0);
const shown = computed(() => (rows.value || []).filter(row => !hideSame.value || row.status !== '相同'));
const sectionName = section => section ? section.name || '未命名章节' : '';

function show(sides, sections, pairs) {
    files.value = sides;
    rows.value = comparePresentationSections(sections.left, sections.right, pairs);
    hideSame.value = changes.value > 0;
    notice.value = '';
    visible.value = true;
}

function go(side, page) {
    if (props.locate(side, page)) visible.value = false;
    else notice.value = '该幻灯片超出当前比较页段，调整比较页段后可定位。';
}

function download() {
    const [original, revised] = files.value;
    const cells = [['状态', '变化项', '原稿文件', '原稿章节', '原稿幻灯片', '新版文件', '新版章节', '新版幻灯片'],
        ...shown.value.map(row => [row.status, row.changes.join('、'), original.name, sectionName(row.left), row.left?.pages.join('、'),
            revised.name, sectionName(row.right), row.right?.pages.join('、')])];
    downloadComparisonBlob(new Blob([encodeComparisonCsv(cells)], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(revised.name, '-幻灯片章节对照.csv'));
}

defineExpose({ show });
</script>

<style scoped>
/* 页码按钮保留实际成员顺序，长章名及文件名允许在单元格中换行。@author WangYunL */
.section-compare-scroll { max-height: 52dvh; margin-top: 8px; overflow: auto; border: 1px solid var(--office-line); }
.section-compare-table { width: 100%; min-width: 360px; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.section-compare-table :is(th, td) { padding: 8px; text-align: start; vertical-align: top; overflow-wrap: anywhere; border-bottom: 1px solid var(--office-line); }
.section-compare-table thead th { position: sticky; top: 0; background: var(--office-surface); }
.section-compare-table th:first-child { width: 18%; }
.section-compare-table small { display: block; color: var(--office-muted); }
.section-compare-pages { display: flex; flex-wrap: wrap; gap: 4px; margin-top: 5px; }
</style>
