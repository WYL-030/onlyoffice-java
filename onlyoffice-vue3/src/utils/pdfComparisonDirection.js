/** 比较方向控制新增与移除，其他类型保持原含义。@author WangYunL */
export function reverseComparisonKind(kind) {
    if (kind === 'added') return 'removed';
    if (kind === 'removed') return 'added';
    return kind;
}

export function reverseComparisonSide(side) {
    if (side === 'left') return 'right';
    if (side === 'right') return 'left';
    return side;
}

export function reverseComparisonPairId(id) {
    const match = /^(manual-)?(\d+)-(\d+)$/.exec(id);
    return match ? `${match[1] || ''}${match[3]}-${match[2]}` : id;
}

/** 保留既有配对关系，互换两侧内容及备注、链接的增删方向。@author WangYunL */
export function reverseComparisonPair(pair) {
    const linkChanges = pair.linkChanges ? {
        ...pair.linkChanges,
        items: pair.linkChanges.items.map(item => ({
            ...item, before: item.after, after: item.before,
            operation: item.operation === '新增' ? '删除' : (item.operation === '删除' ? '新增' : item.operation)
        }))
    } : pair.linkChanges;
    return {
        ...pair, id: reverseComparisonPairId(pair.id), left: pair.right, right: pair.left,
        state: reverseComparisonKind(pair.state), leftHidden: pair.rightHidden, rightHidden: pair.leftHidden,
        leftNotes: pair.rightNotes, rightNotes: pair.leftNotes, noteState: reverseComparisonKind(pair.noteState), linkChanges,
        leftTransition: pair.rightTransition, rightTransition: pair.leftTransition,
        leftAnimation: pair.rightAnimation, rightAnimation: pair.leftAnimation
    };
}
