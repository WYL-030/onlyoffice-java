<template>
    <section class="library-folder-bar" aria-labelledby="shared-folders-title" :aria-busy="loading">
        <div class="library-folder-bar__top">
            <h2 id="shared-folders-title">共享文件夹</h2>
            <div v-if="canManage || (selected && !error)" class="library-folder-bar__commands">
                <LibraryFolderLinkButton v-if="link" :link="link" @copied="emit('link-copied')" />
                <!-- 文件夹下载保持直接可用，收藏、清单和管理集中在同一菜单。@author WangYunL -->
                <ElButton v-if="selected && !error" size="small" class="workspace-action" :loading="downloadKind === 'zip'"
                    :disabled="Boolean(downloadKind) && downloadKind !== 'zip'" @click="emit('download', 'zip')">
                    <WorkspaceIcon v-if="downloadKind !== 'zip'" name="download" />下载文件夹 ZIP
                </ElButton>
                <ElButton v-if="canManage" size="small" class="workspace-action" @click="emit('create')"><WorkspaceIcon name="plus" />新建文件夹</ElButton>
                <WorkspaceActionMenu v-if="selected && !error">
                    <ElButton size="small" class="workspace-action" :loading="favoriteSaving || downloadKind === 'inventory' || downloadKind === 'checked-zip'">
                        文件夹操作<WorkspaceIcon name="chevron-down" />
                    </ElButton>
                    <template #items>
                        <ElDropdownItem v-if="favoritesReady" :disabled="favoriteSaving" @click="emit('toggle-favorite', selected.id)">
                            <WorkspaceIcon name="star" />{{ favoriteSelected ? '取消收藏' : '收藏文件夹' }}
                        </ElDropdownItem>
                        <ElDropdownItem :disabled="Boolean(downloadKind)" @click="emit('download', 'inventory')">
                            <WorkspaceIcon name="list" />导出目录清单
                        </ElDropdownItem>
                        <ElDropdownItem :disabled="Boolean(downloadKind)" @click="emit('download', 'checked-zip')">
                            <WorkspaceIcon name="shield" />下载含校验清单的 ZIP
                        </ElDropdownItem>
                        <template v-if="canManage">
                            <!-- 当前共享目录作为 ZIP 导入的父目录。@author WangYunL 2026-12-19 -->
                            <ElDropdownItem @click="emit('import-zip')"><WorkspaceIcon name="upload" />导入 ZIP 压缩包</ElDropdownItem>
                            <ElDropdownItem divided @click="emit('action', 'rename')"><WorkspaceIcon name="edit" />重命名文件夹</ElDropdownItem>
                            <ElDropdownItem @click="emit('action', 'move')"><WorkspaceIcon name="move" />移动文件夹</ElDropdownItem>
                            <ElDropdownItem @click="emit('action', 'remove')"><WorkspaceIcon name="trash" />移除空文件夹</ElDropdownItem>
                        </template>
                    </template>
                </WorkspaceActionMenu>
            </div>
        </div>
        <div v-if="error" class="library-folder-bar__message" role="alert">{{ error }} <ElButton link @click="emit('refresh')">重试</ElButton></div>
        <template v-else>
            <p v-if="missing" class="library-folder-bar__message" role="status">链接指向的文件夹不存在，已显示所有位置。</p>
            <p v-if="downloadError" class="library-folder-bar__message library-folder-bar__download-error" role="alert">{{ downloadError }}</p>
            <p v-if="favoritesError" class="library-folder-bar__message library-folder-bar__download-error" role="alert">
                {{ favoritesError }} <ElButton link @click="emit('refresh-favorites')">刷新收藏</ElButton>
            </p>
            <nav v-if="favorites.length" class="library-folder-bar__favorites" aria-label="收藏的文件夹">
                <span class="library-folder-bar__message">收藏的文件夹</span>
                <div class="library-folder-bar__list">
                    <button v-for="folder in favorites" :key="folder.id" type="button" :aria-current="scope === folder.id ? 'page' : undefined"
                        @click="emit('navigate', folder.id)">
                        <span class="library-folder-bar__star" aria-hidden="true">★</span><span>{{ folder.label }}</span>
                    </button>
                </div>
            </nav>
            <nav class="library-folder-bar__breadcrumbs" aria-label="文件夹路径">
                <button type="button" :aria-current="scope === allLibraryLocations ? 'page' : undefined"
                    @click="emit('navigate', allLibraryLocations)">所有位置</button>
                <template v-for="folder in breadcrumb" :key="folder.id">
                    <span aria-hidden="true">/</span>
                    <button type="button" :aria-current="scope === folder.id ? 'page' : undefined" @click="emit('navigate', folder.id)">{{ folder.name }}</button>
                </template>
            </nav>
            <div class="library-folder-bar__list">
                <button v-if="!selected" type="button" :aria-pressed="scope === libraryRoot" @click="emit('navigate', libraryRoot)">未归档</button>
                <button v-for="folder in children" :key="folder.id" type="button" @click="emit('navigate', folder.id)">
                    <WorkspaceIcon name="folder" />{{ folder.name }}
                </button>
                <span v-if="selected && !children.length" class="library-folder-bar__message">暂无子文件夹</span>
            </div>
        </template>
    </section>
