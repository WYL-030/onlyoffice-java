import { computed, onMounted, onUnmounted, ref } from 'vue';
import { message, request } from '@/api/http.js';

/** 标签状态按当前会话加载，反向索引复用同一份标签清单。@author WangYunL */
export function useDocumentTags() {
    const tags = ref([]);
    const eligible = ref(new Set());
    const error = ref('');
    const loading = ref(false);
    let lookup;
    let disposed = false;

    async function refresh() {
        if (disposed) return;
        lookup?.abort();
        const current = new AbortController();
        lookup = current;
        loading.value = true;
        error.value = '';
        try {
            const result = await request('document-tags', { signal: current.signal });
            if (current.signal.aborted) return;
            tags.value = result.tags;
            eligible.value = new Set(result.eligibleFileIds);
        } catch (failure) {
            if (!current.signal.aborted) error.value = message(failure, '暂时无法读取个人标签。');
        } finally {
            if (lookup === current) loading.value = false;
        }
    }

    const tagsByFile = computed(() => {
        const index = new Map();
        for (const tag of tags.value) {
            for (const id of tag.fileIds) {
                if (!index.has(id)) index.set(id, []);
                index.get(id).push(tag);
            }
        }
        return index;
    });

    onMounted(() => {
        void refresh();
        window.addEventListener('focus', refresh);
    });
    onUnmounted(() => {
        disposed = true;
        lookup?.abort();
        window.removeEventListener('focus', refresh);
    });
    return { tags, eligible, tagsByFile, error, loading, refresh };
}
