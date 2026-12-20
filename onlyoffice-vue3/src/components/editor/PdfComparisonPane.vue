<template>
    <section id="editor-page" class="editor-page pdf-compare" :class="{ 'pdf-compare--fullscreen': fullscreen }" aria-labelledby="pdf-compare-title">
        <header class="editor-toolbar pdf-compare__toolbar">
            <button type="button" class="button button--quiet" @click="emit('closed', { follow: false })">
                {{ comparison.fromHistory ? '返回版本记录' : '返回列表' }}
            </button>
            <h1 id="pdf-compare-title" ref="heading" tabindex="-1">{{ headingText }}</h1>
            <button v-if="fullscreenSupported" type="button" class="button button--quiet"
                :disabled="fullscreenBusy || anotherFullscreen" @click="toggleFullscreen">{{ fullscreen ? '退出全屏' : '全屏对照' }}</button>
            <p v-if="fullscreenError" class="pdf-compare__error pdf-compare__fullscreen-error" role="alert">{{ fullscreenError }}</p>
            <template v-if="pairs.length">
                <button type="button" class="button button--quiet" @click="swapComparisonSides">交换原稿和新版</button>
                <button v-if="presentation && (showSettings.left || showSettings.right)" type="button" class="button button--quiet"
                    @click="openShowSettings">放映设置</button>
                <button v-if="presentation && (slideSections.left?.length || slideSections.right?.length)" type="button"
                    class="button button--quiet" @click="openSlideSections">章节对照</button>
                <button type="button" class="button button--quiet" :aria-expanded="showPages && !showOutline" @click="togglePageList">
                    {{ presentation ? '幻灯片对照' : '页对照' }}（{{ pairs.length }}）
                </button>
                <button v-if="outlineSides.length" type="button" class="button button--quiet" :aria-expanded="showOutline"
                    :aria-controls="outlineId" @click="toggleOutline">PDF 目录</button>
                <!-- 比较检查菜单在窄窗口可内部滚动，图标对应检查对象。@author WangYunL -->
                <ElDropdown v-if="outlineSides.length === 2" trigger="click" max-height="min(55dvh, 400px)" @command="openPdfInspection($event)">
                    <button type="button" class="button button--quiet">PDF 专项检查 <span aria-hidden="true">▾</span></button>
                    <template #dropdown>
                        <ElDropdownMenu>
                            <ElDropdownItem command="summary"><WorkspaceIcon name="review" />检查汇总</ElDropdownItem>
                            <ElDropdownItem command="outline" divided><WorkspaceIcon name="list" />比较目录</ElDropdownItem>
                            <ElDropdownItem command="links"><WorkspaceIcon name="link" />比较链接</ElDropdownItem>
                            <ElDropdownItem command="metadata"><WorkspaceIcon name="info" />比较文档属性</ElDropdownItem>
                            <ElDropdownItem command="initial-view"><WorkspaceIcon name="info" />比较打开方式</ElDropdownItem>
                            <ElDropdownItem command="print-preferences"><WorkspaceIcon name="info" />比较打印首选项</ElDropdownItem>
                            <ElDropdownItem command="attachments"><WorkspaceIcon name="attachment" />比较附件</ElDropdownItem>
                            <ElDropdownItem command="form"><WorkspaceIcon name="form" />比较表单字段</ElDropdownItem>
                            <ElDropdownItem command="comments"><WorkspaceIcon name="comment" />比较批注</ElDropdownItem>
                            <ElDropdownItem command="layout"><WorkspaceIcon name="layout" />比较页面版式</ElDropdownItem>
                            <ElDropdownItem command="order"><WorkspaceIcon name="pages" />检查页面顺序</ElDropdownItem>
                        </ElDropdownMenu>
                    </template>
                </ElDropdown>
                <label v-if="!presentation" class="pdf-compare__flag"><input v-model="changedOnly" type="checkbox" @change="applyFilter">只看变化页</label>
                <label class="pdf-compare__zoom">差异类型
                    <select v-model="pairFilter" :aria-label="presentation ? '筛选幻灯片' : '筛选页类型'" @change="applyFilter">
                        <option v-for="option in typeOptions" :key="option.kind" :value="option.kind">{{ option.label }}（{{ option.count }}）</option>
                    </select>
                </label>
                <div class="pdf-compare__nav" role="group" :aria-label="presentation ? '切换幻灯片对照' : '切换 PDF 对照页'">
                    <button type="button" class="button button--quiet" :disabled="manualPair || selectedIndex <= 0" @click="step(-1)">上一组</button>
                    <span role="status">{{ position }}</span>
                    <button type="button" class="button button--quiet" :disabled="manualPair || selectedIndex < 0 || selectedIndex >= filtered.length - 1" @click="step(1)">下一组</button>
                </div>
                <button type="button" class="button button--quiet" :disabled="!selectedPair" :aria-expanded="shortcutsOpen"
                    :aria-controls="shortcutsId" @click="shortcutsOpen = !shortcutsOpen">快捷键</button>
                <div class="pdf-compare__nav" role="group" aria-label="对照浏览历史">
                    <button v-if="resumePair && (selectedId !== resumePair.id || manualPair)" type="button" class="button button--quiet"
                        :title="resumeTitle" @click="resumeComparison">继续上次阅读</button>
                    <button type="button" class="button button--quiet" :disabled="visitIndex <= 0" @click="restoreVisit(-1)">返回上一浏览组</button>
                    <button type="button" class="button button--quiet" :disabled="visitIndex >= visits.length - 1"
                        @click="restoreVisit(1)">前进到下一浏览组</button>
                </div>
                <span v-if="resumeError" class="pdf-compare__error" role="status">{{ resumeError }}</span>
                <button ref="jumpToggle" type="button" class="button button--quiet" :aria-expanded="jumpOpen"
                    :aria-controls="jumpId" @click="toggleJump">{{ presentation ? '跳到幻灯片' : '跳到页码' }}</button>
                <label v-if="sheetTargets.length" class="pdf-compare__zoom pdf-compare__sheet-jump">工作表
                    <select aria-label="跳到 Excel 工作表" @change="jumpToSheet">
                        <option value="">选择工作表</option>
                        <option v-for="(sheet, index) in sheetTargets" :key="sheet.name" :value="index"
                            :disabled="!sheet.target">{{ sheet.label }}</option>
                    </select>
                </label>
                <button ref="manualToggle" type="button" class="button button--quiet" :aria-expanded="manualOpen"
                    :aria-controls="manualId" @click="toggleManual">手动配页</button>
                <button ref="rangeToggle" type="button" class="button button--quiet" :aria-expanded="rangeOpen"
                    :aria-controls="rangeId" @click="toggleRange">比较页段</button>
                <button v-if="manualPair" type="button" class="button button--quiet" @click="clearManual">返回自动配对</button>
                <button ref="searchToggle" type="button" class="button button--quiet" :aria-expanded="searchOpen"
                    :aria-controls="searchId" @click="toggleSearch">查找文字<span v-if="appliedSearch">（{{ filtered.length }} 组）</span></button>
                <button type="button" class="button button--quiet" :disabled="!selectedPair" :aria-expanded="showTextDiff"
                    :aria-controls="textDiffId" @click="showTextDiff = !showTextDiff">文字差异</button>
                <label class="pdf-compare__zoom">画面显示
                    <select v-model="pictureMode" aria-label="画面显示">
                        <option value="highlight">突出画面差异</option>
                        <option value="original">原始画面</option>
                        <option value="mask">仅看画面差异</option>
                    </select>
                </label>
                <label class="pdf-compare__zoom">高亮灵敏度
                    <select v-model.number="tolerance" aria-label="高亮灵敏度" :disabled="drawing || !canOverlay">
                        <option v-for="option in pdfComparisonToleranceOptions" :key="option.value" :value="option.value">{{ option.label }}</option>
                    </select>
                </label>
                <label class="pdf-compare__zoom">高亮范围
                    <select v-model="bodyOnly" aria-label="高亮范围" :disabled="drawing || !canOverlay"
                        title="仅正文：不标记两侧页首、页尾各 7.5% 的画面变化">
                        <option :value="false">整页</option><option :value="true">仅正文</option>
                    </select>
                </label>
                <div v-if="regions.length" class="pdf-compare__nav pdf-compare__region-tools" role="group" aria-label="画面差异定位">
                    <button type="button" class="button button--quiet" :disabled="regionIndex <= 0" @click="locateRegion(-1)">上一区域</button>
                    <span role="status">{{ regionIndex < 0 ? `${regions.length} 处画面区域` : `区域 ${regionIndex + 1} / ${regions.length}` }}</span>
                    <button type="button" class="button button--quiet" :disabled="regionIndex >= regions.length - 1"
                        @click="locateRegion(1)">下一区域</button>
                    <button type="button" class="button button--quiet" @click="showRegionMap">区域总览</button>
                    <button type="button" class="button button--quiet" :disabled="regionIndex < 0 || regionImageBusy"
                        @click="downloadRegionImage">{{ regionImageBusy ? '正在生成区域图…' : '下载区域 PNG' }}</button>
                </div>
                <span v-if="regionImageError" class="pdf-compare__error" role="alert">{{ regionImageError }}</span>
                <label class="pdf-compare__zoom">阅读布局
                    <select :value="canOverlay ? readingLayout : 'side-by-side'" aria-label="对照阅读布局" :disabled="!canOverlay"
                        @change="readingLayout = $event.target.value">
                        <option value="side-by-side">左右并排</option>
                        <option value="overlay">叠加对照</option>
                        <option value="blend">透明叠加</option>
                        <option value="alternate">原稿／新版切换</option>
                    </select>
                </label>
                <span v-if="selectedPair && !canOverlay && readingLayout !== 'side-by-side'" class="pdf-compare__layout-note" role="status">
                    当前组缺少一侧，有对应页时恢复原布局
                </span>
                <label v-if="wipe" class="pdf-compare__wipe">
                    分界位置
                    <input v-model.number="divider" type="range" min="0" max="100" aria-label="叠加分界位置"
                        :aria-valuetext="`原稿 ${divider}%，新版 ${100 - divider}%`">
                    <span>{{ divider }}%</span>
                </label>
                <div v-if="alternate" class="pdf-compare__wipe" role="group" aria-label="显示版本">
                    <button type="button" class="button button--quiet" :aria-pressed="visibleVersion === 'left'"
                        @click="visibleVersion = 'left'">原稿</button>
                    <button type="button" class="button button--quiet" :aria-pressed="visibleVersion === 'right'"
                        @click="visibleVersion = 'right'">新版</button>
                </div>
                <label v-if="blend" class="pdf-compare__wipe">
                    新版不透明度
                    <input v-model.number="blendOpacity" type="range" min="0" max="100" aria-label="新版不透明度"
                        :aria-valuetext="`${blendOpacity}%`">
                    <span>{{ blendOpacity }}%</span>
                </label>
                <label class="pdf-compare__zoom">缩放
                    <select v-model.number="zoom" aria-label="PDF 对照缩放">
                        <option :value="100">适应宽度</option>
                        <option value="page">适应整页</option>
                        <option :value="125">放大至 125%</option>
                        <option :value="150">放大至 150%</option>
                        <option :value="200">放大至 200%</option>
                    </select>
                </label>
                <label v-if="canOverlay && !overlay" class="pdf-compare__flag">
                    <input v-model="linkedHorizontal" type="checkbox" @change="alignHorizontal">横向联动
                </label>
                <button type="button" class="button button--quiet" :aria-pressed="handPan" :disabled="!selectedPair"
                    @click="handPan = !handPan">手形拖动</button>
                <button v-if="presentation" type="button" class="button button--quiet" :disabled="!selectedPair || Boolean(manualPair)"
                    :aria-expanded="displayNotes" aria-controls="presentation-note-panel" @click="showNotes = !displayNotes">演讲者备注</button>
                <button v-if="supportsLinks" type="button" class="button button--quiet" :disabled="!selectedPair || Boolean(manualPair)"
                    :aria-expanded="displayLinks" aria-controls="presentation-link-panel" @click="showLinks = !displayLinks">幻灯片链接</button>
                <button type="button" class="button button--primary" :disabled="drawing" @click="exportDialog.show()">导出对照</button>
                <button type="button" class="button button--quiet" :disabled="!selectedPair" @click="showPageLink">页对链接</button>
                <div :id="shortcutsId" v-show="shortcutsOpen" class="pdf-compare__jump">
                    <button type="button" class="button button--quiet" :disabled="!selectedPair" @click="focusReading">聚焦画布</button>
                    <span>Alt + Page Up / Down 切换对照组 · Ctrl 或 ⌘ + Home / End 跳到首末组 · Alt + Shift + Page Up / Down 定位差异区域 · 原稿／新版切换时按空格换版本 · Ctrl + 滚轮在画布上局部缩放</span>
                </div>
                <form v-if="jumpOpen" :id="jumpId" class="pdf-compare__jump" aria-label="按原稿或新版页码定位"
                    @submit.prevent="jumpToPage" @keydown.esc.stop.prevent="closeJump">
                    <label>查找侧
                        <select v-model="jumpSide" aria-label="查找侧" @change="jumpError = ''">
                            <option value="left">{{ sideDescription('left', '原稿') }}</option>
                            <option value="right">{{ sideDescription('right', '新版') }}</option>
                        </select>
                    </label>
                    <label>{{ jumpCaption }}
                        <input ref="jumpField" v-model.trim="jumpInput" :aria-invalid="Boolean(jumpError)" inputmode="numeric"
                            maxlength="8" @input="jumpError = ''" />
                    </label>
                    <button type="submit" class="button button--quiet">定位</button>
                    <label v-if="jumpLabelOptions.length">PDF 页码标签
                        <select class="pdf-compare__page-label-select" aria-label="按 PDF 页码标签跳转" @change="jumpToPageLabel">
                            <option value="">选择页码标签</option>
                            <option v-for="option in jumpLabelOptions" :key="option.number" :value="option.number" :disabled="!option.inRange">
                                {{ option.label }}{{ option.inRange ? '' : ' · 不在当前页段' }}
                            </option>
                        </select>
                    </label>
                    <span v-if="jumpError" role="alert">{{ jumpError }}</span>
                </form>
                <form v-if="searchOpen" :id="searchId" class="pdf-compare__jump pdf-compare__search" aria-label="查找对照文字"
                    @submit.prevent="applySearch" @keydown.esc.stop.prevent="closeSearch">
                    <label>关键词
                        <input ref="searchField" v-model.trim="searchInput" type="search" maxlength="160"
                            placeholder="查找页内文字" aria-label="对照关键词" />
                    </label>
                    <label>文字范围
                        <select v-model="searchSide" aria-label="文字查找范围">
                            <option value="either">两侧</option><option value="left">原稿</option><option value="right">新版</option>
                            <option v-if="reviewContext" value="review-notes" :disabled="!pdfNotesReady">个人核对备注</option>
                        </select>
                    </label>
                    <button type="submit" class="button button--quiet">查找</button>
                    <button v-if="appliedSearch" type="button" class="button button--quiet" @click="clearSearch">清除查找</button>
                    <span v-if="appliedSearch" role="status">“{{ appliedSearch.query }}”匹配 {{ filtered.length }} 组</span>
                </form>
                <form v-if="manualOpen" :id="manualId" ref="manualForm" class="pdf-compare__jump" aria-label="手动配页"
                    @submit.prevent="applyManual" @keydown.esc.stop.prevent="closeManual">
                    <label v-for="side in sides" :key="side.key">{{ sideDescription(side.key, side.label) }}
                        <input v-model.trim="manualPages[side.key]" :aria-label="side.label + '指定编号'" :aria-invalid="Boolean(manualError)"
                            inputmode="numeric" maxlength="8" :placeholder="'1–' + pageStamps[side.key].length" @input="manualError = ''">
                    </label>
                    <button type="submit" class="button button--quiet">查看指定页</button>
                    <span v-if="manualError" role="alert">{{ manualError }}</span>
                </form>
                <form v-if="rangeOpen" :id="rangeId" ref="rangeForm" class="pdf-compare__jump" aria-label="指定比较页段"
                    @submit.prevent="applyRange" @keydown.esc.stop.prevent="closeRange">
                    <label v-for="side in sides" :key="side.key">{{ sideDescription(side.key, side.label) }}
                        <input v-model.trim="rangeInput[side.key]" :aria-label="side.label + '比较页段'" maxlength="20"
                            :placeholder="'1-' + pageStamps[side.key].length" :aria-invalid="Boolean(rangeError)" @input="rangeError = ''">
                    </label>
                    <button type="submit" class="button button--quiet">应用页段</button>
                    <button v-if="pageRanges" type="button" class="button button--quiet" @click="restoreFullRange">恢复全篇比较</button>
                    <span v-if="rangeError" role="alert">{{ rangeError }}</span>
                    <span v-else>例如 2-5。留空的一侧使用全篇。</span>
                </form>
            </template>
            <p v-if="mixedWorkbook" class="pdf-compare__print-scope">Excel 打印范围 · {{ comparison.workbookPrintSource.label }}</p>
            <p v-if="pageRanges" class="pdf-compare__print-scope" role="status">
                比较页段 · 原稿 {{ rangeLabel(pageRanges.left) }} ↔ 新版 {{ rangeLabel(pageRanges.right) }}
            </p>
            <p v-if="linkNotice" class="pdf-compare__print-scope" role="status">{{ linkNotice }}</p>
        </header>
        <main v-if="loading || failure" class="pdf-compare__message" role="status">
            <p>{{ failure || progressText }}</p>
            <progress v-if="loading && total" :max="total" :value="checked" :aria-label="presentation ? '分析幻灯片进度' : '分析 PDF 进度'"></progress>
            <button v-if="failure" class="button" type="button" @click="prepare">重新比较</button>
        </main>
        <main v-else-if="pairs.length" class="pdf-compare__workspace" :class="{ 'with-page-list': showPages || showOutline }">
            <aside v-if="showOutline" :id="outlineId" class="pdf-compare__outline" aria-label="对照目录">
                <label class="pdf-compare__outline-source">目录来源
                    <select v-model="outlineSide" aria-label="目录来源" @change="outlineNotice = ''">
                        <option v-for="side in outlineSides" :key="side.key" :value="side.key">{{ side.label }} · {{ side.name }}</option>
                    </select>
                </label>
                <p v-if="outlineNotice" class="pdf-compare__outline-notice" role="status">{{ outlineNotice }}</p>
                <PdfOutlinePanel :key="outlineSide + '-' + reversed" :document-pdf="documents[outlineSide]"
                    :page="selectedPair?.[outlineSide]" active @page="openOutlinePage" />
            </aside>
            <PdfComparisonPageList v-if="showPages" v-show="!showOutline" :key="reversed ? 'reversed' : 'original'"
                v-model:thumbnails="showThumbnails" v-model:checking="checkingPairs"
                v-model:checked-ids="checkedPairIds" :pairs="filtered" :selected="manualPair ? '' : selectedId"
                :changed-count="changedCount" :presentation="presentation" :page-name="pageName" :pair-label="pairLabel"
                :search-hits="searchHits" :read-thumbnail="readThumbnail" :review="reviewSummary" :reviewed-ids="reviewedPairIds"
                :noted-ids="notedPairIds" @note="editPdfNote"
                @select="selectPair" @review="toggleCurrentReview(false)" @review-next="toggleCurrentReview(true)"
                @review-filter="setReviewFilter" @review-batch="reviewFiltered" @reload-review="loadPdfReview" />
            <div v-if="selectedPair" ref="reading" class="pdf-compare__reading" :class="{ 'is-hand-pan': handPan, 'is-panning': handDragging }" tabindex="0"
                :aria-label="presentation ? '幻灯片原稿与新版' : 'PDF 原稿与新版'"
                :aria-keyshortcuts="`Alt+PageUp Alt+PageDown Control+Home Control+End Meta+Home Meta+End Alt+Shift+PageUp Alt+Shift+PageDown${alternate ? ' Space' : ''}`"
                @keydown.self="handleReadingShortcut" @keydown.esc.self="handPan = false"
                @wheel="zoomAtPointer"
                @pointerdown="startHandPan" @pointermove="moveHandPan" @pointerup="endHandPan"
                @pointercancel="endHandPan" @lostpointercapture="endHandPan">
                <PdfComparisonTextPanel v-if="showTextDiff" :id="textDiffId" :key="selectedPair.id"
                    :left="pageTexts.left[selectedPair.left - 1]" :right="pageTexts.right[selectedPair.right - 1]"
                    :has-left="Boolean(selectedPair.left)" :has-right="Boolean(selectedPair.right)" />
                <div v-if="overlay" class="pdf-compare__overlay-labels">
                    <span v-for="side in sides" :key="side.key">
                        <strong>{{ side.label }}</strong> {{ side.name }} · {{ pageName(selectedPair[side.key], selectedPair[side.key + 'Hidden'], side.key) }}
                    </span>
                </div>
                <div class="pdf-compare__pair"
                    :class="{ 'is-overlay': overlay, 'is-alternate': alternate, 'is-blend': blend,
                        'show-divider': wipe && divider > 0 && divider < 100, 'fit-page': zoom === 'page' }"
                    :style="overlay ? { width: paperWidth, '--pdf-wipe-divider': `${divider}%`,
                        '--pdf-blend-opacity': blendOpacity / 100 } : undefined">
                    <section v-for="side in sides" :key="side.key" class="pdf-compare__side" :data-side="side.key"
                        :class="{ 'is-version-hidden': alternate && visibleVersion !== side.key }" :aria-label="side.label">
                        <h2 v-show="!overlay"><strong>{{ side.label }}</strong><span>{{ side.name }}</span><small>{{ pageName(selectedPair[side.key], selectedPair[side.key + 'Hidden'], side.key) }}</small></h2>
                        <div :ref="element => paperZones[side.key] = element" class="pdf-compare__paper-zone"
                            :class="{ 'without-highlight': !highlight, 'is-mask-only': maskOnly }" @scroll="syncHorizontal(side.key, $event)">
                            <p v-if="!selectedPair[side.key]" class="pdf-compare__missing">{{ isSlideSide(side.key) ? '该侧没有对应幻灯片。' : '该侧没有对应页面。' }}</p>
                            <div v-else class="pdf-compare__paper" :style="{ width: overlay ? '100%' : paperWidth }">
                                <div :ref="element => hosts[side.key] = element" class="pdf-compare__canvas" role="img"
                                    :aria-label="`${side.label} ${pageName(selectedPair[side.key], selectedPair[side.key + 'Hidden'], side.key)}`"></div>
                            </div>
                        </div>
                    </section>
                </div>
                <PresentationNotesComparison v-if="displayNotes" :pair="selectedPair" />
                <PresentationLinksComparison v-if="displayLinks" :comparison="selectedPair.linkChanges" @target="openLinkSlide" />
                <section v-if="selectedPair?.transitionChanged" class="pdf-compare__transition" aria-label="幻灯片切换差异">
                    <h3>切换与换片设置</h3>
                    <dl>
                        <dt>原稿</dt><dd>{{ slideTransitionSummary(selectedPair.leftTransition) }}</dd>
                        <dt>新版</dt><dd>{{ slideTransitionSummary(selectedPair.rightTransition) }}</dd>
                    </dl>
                </section>
                <section v-if="displayAnimation" class="pdf-compare__transition" aria-label="幻灯片对象动画差异">
                    <h3>对象动画时间线</h3>
                    <dl>
                        <dt>原稿</dt><dd class="pdf-compare__animation-summary">{{ slideAnimationSummary(selectedPair.leftAnimation) }}</dd>
                        <dt>新版</dt><dd class="pdf-compare__animation-summary">{{ slideAnimationSummary(selectedPair.rightAnimation) }}</dd>
                    </dl>
                </section>
                <p v-if="drawing || pictureMessage" class="pdf-compare__render-note" role="status">{{ drawing ? '正在绘制对照页…' : pictureMessage }}</p>
            </div>
            <div v-else class="pdf-compare__message" role="status">
                <p>{{ emptyMessage }}</p>
                <button type="button" @click="showAll">{{ presentation ? '查看全部幻灯片' : '查看全部页面' }}</button>
            </div>
        </main>
        <PdfComparisonExportDialog ref="exportDialog" :comparison="orderedComparison" :pairs="manualPair ? [manualPair] : pairs"
            :selected="selectedPair?.id" :checked-ids="manualPair ? undefined : checkedPairIds"
            :filtered-ids="manualPair ? undefined : filteredExportIds"
            :reviewed-ids="!manualPair && pdfReviewLoaded && reviewContext ? reviewedPairIds : undefined"
            :review-notes="!manualPair && pdfNotesReady && reviewContext ? exportReviewNotes : undefined"
            :display-highlight="highlight" :render-pair="renderForReport" :page-texts="pageTexts"
            :read-source="nativePdfPair ? readSourcePages : undefined" />
        <ComparisonReviewNoteDialog ref="pdfNoteDialog" :notes="pdfNotes" :ready="pdfNotesReady" :loading="pdfNotesLoading"
            :error="pdfNotesError" :save="savePdfNote" :load="loadPdfNotes" />
        <PdfComparisonRegionMap ref="regionMap" :comparison="orderedComparison" :render-pair="renderForReport" @locate="locateMappedRegion" />
        <ComparisonAddressDialog ref="pageLinkDialog" />
        <PdfComparisonMetadataDialog ref="metadataDialog" />
        <PdfComparisonMetadataDialog ref="initialViewDialog" mode="initial-view" :locate="selectPageTarget" />
        <PdfComparisonMetadataDialog ref="printPreferencesDialog" mode="print-preferences" :locate="selectPageTarget" />
        <PdfComparisonAttachmentDialog ref="attachmentDialog" />
        <PdfComparisonFormDialog ref="formDialog" :locate="selectPageTarget" />
        <PdfComparisonCommentDialog ref="commentDialog" :locate="selectPageTarget" />
        <PdfComparisonOutlineDialog ref="outlineDialog" :locate="selectPageTarget" />
        <PdfComparisonLinksDialog ref="pdfLinksDialog" :locate="selectPageTarget" />
        <PdfComparisonLayoutDialog ref="pdfLayoutDialog" :locate="selectPageTarget" />
        <PdfPageOrderDialog ref="pdfOrderDialog" :locate="openReorderedPagePair" />
        <PdfInspectionSummaryDialog ref="inspectionSummary" @detail="openPdfInspection" />
        <PresentationShowSettingsDialog ref="showSettingsDialog" />
        <PresentationSectionsDialog ref="slideSectionsDialog" :locate="selectPageTarget" />
    </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, shallowRef, useId, watch } from 'vue';
