import { createComparisonRegions } from './pdfComparisonRegions.js';

export const defaultPdfComparisonTolerance = 16;
export const pdfComparisonBodyMargin = 0.075;
/** 区域链接和画面工具使用同一组灵敏度值。@author WangYunL */
export const pdfComparisonToleranceOptions = [
    { value: 8, label: '灵敏' }, { value: defaultPdfComparisonTolerance, label: '标准' }, { value: 32, label: '宽松' }
];

/** 优先用可见画面一致的页作锚点，其次对齐两份文档中各自唯一的相同正文。@author WangYunL */
export function alignPdfPages(original, revised) {
    const leftText = original.map(page => page.anchorText ?? page.text);
    const rightText = revised.map(page => page.anchorText ?? page.text);
    const leftCounts = textCounts(leftText);
    const rightCounts = textCounts(rightText);
    const width = revised.length + 1;
    const scores = new Uint32Array((original.length + 1) * width);
    const anchors = new Uint8Array(scores.length);
    const textWeight = original.length + revised.length + 1;
    const exactWeight = textWeight ** 2;
    const scanMatches = matchSimilarScans(original, revised);
    for (let a = original.length - 1; a >= 0; a--) {
        for (let b = revised.length - 1; b >= 0; b--) {
            const position = a * width + b;
            const old = original[a];
            const next = revised[b];
            const exact = old.visual === next.visual;
            const text = leftText[a];
            const hasCommonText = text && text === rightText[b]
                && leftCounts.get(text) === 1 && rightCounts.get(text) === 1;
            const match = exact ? exactWeight : (hasCommonText ? textWeight : Number(scanMatches.get(a) === b));
            const diagonal = scores[position + width + 1] + match;
            const omitLeft = scores[position + width];
            const omitRight = scores[position + 1];
            if (match && diagonal >= omitLeft && diagonal >= omitRight) {
                scores[position] = diagonal;
                anchors[position] = 1;
            } else {
                scores[position] = Math.max(omitLeft, omitRight);
            }
        }
    }

    const pairs = [];
    let from = 0;
    let to = 0;
    let a = 0;
    let b = 0;
    const appendGap = () => {
        alignGap(original.slice(from, a), revised.slice(to, b), pairs);
        from = a;
        to = b;
    };
    while (a < original.length && b < revised.length) {
        const position = a * width + b;
        if (anchors[position]) {
            appendGap();
            pairs.push(describePdfPair(original[a++], revised[b++]));
            from = a;
            to = b;
        } else if (scores[position + width] >= scores[position + 1]) {
            a++;
        } else {
            b++;
        }
    }
    a = original.length;
    b = revised.length;
    appendGap();
    return pairs;
}

/** 扫描页无文字时，只有双方最佳且明显优于其他候选，才把相似画面视为锚点。@author WangYunL */
function matchSimilarScans(original, revised) {
    const left = original.map(() => ({ best: Infinity, second: Infinity, index: -1 }));
    const right = revised.map(() => ({ best: Infinity, second: Infinity, index: -1 }));
    const eligibleRight = revised.map(page => !page.text && hasScanContent(page.profile));
    for (const [a, old] of original.entries()) {
        if (old.text || !hasScanContent(old.profile)) continue;
        for (const [b, next] of revised.entries()) {
            if (!eligibleRight[b] || old.size !== next.size) continue;
            const score = old.visual === next.visual ? 0 : profileDistance(old, next);
            addCandidate(left[a], score, b);
            addCandidate(right[b], score, a);
        }
    }
    const matches = new Map();
    for (const [a, candidate] of left.entries()) {
        if (!distinct(candidate)) continue;
        const other = right[candidate.index];
        if (other?.index === a && distinct(other)) matches.set(a, candidate.index);
    }
    return matches;
}

function hasScanContent(profile) {
    if (!profile?.length) return false;
    let contrast = 0;
    for (let offset = 0; offset < profile.length; offset += 4) {
        const red = profile[offset];
        const green = profile[offset + 1];
        const blue = profile[offset + 2];
        contrast += Math.max(red, green, blue) - Math.min(red, green, blue);
        contrast += 255 - (red + green + blue) / 3;
    }
    return contrast / (profile.length / 4) >= 9;
}

function addCandidate(candidate, score, index) {
    if (score < candidate.best) {
        candidate.second = candidate.best;
        candidate.best = score;
        candidate.index = index;
    } else if (score < candidate.second) {
        candidate.second = score;
    }
}

function distinct(candidate) {
    return candidate.index >= 0 && candidate.best <= 8 && candidate.second - candidate.best >= 2;
}

