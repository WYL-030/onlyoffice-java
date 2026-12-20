/** 对 XLSX 已保存的十进制字符串做整数运算，避免二进制小数在门槛两侧漂移。@author WangYunL */
function readDecimal(value) {
    if (typeof value !== 'string' || value.length > 512) return null;
    const match = /^([+-]?)(\d*)(?:\.(\d+))?$/.exec(value.trim());
    if (!match || (!match[2] && !match[3])) return null;
    const fraction = match[3] || '';
    return { units: BigInt(match[1] + match[2] + fraction), scale: fraction.length };
}

function scaled({ units, scale }, targetScale) {
    return units * 10n ** BigInt(targetScale - scale);
}

function absolute(units) {
    return units < 0n ? -units : units;
}

/** 最小差额必须非负，零表示保留所有实际数值变化。@author WangYunL */
export function readWorkbookThreshold(value) {
    const threshold = readDecimal(value);
    return threshold && threshold.units >= 0n ? threshold : null;
}

/** 文本数字、空白或无数值缓存的公式不参与运算。@author WangYunL */
export function workbookNumericDelta(change) {
    if (change.before?.type !== 'number' || change.after?.type !== 'number') return null;
    const before = readDecimal(change.before.value);
    const after = readDecimal(change.after.value);
    if (!before || !after) return null;
    const scale = Math.max(before.scale, after.scale);
    const original = scaled(before, scale);
    const units = scaled(after, scale) - original;
    return units ? { units, scale, basis: absolute(original) } : null;
}

/** 方向比较使用差额符号，门槛比较使用差额绝对值且包含边界。@author WangYunL */
export function matchesWorkbookDelta(delta, { threshold, direction, unit }) {
    if (!delta || (direction === 'increase' && delta.units < 0n) || (direction === 'decrease' && delta.units > 0n)) return false;
    // 百分比门槛用交叉乘法精确判断，小数取舍只影响显示。@author WangYunL
    if (unit === 'percent') {
        return delta.basis > 0n && absolute(delta.units) * 100n * 10n ** BigInt(threshold.scale) >= threshold.units * delta.basis;
    }
    const scale = Math.max(delta.scale, threshold.scale);
    return absolute(scaled(delta, scale)) >= scaled(threshold, scale);
}

/** 缺少双侧数值的条目排在最后；同额返回 0，由稳定排序保留原顺序。@author WangYunL */
export function compareWorkbookDeltas(left, right, order) {
    if (!left || !right) return Number(Boolean(right)) - Number(Boolean(left));
    const scale = Math.max(left.scale, right.scale);
    let leftUnits = scaled(left, scale);
    let rightUnits = scaled(right, scale);
    if (order === 'absolute') {
        leftUnits = absolute(leftUnits);
        rightUnits = absolute(rightUnits);
    }
    if (leftUnits === rightUnits) return 0;
    const ascending = leftUnits < rightUnits ? -1 : 1;
    return order === 'ascending' ? ascending : -ascending;
}

/** 以可核对的十进制文本显示差额，保留正负方向。@author WangYunL */
export function formatWorkbookDelta({ units, scale }) {
    const negative = units < 0n;
    const digits = String(absolute(units)).padStart(scale + 1, '0');
    const whole = scale ? digits.slice(0, -scale) : digits;
    const fraction = scale ? digits.slice(-scale).replace(/0+$/, '') : '';
    return (negative ? '-' : '+') + whole + (fraction ? '.' + fraction : '');
}

/** 以原值绝对值为基准显示百分比，负数基准的方向仍与差额一致。@author WangYunL */
export function formatWorkbookPercent({ units, basis }) {
    if (!basis) return '';
    const numerator = absolute(units) * 100000000n;
    const rounded = (numerator + basis / 2n) / basis;
    if (!rounded) return (units < 0n ? '-' : '+') + '<0.000001%';
    return formatWorkbookDelta({ units: units < 0n ? -rounded : rounded, scale: 6 }) + '%';
}
