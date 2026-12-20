/** 使用 PDF.js 提供的编辑器状态与保存接口，原有阅读器仍可只读运行。@author WangYunL */
export function pdfAnnotationControls(api, viewer, eventBus, signal, callbacks) {
    let manager;
    eventBus.on('annotationeditoruimanager', ({ uiManager }) => { manager = uiManager; }, { signal });
    eventBus.on('annotationeditormodechanged', ({ mode }) => callbacks.editorMode?.(mode), { signal });
    eventBus.on('editingstateschanged', ({ details }) => callbacks.editorState?.({ ...details }), { signal });
    return {
        mode(name) {
            if (!manager) return;
            viewer.annotationEditorMode = { mode: api.AnnotationEditorType[name] };
        },
        action(name) {
            eventBus.dispatch('editingaction', { name });
        },
        color(mode, value) {
            const types = api.AnnotationEditorParamsType;
            const type = { FREETEXT: types.FREETEXT_COLOR, HIGHLIGHT: types.HIGHLIGHT_COLOR, INK: types.INK_COLOR }[mode];
            if (type !== undefined) eventBus.dispatch('switchannotationeditorparams', { type, value });
        },
        commit() { manager?.commitOrRemove(); },
        available() { return Boolean(manager); },
        modes: api.AnnotationEditorType
    };
}

/** 对已有数字签名、PDF 表单和受限文件保留各自的使用边界。@author WangYunL */
export async function verifyAnnotationSource(api, pdf) {
    const [metadata, permissions] = await Promise.all([pdf.getMetadata(), pdf.getPermissions()]);
    if (metadata.info?.IsSignaturesPresent) throw new Error('含数字签名的 PDF 请用原文件查看。');
    if (pdf.isPureXfa || metadata.info?.IsAcroFormPresent) throw new Error('含交互表单的 PDF 请使用 PDF 表单入口。');
    if (permissions && !permissions.has(api.PermissionFlag.MODIFY_ANNOTATIONS)) throw new Error('这份 PDF 的权限设置禁止批注。');
}
