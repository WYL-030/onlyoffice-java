<template>
    <section class="workspace-content document-workspace" aria-labelledby="upload-title">
        <WorkspacePageHeader heading-id="upload-title" title="文件库" icon="folder">
            <ElButton class="document-command document-workspace__tools" aria-haspopup="dialog" @click="toolsDialog.show()">
                <WorkspaceIcon name="search" />文档工具
            </ElButton>
            <ElButton class="document-command document-workspace__compare" @click="compareDialog.show()">
                <WorkspaceIcon name="layers" />比较文档
            </ElButton>
            <ElButton class="document-command" @click="blankDialog.show(intakeFolder)"><WorkspaceIcon name="plus" />新建文档</ElButton>
            <ElButton id="document-upload-trigger" type="primary" class="document-command" @click="uploadDialog.show(undefined, intakeFolder)">
                <WorkspaceIcon name="upload" />上传文档
            </ElButton>
        </WorkspacePageHeader>

        <LibraryFolderBar :scope="folderScope" :selected="selectedFolder" :breadcrumb="folderBreadcrumb" :children="childFolders"
            :can-manage="canManageFolders && !folderError" :loading="foldersLoading" :error="folderError"
            :favorites="folderShortcuts" :favorites-ready="folderFavoritesReady" :favorite-selected="folderFavoriteIds.includes(folderScope)"
            :favorite-saving="savingFolderFavorite" :favorites-error="folderFavoritesError"
            :link="folderLink" :missing="folderLinkMissing"
            :download-kind="folderDownloadKind" :download-error="folderDownloadError?.id === folderScope ? folderDownloadError.text : ''"
            @navigate="navigateFolder" @refresh="refreshFolders" @create="createFolder" @action="manageFolder" @download="downloadFolder"
            @import-zip="openTool('import-zip')"
            @link-copied="notify('文件夹链接已复制。', 'success')"
            @toggle-favorite="toggleFolderFavorite" @refresh-favorites="refreshFolderFavorites" />
        <div class="document-type-filters" role="group" aria-label="按文件类型筛选">
            <ArtStatsCard v-for="format in formats" :key="format.value" class="document-type-tile" :data-format="format.value"
                :title="format.label" :icon="format.icon" :count="formatCounts[format.value]" unit="个文件" :pressed="category === format.value"
                controls="document-file-results" @select="toggleFormat(format.value)" />
        </div>

        <section id="document-file-results" class="art-card-sm document-library" aria-labelledby="documents-title">
            <header class="document-library__bar workspace-list-bar">
                <div class="workspace-list-heading">
                    <h2 id="documents-title" tabindex="-1">文件列表</h2>
                    <span class="workspace-list-count" aria-live="polite">{{ fileCount }}</span>
                    <span v-if="sizeLabel && visibleFiles.length && visibleBytes !== null" class="workspace-list-count" :title="visibleBytes + ' 字节'">
                        合计 {{ formatSize(visibleBytes) }}
                    </span>
                    <ElButton v-if="category !== 'all'" id="document-reset-type" type="primary" link @click="category = 'all'">全部类型</ElButton>
                </div>
                <div class="document-library__filters workspace-actions">
                    <ElInput id="document-search" v-model="query" aria-label="搜索文件名" placeholder="搜索文件名" clearable class="document-search">
                        <template #prefix><WorkspaceIcon name="search" /></template>
                    </ElInput>
                    <ElButton class="document-command" @click="openContentSearch"><WorkspaceIcon name="search" />搜正文</ElButton>
                    <ElButton class="document-command" :aria-pressed="Boolean(updatedDateLabel)"
                        @click="updatedDateDialog.show(updatedDates)">更新时间<span v-if="updatedDateLabel"> · {{ updatedDateLabel }}</span></ElButton>
                    <ElButton class="document-command document-library__size-filter" aria-label="筛选文件大小" aria-haspopup="dialog"
                        :aria-pressed="Boolean(sizeLabel)" @click="sizeDialog.show(sizeRange)">
                        文件大小<span v-if="sizeLabel"> · {{ sizeLabel }}</span>
                    </ElButton>
                    <ElButton v-if="hasVisibleImages" class="document-command" :aria-pressed="showImageThumbnails"
                        @click="showImageThumbnails = !showImageThumbnails"><WorkspaceIcon name="image" />图片缩略图</ElButton>
                    <label class="document-sort">排序
                        <select v-model="sortOrder" aria-label="文件排序">
                            <option v-if="currentView === 'recent'" value="recent">最近打开</option>
                            <option value="updated-desc">最近更新</option>
                            <option value="updated-asc">最早更新</option>
                            <option value="name-asc">文件名正序</option>
                            <option value="name-desc">文件名倒序</option>
                            <option value="size-desc">大小从大到小</option>
                            <option value="size-asc">大小从小到大</option>
                        </select>
                    </label>
                    <ElButton class="document-command" :disabled="loading || !!error || !visibleFiles.length" @click="exportVisibleFiles">
                        导出当前列表
                    </ElButton>
                    <ElButton v-if="!selectedIds.size" class="document-command" :disabled="loading || !!error" @click="selectionDialog.show()">
                        勾选清单
                    </ElButton>
                    <ElButton id="refresh-button" class="document-command" :loading="loading" @click="emit('reload')">
                        <WorkspaceIcon name="refresh" />刷新
                    </ElButton>
                </div>
            </header>
            <div class="document-library__views" role="group" aria-label="文件显示范围">
                <button v-for="view in views" :key="view.key" type="button" :aria-pressed="currentView === view.key"
                    @click="currentView = view.key">{{ view.label }}</button>
                <ElButton @click="openSavedViews">常用视图</ElButton>
                <span v-if="activityError" class="document-activity-error" role="status">{{ activityError }}
                    <ElButton link @click="refreshActivity">重试</ElButton>
                </span>
                <div class="document-library__tag-filter">
                    <ElButton class="document-command" aria-label="标签筛选" :aria-pressed="Boolean(tagFilterLabel)"
                        :title="tagFilterLabel" @click="tagFilterDialog.show(tagFilter)">
                        标签筛选<span v-if="tagFilter.mode === 'untagged'"> · 未打标签</span>
                        <span v-else-if="tagFilter.ids.length"> · {{ tagFilter.ids.length }} 个</span>
                    </ElButton>
                    <ElButton class="document-command" @click="tagDialog.show()">管理标签</ElButton>
                    <span v-if="missingActiveTags" class="document-activity-error" role="status">所选标签已失效，请重新选择。</span>
                </div>
            </div>
            <div v-if="visibleFiles.length || selectedIds.size" class="document-library__batch" aria-label="批量文件操作">
                <ElButton :disabled="!visibleFiles.length || downloading" @click="selectVisible">选中本页前 {{ batchLimit }} 项</ElButton>
                <WorkspaceActionMenu :persistent="false" @command="appendVisibleType">
                    <ElButton :disabled="downloading || (!visibleSelectionGroups.length && !hasVisibleSelection)">
                        按类型勾选<WorkspaceIcon name="chevron-down" />
                    </ElButton>
                    <template #items>
                        <ElDropdownItem v-for="group in visibleSelectionGroups" :key="group.value" :command="group.value"
                            :disabled="selectedIds.size >= batchLimit">
                            {{ group.label }}（{{ group.ids.length }} 项可加入）
                        </ElDropdownItem>
                        <ElDropdownItem v-if="hasVisibleSelection" command="clear-visible" :divided="Boolean(visibleSelectionGroups.length)">
                            取消勾选当前列表
                        </ElDropdownItem>
                    </template>
                </WorkspaceActionMenu>
                <span aria-live="polite">已选 {{ selectedIds.size }} / {{ batchLimit }}</span>
                <span v-if="selectedIds.size && selectedBytes !== null" :title="selectedBytes + ' 字节'" role="status">
                    已选合计 {{ formatSize(selectedBytes) }}
                    <span v-if="selectedBytes > zipByteLimit" class="document-activity-error"> · 超过 ZIP 的 200 MB 上限</span>
                </span>
                <ElButton v-if="selectedIds.size" :disabled="downloading" @click="selectionDialog.show()">核对所选</ElButton>
                <ElButton v-if="selectedIds.size" link :disabled="downloading" @click="clearSelection">清除选择</ElButton>
                <ElButton type="primary" plain :disabled="!selectedIds.size" :loading="downloading" @click="downloadSelected">下载 ZIP</ElButton>
                <label v-if="selectedIds.size" class="document-library__archive-checksum">
                    <input v-model="includeChecksums" type="checkbox" :disabled="downloading"> 附 SHA-256 校验清单
                </label>
                <ElButton :disabled="!selectedIds.size || downloading" @click="openConversionQueue">批量转换</ElButton>
                <ElButton v-if="selectedIds.size" :disabled="selectedFolderFiles.length !== selectedIds.size || downloading"
                    @click="batchRenameDialog.show(selectedFilesInOrder)">批量重命名</ElButton>
                <ElButton v-if="selectedOfficeFiles.length" :disabled="downloading"
                    @click="officePropertiesBatchDialog.show(selectedOfficeFiles)">批量清理属性</ElButton>
                <ElButton v-if="selectedPresentations.length" :disabled="downloading"
                    @click="presentationInspectionBatchDialog.show(selectedPresentations)">批量检查 PPTX（{{ selectedPresentations.length }}）</ElButton>
                <ElButton v-if="selectedWordDocuments.length" :disabled="downloading"
                    @click="wordCommentsExportDialog.show(selectedWordDocuments)">汇总 Word 批注（{{ selectedWordDocuments.length }}）</ElButton>
                <ElButton :disabled="!selectedPdfs.length || downloading" @click="openPdfPages">整理 PDF</ElButton>
                <ElButton v-if="selectedImages.length" :disabled="downloading" @click="imagePdfDialog.show(selectedImages)">图片合并为 PDF</ElButton>
                <ElButton v-if="selectedImages.length > 1" :disabled="downloading" @click="imageBatchOcrDialog.show(selectedImages)">
                    批量识别图片（{{ selectedImages.length }}）
                </ElButton>
                <ElButton v-if="selectedComparison" :disabled="downloading"
                    title="按勾选顺序设置原稿和新版"
                    @click="compareNamedFiles(...selectedComparison.ids)">{{ selectedComparison.label }}</ElButton>
                <ElButton v-if="selectedIds.size" :disabled="selectedTagFiles.length !== selectedIds.size || downloading"
                    :title="selectedTagFiles.length !== selectedIds.size ? '个人标签仅用于普通文件库' : undefined"
                    @click="tagDialog.show(selectedTagFiles)">批量打标签</ElButton>
                <ElButton v-if="selectedIds.size && canManageFolders && !folderError"
                    :disabled="selectedFolderFiles.length !== selectedIds.size || downloading"
                    @click="folderAction.show('files', { files: selectedFolderFiles })">移动到文件夹</ElButton>
                <ElButton v-if="selectedIds.size && canManageFolders && !folderError && folderTree.length"
                    :disabled="selectedFolderFiles.length !== selectedIds.size || downloading"
                    @click="folderBatchCopyDialog.show(selectedFolderFiles)">复制到文件夹</ElButton>
                <ElButton v-if="selectedIds.size && session?.libraryTrashAllowed"
                    :disabled="selectedFolderFiles.length !== selectedIds.size || downloading"
                    @click="trashBatchDialog.show('move', selectedFolderFiles)">批量移入回收站</ElButton>
                <span v-if="batchError" class="document-activity-error" role="alert">{{ batchError }}</span>
            </div>

            <p v-if="error || folderLinkPending || (loading && !documents.length)" class="list-message" role="status">
                {{ error || (folderLinkPending ? '正在读取文件夹…' : '正在读取文档…') }}
            </p>
            <div v-else-if="!visibleFiles.length" class="document-library__empty">
                <span class="document-empty__glyph" aria-hidden="true"><WorkspaceIcon :name="filtering ? 'search' : 'folder'" /></span>
                <p class="document-empty__heading">{{ emptyText }}</p>
                <ElButton v-if="filtering || currentView !== 'all' || folderScope !== allLibraryLocations" @click="resetView">查看全部文件</ElButton>
                <ElButton v-else type="primary" plain @click="uploadDialog.show()">上传第一个文件</ElButton>
            </div>

            <div v-if="visibleFiles.length" class="document-library__table-wrap">
                <table class="document-library__grid">
                    <thead>
                        <tr>
                            <th scope="col" class="document-library__selection"><span class="sr-only">选择</span></th>
                            <th scope="col">文件名</th>
                            <th scope="col" class="document-library__metadata">大小</th>
                            <th scope="col" class="document-library__metadata">更新时间<small>（北京时间）</small></th>
                            <th scope="col" class="document-library__operation">操作</th>
                        </tr>
                    </thead>
                    <tbody id="document-rows">
                        <tr v-for="file in visibleFiles" :id="`library-file-${file.id}`" :key="file.id"
                            :class="{ 'document-library__located-row': locatedFileId === file.id }"
                            :tabindex="locatedFileId === file.id ? -1 : undefined">
                            <td class="document-library__selection">
                                <input type="checkbox" :aria-label="'选择 ' + file.name" :checked="selectedIds.has(file.id)"
                                    title="按住 Shift 可连续选择"
                                    :disabled="downloading || pending.includes(file.id) || (!selectedIds.has(file.id) && selectedIds.size >= batchLimit)"
                                    @click="toggleSelected(file.id, $event)">
                            </td>
                            <td class="document-library__name">
                                <div class="document-library__file">
                                    <LibraryImageThumbnail v-if="showImageThumbnails && isImageDocument(file.fileType)" :key="file.updatedAt"
                                        :file="file" @preview="viewFile(file, true)" />
                                    <span v-else class="document-library__file-icon" :data-format="formatCategory(file.fileType)" aria-hidden="true"><WorkspaceIcon name="file" /></span>
                                    <div class="document-library__file-copy">
                                        <span class="document-name" :title="file.name">{{ file.name }}</span>
                                        <span class="document-library__format">{{ file.fileType.toUpperCase() }}<span class="document-library__mobile-meta"> · {{ formatSize(file.size) }} · {{ formatLibraryUpdatedAt(file.updatedAt) }}</span></span>
                                        <span v-if="file.editLocked" class="document-edit-lock-label">编辑已锁定</span>
                                        <div v-if="tagEligible.has(file.id)" class="document-library__file-tags" aria-label="文件标签">
                                            <button v-for="tag in tagsByFile.get(file.id) || []" :key="tag.id" class="document-tag"
                                                type="button" :data-color="tag.color" :aria-pressed="tagFilter.ids.includes(tag.id)"
                                                :aria-label="`按标签 ${tag.name} 筛选`" @click="selectSingleTag(tag.id)">{{ tag.name }}</button>
                                            <ElButton link native-type="button" :aria-label="`编辑文件标签 ${file.name}`" @click="tagDialog.show([file])">标签</ElButton>
                                        </div>
                                    </div>
                                </div>
                            </td>
                            <td class="document-library__metadata" :title="Number.isSafeInteger(file.size) ? file.size + ' 字节' : undefined">
                                {{ formatSize(file.size) }}
                            </td>
                            <td class="document-library__metadata">{{ formatLibraryUpdatedAt(file.updatedAt) }}</td>
                            <td class="document-library__operation">
                                <span v-if="pending.includes(file.id)" class="document-actions-note" role="status">正在确认保存…</span>
                                <div v-else class="document-library__actions">
                                    <button type="button" class="document-favorite" :aria-label="(favoriteIds.has(file.id) ? '取消收藏 ' : '收藏 ') + file.name"
                                        :aria-pressed="favoriteIds.has(file.id)" :title="favoriteIds.has(file.id) ? '取消收藏' : '收藏'"
                                        :disabled="saving.has(file.id)" @click="toggleFavorite(file.id)">{{ favoriteIds.has(file.id) ? '★' : '☆' }}</button>
                                    <ElButton link :aria-label="'查看' + file.name" @click="viewFile(file, true)">{{ canQuickPreview(file.fileType) ? '预览' : '查看' }}</ElButton>
                                    <ElButton v-if="file.editable && !file.editLocked" link type="primary" :aria-label="'编辑' + file.name"
                                        @click="open(file, 'edit')">编辑</ElButton>
                                    <a class="document-library__link" :aria-label="'下载' + file.name" :href="apiUrl('documents/' + encode(file.id) + '/download')">下载</a>
                                    <WorkspaceActionMenu v-if="file.fileManagementAllowed" :persistent="false"
                                        max-height="min(55dvh, 420px)" @command="openFileAction(file, $event)">
                                        <ElButton link class="workspace-action" :aria-label="'更多操作 ' + file.name">
                                            更多<WorkspaceIcon name="chevron-down" />
                                        </ElButton>
                                        <template #items>
                                            <ElDropdownItem v-if="documentFileTools(file).length" command="find-file-tools">
                                                <WorkspaceIcon name="search" />查找此文件的工具
                                            </ElDropdownItem>
                                            <ElDropdownItem command="info"><WorkspaceIcon name="info" />文件信息</ElDropdownItem>
                                            <template v-if="file.fileType !== 'pdf'">
                                                <ElDropdownItem v-for="tool in documentFileTools(file)" :key="tool.key"
                                                    :command="tool.key" :disabled="fileToolDisabled(file, tool.key)">
                                                    <WorkspaceIcon :name="tool.icon" />{{ tool.label }}
                                                </ElDropdownItem>
                                            </template>
                                            <ElDropdownItem v-if="currentView !== 'all' || folderScope === allLibraryLocations"
                                                command="locate" :disabled="locatingFile"><WorkspaceIcon name="folder" />打开所在文件夹</ElDropdownItem>
                                            <ElDropdownItem v-if="file.fileType !== 'pdf' && !isImageDocument(file.fileType)" command="download-as">
                                                <WorkspaceIcon name="download" />下载为
                                            </ElDropdownItem>
                                            <ElDropdownItem v-if="!isImageDocument(file.fileType)" command="options"><WorkspaceIcon name="history" />打开方式与版本</ElDropdownItem>
                                            <ElDropdownItem command="rename" divided><WorkspaceIcon name="edit" />重命名</ElDropdownItem>
                                            <ElDropdownItem command="copy"><WorkspaceIcon name="copy" />创建副本</ElDropdownItem>
                                            <ElDropdownItem v-if="file.editable && !file.editLocked" command="upload-version"><WorkspaceIcon name="upload" />上传本地新版本</ElDropdownItem>
                                            <ElDropdownItem v-if="session?.libraryEditLockAllowed && file.editable" command="edit-lock"
                                                :disabled="editLockChanging.has(file.id)"><WorkspaceIcon :name="file.editLocked ? 'unlock' : 'lock'" />{{ file.editLocked ? '解除编辑锁定' : '锁定编辑' }}</ElDropdownItem>
                                            <ElDropdownItem v-if="canManageFolders && !folderError" command="folder"><WorkspaceIcon name="move" />移动到文件夹</ElDropdownItem>
                                            <template v-if="file.fileType === 'pdf'">
                                                <ElDropdownItem v-for="tool in documentFileTools(file)" :key="tool.key" :command="tool.key">
                                                    <WorkspaceIcon :name="tool.icon" />{{ tool.label }}
                                                </ElDropdownItem>
                                            </template>
                                            <ElDropdownItem v-if="session?.libraryTrashAllowed" command="trash" divided><WorkspaceIcon name="trash" />移入回收站</ElDropdownItem>
                                        </template>
                                    </WorkspaceActionMenu>
                                    <ElButton v-else-if="!isImageDocument(file.fileType)" link :aria-label="'更多操作 ' + file.name" @click="optionsDialog.show(file)">更多</ElButton>
                                </div>
                            </td>
                        </tr>
                    </tbody>
                </table>
            </div>
        </section>

        <DocumentUploadDialog ref="uploadDialog" :can-import-zip="canManageFolders && folderDirectoryReady"
            :folder-depth="folderBreadcrumb.length" @uploaded="onUploaded" @batch-uploaded="onBatchUploaded" />
        <DocumentDuplicatesDialog ref="duplicatesDialog" :folder-path="documentFolderPath"
            @locate="locateFile" @compare="compareNamedFiles" />
        <DocumentContentSearchDialog ref="contentSearch" :eligible-ids="searchSelectableIds" :existing-ids="selectedIds"
            :remaining="batchLimit - selectedIds.size" @open="viewSearchHit" @locate="locateFile" @append-selection="appendSearchSelection" />
        <DocumentTagDialog ref="tagDialog" :tags="tags" :loading="tagLoading" :error="tagError" :refresh="refreshTags" />
        <LibraryTagFilterDialog ref="tagFilterDialog" :tags="tags" @apply="tagFilter = $event" />
        <LibrarySavedViewsDialog ref="savedViewsDialog" :apply="applySavedView" :describe="describeSavedView" />
        <LibraryUpdatedDateDialog ref="updatedDateDialog" @apply="updatedDates = $event" />
        <LibraryFileSizeDialog ref="sizeDialog" @apply="sizeRange = $event" />
        <BlankDocumentDialog ref="blankDialog" @created="onCreated" />
        <CsvExcelImportDialog ref="csvExcelDialog" @created="onCsvCreated" />
        <QuickDocumentPreview ref="quickPreview" :documents="documents" :username="session?.username" enable-ocr-table-import
            @image-copy="saveImageCopy"
            @opened="recordOpened" @office="open($event, 'view')" @ocr-table="table => csvExcelDialog.show(intakeFolder, table)"
            @searchable="(file, pages) => searchablePdfDialog.show(file, pages)" @annotate="pdfAnnotationDialog.show($event)" />
        <ImagePdfDialog ref="imagePdfDialog" />
        <ImageBatchOcrDialog ref="imageBatchOcrDialog" />
        <WordCommentsExportDialog ref="wordCommentsExportDialog" />
        <LibrarySelectionDialog ref="selectionDialog" :files="selectedFilesInOrder" :visible-ids="visibleFileIds"
            :candidates="selectionCandidates" :limit="batchLimit" :disabled="loading || !!error || downloading"
            @move="moveSelected" @remove="removeSelected" @apply="applySelectionPlan" />
        <PdfSearchableDialog ref="searchablePdfDialog" @created="onSearchableCreated" @preview="viewFile" />
        <PdfAnnotationDialog ref="pdfAnnotationDialog" @created="onPdfAnnotationCreated" @preview="viewFile" />
        <PdfLinkCopyDialog ref="pdfLinkCopyDialog" />
        <PdfLinkCopyDialog ref="pdfAnnotationFlattenDialog" mode="flatten" />
        <PdfLinkCopyDialog ref="pdfReviewCleanupDialog" mode="cleanup" />
        <PdfPrintPreferencesDialog ref="pdfPrintPreferencesDialog" />
        <PdfInitialViewDialog ref="pdfInitialViewDialog" />
        <DocumentTrashDialog v-if="session?.libraryTrashAllowed" ref="trashDialog" :session="session" @changed="onTrashChanged"
            @restore-many="trashBatchDialog.show('restore', $event)" />
        <DocumentTrashBatchDialog v-if="session?.libraryTrashAllowed" ref="trashBatchDialog" @changed="onBatchTrashChanged" />
        <DocumentDiagnosticsDialog ref="diagnosticsDialog" />
        <BatchChecksumVerificationDialog ref="batchChecksumDialog" />
        <LocalFileChecksumDialog ref="localChecksumDialog" />
        <VersionArchiveVerificationDialog ref="archiveVerificationDialog" @created="onCreated"
            @edit-copy="open($event, 'edit')" @compare-copies="compareRestoredCopies" />
        <DocumentToolsDialog ref="toolsDialog" :username="session?.username" :can-upload-folder="canManageFolders && !folderError"
            :can-use-external="Boolean(session?.roles?.includes('ADMIN'))" :can-use-trash="Boolean(session?.libraryTrashAllowed)"
            :files="documents" :folder-path="documentFolderPath" :file-tool-disabled="fileToolDisabled"
            @command="runDocumentTool" />
        <DocumentCompareDialog ref="compareDialog" :documents="documents" :pending="pending" :folders="folderTree" :locations="folderLocations"
            :directory-ready="folderDirectoryReady"
            @open="launchWordComparison" @upload="uploadDialog.show('compare')" />
        <RecentComparisonDialog ref="recentComparisonDialog" @open="launchWordComparison" />
        <DocumentCompareDialog ref="pdfCompareDialog" file-type="pdf" :documents="documents" :pending="pending" :folders="folderTree" :locations="folderLocations"
            :directory-ready="folderDirectoryReady"
            @open="emit('open', $event)" @upload="uploadDialog.show('compare-pdf')" />
        <DocumentCompareDialog ref="workbookCompareDialog" file-type="xlsx" :documents="documents" :pending="pending" :folders="folderTree" :locations="folderLocations"
            :directory-ready="folderDirectoryReady"
            @open="emit('open', $event)" @upload="uploadDialog.show('compare-workbook')" />
        <DocumentCompareDialog ref="presentationCompareDialog" file-type="pptx" :documents="documents" :pending="pending" :folders="folderTree" :locations="folderLocations"
            :directory-ready="folderDirectoryReady"
            @open="emit('open', $event)" @upload="uploadDialog.show('compare-presentation')" />
        <DocumentCompareDialog ref="presentationPdfCompareDialog" file-type="pptx-pdf" :documents="documents"
            :pending="pending" :folders="folderTree" :locations="folderLocations" :directory-ready="folderDirectoryReady"
            @open="emit('open', $event)" @upload="type => uploadMixedCompareFile(type, 'pptx-pdf')" />
        <DocumentCompareDialog ref="wordPdfCompareDialog" file-type="docx-pdf" :documents="documents"
            :pending="pending" :folders="folderTree" :locations="folderLocations" :directory-ready="folderDirectoryReady"
            @open="emit('open', $event)" @upload="type => uploadMixedCompareFile(type, 'docx-pdf')" />
        <DocumentCompareDialog ref="workbookPdfCompareDialog" file-type="xlsx-pdf" :documents="documents"
            :pending="pending" :folders="folderTree" :locations="folderLocations" :directory-ready="folderDirectoryReady"
            @open="emit('open', $event)" @upload="type => uploadMixedCompareFile(type, 'xlsx-pdf')" />
        <ExternalDocumentPanel v-if="session?.roles?.includes('ADMIN')" ref="externalDialog" @open="emit('open', $event)" />
        <TemporaryPdfPanel ref="pdfDialog" @notice="notify" />
        <DocumentFileActionDialog ref="fileActionDialog" :folders="canManageFolders && !folderError ? folderTree : []"
            @saved="onFileActionSaved" @refresh="emit('reload')" />
        <DocumentBatchRenameDialog ref="batchRenameDialog" @processed="emit('reload')" />
        <DocumentFileInfoDrawer ref="fileInfoDrawer" :folders="folderTree" :locations="folderLocations" :folder-loading="foldersLoading"
            :folder-unavailable="Boolean(folderError)" @verify-local="reference => localChecksumDialog.show(reference)" />
        <PresentationNotesCopyDialog ref="presentationNotesCopyDialog" />
        <PresentationPlaybackCopyDialog ref="presentationPlaybackCopyDialog" />
        <PresentationTimingDialog ref="presentationTimingDialog" />
        <PresentationFontDialog ref="presentationFontDialog" />
        <PresentationMediaDialog ref="presentationMediaDialog" />
        <PresentationInspectionDialog ref="presentationInspectionDialog"
            @issue-handout="(file, selection) => presentationHandoutDialog.show(file, selection)" />
        <PresentationInspectionBatchDialog ref="presentationInspectionBatchDialog"
            @inspect="(file, target) => presentationInspectionDialog.show(file, target)"
            @issue-handout="(file, selection) => presentationHandoutDialog.show(file, selection)" />
        <PresentationHandoutDialog ref="presentationHandoutDialog" />
        <PresentationExtractDialog ref="extractSlides" />
        <OfficePropertiesDialog ref="officePropertiesDialog" />
        <OfficePropertiesBatchDialog ref="officePropertiesBatchDialog" />
        <WorkbookFormulaInspectionDialog ref="workbookFormulaInspectionDialog" />
        <WorkbookNameInspectionDialog ref="workbookNameInspectionDialog" />
        <WorkbookValidationDialog ref="workbookValidationDialog" />
        <WorkbookValidationDialog ref="workbookConditionDialog" kind="conditional-formats" />
        <WorkbookValidationDialog ref="workbookLinkDialog" kind="hyperlinks" />
        <WorkbookValidationDialog ref="workbookCommentDialog" kind="comments" />
        <WorkbookStructureDialog ref="workbookStructureDialog" @open="viewFile" />
        <WorkbookPrintInspectionDialog ref="workbookPrintInspectionDialog" :workbooks="documents" @saved-copy="openSavedPrintCopy" />
        <WordReviewCleanDialog ref="wordReviewCleanDialog" />
        <WordOutlineDialog ref="wordOutlineDialog" @open="viewFile" />
        <WordLiteralReplaceDialog ref="wordLiteralReplaceDialog" />
        <WordFontInventoryDialog ref="wordFontInventoryDialog" />
        <DocumentDownloadFormatDialog ref="formatDownload" @downloaded="format => notify(format + ' 文件已生成，已发起下载。', 'success')" />
        <WorkbookValuesCopyDialog ref="workbookValuesCopyDialog" />
        <DocumentOptionsDialog ref="optionsDialog" :documents="documents" :manage-checkpoints="Boolean(session?.libraryTrashAllowed)"
            @select="open" @compare="openCompare"
            @created="onCreated" @launch="emit('open', $event)" @upload-version="versionUploadDialog.show($event)" />
        <DocumentVersionUploadDialog ref="versionUploadDialog" @created="onVersionUploaded" @history="optionsDialog.show($event)" />
        <LibraryFolderActionDialog ref="folderAction" :folders="folderTree" :locations="folderLocations" @changed="onFolderChanged" />
        <LibraryFolderBatchCopyDialog ref="folderBatchCopyDialog" :folders="folderTree" @copied="emit('reload')" @open-folder="openBatchCopyFolder" />
    </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElButton, ElDropdownItem, ElInput } from 'element-plus';
