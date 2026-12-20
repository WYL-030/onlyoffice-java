import { onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { message, post, request } from '@/api/http.js';

/** 只在服务端确认后更新核对状态，切换视图时保留同一次比较的记录。@author WangYunL */
export function useComparisonReview(context, endpoint = 'onlyoffice/compare/review-progress') {
    const reviewed = shallowRef(new Set());
    const pending = ref(new Set());
    const batchPending = ref(false);
    const loading = ref(false);
    const loaded = ref(false);
    const error = ref('');
    let reader;
    let epoch = 0;

    async function load() {
        const input = context.value;
        if (!input || pending.value.size || batchPending.value) return;
        const generation = epoch;
        reader?.abort();
        const current = new AbortController();
        reader = current;
        loading.value = true;
        error.value = '';
        try {
            const progress = await request(endpoint, { method: 'POST', json: input, signal: current.signal });
            if (current.signal.aborted || generation !== epoch) return;
            if (!Array.isArray(progress?.reviewedIds)) throw new Error('核对记录格式无效，请重试。');
            reviewed.value = new Set(progress.reviewedIds);
            loaded.value = true;
        } catch (failure) {
            if (!current.signal.aborted && generation === epoch) error.value = message(failure, '暂时无法读取核对记录。');
        } finally {
            if (reader === current) loading.value = false;
        }
    }

    /** 成功回执可用于弹窗决定是否继续下一项。@author WangYunL */
    async function toggle(id) {
        const input = context.value;
        if (!input || !loaded.value || loading.value || batchPending.value || pending.value.has(id)) return false;
        const generation = epoch;
        const checked = !reviewed.value.has(id);
        pending.value.add(id);
        error.value = '';
        try {
            await post(endpoint + '/change', { ...input, changeId: id, reviewed: checked });
            if (generation !== epoch) return false;
            apply([id], checked);
            return true;
        } catch (failure) {
            if (generation === epoch) error.value = message(failure, '核对状态未能保存，请重试。');
            return false;
        } finally {
            if (generation === epoch) pending.value.delete(id);
        }
    }

    function apply(ids, checked) {
        const next = new Set(reviewed.value);
        for (const id of ids) {
            if (checked) next.add(id); else next.delete(id);
        }
        reviewed.value = next;
    }

    /** 批量请求收到完整回执后才更新本地状态，重复点击不会并发写入。@author WangYunL */
    async function batch({ changeIds, reviewed: checked }) {
        const input = context.value;
        if (!input || !loaded.value || loading.value || batchPending.value || pending.value.size || !changeIds.length) return false;
        const generation = epoch;
        batchPending.value = true;
        error.value = '';
        try {
            await post(endpoint + '/batch', { ...input, changeIds, reviewed: checked });
            if (generation !== epoch) return false;
            apply(changeIds, checked);
            return true;
        } catch (failure) {
            if (generation === epoch) error.value = message(failure, '未能保存批量核对，请重试。');
            return false;
        } finally {
            if (generation === epoch) batchPending.value = false;
        }
    }

    watch(context, () => {
        epoch++;
        reader?.abort();
        loaded.value = false;
        loading.value = false;
        error.value = '';
        reviewed.value = new Set();
        pending.value = new Set();
        batchPending.value = false;
        void load();
    }, { immediate: true });

    onBeforeUnmount(() => {
        epoch++;
        reader?.abort();
    });
    return { reviewed, pending, batchPending, loading, loaded, error, load, toggle, batch };
}