import { useRouter } from 'vue-router';
import { ElDropdown, ElDropdownItem, ElDropdownMenu } from 'element-plus';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';
import { useComparisonFullscreen } from '@/hooks/useComparisonFullscreen.js';
import { message } from '@/api/http.js';
import { alignPdfPages, defaultPdfComparisonTolerance, describePdfPair, pdfComparisonToleranceOptions } from '@/utils/pdfComparison.js';
import { comparisonKindOptions, matchesComparisonKind } from '@/utils/pdfComparisonKinds.js';
import { reverseComparisonKind, reverseComparisonPair, reverseComparisonPairId, reverseComparisonSide } from '@/utils/pdfComparisonDirection.js';
import { pageWithinRange, parseComparisonPageRange } from '@/utils/pdfComparisonPageRange.js';
import { pdfComparisonAddress } from '@/utils/pdfComparisonLink.js';
import { comparisonRegionStyles } from '@/utils/pdfComparisonRegions.js';
import { alignPresentationSlides } from '@/utils/presentationComparison.js';
import { presentationLinkCountText } from '@/utils/presentationLinkComparison.js';
import { speakerNoteLabels } from '@/utils/presentationSpeakerNotes.js';
import { slideTransitionSummary } from '@/utils/presentationTransitions.js';
import { slideAnimationSummary } from '@/utils/presentationAnimations.js';
import { comparisonSourcePageName, comparisonSideIsPresentation, comparisonSideIsWord, comparisonSideIsWorkbook, comparisonGroupLabel, generatePdfComparisonRegionImage,
    pdfComparisonLabels, slideComparisonLabels } from '@/utils/pdfComparisonReport.js';
