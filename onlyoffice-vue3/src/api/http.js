// 同源 API 请求、CSRF 凭据和错误提示。@author WangYunL
const apiBase = new URL('./api/', document.baseURI);

export const encode = encodeURIComponent;

export function apiUrl(path) {
    return new URL(path, apiBase).href;
}

/** 分享页可提供独立访问凭证，业务请求继续沿用当前同源身份。@author WangYunL */
export async function request(path, { method = 'GET', json, body, signal, binary = false, includeHeaders = false, requestHeaders, credentials = 'same-origin' } = {}) {
    const headers = new Headers(requestHeaders);
    if (method === 'POST') {
        const csrf = document.cookie.split(/;\s*/).find((cookie) => cookie.startsWith('XSRF-TOKEN='));
        if (csrf) headers.set('X-XSRF-TOKEN', decodeURIComponent(csrf.slice('XSRF-TOKEN='.length)));
    }
    if (json !== undefined) {
        headers.set('Content-Type', 'application/json');
        body = JSON.stringify(json);
    }
    const response = await fetch(apiUrl(path), { method, headers, body, signal, credentials, cache: 'no-store' });
    if (response.ok && binary) {
        const blob = await response.blob();
        // 某些二进制预览同时携带与快照绑定的位置元数据。@author WangYunL
        return includeHeaders ? { blob, headers: response.headers } : blob;
    }
    if (response.status === 204) return null;
    const result = await response.json().catch(() => null);
    if (!response.ok) {
        const error = new Error(result?.message || `请求失败（HTTP ${response.status}）`);
        error.status = response.status;
        throw error;
    }
    // JSON 检查页同样可读取响应标头中的快照版本。@author WangYunL
    return includeHeaders ? { result, headers: response.headers } : result;
}

export function post(path, json) {
    return request(path, { method: 'POST', json });
}

export function message(error, fallback) {
    return error instanceof Error && !(error instanceof TypeError) ? error.message : fallback;
}
