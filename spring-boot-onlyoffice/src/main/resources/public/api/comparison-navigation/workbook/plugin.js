/* Excel 比较只选择查看器中的工作表和单元格。@author WangYunL */
(function () {
    'use strict';
    const protocol = 'office-workbook-navigation-v1';
    const host = parent.parent;
    let channel;
    let docsOrigin;
    let pending;
    let running = false;

    function post(type, detail) { channel?.postMessage({ type, ...detail }); }

    function coordinates(address) {
        const match = /^([A-Z]{1,3})([1-9][0-9]{0,6})$/.exec(address.replace(/\$/g, ''));
        return match ? { row: Number(match[2]), column: [...match[1]].reduce((sum, char) => sum * 26 + char.charCodeAt(0) - 64, 0) } : null;
    }

    /** 与原生表页和名称框一致，切换可见工作表后选择真正的画布位置。@author WangYunL */
    function selectVisiblePosition(request, finish) {
        try {
            const editor = parent.editor || parent.Asc?.editor;
            if (!editor?.asc_getWorksheetsCount || !editor.asc_showWorksheet || !editor.asc_isWorksheetHidden) return finish('unavailable');
            const count = editor.asc_getWorksheetsCount();
            let target = 0;
            while (target < count && editor.asc_getWorksheetName(target) !== request.sheet) target++;
            if (target >= count) return finish('unavailable');
            if (editor.asc_isWorksheetHidden(target)) return finish('hidden');
            if (editor.asc_getActiveWorksheetIndex() !== target) editor.asc_showWorksheet(target);
            let address = null;
            if (request.address) {
                const cell = coordinates(request.address);
                if (!cell || !editor.asc_findCell) return finish('unavailable');
                const useR1C1 = parent.AscCommonExcel?.g_R1C1Mode === true;
                address = useR1C1 ? `R${cell.row}C${cell.column}` : request.address;
                // 工作表已经切换，使用当前表内的坐标，避免含逗号的表名被解析为多个区域。@author WangYunL
                editor.asc_findCell(address);
            }
            verify(editor, target, address, finish, 10);
        } catch {
            finish('unavailable');
        }
    }

    function verify(editor, target, address, finish, attempts) {
        try {
            const field = parent.document.getElementById('ce-cell-name');
            const active = editor.asc_getActiveRangeStr?.();
            const actual = [active, field?.value].some(value => value?.replace(/\$/g, '').split('!').pop() === address);
            if (editor.asc_getActiveWorksheetIndex() === target && (!address || actual)) {
                finish('moved');
            } else if (attempts > 0) {
                setTimeout(() => verify(editor, target, address, finish, attempts - 1), 50);
            } else {
                finish('unavailable');
            }
        } catch {
            finish('unavailable');
        }
    }

    /** 定位请求串行执行，快速选择时只保留最新的等待目标。@author WangYunL */
    function move() {
        if (running || !pending) return;
        const request = pending;
        pending = null;
        running = true;
        selectVisiblePosition(request, status => {
            running = false;
            post('moved', { id: request.id, status });
            move();
        });
    }

    function command(message) {
        if (message?.type !== 'goto' || !Number.isInteger(message.id) || typeof message.sheet !== 'string'
            || !message.sheet.length || message.sheet.length > 31 ||
            (message.address !== null && (typeof message.address !== 'string' || !/^[A-Z]{1,3}[1-9][0-9]{0,6}$/.test(message.address)))) return;
        pending = message;
        move();
    }

    /** 只接收直属工作台的通道和当前文档服务的 SDK 消息。@author WangYunL */
    function receive(event) {
        if (event.source === host && event.data?.protocol === protocol && event.data.type === 'connect' && event.ports[0] && !channel) {
            let server;
            try { server = new URL(event.data.server); } catch { return; }
            if (server.origin !== location.origin || !['http:', 'https:'].includes(server.protocol)) return;
            if (document.referrer && new URL(document.referrer).origin !== server.origin) return;
            channel = event.ports[0];
            docsOrigin = server.origin;
            const sdk = document.createElement('script');
            sdk.src = server.href.replace(/\/+$/, '') + '/sdkjs-plugins/v1/plugins.js';
            sdk.onload = () => {
                const initialize = window.onload;
                window.onload = null;
                window.Asc.plugin.init = () => {
                    channel.onmessage = event => command(event.data);
                    post('ready');
                };
                initialize.call(window);
            };
            sdk.onerror = () => post('error');
            document.head.append(sdk);
            return;
        }
        if (event.source !== parent || event.origin !== docsOrigin) event.stopImmediatePropagation();
    }

    if (host !== parent) {
        window.addEventListener('message', receive, true);
        host.postMessage({ protocol, type: 'hello' }, '*');
    }
})();
