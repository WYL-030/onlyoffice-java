<template>
<details class="art-card-sm report-utility">
    <summary class="report-utility__summary">
        <WorkspaceIcon name="file" /><span>报告模板</span><span class="report-record-count">{{ templates.length }} 个</span>
    </summary>
    <form class="form-grid report-utility__form" @submit.prevent="saveTemplate">
        <label>模板名称<input v-model.trim="template.title" required maxlength="180"></label>
        <label>Word 文件<select v-model="template.documentId" required><option disabled value="">选择已上传的 DOCX</option><option v-for="file in docx" :key="file.id" :value="file.id">{{ file.name }}</option></select></label>
        <label>报告类型<select v-model="template.reportType"><option value="ordinary">普通报告</option><option value="ngs">NGS</option></select></label>
        <label v-if="template.reportType === 'ngs'">检测签名栏<input v-model.trim="template.detectorLabel" maxlength="60" placeholder="可省略，自动识别"></label>
        <label v-if="template.reportType === 'ngs'">复核签名栏<input v-model.trim="template.reviewerLabel" maxlength="60" placeholder="可省略，自动识别"></label>
        <el-button class="report-utility__submit" type="primary" native-type="submit" :loading="templateBusy">添加模板</el-button>
    </form>
    <ul v-if="templates.length" class="template-list report-template-list">
        <li v-for="item in templates" :key="item.id">
            <strong>{{ item.title }}</strong><el-tag type="info" effect="light" size="small">{{ item.reportType === 'ngs' ? 'NGS' : '普通报告' }}</el-tag>
        </li>
    </ul>
</details>
</template>

<script>
import { computed, onMounted, ref } from 'vue';
import { message, post, request } from '@/api/http.js';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';

/** 管理可用于生成报告的 Word 模板，向新建窗口提供模板目录。@author WangYunL */
export default {
    name: "ReportTemplatePanel",
    components: { WorkspaceIcon },
    props: { documents: { type: Array, required: true } },
    emits: ['notice', 'templates'],
    setup(props, { emit }) {
        const newTemplate = () => ({ title: '', documentId: '', reportType: 'ordinary', detectorLabel: '', reviewerLabel: '' });
        const template = ref(newTemplate());
        const templates = ref([]);
        const templateBusy = ref(false);
        const docx = computed(() => props.documents.filter((item) => item.fileType === 'docx'));

        function updateTemplates(items) {
            templates.value = items;
            emit('templates', items);
        }

        async function saveTemplate() {
            if (templateBusy.value) return;
            templateBusy.value = true;
            try {
                const created = await post('report-templates', template.value);
                updateTemplates([...templates.value, created]);
                template.value = newTemplate();
                emit('notice', '已添加报告模板。', 'success');
            } catch (error) {
                emit('notice', message(error, '无法添加报告模板。'), 'error');
            } finally {
                templateBusy.value = false;
            }
        }

        onMounted(async () => {
            try {
                const items = await request('report-templates');
                // 初次查询与新建可以交叠，将返回的模板按标识合并。@author WangYunL
                const joined = new Map([...items, ...templates.value].map((item) => [item.id, item]));
                updateTemplates([...joined.values()]);
            } catch {
                // 模板目录不可用时仍允许继续上传报告原件。@author WangYunL
            }
        });

        return { template, templates, templateBusy, docx, saveTemplate };
    }
};
</script>
