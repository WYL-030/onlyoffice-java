/* 将 Word 实际绘制页换算成可滚动进度，只读画布状态。@author WangYunL */
(function () {
    'use strict';
    window.createComparisonContentLayout = function (editorWindow, viewport) {
        const editor = editorWindow.editor || editorWindow.Asc?.editor;
        if (!editor || !viewport) return null;
        const packed = /^\/8\.3\.0-[a-f0-9]{32}\/web-apps\/apps\/documenteditor\//.test(editorWindow.location.pathname);
        let previousSummary;
        let previousOffsets;

        function rectangles() {
            const drawing = editor.WordControl?.m_oDrawingDocument;
            if (Array.isArray(drawing?.m_arrPages)) return { pages: drawing.m_arrPages, field: 'drawingPage' };
            const optimized = editor.qa?.kc?.ck;
            return packed && Array.isArray(optimized) ? { pages: optimized, field: 'Un' } : null;
        }

        /** 各页矩形使用视口坐标，相对于首张纸的纵向差可去除当前滚动偏移。@author WangYunL */
        function sample(index, checkAll = true) {
            const state = viewport.read();
            const layout = rectangles();
            const count = editor.getCountPages?.();
            if (!layout || !state?.maximum || !Number.isInteger(count) || count < 2 || layout.pages.length < count) {
                return clear();
            }
            const rect = page => layout.pages[page]?.[layout.field];
            const first = rect(0)?.top;
            const second = rect(1)?.top;
            const last = rect(count - 1)?.top;
            if (![first, second, last].every(Number.isFinite) || second <= first || last < second) {
                return clear();
            }
            const summary = [count, state.maximum, second - first, last - first].join(':');
            // 滚动按帧读取摘要，定时检查逐页位置，识别总高度不变的中间页重排。@author WangYunL
            if (!checkAll && summary === previousSummary) return undefined;
            const offsets = [0];
            for (let page = 1; page < count; page++) {
                const offset = rect(page)?.top - first;
                if (!Number.isFinite(offset) || offset <= offsets[page - 1]) return clear();
                offsets.push(offset);
            }
            if (summary === previousSummary && offsets.every((offset, page) => offset === previousOffsets[page])) return undefined;
            previousSummary = summary;
            previousOffsets = offsets;
            return index.filter(item => item.page < count).map(item => ({
                name: item.name, progress: Math.max(0, Math.min(1, offsets[item.page] / state.maximum))
            }));
        }

        function clear() {
            if (previousSummary === '') return undefined;
            previousSummary = '';
            previousOffsets = undefined;
            return [];
        }

        return { sample };
    };
})();