import { comparisonExportName, downloadComparisonBlob } from '@/utils/comparisonExportFiles.js';
import { comparisonPixelLayers, openComparisonPdf, releaseCanvas, releaseComparisonPair, renderComparisonPair,
    scanComparisonPdf } from '@/utils/pdfComparisonRenderer.js';
import { loadPdfApi } from '@/utils/pdfPreviewViewer.js';
import { renderPdfPageThumbnail } from '@/utils/pdfPageThumbnail.js';
import { findComparisonPages, normalizeComparisonText } from '@/utils/pdfComparisonTextSearch.js';
import PdfOutlinePanel from '@/components/document/PdfOutlinePanel.vue';
import PdfComparisonPageList from './PdfComparisonPageList.vue';
import PdfComparisonTextPanel from './PdfComparisonTextPanel.vue';
import PdfComparisonRegionMap from './PdfComparisonRegionMap.vue';
import ComparisonAddressDialog from './ComparisonAddressDialog.vue';
import PdfComparisonMetadataDialog from './PdfComparisonMetadataDialog.vue';
import PdfComparisonAttachmentDialog from './PdfComparisonAttachmentDialog.vue';
import PdfComparisonFormDialog from './PdfComparisonFormDialog.vue';
import PdfComparisonCommentDialog from './PdfComparisonCommentDialog.vue';
import PdfComparisonOutlineDialog from './PdfComparisonOutlineDialog.vue';
import PdfComparisonLinksDialog from './PdfComparisonLinksDialog.vue';
import PdfComparisonLayoutDialog from './PdfComparisonLayoutDialog.vue';
import PdfPageOrderDialog from './PdfPageOrderDialog.vue';
import PdfInspectionSummaryDialog from './PdfInspectionSummaryDialog.vue';
import PdfComparisonExportDialog from './PdfComparisonExportDialog.vue';
import { useComparisonReview } from '@/hooks/useComparisonReview.js';
import { useComparisonNotes } from '@/hooks/useComparisonNotes.js';
import { usePdfComparisonPosition } from '@/hooks/usePdfComparisonPosition.js';
import { usePdfComparisonHandPan } from '@/hooks/usePdfComparisonHandPan.js';
import ComparisonReviewNoteDialog from './ComparisonReviewNoteDialog.vue';
import PresentationNotesComparison from './PresentationNotesComparison.vue';
import PresentationShowSettingsDialog from './PresentationShowSettingsDialog.vue';
import PresentationSectionsDialog from './PresentationSectionsDialog.vue';
import PresentationLinksComparison from './PresentationLinksComparison.vue';

/** PDF 页按内容对齐，共用缩放和像素坐标检查视觉变化。@author WangYunL */
const props = defineProps({ comparison: { type: Object, required: true } });
const emit = defineEmits(['closed']);
const router = useRouter();
const { fullscreenSupported, fullscreen, fullscreenBusy, anotherFullscreen, fullscreenError, toggleFullscreen } = useComparisonFullscreen();
const reversed = ref(false);
const orderedComparison = computed(() => reversed.value
    ? { ...props.comparison, original: props.comparison.revised, revised: props.comparison.original }
    : props.comparison);
const nativePdfPair = computed(() => props.comparison.original.fileType === 'pdf' && props.comparison.revised.fileType === 'pdf');
const reviewProofs = shallowRef(null);
const reviewContext = computed(() => reviewProofs.value ? {
    originalId: orderedComparison.value.original.id,
    revisedId: orderedComparison.value.revised.id,
    originalProof: reviewProofs.value.left,
    revisedProof: reviewProofs.value.right
} : null);
const { reviewed: reviewedPdfPages, pending: pendingPdfReviews, loaded: pdfReviewLoaded, batchPending: pdfReviewBatchPending,
    loading: pdfReviewLoading, error: pdfReviewError, load: loadPdfReview, toggle: togglePdfReview, batch: batchPdfReview } =
    useComparisonReview(reviewContext, 'pdf-comparison/review-progress');
const { notes: pdfNotes, ready: pdfNotesReady, loading: pdfNotesLoading, error: pdfNotesError,
    save: savePdfNote, load: loadPdfNotes } = useComparisonNotes(reviewContext, 'pdf-comparison/review-notes');
const { saved: resumeId, error: resumeError, remember: rememberPdfGroup } = usePdfComparisonPosition(reviewContext);
const pdfNoteDialog = ref(null);
const reviewFilter = ref('all');
const reviewNotice = ref('');
const presentation = computed(() => props.comparison.presentation === true);
const mixedPresentation = computed(() => props.comparison.mixedPresentation === true);
const mixedWord = computed(() => props.comparison.mixedWord === true);
const mixedWorkbook = computed(() => Boolean(props.comparison.workbookPrintSource));
const headingText = computed(() => {
    if (mixedWorkbook.value) return 'Excel 与 PDF 打印版式对照';
    if (mixedWord.value) return 'Word 与 PDF 版式对照';
    if (mixedPresentation.value) return 'PPTX 与 PDF 对照';
    return presentation.value ? 'PPTX 幻灯片对照' : 'PDF 比较';
});
const sides = computed(() => [
    { key: 'left', label: '原稿', name: orderedComparison.value.original.name, fileType: orderedComparison.value.original.fileType },
    { key: 'right', label: '新版', name: orderedComparison.value.revised.name, fileType: orderedComparison.value.revised.fileType }
]);
const heading = ref(null);
const exportDialog = ref(null);
const pageLinkDialog = ref(null);
const metadataDialog = ref(null);
const initialViewDialog = ref(null);
const printPreferencesDialog = ref(null);
const attachmentDialog = ref(null);
const formDialog = ref(null);
const commentDialog = ref(null);
const outlineDialog = ref(null);
const pdfLinksDialog = ref(null);
const pdfLayoutDialog = ref(null);
const pdfOrderDialog = ref(null);
const inspectionSummary = ref(null);
const linkNotice = ref('');
const loading = ref(true);
const failure = ref('');
const total = ref(0);
const checked = ref(0);
const pairs = shallowRef([]);
let fullPairs = [];
const selectedId = ref('');
const changedOnly = ref(false);
const pairFilter = ref('all');
const jumpId = useId();
const shortcutsId = useId();
const shortcutsOpen = ref(false);
const jumpToggle = ref(null);
const jumpField = ref(null);
const jumpOpen = ref(false);
const jumpSide = ref('left');
const jumpInput = ref('');
const jumpError = ref('');
const searchId = useId();
const searchToggle = ref(null);
const searchField = ref(null);
const searchOpen = ref(false);
const searchInput = ref('');
const searchSide = ref('either');
const appliedSearch = shallowRef(null);
const pageStamps = shallowRef({ left: [], right: [] });
// 全篇放映设置随实际快照交换，独立于当前页段。@author WangYunL
const showSettings = shallowRef({ left: null, right: null });
const showSettingsDialog = ref(null);
// 章节保留实际快照两侧的元数据，当前页段不改变章节成员。@author WangYunL
const slideSections = shallowRef({ left: null, right: null });
const slideSectionsDialog = ref(null);
// 页段与各自的渲染文档一起加载和交换。@author WangYunL
const workbookSheetRanges = shallowRef({ left: [], right: [] });
// 两侧标签随各自 PDF 快照加载和交换。@author WangYunL
const pdfPageLabels = shallowRef({ left: [], right: [] });
const pageTexts = computed(() => ({ left: pageStamps.value.left.map(page => page.text), right: pageStamps.value.right.map(page => page.text) }));
const manualPair = shallowRef(null);
const manualId = useId();
const manualOpen = ref(false);
const manualToggle = ref(null);
const manualForm = ref(null);
const manualError = ref('');
const manualPages = reactive({ left: '', right: '' });
const pageRanges = shallowRef(null);
const rangeId = useId();
const rangeToggle = ref(null);
const rangeForm = ref(null);
const rangeOpen = ref(false);
const rangeError = ref('');
const rangeInput = reactive({ left: '', right: '' });
const showTextDiff = ref(false);
const textDiffId = useId();
const visitLimit = 100;
const visits = shallowRef([]);
const visitIndex = ref(-1);
const showNotes = ref(null);
const showLinks = ref(null);
const showPages = ref(true);
const outlineId = useId();
const showOutline = ref(false);
const outlineSide = ref('left');
const outlineNotice = ref('');
const showThumbnails = ref(false);
const checkingPairs = ref(false);
const checkedPairIds = shallowRef(new Set());
/** 画布显示可独立切换，区域总览和导出继续用已有的高亮选项。@author WangYunL */
const pictureMode = ref('highlight');
const highlight = computed(() => pictureMode.value !== 'original');
const tolerance = ref(defaultPdfComparisonTolerance);
const bodyOnly = ref(false);
const readingLayout = ref('side-by-side');
const divider = ref(50);
const blendOpacity = ref(50);
const visibleVersion = ref('left');
const zoom = ref(100);
const zoomSteps = ['page', 100, 125, 150, 200];
/** 双栏横向滚动以各自可移动距离映射，纵向继续共用阅读区。@author WangYunL */
const linkedHorizontal = ref(true);
const handPan = ref(false);
const paperZones = { left: null, right: null };
const programmaticScroll = new WeakMap();
let lastHorizontalSide = 'left';
const fitWidth = ref(null);
const paperWidth = computed(() => zoom.value === 'page'
    ? (fitWidth.value === null ? '100%' : `${fitWidth.value}px`)
    : `${zoom.value}%`);
