let scriptLoad;

/** 动态加载实际文档服务的 API，失败可重新进入编辑器重试。@author WangYunL */
export function loadDocsApi(base) {
    const url = `${base.replace(/\/+$/, '')}/web-apps/apps/api/documents/api.js`;
    if (scriptLoad?.url === url) return scriptLoad.promise;
    scriptLoad?.element.remove();
    const element = document.createElement('script');
    element.src = url;
    const promise = new Promise((resolve, reject) => {
        const fail = () => reject(new Error('无法加载文档服务。请确认服务已启动，且浏览器可以访问它。'));
        const timeout = window.setTimeout(fail, 12000);
        element.onload = () => {
            window.clearTimeout(timeout);
            if (window.DocsAPI?.DocEditor) resolve(window.DocsAPI);
            else fail();
        };
        element.onerror = () => {
            window.clearTimeout(timeout);
            fail();
        };
        document.head.append(element);
    }).catch((error) => {
        element.remove();
        if (scriptLoad?.element === element) scriptLoad = undefined;
        throw error;
    });
    scriptLoad = { url, promise, element };
    return promise;
}
