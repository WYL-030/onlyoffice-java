/* 使用 Word 原生缩放事件及缩放方法，同步显示尺度而不重载画布。@author WangYunL */
(function () {
    'use strict';
    const event = 'asc_onZoomChange';
    const methods = ['zoom', 'zoomFitToWidth', 'zoomFitToPage', 'asc_registerCallback', 'asc_unregisterCallback'];

    function percent(value) {
        const number = Number(value);
        return /^[0-9]+$/.test(value) && Number.isInteger(number) && number >= 50 && number <= 500 ? number : null;
    }

    /** 使用状态栏相同的模式语义：1 是适宽，2 是整页，0 是固定百分比。@author WangYunL */
    window.createComparisonZoom = function (editorWindow, onChange) {
        const editor = editorWindow.editor || editorWindow.Asc?.editor;
        if (!editor || !methods.every(method => typeof editor[method] === 'function')) return null;
        let current;
        let applying = false;
        function changed(value, mode) {
            const preset = mode === 1 ? 'width' : mode === 2 ? 'page' : mode === 0 ? percent(String(value)) : null;
            if (!preset) return;
            const selection = String(preset);
            if (selection === current) return;
            current = selection;
            if (!applying) onChange(selection);
        }
        editor.asc_registerCallback(event, changed);
        return {
            current: () => current,
            apply(value) {
                if (value === current) return true;
                const ratio = percent(value);
                if (value !== 'width' && value !== 'page' && !ratio) return false;
                applying = true;
                try {
                    if (value === 'width') editor.zoomFitToWidth();
                    else if (value === 'page') editor.zoomFitToPage();
                    else editor.zoom(ratio);
                    current = value;
                    return true;
                } catch {
                    return false;
                } finally { applying = false; }
            },
            dispose() { editor.asc_unregisterCallback(event, changed); }
        };
    };
})();