import { apiUrl, encode, message, post } from '@/api/http.js';
import { formatSize } from '@/utils/format.js';
import { describeLibraryUpdatedDates, formatLibraryUpdatedAt, matchesLibraryUpdatedDates } from '@/utils/libraryUpdatedDates.js';
import { describeLibraryFileSize, matchesLibraryFileSize } from '@/utils/libraryFileSizes.js';
import { downloadDocumentsZip, downloadLibraryFolderZip } from '@/utils/documentZip.js';
import { downloadAttachment, saveDownload } from '@/utils/attachmentDownload.js';
import { encodeComparisonCsv } from '@/utils/comparisonExportFiles.js';
import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';
import { sortDocuments } from '@/utils/documentList.js';
import { readPresentationIssueQuery } from '@/utils/presentationIssueLink.js';
import { readPdfPageLink } from '@/utils/pdfPageLink.js';
import { readLibraryFileLink, readLibraryTextLocation } from '@/utils/libraryFileLink.js';
import { canQuickPreview, isImageDocument, pdfComparisonFormat } from '@/utils/documentFormats.js';
import { useDocumentActivity } from '@/hooks/useDocumentActivity.js';
import { useDocumentTags } from '@/hooks/useDocumentTags.js';
import { allLibraryLocations, libraryFolderPath, libraryRoot, useLibraryFolders } from '@/hooks/useLibraryFolders.js';
import { useLibraryFolderFavorites } from '@/hooks/useLibraryFolderFavorites.js';
import ArtStatsCard from '@/components/core/cards/art-stats-card/index.vue';
import WorkspaceActionMenu from '@/components/layout/WorkspaceActionMenu.vue';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import WorkspacePageHeader from '@/components/layout/WorkspacePageHeader.vue';
import DocumentCompareDialog from '@/components/document/DocumentCompareDialog.vue';
import DocumentToolsDialog from '@/components/document/DocumentToolsDialog.vue';
import { documentFileTools } from '@/utils/documentFileTools.js';
import RecentComparisonDialog from '@/components/document/RecentComparisonDialog.vue';
import DocumentContentSearchDialog from '@/components/document/DocumentContentSearchDialog.vue';
import DocumentTagDialog from '@/components/document/DocumentTagDialog.vue';
import LibrarySavedViewsDialog from '@/components/document/LibrarySavedViewsDialog.vue';
import LibraryTagFilterDialog from '@/components/document/LibraryTagFilterDialog.vue';
import { describeLibraryTagFilter, matchingLibraryTagFiles, savedViewTagFilter } from '@/utils/libraryTagFilter.js';
import LibraryUpdatedDateDialog from '@/components/document/LibraryUpdatedDateDialog.vue';
import LibraryFileSizeDialog from '@/components/document/LibraryFileSizeDialog.vue';
import DocumentFileActionDialog from '@/components/document/DocumentFileActionDialog.vue';
import DocumentBatchRenameDialog from '@/components/document/DocumentBatchRenameDialog.vue';
import DocumentFileInfoDrawer from '@/components/document/DocumentFileInfoDrawer.vue';
import PresentationInspectionDialog from '@/components/document/PresentationInspectionDialog.vue';
import PresentationNotesCopyDialog from '@/components/document/PresentationNotesCopyDialog.vue';
import PresentationPlaybackCopyDialog from '@/components/document/PresentationPlaybackCopyDialog.vue';
import PresentationTimingDialog from '@/components/document/PresentationTimingDialog.vue';
import PresentationFontDialog from '@/components/document/PresentationFontDialog.vue';
import PresentationMediaDialog from '@/components/document/PresentationMediaDialog.vue';
import PresentationInspectionBatchDialog from '@/components/document/PresentationInspectionBatchDialog.vue';
import WordCommentsExportDialog from '@/components/document/WordCommentsExportDialog.vue';
import PresentationHandoutDialog from '@/components/document/PresentationHandoutDialog.vue';
import PresentationExtractDialog from '@/components/document/PresentationExtractDialog.vue';
import OfficePropertiesDialog from '@/components/document/OfficePropertiesDialog.vue';
import OfficePropertiesBatchDialog from '@/components/document/OfficePropertiesBatchDialog.vue';
import WorkbookFormulaInspectionDialog from '@/components/document/WorkbookFormulaInspectionDialog.vue';
import WorkbookNameInspectionDialog from '@/components/document/WorkbookNameInspectionDialog.vue';
import WorkbookValidationDialog from '@/components/document/WorkbookValidationDialog.vue';
import WorkbookStructureDialog from '@/components/document/WorkbookStructureDialog.vue';
import WorkbookPrintInspectionDialog from '@/components/document/WorkbookPrintInspectionDialog.vue';
import WordReviewCleanDialog from '@/components/document/WordReviewCleanDialog.vue';
import WordOutlineDialog from '@/components/document/WordOutlineDialog.vue';
import WordLiteralReplaceDialog from '@/components/document/WordLiteralReplaceDialog.vue';
import WordFontInventoryDialog from '@/components/document/WordFontInventoryDialog.vue';
import DocumentDownloadFormatDialog from '@/components/document/DocumentDownloadFormatDialog.vue';
import WorkbookValuesCopyDialog from '@/components/document/WorkbookValuesCopyDialog.vue';
import DocumentOptionsDialog from '@/components/document/DocumentOptionsDialog.vue';
import DocumentVersionUploadDialog from '@/components/document/DocumentVersionUploadDialog.vue';
import LibraryFolderActionDialog from '@/components/document/LibraryFolderActionDialog.vue';
import LibraryFolderBatchCopyDialog from '@/components/document/LibraryFolderBatchCopyDialog.vue';
import LibraryFolderBar from '@/components/document/LibraryFolderBar.vue';
import DocumentUploadDialog from '@/components/document/DocumentUploadDialog.vue';
import DocumentDuplicatesDialog from '@/components/document/DocumentDuplicatesDialog.vue';
import BlankDocumentDialog from '@/components/document/BlankDocumentDialog.vue';
import CsvExcelImportDialog from '@/components/document/CsvExcelImportDialog.vue';
import QuickDocumentPreview from '@/components/document/QuickDocumentPreview.vue';
import LibraryImageThumbnail from '@/components/document/LibraryImageThumbnail.vue';
import ImagePdfDialog from '@/components/document/ImagePdfDialog.vue';
import ImageBatchOcrDialog from '@/components/document/ImageBatchOcrDialog.vue';
import LibrarySelectionDialog from '@/components/document/LibrarySelectionDialog.vue';
import PdfSearchableDialog from '@/components/document/PdfSearchableDialog.vue';
import PdfAnnotationDialog from '@/components/document/PdfAnnotationDialog.vue';
import PdfLinkCopyDialog from '@/components/document/PdfLinkCopyDialog.vue';
import PdfPrintPreferencesDialog from '@/components/document/PdfPrintPreferencesDialog.vue';
import PdfInitialViewDialog from '@/components/document/PdfInitialViewDialog.vue';
import DocumentTrashDialog from '@/components/document/DocumentTrashDialog.vue';
import DocumentTrashBatchDialog from '@/components/document/DocumentTrashBatchDialog.vue';
import DocumentDiagnosticsDialog from '@/components/document/DocumentDiagnosticsDialog.vue';
import VersionArchiveVerificationDialog from '@/components/document/VersionArchiveVerificationDialog.vue';
import BatchChecksumVerificationDialog from '@/components/document/BatchChecksumVerificationDialog.vue';
import LocalFileChecksumDialog from '@/components/document/LocalFileChecksumDialog.vue';
import ExternalDocumentPanel from '@/components/document/ExternalDocumentPanel.vue';
import TemporaryPdfPanel from '@/components/document/TemporaryPdfPanel.vue';
import '@/assets/styles/documents.css';

