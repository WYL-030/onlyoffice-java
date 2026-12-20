/* 原生 Word 全文查找，可识别当前查找的归属并恢复高亮状态。@author WangYunL */
(function () {
    'use strict';
    const currentEvent = 'asc_onSetSearchCurrent';
    const endEvent = 'asc_onSearchEnd';
    const methods = ['asc_findText', 'asc_endFindText', 'asc_selectSearchingResults', 'asc_isSelectSearchingResults',
        'asc_registerCallback', 'asc_unregisterCallback'];

    window.createComparisonFind = function (editorWindow, onReset) {
        const editor = editorWindow.editor || editorWindow.Asc?.editor;
        const SearchSettings = editorWindow.AscCommon?.CSearchSettings;
        if (!editor || typeof SearchSettings !== 'function' || !methods.every(name => typeof editor[name] === 'function')) return null;
        let active = false;
        let searching = false;
        let priorHighlight = false;
        let currentIndex = 0;
        function reset() {
            if (!searching && active) {
                active = false;
                onReset();
            }
        }
        function current(index, count) {
            if (searching) {
                currentIndex = Number.isInteger(index) && index >= 0 && index < count ? index + 1 : 0;
            } else reset();
        }
        function clear() {
            if (!active) return;
            active = false;
            editor.asc_endFindText();
            editor.asc_selectSearchingResults(priorHighlight);
        }
        editor.asc_registerCallback(currentEvent, current);
        editor.asc_registerCallback(endEvent, reset);
        return {
            /** 命中数来自返回值，当前序号取自 Word 的零基序号回执。@author WangYunL */
            find(query, matchCase, forward) {
                if (typeof query !== 'string' || !query.trim() || query.length > 200) return null;
                try {
                    const settings = new SearchSettings();
                    settings.put_Text(query);
                    settings.put_MatchCase(matchCase === true);
                    settings.put_WholeWords(false);
                    if (!active) priorHighlight = editor.asc_isSelectSearchingResults();
                    searching = true;
                    active = true;
                    currentIndex = 0;
                    const count = editor.asc_findText(settings, forward !== false);
                    if (!Number.isInteger(count) || count < 0) {
                        clear();
                        return null;
                    }
                    editor.asc_selectSearchingResults(count > 0 || priorHighlight);
                    return { index: count > 0 ? currentIndex : 0, count };
                } catch {
                    try { clear(); } catch { /* 兼容旧 SDK 的清理失败。@author WangYunL */ }
                    return null;
                } finally { searching = false; }
            },
            clear,
            dispose() {
                editor.asc_unregisterCallback(currentEvent, current);
                editor.asc_unregisterCallback(endEvent, reset);
                clear();
            }
        };
    };
})();
