const protocol = 'office-workbook-navigation-v1';

/** 手动跳转与差异锚点共用 XLSX 单格地址边界。@author WangYunL */
export function normalizeWorkbookCellAddress(value) {
    if (typeof value !== 'string') return null;
    const valid = /^\$?([A-Z]{1,3})\$?([1-9][0-9]{0,6})$/.exec(value.trim().toUpperCase());
    if (!valid) return null;
    const column = [...valid[1]].reduce((number, letter) => number * 26 + letter.charCodeAt(0) - 64, 0);
    return column <= 16384 && Number(valid[2]) <= 1048576 ? valid[1] + valid[2] : null;
}

/** 使用独立锚点的差异按两侧实际工作表定位。@author WangYunL */
export function usesOwnSheets(change) {
    // 外部来源的全局差异可有独立定位，编号模式则继续用记录字段的位置。@author WangYunL
    if (change?.kind === 'external-workbook') return Boolean(change.range);
    return ['defined-name', 'formatted-table', 'chart', 'pivot-table'].includes(change?.kind);
}

/** 从真实 XLSX 差异位置生成目标，整行记录使用实际起始行。@author WangYunL */
export function workbookCellTarget(change, pair, side) {
    if (!change || !pair) return null;
    const ownSheets = usesOwnSheets(change);
    const sheet = ownSheets ? change.range?.[side + 'Sheet'] : pair[side + 'Name'];
    if (!sheet) return null;
    const recorded = change.record?.[side + 'Address'];
    if (change.record && !recorded && change.kind !== 'structure') return null;
    const raw = recorded || comparisonAnchor(change, side, ownSheets);
    const row = typeof raw === 'string' ? /^第 ([1-9][0-9]{0,6}) 行$/.exec(raw) : null;
    const address = normalizeWorkbookCellAddress(row ? `A${row[1]}` : raw);
    return { sheet, address, wholeRow: Boolean(row && address) };
}

/** 单边规则也在另一侧打开相同位置，便于核对缺少规则的一侧。@author WangYunL */
function comparisonAnchor(change, side, ownSheets) {
    if (change.range) {
        const { originalAddress, revisedAddress } = change.range;
        const own = change.range[side + 'Address'];
        const range = ownSheets ? own : own || originalAddress || revisedAddress;
        return range?.split(/[:\s]/, 1)[0];
    }
    return change.kind === 'layout' ? workbookLayoutAnchor(change.address) : change.address;
}

/** 行列区段用起点辅助定位，工作表级布局差异直接打开工作表。@author WangYunL */
function workbookLayoutAnchor(range) {
    if (typeof range !== 'string') return null;
    const rows = /^([1-9][0-9]{0,6}):[1-9][0-9]{0,6}$/.exec(range);
    if (rows) return `A${rows[1]}`;
    const columns = /^([A-Z]{1,3}):[A-Z]{1,3}$/.exec(range);
    return columns ? `${columns[1]}1` : null;
}

/** 仅向当前只读表格画布的插件交付定位目标，忽略过期回执。@author WangYunL */
export function createWorkbookCellNavigation(iframe, server, onStatus) {
    const origin = new URL(server).origin;
    let channel;
    let ready = false;
    let target;
    let last = 0;
    let timeout;

    function send() {
        if (!ready || !target) return;
        const id = ++last;
        clearTimeout(timeout);
        onStatus('moving');
        timeout = setTimeout(() => onStatus('unavailable'), 7500);
        channel.postMessage({ type: 'goto', id, sheet: target.sheet, address: target.address });
    }

    function receive(event) {
        if (channel || event.origin !== origin || event.data?.protocol !== protocol || event.data.type !== 'hello'
            || !iframe() || event.source?.parent !== iframe().contentWindow) return;
        const wire = new MessageChannel();
        channel = wire.port1;
        channel.onmessage = ({ data }) => {
            if (data?.type === 'ready') {
                ready = true;
                send();
            } else if (data?.type === 'moved' && data.id === last) {
                clearTimeout(timeout);
                onStatus(['moved', 'hidden'].includes(data.status) ? data.status : 'unavailable');
            } else if (data?.type === 'error') {
                ready = false;
                clearTimeout(timeout);
                onStatus('unavailable');
            }
        };
        event.source.postMessage({ protocol, type: 'connect', server }, event.origin, [wire.port2]);
    }

    window.addEventListener('message', receive);
    timeout = setTimeout(() => onStatus('unavailable'), 18000);
    return {
        select(value) {
            target = value;
            send();
        },
        dispose() {
            clearTimeout(timeout);
            window.removeEventListener('message', receive);
            ready = false;
            channel?.close();
        }
    };
}
