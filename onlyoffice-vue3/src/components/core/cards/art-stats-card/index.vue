<!-- 改编自 Art Design Pro 的 art-stats-card。@author Art Design Pro Team @author WangYunL -->
<template>
    <button type="button" class="art-stats-card" :aria-pressed="pressed" :aria-controls="controls" @click="emit('select')">
        <span v-if="icon" class="art-stats-card__icon" aria-hidden="true"><ArtSvgIcon :icon="icon" /></span>
        <span class="art-stats-card__details">
            <span class="art-stats-card__title">{{ title }}</span>
            <span class="art-stats-card__count"><strong>{{ count }}</strong><span v-if="unit"> {{ unit }}</span></span>
        </span>
    </button>
</template>

<script setup>
import ArtSvgIcon from '@/components/core/base/art-svg-icon/index.vue';

/** 使用实时数据，统计卡片同时作为可键盘操作的筛选按钮。@author WangYunL */
defineOptions({ name: 'ArtStatsCard' });
defineProps({
    title: { type: String, required: true },
    count: { type: Number, required: true },
    icon: { type: String, default: '' },
    unit: { type: String, default: '' },
    pressed: Boolean,
    controls: { type: String, default: undefined }
});
const emit = defineEmits(['select']);
</script>

<style scoped>
.art-stats-card {
    display: flex;
    align-items: center;
    gap: 12px;
    min-width: 0;
    min-height: 80px;
    padding: 11px 15px;
    border: 1px solid var(--office-stats-line, var(--office-line));
    border-radius: var(--office-card-radius);
    background: var(--office-stats-surface, var(--office-surface));
    color: var(--office-ink);
    text-align: left;
    cursor: pointer;
}
.art-stats-card:hover, .art-stats-card[aria-pressed="true"] { border-color: var(--office-stats-ink, var(--office-accent)); }
.art-stats-card[aria-pressed="true"] { box-shadow: inset 0 0 0 1px var(--office-stats-ink, var(--office-accent)); }
.art-stats-card:focus-visible { outline: 2px solid var(--office-accent); outline-offset: 2px; }
.art-stats-card__icon {
    display: grid;
    flex: 0 0 40px;
    place-items: center;
    width: 40px;
    height: 40px;
    border-radius: var(--office-control-radius);
    background: var(--office-stats-icon, var(--office-accent-soft));
    color: var(--office-stats-ink, var(--office-accent));
}
.art-stats-card__icon :deep(svg) { width: 21px; height: 21px; }
.art-stats-card__details { display: grid; gap: 4px; min-width: 0; }
.art-stats-card__title { color: var(--office-ink); white-space: nowrap; font-size: 14px; font-weight: 600; }
.art-stats-card__count { color: var(--office-muted); font-size: 12px; overflow-wrap: anywhere; }
.art-stats-card__count strong { color: var(--office-ink); font-size: 20px; line-height: 1; font-variant-numeric: tabular-nums; }

@media (max-width: 900px) {
    .art-stats-card { gap: 9px; padding-inline: 10px; }
    .art-stats-card__icon { flex-basis: 36px; width: 36px; height: 36px; }
}

@media (max-width: 620px) {
    .art-stats-card { min-height: 63px; gap: 8px; padding: 8px 9px; }
    .art-stats-card__icon { flex-basis: 31px; width: 31px; height: 31px; }
    .art-stats-card__icon :deep(svg) { width: 17px; height: 17px; }
    .art-stats-card__title { font-size: 13px; }
    .art-stats-card__count strong { font-size: 17px; }
}
</style>
