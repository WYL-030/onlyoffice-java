<template>
    <section class="workspace-content document-workspace page-workspace" aria-labelledby="pdf-pages-title">
        <WorkspacePageHeader heading-id="pdf-pages-title" title="PDF 页面整理" icon="pages">
            <WorkspaceActionMenu :disabled="busy">
                <ElButton class="document-command" :loading="planReading" :disabled="busy">整理方案<WorkspaceIcon name="chevron-down" /></ElButton>
                <template #items>
                    <ElDropdownItem :disabled="busy" @click="planInput?.click()"><WorkspaceIcon name="upload" />导入整理方案</ElDropdownItem>
                    <ElDropdownItem :disabled="busy || !rows.length" @click="exportPlan"><WorkspaceIcon name="download" />导出整理方案</ElDropdownItem>
                </template>
            </WorkspaceActionMenu>
            <input ref="planInput" type="file" accept=".json,application/json" hidden @change="importPlan" />
            <ElButton class="document-command" :loading="loading" :disabled="busy" @click="load()">
                <WorkspaceIcon name="refresh" />刷新文件
            </ElButton>
        </WorkspacePageHeader>

        <div class="page-workspace__grid">
            <section class="workspace-panel page-card source-card" aria-labelledby="pdf-source-title">
                <h2 id="pdf-source-title">添加来源</h2>
                <form class="source-form" @submit.prevent="addSelection">
                    <ElSelect v-model="sourceId" aria-label="来源 PDF" placeholder="搜索文件库中的 PDF" filterable
                        popper-class="pdf-page-source-options" :disabled="busy || rows.length >= groupLimit || !sources.length">
                        <ElOption v-for="file in sources" :key="file.id" :value="file.id" :label="file.name">
                            <span class="source-name">{{ file.name }}</span>
                            <small>{{ formatSize(file.size) }} · {{ formatDate(file.updatedAt) }}</small>
                        </ElOption>
                    </ElSelect>
                    <ElButton native-type="submit" type="primary" class="workspace-action" :disabled="!sourceId || busy || rows.length >= groupLimit">
                        <WorkspaceIcon name="plus" />添加页面组
                    </ElButton>
                </form>
                <p v-if="!loading && !sources.length" class="page-muted">文档库暂无可选 PDF。</p>
                <p v-if="sourceMessage" class="document-dialog__error" role="alert">{{ sourceMessage }}</p>
                <p class="page-muted">同一份 PDF 可以多次加入，以便分别选页或旋转。</p>
            </section>

            <section class="workspace-panel page-card output-card" aria-labelledby="pdf-layout-title">
                <header class="workspace-list-bar">
                    <div class="workspace-list-heading">
                        <h2 id="pdf-layout-title">输出顺序</h2>
                        <span class="workspace-list-count" role="status">{{ rows.length }} 组 · {{ selectionLayout.pages }} 页</span>
                    </div>
                    <div class="workspace-actions">
                        <ElButton class="workspace-action" :disabled="busy || !canUndo" @click="restoreGroupHistory('undo')"><WorkspaceIcon name="undo" />撤销</ElButton>
                        <ElButton class="workspace-action" :disabled="busy || !canRedo" @click="restoreGroupHistory('redo')"><WorkspaceIcon name="redo" />重做</ElButton>
                        <WorkspaceActionMenu v-if="hasSourceGroups" :disabled="busy">
                            <ElButton class="workspace-action" :disabled="busy">批量旋转<WorkspaceIcon name="chevron-down" /></ElButton>
                            <template #items>
                                <ElDropdownItem :disabled="busy" @click="rotateSourceGroups(90)">全部顺时针 90°</ElDropdownItem>
                                <ElDropdownItem :disabled="busy" @click="rotateSourceGroups(270)">全部逆时针 90°</ElDropdownItem>
                                <ElDropdownItem :disabled="busy" @click="rotateSourceGroups(180)">全部旋转 180°</ElDropdownItem>
                                <ElDropdownItem divided :disabled="busy || !hasRotatedSourceGroups" @click="rotateSourceGroups(0)">清除全部整理旋转</ElDropdownItem>
                            </template>
                        </WorkspaceActionMenu>
                        <ElButton v-if="!interleaveMode" class="workspace-action" :disabled="!canInsertBlank" @click="insertBlank(rows.length)">
                            <WorkspaceIcon name="plus" />添加空白页
                        </ElButton>
                    </div>
                </header>
                <p v-if="!rows.length" class="page-empty">可加入 PDF 来源，也可直接添加空白页。</p>
                <template v-else>
                    <fieldset class="page-output-mode" :disabled="busy">
                        <legend>输出方式</legend>
                        <label><input v-model="outputMode" type="radio" value="merge" />合并为一个 PDF</label>
                        <label><input v-model="outputMode" type="radio" value="interleave" />正反面交错合并</label>
                        <label><input v-model="outputMode" type="radio" value="split" />拆分为多个 PDF</label>
                        <!-- 按完整成品页序切分，来源组和现有顺序可继续编辑。@author WangYunL -->
                        <div v-if="!mergeOutput" class="page-partition">
                            <label><input v-model="splitByCount" type="checkbox" />按成品页数拆分</label>
                            <label v-if="splitByCount">每份页数
                                <input v-model.number="pagesPerPart" type="number" min="1" :max="Math.max(1, totalPages - 1)"
                                    step="1" :aria-invalid="Boolean(partitionError)" />
                            </label>
                            <p v-if="partitionError" class="document-dialog__error" role="alert">{{ partitionError }}</p>
                            <p v-else-if="fixedSplit" class="page-muted" role="status">
                                共 {{ partCount }} 份 PDF，最后一份 {{ totalPages - (partCount - 1) * pagesPerPart }} 页。
                            </p>
                        </div>
                        <label v-if="mergeOutput" class="page-outline-switch">
                            <input v-model="groupBookmarks" type="checkbox" />按页面组生成目录
                        </label>
                        <label v-if="mergeOutput" class="page-outline-switch">
                            <input v-model="printedContents" type="checkbox" />插入可打印目录页
                        </label>
                        <label v-if="outputMode === 'merge' && hasSourceGroups" class="page-outline-switch">
                            <input v-model="duplexFront" type="checkbox" />双面打印时每组来源从正面开始
                        </label>
                        <p v-if="duplexEnabled" class="page-muted page-duplex-note" role="status">
                            {{ hasPrintedDirectory ? '将根据实际目录页数补齐正面。' : `预计自动补 ${selectionLayout.padding} 张空白页。` }}
                            自动补页只影响 PDF 实际页序。
                        </p>
                    </fieldset>
                    <fieldset v-if="interleaveMode" :disabled="busy" class="page-numbering page-interleave">
                        <legend>扫描顺序</legend>
                        <p class="page-muted">第 1 组放正面，第 2 组放反面。来源组的页码范围和旋转设置仍可调整。</p>
                        <div class="page-numbering__choices">
                            <label><input v-model="reverseBack" type="checkbox" />反面按选择顺序倒排</label>
                            <label><input v-model="appendRemaining" type="checkbox" />将未配对页追加到末尾</label>
                        </div>
                        <p v-if="interleaveError" class="document-dialog__error" role="alert">{{ interleaveError }}</p>
                        <p v-else-if="interleavePreview" class="page-muted" aria-label="交错顺序预览">{{ interleavePreview }}</p>
                        <p v-if="hasPrintedDirectory" class="page-muted">目录占奇数页时，会在目录后补一张空白背面。</p>
                    </fieldset>
                    <p v-if="rows.some(row => !row.blank)" class="page-muted" id="pdf-range-help">
                        按输入顺序取页。1-3,5 取连续页和单页，5-3 倒序，1-9/2 每隔一页取一页，含起点和终点。
                    </p>
                    <ol class="page-groups" @dragleave="leaveGroups" @focusin="beginGroupEdit" @focusout="endGroupEdit">
                        <li v-for="(row, index) in rows" :key="row.key" class="page-group"
                            :class="{ 'page-group--moving': draggedGroup === row.key,
                                'page-group--drop-before': dropTarget?.key === row.key && !dropTarget.after,
                                'page-group--drop-after': dropTarget?.key === row.key && dropTarget.after }"
                            @dragover="overGroup(row.key, $event)" @drop="dropGroup(row.key, $event)">
                            <div class="page-group__head">
                                <div class="page-group__file">
                                    <button v-if="rows.length > 1" type="button" class="page-group__drag"
                                        :disabled="busy" :draggable="!busy" :aria-label="`拖动第 ${index + 1} 组`"
                                        aria-keyshortcuts="ArrowUp ArrowDown" title="拖动排序，或按方向键上移、下移"
                                        @dragstart="startGroupDrag(row.key, $event)" @dragend="clearGroupDrag"
                                        @keydown.up.prevent="moveFromHandle(index, -1, $event)" @keydown.down.prevent="moveFromHandle(index, 1, $event)">
                                        <span aria-hidden="true">⋮⋮</span>
                                    </button>
                                    <div class="page-file">
                                        <strong>{{ row.title || rowName(row) }}</strong>
                                        <span v-if="row.title" class="page-muted">{{ rowName(row) }}</span>
                                        <span v-if="interleaveMode && !row.blank && index < 2" class="page-muted">{{ index ? '反面来源' : '正面来源' }}</span>
                                        <span class="page-muted">{{ row.blank ? checks[index].count : row.pageCount }} 页</span>
                                    </div>
                                </div>
                                <!-- 页面组日常选页直接操作，其余入口使用同组菜单。@author WangYunL -->
                                <div class="workspace-actions">
                                    <template v-if="!row.blank">
                                        <ElButton link class="workspace-action" :aria-label="`预览第 ${index + 1} 组原文件`" @click="preview.show(row.file)">
                                            <WorkspaceIcon name="eye" />预览
                                        </ElButton>
                                        <ElButton link class="workspace-action" :disabled="busy || pending.includes(row.file.id)"
                                            :aria-label="`缩略图选页第 ${index + 1} 组`" @click="showPagePicker(row, index)">
                                            <WorkspaceIcon name="grid" />缩略图选页
                                        </ElButton>
                                    </template>
                                    <WorkspaceActionMenu max-height="min(55dvh, 400px)" :persistent="false">
                                        <ElButton link class="workspace-action" :loading="Boolean(row.file && refreshingSource === row.file.id)"
                                            :aria-label="`第 ${index + 1} 组的更多操作`">更多<WorkspaceIcon name="chevron-down" /></ElButton>
                                        <template #items>
                                            <template v-if="!row.blank">
                                                <ElDropdownItem v-if="row.chapters?.length" :disabled="busy || pending.includes(row.file.id)"
                                                    :aria-label="`按目录分组第 ${index + 1} 组`" @click="showChapterSplit(row, index)">
                                                    <WorkspaceIcon name="list" />按目录分组
                                                </ElDropdownItem>
                                                <ElDropdownItem :disabled="busy || pending.includes(row.file.id)"
                                                    :aria-label="`重新读取第 ${index + 1} 组来源`" title="更新本清单中引用同一 PDF 的所有组，保留页码与顺序"
                                                    @click="refreshSource(row.file)"><WorkspaceIcon name="refresh" />重新读取</ElDropdownItem>
                                                <ElDropdownItem :disabled="busy || pending.includes(row.file.id)" :aria-label="`更换第 ${index + 1} 组来源`"
                                                    @click="groupSourceDialog.show(row, index + 1)"><WorkspaceIcon name="replace" />更换来源</ElDropdownItem>
                                                <ElDropdownItem v-if="!mergeOutput && !fixedSplit" :disabled="busy || checks[index].count < 2 || checks[index].count > pageLimit"
                                                    :aria-label="`按页数拆分第 ${index + 1} 组`" @click="showSplit(row)"><WorkspaceIcon name="split" />按页数拆分</ElDropdownItem>
                                                <ElDropdownItem :disabled="!canReverseGroup(index)" :aria-label="`倒序第 ${index + 1} 组`"
                                                    @click="reverseGroup(index)"><WorkspaceIcon name="convert" />组内倒序</ElDropdownItem>
                                            </template>
                                            <template v-if="!interleaveMode">
                                                <ElDropdownItem :divided="!row.blank" :disabled="!canCopyGroup(index)"
                                                    :aria-label="`复制第 ${index + 1} 组`" @click="copyGroup(index)"><WorkspaceIcon name="copy" />复制组</ElDropdownItem>
                                                <ElDropdownItem :disabled="!canInsertBlank" :aria-label="`在第 ${index + 1} 组前插入空白页`"
                                                    @click="insertBlank(index, 'NEXT')"><WorkspaceIcon name="plus" />前插空白</ElDropdownItem>
                                                <ElDropdownItem :disabled="!canInsertBlank" :aria-label="`在第 ${index + 1} 组后插入空白页`"
                                                    @click="insertBlank(index + 1, 'PREVIOUS')"><WorkspaceIcon name="plus" />后插空白</ElDropdownItem>
                                            </template>
                                            <ElDropdownItem :disabled="busy || index === 0" :aria-label="`上移第 ${index + 1} 组`"
                                                @click="move(index, -1)"><WorkspaceIcon name="up" />上移</ElDropdownItem>
                                            <ElDropdownItem :disabled="busy || index === rows.length - 1" :aria-label="`下移第 ${index + 1} 组`"
                                                @click="move(index, 1)"><WorkspaceIcon name="chevron-down" />下移</ElDropdownItem>
                                            <ElDropdownItem :disabled="busy" divided :aria-label="`移除第 ${index + 1} 组`"
                                                @click="rows.splice(index, 1)"><WorkspaceIcon name="trash" />移除</ElDropdownItem>
                                        </template>
                                    </WorkspaceActionMenu>
                                </div>
                            </div>
                            <div v-if="row.blank" class="page-controls">
                                <label>
                                    <span>空白页数量</span>
                                    <input v-model.number="row.blank.count" type="number" min="1" :max="pageLimit" step="1"
                                        :aria-label="`第 ${index + 1} 组空白页数量`" :disabled="busy" />
                                </label>
                                <label>
                                    <span>空白页纸张</span>
                                    <select v-model="row.blank.paper" :aria-label="`第 ${index + 1} 组空白页纸张`" :disabled="busy">
                                        <option v-for="[value, label] in blankPapers" :key="value" :value="value">{{ label }}</option>
                                    </select>
                                </label>
                                <label v-if="!borrowedPaper(row.blank.paper)">
                                    <span>纸张方向</span>
                                    <select v-model="row.blank.landscape" :aria-label="`第 ${index + 1} 组空白页方向`" :disabled="busy">
                                        <option :value="false">纵向</option>
                                        <option :value="true">横向</option>
                                    </select>
                                </label>
                                <span v-if="checks[index].error" class="document-dialog__error" role="alert">{{ checks[index].error }}</span>
                            </div>
                            <div v-else class="page-controls">
                                <label v-if="row.chapters?.length" class="page-chapter">
                                    <span>按目录选页</span>
                                    <select :aria-label="`第 ${index + 1} 组目录`" :disabled="busy" @change="selectChapter(row, $event)">
                                        <option value="">选择章节</option>
                                        <option v-for="(chapter, chapterIndex) in row.chapters" :key="chapterIndex" :value="chapterIndex">
                                            {{ '\u3000'.repeat(Math.min(chapter.depth, 4)) }}{{ chapter.title }} · {{ chapter.first }}{{ chapter.first === chapter.last ? '' : '-' + chapter.last }} 页
                                        </option>
                                    </select>
                                </label>
                                <label>
                                    <span>页码范围</span>
                                    <input v-model.trim="row.range" :maxlength="pdfPageRangeLimit" :aria-label="`第 ${index + 1} 组页码`"
                                        :aria-invalid="Boolean(checks[index].error)" aria-describedby="pdf-range-help" :disabled="busy" />
                                </label>
                                <label>
                                    <span>顺时针旋转</span>
                                    <select v-model.number="row.rotation" :aria-label="`第 ${index + 1} 组旋转`" :disabled="busy">
                                        <option v-for="angle in angles" :key="angle" :value="angle">{{ angle }}°</option>
                                    </select>
                                </label>
                                <span v-if="checks[index].error" class="document-dialog__error" role="alert">{{ checks[index].error }}</span>
                                <span v-else class="page-muted">取 {{ checks[index].count }} 页</span>
                            </div>
                            <label v-if="!mergeOutput && !fixedSplit" class="page-part-name">
                                分组文件名
                                <input v-model.trim="row.title" :maxlength="partTitleLimit" :placeholder="row.blank ? '空白页' : '默认使用 ZIP 结果文件名'"
                                    :aria-label="`第 ${index + 1} 组文件名`" :disabled="busy" />
                            </label>
                            <label v-if="useContentsTitles" class="page-part-name">
                                <span>目录标题 <small v-if="outputStarts[index]" class="page-muted">· {{ hasPrintedDirectory ? '正文' : '成品' }}第 {{ outputStarts[index] }} 页</small></span>
                                <input v-model.trim="row.title" :maxlength="partTitleLimit" :placeholder="row.blank ? '留空时跳过此组' : row.file.name.replace(/\.pdf$/i, '')"
                                    :aria-label="`第 ${index + 1} 组目录标题`" :disabled="busy" />
                            </label>
                            <form v-if="splitKey === row.key && !mergeOutput && !fixedSplit" class="page-group-split" @submit.prevent="splitGroup(index)">
                                <label>每份 PDF 页数
                                    <input v-model.number="splitSize" type="number" min="1" :max="checks[index].count - 1" required :disabled="busy" />
                                </label>
                                <ElButton native-type="submit" :disabled="busy || !checks[index].count">应用拆分</ElButton>
                                <ElButton link :disabled="busy" @click="splitKey = null">取消</ElButton>
                                <p v-if="splitError" class="document-dialog__error" role="alert">{{ splitError }}</p>
                            </form>
                            <p v-if="row.outlineNotice" class="page-muted" role="status">{{ row.outlineNotice }}</p>
                            <p v-if="row.snapshotStale" class="document-dialog__error" role="alert">
                                方案记录的文件版本已变化。请重新读取来源并核对页码。
                            </p>
                            <p v-else-if="row.file && sourceTimeChanged(row.file)" class="page-muted" role="status">
                                文件库中的更新时间已变化，可以重新读取来源以核对页数和版本。
                            </p>
                        </li>
                    </ol>
                    <fieldset class="page-numbering" :disabled="busy">
                        <legend>成品纸张</legend>
                        <label class="page-numbering__switch"><input v-model="uniformPaper" type="checkbox" />统一纸张尺寸</label>
                        <template v-if="uniformPaper">
                            <div class="page-controls">
                                <label>成品规格
                                    <select v-model="paperLayout.paper" aria-label="成品规格">
                                        <option value="A4">A4</option>
                                        <option value="A3">A3</option>
                                        <option value="LETTER">Letter</option>
                                    </select>
                                </label>
                                <label>成品方向
                                    <select v-model="paperLayout.orientation" aria-label="成品方向">
                                        <option value="AUTO">按来源方向</option>
                                        <option value="PORTRAIT">统一纵向</option>
                                        <option value="LANDSCAPE">统一横向</option>
                                    </select>
                                </label>
                                <label>来源页边距（毫米）
                                    <input v-model.number="paperLayout.marginMm" type="number" min="0" :max="maximumPaperMargin"
                                        step="any" aria-label="来源页边距（毫米）" :aria-invalid="!validPaperMargin" />
                                </label>
                            </div>
                            <p v-if="!validPaperMargin" class="document-dialog__error" role="alert">页边距须为 0 至 {{ maximumPaperMargin }} 毫米。</p>
                            <p v-else class="page-muted">来源内容等比居中，打印目录和空白页也使用所选纸张。</p>
                        </template>
                    </fieldset>
                    <fieldset class="page-numbering" :disabled="busy">
                        <legend>成品页码</legend>
                        <label class="page-numbering__switch"><input v-model="numberPages" type="checkbox" />添加页码</label>
                        <template v-if="numberPages">
                            <div class="page-controls">
                                <label>起始页码
                                    <input v-model.number="pageNumbers.start" type="number" min="1" :max="pageNumberStartLimit"
                                        step="1" :aria-invalid="!validNumberStart" />
                                </label>
                                <label>页码位置
                                    <select v-model="pageNumbers.position">
                                        <option v-for="position in numberPositions" :key="position[0]" :value="position[0]">{{ position[1] }}</option>
                                    </select>
                                </label>
                                <label>页码格式
                                    <select v-model="pageNumbers.format">
                                        <option value="NUMBER">当前编号</option>
                                        <option value="FRACTION">当前编号 / 末页编号</option>
                                    </select>
                                </label>
                            </div>
                            <div class="page-numbering__choices">
                                <label><input v-model="pageNumbers.skipFirst" type="checkbox" />封面不编号</label>
                                <label v-if="outputMode === 'split'"><input v-model="pageNumbers.continuous" type="checkbox" />跨文件连续编号</label>
                            </div>
                            <p v-if="!validNumberStart" class="document-dialog__error" role="alert">起始页码须为 1 至 {{ pageNumberStartLimit }} 的整数。</p>
                            <p v-if="pageNumbers.skipFirst && totalPages === 1 && validNumberStart" class="page-muted">当前仅有封面，成品不会显示页码。</p>
                            <p v-else class="page-muted">页码按最终顺序添加。页面边缘已有内容时可另选位置。</p>
                        </template>
                    </fieldset>
                    <form class="page-save" @submit.prevent="generate()">
                        <label class="page-save__name">
                            <span>结果文件名</span>
                            <input v-model.trim="name" maxlength="200" required :disabled="busy" />
                        </label>
                        <ElButton v-if="mergeOutput" native-type="button" :loading="savingTo === 'preview'"
                            :disabled="!canGenerate" @click="generate('preview')">预览整理结果</ElButton>
                        <ElButton v-if="mergeOutput" native-type="button" :loading="savingTo === 'download'"
                            :disabled="!canGenerate" @click="generate('download')">直接下载 PDF</ElButton>
                        <ElButton type="primary" native-type="submit" :loading="saving && (!mergeOutput || savingTo === 'library')" :disabled="!canGenerate">
                            {{ outputMode === 'split' ? '下载 ZIP' : '生成 PDF' }}
                        </ElButton>
                    </form>
                    <label class="page-navigation"><input v-model="preserveNavigation" type="checkbox" :disabled="busy" />保留目录和文档内链接</label>
                    <p v-if="selectionLayout.pages > pageLimit" class="document-dialog__error" role="alert">正文和补页最多包含 {{ pageLimit }} 页。</p>
                    <p v-if="hasBlankPages && numberPages" class="page-muted">空白页计入页序，页上保持空白。</p>
                    <p v-if="fixedSplit" class="page-muted">按列表中的成品页序分份，可跨来源组。链接仅保留同一份 PDF 内的目标。</p>
                    <p v-else-if="outputMode === 'split'" class="page-muted">
                        至少需要两组。可在「缩略图选页」检查空白页并按隔页分组，或在「更多」按页数拆分。每组生成一份 PDF，按列表顺序编号。链接仅保留同一份 PDF 内的目标。
                    </p>
                    <p v-else class="page-muted">生成 PDF 会保存到文档库。直接下载会将成品下载到本机。文档内链接只指向仍在输出中的页面。</p>
                </template>
                <p v-if="groupNotice" class="page-muted" role="status">{{ groupNotice }}</p>
                <p v-if="generationError" class="document-dialog__error" role="alert">{{ generationError }}</p>
                <p v-if="downloadNotice" class="page-result page-muted" role="status">{{ downloadNotice }}</p>
                <div v-if="result && mergeOutput" class="page-result" role="status">
                    <div class="page-file">
                        <strong>{{ result.name }}</strong>
                        <span>已保存至文档库 · 共 {{ result.pages }} 页</span>
                    </div>
                    <div class="page-actions">
                        <ElButton link @click="preview.show(result)">查看结果</ElButton>
                        <a class="document-dialog__link" :href="apiUrl(`documents/${encode(result.id)}/download`)">下载 PDF</a>
                    </div>
                </div>
            </section>
        </div>
        <QuickDocumentPreview ref="preview" @office="emit('open', $event)" />
        <PdfPagePicker ref="pagePicker" :group-limit="separatorGroupLimit" :split-hint="separatorSplitHint"
            :apply-groups="applySeparatorGroups" @apply="applyVisualPages" />
        <PdfChapterSplitDialog ref="chapterSplit" @apply="applyChapterGroups" />
        <PdfAssemblyPreviewDialog ref="assemblyPreview" />
        <PdfGroupSourceDialog ref="groupSourceDialog" :pending="pending" :read-source="readSource" :apply="replaceSource" />
        <ElDialog v-model="showImportedPlan" title="应用 PDF 整理方案" width="min(520px, calc(100% - 24px))"
            class="document-dialog" append-to-body destroy-on-close @close="planTransfer?.abort()" @closed="discardPlan">
            <div v-if="importMapping" class="document-dialog__stack">
                <p>方案中有 {{ importMapping.missing.length }} 份来源不在当前文件库。请为每份来源选择替代 PDF。</p>
                <div v-for="(source, index) in importMapping.missing" :key="source.id" class="page-plan-source">
                    <strong>{{ source.sourceName || source.id }}</strong>
                    <ElSelect v-model="sourceMappings[source.id]" :aria-label="`替代来源 ${index + 1}`"
                        placeholder="选择现有 PDF" filterable popper-class="pdf-page-source-options" :disabled="planReading">
                        <ElOption v-for="file in importMapping.listed" :key="file.id" :label="file.name" :value="file.id"
                            :disabled="pending.includes(file.id)">
                            <span class="source-name">{{ file.name }}</span>
                            <small>{{ formatSize(file.size) }} · {{ formatDate(file.updatedAt) }}</small>
                        </ElOption>
                    </ElSelect>
                </div>
                <p v-if="!importMapping.listed.length" class="form-help">当前没有可用 PDF，可以先取消并上传来源。</p>
                <p v-if="planMappingError" class="document-dialog__error" role="alert">{{ planMappingError }}</p>
                <div class="document-dialog__footer">
                    <ElButton @click="showImportedPlan = false">取消</ElButton>
                    <ElButton type="primary" :loading="planReading" :disabled="!canCheckMappings" @click="checkMappedPlan">核对替代来源</ElButton>
                </div>
            </div>
            <div v-else-if="importedPlan" class="document-dialog__stack">
                <strong>{{ importedPlan.settings.name || '未填写结果文件名' }}</strong>
                <p>方案包含 {{ importedPlan.rows.length }} 组。应用后替换当前页面组和输出设置。</p>
                <p v-if="importedPlan.stale" class="form-help">
                    {{ importedPlan.stale }} 组的来源版本已变化。应用后请重新读取并核对页码。
                </p>
                <p v-if="importedPlan.replaced" class="form-help">
                    已匹配 {{ importedPlan.replaced }} 个页面组。
                    <span v-if="importedPlan.invalidReplacement">其中 {{ importedPlan.invalidReplacement }} 组的页码需在应用后调整。</span>
                </p>
                <div class="document-dialog__footer">
                    <ElButton @click="showImportedPlan = false">取消</ElButton>
                    <ElButton type="primary" :disabled="busy" @click="applyImportedPlan">应用方案</ElButton>
                </div>
            </div>
        </ElDialog>
    </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onDeactivated, onMounted, reactive, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog, ElDropdownItem, ElOption, ElSelect } from 'element-plus';