const drawing = ref(false);
const renderMessage = ref('');
const renderedPixelChanges = ref(null);
const reading = ref(null);
const regionMap = ref(null);
const regions = shallowRef([]);
const regionIndex = ref(-1);
const regionImageBusy = ref(false);
const regionImageError = ref('');
const hosts = { left: null, right: null };
const regionOutlines = [];
let preparation;
let drawingTask;
let documents;
let displayed;
let pendingLinkedRegion;

const changedCount = computed(() => pairs.value.filter(pair => pair.state !== 'same').length);
const supportsLinks = computed(() => presentation.value && pairs.value.some(pair => pair.linkChanges));
const supportsTransitions = computed(() => presentation.value && pairs.value.some(pair => pair.leftTransition && pair.rightTransition));
const supportsAnimations = computed(() => presentation.value && pairs.value.some(pair => pair.leftAnimation && pair.rightAnimation));
const searchableTexts = computed(() => ({
    left: pageTexts.value.left.map(normalizeComparisonText), right: pageTexts.value.right.map(normalizeComparisonText)
}));
const searchHits = computed(() => {
    const search = appliedSearch.value;
    if (!search) return null;
    return findComparisonPages(pairs.value, searchableTexts.value, search,
        search.side === 'review-notes' ? searchableReviewNotes.value : undefined);
});
/** 类型选项的计数与当前文字及只看变化条件一致，切换类型无需重新分析。@author WangYunL */
const candidateRows = computed(() => pairs.value.filter(pair =>
    (!changedOnly.value || pair.state !== 'same') && (!searchHits.value || searchHits.value.has(pair.id))));
const reviewCandidates = computed(() => candidateRows.value.filter(pair => {
    if (reviewFilter.value === 'all' || !pdfReviewLoaded.value) return true;
    if (pair.state === 'same') return false;
    return reviewedPdfPages.value.has(pdfReviewId(pair)) === (reviewFilter.value === 'reviewed');
}));
const filtered = computed(() => reviewCandidates.value.filter(pair => matchesComparisonKind(pair, pairFilter.value)));
const filteredExportIds = computed(() => new Set(filtered.value.map(pair => pair.id)));
const typeOptions = computed(() => comparisonKindOptions(presentation.value, supportsLinks.value, supportsTransitions.value, supportsAnimations.value).map(([kind, label]) => ({
    kind, label, count: reviewCandidates.value.filter(pair => matchesComparisonKind(pair, kind)).length
})));
const selectedIndex = computed(() => filtered.value.findIndex(pair => pair.id === selectedId.value));
const selectedPair = computed(() => manualPair.value || filtered.value[selectedIndex.value]);
/** 页对物理编号与导出勾选独立，手工页对不写入自动复核记录。@author WangYunL */
const pdfReviewId = pair => `pdf-${pair.left || 0}-${pair.right || 0}`;
const resumePair = computed(() => pairs.value.find(pair => pdfReviewId(pair) === resumeId.value));
const resumeTitle = computed(() => resumePair.value
    ? '原稿' + pageName(resumePair.value.left, resumePair.value.leftHidden, 'left') + ' / 新版'
        + pageName(resumePair.value.right, resumePair.value.rightHidden, 'right') : '');
const currentReviewId = computed(() => selectedPair.value && !manualPair.value && selectedPair.value.state !== 'same'
    ? pdfReviewId(selectedPair.value) : '');
const reviewedPairIds = computed(() => new Set(pairs.value.filter(pair => pair.state !== 'same'
    && reviewedPdfPages.value.has(pdfReviewId(pair))).map(pair => pair.id)));
const notedPairIds = computed(() => new Set(pairs.value.filter(pair => pdfNotes.value.has(pdfReviewId(pair))).map(pair => pair.id)));
/** 个人备注与页面文字分别索引，导出仍使用光标对应页对的原始备注。@author WangYunL */
const exportReviewNotes = computed(() => new Map(pairs.value.filter(pair => notedPairIds.value.has(pair.id))
    .map(pair => [pair.id, pdfNotes.value.get(pdfReviewId(pair)).text])));
const searchableReviewNotes = computed(() => new Map([...exportReviewNotes.value]
    .map(([id, text]) => [id, normalizeComparisonText(text)])));
/** 与当前清单共用筛选结果，既有导出勾选不参与核对。@author WangYunL */
const filteredReviewIds = computed(() => {
    const reviewed = [];
    const pending = [];
    for (const pair of filtered.value) {
        if (pair.state === 'same') continue;
        const id = pdfReviewId(pair);
        (reviewedPdfPages.value.has(id) ? reviewed : pending).push(id);
    }
    return { reviewed, pending };
});
const reviewSummary = computed(() => reviewContext.value ? {
    total: changedCount.value,
    count: reviewedPairIds.value.size,
    noteEnabled: Boolean(currentReviewId.value),
    loading: pdfReviewLoading.value,
    ready: pdfReviewLoaded.value && !pdfReviewLoading.value,
    saving: pendingPdfReviews.value.size > 0 || pdfReviewBatchPending.value,
    filteredPending: filteredReviewIds.value.pending.length,
    filteredReviewed: filteredReviewIds.value.reviewed.length,
    filter: reviewFilter.value,
    notice: reviewNotice.value,
    error: pdfReviewError.value,
    enabled: Boolean(currentReviewId.value) && pdfReviewLoaded.value && !pdfReviewBatchPending.value
        && !pendingPdfReviews.value.has(currentReviewId.value),
    current: reviewedPdfPages.value.has(currentReviewId.value)
} : null);
/** 单边增删页临时并排显示缺页提示，保留用户选择给后续双页组。@author WangYunL */
const canOverlay = computed(() => Boolean(selectedPair.value?.left && selectedPair.value.right));
const maskOnly = computed(() => canOverlay.value && pictureMode.value === 'mask');
const pictureMessage = computed(() => renderMessage.value
    || (maskOnly.value && renderedPixelChanges.value === 0 ? '当前高亮范围内没有检出画面差异。' : ''));
/** 叠加布局共用画布坐标，手动切换只控制图层可见性。@author WangYunL */
const overlay = computed(() => canOverlay.value && readingLayout.value !== 'side-by-side');
const wipe = computed(() => overlay.value && readingLayout.value === 'overlay');
const blend = computed(() => overlay.value && readingLayout.value === 'blend');
const alternate = computed(() => overlay.value && readingLayout.value === 'alternate');
const { dragging: handDragging, start: startHandPan, move: moveHandPan, end: endHandPan, stop: stopHandPan } =
    usePdfComparisonHandPan(reading, handPan, overlay);
const displayNotes = computed(() => Boolean(presentation.value && selectedPair.value && !manualPair.value
    && (showNotes.value ?? selectedPair.value.noteState !== 'same')));
const displayLinks = computed(() => Boolean(selectedPair.value?.linkChanges
    && (showLinks.value ?? selectedPair.value.linksChanged)));
const displayAnimation = computed(() => Boolean(selectedPair.value?.animationChanged
    || selectedPair.value?.leftAnimation?.readable === false || selectedPair.value?.rightAnimation?.readable === false));
const emptyMessage = computed(() => {
    if (appliedSearch.value) {
        const side = appliedSearch.value.side;
        if (side === 'review-notes') {
            return pdfNotesLoading.value ? '正在读取个人核对备注…' : '当前筛选范围没有匹配的个人核对备注。';
        }
        const texts = side === 'either' ? [...pageTexts.value.left, ...pageTexts.value.right] : pageTexts.value[side];
        return texts.some(Boolean) ? '当前筛选范围没有匹配的文字。' : '所选文档没有可查找的文字层。';
    }
    if (pairFilter.value === 'notes') return '当前没有演讲者备注变化。';
    if (pairFilter.value === 'links') return '当前没有链接变化。';
    if (pairFilter.value !== 'all' && pairFilter.value !== 'changed') return '当前没有该类型的差异。';
    return presentation.value ? '当前没有变化的幻灯片。' : '当前没有变化页。';
});
const position = computed(() => manualPair.value ? '手动页对'
    : (selectedIndex.value < 0 ? `共 ${filtered.value.length} 组` : `第 ${selectedIndex.value + 1} / ${filtered.value.length} 组`));
const isSlideSide = side => comparisonSideIsPresentation(orderedComparison.value, side);
const isWordSide = side => comparisonSideIsWord(orderedComparison.value, side);
const isWorkbookSide = side => comparisonSideIsWorkbook(orderedComparison.value, side);
const outlineSides = computed(() => sides.value.filter(side => side.fileType === 'pdf'));
const jumpCaption = computed(() => {
    if (isSlideSide(jumpSide.value)) return '幻灯片编号';
    if (isWordSide(jumpSide.value)) return 'Word 渲染页码';
    return isWorkbookSide(jumpSide.value) ? 'Excel 打印页码' : '物理页码';
});
function sideDescription(side, label) {
    if (mixedWorkbook.value) return label + (isWorkbookSide(side) ? ' · Excel' : ' · PDF');
    if (mixedWord.value) return label + (isWordSide(side) ? ' · Word' : ' · PDF');
    return mixedPresentation.value ? label + (isSlideSide(side) ? ' · PPTX' : ' · PDF') : label;
}
/** 在当前比较页段内定位工作表的首个可用页。@author WangYunL */
const sheetTargets = computed(() => {
    const side = workbookSheetRanges.value.left.length ? 'left' : 'right';
    return workbookSheetRanges.value[side].map(sheet => {
        const start = Math.max(sheet.first, pageRanges.value?.[side]?.first || 1);
        const end = Math.min(sheet.last, pageRanges.value?.[side]?.last || sheet.last);
        const target = start <= end ? start : null;
        const range = sheet.first === sheet.last ? `第 ${sheet.first} 页` : `第 ${sheet.first}–${sheet.last} 页`;
        return { ...sheet, side, target, label: `${sheet.name}（${target ? range : '不在当前页段'}）` };
    });
});
/** 使用物理页作为选项键，让相同页码标签可以分别跳转。@author WangYunL */
const jumpLabelOptions = computed(() => {
    const side = jumpSide.value;
    const range = pageRanges.value?.[side];
    return pdfPageLabels.value[side].flatMap((label, index) => {
        if (!label.trim()) return [];
        const number = index + 1;
        const inRange = !range || (number >= range.first && number <= range.last);
        return [{ number, label: `${label}（物理第 ${number} 页）`, inRange }];
    });
});
/** 保留物理页码，同时显示工作表名或有区别的 PDF 页码标签。@author WangYunL */
const pageName = (number, hidden, side) => {
    const label = comparisonSourcePageName(orderedComparison.value, side, number, hidden);
    const sheet = workbookSheetRanges.value[side]?.find(range => number >= range.first && number <= range.last);
    if (sheet) return `${sheet.name} · ${label}`;
    const pageLabel = pdfPageLabels.value[side]?.[number - 1]?.trim();
    return pageLabel && pageLabel !== String(number) ? `${pageLabel} · 物理${label}` : label;
};
const progressText = computed(() => {
    if (total.value) return `已分析 ${checked.value} / ${total.value} ${presentation.value ? '张' : '页'}`;
    if (mixedWorkbook.value) return '正在生成 Excel 打印页并读取 PDF…';
    if (mixedWord.value) return '正在渲染 Word 并读取 PDF…';
    if (mixedPresentation.value) return '正在渲染 PPTX 并读取 PDF…';
    return presentation.value ? '正在渲染两份演示文稿…' : '正在读取两份 PDF…';
});

