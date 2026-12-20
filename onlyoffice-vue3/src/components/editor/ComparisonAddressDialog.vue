<template>
    <ElDialog v-model="visible" :title="title" width="min(560px, calc(100% - 28px))"
        class="document-dialog" append-to-body destroy-on-close>
        <p>{{ description }}</p>
        <label v-if="regionAddress" class="page-pair-link__region">
            <input v-model="includeRegion" type="checkbox" @change="notice = ''"> 打开后定位所选区域
        </label>
        <input ref="input" class="page-pair-link__input" readonly :value="address" :aria-label="addressLabel" @focus="$event.target.select()">
        <p v-if="notice" role="status">{{ notice }}</p>
        <template #footer>
            <ElButton @click="visible = false">关闭</ElButton>
            <ElButton type="primary" @click="copy">复制链接</ElButton>
        </template>
    </ElDialog>
</template>

<script setup>
import { computed, ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';

/** 打开时冻结链接，权限受限时选中原地址供手动复制。@author WangYunL */
const props = defineProps({
    title: { type: String, default: '页对直达链接' },
    description: { type: String, default: '拥有两份文件读取权限的人可以打开此链接，页码以访问时的文件为准。' },
    addressLabel: { type: String, default: '页对直达地址' },
    copied: { type: String, default: '页对链接已复制。' }
});
const visible = ref(false);
const pageAddress = ref('');
const regionAddress = ref('');
const includeRegion = ref(false);
const address = computed(() => includeRegion.value ? regionAddress.value : pageAddress.value);
const notice = ref('');
const input = ref(null);

function show(link, areaLink) {
    pageAddress.value = link;
    regionAddress.value = areaLink || '';
    includeRegion.value = false;
    notice.value = '';
    visible.value = true;
}

async function copy() {
    const link = address.value;
    try {
        await navigator.clipboard.writeText(link);
        if (visible.value && address.value === link) notice.value = props.copied;
    } catch {
        if (!visible.value || address.value !== link) return;
        notice.value = '地址已选中，可以手动复制。';
        input.value?.focus();
        input.value?.select();
    }
}

defineExpose({ show });
</script>

<style scoped>
/* 长地址在输入框内滚动，保留用户可选中的原文。@author WangYunL */
.page-pair-link__input { box-sizing: border-box; width: 100%; min-width: 0; padding: 8px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 5px; }
.page-pair-link__region { display: flex; align-items: center; gap: 6px; margin-bottom: 8px; }
</style>
