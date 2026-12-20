<template>
    <ElDropdown trigger="click" :disabled="restoring || !hasArchive" @command="restore">
        <button type="button" class="button button--quiet" :disabled="restoring || !hasArchive">
            {{ restoring ? '正在恢复副本…' : '恢复为副本' }}
        </button>
        <template #dropdown>
            <!-- 恢复入口使用历史图标，版本号继续显示在条目上。@author WangYunL -->
            <ElDropdownMenu>
                <ElDropdownItem v-if="original?.version" command="original"><WorkspaceIcon name="history" />恢复原稿 · 版本 {{ original.version }}</ElDropdownItem>
                <ElDropdownItem v-if="revised?.version" command="revised"><WorkspaceIcon name="history" />恢复新版 · 版本 {{ revised.version }}</ElDropdownItem>
            </ElDropdownMenu>
        </template>
    </ElDropdown>
    <button v-if="created" type="button" class="button button--quiet" :title="created.name" @click="$emit('edit-copy', created)">
        编辑恢复的副本
    </button>
</template>

<script setup>
import { ElDropdown, ElDropdownItem, ElDropdownMenu, ElMessage } from 'element-plus';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import { computed, onBeforeUnmount, ref } from 'vue';
import { message } from '@/api/http.js';
import { copyRevision, promptRevisionCopyName } from '@/utils/revisionCopy.js';

/** 确认命名后才恢复已选归档，始终创建文件库中的独立副本。@author WangYunL */
const props = defineProps({
    original: Object, revised: Object,
    title: { type: String, required: true }, refreshDocuments: Function
});
const emit = defineEmits(['feedback', 'edit-copy']);
const restoring = ref(false);
const created = ref(null);
const hasArchive = computed(() => Boolean(props.original?.version || props.revised?.version));
let disposed = false;

async function restore(side) {
    const source = side === 'original' ? props.original : props.revised;
    if (!source?.version || restoring.value) return;
    restoring.value = true;
    try {
        const name = await promptRevisionCopyName(props.title);
        if (!name || disposed) return;
        const file = await copyRevision(source, name);
        // 请求已经提交时，离开时间线仍会刷新文件库并反馈创建结果。@author WangYunL
        void props.refreshDocuments?.();
        if (disposed) {
            ElMessage.success(`已在文档库创建 ${file.name}`);
            return;
        }
        created.value = file;
        emit('feedback', `已创建 ${file.name}`, 'success');
    } catch (failure) {
        const detail = message(failure, '无法恢复历史文件，请重试。');
        if (disposed) ElMessage.error(detail);
        else emit('feedback', detail, 'error');
    } finally {
        restoring.value = false;
    }
}

onBeforeUnmount(() => { disposed = true; });
</script>
