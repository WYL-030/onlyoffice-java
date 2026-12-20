<template>
    <ElDialog v-model="visible" title="临时 Word 转 PDF" class="document-dialog" width="min(500px, calc(100% - 28px))" append-to-body
        :show-close="!converting" :close-on-click-modal="!converting" :close-on-press-escape="!converting">
        <form class="document-dialog__stack" @submit.prevent="convertTemporary">
            <label>选择 DOCX<input name="file" type="file" accept=".docx" required></label>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" :disabled="converting" @click="visible = false">关闭</ElButton>
                <a v-if="previewUrl" class="document-dialog__link" :href="previewUrl" target="_blank" rel="noopener">打开 PDF 并打印</a>
                <ElButton type="primary" native-type="submit" :loading="converting">生成 PDF</ElButton>
            </div>
        </form>
    </ElDialog>
</template>

<script>
import { onBeforeUnmount, ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { message, request } from '@/api/http.js';

/** 转换临时 DOCX，保留可打印的 PDF 地址并在离开页面时释放。@author WangYunL */
export default {
    components: { ElButton, ElDialog },
    emits: ['notice'],
    setup(_, { emit, expose }) {
        const visible = ref(false);
        const converting = ref(false);
        const previewUrl = ref('');
        const error = ref('');

        function show() {
            error.value = '';
            visible.value = true;
        }

        async function convertTemporary(event) {
            if (converting.value) return;
            const body = new FormData(event.currentTarget);
            converting.value = true;
            error.value = '';
            try {
                const blob = await request('onlyoffice/conversion/preview', { method: 'POST', body, binary: true });
                if (previewUrl.value) URL.revokeObjectURL(previewUrl.value);
                previewUrl.value = URL.createObjectURL(blob);
                emit('notice', 'PDF 已生成，可打开查看或打印。', 'success');
            } catch (failure) {
                error.value = message(failure, '暂时无法完成 PDF 转换。');
            } finally {
                converting.value = false;
            }
        }

        onBeforeUnmount(() => { if (previewUrl.value) URL.revokeObjectURL(previewUrl.value); });
        expose({ show });
        return { visible, converting, previewUrl, error, convertTemporary };
    }
};
</script>
