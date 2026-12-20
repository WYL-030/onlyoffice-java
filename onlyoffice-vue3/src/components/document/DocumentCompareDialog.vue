<template>
    <ElDialog v-model="visible" :title="title" class="document-dialog"
        width="min(740px, calc(100% - 28px))" append-to-body align-center>
        <form class="compare-form" @submit.prevent="preview">
            <RecentWordComparisonPicker v-if="visible && fileType === 'docx'" :files="files" :anchor="recentAnchor" @select="applyRecentPair" />
            <div class="compare-fields">
                <template v-for="field in fields" :key="field.key">
                    <div class="compare-field" :class="'compare-field--' + field.key">
                        <div class="compare-field__heading">
                            <label :for="fieldId(field.key)">{{ field.label }}</label>
                            <span class="compare-field__mark">{{ field.mark }}</span>
                        </div>
                        <label v-if="directoryReady && selectedFiles[field.other]" class="compare-field__folder"
                            :title="pathFor(selectedFiles[field.other]) || '文件库根目录'">
                            <input v-model="sameDirectory[field.key]" type="checkbox">
                            仅显示与{{ field.key === 'original' ? '新版' : '原稿' }}同目录的文件
                        </label>
                        <ElSelect :id="fieldId(field.key)" :model-value="selectedFiles[field.key]?.id || ''"
                            filterable clearable fit-input-width popper-class="compare-file-popper" :aria-label="field.label" :disabled="!files.length"
                            :placeholder="'按文件名或目录搜索'" no-match-text="没有匹配的文档"
                            :no-data-text="directoryScope(field.key) ? '该目录没有符合条件的文档' : (queries[field.key] ? '没有匹配的文档' : `暂无 ${formatLabel} 文档`)"
                            :filter-method="value => queries[field.key] = value"
                            @visible-change="opened => { if (!opened) queries[field.key] = ''; }"
                            @update:model-value="selectFile(field.key, $event || '')">
                            <template #label>更换{{ field.label }}</template>
                            <ElOption v-for="file in candidates[field.key]" :key="file.id" :label="file.name" :value="file.id"
                                :disabled="(!versionSelectable && file.id === selection[field.other]) || (mixed && file.fileType === selectedFiles[field.other]?.fileType)"
                                class="compare-option" :title="file.name">
                                <span class="compare-option__name" dir="auto"><template
                                        v-for="(piece, index) in matchPieces(file.name, candidatePatterns[field.key])" :key="index"><mark
                                            v-if="index % 2">{{ piece }}</mark><template v-else>{{ piece }}</template></template></span>
                                <span v-if="pathFor(file)" class="compare-option__meta" dir="auto"><template
                                        v-for="(piece, index) in matchPieces(pathFor(file), candidatePatterns[field.key])" :key="index"><mark
                                            v-if="index % 2">{{ piece }}</mark><template v-else>{{ piece }}</template></template></span>
                                <span class="compare-option__meta">
                                    {{ formatDate(file.updatedAt) }} · {{ formatSize(file.size) }}
                                    <template v-if="suggestionLabels[field.key].has(file.id)">
                                        · {{ suggestionLabels[field.key].get(file.id) }}
                                    </template>
                                </span>
                            </ElOption>
                        </ElSelect>
                        <div v-if="selectedFiles[field.key]" class="compare-field__selection" role="group" :aria-label="field.label + '已选文件'">
                            <strong class="compare-field__name" dir="auto">{{ selectedFiles[field.key].name }}</strong>
                            <span v-if="pathFor(selectedFiles[field.key])" class="compare-field__meta">{{ pathFor(selectedFiles[field.key]) }}</span>
                            <span class="compare-field__meta">
                                {{ formatDate(selectedFiles[field.key].updatedAt) }} · {{ formatSize(selectedFiles[field.key].size) }}
                            </span>
                            <ComparisonVersionPicker v-if="visible && versionSelectable && selectedFiles[field.key].fileType !== 'pdf'"
                                :key="selectedFiles[field.key].id"
                                v-model="revisions[field.key]" :file-id="selectedFiles[field.key].id" :side-label="field.label" />
                            <ElButton native-type="button" link type="primary"
                                @click="sourcePreview.show(field.key, comparisonSources)">核对{{ field.label }}</ElButton>
                        </div>
                    </div>
                    <ElButton v-if="field.key === 'original'" class="compare-swap" native-type="button"
                        circle :icon="Switch" :disabled="!comparison" aria-label="交换原稿和新版" title="交换原稿和新版"
                        @click="swapFiles" />
                </template>
            </div>
            <div v-if="mixedWorkbook && workbookId" class="compare-print">
                <p v-if="printLoading" role="status">正在读取 Excel 的可打印工作表…</p>
                <label v-else-if="printSheets.length">Excel 打印范围
                    <select v-model="printScope" aria-label="Excel 打印范围">
                        <option v-for="sheet in printSheets" :key="sheet" :value="sheet">{{ sheet }}</option>
                        <option v-if="printSheets.length >= 2 && printSheets.length <= batchSheetLimit" :value="allSheets">全部可见工作表</option>
                        <option v-if="printSheets.length >= 2" :value="selectedSheets">指定工作表</option>
                    </select>
                </label>
                <p v-else-if="!printError" role="status">工作簿没有可打印的工作表。</p>
                <div v-if="printError" role="alert" class="document-dialog__error">
                    {{ printError }} <ElButton native-type="button" link @click="printRetry++">重试</ElButton>
                </div>
                <fieldset v-if="printScope === selectedSheets && !printLoading" class="compare-print__sheets">
                    <legend>选择要对照的工作表</legend>
                    <p class="form-help" role="status">已选 {{ chosenSheets.length }} / {{ batchSheetLimit }} 张</p>
                    <div>
                        <label v-for="sheet in printSheets" :key="sheet">
                            <input v-model="chosenSheets" type="checkbox" :value="sheet" @change="removeFromOrder(sheet, $event.target.checked)"
                                :disabled="chosenSheets.length >= batchSheetLimit && !chosenSheets.includes(sheet)" />
                            <span>{{ sheet }}</span>
                        </label>
                    </div>
                    <details v-if="orderedSheets.length > 1" class="compare-print__order">
                        <summary>调整对照顺序</summary>
                        <ol aria-label="工作表对照顺序">
                            <li v-for="(sheet, index) in orderedSheets" :key="sheet">
                                <div>
                                    <span>{{ sheet }}</span>
                                    <ElButton native-type="button" link :aria-label="'上移 ' + sheet" :disabled="index === 0"
                                        @click="moveSheet(index, -1)">上移</ElButton>
                                    <ElButton native-type="button" link :aria-label="'下移 ' + sheet" :disabled="index === orderedSheets.length - 1"
                                        @click="moveSheet(index, 1)">下移</ElButton>
                                </div>
                            </li>
                        </ol>
                        <ElButton v-if="sheetOrder" native-type="button" link @click="sheetOrder = null">恢复工作簿顺序</ElButton>
                    </details>
                </fieldset>
                <details v-if="activePrintSheets.length && !printLoading" class="compare-print__areas">
                    <summary>限定打印区域</summary>
                    <p class="form-help">留空时沿用工作表保存的打印范围。</p>
                    <label v-for="sheet in activePrintSheets" :key="sheet">
                        <span>{{ sheet }}</span>
                        <input :aria-label="sheet + ' 打印区域'" :value="printAreas.get(sheet) || ''" maxlength="28"
                            :aria-invalid="Boolean(printAreaError(sheet))" placeholder="例如 B2:F20"
                            @input="setPrintArea(sheet, $event.target.value)" />
                        <span v-if="printAreaError(sheet)" class="document-dialog__error">{{ printAreaError(sheet) }}</span>
                    </label>
                </details>
                <details v-if="activePrintSheets.length && !printLoading" class="compare-print__layout">
                    <summary>调整打印版式</summary>
                    <div class="compare-print__layout-options">
                        <fieldset v-for="sheet in activePrintSheets" :key="sheet">
                            <legend>{{ sheet }}</legend>
                            <WorkbookPrintLayoutFields :sheet="sheet" :model-value="printLayouts.get(sheet) || {}"
                                @update:model-value="setPrintLayout(sheet, $event)" />
                        </fieldset>
                    </div>
                </details>
                <WorkbookComparisonPrintPreview v-if="visible && printSource" :plan="workbookPreviewPlan"
                    :cached-pdf="preparedPrintPdf" @prepared="rememberPrintPdf" />
            </div>
            <div v-if="!comparison" class="compare-upload">
                <span v-if="versionSelectable && selectedFiles.original && selectedFiles.revised" role="status">请选择不同的文件或不同的版本。</span>
                <span v-else-if="mixed" role="status">请选择一份 {{ officeLabel }} 和一份 PDF。</span>
                <span v-else-if="files.length < 2" role="status">
                    {{ files.length ? `还需要一份 ${formatLabel} 才能比较。` : `文件库中还没有可比较的 ${formatLabel}。` }}
                </span>
                <ElButton v-if="!mixed" link native-type="button" type="primary" @click="emit('upload')">上传 {{ formatLabel }}</ElButton>
                <ElButton v-for="type in mixedUploadTypes" :key="type" link native-type="button" type="primary" @click="emit('upload', type)">
                    补传 {{ type === 'pdf' ? 'PDF' : officeLabel }}
                </ElButton>
            </div>
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <ComparisonContentCheck v-if="visible && comparison && !mixed" :comparison="comparison"
                :source-stamp="contentSourceStamp" />
            <div class="document-dialog__footer compare-actions">
                <ElButton native-type="button" @click="visible = false">关闭</ElButton>
                <ElButton native-type="button" :disabled="!selection.original && !selection.revised" @click="clearSelection">清空选稿</ElButton>
                <ElButton v-if="fileType === 'xlsx'" native-type="button" :disabled="!selectedFiles.original" @click="compareWorkbookSheets">
                    比较原表中的工作表
                </ElButton>
                <ComparisonDownloadButton v-if="visible && fileType === 'docx'" :comparison="comparison" @error="error = $event" />
                <ElButton ref="previewButton" type="primary" native-type="submit" :disabled="!comparison || (mixedWorkbook && !printSource)">预览差异</ElButton>
            </div>
        </form>
        <CompareSelectionPreview v-if="visible" ref="sourcePreview" :file-type="fileType" />
    </ElDialog>