function pairLabel(pair) {
    if (!presentation.value) return pdfComparisonLabels[pair.state];
    const labels = [];
    if (pair.visibilityChanged) labels.push('可见性变化');
    if (pair.moved && pair.state !== 'moved') labels.push('顺序移动');
    if (pair.noteState !== 'same' || pair.linksChanged || pair.transitionChanged || pair.animationChanged) {
        if (pair.visualChanged || ['added', 'removed'].includes(pair.state)) labels.push(slideComparisonLabels[pair.state]);
    }
    if (pair.noteState !== 'same') {
        labels.push(speakerNoteLabels[pair.noteState]);
    }
    if (pair.linksChanged) labels.push(presentationLinkCountText(pair.linkChanges));
    if (pair.transitionChanged) labels.push('切换设置变化');
    if (pair.animationChanged) labels.push('对象动画变化');
    if (pair.linkChanges?.partial) labels.push('部分链接待核对');
    return labels.length ? labels.join(' · ') : slideComparisonLabels[pair.state];
}

async function prepare() {
    stop();
    const current = new AbortController();
    preparation = current;
    loading.value = true;
    failure.value = '';
    linkNotice.value = '';
    pendingLinkedRegion = undefined;
    pairs.value = [];
    fullPairs = [];
    pageRanges.value = null;
    showOutline.value = false;
    outlineNotice.value = '';
    rangeOpen.value = false;
    selectedId.value = '';
    checkingPairs.value = false;
    checkedPairIds.value = new Set();
    reviewFilter.value = 'all';
    reviewNotice.value = '';
    visits.value = [];
    visitIndex.value = -1;
    jumpOpen.value = false;
    jumpError.value = '';
    jumpInput.value = '';
    setSearch(null);
    pageStamps.value = { left: [], right: [] };
    showSettings.value = { left: null, right: null };
    slideSections.value = { left: null, right: null };
    workbookSheetRanges.value = { left: [], right: [] };
    pdfPageLabels.value = { left: [], right: [] };
    clearManual();
    showTextDiff.value = false;
    showNotes.value = null;
    showLinks.value = null;
    total.value = 0;
    checked.value = 0;
    try {
        const api = await loadPdfApi();
        current.signal.throwIfAborted();
        const source = orderedComparison.value;
        const workbookPrint = source.workbookPrintSource;
        const [left, right] = await Promise.all([
            openComparisonPdf(api, source.original, current.signal, workbookPrint, nativePdfPair.value),
            openComparisonPdf(api, source.revised, current.signal, workbookPrint, nativePdfPair.value)
        ]);
        current.signal.throwIfAborted();
        documents = { left: left.pdf, right: right.pdf };
        showSettings.value = { left: left.showSettings, right: right.showSettings };
        slideSections.value = { left: left.sections, right: right.sections };
        workbookSheetRanges.value = { left: left.sheetRanges, right: right.sheetRanges };
        pdfPageLabels.value = { left: left.pageLabels, right: right.pageLabels };
        if (left.reviewProof && right.reviewProof) reviewProofs.value = { left: left.reviewProof, right: right.reviewProof };
        total.value = left.pdf.numPages + right.pdf.numPages;
        const progress = () => { if (!current.signal.aborted) checked.value++; };
        const scanOptions = { printBody: Boolean(workbookPrint) };
        const original = await scanComparisonPdf(left.pdf, current.signal, progress, left.slides, scanOptions);
        const revised = await scanComparisonPdf(right.pdf, current.signal, progress, right.slides, scanOptions);
        current.signal.throwIfAborted();
        // 页面对齐已经读取文字层，查找复用同一份文本而不另行取件。@author WangYunL
        pageStamps.value = { left: original, right: revised };
        fullPairs = alignSelectedPages(original, revised);
        openInitialPair();
    } catch (reason) {
        if (!current.signal.aborted) {
            failure.value = message(reason, `无法生成${headingText.value}结果，请检查文件后重试。`);
            current.abort();
        }
    } finally {
        if (preparation === current) loading.value = false;
    }
}

function applyFilter() {
    selectPair(selectedIndex.value < 0 ? (filtered.value[0]?.id || '') : selectedId.value);
}

function showAll() {
    changedOnly.value = false;
    pairFilter.value = 'all';
    reviewFilter.value = 'all';
    setSearch(null);
    applyFilter();
}

/** 浏览历史记录页对和筛选状态，返回后继续新的浏览分支。@author WangYunL */
function selectPair(id, remember = true) {
    clearManual();
    selectedId.value = id;
    jumpError.value = '';
    reviewNotice.value = '';
    const state = { id, changedOnly: changedOnly.value, pairFilter: pairFilter.value, search: appliedSearch.value,
        reviewFilter: reviewFilter.value };
    const previous = visits.value[visitIndex.value];
    if (previous?.id === state.id && previous.changedOnly === state.changedOnly && previous.pairFilter === state.pairFilter
        && previous.reviewFilter === state.reviewFilter && previous.search?.query === state.search?.query
        && previous.search?.side === state.search?.side) return;
    const start = Math.max(0, visitIndex.value - visitLimit + 2);
    visits.value = [...visits.value.slice(start, visitIndex.value + 1), state];
    visitIndex.value = visits.value.length - 1;
    if (remember && previous?.id !== id && selectedPair.value) rememberPdfGroup(pdfReviewId(selectedPair.value));
}

function restoreVisit(offset) {
    const index = visitIndex.value + offset;
    const visit = visits.value[index];
    if (!visit) return;
    clearManual();
    visitIndex.value = index;
    changedOnly.value = visit.changedOnly;
    pairFilter.value = visit.pairFilter;
    setSearch(visit.search);
    reviewFilter.value = visit.reviewFilter;
    if (visit.id && !filtered.value.some(pair => pair.id === visit.id)) reviewFilter.value = 'all';
    selectedId.value = visit.id;
    jumpError.value = '';
    reviewNotice.value = '';
    if (selectedPair.value) rememberPdfGroup(pdfReviewId(selectedPair.value));
}

/** 主动续看只清除会挡住目标的筛选，不干预打开直达链接时的定位。@author WangYunL */
function resumeComparison() {
    const target = resumePair.value;
    if (!target) return;
    if (!filtered.value.includes(target)) {
        changedOnly.value = false;
        pairFilter.value = 'all';
        reviewFilter.value = 'all';
        setSearch(null);
    }
    selectPair(target.id);
}

/** 按真实页号找对应组。只有目标被隐藏时才切到全部。@author WangYunL */
function selectPageTarget(side, number) {
    const target = pairs.value.find(pair => pair[side] === number);
    if (!target) return false;
    if (!filtered.value.includes(target)) {
        changedOnly.value = false;
        pairFilter.value = 'all';
        reviewFilter.value = 'all';
        setSearch(null);
    }
    selectPair(target.id);
    return true;
}

/** 复用物理页跳转，让工作表首个比较页在滤掉时也可以打开。@author WangYunL */
function jumpToSheet(event) {
    const select = event.target;
    const sheet = select.value === '' ? null : sheetTargets.value[Number(select.value)];
    if (sheet?.target) selectPageTarget(sheet.side, sheet.target);
    select.value = '';
}

function openLinkSlide(side, number) {
    selectPageTarget(side, number);
}

/** 专项入口共用已打开的两份 PDF 及其完整页对。@author WangYunL */
function openPdfInspection(command, summary) {
    if (command === 'order') {
        pdfOrderDialog.value?.show(sides.value, pageStamps.value);
        return;
    }
    const dialogs = { summary: inspectionSummary, outline: outlineDialog, links: pdfLinksDialog, metadata: metadataDialog,
        'initial-view': initialViewDialog, 'print-preferences': printPreferencesDialog, attachments: attachmentDialog,
        form: formDialog, comments: commentDialog, layout: pdfLayoutDialog };
    dialogs[command]?.value?.show(sides.value, documents, fullPairs, summary);
}

/** 自定义放映的页序使用全篇已配对身份核对。@author WangYunL */
function openShowSettings() {
    showSettingsDialog.value?.show(sides.value, showSettings.value, fullPairs);
}

/** 使用全篇页对识别章节成员的同一幻灯片。@author WangYunL */
function openSlideSections() {
    slideSectionsDialog.value?.show(sides.value, slideSections.value, fullPairs);
}

/** 用实际对应的两页打开临时页对，沿用当前比较页段。@author WangYunL */
function openReorderedPagePair(row) {
    const range = pageRanges.value;
    if (range && (!pageWithinRange(row.left, range.left) || !pageWithinRange(row.right, range.right))) return false;
    readingLayout.value = 'side-by-side';
    if (pictureMode.value === 'mask') pictureMode.value = 'original';
    setManualPair(row.left, row.right);
    manualOpen.value = false;
    return true;
}

/** 复用 PDF 预览目录，目录页码映射到当前页段中的对照组。@author WangYunL */
function openOutlinePage(number) {
    outlineNotice.value = selectPageTarget(outlineSide.value, number) ? '' : '该章节不在当前比较页段内。';
}

function toggleOutline() {
    if (!outlineSides.value.some(side => side.key === outlineSide.value)) outlineSide.value = outlineSides.value[0].key;
    outlineNotice.value = '';
    showOutline.value = !showOutline.value;
}

function togglePageList() {
    showPages.value = showOutline.value || !showPages.value;
    showOutline.value = false;
}

async function toggleJump() {
    if (jumpOpen.value) return closeJump();
    jumpOpen.value = true;
    searchOpen.value = false;
    rangeOpen.value = false;
    manualOpen.value = false;
    await nextTick();
    jumpField.value?.focus();
}

function closeJump() {
    jumpOpen.value = false;
    jumpError.value = '';
    jumpToggle.value?.focus();
}

function jumpToPage() {
    if (!/^[1-9][0-9]{0,7}$/.test(jumpInput.value) || !selectPageTarget(jumpSide.value, Number(jumpInput.value))) {
        jumpError.value = pageRanges.value ? '该编号不在当前比较页段内。'
            : (isSlideSide(jumpSide.value) ? '该侧没有这个编号的幻灯片。' : '该侧没有这个物理页码。');
    }
}

/** 页码标签只改变定位入口，复用页组与筛选处理。@author WangYunL */
function jumpToPageLabel(event) {
    const select = event.target;
    if (select.value && selectPageTarget(jumpSide.value, Number(select.value))) jumpError.value = '';
    select.value = '';
}

