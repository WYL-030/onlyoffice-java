<template>
    <div class="comparison-download-menu">
        <ElDropdown trigger="click" :disabled="disabled" @command="choose">
            <ElButton native-type="button" type="primary" :disabled="disabled" :loading="Boolean(downloading)" aria-label="下载比较结果">
                {{ downloading ? '正在下载…' : '下载比较结果' }}
                <ElIcon v-if="!downloading" class="el-icon--right"><ArrowDown /></ElIcon>
            </ElButton>
            <template #dropdown>
                <!-- 使用离线图标区分格式下载和清稿入口。@author WangYunL -->
                <ElDropdownMenu>
                    <ElDropdownItem v-for="(format, key) in comparisonDownloads" :key="key" :command="key">
                        <WorkspaceIcon name="download" />{{ format.label }}
                    </ElDropdownItem>
                    <ElDropdownItem command="clean" divided><WorkspaceIcon name="review" />下载清稿</ElDropdownItem>
                </ElDropdownMenu>
            </template>
        </ElDropdown>
        <ComparisonCleanDownload ref="clean" :comparison="cleanPair" @reopen="emit('reopen')" />
    </div>
</template>

<script setup>
import { computed, nextTick, ref } from 'vue';
import { ElButton, ElDropdown, ElDropdownItem, ElDropdownMenu, ElIcon } from 'element-plus';
import { ArrowDown } from '@element-plus/icons-vue';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import { comparisonDownloads, useComparisonDownload } from '@/hooks/useComparisonDownload.js';
import ComparisonCleanDownload from './ComparisonCleanDownload.vue';

/** 将各类比较产物归入同一菜单，保留清稿另行确认。@author WangYunL */
const props = defineProps({ comparison: Object, cleanPair: Object });
const emit = defineEmits(['error', 'reopen']);
const clean = ref(null);
const { downloading, download } = useComparisonDownload(() => props.comparison, text => emit('error', text));
const disabled = computed(() => !props.comparison?.previewKey || Boolean(downloading.value));

async function choose(kind) {
    if (disabled.value) return;
    if (kind === 'clean') {
        await nextTick();
        clean.value?.show();
    } else {
        void download(kind);
    }
}
</script>
