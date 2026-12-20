<template>
<dialog ref="dialog" class="workspace-dialog report-dialog" aria-labelledby="report-action-title" @cancel="working && $event.preventDefault()">
    <form v-if="selected" :key="formKey" class="dialog-content" @submit.prevent="confirmAction">
        <header class="dialog-header"><h2 id="report-action-title">{{ action.title }}</h2><el-button :disabled="working" @click="dialog.close()">关闭</el-button></header>
        <p class="report-dialog__subject">{{ selected.title }}</p>
        <p v-if="mode === 'sign'" class="form-help">{{ signingHint }}</p>
        <div v-if="mode === 'replace'" class="form-grid">
            <label>修订文件<input name="file" type="file" :accept="selected.reportType === 'ngs' ? '.docx' : '.docx,.pdf'" required></label>
            <p class="form-help">上传后生成新版本，原文件保留在历史记录中。{{ selected.reportType === 'ngs' ? '请为新版本重新写入检测者签名。' : '' }}</p>
        </div>
        <div v-if="mode === 'review'" class="form-grid">
            <label>复核结论<select v-model="decision"><option value="pass">通过</option><option value="reject">驳回</option></select></label>
            <label>复核意见<textarea v-model.trim="comment" rows="3" maxlength="500" :required="decision === 'reject'"></textarea></label>
        </div>
        <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
        <div class="report-dialog__footer"><el-button type="primary" native-type="submit" :disabled="cannotSubmit" :loading="working">{{ action.title }}</el-button></div>
    </form>
</dialog>
</template>

<script>
import { computed, nextTick, ref } from 'vue';
import { message, post, request } from '@/api/http.js';
import { reportPath } from '@/utils/reportModel.js';

const actions = {
    review: { route: 'review', title: '提交复核结果', success: '复核结果已提交。' },
    sign: { route: 'detector-signature', title: '写入检测者签名', success: '检测者签名已写入文件。' },
    submit: { route: 'submit', title: '提交复核', success: '报告已提交复核。' },
    withdraw: { route: 'withdraw', title: '撤回复核', success: '复核已撤回。' },
    withdrawSubmission: { route: 'withdraw-submission', title: '撤回送审', success: '送审已撤回。' },
    replace: { route: 'replace-source-upload', title: '替换原件', success: '修订文件已保存为新版本。' }
};

/** 管理单份报告的确认表单，请求成功后通知报告列表刷新。@author WangYunL */
export default {
    name: "ReportActionDialog",
    emits: ['changed', 'notice'],
    setup(_, { emit, expose }) {
        const dialog = ref(null);
        const selected = ref(null);
        const mode = ref('');
        const formKey = ref(0);
        const decision = ref('pass');
        const comment = ref('');
        const signature = ref(null);
        const loadingSignature = ref(false);
        const error = ref('');
        const working = ref(false);
        const action = computed(() => actions[mode.value]);
        const cannotSubmit = computed(() => working.value || (mode.value === 'sign' && !signature.value?.available));
        const signingHint = computed(() => loadingSignature.value
            ? '正在读取签名资料…'
            : `签名人 ${signature.value?.doctorName || '请先维护我的签名资料'}`);

        async function open(row, type) {
            if (working.value || !Object.hasOwn(actions, type)) return;
            const sequence = ++formKey.value;
            selected.value = row;
            mode.value = type;
            decision.value = 'pass';
            comment.value = '';
            signature.value = null;
            error.value = '';
            loadingSignature.value = type === 'sign';
            await nextTick();
            if (sequence !== formKey.value || !dialog.value) return;
            if (!dialog.value.open) dialog.value.showModal();
            if (type !== 'sign') return;

            try {
                const options = await request(`${reportPath(row.id)}/detector-signature`);
                if (sequence !== formKey.value || !dialog.value?.open) return;
                signature.value = options;
                if (!options.available) error.value = '当前报告或登录医生没有可用的签名资料。';
            } catch (failure) {
                if (sequence === formKey.value && dialog.value?.open) {
                    error.value = message(failure, '无法获取签名选项。');
                }
            } finally {
                if (sequence === formKey.value) loadingSignature.value = false;
            }
        }

        function actionBody(row, type) {
            if (type === 'review') return { decision: decision.value, comment: comment.value };
            if (type === 'sign') {
                return { expectedFileId: signature.value.expectedFileId, expectedVersion: signature.value.expectedVersion };
            }
            if (type === 'submit') return { expectedFileId: row.documentId, expectedVersion: row.version };
        }

        async function confirmAction(event) {
            if (!dialog.value?.open || cannotSubmit.value) return;
            const row = selected.value;
            const type = mode.value;
            const operation = action.value;
            const path = `${reportPath(row.id)}/${operation.route}`;
            working.value = true;
            error.value = '';
            try {
                // 修订原件直接上传，报告仍保留旧文件与版本记录。@author WangYunL
                const updated = type === 'replace'
                    ? await request(path, { method: 'POST', body: new FormData(event.currentTarget) })
                    : await post(path, actionBody(row, type));
                if (!dialog.value) return;
                dialog.value.close();
                emit('notice', operation.success, 'success');
                emit('changed', updated, type);
            } catch (failure) {
                error.value = message(failure, '报告处理失败。');
            } finally {
                working.value = false;
            }
        }

        expose({ open });
        return { dialog, selected, mode, formKey, decision, comment, error, working, action, cannotSubmit, signingHint, confirmAction };
    }
};
</script>