</template>

<script setup>
import { computed, nextTick, reactive, ref, shallowRef, watch } from 'vue';
import { ElButton, ElDialog, ElOption, ElSelect } from 'element-plus';
import { Switch } from '@element-plus/icons-vue';
import { formatDate, formatSize } from '@/utils/format.js';
import { libraryFolderPath, libraryRoot } from '@/hooks/useLibraryFolders.js';
import { normalizeComparisonSearchWidth } from '@/utils/comparisonChangeSearch.js';
import { suggestComparisonFiles } from '@/utils/comparisonFileSuggestions.js';
import ComparisonDownloadButton from './ComparisonDownloadButton.vue';
import ComparisonContentCheck from './ComparisonContentCheck.vue';
import RecentWordComparisonPicker from './RecentWordComparisonPicker.vue';
import CompareSelectionPreview from './WordCompareSelectionPreview.vue';
import ComparisonVersionPicker from './WordComparisonVersionPicker.vue';
import WorkbookPrintLayoutFields from './WorkbookPrintLayoutFields.vue';
import WorkbookComparisonPrintPreview from './WorkbookComparisonPrintPreview.vue';
import { pdfComparisonFormat } from '@/utils/documentFormats.js';
import { workbookPrintAreaError } from '@/utils/workbookPrintOptions.js';
import { encode, message, request } from '@/api/http.js';