/** 在锚点之间保持页序，页数不同时以缩略画面相似度找出较可能的对应页。@author WangYunL */
function alignGap(original, revised, result) {
    if (original.length === revised.length) {
        original.forEach((page, index) => result.push(describePdfPair(page, revised[index])));
        return;
    }
    const longerOnRight = original.length < revised.length;
    const short = longerOnRight ? original : revised;
    const long = longerOnRight ? revised : original;
    const width = long.length + 1;
    const distances = new Float64Array((short.length + 1) * width);
    const matches = new Uint8Array(distances.length);

    for (let a = short.length - 1; a >= 0; a--) {
        distances[a * width + long.length] = Infinity;
        for (let b = long.length - 1; b >= 0; b--) {
            const position = a * width + b;
            const skip = distances[position + 1];
            const use = distances[position + width + 1] + profileDistance(short[a], long[b]);
            if (use <= skip && Number.isFinite(use)) {
                distances[position] = use;
                matches[position] = 1;
            } else {
                distances[position] = skip;
            }
        }
    }
    let a = 0;
    long.forEach((page, b) => {
        const other = matches[a * width + b] ? short[a++] : null;
        result.push(longerOnRight ? describePdfPair(other, page) : describePdfPair(page, other));
    });
}

function profileDistance(left, right) {
    let distance = 0;
    if (left.profile && right.profile) {
        for (let i = 0; i < left.profile.length; i++) distance += Math.abs(left.profile[i] - right.profile[i]);
        distance /= left.profile.length;
    }
    if (left.size !== right.size) distance += 18;
    if (Boolean(left.text) !== Boolean(right.text)) distance += 24;
    return distance;
}

function textCounts(list) {
    const totals = new Map();
    for (const text of list) if (text) totals.set(text, (totals.get(text) || 0) + 1);
    return totals;
}

/** 画面和文字状态也用于已经按幻灯片身份配对的页面。@author WangYunL */
export function describePdfPair(original, revised) {
    const left = original?.number ?? null;
    const right = revised?.number ?? null;
    const textChanged = Boolean(original && revised && original.text !== revised.text);
    const sizeChanged = Boolean(original && revised && original.size !== revised.size);
    // 分开保留画面采样变化与文字层变化，配对及已有状态判断沿用同一口径。@author WangYunL
    const imageChanged = Boolean(original && revised && original.visual !== revised.visual);
    const state = !original ? 'added' : !revised ? 'removed' : (imageChanged || textChanged ? 'changed' : 'same');
    return { left, right, state, sizeChanged, textChanged, imageChanged, id: `${left || 0}-${right || 0}` };
}

/** 画面采样使用两个独立的 32 位摘要，并在页签名中带上像素尺寸。@author WangYunL */
export function pixelSignature(pixels, width, height) {
    let first = 2166136261;
    let second = 5381;
    const packed = new Uint32Array(pixels.buffer, pixels.byteOffset, pixels.byteLength / 4);
    for (const color of packed) {
        first = Math.imul(first ^ color, 16777619);
        second = Math.imul(second, 33) ^ color;
    }
    return `${width}x${height}:${first >>> 0}:${second >>> 0}`;
}

/** 按共同左上角及同一比例逐像素计算遮罩，纸张范围外使用白色。@author WangYunL */
export function comparePagePixels(original, revised, tolerance = defaultPdfComparisonTolerance, locateRegions = false, bodyOnly = false) {
    const left = new Uint8ClampedArray(original.width * original.height * 4);
    const right = new Uint8ClampedArray(revised.width * revised.height * 4);
    const width = Math.max(original.width, revised.width);
    const height = Math.max(original.height, revised.height);
    const regionGrid = locateRegions ? createComparisonRegions(width, height) : null;
    let changed = 0;
    for (let y = 0; y < height; y++) {
        if (bodyOnly && (inPageMargin(y, original.height) || inPageMargin(y, revised.height))) continue;
        for (let x = 0; x < width; x++) {
            const a = x < original.width && y < original.height ? (y * original.width + x) * 4 : -1;
            const b = x < revised.width && y < revised.height ? (y * revised.width + x) * 4 : -1;
            if (colorDifference(original.data, a, revised.data, b) <= tolerance) continue;
            changed++;
            regionGrid?.add(x, y);
            if (a >= 0) {
                left[a] = 223;
                left[a + 1] = 42;
                left[a + 2] = 72;
                left[a + 3] = 152;
            }
            if (b >= 0) {
                right[b] = 14;
                right[b + 1] = 156;
                right[b + 2] = 94;
                right[b + 3] = 152;
            }
        }
    }
    return { left, right, changed, regions: regionGrid?.collect() };
}

/** 仅在纸面范围内排除页首与页尾，保留尺寸不一致时其余正文的差异。@author WangYunL */
function inPageMargin(row, height) {
    const edge = height * pdfComparisonBodyMargin;
    return row < height && (row < edge || row >= height - edge);
}

function colorDifference(left, a, right, b) {
    let result = 0;
    for (let i = 0; i < 3; i++) {
        // PDF 渲染画布为不透明白底，按 RGB 最大通道差值降低少量抗锯齿噪声。@author WangYunL
        const previous = a < 0 ? 255 : left[a + i];
        const next = b < 0 ? 255 : right[b + i];
        result = Math.max(result, Math.abs(previous - next));
    }
    return result;
}
