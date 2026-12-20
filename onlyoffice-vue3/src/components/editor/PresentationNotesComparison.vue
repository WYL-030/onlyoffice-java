<template>
    <section id="presentation-note-panel" class="presentation-notes" aria-labelledby="presentation-note-title">
        <header>
            <h2 id="presentation-note-title">演讲者备注</h2>
            <span>{{ speakerNoteLabels[pair.noteState] }}</span>
        </header>
        <div class="presentation-notes__columns">
            <section v-for="side in sides" :key="side.key" class="presentation-notes__side" :aria-label="side.label + '演讲者备注'">
                <h3>{{ side.label }}</h3>
                <p v-if="!pair[side.key]">无对应幻灯片</p>
                <p v-else-if="!runs[side.key].length">无演讲者备注</p>
                <div v-else class="presentation-notes__text">
                    <span v-for="(run, index) in runs[side.key]" :key="index" :class="{ 'is-changed': run.changed }"
                        :data-side="side.key">{{ run.text }}</span>
                </div>
                <p v-if="pair[side.key + 'Notes']?.truncated" class="presentation-notes__notice">备注较长。这里显示前 12,000 个字符，差异以完整备注为准。</p>
            </section>
        </div>
    </section>
</template>

<script setup>
import { computed } from 'vue';
import { markSpeakerNoteLines, speakerNoteLabels } from '@/utils/presentationSpeakerNotes.js';

/** 备注与同一组画面对照，共用原稿和新版的位置。@author WangYunL */
const props = defineProps({ pair: { type: Object, required: true } });
const sides = [{ key: 'left', label: '原稿' }, { key: 'right', label: '新版' }];
const runs = computed(() => markSpeakerNoteLines(props.pair.leftNotes?.text, props.pair.rightNotes?.text));
</script>

<style scoped>
.presentation-notes { margin: 12px; border: 1px solid var(--office-line); border-radius: 8px; background: var(--office-surface); }
.presentation-notes header { display: flex; flex-wrap: wrap; align-items: baseline; gap: 8px 12px; padding: 10px 14px; border-bottom: 1px solid var(--office-line); }
.presentation-notes header span { color: var(--office-muted); font-size: 13px; }
.presentation-notes h2 { margin: 0; font-size: 15px; }
.presentation-notes h3 { margin: 0 0 6px; font-size: 13px; }
.presentation-notes__columns { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); }
.presentation-notes__side { min-width: 0; padding: 12px 14px; }
.presentation-notes__side + .presentation-notes__side { border-inline-start: 1px solid var(--office-line); }
.presentation-notes__side p { margin: 0; color: var(--office-muted); font-size: 13px; }
.presentation-notes__text { font-size: 14px; line-height: 1.65; white-space: pre-wrap; overflow-wrap: anywhere; }
.presentation-notes__text .is-changed[data-side=left] { color: var(--office-error); text-decoration: line-through; }
.presentation-notes__text .is-changed[data-side=right] { color: var(--office-success); text-decoration: underline; }
.presentation-notes__side .presentation-notes__notice { margin-top: 8px; }
@media (max-width: 560px) {
    .presentation-notes__columns { grid-template-columns: minmax(0, 1fr); }
    .presentation-notes__side + .presentation-notes__side { border-inline-start: 0; border-top: 1px solid var(--office-line); }
}
</style>
