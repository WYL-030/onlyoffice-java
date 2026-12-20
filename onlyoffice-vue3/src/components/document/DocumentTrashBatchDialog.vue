<template>
    <ElDialog v-model="visible" :title="title" width="min(560px, calc(100% - 28px))" class="document-dialog"
        append-to-body :show-close="!busy" :close-on-click-modal="!busy" :close-on-press-escape="!busy">
        <div class="document-dialog__stack">
            <p v-if="!attempted" class="form-help">
                {{ mode === 'move' ? '移入后文件会从文件库隐藏，限时分享暂停，可从回收站恢复。' : '恢复后文件会回到原来的位置。' }}
            </p>
            <p class="form-help" role="status">
                {{ attempted ? `已完成 ${completed} 项，待处理 ${pending.length} 项。` : `本次选择 ${pending.length} 个文件。` }}
            </p>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <ul class="trash-batch__files" aria-label="本批文件">
                <li v-for="item in pending" :key="item.id">
                    <strong>{{ item.name }}</strong>
                    <span v-if="issues.has(item.id)" class="document-dialog__error">{{ issues.get(item.id) }}</span>
                </li>
            </ul>
        </div>
        <template #footer>
            <div class="document-dialog__footer">
                <ElButton :disabled="busy" @click="visible = false">{{ attempted ? '关闭' : '取消' }}</ElButton>
                <ElButton :type="mode === 'move' ? 'danger' : 'primary'" :loading="busy" @click="submit">
                    {{ attempted ? '重试待处理项' : mode === 'move' ? '确认移入' : '确认恢复' }}
                </ElButton>
            </div>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, ref, shallowRef } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, post } from '@/api/http.js';
import { newOperation } from '@/utils/operationId.js';

/** 保留确认时的文件状态与操作标识，只重试尚未成功的条目。@author WangYunL */
const emit = defineEmits(['changed']);
const visible = ref(false);
const mode = ref('move');
const busy = ref(false);
const attempted = ref(false);
const completed = ref(0);
const pending = shallowRef([]);
const issues = shallowRef(new Map());
const error = ref('');
const title = computed(() => mode.value === 'move' ? '批量移入回收站' : '批量恢复文件');

function show(action, files) {
    if (!files.length || busy.value) return;
    mode.value = action;
    pending.value = files.map(file => ({
        id: file.id,
        name: file.name,
        data: action === 'move'
            ? { id: file.id, expectedName: file.name, expectedCycle: file.trashCycle || '', operationId: newOperation() }
            : { id: file.id, cycle: file.trashCycle }
    }));
    completed.value = 0;
    attempted.value = false;
    issues.value = new Map();
    error.value = '';
    visible.value = true;
}

async function submit() {
    if (busy.value || !pending.value.length) return;
    busy.value = true;
    attempted.value = true;
    error.value = '';
    try {
        const results = await post(`documents/trash/batch/${mode.value}`, { files: pending.value.map(item => item.data) });
        const byId = new Map(results.map(result => [result.id, result]));
        if (byId.size !== pending.value.length || pending.value.some(item => !byId.has(item.id))) {
            throw new Error('未能核对批量处理结果，请重试待处理项。');
        }
        const succeeded = pending.value.filter(item => byId.get(item.id).status === 204).map(item => item.id);
        issues.value = new Map(pending.value.filter(item => byId.get(item.id).status !== 204)
            .map(item => [item.id, byId.get(item.id).message || '文件暂未完成处理。']));
        pending.value = pending.value.filter(item => issues.value.has(item.id));
        completed.value += succeeded.length;
        if (succeeded.length) emit('changed', { action: mode.value, ids: succeeded });
        if (!pending.value.length) visible.value = false;
    } catch (failure) {
        error.value = message(failure, '批量处理暂不可用，请重试待处理项。');
    } finally {
        busy.value = false;
    }
}

defineExpose({ show });
</script>

<style scoped>
/* 在确认及失败状态显示完整文件名，多项时在弹窗内滚动。@author WangYunL */
.trash-batch__files { display: grid; gap: 8px; overflow: auto; max-height: 44dvh; margin: 0; padding-inline-start: 24px; }
.trash-batch__files li { padding-inline-end: 8px; overflow-wrap: anywhere; }
.trash-batch__files li span { display: block; margin-top: 3px; }
</style>