async function toggleSearch() {
    if (searchOpen.value) return closeSearch();
    jumpOpen.value = false;
    rangeOpen.value = false;
    manualOpen.value = false;
    searchOpen.value = true;
    await nextTick();
    searchField.value?.focus();
}

function closeSearch() {
    searchOpen.value = false;
    searchToggle.value?.focus();
}

/** 返回历史位置时同步还原可见输入，关闭搜索栏只收起工具。@author WangYunL */
function setSearch(search) {
    appliedSearch.value = search;
    searchInput.value = search?.query || '';
    searchSide.value = search?.side || 'either';
}

function applySearch() {
    if (searchSide.value === 'review-notes' && !pdfNotesReady.value) return;
    const keyword = normalizeComparisonText(searchInput.value);
    setSearch(keyword ? { keyword, query: searchInput.value, side: searchSide.value } : null);
    if (keyword) showPages.value = true;
    applyFilter();
}

function clearSearch() {
    setSearch(null);
    applyFilter();
    searchField.value?.focus();
}

async function toggleManual() {
    if (manualOpen.value) return closeManual();
    jumpOpen.value = false;
    searchOpen.value = false;
    rangeOpen.value = false;
    manualError.value = '';
    manualPages.left = selectedPair.value?.left?.toString() || '1';
    manualPages.right = selectedPair.value?.right?.toString() || '1';
    manualOpen.value = true;
    await nextTick();
    manualForm.value?.querySelector('input')?.focus();
}

function closeManual() {
    manualOpen.value = false;
    manualError.value = '';
    manualToggle.value?.focus();
}

function clearManual() {
    manualPair.value = null;
    manualOpen.value = false;
    manualError.value = '';
}

/** 手动指定只替换当前阅读页，不修改自动配对清单或原勾选范围。@author WangYunL */
function applyManual() {
    const validRange = key => pageRanges.value?.[key] || { first: 1, last: pageStamps.value[key].length };
    const invalid = sides.value.find(({ key }) => !/^[1-9][0-9]{0,7}$/.test(manualPages[key])
        || !pageWithinRange(Number(manualPages[key]), validRange(key)));
    if (invalid) {
        const range = validRange(invalid.key);
        manualError.value = invalid.label + '编号应在 ' + rangeLabel(range) + ' 范围内。';
        return;
    }
    setManualPair(Number(manualPages.left), Number(manualPages.right));
    manualError.value = '';
}

function setManualPair(leftNumber, rightNumber) {
    const left = pageStamps.value.left[leftNumber - 1];
    const right = pageStamps.value.right[rightNumber - 1];
    const pair = describePdfPair(left, right);
    manualPair.value = { ...pair, id: 'manual-' + pair.id, manual: true, leftHidden: left.hidden, rightHidden: right.hidden };
}

/** 复用已读取的页面摘要，不重新转换文件。PPTX 的实际编号始终来自源幻灯片。@author WangYunL */
function alignSelectedPages(original, revised, fallback) {
    if (presentation.value) return alignPresentationSlides(original, revised, fallback);
    const aligned = alignPdfPages(original, revised);
    return mixedPresentation.value ? aligned.map(pair => ({
        ...pair, leftHidden: Boolean(pageStamps.value.left[pair.left - 1]?.hidden),
        rightHidden: Boolean(pageStamps.value.right[pair.right - 1]?.hidden)
    })) : aligned;
}

function replacePairs(nextPairs, preferred, remember = true) {
    outlineNotice.value = '';
    visits.value = [];
    visitIndex.value = -1;
    checkedPairIds.value = new Set();
    pairs.value = nextPairs;
    const first = filtered.value.find(pair => pair.id === preferred) || filtered.value.find(pair => pair.state !== 'same') || filtered.value[0];
    selectPair(first?.id || '', remember);
}

/** 优先恢复完整自动页对；两张指定页均可读时可用手动页对浏览。@author WangYunL */
function openInitialPair() {
    const linked = props.comparison.linkedPages;
    const target = linked && (reversed.value ? opposite(linked) : linked);
    const existing = target && fullPairs.find(pair => pair.left === target.left && pair.right === target.right);
    replacePairs(fullPairs, existing?.id, false);
    if (!target) return;
    if (existing && selectedPair.value?.id !== existing.id) {
        changedOnly.value = false;
        pairFilter.value = 'all';
        selectPair(existing.id, false);
    } else if (!existing) {
        if (!pageStamps.value.left[target.left - 1] || !pageStamps.value.right[target.right - 1]) {
            linkNotice.value = '链接指定的页对当前不可用，已打开可查看的对照结果。';
            return;
        }
        setManualPair(target.left, target.right);
    }
    const region = props.comparison.linkedRegion;
    if (region) {
        tolerance.value = region.tolerance;
        bodyOnly.value = region.bodyOnly === true;
        pendingLinkedRegion = { id: selectedPair.value.id, region };
    }
}

function showPageLink() {
    const pair = selectedPair.value;
    if (!pair) return;
    const address = pdfComparisonAddress(router, orderedComparison.value, pair);
    if (!address) {
        linkNotice.value = '当前页对无法生成直达链接。';
        return;
    }
    const region = regions.value[regionIndex.value];
    const areaAddress = region ? pdfComparisonAddress(router, orderedComparison.value, pair, {
        ...region, tolerance: tolerance.value, bodyOnly: bodyOnly.value || undefined
    }) : '';
    pageLinkDialog.value?.show(address, areaAddress);
}

/** 只匹配同一页对的原区域坐标，区域已变化时保留当前画面并给出提示。@author WangYunL */
async function restoreLinkedRegion(pair, signal) {
    const target = pendingLinkedRegion;
    pendingLinkedRegion = undefined;
    if (!target || target.id !== pair.id) return;
    await nextTick();
    if (signal.aborted || selectedPair.value !== pair) return;
    const { left, top, right, bottom } = target.region;
    const index = regions.value.findIndex(region =>
        region.left === left && region.top === top && region.right === right && region.bottom === bottom);
    if (index >= 0) selectRegion(index);
    else linkNotice.value = '链接指定的区域当前不可用，已打开对应页对。';
}

const rangeLabel = ({ first, last }) => first === last ? String(first) : `${first}–${last}`;

async function toggleRange() {
    if (rangeOpen.value) return closeRange();
    jumpOpen.value = false;
    searchOpen.value = false;
    manualOpen.value = false;
    rangeOpen.value = true;
    rangeError.value = '';
    rangeInput.left = pageRanges.value ? rangeLabel(pageRanges.value.left) : '';
    rangeInput.right = pageRanges.value ? rangeLabel(pageRanges.value.right) : '';
    await nextTick();
    rangeForm.value?.querySelector('input')?.focus();
}

function closeRange() {
    rangeOpen.value = false;
    rangeError.value = '';
    rangeToggle.value?.focus();
}

/** 原稿、新版页段都通过校验后，才重新配对。@author WangYunL */
function applyRange() {
    const left = parseComparisonPageRange(rangeInput.left, pageStamps.value.left.length);
    const right = parseComparisonPageRange(rangeInput.right, pageStamps.value.right.length);
    if (!left || !right) {
        const key = !left ? 'left' : 'right';
        rangeError.value = `${key === 'left' ? '原稿' : '新版'}页段无效，请填写 1–${pageStamps.value[key].length} 内的连续范围。`;
        return;
    }
    if (left.first === 1 && left.last === pageStamps.value.left.length
        && right.first === 1 && right.last === pageStamps.value.right.length) {
        restoreFullRange();
        return;
    }
    const originalPages = pageStamps.value.left.slice(left.first - 1, left.last);
    const revisedPages = pageStamps.value.right.slice(right.first - 1, right.last);
    pageRanges.value = { left, right };
    replacePairs(alignSelectedPages(originalPages, revisedPages, fullPairs));
    closeRange();
}

function restoreFullRange() {
    pageRanges.value = null;
    replacePairs(fullPairs);
    closeRange();
}

const opposite = ({ left, right }) => ({ left: right, right: left });
const reverseSearch = search => search ? { ...search, side: reverseComparisonSide(search.side) } : null;

/** 交换已加载的快照而不重新取件，保留同一物理页对、页段以及勾选与浏览记录。@author WangYunL */
function swapComparisonSides() {
    if (!documents || !pairs.value.length) return;
    inspectionSummary.value?.reset();
    pdfNoteDialog.value?.dismiss();
    reversed.value = !reversed.value;
    documents = opposite(documents);
    showSettings.value = opposite(showSettings.value);
    slideSections.value = opposite(slideSections.value);
    if (reviewProofs.value) reviewProofs.value = opposite(reviewProofs.value);
    reviewFilter.value = 'all';
    reviewNotice.value = '';
    pageStamps.value = opposite(pageStamps.value);
    workbookSheetRanges.value = opposite(workbookSheetRanges.value);
    pdfPageLabels.value = opposite(pdfPageLabels.value);
    if (pageRanges.value) pageRanges.value = opposite(pageRanges.value);
    Object.assign(rangeInput, opposite(rangeInput));
    Object.assign(manualPages, opposite(manualPages));
    jumpSide.value = reverseComparisonSide(jumpSide.value);
    outlineSide.value = reverseComparisonSide(outlineSide.value);
    outlineNotice.value = '';
    searchSide.value = reverseComparisonSide(searchSide.value);
    appliedSearch.value = reverseSearch(appliedSearch.value);
    pairFilter.value = reverseComparisonKind(pairFilter.value);
    fullPairs = fullPairs.map(reverseComparisonPair);
    pairs.value = pageRanges.value ? pairs.value.map(reverseComparisonPair) : fullPairs;
    selectedId.value = reverseComparisonPairId(selectedId.value);
    checkedPairIds.value = new Set([...checkedPairIds.value].map(reverseComparisonPairId));
    visits.value = visits.value.map(visit => ({
        ...visit, id: reverseComparisonPairId(visit.id), pairFilter: reverseComparisonKind(visit.pairFilter), search: reverseSearch(visit.search)
    }));
    if (manualPair.value) manualPair.value = reverseComparisonPair(manualPair.value);
    jumpError.value = '';
    rangeError.value = '';
    manualError.value = '';
}

function step(delta) {
    const next = filtered.value[selectedIndex.value + delta];
    if (next) selectPair(next.id);
}

/** 画布获得焦点后才接管翻阅组合键，沿用筛选结果、浏览历史及区域定位。@author WangYunL */
function handleReadingShortcut(event) {
    if (event.defaultPrevented || event.isComposing) return;
    const { key, altKey, shiftKey, ctrlKey, metaKey } = event;
    if (alternate.value && key === ' ' && !altKey && !shiftKey && !ctrlKey && !metaKey) {
        event.preventDefault();
        if (!event.repeat) visibleVersion.value = reverseComparisonSide(visibleVersion.value);
    } else if (altKey && !ctrlKey && !metaKey && (key === 'PageUp' || key === 'PageDown')) {
        event.preventDefault();
        if (event.repeat) return;
        const direction = key === 'PageUp' ? -1 : 1;
        if (shiftKey) locateRegion(direction);
        else if (!manualPair.value) step(direction);
    } else if (ctrlKey !== metaKey && !altKey && !shiftKey && (key === 'Home' || key === 'End')) {
        event.preventDefault();
        if (event.repeat || manualPair.value) return;
        const index = key === 'Home' ? 0 : filtered.value.length - 1;
        if (index !== selectedIndex.value && filtered.value[index]) selectPair(filtered.value[index].id);
    }
}

function focusReading() {
    reading.value?.focus({ preventScroll: true });
}

