/* 运行在 ONLYOFFICE 只读系统插件中，使用专属端口定位并报告可见内容。@author WangYunL */
(function () {
    'use strict';
    const protocol = 'office-compare-navigation-v1';
    const host = parent.parent;
    let channel;
    let docsOrigin;
    let anchors = [];
    let pageIndex = [];
    let linked = false;
    let syncMode = 'page';
    let previousPage;
    let suppressUntil = 0;
    let previousPageState = '';
    let installed = false;
    let broken = false;
    let revision = 0;
    let viewportRevision = 0;
    let commandQueue = Promise.resolve();
    let viewport;
    let contentLayout;
    let zoom;
    let finder;

    function post(type, detail) { channel?.postMessage(Object.assign({ type: type }, detail)); }

    // 只接受直属工作台的通道，SDK 消息限定为当前文档编辑器来源。@author WangYunL
    function receive(event) {
        if (event.source === host && event.data &&
            event.data.protocol === protocol && event.data.type === 'connect' && event.ports[0] && !channel) {
            let server;
            try { server = new URL(event.data.server); } catch { return; }
            if (!['http:', 'https:'].includes(server.protocol) || server.origin !== location.origin) return;
            if (document.referrer && new URL(document.referrer).origin !== server.origin) return;
            channel = event.ports[0];
            docsOrigin = server.origin;
            channel.onmessage = message => { void handle(message.data); };
            const sdk = document.createElement('script');
            sdk.src = server.href.replace(/\/+$/, '') + '/sdkjs-plugins/v1/plugins.js';
            sdk.onload = function () {
                const initializeSdk = window.onload;
                window.onload = null;
                window.Asc.plugin.init = start;
                initializeSdk.call(window);
            };
            sdk.onerror = () => post('error', { message: '无法加载文档服务的定位插件。' });
            document.head.append(sdk);
            return;
        }
        if (event.source !== parent || event.origin !== docsOrigin) event.stopImmediatePropagation();
    }

    /** SDK 命令串行执行；超时后停止本实例，防止晚到回调与后续参数交叉。@author WangYunL */
    function run(args, action, allowed) {
        const job = commandQueue.then(() => new Promise((resolve, reject) => {
            if (broken) { reject(new Error('文档定位已断开，请重试定位。')); return; }
            if (allowed && !allowed()) { resolve(false); return; }
            const timeout = setTimeout(() => {
                broken = true;
                reject(new Error('文档定位响应超时，请重试定位。'));
            }, 6000);
            window.Asc.scope.compareInput = args;
            try {
                window.Asc.plugin.callCommand(action, false, false, result => {
                    clearTimeout(timeout);
                    resolve(result);
                });
            } catch (failure) {
                clearTimeout(timeout);
                reject(failure);
            }
        }));
        commandQueue = job.catch(() => {});
        return job;
    }

    /** 页码映射分批建立，个别页眉书签不可定位时不影响正文锚点。@author WangYunL */
    async function indexAnchors() {
        const generation = ++revision;
        pageIndex = [];
        post('indexing');
        try {
            const index = [];
            for (let i = 0; i < anchors.length; i += 128) {
                if (generation !== revision) return;
                const group = anchors.slice(i, i + 128);
                const pages = await run(group, function () {
                    var doc = Api.GetDocument(), names = Asc.scope.compareInput;
                    return names.map(function (name) {
                        try {
                            var mark = doc.GetBookmark(name);
                            return mark ? mark.GetRange().GetStartPage() : -1;
                        } catch (ignored) { return -1; }
                    });
                });
                if (!Array.isArray(pages)) throw new Error('无法读取文档定位信息，请重试定位。');
                pages.forEach((page, j) => {
                    if (Number.isInteger(page) && page >= 0) index.push({ name: group[j], page: page });
                });
                post('indexing', { completed: Math.min(i + 128, anchors.length), total: anchors.length });
            }
            if (generation !== revision) return;
            if (anchors.length && !index.length) throw new Error('未找到可用的文档位置，请重试定位。');
            pageIndex = index.sort((a, b) => a.page - b.page);
            previousPage = undefined;
            previousPageState = '';
            viewport?.dispose();
            // 滚动适配失败只降级浏览方式，书签索引完成后仍可使用差异清单。@author WangYunL
            try { viewport = window.createComparisonViewport?.(parent, reportScroll, () => { suppressUntil = 0; }); }
            catch { viewport = null; }
            try { contentLayout = window.createComparisonContentLayout?.(parent, viewport); }
            catch { contentLayout = null; }
            // 缩放兼容独立探测，旧版仍可使用原有滚动和书签。@author WangYunL
            try {
                zoom?.dispose();
                zoom = window.createComparisonZoom?.(parent, value => post('zoom-change', { value }));
            }
            catch { zoom = null; }
            try {
                finder?.dispose();
                finder = window.createComparisonFind?.(parent, () => post('find-reset'));
            } catch { finder = null; }
            const editor = parent.editor || parent.Asc?.editor;
            const pageCount = typeof editor?.goToPage === 'function' ? editor.getCountPages?.() : undefined;
            post('ready', { continuousScroll: !!viewport, nativeZoom: !!zoom, nativeFind: !!finder, nativePages: pageCount });
            reportContentLayout();
        } catch (failure) {
            if (generation === revision) post('error', { message: failure.message || '无法准备文档定位。' });
        }
    }

    function start() {
        installed = true;
        post('initialized');
        setInterval(() => {
            reportContentLayout();
            reportViewport(false);
        }, 500);
    }

    function usesContinuousScroll() {
        return syncMode === 'scroll' || syncMode === 'anchored';
    }

    /** 缩放与画布重排后更新内容坐标，页内滚动不重复发送同组锚点。@author WangYunL */
    function reportContentLayout(checkAll = true) {
        let points;
        try { points = contentLayout?.sample(pageIndex, checkAll); }
        catch {
            contentLayout = null;
            points = [];
        }
        if (points) post('content-layout', { points });
    }

    /** 页内滚动使用原生偏移，不通过 Builder 命令，以免回到光标位置。@author WangYunL */
    function reportScroll(progress, force = false) {
        if (!usesContinuousScroll() || broken || !installed || (!force && Date.now() < suppressUntil)) return;
        if (syncMode === 'anchored') reportContentLayout(false);
        post('viewport', { progress: progress });
    }

    /** 8.3 的可见页和书签页均从 0 开始，滚轮移动与光标位置分别处理。@author WangYunL */
    function reportViewport(force) {
        if (!installed || broken) return;
        const follows = !(usesContinuousScroll() && viewport) && (syncMode === 'page' || pageIndex.length);
        try {
            // 插件安装在文档服务的官方目录中，同源读取公开 API 不会触发 Builder 的选区更新。@author WangYunL
            const editor = parent.editor || parent.Asc?.editor;
            const pages = editor?.GetCurrentVisiblePages?.() || [];
            const page = pages[0];
            const pageCount = editor?.getCountPages?.();
            reportPageState(pageState(pages, pageCount));
            if (!follows || (!force && Date.now() < suppressUntil) || !Number.isInteger(page) || page < 0) return;
            const previous = previousPage;
            previousPage = page;
            if (!force && (previous === undefined || previous === page)) return;
            if (!pageIndex.length) {
                // 没有书签的位置仍可按页跟随，传输当前画布的页号与页数。@author WangYunL
                post('page-position', { page, pageCount });
                return;
            }
            // 本页没有新段落时采用前面的内容锚点，避免跨页长段落跳到下一条款。@author WangYunL
            const anchor = anchorAtPage(page);
            post('position', { name: anchor.name, page: page, pageCount: Number.isInteger(pageCount) ? pageCount : undefined });
        } catch (failure) {
            if (follows) post('error', { message: failure.message || '无法读取当前文档位置。' });
        }
    }

    /** 单次对齐与连续跟随共用当前页的内容锚点。@author WangYunL */
    function anchorAtPage(page) {
        let anchor = pageIndex.find(item => item.page === page);
        if (!anchor) {
            for (const item of pageIndex) {
                if (item.page > page) break;
                anchor = item;
            }
        }
        return anchor || pageIndex[0];
    }

    /** 页码显示独立于跟随抑制，变化后才发送，避免影响焦点与滚动。@author WangYunL */
    function pageState(pages, count) {
        const first = pages[0];
        const last = pages[pages.length - 1];
        if (![first, last, count].every(Number.isInteger) || first < 0 || last < first || last >= count) return;
        return { first, last, count };
    }

    function reportPageState(state) {
        if (!state) return;
        const { first, last, count } = state;
        const key = first + '-' + last + '/' + count;
        if (key === previousPageState) return;
        previousPageState = key;
        post('page-state', state);
    }

    async function handle(message) {
        if (!message) return;
        if (message.type === 'anchors') {
            anchors = [...new Set((message.names || []).filter(name => typeof name === 'string'))];
            if (installed) void indexAnchors();
        } else if (message.type === 'link') {
            linked = !!message.value;
            syncMode = ['scroll', 'content', 'anchored'].includes(message.mode) ? message.mode : 'page';
        } else if (message.type === 'current') {
            if (usesContinuousScroll() && viewport) {
                const current = viewport.read();
                if (current) reportScroll(current.progress, true);
            } else reportViewport(true);
        } else if (message.type === 'scroll-progress' && installed && linked && usesContinuousScroll()) {
            if (!viewport || !viewport.apply(message.progress)) post('scroll-unavailable');
        } else if (message.type === 'align-progress' && installed) {
            // 手动对齐独立于持续联动，进度命令仍要返回明确回执。@author WangYunL
            const success = viewport?.apply(message.progress) === true;
            post('moved', { id: message.id, success });
        } else if (message.type === 'zoom' && installed) {
            // 缩放时原生画布会重新计算滚动范围，这段时间不将布局滚动当作手动翻阅。@author WangYunL
            viewportRevision++;
            suppressUntil = Date.now() + 650;
            previousPage = undefined;
            const success = typeof message.value === 'string' && zoom?.apply(message.value) === true;
            if (success) reportContentLayout();
            post('moved', { id: message.id, success });
        } else if (message.type === 'find' && installed) {
            // 各侧命中会滚到不同页，程序定位期间不因搜索跳转改变滚动对侧。@author WangYunL
            viewportRevision++;
            previousPage = undefined;
            suppressUntil = Date.now() + 650;
            const result = finder?.find(message.query, message.matchCase, message.forward);
            post('find-result', { id: message.id, result });
        } else if (message.type === 'clear-find' && installed) {
            viewportRevision++;
            previousPage = undefined;
            suppressUntil = Date.now() + 650;
            try { finder?.clear(); } catch { /* 继续保留原位比较与后续查找。@author WangYunL */ }
        } else if (message.type === 'goto' && installed) {
            viewportRevision++;
            suppressUntil = Date.now() + 1000;
            previousPage = undefined;
            try {
                const moved = await run(message.name, function () {
                    var mark = Api.GetDocument().GetBookmark(Asc.scope.compareInput);
                    if (!mark) return false;
                    mark.GoTo();
                    return true;
                }, () => !message.automatic || linked);
                post('moved', { id: message.id, success: moved === true });
            } catch (failure) {
                post('moved', { id: message.id, success: false });
                post('error', { message: failure.message || '无法定位此处。' });
            } finally {
                suppressUntil = Date.now() + 650;
                previousPage = undefined;
            }
        } else if (message.type === 'exact-page' && installed) {
            await jumpToExactPage(message);
        } else if (message.type === 'read-pages' && installed) {
            // 单次对齐即时取当前页，独立于联动以及定期显示的读数。@author WangYunL
            let state;
            try {
                const editor = parent.editor || parent.Asc?.editor;
                state = pageState(editor?.GetCurrentVisiblePages?.() || [], editor?.getCountPages?.());
                if (state) {
                    state.anchor = anchorAtPage(state.first)?.name;
                    state.progress = viewport?.read()?.progress;
                    state.zoom = zoom?.current?.();
                }
            } catch { /* 返回空状态，工作台可提示重试。@author WangYunL */ }
            post('pages-result', { id: message.id, result: state });
        } else if (message.type === 'goto-page' && installed) {
            await followExactPage(message);
        }
    }

    /** 目标页优先交给原生画布，旧实现或无法确认页码时才回退到附近书签。@author WangYunL */
    async function followExactPage(message) {
        const current = ++viewportRevision;
        const canFollow = () => current === viewportRevision && (!message.automatic || (linked && syncMode === 'page'));
        const editor = parent.editor || parent.Asc?.editor;
        let success = false;
        let jumping = false;
        try {
            const count = editor?.getCountPages?.();
            if (!canFollow() || !Number.isInteger(count) || count < 1 || !Number.isInteger(message.page) ||
                !Number.isInteger(message.sourceCount) || message.sourceCount < 1) return;
            const page = Math.max(0, Math.min(count - 1, Math.floor((message.page + 0.5) / message.sourceCount * count)));
            if (editor.GetCurrentVisiblePages?.()?.[0] === page) {
                success = true;
                return;
            }
            jumping = true;
            suppressUntil = Date.now() + 1500;
            success = await moveNativePage(editor, page, canFollow);
            if (success || !canFollow()) return;
            const anchor = pageIndex.reduce((nearest, item) =>
                !nearest || Math.abs(item.page - page) < Math.abs(nearest.page - page) ? item : nearest, null);
            if (!anchor) return;
            success = await run(anchor.name, function () {
                var mark = Api.GetDocument().GetBookmark(Asc.scope.compareInput);
                if (!mark) return false;
                mark.GoTo();
                return true;
            }, canFollow) === true;
        } catch {
            // 自动跟随失败时由工作台提示，保留手动定位能力。@author WangYunL
        } finally {
            if (jumping && current === viewportRevision) {
                try { previousPage = editor?.GetCurrentVisiblePages?.()?.[0]; }
                catch { previousPage = undefined; }
                suppressUntil = Date.now() + 650;
            }
            post('moved', { id: message.id, success });
        }
    }

    /** 手动页码直接交给原生 Word，回执以画布可见页为准并抑制联动回弹。@author WangYunL */
    async function jumpToExactPage(message) {
        const current = ++viewportRevision;
        suppressUntil = Date.now() + 1500;
        previousPage = undefined;
        let success = false;
        const editor = parent.editor || parent.Asc?.editor;
        try {
            const count = editor?.getCountPages?.();
            if (typeof editor?.goToPage !== 'function' || !Number.isInteger(count) ||
                !Number.isInteger(message.page) || message.page < 1 || message.page > count) return;
            success = await moveNativePage(editor, message.page - 1, () => current === viewportRevision);
        } catch {
            // 页码接口不可用时仅回复本次跳转失败。@author WangYunL
        } finally {
            post('moved', { id: message.id, success });
        }
    }

    async function moveNativePage(editor, target, current) {
        if (typeof editor?.goToPage !== 'function') return false;
        try {
            editor.goToPage(target);
            for (let attempt = 0; attempt < 12; attempt++) {
                await new Promise(resolve => setTimeout(resolve, 50));
                if (!current()) return false;
                const pages = editor.GetCurrentVisiblePages?.() || [];
                previousPage = pages[0];
                if (pages.includes(target)) {
                    return true;
                }
            }
        } catch {
            // 失败只影响本次跳页，仍保留书签导航。@author WangYunL
        }
        return false;
    }

    if (host !== parent) {
        window.addEventListener('unload', () => {
            viewport?.dispose();
            zoom?.dispose();
            finder?.dispose();
        });
        window.addEventListener('message', receive, true);
        // 握手消息不含文档数据，直属工作台确认画布来源后才移交专属 MessagePort。@author WangYunL
        host.postMessage({ protocol: protocol, type: 'hello' }, '*');
    }
})();
