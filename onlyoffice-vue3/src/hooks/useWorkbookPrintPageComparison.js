import { computed, ref, shallowRef, watch } from 'vue';
import { message } from '@/api/http.js';
import { alignPdfPages } from '@/utils/pdfComparison.js';
import { pdfCompareMaxPages, scanComparisonPdf } from '@/utils/pdfComparisonRenderer.js';

/** 对已经打开的打印 PDF 按需配对，切换浏览方式时复用本次分析。@author WangYunL */
export function useWorkbookPrintPageComparison(documents) {
    const mode = ref('pages');
    const groups = shallowRef(null);
    const selectedId = ref('');
    const onlyChanges = ref(false);
    const highlight = ref(true);
    const analyzing = ref(false);
    const analyzedPages = ref(0);
    const analysisFailure = ref('');
    let scan;

    const canCompare = computed(() => Boolean(documents.value?.left && documents.value?.right));
    const ready = computed(() => mode.value === 'content' && groups.value !== null);
    const totalPages = computed(() => (documents.value?.left?.pdf.numPages || 0) + (documents.value?.right?.pdf.numPages || 0));
    const changeCount = computed(() => groups.value?.filter(group => group.pair.state !== 'same').length || 0);
    const visibleGroups = computed(() => (groups.value || []).filter(group => !onlyChanges.value || group.pair.state !== 'same'));
    const groupIndex = computed(() => visibleGroups.value.findIndex(group => group.pair.id === selectedId.value) + 1);
    const selectedGroup = computed(() => visibleGroups.value[groupIndex.value - 1]);

    function cancelScan() {
        scan?.abort();
        scan = null;
        analyzing.value = false;
    }

    function resetComparison() {
        cancelScan();
        groups.value = null;
        mode.value = 'pages';
        selectedId.value = '';
        onlyChanges.value = false;
        highlight.value = true;
        analyzedPages.value = 0;
        analysisFailure.value = '';
    }

    function chooseGroup(number) {
        const target = visibleGroups.value[number - 1];
        if (target) selectedId.value = target.pair.id;
    }

    async function analyze() {
        if (groups.value || scan || !canCompare.value || mode.value !== 'content') return;
        const { left, right } = documents.value;
        if (Math.max(left.pdf.numPages, right.pdf.numPages) > pdfCompareMaxPages) {
            analysisFailure.value = `按内容比较每侧最多支持 ${pdfCompareMaxPages} 页，可继续按页号预览。`;
            return;
        }
        const current = new AbortController();
        scan = current;
        analyzing.value = true;
        analyzedPages.value = 0;
        analysisFailure.value = '';
        const progress = () => { if (!current.signal.aborted) analyzedPages.value++; };
        try {
            const original = await scanComparisonPdf(left.pdf, current.signal, progress, undefined, { printBody: true });
            const revised = await scanComparisonPdf(right.pdf, current.signal, progress, undefined, { printBody: true });
            current.signal.throwIfAborted();
            const aligned = alignPdfPages(original, revised);
            groups.value = aligned.map((pair, index) => ({ pair, number: index + 1 }));
            selectedId.value = (aligned.find(pair => pair.state !== 'same') || aligned[0])?.id || '';
        } catch (error) {
            if (!current.signal.aborted) analysisFailure.value = message(error, '暂时无法分析打印页。');
        } finally {
            if (scan === current) cancelScan();
        }
    }

    watch(mode, value => {
        if (value === 'content') void analyze();
        else cancelScan();
    });
    watch(onlyChanges, () => {
        if (!selectedGroup.value) selectedId.value = visibleGroups.value[0]?.pair.id || '';
    });

    return { mode, groups, canCompare, ready, onlyChanges, highlight, analyzing, analyzedPages, totalPages, analysisFailure,
        changeCount, visibleGroups, groupIndex, selectedGroup, chooseGroup, resetComparison, analyze };
}
