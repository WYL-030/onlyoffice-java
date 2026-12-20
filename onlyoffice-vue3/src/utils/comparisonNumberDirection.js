import { normalizeComparisonSearchWidth } from './comparisonChangeSearch.js';

export const comparisonNumberDirectionLabels = {
    increased: '数值变大', decreased: '数值变小', equal: '数值相同', incomparable: '无法比较'
};
export const comparisonDeltaUnitLabels = { plain: '普通数值', percentage: '百分点', permille: '千分点' };
const deltaUnits = { '': 'plain', '个百分点': 'percentage', '个千分点': 'permille' };

/** 只比较两个可解析的单值，保留十进制精度并区分量纲。@author WangYunL */
function scalar(value) {
    const text = normalizeComparisonSearchWidth(value || '').trim().replace('−', '-');
    const match = text.match(/^([+-]?)(?:(\d+)(?:\.(\d*))?|\.(\d+))(?:e([+-]?\d+))?([%‰])?$/iu);
    if (!match) return null;
    const [, sign, whole = '', fraction, leadingFraction, exponent = '0', unit = ''] = match;
    const raw = whole + (fraction ?? leadingFraction ?? '');
    const nonzero = raw.search(/[1-9]/);
    if (nonzero < 0) return { sign: 0, unit };
    return { sign: sign === '-' ? -1 : 1, unit,
        magnitude: BigInt(exponent) + BigInt(whole.length - nonzero), digits: raw.slice(nonzero) };
}

function compare(before, after) {
    if (before.sign !== after.sign) return before.sign - after.sign;
    if (!before.sign) return 0;
    if (before.magnitude !== after.magnitude) return (before.magnitude < after.magnitude ? -1 : 1) * before.sign;
    const length = Math.max(before.digits.length, after.digits.length);
    const left = before.digits.padEnd(length, '0');
    const right = after.digits.padEnd(length, '0');
    return (left === right ? 0 : left < right ? -1 : 1) * before.sign;
}

export function comparisonNumberDirection(change) {
    if (Object.hasOwn(comparisonNumberDirectionLabels, change.numberDirection)) return change.numberDirection;
    const before = scalar(change.originalNumbers);
    const after = scalar(change.revisedNumbers);
    if (!before || !after || before.unit !== after.unit) return 'incomparable';
    const order = compare(before, after);
    return order === 0 ? 'equal' : order < 0 ? 'increased' : 'decreased';
}

export function comparisonNumberDirectionLabel(change) {
    return comparisonNumberDirectionLabels[comparisonNumberDirection(change)];
}

/** 最小变化量以非负数输入，筛选只比较同单位的差值绝对值。@author WangYunL */
export function comparisonDeltaThreshold(value) {
    const amount = scalar(value);
    return amount && amount.sign >= 0 && !amount.unit ? amount : null;
}

export function matchesComparisonDelta(change, minimum, unit) {
    const delta = (change.numberDelta || '').match(/^(.+?)(?:\s+(个百分点|个千分点))?$/u);
    if (!delta || deltaUnits[delta[2] || ''] !== unit) return false;
    const amount = scalar(delta[1]);
    if (!amount) return false;
    return compare({ ...amount, sign: Math.abs(amount.sign) }, minimum) >= 0;
}
