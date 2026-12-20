<template>
    <div class="share-qr">
        <ElButton class="workspace-action" :aria-expanded="visible" @click="toggle">{{ visible ? '收起二维码' : '显示二维码' }}</ElButton>
        <div v-if="visible" class="share-qr__preview">
            <p v-if="error" class="document-dialog__error" role="alert">{{ error }}</p>
            <p v-else-if="!ready" class="form-help" role="status">正在生成二维码…</p>
            <canvas ref="canvas" v-show="ready" role="img" aria-label="限时分享二维码"></canvas>
            <template v-if="ready">
                <p class="form-help">{{ loopback ? '当前链接使用本机地址，手机无法通过这个地址访问工作台。' : '使用可访问工作台的设备扫码打开。' }}</p>
                <ElButton class="workspace-action" @click="download">下载二维码 PNG</ElButton>
            </template>
        </div>
    </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import { ElButton } from 'element-plus';
import { saveDownload } from '@/utils/attachmentDownload.js';

/** 从当前分享链接本地绘制二维码，不向外部服务传送链接。@author WangYunL */
const props = defineProps({ link: { type: String, required: true } });
const visible = ref(false);
const ready = ref(false);
const error = ref('');
const canvas = ref(null);
const loopback = computed(() => /^(localhost|127\.[0-9.]+|\[::1\])$/i.test(new URL(props.link).hostname));
let generation = 0;

function reset() {
    generation++;
    visible.value = false;
    ready.value = false;
    error.value = '';
}

async function toggle() {
    if (visible.value) {
        reset();
        return;
    }
    const current = ++generation;
    const link = props.link;
    visible.value = true;
    try {
        const [{ default: createQr }] = await Promise.all([import('qrcode-generator'), nextTick()]);
        if (current !== generation || !canvas.value) return;
        const qr = createQr(0, 'M');
        qr.addData(link, 'Byte');
        qr.make();
        const count = qr.getModuleCount();
        const quietZone = 4;
        const scale = 8;
        const target = canvas.value;
        target.width = target.height = (count + quietZone * 2) * scale;
        const context = target.getContext('2d', { alpha: false });
        context.fillStyle = '#fff';
        context.fillRect(0, 0, target.width, target.height);
        context.fillStyle = '#000';
        for (let row = 0; row < count; row++) {
            for (let column = 0; column < count; column++) {
                if (qr.isDark(row, column)) context.fillRect((column + quietZone) * scale, (row + quietZone) * scale, scale, scale);
            }
        }
        ready.value = true;
    } catch {
        if (current === generation) error.value = '暂时无法生成二维码，可复制分享链接。';
    }
}

function download() {
    if (!ready.value || !canvas.value) return;
    const current = generation;
    canvas.value.toBlob(blob => {
        if (current !== generation) return;
        if (blob) saveDownload(blob, '文档限时分享二维码.png');
        else error.value = '暂时无法下载二维码。';
    }, 'image/png');
}

watch(() => props.link, reset);
onBeforeUnmount(reset);
</script>

<style scoped>
.share-qr { display: grid; gap: 8px; justify-items: start; }
.share-qr__preview { display: grid; gap: 8px; justify-items: start; width: 100%; }
.share-qr__preview p { margin: 0; }
.share-qr canvas { width: min(256px, 100%); height: auto; image-rendering: pixelated; }
</style>
