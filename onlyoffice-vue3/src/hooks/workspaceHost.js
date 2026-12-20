import { readSession, writeSession } from '@/utils/sessionStorage.js';

const popupKey = 'onlyoffice:popup';
const popupMarker = '#/office-window';
const legacyPopupMarker = '#office-window';
const savedEvent = 'onlyoffice:saved';

/** 为每次打开区分窗口和同一文档的重复操作。@author WangYunL */
export function newLaunchId() {
    return Array.from(crypto.getRandomValues(new Uint32Array(4)), (value) => value.toString(36)).join('-');
}

/** 维护宿主接口、独立窗口及跨窗口通知。@author WangYunL */
export function createWorkspaceHost({ openDocument, onChildSaved }) {
    const children = new Map();
    let popupSessionId = null;

    function publicOpen({ fileId, url, externalResourceId, fileType, title, mode = 'view', layout = 'full', saveMode = 'overwrite' } = {}) {
        const supportedMode = ['view', 'edit'].includes(mode);
        const supportedLayout = ['full', 'inline', 'popup'].includes(layout);
        const supportedSaveMode = ['overwrite', 'newVersion'].includes(saveMode);
        if (!(fileId || url) || !supportedMode || !supportedLayout || !supportedSaveMode) {
            throw new Error('请检查文件来源、打开方式和保存策略。');
        }
        const source = fileId ? { fileId } : { url, externalResourceId, fileType, title };
        return openDocument({ title: title || '文档', source, mode, layout, saveMode });
    }

    function showPopup(entry) {
        const child = window.open('', '_blank');
        if (!child) return false;
        try {
            child.sessionStorage.setItem(popupKey, JSON.stringify({ ...entry, layout: 'full' }));
            const address = new URL('.', location.href);
            address.hash = popupMarker;
            child.location.replace(address.href);
            children.set(entry.sessionId, child);
            return true;
        } catch {
            child.close();
            return false;
        }
    }

    function restorePopup(inPopupRoute = [popupMarker, legacyPopupMarker].includes(location.hash)) {
        if (!inPopupRoute) return null;
        const entry = readSession(popupKey);
        writeSession(popupKey, null);
        if (!entry?.sessionId || !entry.source) return null;
        popupSessionId = entry.sessionId;
        return entry;
    }

    function closePopup() {
        if (!popupSessionId) return false;
        window.close();
        popupSessionId = null;
        return true;
    }

    function emitSaved(detail) {
        window.dispatchEvent(new CustomEvent(savedEvent, { detail }));
        if (popupSessionId && window.opener) {
            // 同一窗口继续打开新版本时，会话编号变化，窗口归属仍由初次启动编号确认。@author WangYunL
            window.opener.postMessage({ type: savedEvent, detail, popupSessionId }, location.origin);
        }
    }

    function receiveSaved(event) {
        if (event.origin !== location.origin || event.data?.type !== savedEvent) return;
        const detail = event.data.detail;
        if (!detail || children.get(event.data.popupSessionId || detail.sessionId) !== event.source) return;
        onChildSaved();
        emitSaved(detail);
    }

    const api = Object.freeze({ open: publicOpen });

    function mount() {
        window.addEventListener('message', receiveSaved);
        window.onlyOfficeWorkspace = api;
        window.dispatchEvent(new Event('onlyoffice:ready'));
    }

    function unmount() {
        window.removeEventListener('message', receiveSaved);
        if (window.onlyOfficeWorkspace === api) delete window.onlyOfficeWorkspace;
        children.clear();
    }

    return { showPopup, restorePopup, closePopup, emitSaved, mount, unmount };
}
