<template>
    <ElDialog v-model="visible" title="差异分布" width="min(900px, calc(100% - 28px))" class="document-dialog"
        append-to-body destroy-on-close @closed="emit('closed')">
        <p class="difference-overview__summary">
            当前区域、关键词和差额范围内共 {{ rows.length }} 处差异。点数量查看明细。
        </p>
        <div v-if="rows.length" class="difference-overview__tabs" role="group" aria-label="差异分布维度">
            <ElButton :aria-pressed="dimension === 'sheet'" @click="dimension = 'sheet'">按工作表</ElButton>
            <ElButton :aria-pressed="dimension === 'group'" @click="dimension = 'group'">{{ recordMode ? '按字段' : '按列' }}</ElButton>
        </div>
        <div v-if="groups.length && dimension === 'sheet'" class="difference-overview__body">
            <table aria-label="各工作表差异分布">
                <thead>
                    <tr><th scope="col">工作表</th><th scope="col">差异数</th><th scope="col">按类型查看</th></tr>
                </thead>
                <tbody>
                    <tr v-for="group in groups" :key="group.id">
                        <th scope="row">{{ group.name }}</th>
                        <td>
                            <button type="button" :aria-label="`${group.name} 全部 ${group.total} 处差异`"
                                @click="choose(group.id)">{{ group.total }}</button>
                        </td>
                        <td>
                            <div class="difference-overview__kinds">
                                <button v-for="entry in group.kinds" :key="entry.kind" type="button"
                                    :aria-label="`${group.name} ${entry.label} ${entry.count} 处差异`"
                                    @click="choose(group.id, entry.kind)">{{ entry.label }} {{ entry.count }}</button>
                            </div>
                        </td>
                    </tr>
                </tbody>
            </table>
        </div>
        <div v-else-if="groupCounts.length" class="difference-overview__body">
            <table class="difference-overview__group-table" :aria-label="recordMode ? '各字段差异分布' : '各列差异分布'">
                <thead>
                    <tr><th scope="col">工作表</th><th scope="col">{{ recordMode ? '字段或范围' : '列或范围' }}</th><th scope="col">差异数</th></tr>
                </thead>
                <tbody>
                    <tr v-for="item in groupCounts" :key="item.key">
                        <th scope="row">{{ item.sheetName }}</th>
                        <td>{{ item.group.label }}</td>
                        <td><button type="button" :aria-label="`${item.sheetName} ${item.group.label} ${item.count} 处差异`"
                            @click="choose(item.sheet, '', item.group)">{{ item.count }}</button></td>
                    </tr>
                </tbody>
            </table>
        </div>
        <p v-else role="status">当前范围内没有差异。可返回调整区域、关键词或差额。</p>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton type="primary" :disabled="!rows.length" @click="choose('')">查看当前范围全部差异</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { workbookDifferenceGroupCounts } from '@/utils/workbookComparisonGroups.js';

/** 汇总已加载的差异，每条只计入一次总数，类型沿用明细支持的筛选项。@author WangYunL */
const props = defineProps({
    rows: { type: Array, required: true },
    labels: { type: Object, required: true },
    sheetLabel: { type: Function, required: true },
    secondaryKind: { type: Function, required: true },
    groupFor: { type: Function, required: true },
    recordMode: Boolean
});
const emit = defineEmits(['pick', 'closed']);
const visible = defineModel({ type: Boolean, default: false });
const dimension = ref('sheet');
const groupCounts = computed(() => dimension.value === 'group'
    ? workbookDifferenceGroupCounts(props.rows, props.groupFor, props.sheetLabel) : []);
const groups = computed(() => {
    const counts = new Map();
    for (const row of props.rows) {
        if (!counts.has(row.sheetId)) counts.set(row.sheetId, { total: 0, byKind: new Map() });
        const group = counts.get(row.sheetId);
        group.total++;
        const extra = props.secondaryKind(row);
        for (const kind of new Set([row.kind, extra])) {
            if (kind && Object.hasOwn(props.labels, kind)) group.byKind.set(kind, (group.byKind.get(kind) || 0) + 1);
        }
    }
    return [...counts].map(([id, group]) => ({
        id, name: props.sheetLabel(id), total: group.total,
        kinds: [...group.byKind].map(([kind, count]) => ({ kind, count, label: props.labels[kind] }))
            .sort((left, right) => right.count - left.count)
    })).sort((left, right) => right.total - left.total || left.id - right.id);
});

function choose(sheet, kind = '', group = null) {
    emit('pick', { sheet, kind, group });
    visible.value = false;
}
</script>

<style scoped>
/* 数量和类型直接作为筛选按钮，窄屏时类型自动换行。@author WangYunL */
.difference-overview__summary { margin: 0 0 12px; color: var(--office-muted); }
.difference-overview__tabs { display: flex; gap: 6px; margin-bottom: 8px; }
.difference-overview__tabs :deep(.el-button + .el-button) { margin: 0; }
.difference-overview__tabs :deep(button[aria-pressed=true]) { color: var(--office-accent); border-color: var(--office-accent); }
.difference-overview__body { max-height: 54dvh; overflow: auto; border: 1px solid var(--office-line); border-radius: 8px; }
.difference-overview__body table { width: 100%; border-collapse: separate; border-spacing: 0; table-layout: fixed; }
.difference-overview__body :is(th, td) { padding: 8px; text-align: start; vertical-align: top; overflow-wrap: anywhere; }
.difference-overview__body thead { position: sticky; top: 0; background: var(--office-table-head); }
.difference-overview__body thead th:first-child { width: 25%; }
.difference-overview__body thead th:nth-child(2) { width: 4em; }
.difference-overview__body .difference-overview__group-table thead th:nth-child(2) { width: auto; }
.difference-overview__group-table thead th:last-child { width: 5em; }
.difference-overview__body tbody tr + tr > * { border-top: 1px solid var(--office-line); }
.difference-overview__kinds { display: flex; flex-wrap: wrap; gap: 6px; }
.difference-overview__body button {
    max-width: 100%; border: 1px solid var(--office-line); border-radius: 5px; padding: 3px 7px;
    color: var(--office-accent); background: var(--office-surface); font: inherit; cursor: pointer; overflow-wrap: anywhere;
}
.difference-overview__body button:hover { background: var(--office-accent-soft); }
</style>
