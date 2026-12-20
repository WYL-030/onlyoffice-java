<template>
    <OfficeAltTextDraftDialog ref="draft" :file="file" :revision="revision"
        :endpoint="'onlyoffice/conversion/' + encode(file.id) + '/presentation-alt-text-copy'"
        format="PPTX" @count="emit('count', $event)" />
</template>

<script setup>
import { ref } from 'vue';
import { encode } from '@/api/http.js';
import OfficeAltTextDraftDialog from './OfficeAltTextDraftDialog.vue';

/** PPTX 草稿继续采用原始页号与对象层级路径。@author WangYunL */
defineProps({ file: { type: Object, required: true }, revision: { type: String, required: true } });
const emit = defineEmits(['count']);
const draft = ref(null);

function edit({ page, path, code, name }) {
    draft.value?.edit({ key: page + '/' + path, label: '第 ' + page + ' 张 · ' + name + ' · 对象 ' + path,
        target: { page, path, code } });
}

function showReview() {
    draft.value?.showReview();
}

defineExpose({ edit, showReview });
</script>
