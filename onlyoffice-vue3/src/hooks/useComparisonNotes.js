import { onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { message, post, request } from '@/api/http.js';

/** 按当前原位比较独立加载备注；切换快照后旧回执不再更新界面。@author WangYunL */
export function useComparisonNotes(context, endpoint = 'onlyoffice/compare/review-notes') {
    const notes = shallowRef(new Map());
    const ready = ref(false);
    const loading = ref(false);
    const error = ref('');
    let reader;
    let epoch = 0;

    async function load() {
        if (!context.value) return false;
        const current = epoch;
        reader?.abort();
        const operation = new AbortController();
        reader = operation;
        loading.value = true;
        error.value = '';
        try {
            const result = await request(endpoint, { method: 'POST', json: context.value, signal: operation.signal });
            if (operation.signal.aborted || current !== epoch) return false;
            if (!result || Array.isArray(result) || typeof result !== 'object') throw new Error('备注格式无效。');
            notes.value = new Map(Object.entries(result));
            ready.value = true;
            return true;
        } catch (failure) {
            if (!operation.signal.aborted && current === epoch) error.value = message(failure, '暂时无法读取个人备注。');
            return false;
        } finally {
            if (reader === operation) loading.value = false;
        }
    }

    async function save(changeId, text, expectedVersion) {
        const input = context.value;
        if (!input || !ready.value) throw new Error('请先读取个人备注。');
        const current = epoch;
        const result = await post(endpoint + '/save', { ...input, changeId, text, expectedVersion });
        if (current !== epoch) return;
        if (!result || Array.isArray(result) || typeof result !== 'object' ||
            (text.trim() && (!result.version || typeof result.text !== 'string'))) {
            throw new Error('未取得有效的备注保存结果。');
        }
        const next = new Map(notes.value);
        if (result?.version) next.set(changeId, result);
        else next.delete(changeId);
        notes.value = next;
    }

    watch(context, () => {
        epoch++;
        reader?.abort();
        notes.value = new Map();
        ready.value = false;
        loading.value = false;
        error.value = '';
        void load();
    }, { immediate: true });
    onBeforeUnmount(() => {
        epoch++;
        reader?.abort();
    });
    return { notes, ready, loading, error, load, save };
}
