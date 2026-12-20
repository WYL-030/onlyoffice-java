import { readLibraryFileLink } from './libraryFileLink.js';

export const conversionQueueLimit = 20;
export const conversionPlanFileLimit = 64 * 1024;
const kind = 'onlyoffice-conversion-plan';
const targetFormat = /^[a-z0-9]{1,12}$/;
const digestFormat = /^[0-9a-f]{64}$/;

/**
 * 判断源文件是否支持使用保存历史。
 * @param {object} file 转换来源。
 * @returns {boolean} 普通可编辑 Office 格式返回 true。
 * @author WangYunL
 * @date 2026-12-19
 */
export function supportsConversionRevision(file) {
    return ['docx', 'xlsx', 'pptx'].includes(file?.fileType);
}

/**
 * 将同一原稿的执行时现稿和各固定版本分组。
 * @param {string} id 队列源文件标识。
 * @param {object|null} revision 归档引用，留空表示现稿。
 * @returns {string} 源版本分组键。
 * @author WangYunL
 * @date 2026-12-19
 */
export function conversionSourceKey(id, revision) {
    return revision ? `${id}/${revision.fileId}/${revision.digest}` : id;
}

/**
 * 校验固定版本并只保留服务端需要的归档坐标，供方案、会话和转换请求共用。
 * @param {object} revision 包含历史文件标识和完整摘要的引用。
 * @returns {object} 规范化的文件标识与摘要。
 * @throws {Error} 归档引用缺失或损坏。
 * @author WangYunL
 * @date 2026-12-19
 */
export function conversionRevisionReference(revision) {
    const fileId = readLibraryFileLink(revision?.fileId);
    if (!fileId || typeof revision.digest !== 'string' || !digestFormat.test(revision.digest)) {
        throw new Error('缺少有效的源版本。请重新选择版本或导入有效方案。');
    }
    return { fileId, digest: revision.digest };
}

/**
 * 生成可见的源版本名称，导入方案没有标记名时使用摘要前缀。
 * @param {object|null} revision 归档引用，留空表示现稿。
 * @returns {string} 源版本说明。
 * @author WangYunL
 * @date 2026-12-19
 */
export function conversionRevisionLabel(revision) {
    return revision ? revision.label || `固定版本 · ${revision.digest.slice(0, 12)}` : '执行时的当前稿';
}

/**
 * 用原稿、源版本和输出格式共同识别转换项。
 * @param {string} id 源文件标识。
 * @param {string} target 目标格式。
 * @param {object|null} revision 归档引用，留空表示现稿。
 * @returns {string} 供队列和方案去重的输出键。
 * @author WangYunL
 * @date 2026-12-19
 */
export function conversionOutputKey(id, target, revision) {
    return conversionSourceKey(id, revision) + '/' + target;
}

/**
 * 保存重建队列所需的文件、版本和格式，现稿方案继续使用版本 2。
 * @param {Array<object>} rows 按执行顺序排列的队列项。
 * @returns {string} 带类型和版本的 JSON 文本。
 * @author WangYunL
 * @date 2026-12-19
 */
export function serializeConversionPlan(rows) {
    const version = rows.some(row => row.sourceRevision) ? 3 : 2;
    return JSON.stringify({ kind, version, files: rows.map(({ file, target, sourceRevision }) => ({
        id: file.id, sourceName: file.name, target,
        ...(version === 3 && { sourceRevision: sourceRevision ? conversionRevisionReference(sourceRevision) : null })
    })) }, null, 2) + '\n';
}

/**
 * 验证各版方案的结构和唯一性，源文件和目标可用性由当前账号的目录核对。
 * @param {string} text 读取到的 JSON 文本，可含 UTF-8 签名。
 * @returns {Array<object>} 按方案顺序排列的转换配置。
 * @throws {Error} 文件结构、版本引用或重复项检查失败。
 * @author WangYunL
 * @date 2026-12-19
 */
export function readConversionPlan(text) {
    let data;
    try {
        data = JSON.parse(text.replace(/^\uFEFF/, ''));
    } catch {
        throw invalid();
    }
    const legacy = data?.version === 1;
    if (data?.kind !== kind || ![1, 2, 3].includes(data.version) || !Array.isArray(data.files)) throw invalid();
    if (!data.files.length || data.files.length > conversionQueueLimit) throw invalid();
    const seen = new Set();
    return data.files.map(item => {
        const id = readLibraryFileLink(item?.id);
        const name = item?.sourceName;
        const target = item?.target;
        if (!id || typeof name !== 'string' || !name.trim() || name.length > 512
            || typeof target !== 'string' || !targetFormat.test(target)) throw invalid();
        const sourceRevision = readSourceRevision(data.version, item);
        const key = legacy ? id : conversionOutputKey(id, target, sourceRevision);
        if (seen.has(key)) throw new Error(legacy ? '旧版方案内的源文件重复。' : '方案内同一源文件的目标格式重复。');
        seen.add(key);
        return { id, sourceName: name, target, legacy, sourceRevision };
    });
}

/**
 * 识别各版方案的源版本字段，版本 3 通过显式的 null 声明现稿。
 * @param {number} version 方案版本号。
 * @param {object} item 单个转换配置。
 * @returns {object|null} 固定版本引用或现稿标志。
 * @author WangYunL
 * @date 2026-12-19
 */
function readSourceRevision(version, item) {
    if (version < 3) {
        if (Object.hasOwn(item, 'sourceRevision')) throw invalid();
        return null;
    }
    return item.sourceRevision === null ? null : conversionRevisionReference(item.sourceRevision);
}

/**
 * 创建通用的方案格式错误。
 * @returns {Error} 可直接在导入面板展示的错误。
 * @author WangYunL
 * @date 2026-12-19
 */
function invalid() {
    return new Error('请选择有效的格式转换方案 JSON，每份方案最多 20 项。');
}
