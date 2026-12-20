<template>
    <ElDialog v-model="visible" title="重复文字改动" class="document-dialog"
        width="min(760px, calc(100% - 24px))" append-to-body destroy-on-close>
        <p role="status">{{ groups.length }} 组改动重复出现，可按组查看原始差异。</p>
        <div class="repeated-text-scroll">
            <table class="repeated-text-table" aria-label="重复文字改动分组">
                <thead><tr><th scope="col">原稿</th><th scope="col">新版</th><th scope="col">出现次数</th><th scope="col">操作</th></tr></thead>
                <tbody>
                    <tr v-for="group in shown" :key="group.id">
                        <td>{{ group.before || '—' }}</td>
                        <td>{{ group.after || '—' }}</td>
                        <td>{{ group.count }}</td>
                        <td><ElButton @click="apply(group.id)">在清单核对</ElButton></td>
                    </tr>
                </tbody>
            </table>
        </div>
        <template #footer>
            <ElPagination v-if="groups.length > pageSize" v-model:current-page="page"
                :page-size="pageSize" :total="groups.length" layout="prev, pager, next" />
            <ElButton @click="visible = false">关闭</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import { ElButton, ElDialog, ElPagination } from 'element-plus';

/** 分组显示已有摘要，按组进入原有差异清单逐处复核。@author WangYunL */
const props = defineProps({ groups: { type: Array, required: true } });
const visible = defineModel({ type: Boolean, default: false });
const emit = defineEmits(['choose']);
const pageSize = 20;
const page = ref(1);
const shown = computed(() => props.groups.slice((page.value - 1) * pageSize, page.value * pageSize));
watch(visible, opened => { if (opened) page.value = 1; });

function apply(id) {
    visible.value = false;
    emit('choose', id);
}
</script>

<style scoped>
/* 长摘要在单元格内换行，窄屏时表格可横向滚动。@author WangYunL */
.repeated-text-scroll { max-height: 52dvh; overflow: auto; border: 1px solid var(--office-line); }
.repeated-text-table { width: 100%; min-width: 400px; table-layout: fixed; border-collapse: separate; border-spacing: 0; }
.repeated-text-table :is(th, td) { padding: 8px; text-align: start; vertical-align: top; overflow-wrap: anywhere; border-bottom: 1px solid var(--office-line); }
.repeated-text-table thead th { position: sticky; top: 0; background: var(--office-surface); }
.repeated-text-table th:nth-child(3) { width: 72px; }
.repeated-text-table th:last-child { width: 112px; }
</style>