/** 缩放前记录光标在画布内的相对位置，布局更新后把同一内容移回光标附近。@author WangYunL */
async function zoomAtPointer(event) {
    if (!event.ctrlKey || event.altKey || event.shiftKey || event.metaKey || !event.deltaY || !event.cancelable) return;
    const canvas = event.target instanceof Element ? event.target.closest('.pdf-compare__canvas') : null;
    const viewer = reading.value;
    const side = canvas?.closest('[data-side]')?.dataset.side;
    const zone = paperZones[side];
    if (!viewer || !canvas || !zone) return;
    const before = canvas.getBoundingClientRect();
    if (!before.width || !before.height) return;
    event.preventDefault();
    if (handDragging.value) return;
    const index = zoomSteps.indexOf(zoom.value) - Math.sign(event.deltaY);
    const nextZoom = zoomSteps[index];
    if (nextZoom === undefined) return;
    const { clientX, clientY } = event;
    const xRatio = (clientX - before.left) / before.width;
    const yRatio = (clientY - before.top) / before.height;
    const pair = selectedPair.value;
    const layout = readingLayout.value;
    zoom.value = nextZoom;
    await nextTick();
    if (nextZoom === 'page') await nextTick();
    if (zoom.value !== nextZoom || pair !== selectedPair.value || layout !== readingLayout.value || !canvas.isConnected) return;
    const after = canvas.getBoundingClientRect();
    const horizontalOffset = after.left + xRatio * after.width - clientX;
    viewer.scrollTop += after.top + yRatio * after.height - clientY;
    if (overlay.value) {
        viewer.scrollLeft += horizontalOffset;
    } else {
        setHorizontalPosition(zone, zone.scrollLeft + horizontalOffset);
        lastHorizontalSide = side;
        alignHorizontal();
    }
}

function releaseRendered() {
    resetRegions();
    releaseComparisonPair(displayed);
    displayed = null;
}

/** 差异区域随当前高亮生成，重新计算时清除旧定位边框。@author WangYunL */
function resetRegions(next = []) {
    clearRegionOutlines();
    regions.value = next;
    regionIndex.value = -1;
    regionImageError.value = '';
}

function clearRegionOutlines() {
    for (const outline of regionOutlines) outline.remove();
    regionOutlines.length = 0;
}

/** 将公共像素区域裁到该侧纸张，在当前缩放下依旧使用对应坐标。@author WangYunL */
function outlineRegion(side, region) {
    const host = hosts[side];
    const canvas = displayed?.[side];
    if (!host || !canvas) return null;
    const style = comparisonRegionStyles(region, canvas);
    if (!style) return null;
    const outline = document.createElement('div');
    outline.className = 'pdf-pair__region';
    outline.setAttribute('aria-hidden', 'true');
    Object.assign(outline.style, style);
    host.append(outline);
    regionOutlines.push(outline);
    return outline;
}

function centerRegionHorizontally(container, outline) {
    const area = outline.getBoundingClientRect();
    const view = container.getBoundingClientRect();
    setHorizontalPosition(container, container.scrollLeft + area.left + area.width / 2 - view.left - container.clientWidth / 2);
}

function horizontalRange(zone) {
    return Math.max(0, zone.scrollWidth - zone.clientWidth);
}

/** 标记程序滚动，以免差异定位或联动回执反过来驱动源栏。@author WangYunL */
function setHorizontalPosition(zone, position) {
    const next = Math.min(horizontalRange(zone), Math.max(0, position));
    if (Math.abs(zone.scrollLeft - next) < 1) return;
    zone.scrollLeft = next;
    programmaticScroll.set(zone, zone.scrollLeft);
}

function alignHorizontal() {
    if (!linkedHorizontal.value || overlay.value || !canOverlay.value) return;
    const source = paperZones[lastHorizontalSide];
    const target = paperZones[reverseComparisonSide(lastHorizontalSide)];
    if (!source || !target) return;
    const sourceRange = horizontalRange(source);
    if (sourceRange) setHorizontalPosition(target, horizontalRange(target) * source.scrollLeft / sourceRange);
}

function syncHorizontal(side, event) {
    const zone = event.currentTarget;
    const expected = programmaticScroll.get(zone);
    programmaticScroll.delete(zone);
    if (expected !== undefined && Math.abs(expected - zone.scrollLeft) < 1) return;
    if (overlay.value || !canOverlay.value || !horizontalRange(zone)) return;
    lastHorizontalSide = side;
    alignHorizontal();
}

/** 只移动阅读区的滚动位置，导航按钮焦点与当前页对保持不变。@author WangYunL */
function locateRegion(offset) {
    selectRegion(regionIndex.value + offset);
}

/** 由总览选择时先确认仍是同一页，再复用逐处定位。@author WangYunL */
function locateMappedRegion({ pairId, index }) {
    if (selectedPair.value?.id === pairId) selectRegion(index);
}

/** 总览携带原清单中的组号，以便局部图与既有导出编号一致。@author WangYunL */
function showRegionMap() {
    const pair = selectedPair.value;
    const number = pair?.manual ? 1 : pairs.value.indexOf(pair) + 1;
    if (number) regionMap.value?.show(displayed, { pair, number }, regionIndex.value, highlight.value);
}

function selectRegion(index) {
    const region = regions.value[index];
    const viewer = reading.value;
    if (!region || !viewer) return;
    clearRegionOutlines();
    regionImageError.value = '';
    regionIndex.value = index;
    for (const side of ['left', 'right']) {
        const outline = outlineRegion(side, region);
        const zone = outline?.closest('.pdf-compare__paper-zone');
        if (!overlay.value && zone) centerRegionHorizontally(zone, outline);
    }
    const reference = regionOutlines[0];
    if (!reference) return;
    if (overlay.value) centerRegionHorizontally(viewer, reference);
    const area = reference.getBoundingClientRect();
    const view = viewer.getBoundingClientRect();
    viewer.scrollTop += area.top + area.height / 2 - view.top - viewer.clientHeight / 2;
}

/** 导出使用点击时的页和区域，翻页不会改变已经开始编码的图片。@author WangYunL */
async function downloadRegionImage() {
    const index = regionIndex.value;
    const region = regions.value[index];
    const pair = selectedPair.value;
    const number = pair?.manual ? 1 : pairs.value.indexOf(pair) + 1;
    const signal = preparation?.signal;
    if (regionImageBusy.value || !region || !displayed || !number || !signal || signal.aborted) return;
    regionImageBusy.value = true;
    regionImageError.value = '';
    const regionNumber = index + 1;
    const comparison = orderedComparison.value;
    try {
        const blob = await generatePdfComparisonRegionImage({
            group: { pair, number, regionNumber }, rendered: displayed,
            comparison, region, highlight: highlight.value, signal
        });
        if (signal.aborted) return;
        const path = comparisonExportName(comparison.revised.name, `-${comparisonGroupLabel({ pair, number })}-区域${regionNumber}.png`);
        downloadComparisonBlob(blob, path);
    } catch (failure) {
        if (!signal.aborted && selectedPair.value === pair && regionIndex.value === index) {
            regionImageError.value = message(failure, '无法生成区域对照图，请重试。');
        }
    } finally {
        if (!signal.aborted) regionImageBusy.value = false;
    }
}

function attach(result) {
    const width = Math.max(result.left?.width || 0, result.right?.width || 0, 1);
    for (const key of ['left', 'right']) {
        const canvas = result[key];
        const host = hosts[key];
        if (!canvas || !host) continue;
        host.style.width = `${canvas.width / width * 100}%`;
        host.replaceChildren(canvas);
        if (result[key + 'Mask']) host.append(result[key + 'Mask']);
    }
    measurePageFit();
}

/** 按两侧最大画布尺寸求同一比例，保留尺寸差异及差异标记的相对坐标。@author WangYunL */
function measurePageFit() {
    const viewer = reading.value;
    if (zoom.value !== 'page' || !viewer || !displayed) return;
    const width = Math.max(displayed.left?.width || 0, displayed.right?.width || 0);
    const height = Math.max(displayed.left?.height || 0, displayed.right?.height || 0);
    if (!width || !height) return;

    const headers = Array.from(viewer.querySelectorAll('.pdf-compare__side h2, .pdf-compare__overlay-labels'));
    const headerHeight = Math.max(0, ...headers.map(header => header.offsetHeight));
    const zones = Array.from(viewer.querySelectorAll('.pdf-compare__paper-zone'));
    const padding = zones.map(zone => getComputedStyle(zone));
    const verticalPadding = Math.max(0, ...padding.map(style => parseFloat(style.paddingTop) + parseFloat(style.paddingBottom)));
    const availableHeight = viewer.clientHeight - headerHeight - verticalPadding;
    const availableWidth = overlay.value ? viewer.clientWidth : Math.min(...zones.map((zone, index) =>
        zone.clientWidth - parseFloat(padding[index].paddingLeft) - parseFloat(padding[index].paddingRight)));
    fitWidth.value = Math.max(1, Math.floor(Math.min(availableWidth, availableHeight * width / height)));
}

async function draw(pair) {
    stopHandPan();
    drawingTask?.abort();
    releaseRendered();
    for (const host of Object.values(hosts)) host?.replaceChildren();
    drawing.value = false;
    renderMessage.value = '';
    renderedPixelChanges.value = null;
    if (!pair || !documents || !preparation || preparation.signal.aborted) return;
    const current = new AbortController();
    drawingTask = current;
    drawing.value = true;
    try {
        const rendered = await renderComparisonPair(documents, pair, current.signal, true, {
            locateRegions: true, tolerance: tolerance.value, bodyOnly: bodyOnly.value
        });
        if (current.signal.aborted) {
            releaseComparisonPair(rendered);
            return;
        }
        displayed = rendered;
        regions.value = rendered.regions;
        attach(rendered);
        renderedPixelChanges.value = rendered.changed;
        renderMessage.value = notices(pair, rendered.changed);
        await restoreLinkedRegion(pair, current.signal);
    } catch (reason) {
        if (!current.signal.aborted) renderMessage.value = message(reason, '当前页面无法显示，可切换页面重试。');
    } finally {
        if (drawingTask === current) drawing.value = false;
    }
}

/** 只替换当前双栏的遮罩和区域索引，保留原画布、缩放与阅读位置。@author WangYunL */
function refreshComparisonLayers() {
    if (!displayed?.left || !displayed.right) return;
    try {
        const layers = comparisonPixelLayers(displayed.left, displayed.right, {
            tolerance: tolerance.value, locateRegions: true, bodyOnly: bodyOnly.value
        });
        for (const side of ['left', 'right']) {
            const key = side + 'Mask';
            displayed[key]?.remove();
            releaseCanvas(displayed[key]);
            if (layers[key]) hosts[side]?.append(layers[key]);
        }
        Object.assign(displayed, layers);
        resetRegions(layers.regions);
        renderedPixelChanges.value = layers.changed;
        renderMessage.value = notices(selectedPair.value, layers.changed);
    } catch (failure) {
        renderMessage.value = message(failure, '无法更新画面高亮，请重试。');
    }
}

/** 报告沿用当前浏览器持有的 PDF 快照及原有的画面比较。@author WangYunL */
function renderForReport(pair, signal, highlightChanges) {
    return renderComparisonPair(documents, pair, signal, highlightChanges, { tolerance: tolerance.value, bodyOnly: bodyOnly.value });
}

/** 提取使用已载入的比较快照，交换方向后随画布一起换位。@author WangYunL */
function readSourcePages(side) {
    const pdf = documents?.[side];
    if (!pdf) throw new Error('比较快照已关闭，请重新打开比较。');
    return pdf.getData();
}

/** 缩略图从本次对照的已授权 PDF 快照生成，替换文件时随侧栏释放。@author WangYunL */
function readThumbnail(side, page, signal) {
    return renderPdfPageThumbnail(documents[side], page, 0, signal, { width: 150, height: 150 });
}

function notices(pair, changed) {
    if (presentation.value && (pair.noteState !== 'same' || pair.linksChanged || pair.transitionChanged || pair.animationChanged)
        && !pair.visualChanged && pair.state === 'changed'
        && !pair.visibilityChanged && !pair.moved) return '';
    if (pair.visibilityChanged) return '这张幻灯片的隐藏状态有变化。';
    if (pair.moved) return '这张幻灯片在共有内容中的顺序发生移动。';
    if (pair.sizeChanged) return '两侧页面尺寸有变化。';
    if (bodyOnly.value && !changed && pair.imageChanged) return '正文范围内未检出画面变化。';
    if (!changed && pair.textChanged) return '该页文字层有变化，当前渲染未见明显画面变化。';
    if (!changed && pair.state === 'changed') return '扫描发现该页有变化，可放大核对。';
    return '';
}

