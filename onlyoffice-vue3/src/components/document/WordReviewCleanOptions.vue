<template>
    <fieldset :disabled="disabled" class="review-clean-choice">
        <legend>下载稿如何处理修订</legend>
        <label>
            <input v-model="action" type="radio" value="accept">
            <span><strong>接受全部修订</strong><small>保留新增，应用删除与格式变更</small></span>
        </label>
        <label>
            <input v-model="action" type="radio" value="reject">
            <span><strong>拒绝全部修订</strong><small>恢复修订前的文字与格式</small></span>
        </label>
    </fieldset>
    <label class="review-clean-flag">
        <input v-model="removeComments" type="checkbox" :disabled="disabled"> 删除下载稿中的批注
    </label>
</template>

<script setup>
/** 两处清稿入口使用相同的修订和批注用语。@author WangYunL */
defineProps({ disabled: Boolean });
const action = defineModel('action', { type: String, required: true });
const removeComments = defineModel('removeComments', { type: Boolean, required: true });
</script>

<style scoped>
.review-clean-choice { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; border: 0; padding: 0; margin: 0; min-width: 0; }
.review-clean-choice legend { margin: 0 0 6px; }
.review-clean-choice label, .review-clean-flag { display: flex; align-items: start; gap: 8px; overflow-wrap: anywhere; }
.review-clean-choice label { padding: 10px 12px; border: 1px solid var(--office-line); border-radius: 8px; }
.review-clean-choice input { flex: none; margin-top: 3px; }
.review-clean-choice small { display: block; margin-top: 4px; color: var(--office-muted); }
@media (max-width: 470px) {
    .review-clean-choice { grid-template-columns: minmax(0, 1fr); }
}
</style>
