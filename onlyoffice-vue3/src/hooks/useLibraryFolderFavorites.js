import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { encode, message, request } from '@/api/http.js';
import { libraryFolderPath } from '@/hooks/useLibraryFolders.js';

/** 收藏按账号从服务端同步，路径以当前目录树为准。@author WangYunL */
export function useLibraryFolderFavorites(tree) {
    const ids = ref([]);
    const ready = ref(false);
    const saving = ref(false);
    const error = ref('');
    let reading;
    let writing;

    const shortcuts = computed(() => {
        const byId = new Map(tree.value.map(folder => [folder.id, folder]));
        return ids.value.filter(id => byId.has(id)).map(id => ({
            id, label: libraryFolderPath(id, byId).map(folder => folder.name).join(' / ')
        }));
    });

    async function refresh() {
        reading?.abort();
        const current = new AbortController();
        reading = current;
        try {
            const result = await request('document-folders/favorites', { signal: current.signal });
            if (current.signal.aborted) return;
            ids.value = result;
            ready.value = true;
            error.value = '';
        } catch (failure) {
            if (current.signal.aborted) return;
            ready.value = false;
            error.value = message(failure, '暂时无法读取收藏文件夹。');
        }
    }

    async function toggle(id) {
        if (!ready.value || saving.value) return;
        const current = new AbortController();
        writing = current;
        saving.value = true;
        try {
            await request(`document-folders/${encode(id)}/favorite`, {
                method: 'POST', json: { favorite: !ids.value.includes(id) }, signal: current.signal
            });
            if (!current.signal.aborted) await refresh();
        } catch (failure) {
            if (!current.signal.aborted) error.value = message(failure, '文件夹收藏更新失败，请重试。');
        } finally {
            if (!current.signal.aborted) saving.value = false;
        }
    }

    onMounted(() => {
        void refresh();
        window.addEventListener('focus', refresh);
    });
    onBeforeUnmount(() => {
        reading?.abort();
        writing?.abort();
        window.removeEventListener('focus', refresh);
    });

    return { shortcuts, ids, ready, saving, error, refresh, toggle };
}
