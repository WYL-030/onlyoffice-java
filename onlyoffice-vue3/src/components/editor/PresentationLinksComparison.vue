<template>
    <section id="presentation-link-panel" class="presentation-links" aria-labelledby="presentation-links-heading">
        <header>
            <h2 id="presentation-links-heading">幻灯片链接</h2>
            <span v-if="summary">{{ summary }}</span>
        </header>
        <p v-if="comparison.partial" class="presentation-links__message" role="status">每侧最多展示前 100 个链接，超出部分可在源幻灯片中核对。</p>
        <p v-if="!comparison.items.length" class="presentation-links__message">当前展示范围内未发现链接设置变化。</p>
        <ol v-else class="presentation-links__changes">
            <li v-for="(change, index) in comparison.items" :key="index">
                <h3>{{ change.operation }} · {{ caption(change) }}</h3>
                <div class="presentation-links__pair">
                    <section v-for="side in sides" :key="side.key" :aria-label="side.label + '链接'">
                        <h4>{{ side.label }}</h4>
                        <template v-if="change[side.key]">
                            <p>{{ change[side.key].trigger === 'click' ? '点击' : '悬停' }} · {{ change[side.key].label }}</p>
                            <p class="presentation-links__target">{{ presentationLinkTargetText(change[side.key].target) }}</p>
                            <p v-if="presentationLinkActionText(change[side.key].target)" class="presentation-links__detail">
                                动作 · {{ presentationLinkActionText(change[side.key].target) }}
                            </p>
                            <p v-if="change[side.key].target.tooltip" class="presentation-links__detail">提示 · {{ change[side.key].target.tooltip }}</p>
                            <button v-if="change[side.key].target.slide" class="button button--quiet" type="button"
                                @click="emit('target', side.position, change[side.key].target.slide)">
                                查看{{ side.label }}第 {{ change[side.key].target.slide }} 张
                            </button>
                        </template>
                        <p v-else class="presentation-links__detail">无对应链接</p>
                    </section>
                </div>
            </li>
        </ol>
    </section>
</template>

<script setup>
import { computed } from 'vue';
import { presentationLinkActionText, presentationLinkCountText, presentationLinkTargetText } from '@/utils/presentationLinkComparison.js';

/** 外部地址在清单内作为文本，幻灯片跳转走当前比较的原页选择。@author WangYunL */
const props = defineProps({ comparison: { type: Object, required: true } });
const emit = defineEmits(['target']);
const sides = [{ key: 'before', position: 'left', label: '原稿' }, { key: 'after', position: 'right', label: '新版' }];
const summary = computed(() => presentationLinkCountText(props.comparison));

function caption(change) {
    const entry = change.before || change.after;
    return entry.carrier === 'text' ? `文字链接 · ${entry.owner}` : `对象链接 · ${entry.owner}`;
}
</script>

<style scoped>
.presentation-links { margin: 12px; border: 1px solid var(--office-line); border-radius: 8px; background: var(--office-surface); overflow-wrap: anywhere; }
.presentation-links header { display: flex; flex-wrap: wrap; align-items: baseline; gap: 8px 12px; padding: 10px 14px; border-bottom: 1px solid var(--office-line); }
.presentation-links header span, .presentation-links__detail, .presentation-links__message { color: var(--office-muted); font-size: 13px; }
.presentation-links h2 { margin: 0; font-size: 15px; }
.presentation-links h3 { margin: 0 0 8px; font-size: 14px; }
.presentation-links h4 { margin: 0 0 4px; font-size: 13px; }
.presentation-links__changes { list-style: none; margin: 0; padding: 0; }
.presentation-links__changes li { padding: 10px 14px; border-block-start: 1px solid var(--office-line); }
.presentation-links__changes li:first-child { border-block-start: 0; }
.presentation-links__message { margin: 10px 14px; }
.presentation-links__pair { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
.presentation-links__pair p { margin: 4px 0; }
.presentation-links__pair .button { margin-top: 4px; }
.presentation-links__target { font-weight: 600; }
@media (max-width: 560px) {
    .presentation-links__pair { grid-template-columns: minmax(0, 1fr); gap: 8px; }
}
</style>