/** 两端按文件名筛选，分别展示原稿和新版；比较与下载共用有序文件对。@author WangYunL */
const props = defineProps({
    documents: { type: Array, default: () => [] },
    pending: { type: Array, default: () => [] },
    folders: { type: Array, default: () => [] },
    locations: { type: Object, default: () => ({}) },
    directoryReady: Boolean,
    fileType: { type: String, default: 'docx' }
});
const emit = defineEmits(['open', 'upload']);
const visible = ref(false);
const previewButton = ref(null);
const sourcePreview = ref(null);
const error = ref('');
let acceptReplacement;
const selection = reactive({ original: '', revised: '' });
const revisions = reactive({ original: null, revised: null });
const recentAnchor = ref('');
const formatTitles = { docx: '比较 Word 文档', pdf: '比较 PDF 文档', xlsx: '比较 Excel 工作簿',
    pptx: '比较 PPTX 幻灯片', 'pptx-pdf': '比较 PPTX 与 PDF', 'docx-pdf': '比较 Word 与 PDF', 'xlsx-pdf': '比较 Excel 与 PDF' };
const title = computed(() => formatTitles[props.fileType]);
const mixedOffice = computed(() => ({ 'pptx-pdf': 'pptx', 'docx-pdf': 'docx', 'xlsx-pdf': 'xlsx' }[props.fileType]));
const mixed = computed(() => Boolean(mixedOffice.value));
const versionSelectable = computed(() => mixed.value || ['docx', 'xlsx', 'pptx'].includes(props.fileType));
const officeLabel = computed(() => ({ docx: 'Word', xlsx: 'Excel', pptx: 'PPTX' }[mixedOffice.value]));
const formatLabel = computed(() => mixed.value ? officeLabel.value + ' 或 PDF' : props.fileType.toUpperCase());
const fields = [
    { key: 'original', other: 'revised', label: '原稿', mark: '仅原稿有 · 删除' },
    { key: 'revised', other: 'original', label: '新版', mark: '仅新版有 · 新增' }
];
const files = computed(() => props.documents.filter(file =>
    (mixed.value ? [mixedOffice.value, 'pdf'].includes(file.fileType) : file.fileType === props.fileType) && !props.pending.includes(file.id)));
