const protocol = 'office-compare-navigation-v1';

function validZoom(value) {
    return value === 'width' || value === 'page' ||
        (typeof value === 'string' && /^[0-9]+$/.test(value) && Number(value) >= 50 && Number(value) <= 500);
}

/** 只接受编辑器真实页码范围，统一转换为一基页序。@author WangYunL */
function normalizePages(data) {
    const { first, last, count } = data || {};
    if (![first, last, count].every(Number.isInteger) || first < 0 || first > last || last >= count) return null;
    return { first: first + 1, last: last + 1, count };
}

/** 从指定 Word 画布接入书签插件，拒绝其他窗口、来源和过期实例的消息。@author WangYunL */
export function createCompareNavigation(iframe, server, callbacks) {
    const pluginOrigin = new URL(server).origin;
    let channel;
    let ready = false;
    let zoomAvailable = false;
    let findAvailable = false;
    let nativePages = 0;
    let initialized = false;
    let names = [];
    let linked = false;
    let syncMode = 'page';
    let sequence = 0;
    const requests = new Map();
    let deadline;
    function send(type, data) { channel?.postMessage({ type, ...data }); }

    /** 书签、页码和缩放共用各自独立的回执编号和超时释放。@author WangYunL */
    function command(type, args) {
        const id = ++sequence;
        return new Promise(resolve => {
            const done = ok => {
                clearTimeout(timer);
                requests.delete(id);
                resolve(ok);
            };
            const timer = setTimeout(() => done(false), 6000);
            requests.set(id, done);
            send(type, { ...args, id });
        });
    }

    /** 每批索引回执延长准备期限，定位命令仍有独立超时。@author WangYunL */
    function awaitReady() {
        clearTimeout(deadline);
        deadline = setTimeout(() => {
            if (!ready) callbacks.error('尚未连接文档定位插件，可以继续阅读或重试定位。');
        }, 20000);
    }

    function receive(event) {
        if (channel || event.origin !== pluginOrigin || event.data?.protocol !== protocol ||
            event.data.type !== 'hello' || !iframe() || event.source?.parent !== iframe().contentWindow) return;
        const wire = new MessageChannel();
        channel = wire.port1;
        channel.onmessage = ({ data }) => {
            if (data.type === 'initialized') {
                initialized = true;
                send('anchors', { names });
                send('link', { value: linked, mode: syncMode });
            } else if (data.type === 'indexing') {
                ready = false;
                callbacks.pageLimit?.(0);
                callbacks.pageState?.(null);
                callbacks.ready(false);
                awaitReady();
            } else if (data.type === 'ready') {
                ready = true;
                zoomAvailable = data.nativeZoom === true;
                findAvailable = data.nativeFind === true;
                nativePages = Number.isInteger(data.nativePages) && data.nativePages > 0 ? data.nativePages : 0;
                clearTimeout(deadline);
                callbacks.scrollReady?.(data.continuousScroll === true);
                callbacks.zoomReady?.(zoomAvailable);
                callbacks.findReady?.(findAvailable);
                callbacks.pageLimit?.(nativePages);
                callbacks.ready(true);
            } else if (data.type === 'scroll-unavailable') {
                callbacks.scrollReady?.(false);
            } else if (data.type === 'viewport' && Number.isFinite(data.progress) && data.progress >= 0 && data.progress <= 1) {
                callbacks.viewport?.(data.progress);
            } else if (data.type === 'content-layout' && Array.isArray(data.points)) {
                const allowed = new Set(names);
                callbacks.contentLayout?.(data.points.filter(point => point && allowed.has(point.name) &&
                    Number.isFinite(point.progress) && point.progress >= 0 && point.progress <= 1));
            } else if (data.type === 'zoom-change' && ready && zoomAvailable && validZoom(data.value)) {
                callbacks.zoomChange?.(data.value);
            } else if (data.type === 'find-reset' && ready && findAvailable) {
                callbacks.findReset?.();
            } else if (data.type === 'find-result') {
                const { index, count } = data.result || {};
                const valid = Number.isInteger(count) && Number.isInteger(index) && index >= 0 && index <= count;
                requests.get(data.id)?.(valid ? { index, count } : null);
            } else if (data.type === 'error') {
                ready = false;
                callbacks.pageLimit?.(0);
                callbacks.pageState?.(null);
                clearTimeout(deadline);
                callbacks.ready(false);
                callbacks.error(data.message);
            } else if (data.type === 'position' && typeof data.name === 'string' && names.includes(data.name)) {
                callbacks.position(data.name, data.page, data.pageCount);
            } else if (data.type === 'page-position' && Number.isInteger(data.page) && Number.isInteger(data.pageCount) &&
                data.page >= 0 && data.page < data.pageCount) {
                callbacks.position('', data.page, data.pageCount);
            } else if (data.type === 'page-state' && ready) {
                const state = normalizePages(data);
                if (state) {
                    callbacks.pageState?.(state);
                    if (nativePages && nativePages !== state.count) {
                        nativePages = state.count;
                        callbacks.pageLimit?.(state.count);
                    }
                }
            } else if (data.type === 'pages-result') {
                const state = normalizePages(data.result);
                if (state) {
                    const { progress, anchor, zoom } = data.result;
                    if (Number.isFinite(progress) && progress >= 0 && progress <= 1) state.progress = progress;
                    if (names.includes(anchor)) state.anchor = anchor;
                    if (validZoom(zoom)) state.zoom = zoom;
                }
                requests.get(data.id)?.(state);
            } else if (data.type === 'moved') {
                requests.get(data.id)?.(data.success === true);
            }
        };
        event.source.postMessage({ protocol, type: 'connect', server }, event.origin, [wire.port2]);
    }
    window.addEventListener('message', receive);
    awaitReady();
    return {
        setAnchors(value) {
            names = [...new Set((value || []).filter(Boolean))];
            if (initialized) send('anchors', { names });
        },
        setLinked(value, mode = 'page') {
            linked = value;
            syncMode = mode;
            if (initialized) send('link', { value, mode });
        },
        current() {
            if (ready) send('current');
        },
        /** 连续滚动只传递最新进度，不为每一帧创建等待回执的定位请求。@author WangYunL */
        scrollTo(progress) {
            if (ready && linked && ['scroll', 'anchored'].includes(syncMode) && Number.isFinite(progress) && progress >= 0 && progress <= 1) {
                send('scroll-progress', { progress });
            }
        },
        alignScroll(progress) {
            return ready && Number.isFinite(progress) && progress >= 0 && progress <= 1
                ? command('align-progress', { progress }) : Promise.resolve(false);
        },
        goTo(name, automatic = false) {
            if (!ready || !name) return Promise.resolve(false);
            return command('goto', { name, automatic });
        },
        goToPage(page, sourceCount, automatic = false) {
            if (!ready || !Number.isInteger(page) || !Number.isInteger(sourceCount) || sourceCount < 1) return Promise.resolve(false);
            return command('goto-page', { page, sourceCount, automatic });
        },
        /** 手工跳页独立于联动换算，页号从一开始。@author WangYunL */
        jumpToPage(page) {
            if (!ready || !Number.isInteger(page) || page < 1 || page > nativePages) return Promise.resolve(false);
            return command('exact-page', { page });
        },
        readVisiblePages() {
            return ready ? command('read-pages') : Promise.resolve(null);
        },
        setZoom(value) {
            if (!ready || !zoomAvailable || !validZoom(value)) return Promise.resolve(false);
            return command('zoom', { value });
        },
        findText(query, matchCase, forward) {
            if (!ready || !findAvailable) return Promise.resolve(null);
            return command('find', { query, matchCase, forward });
        },
        clearFind() {
            if (initialized && findAvailable) send('clear-find');
        },
        dispose() {
            clearTimeout(deadline);
            window.removeEventListener('message', receive);
            ready = false;
            channel?.close();
            for (const done of requests.values()) done(false);
        }
    };
}