/** 文件库组织文档搜索、操作与工作台事件，工具由独立弹窗负责。@author WangYunL */
defineOptions({ name: 'DocumentWorkspaceView' });
const router = useRouter();
const route = useRoute();
const props = defineProps({
    documents: { type: Array, default: () => [] }, loading: Boolean, error: String, session: Object,
    pending: { type: Array, default: () => [] }, activityRevision: Number, reloadDocuments: Function
});
const emit = defineEmits(['open', 'reload', 'notice']);
const toolsDialog = ref(null);
const imagePdfDialog = ref(null);
const imageBatchOcrDialog = ref(null);
const selectionDialog = ref(null);
const uploadDialog = ref(null);
const compareDialog = ref(null);
const recentComparisonDialog = ref(null);
const pdfCompareDialog = ref(null);
const workbookCompareDialog = ref(null);
const presentationCompareDialog = ref(null);
const presentationPdfCompareDialog = ref(null);
const wordPdfCompareDialog = ref(null);
const workbookPdfCompareDialog = ref(null);
const comparisonsByType = { docx: compareDialog, pdf: pdfCompareDialog, xlsx: workbookCompareDialog, pptx: presentationCompareDialog,
    'pptx-pdf': presentationPdfCompareDialog, 'docx-pdf': wordPdfCompareDialog, 'xlsx-pdf': workbookPdfCompareDialog };
