import { comparisonChangeLabels, comparisonOperationLabels, comparisonScopeLabels } from './comparisonChanges.js';
import { comparisonDeltaThreshold, comparisonDeltaUnitLabels, comparisonNumberDirectionLabels } from './comparisonNumberDirection.js';

export const wordFilterPresetsKey = 'onlyoffice.word.compare.filter-presets.v1';
const reviewStates = ['all', 'pending', 'reviewed'];

function choice(labels, value) { return typeof value === 'string' && Object.hasOwn(labels, value) ? value : 'all'; }

/** 预设只记录可跨文档使用的结构化条件。@author WangYunL */
export function wordFilterPresetCriteria(criteria) {
    const numbersOnly = criteria?.numbersOnly === true;
    const input = numbersOnly && typeof criteria?.minimumDelta === 'string' ? criteria.minimumDelta.trim().slice(0, 32) : '';
    return {
        category: choice(comparisonChangeLabels, criteria?.category),
        operation: choice(comparisonOperationLabels, criteria?.operation),
        scope: choice(comparisonScopeLabels, criteria?.scope),
        reviewState: reviewStates.includes(criteria?.reviewState) ? criteria.reviewState : 'all',
        hideWhitespace: criteria?.hideWhitespace === true,
        numbersOnly,
        numberDirection: numbersOnly ? choice(comparisonNumberDirectionLabels, criteria?.numberDirection) : 'all',
        minimumDelta: comparisonDeltaThreshold(input) ? input : '',
        deltaUnit: numbersOnly && Object.hasOwn(comparisonDeltaUnitLabels, criteria?.deltaUnit) ? criteria.deltaUnit : 'plain'
    };
}

export function wordFilterPresetName(name) {
    return typeof name === 'string' ? name.trim().slice(0, 40) : '';
}

export function wordFilterPresetId(name) { return 'saved:' + name.toLocaleLowerCase(); }

export function readWordFilterPresets() {
    try {
        const raw = JSON.parse(window.localStorage.getItem(wordFilterPresetsKey));
        if (!Array.isArray(raw)) return [];
        const saved = new Map();
        for (const entry of raw) {
            const name = wordFilterPresetName(entry?.name);
            if (name) saved.set(wordFilterPresetId(name), { name, criteria: wordFilterPresetCriteria(entry.criteria) });
        }
        return [...saved.values()];
    } catch {
        return [];
    }
}

export function writeWordFilterPresets(presets) {
    window.localStorage.setItem(wordFilterPresetsKey, JSON.stringify(presets));
}
