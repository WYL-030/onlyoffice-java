import { computed, ref } from 'vue';
import { message, request } from '@/api/http.js';

const healthLabels = {
    available: '文档服务可用',
    unavailable: '文档服务暂不可用',
    checking: '正在检查文档服务'
};

/** 工作台共享的文档列表、登录信息和文档服务状态。@author WangYunL */
export function useWorkspaceData() {
    const documents = ref([]);
    const loading = ref(false);
    const loadError = ref('');
    const health = ref('checking');
    const session = ref(null);
    const healthLabel = computed(() => healthLabels[health.value]);
    let requestSequence = 0;

    async function loadDocuments() {
        const current = ++requestSequence;
        loading.value = true;
        loadError.value = '';
        try {
            const data = await request('documents');
            if (current === requestSequence) documents.value = data;
        } catch (error) {
            if (current === requestSequence) loadError.value = message(error, '读取文档失败，请重试。');
        } finally {
            if (current === requestSequence) loading.value = false;
        }
    }

    async function loadHealth() {
        try {
            health.value = (await request('onlyoffice/health'))?.available ? 'available' : 'unavailable';
        } catch {
            health.value = 'unavailable';
        }
    }

    async function loadSession() {
        try {
            session.value = await request('session');
        } catch {
            // 工作台请求失败时由对应模块展示错误。@author WangYunL
        }
    }

    function reloadWorkspace() {
        void loadDocuments();
        void loadHealth();
    }

    return { documents, loading, loadError, health, healthLabel, session, loadDocuments, loadSession, reloadWorkspace };
}