const contentSearch = ref(null);
const tagDialog = ref(null);
const fileActionDialog = ref(null);
const batchRenameDialog = ref(null);
const fileInfoDrawer = ref(null);
const presentationInspectionDialog = ref(null);
const presentationNotesCopyDialog = ref(null);
const presentationPlaybackCopyDialog = ref(null);
const presentationTimingDialog = ref(null);
const presentationFontDialog = ref(null);
const presentationMediaDialog = ref(null);
let openedIssueQuery;
let routeOpenedInspection = false;

/** 文件库链接只安排一次定位，未取得文件列表时使用原检查接口复核访问资格。@author WangYunL */
watch([() => route.name, () => route.query.pptxIssue, () => props.loading, () => props.session, presentationInspectionDialog],
    ([name, value, loading, session, dialog]) => {
        if (name !== workspaceRouteNames.documents || value === undefined) {
            if (routeOpenedInspection) dialog?.dismiss();
            routeOpenedInspection = false;
            openedIssueQuery = undefined;
            return;
        }
        if (!dialog || openedIssueQuery === value) return;
        const target = readPresentationIssueQuery(value);
        if (!target) {
            if (routeOpenedInspection) dialog.dismiss();
            routeOpenedInspection = false;
            openedIssueQuery = value;
            notify('无法识别此 PPTX 问题链接。', 'warning');
            return;
        }
        const file = props.documents.find(source => source.id === target.fileId);
        if (!file && (loading || !session)) return;
        openedIssueQuery = value;
        routeOpenedInspection = true;
        dialog.show(file || { id: target.fileId, name: '链接指向的演示文稿' }, target);
    }, { immediate: true, flush: 'post' });
const presentationInspectionBatchDialog = ref(null);
const wordCommentsExportDialog = ref(null);
const presentationHandoutDialog = ref(null);
const extractSlides = ref(null);
const officePropertiesDialog = ref(null);
const officePropertiesBatchDialog = ref(null);
const workbookFormulaInspectionDialog = ref(null);
const workbookNameInspectionDialog = ref(null);
const workbookValidationDialog = ref(null);
const workbookConditionDialog = ref(null);
const workbookLinkDialog = ref(null);
const workbookCommentDialog = ref(null);
const workbookStructureDialog = ref(null);
const workbookPrintInspectionDialog = ref(null);
const wordReviewCleanDialog = ref(null);
const wordOutlineDialog = ref(null);
const wordLiteralReplaceDialog = ref(null);
const wordFontInventoryDialog = ref(null);
const formatDownload = ref(null);
const workbookValuesCopyDialog = ref(null);
const officeImageDownloads = reactive(new Map());
const optionsDialog = ref(null);
const versionUploadDialog = ref(null);
const folderAction = ref(null);
const folderBatchCopyDialog = ref(null);
const externalDialog = ref(null);
const pdfDialog = ref(null);
const blankDialog = ref(null);
const csvExcelDialog = ref(null);
const quickPreview = ref(null);
let openedLibraryFileLink;

/** 文件直达沿用文件库的读取范围和查看入口，专用页链接优先。@author WangYunL */
watch([() => route.name, () => route.query.fileView, () => route.query.textLine, () => route.query.textEncoding,
    () => route.query.pdfPage, () => route.query.pptxIssue,
    () => props.loading, () => props.error, () => props.session, () => props.documents, quickPreview],
([name, value, line, encoding, pdfPage, issue, loading, error, session, files, preview]) => {
    if (name !== workspaceRouteNames.documents || value === undefined || pdfPage !== undefined || issue !== undefined) {
        if (openedLibraryFileLink !== undefined) preview?.dismissFileLink();
        openedLibraryFileLink = undefined;
        return;
    }
    const key = JSON.stringify({ value, line, encoding });
    if (!preview || loading || error || !session || openedLibraryFileLink === key) return;
    openedLibraryFileLink = key;
    const id = readLibraryFileLink(value);
    const file = id && files.find(item => item.id === id);
    const hasTextLocation = line !== undefined || encoding !== undefined;
    const location = hasTextLocation ? readLibraryTextLocation(line, encoding) : undefined;
    if (!file) {
        preview.dismissFileLink();
        notify(id ? '找不到链接指向的文件，或当前账号没有读取权限。' : '无法识别此文件链接。', 'warning');
    } else if (hasTextLocation && (!location || !['txt', 'csv'].includes(file.fileType))) {
        preview.dismissFileLink();
        notify('无法识别此原文行链接。', 'warning');
    } else if (canQuickPreview(file.fileType)) {
        void preview.show(file, { ...location, fromFileLink: true });
    } else {
        preview.dismissFileLink();
        open(file, 'view');
    }
}, { immediate: true, flush: 'post' });

let openedPdfPageLink;
/** 只从有权读取的文件列表识别 PDF，文件列表加载失败时可刷新重试。@author WangYunL */
watch([() => route.name, () => route.query.pdfPage, () => props.loading, () => props.error,
    () => props.session, () => props.documents, quickPreview], ([name, value, loading, error, session, files, preview]) => {
    if (name !== workspaceRouteNames.documents || value === undefined) {
        if (openedPdfPageLink !== undefined) preview?.dismissPageLink();
        openedPdfPageLink = undefined;
        return;
    }
    if (!preview || openedPdfPageLink === value) return;
    const target = readPdfPageLink(value);
    if (!target) {
        preview.dismissPageLink();
        openedPdfPageLink = value;
        notify('无法识别此 PDF 页链接。', 'warning');
        return;
    }
    if (loading || error || !session) return;
    openedPdfPageLink = value;
    const file = files.find(item => item.id === target.fileId && item.fileType === 'pdf');
    if (file) {
        void preview.show(file, { page: target.page, fromPageLink: true });
    } else {
        preview.dismissPageLink();
        notify('找不到链接指向的 PDF，或当前账号没有读取权限。', 'warning');
    }
}, { immediate: true, flush: 'post' });
const searchablePdfDialog = ref(null);
const pdfAnnotationDialog = ref(null);
const pdfLinkCopyDialog = ref(null);
const pdfAnnotationFlattenDialog = ref(null);
const pdfReviewCleanupDialog = ref(null);
const pdfPrintPreferencesDialog = ref(null);
const pdfInitialViewDialog = ref(null);
const trashDialog = ref(null);
const trashBatchDialog = ref(null);
const diagnosticsDialog = ref(null);
const archiveVerificationDialog = ref(null);
const batchChecksumDialog = ref(null);
const localChecksumDialog = ref(null);
const query = ref('');
const category = ref('all');
const showImageThumbnails = ref(false);
const sortOrder = ref('updated-desc');
const currentView = ref('all');
const tagFilter = ref({ mode: 'all', ids: [] });
const tagFilterDialog = ref(null);
const savedViewsDialog = ref(null);
const updatedDateDialog = ref(null);
const updatedDates = ref({ from: '', to: '' });
const updatedDateLabel = computed(() => describeLibraryUpdatedDates(updatedDates.value));
/** 文件大小以原始字节数核对，0 表示明确的边界。@author WangYunL 2026-12-19 */
const sizeDialog = ref(null);
const sizeRange = ref({ min: null, max: null });
const sizeLabel = computed(() => describeLibraryFileSize(sizeRange.value));
const editLockChanging = reactive(new Set());
const locatedFileId = ref('');
const locatingFile = ref(false);
let disposed = false;
const { tags, eligible: tagEligible, tagsByFile, loading: tagLoading, error: tagError, refresh: refreshTags } = useDocumentTags();
const tagFilterLabel = computed(() => describeLibraryTagFilter(tagFilter.value, tags.value));
const matchingTagFiles = computed(() => matchingLibraryTagFiles(tagFilter.value, tags.value, tagEligible.value, tagsByFile.value));
const missingActiveTags = computed(() => !tagLoading.value && !tagError.value && tagFilter.value.ids
    .some(id => !tags.value.some(tag => tag.id === id)));
