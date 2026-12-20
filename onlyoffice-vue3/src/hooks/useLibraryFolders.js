import { computed, onBeforeUnmount, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { message, request } from '@/api/http.js';
import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';

export const libraryRoot = 'root';
export const allLibraryLocations = '*';

/** 遍历当前目录的父级，用于导航和移动选择时展示完整路径。@author WangYunL */
export function libraryFolderPath(id, byId) {
    const path = [];
    const seen = new Set();
    for (let current = byId.get(id); current && !seen.has(current.id); current = byId.get(current.parentId)) {
        seen.add(current.id);
        path.unshift(current);
    }
    return path;
}

/** 目录数据作为文件库的独立筛选维度，目录接口故障时原有文件列表仍可使用。@author WangYunL */
export function useLibraryFolders() {
    const route = useRoute();
    const router = useRouter();
    const tree = ref([]);
    const locations = ref({});
    const canManage = ref(false);
    const ready = ref(false);
    const loading = ref(false);
    const error = ref('');
    let operation;
    const byId = computed(() => new Map(tree.value.map(item => [item.id, item])));
    /** 目录由当前路由决定，重新加载或浏览器前进后退时从同一参数得到位置。@author WangYunL */
    const requested = computed(() => route.name === workspaceRouteNames.documents ? route.query.folder : undefined);
    const scope = computed(() => {
        const id = requested.value;
        return id === libraryRoot || byId.value.has(id) ? id : allLibraryLocations;
    });
    const unresolved = computed(() => requested.value !== undefined && !ready.value && !error.value);
    const missing = computed(() => requested.value !== undefined && ready.value && !error.value && scope.value === allLibraryLocations);
    const breadcrumb = computed(() => libraryFolderPath(scope.value, byId.value));
    const selectedFolder = computed(() => byId.value.get(scope.value));
    const link = computed(() => {
        if (!selectedFolder.value || error.value) return '';
        const target = router.resolve({ name: workspaceRouteNames.documents, query: { folder: selectedFolder.value.id } });
        return new URL(target.href, window.location.href).href;
    });
    const childFolders = computed(() => {
        const parent = selectedFolder.value?.id || libraryRoot;
        return tree.value.filter(folder => folder.parentId === parent).sort((a, b) => a.name.localeCompare(b.name, 'zh-CN'));
    });

    /** 正常浏览加入历史，移除当前目录后的回退替换其失效位置。@author WangYunL */
    async function navigate(id, { replace = false } = {}) {
        if (route.name !== workspaceRouteNames.documents) return;
        const folder = id === allLibraryLocations ? undefined : id;
        if (requested.value === folder) return;
        const target = { name: workspaceRouteNames.documents, query: { ...route.query, folder }, hash: route.hash };
        await (replace ? router.replace(target) : router.push(target));
    }

    async function refresh() {
        operation?.abort();
        const current = new AbortController();
        operation = current;
        loading.value = true;
        error.value = '';
        try {
            const catalog = await request('document-folders', { signal: current.signal });
            if (current.signal.aborted) return;
            tree.value = catalog.folders;
            locations.value = catalog.locations;
            canManage.value = catalog.canManage;
            ready.value = true;
        } catch (failure) {
            if (!current.signal.aborted) error.value = message(failure, '无法读取共享文件夹。');
        } finally {
            if (!current.signal.aborted) loading.value = false;
        }
    }

    onBeforeUnmount(() => operation?.abort());
    return { tree, locations, canManage, scope, ready, loading, error, unresolved, missing, breadcrumb, selectedFolder, childFolders, link, navigate, refresh };
}