import { useRoute } from 'vue-router';
import { apiUrl, encode, message, post, request } from '@/api/http.js';
import { attachmentName, downloadAttachment, saveDownload } from '@/utils/attachmentDownload.js';
import { formatDate, formatSize } from '@/utils/format.js';
import { newOperation } from '@/utils/operationId.js';
import { usePdfPageGroupHistory } from '@/hooks/usePdfPageGroupHistory.js';
import { pdfPlanFileLimit, readPdfAssemblyPlan, serializePdfAssemblyPlan } from '@/utils/pdfAssemblyPlan.js';
import { expandPdfPageRanges, formatPdfPageSegment, pdfPageRangeLimit, readPdfPageRanges } from '@/utils/pdfPageRanges.js';
import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';
import QuickDocumentPreview from '@/components/document/QuickDocumentPreview.vue';
import PdfPagePicker from '@/components/document/PdfPagePicker.vue';
import PdfChapterSplitDialog from '@/components/document/PdfChapterSplitDialog.vue';
import PdfAssemblyPreviewDialog from '@/components/document/PdfAssemblyPreviewDialog.vue';
import PdfGroupSourceDialog from '@/components/document/PdfGroupSourceDialog.vue';
import WorkspaceActionMenu from '@/components/layout/WorkspaceActionMenu.vue';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import WorkspacePageHeader from '@/components/layout/WorkspacePageHeader.vue';
import '@/assets/styles/documents.css';