/** 复用文件库的可见目录信息，帮助区分名称完全相同的候选文件。@author WangYunL */
const folderById = computed(() => new Map(props.folders.map(folder => [folder.id, folder])));
const folderNames = computed(() => new Map(props.folders.map(folder =>
    [folder.id, libraryFolderPath(folder.id, folderById.value).map(part => part.name).join(' / ')])));
const pathFor = file => folderNames.value.get(props.locations[file.id]) || '';
const queries = reactive({ original: '', revised: '' });
const sameDirectory = reactive({ original: false, revised: false });
const queryWords = computed(() => Object.fromEntries(fields.map(({ key }) => [
    key, normalizeComparisonSearchWidth(queries[key]).toLocaleLowerCase().split(/[\s/\\]+/u).filter(Boolean)
])));
const matchedFiles = computed(() => Object.fromEntries(fields.map(({ key }) => [key, matchFiles(queryWords.value[key], directoryScope(key))])));
const suggestions = computed(() => Object.fromEntries(fields.map(({ key, other }) => {
    const peer = selectedFiles.value[other];
    const suggested = queryWords.value[key].length || selectedFiles.value[key] ? [] : suggestComparisonFiles(
        matchedFiles.value[key], peer, directoryOf, file => !mixed.value || file.fileType !== peer.fileType
    );
    return [key, suggested];
})));
const suggestionLabels = computed(() => Object.fromEntries(fields.map(({ key }) => [
    key, new Map(suggestions.value[key].map(({ id, label }) => [id, label]))
])));
const candidates = computed(() => Object.fromEntries(fields.map(({ key }) => {
    const matched = matchedFiles.value[key];
    const suggested = suggestions.value[key];
    if (!suggested.length) return [key, matched];
    const byId = new Map(matched.map(file => [file.id, file]));
    return [key, [...suggested.map(({ id }) => byId.get(id)), ...matched.filter(file => !suggestionLabels.value[key].has(file.id))]];
})));

