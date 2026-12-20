/** 文件库按二进制单位换算，筛选边界统一保存为整数字节。@author WangYunL @date 2026-12-19 */
const unitBytes = { B: 1, KB: 1024, MB: 1024 ** 2, GB: 1024 ** 3 };
export const libraryFileSizeUnits = Object.keys(unitBytes);
const maxInputLength = 64;

/**
 * 将已保存的字节数还原为可精确往返的输入值，优先选用小数部分不超过三位的较大单位。
 * @param {number|null} bytes 已应用的整数字节数，空值表示不限。
 * @returns {{value: string, unit: string}} 输入框内容与对应单位。
 * @author WangYunL
 * @date 2026-12-19
 */
export function libraryFileSizeInput(bytes) {
    if (bytes == null) return { value: '', unit: 'MB' };
    for (const unit of ['GB', 'MB', 'KB']) {
        const factor = unitBytes[unit];
        if (bytes >= factor && (bytes % factor) * 1000 % factor === 0) {
            return { value: String(bytes / factor), unit };
        }
    }
    return { value: String(bytes), unit: 'B' };
}

/**
 * 用十进制整数分子和分母换算，避免浮点误差将临界值偏移一个字节。
 * @param {{value: string, unit: string}} input 单侧输入草稿。
 * @param {boolean} lower 为 true 时最小值向上取整，最大值向下取整。
 * @returns {number|null} 整数字节边界，空白输入返回 null。
 * @throws {Error} 输入格式或精度超出允许范围。
 * @author WangYunL
 * @date 2026-12-19
 */
function parseBoundary(input, lower) {
    const text = input.value.trim();
    if (!text) return null;
    const field = lower ? '最小值' : '最大值';
    if (text.length > maxInputLength || !/^(?:\d+(?:\.\d*)?|\.\d+)$/.test(text) || !libraryFileSizeUnits.includes(input.unit)) {
        throw new Error(`${field}请填写非负整数或小数，最多 ${maxInputLength} 个字符。`);
    }
    const [whole, fraction = ''] = text.split('.');
    const numerator = BigInt(whole + fraction) * BigInt(unitBytes[input.unit]);
    const divisor = 10n ** BigInt(fraction.length);
    if (numerator > BigInt(Number.MAX_SAFE_INTEGER) * divisor) {
        throw new Error(`${field}超出范围，最多支持 ${Number.MAX_SAFE_INTEGER} B。`);
    }
    return Number(lower ? (numerator + divisor - 1n) / divisor : numerator / divisor);
}

/**
 * 校验大小草稿，确认区间中至少有一个可匹配的整数字节数。
 * @param {object} draft 包含 min、max 两端的数值及单位。
 * @returns {{min: number|null, max: number|null}} 可直接应用的闭区间。
 * @throws {Error} 边界无效、最小值超过最大值或区间中没有整数字节数。
 * @author WangYunL
 * @date 2026-12-19
 */
export function parseLibraryFileSizes(draft) {
    const min = parseBoundary(draft.min, true);
    const max = parseBoundary(draft.max, false);
    if (min !== null && max !== null && min > max) {
        throw new Error('最小值应小于或等于最大值，范围内至少应包含一个整数字节值。');
    }
    return { min, max };
}

/**
 * 用文件原始字节数判断是否落入当前范围。
 * @param {number} bytes 文件元数据的字节数。
 * @param {{min: number|null, max: number|null}} range 已应用的上下限。
 * @returns {boolean} 未设条件时保留所有文件，有条件时仅保留大小已知且符合范围的文件。
 * @author WangYunL
 * @date 2026-12-19
 */
export function matchesLibraryFileSize(bytes, { min, max }) {
    if (min == null && max == null) return true;
    return Number.isSafeInteger(bytes) && bytes >= 0 && (min == null || bytes >= min) && (max == null || bytes <= max);
}

/**
 * 输出精确的单侧大小，避免显示时四舍五入造成筛选边界歧义。
 * @param {number} bytes 已设定的整数字节数。
 * @returns {string} 数字与单位。
 * @author WangYunL
 * @date 2026-12-19
 */
function sizeLabel(bytes) {
    const { value, unit } = libraryFileSizeInput(bytes);
    return value + ' ' + unit;
}

/**
 * 为文件库的筛选入口生成当前大小条件说明。
 * @param {{min: number|null, max: number|null}} range 已应用的整数字节范围。
 * @returns {string} 双侧或单侧条件，未设置时返回空字符串。
 * @author WangYunL
 * @date 2026-12-19
 */
export function describeLibraryFileSize({ min, max }) {
    if (min == null) return max == null ? '' : '≤ ' + sizeLabel(max);
    if (max == null) return '≥ ' + sizeLabel(min);
    if (min === max) return sizeLabel(min);
    return sizeLabel(min) + ' 至 ' + sizeLabel(max);
}
