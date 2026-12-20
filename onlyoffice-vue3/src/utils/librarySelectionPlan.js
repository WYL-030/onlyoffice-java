/** 勾选清单只保存已选文件的识别信息和顺序。@author WangYunL */
const kind = 'onlyoffice-library-selection';
const version = 1;
const fileId = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const savedTime = /^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,9})?Z$/;
export const selectionPlanSizeLimit = 32 * 1024;

export function writeLibrarySelection(files) {
    return JSON.stringify({ kind, version, files: files.map(({ id, name, updatedAt }) => ({ id, name, updatedAt })) }, null, 2);
}

export function readLibrarySelection(text, limit) {
    let plan;
    try {
        plan = JSON.parse(text);
    } catch {
        throw new Error('无法读取勾选清单，请选择导出的 JSON 文件。');
    }
    if (plan?.kind !== kind || plan.version !== version || !Array.isArray(plan.files)
        || !plan.files.length || plan.files.length > limit) {
        throw new Error(`勾选清单格式无效，须使用受支持版本并包含 1 至 ${limit} 个文件。`);
    }
    const seen = new Set();
    return plan.files.map(item => {
        if (!item || typeof item.id !== 'string' || !fileId.test(item.id) || seen.has(item.id)
            || typeof item.name !== 'string' || !item.name.trim() || item.name.length > 200
            || typeof item.updatedAt !== 'string' || !savedTime.test(item.updatedAt) || !Number.isFinite(Date.parse(item.updatedAt))) {
            throw new Error('勾选清单包含无效或重复的文件记录。');
        }
        seen.add(item.id);
        return { id: item.id, name: item.name, updatedAt: item.updatedAt };
    });
}
