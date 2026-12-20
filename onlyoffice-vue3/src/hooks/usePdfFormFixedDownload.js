import { onBeforeUnmount, ref } from 'vue';
import { encode, message } from '@/api/http.js';
import { downloadAttachment } from '@/utils/attachmentDownload.js';

/** 填写完成页与提交记录统一生成固定副本，关页时取消等待。@author WangYunL */
export function usePdfFormFixedDownload() {
    const fixedDownloading = ref('');
    const fixedError = ref('');
    let operation;

    async function downloadFixed(id) {
        if (!id || fixedDownloading.value) return;
        const current = new AbortController();
        operation = current;
        fixedDownloading.value = id;
        fixedError.value = '';
        try {
            await downloadAttachment(`pdf-forms/${encode(id)}/download-fixed`, 'PDF表单-填写固定版.pdf', current.signal);
        } catch (failure) {
            if (!current.signal.aborted) fixedError.value = message(failure, '暂时无法下载固定版 PDF。');
        } finally {
            if (operation === current) {
                operation = undefined;
                fixedDownloading.value = '';
            }
        }
    }

    onBeforeUnmount(() => operation?.abort());
    return { fixedDownloading, fixedError, downloadFixed };
}
