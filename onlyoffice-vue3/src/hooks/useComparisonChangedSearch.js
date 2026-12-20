import { ref, shallowRef, watch } from 'vue';
import { message, request } from '@/api/http.js';

/** 只展示最近一次的快照搜索结果，快速改词或换文档时取消旧请求。@author WangYunL */
export function useComparisonChangedSearch(snapshot, query, side) {
    const hits = shallowRef(null);
    const busy = ref(false);
    const error = ref('');
    const revision = ref(0);
    watch([snapshot, () => query.value.trim(), side, revision], ([body, keyword, range], _previous, cleanup) => {
        hits.value = null;
        error.value = '';
        // 私有备注使用已加载的本人数据，关键词不发送到正文搜索接口。@author WangYunL
        busy.value = Boolean(body && keyword && ['both', 'original', 'revised'].includes(range));
        if (!busy.value) return;
        const current = new AbortController();
        const timer = window.setTimeout(async () => {
            try {
                const data = await request('onlyoffice/compare/search-changes', {
                    method: 'POST', json: { ...body, query: keyword, side: range, matchTerms: true }, signal: current.signal
                });
                if (!current.signal.aborted) hits.value = new Map(Object.entries(data));
            } catch (failure) {
                if (!current.signal.aborted) error.value = message(failure, '暂时无法搜索完整改动，请重试。');
            } finally {
                if (!current.signal.aborted) busy.value = false;
            }
        }, 240);
        cleanup(() => {
            window.clearTimeout(timer);
            current.abort();
        });
    }, { immediate: true });
    return { hits, busy, error, retry: () => { revision.value++; } };
}
