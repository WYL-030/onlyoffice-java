import { computed, onMounted, onUnmounted, reactive, ref } from 'vue';
import { encode, message, post, request } from '@/api/http.js';

/** 收藏和最近打开通过认证 API 同步，列表加载失败时仍可正常查看文档。@author WangYunL */
export function useDocumentActivity() {
    const favorites = ref([]);
    const recent = ref([]);
    const error = ref('');
    const saving = reactive(new Set());
    let sequence = 0;
    let disposed = false;

    async function refresh() {
        const current = ++sequence;
        try {
            const result = await request('documents/activity');
            if (disposed || current !== sequence) return;
            favorites.value = result.favorites;
            recent.value = result.recent;
            error.value = '';
        } catch (failure) {
            if (!disposed && current === sequence) error.value = message(failure, '暂时无法读取收藏和最近打开。');
        }
    }

    async function toggleFavorite(id) {
        if (saving.has(id)) return;
        const favorite = !favorites.value.includes(id);
        saving.add(id);
        try {
            await post(`documents/${encode(id)}/favorite`, { favorite });
            await refresh();
        } catch (failure) {
            error.value = message(failure, '收藏更新失败，请重试。');
        } finally { saving.delete(id); }
    }

    async function recordOpened(id) {
        try {
            await post(`documents/${encode(id)}/opened`, {});
            if (!disposed) await refresh();
        } catch (failure) {
            if (!disposed) error.value = message(failure, '未能记录此次打开。');
        }
    }

    onMounted(() => {
        void refresh();
        window.addEventListener('focus', refresh);
    });
    onUnmounted(() => {
        disposed = true;
        window.removeEventListener('focus', refresh);
    });
    return { favoriteIds: computed(() => new Set(favorites.value)), recent, error, saving, refresh, toggleFavorite, recordOpened };
}
