<template>
    <button type="button" class="button button--quiet" :disabled="!pair" @click="show">复制对比链接</button>
    <ElDialog v-model="visible" title="Word 版本对比链接" width="min(550px, calc(100% - 24px))" append-to-body>
        <p class="history-link__pair">左侧原稿 · {{ left }}</p>
        <p class="history-link__pair">右侧新版 · {{ right }}</p>
        <p class="form-help">链接固定这两份稿件及左右顺序，打开时需有两份稿件的查看权限。</p>
        <p v-if="error" role="alert">{{ error }}</p>
        <input v-if="address" ref="input" :value="address" readonly class="history-link__input"
            aria-label="Word 版本对比地址" @focus="$event.target.select()" />
        <p v-if="notice" role="status">{{ notice }}</p>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton v-if="address" type="primary" @click="copy">复制链接</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { ElButton, ElDialog } from 'element-plus';
import { ref } from 'vue';
import { useRouter } from 'vue-router';
import { message } from '@/api/http.js';
import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';
import { differenceLinkQuery, wordVersionLinkValue } from '@/utils/comparisonDifferenceLink.js';

/** 分享选中的版本摘要，链接中仅包含文件与版本引用。@author WangYunL */
const props = defineProps({ pair: Object });
const router = useRouter();
const visible = ref(false);
const address = ref('');
const input = ref(null);
const left = ref('');
const right = ref('');
const error = ref('');
const notice = ref('');

function label(option) {
    const version = option.version ? `版本 ${option.version}` : '当前打开的版本';
    return option.name ? `${version} · ${option.name}` : version;
}

function show() {
    const pair = props.pair;
    if (!pair) return;
    left.value = label(pair.original);
    right.value = label(pair.revised);
    address.value = '';
    error.value = '';
    notice.value = '';
    visible.value = true;
    try {
        const query = { [differenceLinkQuery]: wordVersionLinkValue(pair) };
        const route = router.resolve({ name: workspaceRouteNames.documents, query });
        address.value = new URL(route.href, window.location.href).href;
    } catch (failure) {
        error.value = message(failure, '暂时无法生成版本对比链接。');
    }
}

async function copy() {
    const current = address.value;
    try {
        await navigator.clipboard.writeText(current);
        if (visible.value && address.value === current) notice.value = '链接已复制。';
    } catch {
        if (!visible.value || address.value !== current) return;
        input.value?.focus();
        input.value?.select();
        notice.value = '地址已选中，可以手动复制。';
    }
}
</script>

<style scoped>
.history-link__pair { margin: 0 0 6px; overflow-wrap: anywhere; }
.history-link__input {
    box-sizing: border-box;
    width: 100%;
    padding: 8px 10px;
    color: var(--office-ink);
    background: var(--office-surface);
    border: 1px solid var(--office-line);
    border-radius: 6px;
}
</style>
