<template>
    <button type="button" class="library-thumbnail" :aria-label="`预览缩略图 ${file.name}`" @click="emit('preview')">
        <img v-if="!failed" :src="url" alt="" loading="lazy" decoding="async" @error="failed = true">
        <WorkspaceIcon v-else name="image" aria-hidden="true" />
    </button>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import { apiUrl, encode } from '@/api/http.js';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';

/** 只请求小图，少量 WebP 可使用原有浏览器预览解码。@author WangYunL */
const props = defineProps({ file: { type: Object, required: true } });
const emit = defineEmits(['preview']);
const failed = ref(false);
const webpLimit = 2 * 1024 * 1024;
const url = computed(() => {
    const base = `documents/${encode(props.file.id)}/quick-preview`;
    return apiUrl(props.file.fileType === 'webp' && props.file.size <= webpLimit ? base : base + '/thumbnail');
});
watch(() => [props.file.id, props.file.updatedAt], () => { failed.value = false; });
</script>

<style scoped>
.library-thumbnail { flex: 0 0 auto; display: grid; place-items: center; width: 72px; height: 56px; padding: 0; border: 1px solid var(--office-line); border-radius: 7px; overflow: hidden; background: var(--office-table-head); color: var(--office-accent); cursor: pointer; }
.library-thumbnail img { width: 100%; height: 100%; object-fit: contain; }
</style>