/** PDF 页面组的范围、顺序和方向在发布前由用户确认。@author WangYunL */
defineOptions({ name: 'PdfPagesWorkspace' });
const props = defineProps({ pending: { type: Array, default: () => [] } });
const emit = defineEmits(['open', 'reload']);
const route = useRoute();
const endpoint = 'pdf-pages';
const groupLimit = 20;
const pageLimit = 300;
const partTitleLimit = 320;
const angles = [0, 90, 180, 270];
const blankPapers = [
    ['A4', 'A4'], ['A3', 'A3'], ['LETTER', 'Letter'],
    ['PREVIOUS', '跟随前方来源末页'], ['NEXT', '跟随后方来源首页']
];
const pageNumberStartLimit = 999999;
const maximumPaperMargin = 35;
const numberPositions = [
    ['TOP_LEFT', '页首左侧'], ['TOP_CENTER', '页首居中'], ['TOP_RIGHT', '页首右侧'],
    ['BOTTOM_LEFT', '页脚左侧'], ['BOTTOM_CENTER', '页脚居中'], ['BOTTOM_RIGHT', '页脚右侧']
];
const sources = ref([]);
const rows = ref([]);
const sourceId = ref('');
const loading = ref(false);
const groupHistory = usePdfPageGroupHistory(rows, loading);
const { canUndo, canRedo } = groupHistory;
const adding = ref(false);
const refreshingSource = ref('');
const savingTo = ref('');
const saving = computed(() => Boolean(savingTo.value));
const sourceMessage = ref('');
const generationError = ref('');
const groupNotice = ref('');
/** 拖动使用稳定组标识，指针仅记录目标组及插入方向。@author WangYunL */
const draggedGroup = ref(null);
const dropTarget = ref(null);
const preserveNavigation = ref(true);
const groupBookmarks = ref(false);
const printedContents = ref(false);
const duplexFront = ref(false);
// 页码设置仅应用于本次生成的成品，默认沿用原有无页码流程。@author WangYunL
const numberPages = ref(false);
const pageNumbers = reactive({ start: 1, position: 'BOTTOM_CENTER', format: 'NUMBER', skipFirst: false, continuous: false });
/** 纸张适配在合并或拆分时应用到成品，来源页仍按原始快照选择。@author WangYunL */
const uniformPaper = ref(false);
const paperLayout = reactive({ paper: 'A4', orientation: 'AUTO', marginMm: 10 });
const result = ref(null);
const outputMode = ref('merge');
const splitByCount = ref(false);
const pagesPerPart = ref(1);
const reverseBack = ref(false);
const appendRemaining = ref(false);
const splitKey = ref(null);
const splitSize = ref(1);
const splitError = ref('');
const downloadNotice = ref('');
const name = ref('整理后的页面');
const preview = ref(null);
const pagePicker = ref(null);
const chapterSplit = ref(null);
const assemblyPreview = ref(null);
const groupSourceDialog = ref(null);
const planInput = ref(null);
const planReading = ref(false);
const importedPlan = shallowRef(null);
const importMapping = shallowRef(null);
const sourceMappings = ref({});
const planMappingError = ref('');
const canCheckMappings = computed(() => !planReading.value && Boolean(importMapping.value?.missing.every(item => {
    const id = sourceMappings.value[item.id];
    return id && !props.pending.includes(id);
})));
const showImportedPlan = ref(false);
const planSettings = { name, outputMode, splitByCount, pagesPerPart, preserveNavigation, groupBookmarks, printedContents, duplexFront,
    numberPages, uniformPaper, reverseBack, appendRemaining };
