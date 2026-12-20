<template>
    <ElDialog v-model="visible" title="筛选更新时间" class="document-dialog" width="min(460px, calc(100% - 24px))"
        append-to-body destroy-on-close>
        <form class="updated-date__form" @submit.prevent="apply">
            <p class="form-help">按北京时间筛选，包含所选日期当天。可只填写一端。</p>
            <div class="updated-date__inputs">
                <label>起始日期 <input v-model="from" type="date" min="0001-01-01" max="9999-12-31"
                    :aria-invalid="reversed" :aria-describedby="reversed ? 'updated-date-error' : undefined"></label>
                <label>结束日期 <input v-model="to" type="date" min="0001-01-01" max="9999-12-31"
                    :aria-invalid="reversed" :aria-describedby="reversed ? 'updated-date-error' : undefined"></label>
            </div>
            <p v-if="reversed" id="updated-date-error" class="document-dialog__error" role="alert">结束日期须等于或晚于起始日期。</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" @click="clear">清除日期</ElButton>
                <ElButton native-type="button" @click="visible = false">取消</ElButton>
                <ElButton native-type="submit" type="primary" :disabled="reversed">应用日期</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script setup>
import { computed, ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';

/** 草稿仅在应用时同步到文件列表，关闭后放弃未提交的修改。@author WangYunL */
const emit = defineEmits(['apply']);
const visible = ref(false);
const from = ref('');
const to = ref('');
const reversed = computed(() => Boolean(from.value && to.value && from.value > to.value));

function show(range) {
    from.value = range.from;
    to.value = range.to;
    visible.value = true;
}

function apply() {
    if (!reversed.value) commit(from.value, to.value);
}

function clear() {
    commit('', '');
}

function commit(first, last) {
    emit('apply', { from: first, to: last });
    visible.value = false;
}

defineExpose({ show });
</script>

<style scoped>
.updated-date__form, .updated-date__inputs { display: grid; gap: 10px; }
.updated-date__form p { margin: 0; }
.updated-date__inputs { grid-template-columns: repeat(auto-fit, minmax(120px, 1fr)); }
.updated-date__inputs label { display: grid; gap: 4px; }
.updated-date__inputs input {
    min-width: 0; padding: 6px 8px; border: 1px solid var(--office-line); border-radius: 6px;
    color: var(--office-ink); background: var(--office-surface);
}
</style>
