<template>
    <ElDialog v-model="visible" title="外部文档" class="document-dialog" width="min(560px, calc(100% - 28px))" append-to-body>
        <form class="form-grid document-dialog__form" @submit.prevent="openExternal">
            <label>文件地址<input v-model.trim="external.url" type="url" required placeholder="https://files.example.com/文档.docx"></label>
            <label>显示名称<input v-model.trim="external.title" type="text" maxlength="180" placeholder="可省略"></label>
            <label>文档格式<select v-model="external.fileType"><option value="">从地址识别</option><option v-for="fileType in fileTypes" :key="fileType" :value="fileType">{{ fileType.toUpperCase() }}</option></select></label>
            <label>打开模式<select v-model="external.mode"><option value="view">只读查看</option><option value="edit">在线编辑</option></select></label>
            <label v-if="external.mode === 'edit'">资源标识<input v-model.trim="external.externalResourceId" required maxlength="180"></label>
            <label v-if="external.mode === 'edit'">保存策略<select v-model="external.saveMode"><option value="overwrite">更新本地工作副本</option><option value="newVersion">生成新版本</option></select></label>
            <label>页面方式<select v-model="external.layout"><option value="full">独立页</option><option value="inline">内嵌</option><option value="popup">新窗口</option></select></label>
            <p class="form-help">请使用服务端允许的文件地址。编辑结果保存在本地文件列表。</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" @click="visible = false">取消</ElButton>
                <ElButton type="primary" native-type="submit">打开外部文档</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script>
import { ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { acceptedTypes } from '@/utils/documentFormats.js';

/** 管理员从服务端白名单地址打开外部文档，可选择查看、编辑及保存策略。@author WangYunL */
export default {
    components: { ElButton, ElDialog },
    emits: ['open'],
    setup(_, { emit, expose }) {
        const visible = ref(false);
        const external = ref({ url: '', title: '', fileType: '', mode: 'view', layout: 'full', saveMode: 'overwrite', externalResourceId: '' });
        const fileTypes = acceptedTypes.split(',').map((ext) => ext.slice(1));

        function show() {
            visible.value = true;
        }

        function openExternal() {
            const { mode, layout, saveMode, ...source } = external.value;
            for (const key of Object.keys(source)) {
                if (!source[key]) delete source[key];
            }
            visible.value = false;
            emit('open', { title: source.title || '外部文档', source, mode, layout, saveMode: mode === 'edit' ? saveMode : 'overwrite' });
        }

        expose({ show });
        return { visible, external, fileTypes, openExternal };
    }
};
</script>
