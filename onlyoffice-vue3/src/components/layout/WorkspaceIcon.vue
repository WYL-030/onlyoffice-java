<script setup>
import { computed } from 'vue';
import ArtSvgIcon from '@/components/core/base/art-svg-icon/index.vue';

/** 将工作台语义图标映射到 Art Design Pro 的本地 Remix 图标。@author WangYunL */
const props = defineProps({ name: { type: String, required: true } });
const glyphs = {
    folder: 'folder-2-line', upload: 'upload-2-line', search: 'search-line', refresh: 'refresh-line',
    file: 'file-list-3-line', link: 'link', pdf: 'file-pdf-2-line', 'chevron-down': 'arrow-down-s-line',
    more: 'more-line', download: 'download-2-line', eye: 'eye-line', edit: 'edit-line',
    plus: 'add-line', printer: 'printer-line', settings: 'settings-3-line', history: 'history-line',
    review: 'task-line', menu: 'menu-line', 'menu-fold': 'menu-fold-line', 'menu-unfold': 'menu-unfold-line',
    close: 'close-line', expand: 'fullscreen-line', contract: 'fullscreen-exit-line',
    user: 'user-3-line', layout: 'layout-line', layers: 'stack-line', check: 'check-line',
    convert: 'repeat-line', copy: 'file-copy-2-line', share: 'share-line', pages: 'pages-line', form: 'survey-line',
    scan: 'scan-2-line', trash: 'delete-bin-6-line', undo: 'arrow-go-back-line', redo: 'arrow-go-forward-line',
    move: 'folder-transfer-line', up: 'arrow-up-s-line', info: 'information-line', shield: 'shield-check-line',
    word: 'file-word-2-line', sheet: 'file-excel-2-line', slides: 'slideshow-3-line', formula: 'function-line',
    tag: 'price-tag-3-line', filter: 'filter-3-line', list: 'list-check-2', comment: 'chat-3-line',
    image: 'image-line', text: 'text', compress: 'file-zip-line', crop: 'crop-line', watermark: 'drop-line',
    lock: 'lock-2-line', unlock: 'lock-unlock-line', replace: 'exchange-2-line', split: 'scissors-cut-line',
    star: 'star-line', sign: 'pen-nib-line', save: 'save-line', attachment: 'attachment-2',
    grid: 'grid-line', external: 'external-link-line', send: 'send-plane-line', timer: 'timer-line'
};
const icon = computed(() => 'ri:' + (glyphs[props.name] || glyphs.file));
</script>

<template>
    <ArtSvgIcon :icon="icon" aria-hidden="true" class="workspace-icon" />
</template>