const { tree: folderTree, locations: folderLocations, canManage: canManageFolders, scope: folderScope, ready: folderCatalogReady, loading: foldersLoading,
    error: folderError, breadcrumb: folderBreadcrumb, selectedFolder, childFolders, link: folderLink, unresolved: folderLinkPending,
    missing: folderLinkMissing, navigate: navigateFolder, refresh: refreshFolders } = useLibraryFolders();
const folderDirectoryReady = computed(() => folderCatalogReady.value && !foldersLoading.value && !folderError.value);
const { shortcuts: folderShortcuts, ids: folderFavoriteIds, ready: folderFavoritesReady, saving: savingFolderFavorite,
    error: folderFavoritesError, toggle: toggleFolderFavorite, refresh: refreshFolderFavorites } = useLibraryFolderFavorites(folderTree);
const intakeFolder = computed(() => {
    if (!canManageFolders.value || folderError.value || !selectedFolder.value) return null;
    return { id: selectedFolder.value.id, path: folderBreadcrumb.value.map(item => item.name).join(' / ') };
});
const batchLimit = 20;
// 与 DocumentBatchArchive 的原文件总量限制对应，最终以打包时服务端核验为准。@author WangYunL 2026-12-19
const zipByteLimit = 200 * 1024 * 1024;
const duplicatesDialog = ref(null);
const documentFolderIndex = computed(() => new Map(folderTree.value.map(folder => [folder.id, folder])));
const selectedIds = reactive(new Set());
const searchSelectableIds = computed(() => new Set(props.documents.filter(file => !props.pending.includes(file.id)).map(file => file.id)));
const selectionCandidates = computed(() => props.documents.filter(file => searchSelectableIds.value.has(file.id)));
let selectionAnchor = '';
const includeChecksums = ref(false);
const selectedTagFiles = computed(() => props.documents.filter(file => selectedIds.has(file.id) && tagEligible.value.has(file.id)));
const selectedFolderFiles = computed(() => props.documents.filter(file => selectedIds.has(file.id) && file.fileManagementAllowed && !props.pending.includes(file.id)));
// 批量属性清理只接收文件菜单支持的 Office 格式。@author WangYunL
const selectedOfficeFiles = computed(() => selectedFolderFiles.value.filter(file => ['docx', 'xlsx', 'pptx'].includes(file.fileType)));
const selectedPdfs = computed(() => selectedOfType('pdf'));
/** 批量核对保留勾选顺序，跨筛选时仍可看到已选文件。@author WangYunL */
const selectedFilesInOrder = computed(() => {
    if (!selectedIds.size) return [];
    const files = new Map(props.documents.map(file => [file.id, file]));
    return [...selectedIds].map(id => files.get(id)).filter(Boolean);
});
const selectedImages = computed(() => selectedFilesInOrder.value.filter(file => ['png', 'jpg', 'jpeg'].includes(file.fileType)));
const selectedBytes = computed(() => totalFileBytes(selectedFilesInOrder.value));
/** 批注汇总沿用勾选顺序，并排除尚在上传的文件。@author WangYunL */
const selectedWordDocuments = computed(() => selectedFilesInOrder.value.filter(file =>
    file.fileType === 'docx' && !props.pending.includes(file.id)));
// 批量检查沿用普通预览的文件读取资格，混选时处理已勾选的 PPTX。@author WangYunL
const selectedPresentations = computed(() => props.documents.filter(file =>
    selectedIds.has(file.id) && file.fileType === 'pptx' && !props.pending.includes(file.id)));
const comparisonLabels = { docx: '比较 Word 文档', pdf: '比较 PDF', xlsx: '比较 Excel 工作簿', pptx: '比较 PPTX 幻灯片',
    'pptx-pdf': '比较 PPTX 与 PDF', 'docx-pdf': '比较 Word 与 PDF', 'xlsx-pdf': '比较 Excel 与 PDF' };
/** 首次勾选的可用文件是原稿，支持的跨格式对照使用独立选稿。@author WangYunL */
const selectedComparison = computed(() => {
    if (selectedIds.size !== 2) return null;
    const ids = [...selectedIds];
    const files = ids.map(id => props.documents.find(file => file.id === id && !props.pending.includes(id)));
    const type = comparisonType(files[0]?.fileType, files[1]?.fileType);
    return type && Object.hasOwn(comparisonLabels, type) ? { ids, label: comparisonLabels[type] } : null;
});

function comparisonType(originalType, revisedType) {
    return originalType === revisedType ? originalType : pdfComparisonFormat(originalType, revisedType);
}
const downloading = ref(false);
const batchError = ref('');
const folderDownloadKind = ref('');
const folderDownloadError = ref(null);
let folderDownloadController;
onBeforeUnmount(() => {
    disposed = true;
    folderDownloadController?.abort();
    for (const request of officeImageDownloads.values()) request.abort();
    officeImageDownloads.clear();
});
const views = [{ key: 'all', label: '全部文件' }, { key: 'favorites', label: '我的收藏' }, { key: 'recent', label: '最近打开' }];
const { favoriteIds, recent, error: activityError, saving, refresh: refreshActivity, toggleFavorite, recordOpened } = useDocumentActivity();
watch(() => props.activityRevision, refreshActivity);
const formats = [
    { value: 'word', label: '文本文档', icon: 'ri:file-list-3-line' },
    { value: 'sheet', label: '电子表格', icon: 'ri:stack-line' },
    { value: 'slides', label: '演示文稿', icon: 'ri:layout-line' },
    { value: 'pdf', label: 'PDF', icon: 'ri:file-pdf-2-line' },
    { value: 'image', label: '图片', icon: 'ri:eye-line' }
];
const fileKinds = {
    doc: 'word', docx: 'word', odt: 'word', rtf: 'word', txt: 'word', epub: 'word',
    xls: 'sheet', xlsx: 'sheet', ods: 'sheet', csv: 'sheet',
    ppt: 'slides', pptx: 'slides', odp: 'slides', pdf: 'pdf'
};
const normalizedQuery = computed(() => query.value.trim().toLocaleLowerCase());
const filtering = computed(() => !!normalizedQuery.value || category.value !== 'all'
    || Boolean(tagFilterLabel.value || updatedDateLabel.value || sizeLabel.value));
const sourceFiles = computed(() => {
    if (currentView.value === 'favorites') return props.documents.filter(file => favoriteIds.value.has(file.id));
    if (currentView.value === 'recent') {
        const byId = new Map(props.documents.map(file => [file.id, file]));
        return recent.value.map(id => byId.get(id)).filter(Boolean);
    }
    return props.documents;
});
const folderFiles = computed(() => {
    if (folderLinkPending.value) return [];
    if (folderScope.value === allLibraryLocations || folderError.value) return sourceFiles.value;
    return sourceFiles.value.filter(file => file.fileManagementAllowed
        && (folderLocations.value[file.id] || libraryRoot) === folderScope.value);
});
/** 先按标签、名称、更新时间和字节范围取交集，类型计数与后续批量操作使用同一结果。@author WangYunL 2026-12-19 */
const searchedFiles = computed(() => {
    const ids = matchingTagFiles.value;
    return folderFiles.value.filter(file => (!ids || ids.has(file.id)) && file.name.toLocaleLowerCase().includes(normalizedQuery.value)
        && matchesLibraryUpdatedDates(file.updatedAt, updatedDates.value)
        && matchesLibraryFileSize(file.size, sizeRange.value));
});
// 类型计数随文件名搜索更新，选中某类时其他类型仍可预览各自结果。@author WangYunL
const formatCounts = computed(() => {
    const totals = { word: 0, sheet: 0, slides: 0, pdf: 0, image: 0, other: 0 };
    for (const file of searchedFiles.value) totals[formatCategory(file.fileType)]++;
    return totals;
});
/** 搜索与类型筛选之后排序，保留父组件文件数组及文件身份。@author WangYunL */
const visibleFiles = computed(() => {
    const filtered = category.value === 'all' ? searchedFiles.value
        : searchedFiles.value.filter(file => formatCategory(file.fileType) === category.value);
    return currentView.value === 'recent' && sortOrder.value === 'recent' ? filtered : sortDocuments(filtered, sortOrder.value);
});
const visibleFileIds = computed(() => new Set(visibleFiles.value.map(file => file.id)));
const visibleBytes = computed(() => totalFileBytes(visibleFiles.value));
/** 只统计当前筛选中尚未勾选且可操作的文件，分组内保持列表原顺序。@author WangYunL */
const hasVisibleSelection = computed(() => visibleFiles.value.some(file => selectedIds.has(file.id)));
const visibleSelectionGroups = computed(() => {
    const groups = [...formats, { value: 'other', label: '其他文件' }].map(format => ({ ...format, ids: [] }));
    const byCategory = new Map(groups.map(group => [group.value, group.ids]));
    for (const file of visibleFiles.value) {
        if (searchSelectableIds.value.has(file.id) && !selectedIds.has(file.id)) {
            byCategory.get(formatCategory(file.fileType)).push(file.id);
        }
    }
    return groups.filter(group => group.ids.length);
});
const hasVisibleImages = computed(() => visibleFiles.value.some(file => isImageDocument(file.fileType)));
const fileCount = computed(() => filtering.value
    ? `${visibleFiles.value.length} / ${folderFiles.value.length} 个文件` : `${folderFiles.value.length} 个文件`);
const emptyText = computed(() => {
    if (filtering.value) return '没有匹配的文件';
    if (folderScope.value === libraryRoot) return '暂无未归档文件';
    if (selectedFolder.value) return '此文件夹暂无文件';
    if (currentView.value === 'favorites') return '还没有收藏文件';
    if (currentView.value === 'recent') return '还没有打开记录';
    return '文件库为空';
});
watch(currentView, value => {
    if (value === 'recent') {
        sortOrder.value = 'recent';
        void refreshActivity();
    } else if (sortOrder.value === 'recent') sortOrder.value = 'updated-desc';
});
watch([() => props.documents, () => props.pending], ([documents, pendingIds]) => {
    const visibleIds = new Set(documents.map(file => file.id));
    for (const id of selectedIds) {
        if (!visibleIds.has(id) || pendingIds.includes(id)) selectedIds.delete(id);
    }
    if (!selectedIds.has(selectionAnchor)) selectionAnchor = '';
});
watch(() => props.documents, refreshTags);
/** 定位流程自行读取目录，避免文档刷新后重复请求并互相撤销。@author WangYunL */
watch(() => props.documents, () => {
    if (!locatingFile.value) void refreshFolders();
}, { immediate: true });
const filterSources = [folderScope, currentView, category, tagFilter, normalizedQuery, updatedDates, sizeRange];
watch(filterSources, () => { locatedFileId.value = ''; });
watch([...filterSources, sortOrder], () => { selectionAnchor = ''; });

