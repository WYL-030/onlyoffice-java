<template>
    <ElButton size="small" @click="copy">复制文件夹链接</ElButton>
    <ElDialog v-model="visible" title="文件夹链接" width="min(520px, calc(100% - 28px))" class="document-dialog"
        append-to-body @opened="input?.select()">
        <label for="library-folder-link">可选中并手动复制此链接</label>
        <ElInput id="library-folder-link" ref="input" :model-value="fallbackLink" readonly />
        <template #footer><ElButton @click="visible = false">关闭</ElButton></template>
    </ElDialog>
</template>

<script setup>
import { ref } from 'vue';
import { ElButton, ElDialog, ElInput } from 'element-plus';

/** 链接沿用文件库的认证入口，剪贴板受限时提供完整地址供手动复制。@author WangYunL */
const props = defineProps({ link: { type: String, required: true } });
const emit = defineEmits(['copied']);
const visible = ref(false);
const fallbackLink = ref('');
const input = ref(null);

async function copy() {
    const address = props.link;
    if (navigator.clipboard) {
        try {
            await navigator.clipboard.writeText(address);
            emit('copied');
            return;
        } catch {
            // 被浏览器拒绝时展示可选中的完整地址。@author WangYunL
        }
    }
    fallbackLink.value = address;
    visible.value = true;
}
</script>