function stop() {
    exportDialog.value?.dismiss();
    pdfNoteDialog.value?.dismiss();
    inspectionSummary.value?.reset();
    drawingTask?.abort();
    preparation?.abort();
    releaseRendered();
    regionImageBusy.value = false;
    documents = null;
    reviewProofs.value = null;
}

/** 用实际页对和原清单序号打开个人备注。@author WangYunL */
function editPdfNote() {
    const pair = selectedPair.value;
    if (!reviewContext.value || !currentReviewId.value || !pair) return;
    const position = pairs.value.findIndex(item => item.id === pair.id) + 1;
    const label = '原稿' + pageName(pair.left, pair.leftHidden, 'left') + ' / 新版' + pageName(pair.right, pair.rightHidden, 'right');
    pdfNoteDialog.value?.show({ id: currentReviewId.value, label }, position);
}

function setReviewFilter(value) {
    if (!pdfReviewLoaded.value || !['all', 'pending', 'reviewed'].includes(value)) return;
    reviewFilter.value = value;
    applyFilter();
}

/** 以点击时的筛选结果为准；回执返回时不抢走用户后来选择的页。@author WangYunL */
async function reviewFiltered(reviewed) {
    const changeIds = reviewed ? filteredReviewIds.value.pending : filteredReviewIds.value.reviewed;
    if (!changeIds.length || !reviewContext.value) return;
    const id = selectedId.value;
    const before = reviewContext.value;
    reviewNotice.value = '';
    if (!await batchPdfReview({ changeIds, reviewed }) || reviewContext.value !== before) return;
    if (selectedId.value === id && !manualPair.value && selectedIndex.value < 0) applyFilter();
    reviewNotice.value = reviewed ? `已核对 ${changeIds.length} 组筛选结果。` : `已取消 ${changeIds.length} 组的核对。`;
}

/** 写入成功后才跳转；正在操作的另一页或另一份快照不受旧请求影响。@author WangYunL */
async function toggleCurrentReview(advance) {
    const status = reviewSummary.value;
    if (!status?.enabled || (advance && status.current)) return;
    const id = selectedId.value;
    const context = reviewContext.value;
    const activeFilter = reviewFilter.value;
    const search = appliedSearch.value;
    const kind = pairFilter.value;
    const onlyChanges = changedOnly.value;
    const scope = filtered.value;
    const index = selectedIndex.value;
    reviewNotice.value = '';
    const saved = await togglePdfReview(currentReviewId.value);
    if (!saved || context !== reviewContext.value || id !== selectedId.value || manualPair.value || activeFilter !== reviewFilter.value
        || search !== appliedSearch.value || kind !== pairFilter.value || onlyChanges !== changedOnly.value) return;
    if (advance) {
        const available = new Set(filtered.value.map(pair => pair.id));
        const next = [...scope.slice(index + 1), ...scope.slice(0, index)]
            .find(pair => available.has(pair.id) && pair.state !== 'same' && !reviewedPdfPages.value.has(pdfReviewId(pair)));
        if (next) {
            selectPair(next.id);
            return;
        }
    }
    if (selectedIndex.value < 0) applyFilter();
    if (advance) reviewNotice.value = '当前筛选范围没有待核对的差异组。';
}

watch(selectedPair, draw, { flush: 'post' });
watch(searchHits, () => {
    if (appliedSearch.value?.side === 'review-notes' && !manualPair.value && selectedIndex.value < 0) applyFilter();
});
watch([reading, zoom, overlay], ([viewer, mode], previous, onCleanup) => {
    fitWidth.value = null;
    if (!viewer || mode !== 'page') return;
    measurePageFit();
    const observer = new ResizeObserver(measurePageFit);
    observer.observe(viewer);
    for (const header of viewer.querySelectorAll('.pdf-compare__side h2, .pdf-compare__overlay-labels')) observer.observe(header);
    onCleanup(() => observer.disconnect());
}, { flush: 'post' });
watch([tolerance, bodyOnly], refreshComparisonLayers);
onMounted(() => { heading.value?.focus(); void prepare(); });
onBeforeUnmount(stop);
</script>

<style scoped>
/* 两份 PDF 共用滚动区域，页面清单单独滚动。@author WangYunL */
.pdf-compare { min-width: 0; min-height: 0; overflow: hidden; }
.pdf-compare--fullscreen { position: fixed; z-index: 2500; inset: 0; height: 100%; margin: 0; border: 0; border-radius: 0; }
.pdf-compare__fullscreen-error { flex-basis: 100%; margin: 0; }
.pdf-compare__toolbar h1 { margin: 0; font-size: 17px; }
.pdf-compare__print-scope { flex-basis: 100%; min-width: 0; margin: 0; color: var(--office-muted); overflow-wrap: anywhere; }
.pdf-compare__flag, .pdf-compare__nav, .pdf-compare__zoom { display: flex; align-items: center; gap: 6px; font-size: 13px; }
.pdf-compare__flag input { accent-color: var(--office-accent); }
.pdf-compare__region-tools { flex-wrap: wrap; }
.pdf-compare__error { color: var(--office-error); }
.pdf-compare__zoom select { padding: 5px; background: var(--office-surface); color: var(--office-ink); border: 1px solid var(--office-line); border-radius: 5px; }
.pdf-compare__sheet-jump select { max-width: min(255px, 55vw); }
.pdf-compare__page-label-select { max-width: min(255px, 55vw); }
.pdf-compare__transition { padding: 10px; border: 1px solid var(--office-line); }
.pdf-compare__transition h3 { margin: 0 0 6px; font-size: 14px; }
.pdf-compare__transition dl { margin: 0; display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 4px 10px; }
.pdf-compare__transition dd { margin: 0; overflow-wrap: anywhere; }
.pdf-compare__animation-summary { white-space: pre-line; }
.pdf-compare__jump { flex: 0 0 100%; display: flex; align-items: center; flex-wrap: wrap; gap: 7px; font-size: 13px; }
.pdf-compare__jump label { display: flex; align-items: center; gap: 5px; }
.pdf-compare__jump :is(input, select) { padding: 4px 6px; color: var(--office-ink); background: var(--office-surface); border: 1px solid var(--office-line); border-radius: 5px; }
.pdf-compare__jump input { width: 5em; }
.pdf-compare__search input { width: min(16rem, 60vw); }
.pdf-compare__jump [role="alert"] { color: var(--office-error); }
.pdf-compare__wipe { display: flex; align-items: center; gap: 6px; font-size: 13px; }
.pdf-compare__wipe input { width: min(115px, 32vw); accent-color: var(--office-accent); }
.pdf-compare__wipe span { min-width: 3ch; font-variant-numeric: tabular-nums; }
.pdf-compare__layout-note { color: var(--office-muted); font-size: 13px; }
.pdf-compare__wipe button[aria-pressed="true"] { color: var(--office-accent); border-color: var(--office-accent); }
.pdf-compare__workspace { display: grid; grid-template: minmax(0, 1fr) / minmax(0, 1fr); min-width: 0; min-height: 0; }
.pdf-compare__workspace.with-page-list { grid-template-columns: minmax(185px, 220px) minmax(0, 1fr); }
.pdf-compare__outline { display: flex; flex-direction: column; min-width: 0; min-height: 0; border-inline-end: 1px solid var(--office-line); }
.pdf-compare__outline-source { display: grid; gap: 4px; padding: 7px; font-size: 13px; }
.pdf-compare__outline-source select {
    min-width: 0; width: 100%; padding: 5px; color: var(--office-ink); background: var(--office-surface);
    border: 1px solid var(--office-line); border-radius: 5px;
}
.pdf-compare__outline-notice { margin: 0 7px 7px; }
.pdf-compare__outline :deep(.pdf-outline) { max-height: none; min-height: 0; border: 0; }
.pdf-compare__reading { position: relative; min-width: 0; min-height: 0; overflow: auto; background: var(--office-page); }
.is-hand-pan .pdf-compare__canvas { cursor: grab; user-select: none; }
.pdf-compare__reading.is-panning, .is-panning .pdf-compare__canvas { cursor: grabbing; user-select: none; }
.pdf-compare__pair { min-width: 36rem; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); align-items: stretch; }
.pdf-compare__pair.fit-page { min-width: 0; }
.fit-page .pdf-compare__paper-zone { min-height: 0; }
.fit-page .pdf-compare__paper { margin-inline: auto; }
.pdf-compare__side { min-width: 0; }
.pdf-compare__side + .pdf-compare__side { border-inline-start: 1px solid var(--office-line); }
.pdf-compare__side h2 { position: sticky; top: 0; z-index: 1; margin: 0; display: flex; gap: 6px; align-items: baseline; padding: 8px 10px; border-bottom: 1px solid var(--office-line); background: var(--office-surface); font-size: 14px; }
.pdf-compare__side h2 span { min-width: 0; flex: 1; overflow-wrap: anywhere; }
.pdf-compare__side h2 :is(strong, small) { flex-shrink: 0; }
.pdf-compare__paper-zone { min-width: 0; min-height: 180px; overflow-x: auto; padding: 12px; }
.pdf-compare__canvas { position: relative; }
.pdf-compare__canvas :deep(canvas) { display: block; width: 100%; height: auto; background: #fff; }
.pdf-compare__canvas :deep(.pdf-pair__mask) { position: absolute; inset: 0; background: transparent; pointer-events: none; }
.pdf-compare__canvas :deep(.pdf-pair__region) {
    box-sizing: border-box; position: absolute; border: 2px solid var(--el-color-primary);
    box-shadow: 0 0 0 1px white; pointer-events: none;
}
.without-highlight :deep(.pdf-pair__mask) { display: none; }
.is-mask-only .pdf-compare__canvas { background: #fff; }
.is-mask-only :deep(canvas:not(.pdf-pair__mask)) { opacity: 0; }
/* 让两页使用同一比例及左上角，同一个分界同时作用于画布和标记。@author WangYunL */
.pdf-compare__overlay-labels {
    position: sticky; top: 0; left: 0; z-index: 2; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px; padding: 8px 12px; background: var(--office-surface); border-bottom: 1px solid var(--office-line);
    font-size: 13px; overflow-wrap: anywhere;
}
.pdf-compare__overlay-labels span:last-child { text-align: end; }
.pdf-compare__pair.is-overlay { position: relative; min-width: 0; grid-template-columns: minmax(0, 1fr); }
.pdf-compare__pair.is-overlay.fit-page { margin-inline: auto; }
.is-overlay .pdf-compare__side { grid-area: 1 / 1; border: 0; }
.is-overlay .pdf-compare__paper-zone { overflow: visible; min-height: 0; padding: 0; }
.is-overlay [data-side="right"] { clip-path: inset(0 0 0 var(--pdf-wipe-divider)); background: var(--office-page); }
.is-blend [data-side="right"] { clip-path: none; opacity: var(--pdf-blend-opacity); }
.is-alternate [data-side="right"] { clip-path: none; }
.is-alternate .is-version-hidden { visibility: hidden; }
.is-overlay.show-divider::after {
    position: absolute; inset: 0 auto 0 var(--pdf-wipe-divider); content: ''; width: 2px;
    transform: translateX(-1px); background: var(--office-accent); pointer-events: none;
}
.pdf-compare__render-note { position: sticky; bottom: 0; margin: 0; padding: 5px 9px; background: var(--office-surface); color: var(--office-muted); }
.pdf-compare__message { color: var(--office-muted); text-align: center; padding: 25px 8px; }
.pdf-compare__missing { color: var(--office-muted); text-align: center; }
@media (max-width: 760px) {
    .pdf-compare__workspace.with-page-list { grid-template: minmax(0, 24dvh) minmax(0, 1fr) / minmax(0, 1fr); }
}
</style>