/** 连选从起点向终点追加，倒序勾选时同样保留选择方向。@author WangYunL */
function toggleSelected(id, event) {
    const input = event.currentTarget;
    const order = visibleFiles.value;
    const start = event.shiftKey ? order.findIndex(file => file.id === selectionAnchor) : -1;
    const end = start >= 0 ? order.findIndex(file => file.id === id) : -1;
    if (end >= 0) {
        const direction = end < start ? -1 : 1;
        for (let index = start; index !== end + direction; index += direction) {
            const candidate = order[index].id;
            if (props.pending.includes(candidate) || selectedIds.has(candidate)) continue;
            if (selectedIds.size >= batchLimit) {
                notify(`每批最多选择 ${batchLimit} 个文件，已保留本次连选中先选到的文件。`, 'warning');
                break;
            }
            selectedIds.add(candidate);
        }
        input.checked = selectedIds.has(id);
    } else if (input.checked && selectedIds.size < batchLimit) {
        selectedIds.add(id);
        selectionAnchor = id;
    } else if (!input.checked) {
        removeSelected(id);
    }
}

function removeSelected(id) {
    selectedIds.delete(id);
    if (selectionAnchor === id) selectionAnchor = '';
}

/** 调整已选集合的顺序，供批量下载、转换和图片合并等入口读取。@author WangYunL */
function moveSelected(id, direction) {
    const ids = [...selectedIds];
    const index = ids.indexOf(id);
    const next = index + direction;
    if (index < 0 || next < 0 || next >= ids.length) return;
    ids.splice(index, 1);
    ids.splice(next, 0, id);
    selectedIds.clear();
    ids.forEach(fileId => selectedIds.add(fileId));
}

function clearSelection() {
    selectionAnchor = '';
    selectedIds.clear();
}

/** 再次核对当前文件库可选编号，按清单顺序追加或替换选集。@author WangYunL */
function applySelectionPlan({ ids, replace }) {
    if (props.loading || props.error || downloading.value) return;
    const available = ids.filter(id => searchSelectableIds.value.has(id));
    const next = new Set(replace ? available : [...selectedIds, ...available]);
    if (!available.length || next.size > batchLimit) return;
    clearSelection();
    next.forEach(id => selectedIds.add(id));
    notify(`勾选清单已应用，共选中 ${next.size} 个文件。`, 'success');
}

/** 导出当前筛选与排序结果，只使用此文件库页面已加载的元数据。@author WangYunL */
function exportVisibleFiles() {
    const files = visibleFiles.value;
    if (props.loading || props.error || !files.length) return;
    const directories = new Map(folderTree.value.map(folder => [folder.id, folder]));
    const rows = [['文件名', '格式', '大小（字节）', '更新时间（北京时间）', '所在文件夹']];
    for (const file of files) {
        const folder = folderLocations.value[file.id] || libraryRoot;
        const path = folderDirectoryReady.value && file.fileManagementAllowed
            ? (folder === libraryRoot ? '未归档' : libraryFolderPath(folder, directories).map(part => part.name).join(' / ')) : '';
        rows.push([file.name, file.fileType.toUpperCase(), file.size, formatLibraryUpdatedAt(file.updatedAt), path]);
    }
    const csv = new Blob([encodeComparisonCsv(rows)], { type: 'text/csv;charset=utf-8' });
    saveDownload(csv, '当前文件列表.csv');
    notify(`已导出当前列表中的 ${files.length} 个文件。`, 'success');
}

/** 按勾选顺序预填同类型文件，使比较方向可预测。@author WangYunL */
function selectedOfType(fileType) {
    const matching = new Set(props.documents.filter(file => file.fileType === fileType).map(file => file.id));
    return [...selectedIds].filter(id => matching.has(id));
}

/** 从当前筛选列表顺序选取可操作文件，清晰体现批次上限。@author WangYunL */
function selectVisible() {
    clearSelection();
    for (const file of visibleFiles.value) {
        if (props.pending.includes(file.id)) continue;
        selectedIds.add(file.id);
        if (selectedIds.size >= batchLimit) break;
    }
}

/** 按类型追加与清除当前列表均操作现有集合，保留列表之外的选择。@author WangYunL */
function appendVisibleType(command) {
    if (downloading.value) return;
    if (command === 'clear-visible') {
        for (const id of visibleFileIds.value) removeSelected(id);
        return;
    }
    const group = visibleSelectionGroups.value.find(item => item.value === command);
    if (!group) return;
    const added = group.ids.slice(0, batchLimit - selectedIds.size);
    for (const id of added) selectedIds.add(id);
    if (added.length < group.ids.length) {
        notify(`每批最多选择 ${batchLimit} 个文件，本次已加入 ${added.length} 项。`, 'warning');
    }
}

/** 将后端已生成的 ZIP 交给浏览器，打包失败时保留选择。@author WangYunL */
async function downloadSelected() {
    if (downloading.value || !selectedIds.size) return;
    downloading.value = true;
    batchError.value = '';
    try {
        const checksums = includeChecksums.value;
        const filename = checksums ? '选中文档-含校验清单.zip' : '选中文档.zip';
        await downloadDocumentsZip([...selectedIds], filename, { includeChecksums: checksums });
        notify('ZIP 已生成，已发起下载。');
    } catch (failure) {
        batchError.value = message(failure, '暂时无法下载选中文件。');
    } finally {
        downloading.value = false;
    }
}

/** 将当前勾选项带到转换页，后端目录提供实际可转换格式。@author WangYunL */
function openConversionQueue() {
    void router.push({ name: workspaceRouteNames.conversions, query: selectedIds.size ? { files: [...selectedIds] } : {} });
}

/** 按勾选顺序传入 PDF，实际来源资格由整理接口复核。@author WangYunL */
function openPdfPages() {
    const files = selectedPdfs.value;
    void router.push({ name: workspaceRouteNames.pdfPages, query: files.length ? { files } : {} });
}

/**
 * 计算实际文件的原始字节总量，信息不全时隐藏合计。
 * @param {Array<object>} files 当前可见或已勾选的文件。
 * @returns {number|null} 可精确显示的总字节数，缺失时返回 null。
 * @author WangYunL 2026-12-19
 */
function totalFileBytes(files) {
    let total = 0;
    for (const file of files) {
        if (!Number.isSafeInteger(file.size) || file.size < 0) return null;
        total += file.size;
    }
    return Number.isSafeInteger(total) ? total : null;
}

function formatCategory(extension) {
    return isImageDocument(extension) ? 'image' : (fileKinds[extension] || 'other');
}

function toggleFormat(format) {
    category.value = category.value === format ? 'all' : format;
}

/**
 * 重置文件列表的筛选条件，供查看全部文件和定位文件复用。
 * @returns {void} 清空名称、类型、标签、日期和大小范围。
 * @author WangYunL 2026-12-19
 */
function clearFilters() {
    query.value = '';
    category.value = 'all';
    tagFilter.value = { mode: 'all', ids: [] };
    updatedDates.value = { from: '', to: '' };
    sizeRange.value = { min: null, max: null };
}

function resetView() {
    currentView.value = 'all';
    void navigateFolder(allLibraryLocations);
    clearFilters();
}

/** 重复检查可用当前目录和已经有管理权限的勾选文件，服务端复核实际范围。@author WangYunL */
function openDuplicateCheck() {
    const folderId = folderCatalogReady.value && !folderError.value && folderScope.value !== allLibraryLocations ? folderScope.value : '';
    const folderName = folderId === libraryRoot ? '未归档' : selectedFolder.value?.name;
    duplicatesDialog.value?.show({ folderId, folderName, fileIds: selectedFolderFiles.value.map(file => file.id) });
}

/** 文件选取与重复文件核对使用相同的目录显示路径。@author WangYunL */
function documentFolderPath(id) {
    if (!folderCatalogReady.value || folderError.value) return '';
    const folder = folderLocations.value[id] || libraryRoot;
    return folder === libraryRoot ? '未归档' : libraryFolderPath(folder, documentFolderIndex.value).map(part => part.name).join(' / ');
}

/** 文件行的标签按钮保持快捷单选，多标签组合在独立弹窗配置。@author WangYunL */
function selectSingleTag(id) {
    const single = tagFilter.value.ids.length === 1 && tagFilter.value.ids[0] === id;
    tagFilter.value = { mode: 'all', ids: single ? [] : [id] };
}

/**
 * 取得当前目录、筛选和排序设置，大小以字节保存。
 * @returns {void} 打开常用视图窗口。
 * @author WangYunL 2026-12-19
 */
function openSavedViews() {
    savedViewsDialog.value?.show({
        query: query.value.trim(), category: category.value, view: currentView.value, sort: sortOrder.value,
        folder: folderScope.value, tags: tagFilter.value.ids, tagMode: tagFilter.value.mode,
        updatedFrom: updatedDates.value.from, updatedTo: updatedDates.value.to,
        sizeMinBytes: sizeRange.value.min, sizeMaxBytes: sizeRange.value.max
    });
}

/**
 * 还原大小条件，早期保存的常用视图缺少大小字段时按不限处理。
 * @param {object} settings 当前账号的视图配置。
 * @returns {{min: number|null, max: number|null}} 两端均包含的字节范围。
 * @author WangYunL 2026-12-19
 */
function savedSizeRange(settings) {
    return { min: settings.sizeMinBytes ?? null, max: settings.sizeMaxBytes ?? null };
}

/**
 * 将筛选配置转成便于用户核对的视图说明。
 * @param {object} settings 当前或已保存的视图配置。
 * @returns {string} 实际启用的条件和排序说明。
 * @author WangYunL 2026-12-19
 */
function describeSavedView(settings) {
    const view = views.find(item => item.key === settings.view)?.label;
    const format = formats.find(item => item.value === settings.category)?.label;
    const folder = settings.folder === allLibraryLocations ? '全部位置' : settings.folder === libraryRoot ? '未归档'
        : folderTree.value.find(item => item.id === settings.folder)?.name || '指定文件夹';
    const tag = describeLibraryTagFilter(savedViewTagFilter(settings), tags.value);
    const sortLabels = { recent: '最近打开', 'updated-desc': '最近更新', 'updated-asc': '最早更新',
        'name-asc': '文件名正序', 'name-desc': '文件名倒序', 'size-desc': '大小从大到小', 'size-asc': '大小从小到大' };
    const updated = describeLibraryUpdatedDates({ from: settings.updatedFrom, to: settings.updatedTo });
    const size = describeLibraryFileSize(savedSizeRange(settings));
    return [view, format, folder, tag, settings.query && '文件名含「' + settings.query + '」', updated && '更新时间 ' + updated,
        size && '文件大小 ' + size, sortLabels[settings.sort]]
        .filter(Boolean).join(' · ');
}

/**
 * 先核对目录和标签，再恢复同一份视图的全部筛选及排序。
 * @param {object} settings 用户选定的视图配置。
 * @returns {Promise<void>} 等待列表范围更新后恢复排序。
 * @author WangYunL 2026-12-19
 */
async function applySavedView(settings) {
    const specificFolder = settings.folder !== allLibraryLocations && settings.folder !== libraryRoot;
    const needsFolder = settings.folder !== allLibraryLocations;
    const savedTags = savedViewTagFilter(settings);
    const needsTags = savedTags.mode === 'untagged' || savedTags.ids.length > 0;
    await Promise.all([needsFolder && refreshFolders(), needsTags && refreshTags()]);
    if (needsFolder && folderError.value) throw new Error('暂时无法确认文件夹，请稍后重试。');
    if (specificFolder && !folderTree.value.some(item => item.id === settings.folder)) throw new Error('该视图的文件夹已不存在。');
    if (needsTags && tagError.value) throw new Error('暂时无法确认个人标签，请稍后重试。');
    if (savedTags.ids.some(id => !tags.value.some(item => item.id === id))) throw new Error('该视图包含已不存在的标签。');
    await navigateFolder(settings.folder);
    query.value = settings.query;
    category.value = settings.category;
    tagFilter.value = savedTags;
    updatedDates.value = { from: settings.updatedFrom || '', to: settings.updatedTo || '' };
    sizeRange.value = savedSizeRange(settings);
    currentView.value = settings.view;
    await nextTick();
    sortOrder.value = settings.sort;
}

