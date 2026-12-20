<template>
    <ElDialog v-model="visible" title="差异链接" class="document-dialog" width="min(560px, calc(100% - 24px))" append-to-body>
        <p v-if="ordinal" class="difference-link__summary">差异 #{{ ordinal }}。拥有两份文件读取权限的用户可以用此链接定位。</p>
        <p v-if="loading" role="status">正在生成链接…</p>
        <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
        <input v-if="url" ref="input" class="difference-link__url" :value="url" readonly aria-label="差异直达地址" @focus="$event.target.select()" />
        <p v-if="notice" role="status">{{ notice }}</p>
        <div class="document-dialog__footer">
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="error" @click="generate">重试</ElButton>
            <ElButton v-if="url" type="primary" @click="copyLink">复制链接</ElButton>
        </div>
    </ElDialog>
</template>

<script setup>
import { onBeforeUnmount, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { ElButton, ElDialog } from 'element-plus';
import { message } from '@/api/http.js';
import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';
import { checkDifferenceTarget, differenceLinkQuery, differenceLinkValue } from '@/utils/comparisonDifferenceLink.js';

/** 先从当前有序快照确认目标，再复制工作台地址。@author WangYunL */
const props = defineProps({ snapshotRequest: Object });
const router = useRouter();
const visible = ref(false);
const url = ref('');
const ordinal = ref(0);
const loading = ref(false);
const input = ref(null);
const error = ref('');
const notice = ref('');
let changeId;
let operation;

function show(item, number) {
    changeId = item.id;
    ordinal.value = number;
    visible.value = true;
    void generate();
}

async function generate() {
    operation?.abort();
    const snapshot = props.snapshotRequest;
    const id = changeId;
    if (!snapshot || !id) return;
    const current = new AbortController();
    operation = current;
    loading.value = true;
    error.value = '';
    url.value = '';
    notice.value = '';
    try {
        const result = await checkDifferenceTarget(snapshot, { changeId: id }, current.signal);
        if (current.signal.aborted) return;
        const value = differenceLinkValue(snapshot, id, result?.fingerprint);
        const route = router.resolve({ name: workspaceRouteNames.documents, query: { [differenceLinkQuery]: value } });
        const base = new URL(window.location.pathname, window.location.origin);
        url.value = new URL(route.href, base).href;
    } catch (failure) {
        if (!current.signal.aborted) error.value = message(failure, '暂时无法生成差异链接。');
    } finally {
        if (operation === current) {
            operation = null;
            loading.value = false;
        }
    }
}

async function copyLink() {
    const address = url.value;
    try {
        await navigator.clipboard.writeText(address);
        if (url.value === address && visible.value) notice.value = '链接已复制。';
    } catch {
        if (url.value !== address || !visible.value) return;
        input.value?.focus();
        input.value?.select();
        notice.value = '地址已选中，可以手动复制。';
    }
}

watch(visible, opened => { if (!opened) operation?.abort(); }, { flush: 'sync' });
onBeforeUnmount(() => operation?.abort());
defineExpose({ show });
</script>

<style scoped>
/* 允许手动复制链接，长地址在输入框内滚动。@author WangYunL */
.difference-link__summary { overflow-wrap: anywhere; }
.difference-link__url { box-sizing: border-box; width: 100%; padding: 8px 10px; margin-bottom: 8px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 6px; }
</style>
