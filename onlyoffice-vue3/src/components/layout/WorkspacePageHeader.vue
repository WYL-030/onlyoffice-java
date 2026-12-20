<template>
    <header class="workspace-page-header">
        <div class="workspace-page-header__title">
            <span class="workspace-page-header__icon"><WorkspaceIcon :name="icon" /></span>
            <div>
                <h1 :id="headingId" tabindex="-1">{{ title }}</h1>
                <p v-if="description">{{ description }}</p>
            </div>
        </div>
        <div v-if="$slots.default" class="workspace-page-header__actions workspace-actions">
            <slot />
        </div>
    </header>
</template>

<script setup>
import WorkspaceIcon from './WorkspaceIcon.vue';

/** 统一工作台页面标题及主操作位置，具体按钮由各业务页面提供。@author WangYunL */
defineProps({
    headingId: { type: String, required: true },
    title: { type: String, required: true },
    icon: { type: String, required: true },
    description: String
});
</script>
