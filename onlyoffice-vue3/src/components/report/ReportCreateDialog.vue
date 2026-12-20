<template>
<dialog ref="createDialog" class="workspace-dialog report-dialog" aria-labelledby="report-create-title" @cancel="working && $event.preventDefault()" @close="invalidatePreview">
    <form class="dialog-content" @submit.prevent="createReport">
        <header class="dialog-header"><h2 id="report-create-title">新建报告</h2><el-button :disabled="working" @click="createDialog.close()">关闭</el-button></header>
        <div class="form-grid">
            <label>报告名称<input v-model.trim="draft.title" required maxlength="180"></label>
            <label>文件来源<select v-model="draft.source"><option value="upload">直接上传报告文件</option><option value="document">从共享文档库选择</option><option value="template">报告模板</option></select></label>
            <label v-if="draft.source !== 'template'">报告类型<select v-model="draft.reportType"><option value="ordinary">普通报告</option><option value="ngs">NGS</option></select></label>
            <label v-if="draft.source === 'upload'">报告文件<input :key="draft.reportType" name="file" type="file" :accept="draft.reportType === 'ngs' ? '.docx' : '.docx,.pdf'" required></label>
            <label v-if="draft.source === 'document'">源报告文件<select v-model="draft.documentId" required><option disabled value="">选择文件</option><option v-for="file in sourceFiles" :key="file.id" :value="file.id">{{ file.name }}</option></select></label>
            <label v-if="draft.source === 'template'">报告模板<select v-model="draft.templateId" required><option disabled value="">选择模板</option><option v-for="item in templates" :key="item.id" :value="item.id">{{ item.title }}</option></select></label>
            <label v-if="draft.source !== 'template' && draft.reportType === 'ngs'">检测签名栏<input v-model.trim="draft.detectorLabel" maxlength="60" placeholder="可省略，自动识别"></label>
            <label v-if="draft.source !== 'template' && draft.reportType === 'ngs'">复核签名栏<input v-model.trim="draft.reviewerLabel" maxlength="60" placeholder="可省略，自动识别"></label>
            <label v-if="session?.roles?.includes('ADMIN')">书写账号<select v-model="draft.writerUsername"><option value="">采用默认账号</option><option v-for="user in session.registeredWriterNames" :key="user">{{ user }}</option></select></label>
            <label>复核账号<select v-model="draft.reviewerUsername"><option value="">采用默认账号</option><option v-for="user in session?.reviewerNames" :key="user">{{ user }}</option></select></label>
            <label v-for="field in chosenTemplate?.fields || []" :key="field">{{ field }}<input v-model="templateValues[field]" required @input="invalidatePreview"></label>
            <el-button v-if="chosenTemplate" class="report-utility__submit" :disabled="working" :loading="previewing" @click="previewTemplate">{{ previewing ? '正在生成预览…' : '预览填充后的 PDF' }}</el-button>
            <a v-if="templatePreview" class="report-inline-link" :href="templatePreview" target="_blank" rel="noopener">打开预览</a>
        </div>
        <el-alert v-if="dialogError" :title="dialogError" type="error" :closable="false" show-icon />
        <div class="report-dialog__footer"><el-button type="primary" native-type="submit" :loading="working">创建报告</el-button></div>
    </form>
</dialog>
</template>

<script>
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { encode, message, post, request } from '@/api/http.js';

function emptyDraft() {
    return {
        source: 'upload', title: '', documentId: '', templateId: '', reportType: 'ordinary',
        writerUsername: '', reviewerUsername: '', detectorLabel: '', reviewerLabel: ''
    };
}

/** 创建报告，支持私有原件、共享文档和模板填充预览。@author WangYunL */
export default {
    name: "ReportCreateDialog",
    props: { documents: { type: Array, required: true }, templates: { type: Array, required: true }, session: Object },
    emits: ['created', 'notice'],
    setup(props, { emit, expose }) {
        const createDialog = ref(null);
        const draft = ref(emptyDraft());
        const working = ref(false);
        const dialogError = ref('');
        const templateValues = ref(Object.create(null));
        const templatePreview = ref('');
        const previewing = ref(false);
        const sourceFiles = computed(() => props.documents.filter((item) => item.fileType === 'docx'
            || (draft.value.reportType !== 'ngs' && item.fileType === 'pdf')));
        const chosenTemplate = computed(() => draft.value.source === 'template'
            ? props.templates.find((item) => item.id === draft.value.templateId) : null);
        let previewSequence = 0;

        function open() {
            if (!createDialog.value.open) {
                dialogError.value = '';
                createDialog.value.showModal();
            }
        }

        async function createReport(event) {
            if (working.value) return;
            const form = event.currentTarget;
            const { title, source, documentId, templateId, reportType, writerUsername, reviewerUsername, detectorLabel, reviewerLabel } = draft.value;
            const fields = {
                title, reportType: chosenTemplate.value?.reportType || reportType,
                writerUsername: writerUsername || undefined, reviewerUsername: reviewerUsername || undefined,
                detectorLabel: source !== 'template' && detectorLabel || undefined,
                reviewerLabel: source !== 'template' && reviewerLabel || undefined
            };
            working.value = true;
            dialogError.value = '';
            try {
                if (source === 'upload') {
                    // 直接上传的报告原件继承报告访问范围。@author WangYunL
                    const body = new FormData(form);
                    for (const [key, value] of Object.entries(fields)) {
                        if (value) body.set(key, value);
                    }
                    await request('reports/upload', { method: 'POST', body });
                } else {
                    await post('reports', {
                        ...fields, documentId: source === 'document' ? documentId : undefined,
                        templateId: source === 'template' ? templateId : undefined,
                        values: chosenTemplate.value ? templateValues.value : undefined
                    });
                }
                form.reset();
                draft.value = emptyDraft();
                createDialog.value.close();
                emit('notice', '报告已创建。', 'success');
                emit('created');
            } catch (error) {
                dialogError.value = message(error, '报告创建失败。');
            } finally {
                working.value = false;
            }
        }

        function invalidatePreview() {
            previewSequence++;
            if (templatePreview.value) URL.revokeObjectURL(templatePreview.value);
            templatePreview.value = '';
        }

        async function previewTemplate() {
            const model = chosenTemplate.value;
            if (!model || previewing.value) return;
            dialogError.value = '';
            if (model.fields.some((field) => !templateValues.value[field]?.trim())) {
                dialogError.value = '请先填写全部模板字段。';
                return;
            }
            invalidatePreview();
            const sequence = previewSequence;
            previewing.value = true;
            try {
                const data = await request(`report-templates/${encode(model.id)}/preview`, {
                    method: 'POST', json: templateValues.value, binary: true
                });
                if (sequence === previewSequence) templatePreview.value = URL.createObjectURL(data);
            } catch (error) {
                if (sequence === previewSequence) dialogError.value = message(error, '模板预览失败。');
            } finally {
                previewing.value = false;
            }
        }

        watch(sourceFiles, (files) => {
            if (draft.value.documentId && !files.some((item) => item.id === draft.value.documentId)) draft.value.documentId = '';
        });
        watch(chosenTemplate, () => {
            invalidatePreview();
            templateValues.value = Object.create(null);
        });
        onBeforeUnmount(invalidatePreview);
        expose({ open });

        return {
            createDialog, draft, working, dialogError, sourceFiles, chosenTemplate, templateValues, templatePreview,
            previewing, invalidatePreview, previewTemplate, createReport
        };
    }
};
</script>