/**
 * 派发文件库工具命令，ZIP 本机预览保留当前共享文件夹及其层数。
 * @param {string} tool 已选的工具命令键。
 * @returns {void} 打开对应操作或工作台页面。
 * @author WangYunL 2026-12-19
 */
function openTool(tool) {
    if (tool === 'conversion-queue') openConversionQueue();
    if (tool === 'pdf-pages') openPdfPages();
    if (tool === 'pdf-forms') void router.push({ name: workspaceRouteNames.forms });
    if (tool === 'templates') void router.push({ name: workspaceRouteNames.templates });
    if (tool === 'shares') void router.push({ name: workspaceRouteNames.shares });
    if (tool === 'upload-folder') uploadDialog.value?.show('folder', intakeFolder.value);
    if (tool === 'import-zip' && canManageFolders.value && !folderError.value) uploadDialog.value?.show('archive', intakeFolder.value);
    // Markdown 与空白文档沿用同一目录选择及创建后打开流程。@author WangYunL
    if (tool === 'markdown-word') blankDialog.value?.show(intakeFolder.value, true);
    if (tool === 'csv-excel') csvExcelDialog.value?.show(intakeFolder.value);
    if (tool === 'compare') compareDialog.value?.show();
    if (tool === 'compare-pdf') pdfCompareDialog.value?.show();
    if (tool === 'compare-workbook') workbookCompareDialog.value?.show();
    if (tool === 'compare-presentation') presentationCompareDialog.value?.show();
    if (tool === 'compare-presentation-pdf') presentationPdfCompareDialog.value?.show();
    if (tool === 'compare-word-pdf') wordPdfCompareDialog.value?.show();
    if (tool === 'compare-workbook-pdf') workbookPdfCompareDialog.value?.show();
    if (tool === 'recent') recentComparisonDialog.value?.show();
    if (tool === 'duplicates') openDuplicateCheck();
    if (tool === 'verify-version-archive') archiveVerificationDialog.value?.show();
    if (tool === 'verify-zip-checksums') batchChecksumDialog.value?.show();
    if (tool === 'verify-local-checksum') localChecksumDialog.value?.show();
    if (tool === 'external') externalDialog.value?.show();
    if (tool === 'pdf') pdfDialog.value?.show();
    if (tool === 'diagnostics') diagnosticsDialog.value?.show();
    if (tool === 'trash') trashDialog.value?.show();
}

function open(file, mode, layout = 'full', saveMode = 'overwrite') {
    emit('open', { title: file.name, source: { fileId: file.id }, mode, layout, saveMode });
}

/** 从文件列表打开时按当前筛选及排序捕获连续预览顺序。@author WangYunL */
function viewFile(file, fromList = false) {
    if (canQuickPreview(file.fileType)) {
        const sequence = fromList === true ? visibleFiles.value.filter(item => canQuickPreview(item.fileType)).map(item => item.id) : [];
        quickPreview.value?.show(file, { sequence });
    } else open(file, 'view');
}

/** 搜索结果延迟派发时重新检查当前文件、格式与忙碌状态。@author WangYunL */
function runDocumentTool(action, fileId) {
    if (!fileId) {
        openTool(action);
        return;
    }
    const file = props.documents.find(entry => entry.id === fileId);
    if (!documentFileTools(file).some(tool => tool.key === action) || fileToolDisabled(file, action)) {
        notify('该文件工具当前不可用，请刷新后重试。', 'warning');
        return;
    }
    openFileAction(file, action);
}

function fileToolDisabled(file, action) {
    return action === 'office-images' && officeImageDownloads.has(file.id);
}

/**
 * 派发文件工具，按当前来源进入相应的预览、导出或工作簿操作。
 * @param {object} file 文件库当前文件。
 * @param {string} action 选中的工具命令。
 * @returns {void} 进入相应操作。
 * @author WangYunL 2026-12-20
 */
function openFileAction(file, action) {
    if (action === 'locate') void locateFile(file.id);
    else if (['text-counts', 'csv-table', 'image-crop'].includes(action)) quickPreview.value?.show(file, { tool: action });
    else if (action === 'word-md-zip') formatDownload.value?.show(file, 'md-zip');
    else if (action === 'trim-spaces') workbookStructureDialog.value?.show(file, true);
    else if (action === 'find-file-tools') {
        const disabled = documentFileTools(file).filter(tool => fileToolDisabled(file, tool.key)).map(tool => tool.key);
        toolsDialog.value?.show(file, disabled);
    }
    // 行内比较先预选用户指定的原稿，再由选稿弹窗确认新版。@author WangYunL
    else if (action === 'compare-as-original') compareDialog.value?.show(file.id);
    else if (action === 'info') {
        fileInfoDrawer.value?.show(file.id);
        void refreshFolders();
    }
    else if (action === 'download-as') formatDownload.value?.show(file);
    // 数值副本使用已保存的缓存版本，由单文件工具入口触发。@author WangYunL
    else if (action === 'workbook-values-copy') workbookValuesCopyDialog.value?.show(file);
    else if (action === 'options') optionsDialog.value?.show(file);
    else if (action === 'edit-lock') void toggleEditLock(file);
    else if (action === 'upload-version') versionUploadDialog.value?.show(file);
    else if (action === 'folder') folderAction.value?.show('files', { files: [file] });
    else if (action === 'searchable-pdf') searchablePdfDialog.value?.show(file);
    else if (action === 'annotate-pdf') pdfAnnotationDialog.value?.show(file);
    else if (action === 'pdf-link-copy') pdfLinkCopyDialog.value?.show(file);
    else if (action === 'pdf-annotation-flatten') pdfAnnotationFlattenDialog.value?.show(file);
    else if (action === 'pdf-review-cleanup') pdfReviewCleanupDialog.value?.show(file);
    else if (action === 'pdf-print-preferences') pdfPrintPreferencesDialog.value?.show(file);
    else if (action === 'pdf-initial-view') pdfInitialViewDialog.value?.show(file);
    // 从文件行打开分享设置，只预选源文件。@author WangYunL
    else if (action === 'share-pdf') void router.push({ name: workspaceRouteNames.shares, query: { source: file.id } });
    // 单份演示文稿检查使用当前文件，不进入两份文档的选择流程。@author WangYunL
    else if (action === 'inspect-presentation') presentationInspectionDialog.value?.show(file);
    else if (action === 'extract-slides') extractSlides.value?.show(file);
    // 讲义用当前文件生成独立 PDF，和原有放映检查并列。@author WangYunL
    else if (action === 'presentation-handout') presentationHandoutDialog.value?.show(file);
    // 无备注副本直接从授权源稿生成。@author WangYunL
    else if (action === 'presentation-notes-copy') presentationNotesCopyDialog.value?.show(file);
    else if (action === 'presentation-playback-copy') presentationPlaybackCopyDialog.value?.show(file);
    else if (action === 'presentation-timings') presentationTimingDialog.value?.show(file);
    else if (action === 'presentation-fonts') presentationFontDialog.value?.show(file);
    else if (action === 'presentation-media') presentationMediaDialog.value?.show(file);
    // Office 内嵌属性检查使用独立下载副本。@author WangYunL
    else if (action === 'office-properties') officePropertiesDialog.value?.show(file);
    else if (action === 'office-images') void downloadOfficeImages(file);
    // 文件行按当前 XLSX 检查保存的公式和结果。@author WangYunL
    else if (action === 'inspect-workbook-formulas') workbookFormulaInspectionDialog.value?.show(file);
    // 名称检查与工作表公式使用同一保存版本。@author WangYunL
    else if (action === 'inspect-workbook-names') workbookNameInspectionDialog.value?.show(file);
    // 输入验证检查只读保存快照，保留隐藏表并限制原位定位。@author WangYunL
    else if (action === 'inspect-workbook-validations') workbookValidationDialog.value?.show(file);
    // 条件格式共用规则清单和原位定位组件。@author WangYunL
    else if (action === 'inspect-workbook-conditions') workbookConditionDialog.value?.show(file);
    // 链接检查复用工作簿清单与定位，不执行外部动作。@author WangYunL
    else if (action === 'inspect-workbook-links') workbookLinkDialog.value?.show(file);
    // 批注检查不修改工作簿或编辑器内的讨论状态。@author WangYunL
    else if (action === 'inspect-workbook-comments') workbookCommentDialog.value?.show(file);
    // 工作表可见性和行列布局检查只读取已保存文件。@author WangYunL
    else if (action === 'inspect-workbook-structure') workbookStructureDialog.value?.show(file);
    // 打印检查从所选文件的保存版本读取设置。@author WangYunL
    else if (action === 'inspect-workbook-print') workbookPrintInspectionDialog.value?.show(file);
    // 对单份已保存 Word 文件生成可下载的独立副本。@author WangYunL
    else if (action === 'word-review-clean') wordReviewCleanDialog.value?.show(file);
    // 大纲检查只读取当前 DOCX 已保存的标题。@author WangYunL
    else if (action === 'word-outline') wordOutlineDialog.value?.show(file);
    else if (action === 'word-literal-replace') wordLiteralReplaceDialog.value?.show(file);
    else if (action === 'word-fonts') wordFontInventoryDialog.value?.show(file);
    else if (action === 'recent-comparison') recentComparisonDialog.value?.show(file);
    else if (action === 'trash') trashDialog.value?.confirmMove(file);
    else fileActionDialog.value?.show(file, action, props.documents);
}

/** 取件沿用普通文件下载，避免同一文件重复触发打包。@author WangYunL */
async function downloadOfficeImages(file) {
    if (officeImageDownloads.has(file.id)) return;
    const operation = new AbortController();
    officeImageDownloads.set(file.id, operation);
    try {
        await downloadAttachment(`documents/${encode(file.id)}/office-images`, 'Office-内嵌图片.zip', operation.signal);
        if (!operation.signal.aborted) notify('内嵌图片 ZIP 已生成，已发起下载。', 'success');
    } catch (failure) {
        if (!operation.signal.aborted) notify(message(failure, '无法导出内嵌图片。'), 'error');
    } finally {
        officeImageDownloads.delete(file.id);
    }
}

/** 按当前可见轮次提交锁定请求，待工作台刷新后展示服务端状态。@author WangYunL */
async function toggleEditLock(file) {
    if (editLockChanging.has(file.id)) return;
    editLockChanging.add(file.id);
    try {
        const updated = await post(`documents/${encode(file.id)}/edit-lock`, {
            locked: !file.editLocked, expectedLockRevision: file.editLockRevision || ''
        });
        await props.reloadDocuments?.();
        notify(updated.editLocked ? '文件编辑已锁定。' : '已解除文件编辑锁定。', 'success');
    } catch (failure) {
        notify(message(failure, '无法更新文件编辑锁，请重试。'), 'error');
        if (failure?.status === 409) await props.reloadDocuments?.();
    } finally {
        editLockChanging.delete(file.id);
    }
}

/** 定位前核对最新可见文件和目录位置，以稳定标识找到原文件行。@author WangYunL */
async function locateFile(id) {
    if (locatingFile.value) return;
    locatingFile.value = true;
    const previousRoute = router.currentRoute.value.fullPath;
    try {
        await props.reloadDocuments?.();
        await nextTick();
        if (disposed) return;
        if (props.error) throw new Error(props.error);
        await refreshFolders();
        if (disposed || router.currentRoute.value.fullPath !== previousRoute) return;
        if (folderError.value) throw new Error(folderError.value);
        const file = props.documents.find(item => item.id === id && item.fileManagementAllowed);
        if (!file) throw new Error('该文件已不在当前可浏览的文件库中。');
        const destination = folderLocations.value[id] || libraryRoot;
        await navigateFolder(destination);
        if (disposed || folderScope.value !== destination) return;
        currentView.value = 'all';
        clearFilters();
        await nextTick();
        locatedFileId.value = id;
        await nextTick();
        if (disposed) return;
        const row = document.getElementById(`library-file-${id}`);
        if (!row) throw new Error('该文件已不在当前可浏览的文件库中。');
        row.focus({ preventScroll: true });
        row.scrollIntoView({ block: 'nearest', inline: 'nearest' });
        notify(`已定位「${file.name}」。`, 'success');
    } catch (failure) {
        if (!disposed) notify(message(failure, '无法定位文件，请重试。'), 'error');
    } finally {
        locatingFile.value = false;
    }
}

