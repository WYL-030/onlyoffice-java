/** 保留共同前后文，只有在计算开销可控时细分中间有变化的片段。@author WangYunL */
export function markComparisonTokens(left, right, separator = '', limit = 60000) {
    const commonLeft = new Set();
    const commonRight = new Set();
    const mark = (a, b) => {
        commonLeft.add(a);
        commonRight.add(b);
    };
    let start = 0;
    let leftEnd = left.length;
    let rightEnd = right.length;
    while (start < leftEnd && start < rightEnd && left[start] === right[start]) {
        mark(start, start);
        start++;
    }
    while (start < leftEnd && start < rightEnd && left[leftEnd - 1] === right[rightEnd - 1]) mark(--leftEnd, --rightEnd);
    const coarse = (leftEnd - start) * (rightEnd - start) > limit;
    if (!coarse && start < leftEnd && start < rightEnd) alignCommonTokens(left, right, start, leftEnd, rightEnd, mark);
    return { left: collectRuns(left, commonLeft, separator), right: collectRuns(right, commonRight, separator), coarse };
}

function alignCommonTokens(left, right, start, leftEnd, rightEnd, mark) {
    const width = rightEnd - start + 1;
    const count = new Uint16Array((leftEnd - start + 1) * width);
    const index = (a, b) => (a - start) * width + b - start;
    for (let a = leftEnd - 1; a >= start; a--) {
        for (let b = rightEnd - 1; b >= start; b--) {
            count[index(a, b)] = left[a] === right[b] ? count[index(a + 1, b + 1)] + 1
                : Math.max(count[index(a + 1, b)], count[index(a, b + 1)]);
        }
    }
    let a = start;
    let b = start;
    while (a < leftEnd && b < rightEnd) {
        if (left[a] === right[b]) mark(a++, b++);
        else if (count[index(a + 1, b)] >= count[index(a, b + 1)]) a++;
        else b++;
    }
}

function collectRuns(tokens, common, separator) {
    const runs = [];
    tokens.forEach((token, index) => {
        const changed = !common.has(index);
        const text = index + 1 < tokens.length ? token + separator : token;
        const previous = runs.at(-1);
        if (previous?.changed === changed) previous.text += text;
        else runs.push({ text, changed });
    });
    return runs;
}
