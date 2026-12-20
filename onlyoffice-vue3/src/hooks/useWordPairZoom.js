import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue';

const presets = ['50', '75', '100', '125', '150', '175', '200', '300', '400', '500'];

/** 共用两侧原生缩放、异步回执以及失败后的独立模式。@author WangYunL */
export function useWordPairZoom(viewers, ready, { beforeApply, afterApply, preference, active, blocked }) {
    const zoomMode = ref('independent');
    const zoomBusy = ref(false);
    const zoomNotice = ref('');
    const support = reactive({ original: false, revised: false });
    const zoomReady = computed(() => ready.value && support.original && support.revised);
    const displayedZoomPresets = computed(() => {
        const value = zoomMode.value;
        return /^[0-9]+$/.test(value) && !presets.includes(value)
            ? [...presets, value].sort((one, another) => Number(one) - Number(another)) : presets;
    });
    let operation = 0;

    function setZoomReady(side, value) {
        support[side] = value;
        if (!value) {
            operation++;
            zoomBusy.value = false;
            zoomMode.value = 'independent';
            zoomNotice.value = '';
        }
    }

    async function zoomPair(value, side) {
        zoomNotice.value = '';
        if (value === 'independent') {
            operation++;
            zoomMode.value = value;
            zoomBusy.value = false;
            preference.value = value;
            return;
        }
        if (!zoomReady.value) return;
        const current = ++operation;
        zoomMode.value = value;
        zoomBusy.value = true;
        beforeApply();
        const [original, revised] = await Promise.all([viewers.original?.setZoom(value), viewers.revised?.setZoom(value)]);
        if (current !== operation) return;
        zoomBusy.value = false;
        if (!original || !revised) {
            zoomMode.value = 'independent';
            preference.value = 'independent';
            zoomNotice.value = '双栏缩放未完成，可重新选择或在 Word 状态栏调整。';
            return;
        }
        preference.value = value;
        afterApply(side);
    }

    /** 新画布就绪后恢复本次比较的联合缩放，先完成缩放再交给阅读位置恢复。@author WangYunL */
    watch([preference, zoomReady, active, blocked, zoomBusy], ([value, supported, visible, occupied, applying]) => {
        if (!visible || occupied || applying || value === zoomMode.value) return;
        if (supported || value === 'independent') void zoomPair(value, 'original');
    });

    onBeforeUnmount(() => { operation++; });
    return { zoomMode, zoomBusy, zoomNotice, zoomReady, displayedZoomPresets, setZoomReady, zoomPair };
}
