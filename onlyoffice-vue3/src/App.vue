<script setup>
import { ElConfigProvider } from 'element-plus';
import en from 'element-plus/es/locale/lang/en';
import zhCn from 'element-plus/es/locale/lang/zh-cn';
import { computed, defineAsyncComponent, onBeforeMount } from 'vue';
import { RouterView } from 'vue-router';
import EditorPane from '@/components/editor/EditorPane.vue';
import ComparisonPane from '@/components/editor/ComparisonPane.vue';
import { initializeTheme } from '@/hooks/core/useTheme';
import { useWorkspaceController } from '@/hooks/useWorkspaceController.js';
import { useUserStore } from '@/store/modules/user';
import ArtAppLayout from '@/views/index/index.vue';

/** 原生 Art Design Pro 布局承载业务路由及工作台在线编辑器。@author WangYunL */
const {
    active, immersive, notice, session, health, healthLabel,
    pageBindings, refreshWorkspacePage, onClosed, onSettled, reopen, navigatePreview, recordDocumentOpened, changeComparisonFiles,
    compareEditorHistory, editHistoryCopy, refreshDocuments
} = useWorkspaceController();
const userStore = useUserStore();
const locale = computed(() => (userStore.language === 'en' ? en : zhCn));
const PdfComparisonPane = defineAsyncComponent(() => import('@/components/editor/PdfComparisonPane.vue'));
const WorkbookComparisonPane = defineAsyncComponent(() => import('@/components/editor/WorkbookComparisonPane.vue'));

onBeforeMount(initializeTheme);
</script>

<template>
    <ElConfigProvider :locale="locale" size="default" :z-index="3000" :card="{ shadow: 'never' }">
        <ArtAppLayout v-slot="{ refreshView, pageTransition }" :session="session" :health="health"
            :health-label="healthLabel" :immersive="immersive" @refresh="refreshWorkspacePage">
            <div id="workspace" v-show="!immersive">
                <p v-if="notice.text" id="workspace-message" class="notice workspace-message" role="status" :data-tone="notice.tone">
                    {{ notice.text }}
                </p>
                <RouterView v-if="refreshView" v-slot="{ Component, route }">
                    <Transition :name="pageTransition" mode="out-in" appear>
                        <component :is="Component" v-if="Component" :key="route.path" v-bind="pageBindings(route.name)" />
                    </Transition>
                </RouterView>
            </div>
            <!-- 比较会话使用独立的只读组件，普通编辑器仍负责工作台保存。@author WangYunL -->
            <PdfComparisonPane v-if="active?.pdfComparison" :key="active.sessionId" :comparison="active.pdfComparison" @closed="onClosed" />
            <WorkbookComparisonPane v-else-if="active?.workbookComparison" :key="active.sessionId"
                :comparison="active.workbookComparison" @closed="onClosed" />
            <ComparisonPane v-else-if="active?.comparison" :key="active.sessionId" :comparison="active.comparison"
                :inline="active.layout === 'inline'" :can-change-files="Boolean(active.comparisonPicker)"
                @closed="onClosed" @change-files="changeComparisonFiles" />
            <EditorPane v-else-if="active" :key="active.sessionId" :launch="active" :inline="active.layout === 'inline'"
                :refresh-documents="refreshDocuments"
                @closed="onClosed" @settled="onSettled" @reopen="reopen" @navigate="navigatePreview" @opened="recordDocumentOpened"
                @compare-history="compareEditorHistory" @edit-copy="editHistoryCopy" />
        </ArtAppLayout>
    </ElConfigProvider>
</template>