const operationId = newOperation();
let nextRow = 0;
let transfer;
let sourceTransfer;
let planTransfer;

const busy = computed(() => loading.value || adding.value || Boolean(refreshingSource.value) || saving.value || planReading.value);
const hasRotatedSourceGroups = computed(() => rows.value.some(row => !row.blank && row.rotation !== 0));
const sourcesById = computed(() => new Map(sources.value.map(file => [file.id, file])));
const checks = computed(() => rows.value.map((row, index) => row.blank
    ? checkBlank(row.blank, index) : readPdfPageRanges(row.range, row.pageCount, true)));
const totalPages = computed(() => checks.value.reduce((sum, check) => sum + check.count, 0));
const mergeOutput = computed(() => outputMode.value !== 'split');
const fixedSplit = computed(() => !mergeOutput.value && splitByCount.value);
const validPartSize = computed(() => Number.isInteger(pagesPerPart.value) && pagesPerPart.value > 0 && pagesPerPart.value < totalPages.value);
const partCount = computed(() => fixedSplit.value && validPartSize.value ? Math.ceil(totalPages.value / pagesPerPart.value) : rows.value.length);
const partitionError = computed(() => {
    if (!fixedSplit.value) return '';
    if (!validPartSize.value) return '每份页数须为小于成品总页数的正整数。';
    return partCount.value > groupLimit ? `最多拆分为 ${groupLimit} 份 PDF，请增加每份页数。` : '';
});
const interleaveMode = computed(() => outputMode.value === 'interleave');
/** 交错与按成品页数模式已有独立的输出分界，提示用户先切换到按组整理。@author WangYunL 2026-12-19 */
const separatorSplitHint = computed(() => {
    if (interleaveMode.value) return '如需按空白隔页分组，请先退出正反面交错合并。';
    if (fixedSplit.value) return '如需按空白隔页分组，请先取消「按成品页数拆分」。';
    return '';
});
const separatorGroupLimit = computed(() => separatorSplitHint.value ? 0 : groupLimit - rows.value.length + 1);
const hasBlankPages = computed(() => rows.value.some(row => row.blank));
const hasSourceGroups = computed(() => rows.value.some(row => !row.blank));
const canInsertBlank = computed(() => !busy.value && !interleaveMode.value && rows.value.length < groupLimit && totalPages.value < pageLimit);
const hasContentsTitles = computed(() => rows.value.some(row => !row.blank || row.title));
const groupOutlineEnabled = computed(() => mergeOutput.value && groupBookmarks.value && hasContentsTitles.value);
const hasPrintedDirectory = computed(() => mergeOutput.value && printedContents.value && hasContentsTitles.value);
const duplexEnabled = computed(() => outputMode.value === 'merge' && duplexFront.value && hasSourceGroups.value);
const useContentsTitles = computed(() => mergeOutput.value && (groupBookmarks.value || printedContents.value));
const interleaveError = computed(() => {
    if (!interleaveMode.value) return '';
    if (rows.value.length !== 2 || hasBlankPages.value) return '交错合并需要且只使用两个 PDF 来源组。';
    if (checks.value.some(check => check.error)) return '';
    const gap = checks.value[0].count - checks.value[1].count;
    return !appendRemaining.value && (gap < 0 || gap > 1)
        ? '请调整页码，使两面的页数相等或正面仅多一页，也可以选择追加未配对页。' : '';
});
/** 只展开已校验且在页数额度内的范围，预览反序后的最初几个来源页。@author WangYunL */
const interleavePreview = computed(() => {
    const ready = interleaveMode.value && !interleaveError.value && rows.value.length === 2
        && totalPages.value <= pageLimit && checks.value.every(check => !check.error);
    if (!ready) return '';
    const [front, back] = checks.value.map(check => expandPdfPageRanges(check.ordered));
    if (reverseBack.value) back.reverse();
    const limit = 8;
    const pairs = [];
    for (let index = 0; index < Math.max(front.length, back.length) && pairs.length < limit; index++) {
        if (index < front.length) pairs.push(`正面 ${front[index]} 页`);
        if (index < back.length) pairs.push(`反面 ${back[index]} 页`);
    }
    const shown = pairs.slice(0, limit).join(' → ');
    return `预览顺序 · ${shown}${totalPages.value > limit ? ' → …' : ''}`;
});
const selectedGroupCounts = computed(() => rows.value.map((row, index) => ({
    blank: Boolean(row.blank),
    count: checks.value[index].count
})));
/** 未插目录时可预估补页；复制前和当前输出共用相同的物理页计数。@author WangYunL */
function countGroupLayout(groups) {
    let pages = 0;
    let padding = 0;
    const canPredictPadding = duplexEnabled.value && !hasPrintedDirectory.value;
    const starts = groups.map(group => {
        if (canPredictPadding && !group.blank && pages % 2 === 1) {
            pages++;
            padding++;
        }
        const first = pages + 1;
        pages += group.count;
        return first;
    });
    return { pages, padding, starts };
}
const selectionLayout = computed(() => interleaveMode.value
    ? { pages: totalPages.value, padding: 0, starts: interleaveError.value ? [] : [1, 2] }
    : countGroupLayout(selectedGroupCounts.value));
