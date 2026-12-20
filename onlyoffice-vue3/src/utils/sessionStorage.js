/** 编辑窗口和保存恢复共用的会话存储，浏览器禁用存储时仍可在当前页面运行。@author WangYunL */
export function readSession(key) {
    try {
        return JSON.parse(sessionStorage.getItem(key));
    } catch {
        return null;
    }
}

export function writeSession(key, value) {
    try {
        sessionStorage.setItem(key, JSON.stringify(value));
    } catch {
        // 受隐私设置限制时，当前页面保留内存状态。@author WangYunL
    }
}
