import { onBeforeUnmount, ref, watch } from 'vue';
import { message, request } from '@/api/http.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';

/** 比较页与选稿页共用下载配置和快照切换时的取消规则。@author WangYunL */
export const comparisonDownloads = {
    marked: { label: '下载左右标记稿', path: 'download-marked-pair', suffix: '-左右标记稿.zip' },
    source: { label: '下载比较原件', path: 'download-source-pair', suffix: '-比较原件.zip' },
    revision: { label: '下载修订稿', path: 'download', suffix: '-修订对比.docx' }
};

export function useComparisonDownload(getComparison, onError) {
    const downloading = ref('');
    let operation;

    function cancel() {
        operation?.abort();
    }

    watch([
        () => getComparison()?.originalFileId, () => getComparison()?.originalRevisionId,
        () => getComparison()?.revisedFileId, () => getComparison()?.revisedRevisionId,
        () => getComparison()?.previewKey
    ], cancel);
    onBeforeUnmount(cancel);

    async function download(kind) {
        const comparison = getComparison();
        if (!comparison || downloading.value || (kind !== 'revision' && !comparison.previewKey)) return;
        const format = comparisonDownloads[kind];
        if (!format) return;
        const { originalFileId, originalRevisionId, revisedFileId, revisedRevisionId, revisedName, outputName, previewKey } = comparison;
        const current = new AbortController();
        operation = current;
        downloading.value = kind;
        onError('');
        try {
            const blob = await request('onlyoffice/compare/' + format.path, {
                method: 'POST', json: { originalFileId, originalRevisionId, revisedFileId, revisedRevisionId, previewKey },
                binary: true, signal: current.signal
            });
            if (!current.signal.aborted) downloadComparisonBlob(blob, comparisonExportName(outputName || revisedName, format.suffix));
        } catch (failure) {
            if (!current.signal.aborted) onError(message(failure, '下载失败，请稍后重试。'));
        } finally {
            if (operation === current) {
                operation = null;
                downloading.value = '';
            }
        }
    }

    return { downloading, download };
}
