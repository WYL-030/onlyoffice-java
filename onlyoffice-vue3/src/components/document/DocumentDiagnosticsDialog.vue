<template>
    <ElDialog v-model="visible" title="文档服务诊断" width="min(570px, calc(100% - 28px))" class="document-dialog" append-to-body>
        <div class="document-dialog__stack">
            <dl class="diagnostic-results" aria-live="polite">
                <div><dt>Java 连接文档服务</dt><dd>{{ connection.server }}</dd></div>
                <div><dt>浏览器加载编辑器</dt><dd>{{ connection.browser }}</dd></div>
                <div><dt>签名取件与 PDF 转换</dt><dd>{{ conversionStatus }}</dd></div>
                <div><dt>中文 PDF 渲染</dt><dd>{{ cjkStatus }}</dd></div>
            </dl>
            <p v-if="hint" class="form-help">{{ hint }}</p>
            <p class="form-help">取件转换使用临时样本，检查常规和加粗中文。编辑保存请查看编辑器保存状态和文件保存记录。</p>
            <div class="document-dialog__footer">
                <ElButton native-type="button" :disabled="checking" @click="check">重新检查</ElButton>
                <ElButton type="primary" native-type="button" :loading="probing" :disabled="checking || !available" @click="probe">测试取件和转换</ElButton>
            </div>
        </div>
    </ElDialog>
</template>

<script setup>
import { computed, reactive, ref } from 'vue';
import { ElButton, ElDialog } from 'element-plus';
import { post, request } from '@/api/http.js';
import { loadDocsApi } from '@/utils/docsApiLoader.js';

/** 显示 Java、浏览器、转换与中文字体的实际诊断结果。@author WangYunL */
const visible = ref(false);
const checking = ref(false);
const probing = ref(false);
const available = ref(false);
const probeResult = ref('pending');
const cjkResult = ref('not_tested');
const connection = reactive({ server: '未检查', browser: '未检查' });
const conversionStatus = computed(() => probing.value ? '测试中…' : ({ pending: '未测试', passed: '通过', failed: '未通过',
    unavailable: '文档服务不可达', busy: '已有测试运行中', source_unreachable: '文档服务取件失败',
    invalid_token: '转换签名被拒绝' }[probeResult.value] || '未通过'));
const cjkStatus = computed(() => probing.value ? '测试中…' : ({ not_tested: '未测试', passed: '通过',
    missing_glyphs: '中文缺字', unverified: '未能核验' }[cjkResult.value] || '未测试'));
const hint = computed(() => {
    if (probeResult.value === 'source_unreachable') return '请从 Document Server 所在容器或机器检查 Java 取件地址是否可达。';
    if (probeResult.value === 'invalid_token') return '请核对 Java 和 Document Server 的 JWT 密钥及签名设置。';
    if (probeResult.value === 'failed') return '请核对文档服务能否访问 Java 的取件地址、双方 JWT 配置及文档服务转换日志。';
    if (cjkResult.value === 'missing_glyphs') return '转换已完成。请在 Document Server 安装中文字体并刷新字体目录，再重试。';
    if (probeResult.value === 'unavailable' || connection.server === '无法连接') return '请检查文档服务是否启动，以及 Java 使用的文档服务地址。';
    if (connection.browser === '加载失败') return '请检查浏览器能访问文档服务，以及 HTTPS 页面与文档服务使用的协议。';
    return '';
});

async function check() {
    if (checking.value) return;
    checking.value = true;
    available.value = false;
    connection.server = '检查中…';
    connection.browser = '检查中…';
    try {
        const status = await request('onlyoffice/diagnostics');
        available.value = status.available;
        connection.server = status.available ? '可用' : '无法连接';
        try {
            await loadDocsApi(status.browserUrl);
            connection.browser = '可用';
        } catch {
            connection.browser = '加载失败';
        }
    } catch {
        connection.server = '诊断接口不可用';
        connection.browser = '未检查';
    } finally { checking.value = false; }
}

async function probe() {
    if (probing.value || !available.value) return;
    probing.value = true;
    try {
        const result = await post('onlyoffice/diagnostics/conversion', {});
        probeResult.value = result.conversion;
        cjkResult.value = result.cjkRendering;
    } catch {
        probeResult.value = 'failed';
        cjkResult.value = 'not_tested';
    }
    finally { probing.value = false; }
}

function show() {
    visible.value = true;
    void check();
}
defineExpose({ show });
</script>

<style scoped>
/* 各环节结果单独对齐，重试时保留可读状态。@author WangYunL */
.diagnostic-results { margin: 0; border: 1px solid var(--office-line); border-radius: 8px; }
.diagnostic-results div { display: flex; justify-content: space-between; align-items: baseline; flex-wrap: wrap; gap: 6px 12px; padding: 10px 12px; }
.diagnostic-results div + div { border-top: 1px solid var(--office-line); }
.diagnostic-results dd { margin: 0; color: var(--office-muted); }
</style>