/** 在当前目录创建子目录，移动文件时保留原列表筛选。@author WangYunL */
function createFolder() {
    folderAction.value?.show('create', { parentId: selectedFolder.value?.id || libraryRoot });
}

function manageFolder(action) {
    if (selectedFolder.value) folderAction.value?.show(action, { folder: selectedFolder.value });
}

/** 目录操作成功后同步最新路径，移除目录时刷新数据库已清理的收藏。@author WangYunL */
async function onFolderChanged({ action, next, text }) {
    notify(text, 'success');
    await refreshFolders();
    if (action === 'remove') void refreshFolderFavorites();
    if (next === libraryRoot || folderTree.value.some(folder => folder.id === next)) {
        await navigateFolder(next, { replace: action === 'remove' });
    }
}

/** 查看副本时进入目标目录，同时清除可能隐藏副本的旧筛选。@author WangYunL */
async function openBatchCopyFolder(id) {
    await refreshFolders();
    if (!folderError.value && folderTree.value.some(folder => folder.id === id)) {
        showIntakeLocation({ id });
    } else {
        notify('暂时无法打开副本所在的文件夹。', 'error');
    }
}

/** 目录清单和原件 ZIP 均按当前目录完整分支下载。@author WangYunL */
async function downloadFolder(kind) {
    if (!selectedFolder.value || folderDownloadKind.value) return;
    const { id } = selectedFolder.value;
    const inventory = kind === 'inventory';
    const label = inventory ? '目录清单' : '文件夹 ZIP';
    const controller = new AbortController();
    folderDownloadController = controller;
    folderDownloadKind.value = kind;
    folderDownloadError.value = null;
    try {
        if (inventory) await downloadAttachment(`document-folders/${encode(id)}/inventory`, '文件夹目录清单.xlsx', controller.signal);
        else await downloadLibraryFolderZip(id, controller.signal, kind === 'checked-zip');
        if (!controller.signal.aborted) notify(`${label}已生成，已发起下载。`, 'success');
    } catch (failure) {
        if (!controller.signal.aborted) folderDownloadError.value = { id, text: message(failure, `暂时无法下载${label}。`) };
    } finally {
        folderDownloadKind.value = '';
        folderDownloadController = undefined;
    }
}

/** 批注结果与普通上传文件共用列表刷新，原稿和筛选保持当前状态。@author WangYunL */
function onPdfAnnotationCreated() {
    notify('已保存 PDF 批注副本。', 'success');
    emit('reload');
}

/** 上传和已存在的在线版本一样刷新文件库，保留用户筛选。@author WangYunL */
function onVersionUploaded() {
    emit('notice', '本地新版本已加入版本链。', 'success');
    emit('reload');
}

/** 生成成功时刷新现有文件库，继续保留当前筛选。@author WangYunL */
function onSearchableCreated(file) {
    emit('notice', `已生成「${file.name}」。`, 'success');
    emit('reload');
}

/** 原列表和最近打开数据随回收状态重新读取。@author WangYunL */
function onTrashChanged(text) {
    notify(text, 'success');
    emit('reload');
    void refreshActivity();
}

/** 从列表与已选项移除批量成功的文件，失败项由确认窗口留给重试。@author WangYunL */
function onBatchTrashChanged({ action, ids }) {
    if (action === 'restore') {
        trashDialog.value?.removeRestored(ids);
        onTrashChanged(`已恢复 ${ids.length} 个文件。`);
    } else {
        ids.forEach(id => selectedIds.delete(id));
        onTrashChanged(`已移入回收站 ${ids.length} 个文件。`);
    }
}

/**
 * 根据最新的文件库权限和目录位置打开图片副本确认框，取消时仍保留原选区。
 * @param {string} id 图片来源标识。
 * @param {File} generated 浏览器按当前选区生成的 PNG 或 JPEG。
 * @returns {void} 显示副本确认窗口或提示来源已不可用。
 * @author WangYunL 2026-12-19
 */
function saveImageCopy(id, generated) {
    const source = props.documents.find(item => item.id === id && item.fileManagementAllowed && isImageDocument(item.fileType));
    if (!source) {
        notify('当前图片已不可用，请刷新文件库。', 'error');
        return;
    }
    const folderId = canManageFolders.value && folderDirectoryReady.value ? folderLocations.value[id] : null;
    fileActionDialog.value?.showImageCopy(source, generated, props.documents, folderId || libraryRoot);
}

/**
 * 刷新副本所在目录和文件列表，按本次选择打开副本。
 * @param {object} file 保存后返回的文件。
 * @param {string} action 复制、图片另存或重命名操作。
 * @param {boolean} openCopy 是否立即查看成品。
 * @param {object|null} destination 保存时选中的共享文件夹。
 * @returns {Promise<void>} 通知文件库刷新并完成可选的跳转。
 * @author WangYunL 2026-12-19
 */
async function onFileActionSaved(file, action, openCopy, destination) {
    const text = action === 'rename' ? `已重命名为「${file.name}」。` : `已创建副本「${file.name}」。`;
    emit('notice', destination ? `已复制「${file.name}」到「${destination.label}」。` : text, 'success');
    emit('reload');
    if (destination) {
        await refreshFolders();
        if (!folderError.value && folderTree.value.some(folder => folder.id === destination.id)) await navigateFolder(destination.id);
    }
    if (openCopy && file.editable) open(file, 'edit');
    else if (openCopy) viewFile(file);
}

/** 使用当前共享目录或未归档作为正文搜索的初始范围。@author WangYunL */
function openContentSearch() {
    let location = null;
    if (!folderError.value) {
        if (selectedFolder.value) {
            location = { id: selectedFolder.value.id, label: folderBreadcrumb.value.map(item => item.name).join(' / ') };
        } else if (folderScope.value === libraryRoot) {
            location = { id: libraryRoot, label: '未归档' };
        }
    }
    contentSearch.value?.show(query.value, location);
}

/** 正文结果可能跨目录，按最新文件库资格和批次余量追加到现有选择。@author WangYunL */
function appendSearchSelection(ids) {
    const candidates = ids.filter(id => searchSelectableIds.value.has(id) && !selectedIds.has(id));
    const added = candidates.slice(0, batchLimit - selectedIds.size);
    for (const id of added) selectedIds.add(id);
    if (added.length < ids.length) notify(`已加入 ${added.length} 个文件，其余文件当前不可选或已达到批次上限。`, 'warning');
    else notify(`已将 ${added.length} 个文件加入批量选择。`, 'success');
}

/** PDF 使用搜索结果中的真实页码，其余文档继续走原有打开方式。@author WangYunL */
function viewSearchHit(file, page) {
    if (page > 0 && file.fileType === 'pdf') quickPreview.value?.show(file, { page });
    else viewFile(file);
}

/** 版本记录按历史到当前预选，普通文件的比较入口仍可只指定原稿。@author WangYunL */
function openCompare(originalId, revisedId) {
    compareDialog.value?.show(originalId, revisedId);
}

/** 从选稿窗口打开的 Word 比较可返回同一选择入口，独立版本历史仍沿用原返回路径。@author WangYunL */
function launchWordComparison(launch) {
    const pair = launch.comparison;
    if (pair && !pair.fromHistory) {
        launch = { ...launch, comparisonPicker: (selection, accept) =>
            compareDialog.value?.showComparison(selection, accept) };
    }
    emit('open', launch);
}

/** 按两份文件当前的类型进入原有比较选择器。@author WangYunL */
function compareNamedFiles(originalId, revisedId) {
    const original = props.documents.find(file => file.id === originalId);
    const revised = props.documents.find(file => file.id === revisedId);
    const type = comparisonType(original?.fileType, revised?.fileType);
    const dialog = comparisonsByType[type]?.value;
    if (!dialog) {
        notify('无法找到当前可比较的两份文件。', 'error');
        return;
    }
    dialog.show(originalId, revisedId);
}

function onCreated(file, edit, target) {
    emit('notice', `已创建「${file.name}」。`, 'success');
    showIntakeLocation(target);
    emit('reload');
    if (edit) open(file, 'edit');
}

/** 取消导入时保留 OCR 预览，创建并进入编辑时收起原文件预览。@author WangYunL */
function onCsvCreated(file, edit, target, fromOcr) {
    if (edit && fromOcr) quickPreview.value?.close();
    onCreated(file, edit, target);
}

/** 从留档恢复的两个新文件按包内顺序和摘要打开相应比较界面。@author WangYunL */
function compareRestoredCopies({ original, revised, originalDigest, revisedDigest }, openComparison) {
    notify('已恢复原稿和新版。', 'success');
    emit('reload');
    if (!openComparison) return;
    const shared = { title: '留档版本比较', mode: 'view', layout: 'full', source: { fileId: original.id } };
    if (original.fileType === 'pptx') {
        emit('open', { ...shared, pdfComparison: {
            original: { ...original, revisionId: originalDigest }, revised: { ...revised, revisionId: revisedDigest }, presentation: true
        } });
        return;
    }
    const pair = {
        originalFileId: original.id, originalName: original.name, originalRevisionId: originalDigest,
        revisedFileId: revised.id, revisedName: revised.name, revisedRevisionId: revisedDigest
    };
    if (original.fileType === 'xlsx') emit('open', { ...shared, workbookComparison: pair });
    else emit('open', { ...shared, comparison: pair });
}

/** 保存后的打印副本已位于源目录，编辑时保留当前文件库位置。@author WangYunL */
function openSavedPrintCopy(file) {
    notify(`已保存打印设置副本「${file.name}」。`, 'success');
    emit('reload');
    open(file, 'edit');
}

/** 为比较补件时保留文件库筛选和已选文档，并用服务端返回的 ID 填入空位。@author WangYunL */
function uploadMixedCompareFile(type, compareTarget) {
    const purpose = { docx: 'compare', pdf: 'compare-pdf', xlsx: 'compare-workbook', pptx: 'compare-presentation' }[type];
    if (purpose) uploadDialog.value?.show(purpose, undefined, compareTarget);
}

function onUploaded(file, openAfterUpload, forComparison, target, compareTarget) {
    emit('notice', `已上传「${file.name}」。`, 'success');
    if (forComparison) comparisonsByType[compareTarget || file.fileType]?.value?.selectUploaded(file.id, file.fileType);
    else showIntakeLocation(target);
    emit('reload');
    if (openAfterUpload && file.editable) open(file, 'edit');
    else if (openAfterUpload) viewFile(file);
}

/** 一轮批次统一刷新文件列表，保留弹窗的逐项结果。@author WangYunL */
function onBatchUploaded(count, target) {
    showIntakeLocation(target);
    emit('notice', `本轮成功上传 ${count} 个文件。`, 'success');
    emit('reload');
}

/** 上传比较件延续原选择；普通文件成功后在目标目录显示。@author WangYunL */
function showIntakeLocation(target) {
    currentView.value = 'all';
    void navigateFolder(target?.id || allLibraryLocations);
    clearFilters();
}

function notify(text, tone) {
    emit('notice', text, tone);
}
</script>
