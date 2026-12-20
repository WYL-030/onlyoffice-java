/* 隔离 ONLYOFFICE 画布滚动兼容层，不改变光标、选区或文档内容。@author WangYunL */
(function () {
    'use strict';

    /** 仅使用已验证的对象形态，未识别版本返回空值并保留书签导航。@author WangYunL */
    window.createComparisonViewport = function (editorWindow, onScroll, onActivity) {
        const canvas = editorWindow.document.querySelector('#id_vertical_scroll canvas');
        if (!canvas) return null;
        const control = Object.values(canvas).find(value => value && value.canvas === canvas &&
            typeof value.scrollTo === 'function' && typeof value.bind === 'function' && typeof value.unbind === 'function');
        if (!control) return null;
        let currentKey;
        let maximumKey;
        if (Number.isFinite(control.scrollVCurrentY) && Number.isFinite(control.maxScrollY)) {
            currentKey = 'scrollVCurrentY';
            maximumKey = 'maxScrollY';
        } else if (/^\/8\.3\.0-[a-f0-9]{32}\/web-apps\/apps\/documenteditor\//.test(editorWindow.location.pathname) &&
            /this\.PLa\(/.test(String(control.scrollTo)) && /this\.fha\(/.test(String(control.scrollTo)) &&
            Number.isFinite(control.gha) && Number.isFinite(control.px)) {
            // 8.3.0-94 重启后资源哈希可变，按版本和已核实的函数及滚动字段识别。@author WangYunL
            currentKey = 'gha';
            maximumKey = 'px';
        } else return null;

        let disposed = false;
        let applying = false;
        let frame = 0;
        function read() {
            const offset = control[currentKey];
            const maximum = control[maximumKey];
            if (!Number.isFinite(offset) || !Number.isFinite(maximum) || maximum < 0) return null;
            return { progress: maximum > 0 ? Math.max(0, Math.min(1, offset / maximum)) : 0, maximum };
        }
        function changed() {
            if (disposed || applying || frame) return;
            frame = editorWindow.requestAnimationFrame(() => {
                frame = 0;
                const value = read();
                if (!disposed && value) onScroll(value.progress);
            });
        }
        function activity(event) {
            if (event.isTrusted && !disposed) onActivity();
        }
        const region = editorWindow.document.querySelector('#id_main');
        const namespace = 'scrollvertical.officeComparison';
        control.bind(namespace, changed);
        // 8.3 画布采用 mousewheel；在画布层新增 wheel 监听会影响 Chromium 的旧事件派发。@author WangYunL
        const inputTypes = ['mousewheel', 'DOMMouseScroll', 'pointerdown', 'touchmove', 'keydown'];
        for (const type of inputTypes) {
            region?.addEventListener(type, activity, { capture: true, passive: true });
        }
        return {
            read,
            /** 按有效滚动范围换算进度，视口与总页数不同仍可到达两侧首尾。@author WangYunL */
            apply(progress) {
                if (disposed || !Number.isFinite(progress) || progress < 0 || progress > 1 || !read()) return false;
                if (frame) editorWindow.cancelAnimationFrame(frame);
                frame = 0;
                applying = true;
                try {
                    control.scrollTo(0, progress * control[maximumKey]);
                    return true;
                } catch {
                    return false;
                } finally { applying = false; }
            },
            dispose() {
                disposed = true;
                if (frame) editorWindow.cancelAnimationFrame(frame);
                control.unbind(namespace);
                for (const type of inputTypes) region?.removeEventListener(type, activity, true);
            }
        };
    };
})();