/** 将查询词按普通文字匹配，文件名和目录始终由 Vue 作为文本渲染。@author WangYunL */
const candidatePatterns = computed(() => Object.fromEntries(fields.map(({ key }) => {
    const words = [...new Set(queryWords.value[key])].sort((a, b) => b.length - a.length);
    const literal = words.map(word => word.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|');
    return [key, literal ? new RegExp(literal, 'giu') : null];
})));

function matchPieces(value, pattern) {
    if (!pattern) return [value];
    const pieces = [];
    let offset = 0;
    for (const match of normalizeComparisonSearchWidth(value).matchAll(pattern)) {
        const end = match.index + match[0].length;
        pieces.push(value.slice(offset, match.index), value.slice(match.index, end));
        offset = end;
    }
    pieces.push(value.slice(offset));
    return pieces;
}

/** 按目录 ID 比较直属父目录，只有目录已读就绪时才将无位置记录视为根目录。@author WangYunL */
const directoryOf = file => props.locations[file.id] || libraryRoot;

function directoryScope(side) {
    const peer = selectedFiles.value[side === 'original' ? 'revised' : 'original'];
    return props.directoryReady && sameDirectory[side] && peer ? directoryOf(peer) : '';
}

/** 同目录范围与已有的文件名、路径关键词叠加。@author WangYunL */
function matchFiles(words, directory) {
    if (!directory && !words.length) return files.value;
    return files.value.filter(file => {
        if (directory && directoryOf(file) !== directory) return false;
        const searchable = normalizeComparisonSearchWidth(file.name + ' ' + pathFor(file)).toLocaleLowerCase();
        return words.every(word => searchable.includes(word));
    });
}

const selectedFiles = computed(() => ({
    original: files.value.find(file => file.id === selection.original),
    revised: files.value.find(file => file.id === selection.revised)
}));
/** 区分文件库条目与实际选中的归档快照，预览和比较共用同一来源。@author WangYunL */
const comparisonSources = computed(() => Object.fromEntries(fields.map(({ key }) => {
    const file = selectedFiles.value[key];
    const revision = revisions[key];
    return [key, file && {
        ...file,
        id: revision?.fileId || file.id,
        revisionId: revision?.digest,
        name: revision ? revision.label + ' · ' + file.name : file.name
    }];
})));
/** 已选一侧时，只允许补传与该侧配对的另一种格式。@author WangYunL */
const mixedUploadTypes = computed(() => {
    if (!mixed.value) return [];
    const selected = Object.values(selectedFiles.value).filter(Boolean).map(file => file.fileType);
    return [mixedOffice.value, 'pdf'].filter(type => !selected.includes(type));
});
const mixedWorkbook = computed(() => props.fileType === 'xlsx-pdf');
const workbookSource = computed(() => Object.values(comparisonSources.value).find(file => file?.fileType === 'xlsx'));
const workbookId = computed(() => workbookSource.value?.id);
const workbookArchive = computed(() => workbookSource.value?.revisionId);
const printReport = shallowRef(null);
const printScope = ref('');
const printRetry = ref(0);
const printLoading = ref(false);
const printError = ref('');
const allSheets = Symbol('all-print-sheets');
const selectedSheets = Symbol('selected-print-sheets');
const chosenSheets = ref([]);
const sheetOrder = shallowRef(null);
const printAreas = shallowRef(new Map());
const printLayouts = shallowRef(new Map());
const batchSheetLimit = 12;
let rememberedPrint;
const printSheets = computed(() => printReport.value?.sheets.filter(sheet => sheet.visibility === 'VISIBLE').map(sheet => sheet.name) || []);
const orderedSheets = computed(() => {
    const selected = printSheets.value.filter(sheet => chosenSheets.value.includes(sheet));
    if (!sheetOrder.value) return selected;
    const ordered = sheetOrder.value.filter(sheet => selected.includes(sheet));
    return [...ordered, ...selected.filter(sheet => !ordered.includes(sheet))];
});
const activePrintSheets = computed(() => {
    const scope = printScope.value;
    return scope === selectedSheets ? orderedSheets.value : printSheets.value.filter(sheet => scope === allSheets || sheet === scope);
});
const printSource = computed(() => {
    if (!printReport.value?.revision || printLoading.value) return null;
    const sheets = activePrintSheets.value;
    if (!sheets.length || sheets.length > batchSheetLimit || sheets.some(printAreaError)) return null;
    const ranges = sheets.map(sheet => (printAreas.value.get(sheet) || '').trim().toUpperCase());
    const layouts = sheets.map(sheet => printLayouts.value.get(sheet) || null);
    const label = sheets.length > 1
        ? `${printScope.value === allSheets ? '全部可见工作表' : '已选工作表'}（${sheets.length} 张）` : sheets[0];
    return {
        revision: printReport.value.revision, sheets, label,
        ranges: ranges.some(Boolean) ? ranges : undefined, layouts: layouts.some(Boolean) ? layouts : undefined
    };
});
const workbookPreviewPlan = computed(() => workbookSource.value && printSource.value
    ? { file: workbookSource.value, settings: printSource.value } : null);
const preparedPrint = shallowRef(null);
const preparedPrintPdf = computed(() => preparedPrint.value?.plan === workbookPreviewPlan.value ? preparedPrint.value?.pdf : undefined);

/** 只复用与当前源文件和打印方案完全相同的预览字节。@author WangYunL */
function rememberPrintPdf(plan, pdf) {
    if (plan === workbookPreviewPlan.value) preparedPrint.value = { plan, pdf };
}

watch(workbookPreviewPlan, () => { preparedPrint.value = null; }, { flush: 'sync' });
watch(visible, opened => { if (!opened) preparedPrint.value = null; }, { flush: 'sync' });

/** 打印范围仅在相同工作簿和打印版本内复用。@author WangYunL */
watch([printScope, chosenSheets, sheetOrder, printAreas, printLayouts], ([scope, selected, order, areas, layouts]) => {
    const revision = printReport.value?.revision;
    if (scope && revision) rememberedPrint = {
        id: workbookId.value, archive: workbookArchive.value, revision, scope, selected: [...selected], order, areas, layouts
    };
}, { flush: 'sync' });

/** 获取已保存的打印设置及版本，从可见工作表中选择本次比较范围。@author WangYunL */
watch([visible, workbookId, workbookArchive, printRetry], async ([opened, id, archive], _, onCleanup) => {
    printReport.value = null;
    printScope.value = '';
    chosenSheets.value = [];
    sheetOrder.value = null;
    printAreas.value = new Map();
    printLayouts.value = new Map();
    printError.value = '';
    printLoading.value = false;
    if (!opened || !mixedWorkbook.value || !id) return;
    const controller = new AbortController();
    const { signal } = controller;
    onCleanup(() => controller.abort());
    printLoading.value = true;
    try {
        const versionQuery = archive ? `?revisionId=${encode(archive)}` : '';
        const result = await request(`documents/${encode(id)}/workbook-print${versionQuery}`, { signal });
        if (signal.aborted) return;
        if (!result?.revision || !Array.isArray(result.sheets)) throw new Error('未取得 Excel 打印设置。');
        printReport.value = result;
        const previous = rememberedPrint;
        const sameSource = previous?.id === id && previous.archive === archive && previous.revision === result.revision;
        const scope = sameSource ? previous.scope : '';
        const canUseScope = scope === allSheets ? printSheets.value.length >= 2 && printSheets.value.length <= batchSheetLimit
            : scope === selectedSheets ? printSheets.value.length >= 2 : printSheets.value.includes(scope);
        if (sameSource) {
            chosenSheets.value = printSheets.value.filter(sheet => previous.selected.includes(sheet)).slice(0, batchSheetLimit);
            sheetOrder.value = previous.order;
            printAreas.value = previous.areas;
            printLayouts.value = previous.layouts;
        }
        printScope.value = canUseScope ? scope : printSheets.value[0] || '';
    } catch (failure) {
        if (!signal.aborted) printError.value = message(failure, '无法读取 Excel 打印设置。');
    } finally {
        if (!signal.aborted) printLoading.value = false;
    }
});
/** 默认按工作簿顺序，用户调整后新勾选的表放到队尾。@author WangYunL */
function moveSheet(index, direction) {
    const next = [...orderedSheets.value];
    const destination = index + direction;
    if (destination < 0 || destination >= next.length) return;
    [next[index], next[destination]] = [next[destination], next[index]];
    sheetOrder.value = next;
}

function removeFromOrder(sheet, checked) {
    if (!checked && sheetOrder.value) sheetOrder.value = sheetOrder.value.filter(value => value !== sheet);
}

function printAreaError(sheet) {
    return workbookPrintAreaError(printAreas.value.get(sheet));
}

/** 临时打印范围与指定的表名关联，排序后仍对应同一张表。@author WangYunL */
function setPrintArea(sheet, value) {
    const next = new Map(printAreas.value);
    if (value) next.set(sheet, value);
    else next.delete(sheet);
    printAreas.value = next;
}

/** 临时版式同样以工作表名为键，避免在调整渲染顺序时错用。@author WangYunL */
function setPrintLayout(sheet, layout) {
    const next = new Map(printLayouts.value);
    if (Object.keys(layout).length) next.set(sheet, layout);
    else next.delete(sheet);
    printLayouts.value = next;
}
const comparison = computed(() => {
    const { original, revised } = comparisonSources.value;
    if (!original || !revised || (original.id === revised.id && original.revisionId === revised.revisionId)) return null;
    if (mixed.value && pdfComparisonFormat(original.fileType, revised.fileType) !== props.fileType) return null;
    const pair = {
        originalFileId: original.id, revisedFileId: revised.id, originalName: original.name, revisedName: revised.name,
        originalRevisionId: original.revisionId, revisedRevisionId: revised.revisionId
    };
    if (props.fileType === 'docx') {
        return { ...pair,
            outputName: original.revisionId || revised.revisionId ? selectedFiles.value.revised.name : undefined,
            catalogSelection: Object.fromEntries(fields.map(({ key }) => [key, {
                fileId: selectedFiles.value[key].id, name: selectedFiles.value[key].name, revision: revisions[key]
            }])) };
    }
    return pair;
});
const contentSourceStamp = computed(() => fields.map(({ key }) => {
    const file = selectedFiles.value[key];
    return file ? `${file.id}/${file.updatedAt}/${file.size}` : '';
}).join('|'));

watch([selection, revisions], () => { error.value = ''; });
watch(visible, value => { if (!value) acceptReplacement = undefined; });
// 文件保存中或被移除时释放原来的位置；刚上传而尚未出现在列表中的标识留给下次刷新。@author WangYunL
watch(files, (current, previous) => {
    for (const { key } of fields) {
        const id = selection[key];
        if (id && previous.some(file => file.id === id) && !current.some(file => file.id === id)) selectFile(key, '');
    }
});

const fieldId = key => 'compare-' + (props.fileType === 'docx' ? '' : props.fileType + '-') + key;

function selectFile(side, id) {
    if (selection[side] !== id) revisions[side] = null;
    selection[side] = id;
    if (!id) sameDirectory[side === 'original' ? 'revised' : 'original'] = false;
}

/** 明确开始新一组选稿时清空版本引用、目录筛选和打印范围。@author WangYunL */
function clearSelection() {
    for (const { key } of fields) {
        selectFile(key, '');
        queries[key] = '';
    }
    rememberedPrint = undefined;
    recentAnchor.value = '';
    error.value = '';
}

/** 对调两份文件的比较方向，同时更新预览和下载参数。@author WangYunL */
function swapFiles() {
    if (!comparison.value) return;
    const original = selection.original;
    selection.original = selection.revised;
    selection.revised = original;
    const revision = revisions.original;
    revisions.original = revisions.revised;
    revisions.revised = revision;
}

/** 应用最近组合只更改选稿，预览或下载仍由用户确认发起。@author WangYunL */
async function applyRecentPair(original, revised) {
    if (original === revised || ![original, revised].every(id => files.value.some(file => file.id === id))) {
        error.value = '该组合的文件已变化，请重新选稿。';
        return;
    }
    queries.original = '';
    queries.revised = '';
    selection.original = original;
    selection.revised = revised;
    revisions.original = null;
    revisions.revised = null;
    await nextTick();
    previewButton.value?.ref?.focus();
}

/** 按文件格式打开独立只读视图，原有 Word 参数和 PDF 来源对象均保持原样。@author WangYunL */
function preview() {
    const pair = comparison.value;
    if (!pair || (mixedWorkbook.value && !printSource.value)) return;
    const targets = {
        docx: { comparison: pair }, pdf: { pdfComparison: selectedFiles.value }, xlsx: { workbookComparison: pair },
        pptx: { pdfComparison: { ...comparisonSources.value, presentation: true } },
        'pptx-pdf': { pdfComparison: { ...comparisonSources.value, mixedPresentation: true } },
        'docx-pdf': { pdfComparison: { ...comparisonSources.value, mixedWord: true } },
        'xlsx-pdf': { pdfComparison: {
            ...comparisonSources.value, workbookPrintSource: { ...printSource.value, previewPdf: preparedPrintPdf.value }
        } }
    };
    const launch = {
        title: pair.originalName + ' → ' + pair.revisedName,
        source: { fileId: selectedFiles.value.original.id },
        ...targets[props.fileType],
        mode: 'view', layout: 'full'
    };
    if (acceptReplacement && !acceptReplacement(launch)) {
        error.value = '当前比较或文件状态已变化，请重新选稿。';
        return;
    }
    visible.value = false;
    if (!acceptReplacement) emit('open', launch);
}

/** 同一工作簿先进入工作表选稿，确认不同工作表后再比较。@author WangYunL */
function compareWorkbookSheets() {
    const file = comparisonSources.value.original;
    if (!file || props.fileType !== 'xlsx') return;
    visible.value = false;
    emit('open', {
        title: file.name, source: { fileId: selectedFiles.value.original.id }, mode: 'view', layout: 'full',
        workbookComparison: {
            originalFileId: file.id, revisedFileId: file.id, originalName: file.name, revisedName: file.name,
            originalRevisionId: file.revisionId, revisedRevisionId: file.revisionId
        }
    });
}

/** 行内入口指定原稿，版本记录可同时预选两侧，仍使用同一可见文件范围。@author WangYunL */
function show(originalFileId, revisedFileId, accept) {
    acceptReplacement = typeof accept === 'function' ? accept : undefined;
    queries.original = '';
    queries.revised = '';
    if (originalFileId !== undefined || revisedFileId !== undefined) {
        sameDirectory.original = false;
        sameDirectory.revised = false;
        rememberedPrint = undefined;
    }
    const requested = { original: originalFileId, revised: revisedFileId };
    for (const { key } of fields) {
        const id = requested[key];
        if (id === undefined) {
            if (!selectedFiles.value[key]) selectFile(key, '');
            continue;
        }
        // 文件行等显式入口以当前稿起步，普通重新打开保留之前的版本选择。@author WangYunL
        revisions[key] = null;
        selectFile(key, files.value.find(file => file.id === id)?.id || '');
    }
    if (!versionSelectable.value && selection.revised === selection.original) selectFile('revised', '');
    recentAnchor.value = originalFileId && revisedFileId === undefined ? selection.original : '';
    error.value = '';
    visible.value = true;
}

/** 重新选稿时恢复文件库条目和归档选择，归档实际来源可能是版本链中的另一份文件。@author WangYunL */
function showComparison(pair, accept) {
    const catalog = pair.catalogSelection;
    show(catalog?.original?.fileId || pair.originalFileId, catalog?.revised?.fileId || pair.revisedFileId, accept);
    for (const { key } of fields) {
        const picked = catalog?.[key];
        if (picked?.fileId === selection[key]) revisions[key] = picked.revision;
    }
}

/** 上传回调可能先于列表刷新，保留文件标识直到父页面取回最新列表。@author WangYunL */
function selectUploaded(fileId, type) {
    if (!visible.value || !fileId || fileId === selection.original || fileId === selection.revised) return;
    if (mixed.value && !mixedUploadTypes.value.includes(type)) return;
    if (!selection.original) selectFile('original', fileId);
    else if (!selection.revised) selectFile('revised', fileId);
}

defineExpose({ show, showComparison, selectUploaded });
</script>

<style scoped>
/* 单表与多表默认用保存的打印设置，范围控件在窄屏内换行。@author WangYunL */
.compare-print p { margin: 0; }
.compare-print label { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.compare-print select {
    min-width: 0; max-width: 100%; padding: 5px 8px; border: 1px solid var(--office-line);
    border-radius: 5px; background: var(--office-surface); color: var(--office-ink);
}
.compare-print__sheets { min-width: 0; margin: 8px 0 0; padding: 8px; border: 1px solid var(--office-line); }
.compare-print__sheets > div {
    display: grid; grid-template-columns: repeat(auto-fit, minmax(min(170px, 100%), 1fr));
    gap: 6px 10px; max-height: 11rem; margin-top: 8px; overflow: auto;
}
.compare-print__sheets label { display: grid; grid-template-columns: auto minmax(0, 1fr); overflow-wrap: anywhere; }
.compare-print__order { margin-top: 8px; }
.compare-print__order summary { cursor: pointer; }
.compare-print__order ol { list-style: decimal; padding-inline-start: 24px; margin-block: 6px; }
.compare-print__order li div { display: flex; align-items: baseline; gap: 8px; }
.compare-print__order li span { flex: 1; overflow-wrap: anywhere; }
.compare-print__areas { margin-top: 8px; }
.compare-print__areas summary { cursor: pointer; }
.compare-print__areas label { margin-top: 6px; }
.compare-print__areas label > span { overflow-wrap: anywhere; }
.compare-print__areas input { min-width: 0; padding: 4px 8px; border: 1px solid var(--office-line); border-radius: 4px; }
.compare-print__layout { margin-top: 8px; }
.compare-print__layout summary { cursor: pointer; }
.compare-print__layout-options { max-height: 18rem; overflow: auto; }
.compare-print__layout fieldset { min-width: 0; margin: 8px 0 0; border: 1px solid var(--office-line); }
.compare-print__layout legend { overflow-wrap: anywhere; }
/* 两个选择区在宽屏并排，窄屏按原稿、交换、新版的顺序排列。@author WangYunL */
.compare-form { display: grid; gap: 14px; }
.compare-fields { display: grid; grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr); align-items: stretch; gap: 10px; }
.compare-field { min-width: 0; padding: 14px; border: 1px solid var(--office-line); border-radius: var(--office-card-radius); }
.compare-field__heading { display: flex; align-items: baseline; justify-content: space-between; flex-wrap: wrap; gap: 4px 8px; margin-bottom: 12px; }
.compare-field__heading label { color: var(--office-ink); font-weight: 650; }
.compare-field__mark, .compare-field__meta, .compare-option__meta, .compare-upload { font-size: 12px; color: var(--office-muted); }
.compare-field__mark { border-inline-start: 2px solid var(--el-color-danger); padding-inline-start: 6px; }
.compare-field--revised .compare-field__mark { border-color: var(--office-success); }
.compare-field__selection { display: grid; gap: 3px; margin-top: 8px; min-width: 0; overflow-wrap: anywhere; }
.compare-field__folder { display: flex; align-items: center; gap: 5px; margin-bottom: 6px; font-size: 12px; color: var(--office-muted); }
.compare-field__name { color: var(--office-ink); font-size: 13px; font-weight: 600; white-space: pre-wrap; }
.compare-swap { align-self: center; justify-self: center; margin: 0; }
.compare-upload { display: flex; align-items: baseline; flex-wrap: wrap; gap: 5px 8px; }
.compare-actions { padding-top: 12px; border-top: 1px solid var(--office-line); }
/* 下拉层挂载到 body，限定专属菜单覆盖主题的固定行高，完整展示多行文件名。@author WangYunL */
:global(.el-select__popper.compare-file-popper .el-select-dropdown__list .el-select-dropdown__item.compare-option) {
    display: flex; flex-direction: column; align-items: stretch; justify-content: center; gap: 2px;
    height: auto !important; min-height: 50px; padding-block: 6px; line-height: 1.4 !important;
    white-space: normal; text-overflow: clip;
}
.compare-option__name { display: block; min-width: 0; flex-shrink: 0; line-height: 1.4; white-space: normal; overflow-wrap: anywhere; }
.compare-option__meta { display: block; flex-shrink: 0; line-height: 1.4; white-space: normal; overflow-wrap: anywhere; }
.compare-option mark { color: inherit; background: var(--el-color-warning-light-8); border-radius: 2px; }
.compare-option.is-disabled .compare-option__meta { color: inherit; }
@media (max-width: 600px) {
    .compare-fields { grid-template-columns: minmax(0, 1fr); gap: 6px; }
    .compare-field { padding: 12px; }
    .compare-swap :deep(svg) { transform: rotate(90deg); }
}
</style>
