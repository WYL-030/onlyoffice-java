import { onBeforeUnmount, ref, shallowRef, watch } from 'vue';

/** 明细可直接读取或复用当前汇总结果，关闭后停止更新并释放弹窗数据。@author WangYunL */
export function usePdfInspectionDetail(read) {
    const visible = ref(false);
    const loading = ref(false);
    const failed = ref(false);
    const files = shallowRef([]);
    const report = shallowRef(null);
    const scanned = ref(0);
    const total = ref(0);
    const hasSummary = ref(false);
    let request;
    let returnToSummary;
    let pendingReturn;

    function cancel() {
        request?.abort();
        request = null;
    }

    async function showDetail(sides, documents, pagePairs, summary) {
        cancel();
        pendingReturn = undefined;
        returnToSummary = summary?.resume;
        hasSummary.value = Boolean(returnToSummary);
        files.value = sides;
        report.value = summary?.report ?? null;
        scanned.value = 0;
        total.value = documents.left.numPages + documents.right.numPages;
        failed.value = false;
        loading.value = report.value === null;
        visible.value = true;
        if (!loading.value) return;

        const current = new AbortController();
        request = current;
        try {
            const result = await read(documents, pagePairs, current.signal, () => {
                if (request === current) scanned.value++;
            });
            if (request === current) {
                report.value = result;
                summary?.publish(result);
            }
        } catch {
            if (request === current) {
                failed.value = true;
                summary?.publish(undefined);
            }
        } finally {
            if (request === current) {
                request = null;
                loading.value = false;
            }
        }
    }

    function backToSummary() {
        pendingReturn = returnToSummary;
        visible.value = false;
    }

    function afterClosed() {
        const callback = pendingReturn;
        pendingReturn = undefined;
        returnToSummary = undefined;
        report.value = null;
        callback?.();
    }

    watch(visible, opened => { if (!opened) cancel(); }, { flush: 'sync' });
    onBeforeUnmount(cancel);
    return { visible, loading, failed, files, report, scanned, total, hasSummary, showDetail, backToSummary, afterClosed };
}
