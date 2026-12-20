<template>
<dialog ref="batchDialog" class="workspace-dialog report-dialog" aria-labelledby="report-batch-title" @cancel="working && $event.preventDefault()">
    <form class="dialog-content" @submit.prevent="runBatch">
        <header class="dialog-header"><h2 id="report-batch-title">批量复核</h2><el-button :disabled="working" @click="batchDialog.close()">关闭</el-button></header>
        <div class="form-grid">
            <label>复核结论<select v-model="decision" :disabled="working"><option value="pass">通过</option><option value="reject">驳回</option></select></label>
            <label>复核意见<textarea v-model.trim="comment" rows="3" maxlength="500" :required="decision === 'reject'" :disabled="working"></textarea></label>
        </div>
        <ul class="revision-list report-print-queue"><li v-for="row in batch" :key="row.id"><strong>{{ row.title }}</strong><span>{{ row.result }}</span></li></ul>
        <div class="report-dialog__footer"><el-button type="primary" native-type="submit" :disabled="batch.every(row => row.done)" :loading="working">提交复核</el-button></div>
    </form>
</dialog>
</template>

<script>
import { ref } from 'vue';
import { message, post } from '@/api/http.js';
import { reportPath } from '@/utils/reportModel.js';

/** 批量复核逐份提交并记录每份报告的处理结果。@author WangYunL */
export default {
    name: "ReportBatchReviewDialog",
    emits: ['reviewed'],
    setup(_, { emit, expose }) {
        const batchDialog = ref(null);
        const batch = ref([]);
        const decision = ref('pass');
        const comment = ref('');
        const working = ref(false);

        function open(rows) {
            if (working.value || !batchDialog.value || !rows.length) return;
            batch.value = rows.map(({ id, title }) => ({ id, title, result: '等待复核', done: false }));
            decision.value = 'pass';
            comment.value = '';
            if (!batchDialog.value.open) batchDialog.value.showModal();
        }

        async function runBatch() {
            const pending = batch.value.filter((row) => !row.done);
            if (working.value || !pending.length) return;
            working.value = true;
            const review = { decision: decision.value, comment: comment.value };
            try {
                for (const row of pending) {
                    row.result = '正在复核…';
                    try {
                        await post(`${reportPath(row.id)}/review`, review);
                        row.result = review.decision === 'pass' ? '复核通过' : '已驳回';
                    } catch (error) {
                        row.result = message(error, '复核结果待确认，请刷新报告后核对。');
                    } finally {
                        row.done = true;
                    }
                }
                emit('reviewed');
            } finally {
                working.value = false;
            }
        }

        expose({ open });
        return { batchDialog, batch, decision, comment, working, runBatch };
    }
};
</script>
