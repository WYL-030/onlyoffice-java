/** 把相邻的差异像素格合成可定位区域，区域表示画面范围而非单独的文字改动。@author WangYunL */
export function createComparisonRegions(width, height) {
    const size = Math.max(12, Math.ceil(Math.max(width, height) / 48));
    const columns = Math.ceil(width / size);
    const rows = Math.ceil(height / size);
    const marked = new Uint8Array(columns * rows);

    function add(x, y) {
        marked[Math.floor(y / size) * columns + Math.floor(x / size)] = 1;
    }

    function visit(start) {
        const pending = [start];
        marked[start] = 0;
        let top = rows;
        let bottom = 0;
        let left = columns;
        let right = 0;
        while (pending.length) {
            const index = pending.pop();
            const column = index % columns;
            const row = Math.floor(index / columns);
            left = Math.min(left, column);
            right = Math.max(right, column);
            top = Math.min(top, row);
            bottom = Math.max(bottom, row);
            for (let y = Math.max(0, row - 1); y <= Math.min(rows - 1, row + 1); y++) {
                for (let x = Math.max(0, column - 1); x <= Math.min(columns - 1, column + 1); x++) {
                    const neighbor = y * columns + x;
                    if (!marked[neighbor]) continue;
                    marked[neighbor] = 0;
                    pending.push(neighbor);
                }
            }
        }
        return { left: left * size, top: top * size, right: Math.min(width, (right + 1) * size), bottom: Math.min(height, (bottom + 1) * size) };
    }

    function collect() {
        const result = [];
        for (let index = 0; index < marked.length; index++) {
            if (marked[index]) result.push(visit(index));
        }
        return result;
    }

    return { add, collect };
}

/** 使用各侧纸张边界裁切，允许在公共缩略图坐标系中表示同一区域。@author WangYunL */
export function comparisonRegionStyles(region, source, width = source.width, height = source.height) {
    const right = Math.min(source.width, region.right);
    const bottom = Math.min(source.height, region.bottom);
    if (right <= region.left || bottom <= region.top) return null;
    return {
        left: `${region.left * 100 / width}%`, top: `${region.top * 100 / height}%`,
        width: `${(right - region.left) * 100 / width}%`, height: `${(bottom - region.top) * 100 / height}%`
    };
}
