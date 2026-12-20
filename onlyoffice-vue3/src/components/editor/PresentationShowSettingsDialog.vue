<template>
    <ElDialog v-model="visible" title="幻灯片放映设置" class="document-dialog"
        width="min(760px, calc(100% - 24px))" append-to-body destroy-on-close>
        <p role="status">{{ modified }} 项有变化<span v-if="uncertain">，{{ uncertain }} 项待核对</span>。</p>
        <div class="show-settings-scroll">
            <table class="show-settings-table" aria-label="原稿和新版放映设置">
                <thead>
                    <tr><th scope="col">设置</th><th v-for="side in sides" :key="side.key" scope="col">
                        {{ side.label }}<small>{{ side.name }}</small>
                    </th><th scope="col">状态</th></tr>
                </thead>
                <tbody>
                    <tr v-for="row in rows" :key="row.label">
                        <th scope="row">{{ row.label }}</th><td>{{ row.before }}</td><td>{{ row.after }}</td><td>{{ row.status }}</td>
                    </tr>
                </tbody>
            </table>
        </div>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton @click="download">下载放映设置 CSV</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { comparePresentationShowSettings } from '@/utils/presentationShowSettings.js';
import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';

/** 放映设置是全篇信息，单独查看和导出，不改变逐页配对结果。@author WangYunL */
const visible = ref(false);
const sides = shallowRef([]);
const rows = shallowRef([]);
const modified = computed(() => rows.value.filter(row => row.status === '修改').length);
const uncertain = computed(() => rows.value.filter(row => row.status === '待核对').length);

function show(files, settings, pairs) {
    sides.value = files;
    rows.value = comparePresentationShowSettings(settings.left, settings.right, pairs);
    visible.value = true;
}

function download() {
    const [before, after] = sides.value;
    const cells = [['设置', '原稿文件', '原稿值', '新版文件', '新版值', '状态'],
        ...rows.value.map(row => [row.label, before.name, row.before, after.name, row.after, row.status])];
    downloadComparisonBlob(new Blob([encodeComparisonCsv(cells)], { type: 'text/csv;charset=utf-8' }),
        comparisonExportName(after.name, '-放映设置对照.csv'));
}

defineExpose({ show });
</script>

<style scoped>
/* 长文件名和自定义页序可换行，窄视口保留两侧列。@author WangYunL */
.show-settings-scroll { overflow: auto; max-height: 52dvh; border: 1px solid var(--office-line); }
.show-settings-table { width: 100%; min-width: 390px; border-collapse: separate; border-spacing: 0; }
.show-settings-table :is(th, td) { padding: 8px; text-align: start; vertical-align: top; overflow-wrap: anywhere; border-bottom: 1px solid var(--office-line); }
.show-settings-table thead th { position: sticky; top: 0; background: var(--office-surface); }
.show-settings-table :is(th, td):last-child { white-space: nowrap; }
.show-settings-table small { display: block; color: var(--office-muted); }
</style>
