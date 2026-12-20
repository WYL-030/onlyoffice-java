<template>
    <div class="page-image-options">
        <label>图片格式
            <select v-model="format" aria-label="图片格式" :disabled="disabled">
                <option value="png">PNG</option>
                <option value="jpg">JPEG</option>
            </select>
        </label>
        <label v-if="format === 'jpg'">JPEG 质量
            <select v-model.number="quality" aria-label="JPEG 质量" :disabled="disabled">
                <option :value="75">75%</option><option :value="90">90%</option><option :value="100">100%</option>
            </select>
        </label>
    </div>
</template>

<script setup>
/** PDF 页面和幻灯片共用图片格式及 JPEG 压缩质量设置。@author WangYunL */
defineProps({ disabled: Boolean });
const format = defineModel('format', { required: true, type: String });
const quality = defineModel('quality', { required: true, type: Number });
</script>

<style scoped>
.page-image-options, .page-image-options label { display: inline-flex; align-items: center; flex-wrap: wrap; gap: 5px 8px; }
.page-image-options select { color: inherit; padding: 5px 6px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); }
</style>
