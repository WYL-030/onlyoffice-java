const filenameOrder = new Intl.Collator('zh-CN', { numeric: true, sensitivity: 'base' });

/** 在副本上排序，文件名使用自然顺序，缺失日期或大小按零处理。@author WangYunL */
export function sortDocuments(files, order = 'updated-desc') {
    const number = value => Number.isFinite(value) ? value : 0;
    const updated = file => number(new Date(file.updatedAt).getTime());
    return [...files].sort((left, right) => {
        if (order === 'name-asc') return filenameOrder.compare(left.name, right.name);
        if (order === 'name-desc') return filenameOrder.compare(right.name, left.name);
        if (order === 'size-asc') return number(left.size) - number(right.size);
        if (order === 'size-desc') return number(right.size) - number(left.size);
        if (order === 'updated-asc') return updated(left) - updated(right);
        return updated(right) - updated(left);
    });
}