const outputStarts = computed(() => checks.value.some(check => check.error) || selectionLayout.value.pages > pageLimit
    ? [] : selectionLayout.value.starts);
const validNumberStart = computed(() => Number.isInteger(pageNumbers.start) && pageNumbers.start >= 1 && pageNumbers.start <= pageNumberStartLimit);
const validPaperMargin = computed(() => Number.isFinite(paperLayout.marginMm)
    && paperLayout.marginMm >= 0 && paperLayout.marginMm <= maximumPaperMargin);
const canGenerate = computed(() => !busy.value && !!name.value && rows.value.length > 0
    && (mergeOutput.value || fixedSplit.value || rows.value.length > 1)
    && !partitionError.value
    && !interleaveError.value
    && (!numberPages.value || validNumberStart.value)
    && (!uniformPaper.value || validPaperMargin.value)
    && !rows.value.some(row => row.snapshotStale)
    && selectionLayout.value.pages <= pageLimit && checks.value.every(check => !check.error));

/** 插入走同一输出清单，默认可与相邻实际来源保持相同纸张。@author WangYunL */
function insertBlank(index, preferred) {
    if (!canInsertBlank.value) return;
    const adjacent = preferred === 'PREVIOUS' ? hasSource(0, index) : hasSource(index, rows.value.length);
    const paper = preferred && adjacent ? preferred : 'A4';
    rows.value.splice(index, 0, { key: ++nextRow, title: '', blank: { count: 1, paper, landscape: false } });
    downloadNotice.value = '';
    generationError.value = '';
}

function borrowedPaper(paper) {
    return paper === 'PREVIOUS' || paper === 'NEXT';
}

function hasSource(from, to) {
    return rows.value.slice(from, to).some(row => !row.blank);
}

function checkBlank(blank, index) {
    if (!Number.isInteger(blank.count) || blank.count < 1 || blank.count > pageLimit) {
        return { count: 0, error: `空白页数量须为 1 至 ${pageLimit} 的整数。` };
    }
    const missingBefore = blank.paper === 'PREVIOUS' && !hasSource(0, index);
    const missingAfter = blank.paper === 'NEXT' && !hasSource(index + 1, rows.value.length);
    return { count: blank.count, error: missingBefore || missingAfter ? '指定方向无来源 PDF，请调整顺序或选择固定纸张。' : '' };
}

function rowName(row) {
    return row.blank ? '空白页' : row.file.name;
}

function showSplit(row) {
    splitSize.value = 1;
    splitError.value = '';
    splitKey.value = row.key;
}

/** 在当前组选页次序中划分连续输出段，保留倒序、重复页和旋转。@author WangYunL */
function splitGroup(index) {
    const { count, ordered } = checks.value[index];
    const size = Number(splitSize.value);
    if (!Number.isInteger(size) || size < 1 || size >= count || count > pageLimit) return;
    if (rows.value.length - 1 + Math.ceil(count / size) > groupLimit) {
        splitError.value = `整理最多接受 ${groupLimit} 个页面组，请增加每份页数或移除其他组。`;
        return;
    }
    const parts = splitRanges(ordered, size);
    if (parts.some(range => range.length > pdfPageRangeLimit)) {
        splitError.value = '拆分后的页码范围过长，请减少每份页数。';
        return;
    }
    replaceGroup(index, parts.map(range => ({ range })));
}

/**
 * 保留来源、版本和旋转，将确认的各段放在当前组的原位置。
 * @param {number} index 待替换的零基页面组索引。
 * @param {Array<object>} parts 新组的页码及可选标题。
 * @returns {void} 单次更新清单，供撤销和重做恢复。
 * @author WangYunL 2026-12-19
 */
function replaceGroup(index, parts) {
    const source = rows.value[index];
    rows.value.splice(index, 1, ...parts.map(({ range, title = source.title }) => ({ ...source, key: ++nextRow, range, title })));
    splitKey.value = null;
    downloadNotice.value = '';
    generationError.value = '';
}

/** 每段切片沿用输入方向和间隔，相邻原始段可以包含重复页。@author WangYunL */
function splitRanges(ordered, size) {
    const parts = [];
    let tokens = [];
    let space = size;
    for (const { start, end, interval } of ordered) {
        const step = start <= end ? interval : -interval;
        let first = start;
        let remaining = Math.abs(end - start) / interval + 1;
        while (remaining) {
            const length = Math.min(space, remaining);
            const last = first + step * (length - 1);
            tokens.push(formatPdfPageSegment(first, last, interval));
            first = last + step;
            remaining -= length;
            space -= length;
            if (space === 0) {
                parts.push(tokens.join(','));
                tokens = [];
                space = size;
            }
        }
    }
    if (tokens.length) parts.push(tokens.join(','));
    return parts;
}

function requireSaved(file) {
    if (props.pending.includes(file.id)) throw new Error('文件正在保存，请等待后再加入或整理。');
}

function sourceTimeChanged(file) {
    const listed = sourcesById.value.get(file.id);
    return listed && listed.updatedAt !== file.updatedAt;
}

function readSource(file, signal) {
    requireSaved(file);
    return request(`${endpoint}/sources/${encode(file.id)}`, { signal });
}

async function add(file) {
    const meta = await readSource(file);
    rows.value.push({ file, key: ++nextRow, ...meta, range: meta.pageCount === 1 ? '1' : `1-${meta.pageCount}`, rotation: 0 });
}

function withSource(row, file, meta) {
    return { ...row, file, revision: meta.revision, pageCount: meta.pageCount,
        chapters: meta.chapters, outlineNotice: meta.outlineNotice, snapshotStale: false };
}