</template>

<script setup>
import { ElButton, ElDropdownItem } from 'element-plus';
import LibraryFolderLinkButton from './LibraryFolderLinkButton.vue';
import WorkspaceActionMenu from '@/components/layout/WorkspaceActionMenu.vue';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import { allLibraryLocations, libraryRoot } from '@/hooks/useLibraryFolders.js';

/** 目录链接、收藏和下载供有浏览权限的账号使用。@author WangYunL */
defineProps({ scope: String, selected: Object, breadcrumb: Array, children: Array, canManage: Boolean, loading: Boolean, error: String,
    downloadKind: String, downloadError: String, favorites: { type: Array, default: () => [] }, favoritesReady: Boolean,
    favoriteSelected: Boolean, favoriteSaving: Boolean, favoritesError: String, link: String, missing: Boolean });
const emit = defineEmits(['navigate', 'create', 'action', 'refresh', 'download', 'toggle-favorite', 'refresh-favorites', 'link-copied', 'import-zip']);
</script>

<style scoped>
/* 文件夹用紧凑单行组，名称长时继续换行。@author WangYunL */
.library-folder-bar {
    display: grid; gap: 8px; padding: 10px 16px; margin-bottom: var(--office-gap);
    border: 1px solid var(--office-line); border-radius: var(--office-card-radius); background: var(--office-surface);
}
.library-folder-bar__top, .library-folder-bar__commands, .library-folder-bar__breadcrumbs, .library-folder-bar__list { display: flex; align-items: center; flex-wrap: wrap; gap: 7px; }
.library-folder-bar__top { justify-content: space-between; }
.library-folder-bar h2 { margin: 0; font-size: 15px; }
.library-folder-bar :is(button, span) { overflow-wrap: anywhere; }
.library-folder-bar__breadcrumbs button { padding: 2px 4px; color: var(--office-ink); background: none; border: 0; cursor: pointer; font-size: 13px; }
.library-folder-bar__breadcrumbs button[aria-current='page'] { color: var(--el-color-primary); font-weight: 650; }
.library-folder-bar__list button { display: flex; align-items: center; gap: 6px; max-width: 100%; padding: 5px 10px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: var(--office-ink); cursor: pointer; }
.library-folder-bar__list button[aria-pressed='true'] { border-color: var(--el-color-primary); color: var(--el-color-primary); }
.library-folder-bar__list svg { flex-shrink: 0; width: 15px; height: 15px; }
.library-folder-bar__favorites { display: grid; gap: 6px; min-width: 0; padding-block: 4px 8px; border-bottom: 1px solid var(--office-line); }
.library-folder-bar__favorites .library-folder-bar__list { max-height: 148px; overflow: auto; padding: 2px; }
.library-folder-bar__favorites button { text-align: left; }
.library-folder-bar__favorites button[aria-current='page'] { border-color: var(--el-color-primary); color: var(--el-color-primary); }
.library-folder-bar__star { flex-shrink: 0; color: var(--el-color-warning); }
.library-folder-bar__message { color: var(--office-muted); font-size: 13px; }
.library-folder-bar__download-error { margin: 0; color: var(--el-color-danger); }
</style>