/** 导出方案不取 PDF 内容，也不向服务器提交生成请求。@author WangYunL */
function exportPlan() {
    if (busy.value || !rows.value.length) return;
    const settings = Object.fromEntries(Object.entries(planSettings).map(([key, state]) => [key, state.value]));
    const text = serializePdfAssemblyPlan(rows.value, { ...settings, paperLayout, pageNumbers });
    const filename = (name.value.replace(/[\\/:*?"<>|\p{Cc}]/gu, '_').trim() || 'PDF页面整理') + '-整理方案.json';
    saveDownload(new Blob([text], { type: 'application/json;charset=utf-8' }), filename);
}

/** 方案先核对来源并暂存，用户确认前不改动当前清单。@author WangYunL */
async function importPlan(event) {
    const [file] = event.target.files;
    event.target.value = '';
    if (!file || busy.value) return;
    const current = new AbortController();
    planTransfer = current;
    planReading.value = true;
    generationError.value = '';
    try {
        if (file.size > pdfPlanFileLimit) throw new Error('PDF 整理方案大小不能超过 128 KB。');
        const plan = readPdfAssemblyPlan(await file.text());
        current.signal.throwIfAborted();
        const listed = await request(`${endpoint}/sources`, { signal: current.signal });
        current.signal.throwIfAborted();
        const available = new Set(listed.map(source => source.id));
        const missing = new Map();
        for (const group of plan.groups) {
            if (!group.blank && !available.has(group.id)) missing.set(group.id, group);
        }
        if (missing.size) {
            importMapping.value = { plan, listed, missing: [...missing.values()] };
            sourceMappings.value = {};
            planMappingError.value = '';
            showImportedPlan.value = true;
        } else {
            await stagePlan(plan, listed, new Map(), current.signal);
        }
    } catch (failure) {
        if (!current.signal.aborted) generationError.value = message(failure, '暂时无法导入 PDF 整理方案。');
    } finally {
        if (planTransfer === current) {
            planTransfer = null;
            planReading.value = false;
        }
    }
}

/** 替代文件必须由用户逐份选定；已有来源沿用方案摘要的校验规则。@author WangYunL */
async function stagePlan(plan, listed, replacements, signal) {
    const available = new Map(listed.map(source => [source.id, source]));
    const ids = new Set(plan.groups.filter(group => !group.blank).map(group => replacements.get(group.id) ?? group.id));
    const metadata = new Map();
    for (const id of ids) {
        const source = available.get(id);
        if (!source) throw new Error('有来源 PDF 不在当前可用文件库中。');
        metadata.set(id, await readSource(source, signal));
    }
    signal.throwIfAborted();
    let replaced = 0;
    let invalidReplacement = 0;
    const restored = plan.groups.map(group => {
        if (group.blank) return group;
        const replacement = replacements.get(group.id);
        const id = replacement ?? group.id;
        const meta = metadata.get(id);
        const source = available.get(id);
        if (replacement) {
            replaced++;
            if (readPdfPageRanges(group.range, meta.pageCount, true).error) invalidReplacement++;
        }
        if (replacement || group.revision === meta.revision) return withSource(group, source, meta);
        return { ...group, file: source, snapshotStale: true };
    });
    importedPlan.value = { rows: restored, settings: plan.settings, listed, replaced, invalidReplacement,
        stale: restored.filter(row => row.snapshotStale).length };
    importMapping.value = null;
    showImportedPlan.value = true;
}

/** 选择后先核对候选，清单只在最后一次确认时替换。@author WangYunL */
async function checkMappedPlan() {
    if (!canCheckMappings.value) return;
    const { missing, plan, listed } = importMapping.value;
    const replacements = new Map(missing.map(source => [source.id, sourceMappings.value[source.id]]));
    const current = new AbortController();
    planTransfer = current;
    planMappingError.value = '';
    planReading.value = true;
    try {
        await stagePlan(plan, listed, replacements, current.signal);
    } catch (failure) {
        if (!current.signal.aborted) planMappingError.value = message(failure, '无法核对替代来源，请重新选择。');
    } finally {
        if (planTransfer === current) {
            planTransfer = null;
            planReading.value = false;
        }
    }
}

function discardPlan() {
    importedPlan.value = null;
    importMapping.value = null;
    sourceMappings.value = {};
    planMappingError.value = '';
}

/** 应用是用户显式动作，成套恢复后重新开始该会话的组历史。@author WangYunL */
function applyImportedPlan() {
    if (busy.value || !importedPlan.value) return;
    const plan = importedPlan.value;
    rows.value = plan.rows.map(row => ({ ...row, key: ++nextRow }));
    sources.value = plan.listed;
    for (const [key, state] of Object.entries(planSettings)) state.value = plan.settings[key];
    Object.assign(paperLayout, plan.settings.paperLayout);
    Object.assign(pageNumbers, plan.settings.pageNumbers);
    groupHistory.reset();
    result.value = null;
    groupNotice.value = '已应用 PDF 整理方案。';
    showImportedPlan.value = false;
}

/** 只更新打开选择器时对应的组，保留选页、旋转、标题和组顺序。@author WangYunL */
function replaceSource(target, { file, meta }) {
    if (busy.value || props.pending.includes(file.id) || props.pending.includes(target.id)) return false;
    const index = rows.value.findIndex(row => row.key === target.key && row.file?.id === target.id
        && row.revision === target.revision && row.range === target.range);
    if (index < 0) return false;
    rows.value[index] = withSource(rows.value[index], file, meta);
    const listed = sources.value.findIndex(existing => existing.id === file.id);
    if (listed < 0) sources.value.unshift(file);
    else sources.value[listed] = file;
    generationError.value = '';
    downloadNotice.value = '';
    groupNotice.value = '已更换第 ' + (index + 1) + ' 组来源。';
    return true;
}

/** 同一来源的各组一次更新摘要及目录，保留原有选页、旋转和相对位置。@author WangYunL */
async function refreshSource(file) {
    if (busy.value || props.pending.includes(file.id)) return;
    const current = new AbortController();
    sourceTransfer = current;
    refreshingSource.value = file.id;
    generationError.value = '';
    groupNotice.value = '';
    downloadNotice.value = '';
    try {
        const [listed, meta] = await Promise.all([
            request(`${endpoint}/sources`, { signal: current.signal }),
            readSource(file, current.signal)
        ]);
        if (current.signal.aborted) return;
        requireSaved(file);
        const latest = listed.find(item => item.id === file.id);
        if (!latest) throw new Error('此 PDF 已不在可用来源中。');
        let invalidRanges = 0;
        let updated = 0;
        rows.value = rows.value.map(row => {
            if (row.file?.id !== file.id) return row;
            updated++;
            if (readPdfPageRanges(row.range, meta.pageCount, true).error) invalidRanges++;
            return withSource(row, latest, meta);
        });
        sources.value = listed;
        groupNotice.value = '已重新读取 ' + updated + ' 个页面组 · 当前来源共 ' + meta.pageCount + ' 页。'
            + (invalidRanges ? ' 请核对 ' + invalidRanges + ' 组页码范围。' : '');
    } catch (failure) {
        if (!current.signal.aborted) generationError.value = message(failure, '无法重新读取此来源，页面组仍保留原版本。');
    } finally {
        if (sourceTransfer === current) {
            sourceTransfer = null;
            refreshingSource.value = '';
        }
    }
}

async function addSelection() {
    const file = sources.value.find(item => item.id === sourceId.value);
    if (!file || busy.value || rows.value.length >= groupLimit) return;
    adding.value = true;
    sourceMessage.value = '';
    try {
        await add(file);
        sourceId.value = '';
    } catch (failure) {
        sourceMessage.value = message(failure, '无法读取此 PDF。');
    } finally {
        adding.value = false;
    }
}

async function load(preselected = []) {
    if (busy.value) return;
    loading.value = true;
    sourceMessage.value = '';
    try {
        sources.value = await request(`${endpoint}/sources`);
        const byId = new Map(sources.value.map(file => [file.id, file]));
        const alerts = [];
        for (const id of [...new Set(preselected)]) {
            if (rows.value.length >= groupLimit) break;
            const file = byId.get(id);
            if (!file || rows.value.some(row => row.file?.id === id)) continue;
            try {
                await add(file);
            } catch (failure) {
                alerts.push(`${file.name} · ${message(failure, '无法读取此 PDF。')}`);
            }
        }
        sourceMessage.value = alerts.join('；');
    } catch (failure) {
        sourceMessage.value = message(failure, '无法读取来源 PDF。');
    } finally {
        loading.value = false;
        groupHistory.record();
    }
}

/** 同一个页码、标题或数量输入框中的连续输入只记为一次编辑。@author WangYunL */
function beginGroupEdit(event) {
    const input = event.target;
    if (input.matches('input[type="number"], input[type="text"], input:not([type])')) groupHistory.setField(input);
}

function endGroupEdit(event) {
    if (event.target.matches('input[type="number"], input[type="text"], input:not([type])')) groupHistory.setField(null);
}

/** 恢复页面组后清除旧操作反馈和临时拆分状态，输出选项仍由当前页面控制。@author WangYunL */
function restoreGroupHistory(action) {
    if (busy.value || !groupHistory[action]()) return;
    clearGroupDrag();
    splitKey.value = null;
    splitError.value = '';
    generationError.value = '';
    downloadNotice.value = '';
    groupNotice.value = action === 'undo' ? '已撤销页面组更改。' : '已重做页面组更改。';
}

function move(index, displacement) {
    const next = index + displacement;
    if (next < 0 || next >= rows.value.length || busy.value) return;
    const [row] = rows.value.splice(index, 1);
    rows.value.splice(next, 0, row);
    groupNotice.value = '已将页面组移到第 ' + (next + 1) + ' 位。';
    generationError.value = '';
    downloadNotice.value = '';
}

/** 键盘挪动后焦点继续跟随同一把手，可连续调整。@author WangYunL */
async function moveFromHandle(index, displacement, event) {
    const handle = event.currentTarget;
    move(index, displacement);
    await nextTick();
    handle.focus({ preventScroll: true });
}

function startGroupDrag(key, event) {
    if (busy.value || !event.dataTransfer) {
        event.preventDefault();
        return;
    }
    clearGroupDrag();
    draggedGroup.value = key;
    event.dataTransfer.effectAllowed = 'move';
    event.dataTransfer.setData('text/plain', String(key));
}

function dropsAfter(event) {
    const rect = event.currentTarget.getBoundingClientRect();
    return event.clientY >= rect.top + rect.height / 2;
}

function overGroup(key, event) {
    if (draggedGroup.value === null || busy.value) return;
    event.preventDefault();
    if (event.dataTransfer) event.dataTransfer.dropEffect = 'move';
    const after = dropsAfter(event);
    if (dropTarget.value?.key !== key || dropTarget.value.after !== after) dropTarget.value = { key, after };
}

/** 计算移除旧位置后的插入下标，保证下移或放到最后一组后均正确。@author WangYunL */
function dropGroup(key, event) {
    if (draggedGroup.value === null || busy.value) return;
    event.preventDefault();
    const source = rows.value.findIndex(row => row.key === draggedGroup.value);
    const target = rows.value.findIndex(row => row.key === key);
    const boundary = target + Number(dropsAfter(event));
    clearGroupDrag();
    if (source < 0 || target < 0) return;
    const destination = boundary > source ? boundary - 1 : boundary;
    move(source, destination - source);
}

function leaveGroups(event) {
    if (!event.currentTarget.contains(event.relatedTarget)) dropTarget.value = null;
}

function clearGroupDrag() {
    draggedGroup.value = null;
    dropTarget.value = null;
}

function canCopyGroup(index) {
    const row = rows.value[index];
    const checked = checks.value[index];
    if (busy.value || interleaveMode.value || rows.value.length >= groupLimit || !checked.count || checked.error
        || (!row.blank && props.pending.includes(row.file.id))) return false;
    const groups = [...selectedGroupCounts.value];
    groups.splice(index + 1, 0, groups[index]);
    return countGroupLayout(groups).pages <= pageLimit;
}

/** 新组沿用来源和选页，空白纸张配置独立编辑。@author WangYunL */
function copyGroup(index) {
    if (!canCopyGroup(index)) return;
    const source = rows.value[index];
    const copy = { ...source, key: ++nextRow };
    if (source.blank) copy.blank = { ...source.blank };
    rows.value.splice(index + 1, 0, copy);
    groupNotice.value = '已复制到第 ' + (index + 2) + ' 组。';
    generationError.value = '';
    downloadNotice.value = '';
}

function canReverseGroup(index) {
    const row = rows.value[index];
    const checked = checks.value[index];
    return !busy.value && !row.blank && !props.pending.includes(row.file.id) && !checked.error && checked.count > 1;
}

/** 页段顺序和每个页段方向同时反转，保留重复页与间隔。@author WangYunL */
function reverseGroup(index) {
    if (!canReverseGroup(index)) return;
    rows.value[index].range = [...checks.value[index].ordered].reverse()
        .map(({ start, end, interval }) => formatPdfPageSegment(end, start, interval)).join(',');
    groupNotice.value = '已倒序第 ' + (index + 1) + ' 组。';
    generationError.value = '';
    downloadNotice.value = '';
}

/** 一次调整所有来源组的相对角度，沿用同一条页面组撤销记录。@author WangYunL */
function rotateSourceGroups(angle) {
    if (busy.value || !hasSourceGroups.value) return;
    groupHistory.setField(null);
    const sources = rows.value.filter(row => !row.blank);
    for (const row of sources) {
        row.rotation = angle ? (row.rotation + angle) % 360 : 0;
    }
    groupHistory.record();
    generationError.value = '';
    downloadNotice.value = '';
    groupNotice.value = angle ? `已调整 ${sources.length} 个来源组的旋转角度。` : '已清除所有来源组的整理旋转。';
}

/** 章节范围继续写入原有页码框，用户可在生成前调整。@author WangYunL */
function selectChapter(row, event) {
    const select = event.target;
    if (!select.value) return;
    const chapter = row.chapters[Number(select.value)];
    row.range = chapter.first === chapter.last ? String(chapter.first) : `${chapter.first}-${chapter.last}`;
    select.value = '';
}

/** 选择器可用额度扣除其他组，整个整理任务继续共用原页数上限。@author WangYunL */
function availablePages(index) {
    return Math.max(0, pageLimit - (totalPages.value - checks.value[index].count));
}

/**
 * 按当前组的可用页数打开缩略图选页。
 * @param {object} row 普通 PDF 来源组。
 * @param {number} index 当前组下标。
 * @returns {void} 显示选页面板。
 * @author WangYunL 2026-12-19
 */
function showPagePicker(row, index) {
    void pagePicker.value.show(row, checks.value[index], availablePages(index));
}

/**
 * 核对快照、页码与剩余额度后，将隔页之间的非空段写回原组位置。
 * @param {object} source 打开缩略图时的来源及选页快照。
 * @param {string[]} ranges 按待输出页序生成的分段范围。
 * @returns {string} 校验失败时的提示，成功返回空字符串。
 * @author WangYunL 2026-12-19
 */
function applySeparatorGroups(source, ranges) {
    if (busy.value || separatorSplitHint.value) return separatorSplitHint.value || '请等待当前操作完成。';
    const index = rows.value.findIndex(row => row.key === source.key && row.file?.id === source.file.id
        && row.revision === source.revision && row.range === source.range && row.rotation === source.rotation);
    if (index < 0 || rows.value[index].snapshotStale || props.pending.includes(source.file.id)) {
        return '来源或页码已经变化，请重新读取来源后再分组。';
    }
    if (ranges.length < 2 || ranges.length > separatorGroupLimit.value) return '分组数量已超出可用范围，请重新核对。';
    const parts = ranges.map(range => readPdfPageRanges(range, source.pageCount, true));
    if (parts.some((part, position) => part.error || !part.count || ranges[position].length > pdfPageRangeLimit)) {
        return '隔页分组中存在无效或过长的页码范围，请重新选页。';
    }
    const projected = selectedGroupCounts.value.slice();
    projected.splice(index, 1, ...parts.map(part => ({ count: part.count, blank: false })));
    if (countGroupLayout(projected).pages > pageLimit) return '分组后超过本次整理的页数上限，请减少选页。';
    const pages = parts.reduce((total, part) => total + part.count, 0);
    replaceGroup(index, ranges.map(range => ({ range })));
    groupNotice.value = `已按空白隔页分为 ${ranges.length} 组，共保留 ${pages} 页。`
        + (mergeOutput.value ? '选择「拆分为多个 PDF」可按组下载 ZIP。' : '可按页面组下载 ZIP。');
    return '';
}

function showChapterSplit(row, index) {
    chapterSplit.value.show(row, checks.value[index], availablePages(index), groupLimit - rows.value.length + 1);
}

/** 对话框以原清单的版本和范围为依据，只替换仍与预览一致的组。@author WangYunL */
function applyChapterGroups({ source, groups }) {
    const index = rows.value.findIndex(row => row.key === source.key && row.revision === source.revision && row.range === source.range);
    if (index >= 0 && rows.value.length - 1 + groups.length <= groupLimit && checks.value[index].count <= availablePages(index)) {
        replaceGroup(index, groups);
    }
}

/** 只将已应用的同一来源版本选页写回原有文本范围字段。@author WangYunL */
function applyVisualPages({ key, revision, range }) {
    const row = rows.value.find(item => item.key === key && item.revision === revision);
    if (row) {
        row.range = range;
        generationError.value = '';
        downloadNotice.value = '';
    }
}

/** 合并预览、下载和保存提交同一套排版选项，只有保存才刷新文件库。@author WangYunL */
async function generate(destination = 'library') {
    if (!canGenerate.value) return;
    savingTo.value = destination;
    generationError.value = '';
    groupNotice.value = '';
    downloadNotice.value = '';
    const split = outputMode.value === 'split';
    const controller = new AbortController();
    transfer = controller;
    try {
        const useGroupTitles = (split && !fixedSplit.value) || useContentsTitles.value;
        const groups = rows.value.map(({ blank, file, revision, range, rotation, title }) => {
            const heading = useGroupTitles && title ? title : undefined;
            if (blank) {
                const { count, paper, landscape } = blank;
                return { blank: { count, paper, landscape: borrowedPaper(paper) ? undefined : landscape }, title: heading };
            }
            requireSaved(file);
            return { id: file.id, revision, range, rotation, title: heading };
        });
        const json = { name: name.value, groups, preserveNavigation: preserveNavigation.value };
        if (groupOutlineEnabled.value) json.groupBookmarks = true;
        if (hasPrintedDirectory.value) json.printedContents = true;
        if (duplexEnabled.value) json.duplexFront = true;
        if (interleaveMode.value) json.interleave = { reverseBack: reverseBack.value, appendRemaining: appendRemaining.value };
        if (uniformPaper.value) json.uniformPaper = { ...paperLayout };
        if (numberPages.value) json.pageNumbers = { ...pageNumbers, continuous: split && pageNumbers.continuous };
        if (split) {
            if (fixedSplit.value) json.pagesPerPart = pagesPerPart.value;
            const files = partCount.value;
            await downloadAttachment(`${endpoint}/split`, '拆分后的页面.zip', controller.signal, { method: 'POST', json });
            if (!controller.signal.aborted) downloadNotice.value = `已开始下载 · ${files} 份 PDF，共 ${totalPages.value} 页`;
            return;
        }
        if (destination === 'download') {
            await downloadAttachment(`${endpoint}/download`, '整理后的页面.pdf', controller.signal, { method: 'POST', json });
            if (!controller.signal.aborted) downloadNotice.value = '已开始下载合并 PDF。';
            return;
        }
        if (destination === 'preview') {
            const { blob, headers } = await request(`${endpoint}/download`, {
                method: 'POST', json, binary: true, includeHeaders: true, signal: controller.signal
            });
            if (!controller.signal.aborted) assemblyPreview.value?.show(blob, attachmentName(headers, '整理后的页面.pdf'));
            return;
        }
        const file = await post(endpoint, { ...json, operationId });
        result.value = { ...file, pages: file.pageCount ?? selectionLayout.value.pages };
        if (!sources.value.some(source => source.id === file.id)) sources.value.unshift(file);
        emit('reload');
    } catch (failure) {
        if (!controller.signal.aborted) {
            const fallback = split ? '暂时无法下载 PDF 拆分结果。' : '暂时无法生成 PDF。';
            generationError.value = message(failure, fallback);
        }
    } finally {
        transfer = null;
        savingTo.value = '';
    }
}

function loadRouteFiles() {
    if (route.name === workspaceRouteNames.pdfPages) void load([].concat(route.query.files || []).filter(id => typeof id === 'string'));
}

onMounted(loadRouteFiles);
onBeforeUnmount(() => {
    transfer?.abort();
    sourceTransfer?.abort();
    planTransfer?.abort();
});
onDeactivated(() => {
    clearGroupDrag();
    planTransfer?.abort();
    showImportedPlan.value = false;
    if (savingTo.value === 'preview') transfer?.abort();
});
watch(() => route.query.files, loadRouteFiles);
watch(outputMode, () => {
    clearGroupDrag();
    generationError.value = '';
    groupNotice.value = '';
    downloadNotice.value = '';
    splitKey.value = null;
});
watch(splitByCount, () => { splitKey.value = null; });
</script>

<style scoped>
/* 面板按可用宽度排列，文件名和状态在窄视口保持可读。@author WangYunL */
.page-workspace__grid { display: grid; gap: 16px; grid-template-columns: minmax(230px, 1fr) minmax(0, 2.6fr); align-items: start; }
.page-card h2 { font-size: 16px; margin: 0; }
.source-form { display: grid; justify-items: stretch; gap: 9px; margin-top: 14px; }
.source-form :deep(.el-select) { width: 100%; }
.page-group__head, .page-actions, .page-save, .page-result { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.page-plan-source { display: grid; gap: 4px; overflow-wrap: anywhere; }
.page-group__file { display: flex; min-width: 0; align-items: flex-start; gap: 8px; }
.page-group__drag { flex: none; min-width: 28px; min-height: 30px; padding: 0 4px; border: 1px solid var(--office-line); border-radius: 5px; background: var(--office-surface); color: var(--office-ink); cursor: grab; }
.page-group__drag:disabled { cursor: default; }
.page-group__drag:active { cursor: grabbing; }
.page-group__drag:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
.page-group--moving { opacity: .65; }
.page-group--drop-before { box-shadow: 0 -3px var(--el-color-primary); }
.page-group--drop-after { box-shadow: 0 3px var(--el-color-primary); }
.page-group__head, .page-result { justify-content: space-between; }
.page-muted { color: var(--office-muted); font-size: 13px; }
.page-empty { margin: 16px 0 0; padding: 26px 12px; border: 1px dashed var(--office-line); border-radius: 8px; color: var(--office-muted); text-align: center; }
.page-groups { padding-left: 26px; margin: 12px 0 20px; }
.page-group { padding: 12px 0 12px 4px; border-block-start: 1px solid var(--office-line); }
.page-group::marker { color: var(--office-muted); }
.page-file { display: grid; min-width: 0; gap: 3px; overflow-wrap: anywhere; }
.page-actions :deep(.el-button) { margin: 0; }
.page-controls { display: flex; align-items: end; flex-wrap: wrap; gap: 8px 12px; margin-top: 10px; }
.page-controls label, .page-save__name, .page-group-split label, .page-part-name { display: grid; gap: 4px; min-width: 0; font-size: 13px; }
.page-controls input, .page-controls select, .page-save__name input, .page-group-split input, .page-part-name input {
    min-width: 0; min-height: 32px; padding: 4px 8px; border: 1px solid var(--office-line); border-radius: 6px;
    background: var(--office-surface); color: var(--office-ink);
}
.page-controls input:focus, .page-controls select:focus, .page-save input:focus { outline: 2px solid var(--el-color-primary); outline-offset: 1px; }
.page-controls input { width: min(190px, 100%); }
.page-chapter { width: min(270px, 100%); }
.page-chapter select { max-width: 100%; }
.page-save { align-items: end; }
.page-save__name { flex: 1 1 200px; max-width: 420px; }
.page-output-mode { min-width: 0; margin: 12px 0 0; padding: 0; border: 0; }
.page-output-mode legend { margin-bottom: 5px; font-size: 13px; }
.page-output-mode label { display: inline-flex; align-items: center; gap: 4px; margin: 0 12px 4px 0; font-size: 13px; }
.page-output-mode .page-outline-switch { display: flex; width: fit-content; }
.page-partition { margin: 4px 0 6px; }
.page-partition input[type='number'] { width: 70px; }
.page-partition p { margin: 2px 0; }
.page-duplex-note { margin: 3px 0 6px; }
.page-interleave { margin: 8px 0 0; }
.page-group-split { display: flex; align-items: end; flex-wrap: wrap; gap: 8px; margin-top: 10px; }
.page-group-split input { width: 112px; }
.page-group-split p { flex-basis: 100%; margin: 0; }
.page-part-name { width: min(360px, 100%); margin-top: 8px; }
.page-numbering { min-width: 0; margin: 0 0 14px; padding: 8px 12px 9px; border: 1px solid var(--office-line); border-radius: 8px; }
.page-numbering legend { padding: 0 4px; font-size: 13px; font-weight: 600; }
.page-numbering__switch, .page-numbering__choices label { display: inline-flex; align-items: center; gap: 5px; font-size: 13px; }
.page-numbering__choices { display: flex; flex-wrap: wrap; gap: 8px 16px; margin-top: 10px; }
.page-numbering input[type="number"] { width: 105px; }
.page-numbering p { margin: 6px 0 0; }
.page-result { margin-top: 14px; padding: 12px 14px; border: 1px solid var(--office-line); border-radius: 8px; }
.page-result span { color: var(--office-success); font-size: 13px; }
.page-navigation { display: flex; align-items: center; gap: 6px; margin-top: 10px; color: var(--office-ink); font-size: 13px; }
.source-name { display: block; overflow-wrap: anywhere; }
:global(.pdf-page-source-options .el-select-dropdown__item) { height: auto; white-space: normal; padding-block: 6px; line-height: 1.45; }
@container workspace-page (max-width: 720px) { .page-workspace__grid { grid-template-columns: minmax(0, 1fr); } }
</style>
