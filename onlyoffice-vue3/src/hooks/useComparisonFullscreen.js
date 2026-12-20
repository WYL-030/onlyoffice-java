import { onBeforeUnmount, onMounted, ref } from 'vue';

/** 比较使用文档根节点全屏，保留挂载在 body 下的导出和定位弹窗。@author WangYunL */
export function useComparisonFullscreen() {
    const root = document.documentElement;
    const fullscreenSupported = Boolean(document.fullscreenEnabled && root.requestFullscreen && document.exitFullscreen);
    const fullscreen = ref(false);
    const fullscreenBusy = ref(false);
    const anotherFullscreen = ref(false);
    const fullscreenError = ref('');
    let disposed = false;

    function updateFullscreen() {
        if (document.fullscreenElement !== root) fullscreen.value = false;
        anotherFullscreen.value = Boolean(document.fullscreenElement && !fullscreen.value);
    }

    function exitOwnedFullscreen() {
        if (fullscreen.value && document.fullscreenElement === root) void document.exitFullscreen().catch(() => {});
    }

    async function toggleFullscreen() {
        if (!fullscreenSupported || fullscreenBusy.value || anotherFullscreen.value) return;
        fullscreenBusy.value = true;
        fullscreenError.value = '';
        try {
            if (fullscreen.value) {
                await document.exitFullscreen();
            } else {
                await root.requestFullscreen();
                fullscreen.value = document.fullscreenElement === root;
                if (disposed) exitOwnedFullscreen();
            }
        } catch {
            if (!disposed) fullscreenError.value = '无法切换全屏，请检查浏览器的全屏设置。';
        } finally {
            fullscreenBusy.value = false;
            updateFullscreen();
        }
    }

    onMounted(() => {
        updateFullscreen();
        document.addEventListener('fullscreenchange', updateFullscreen);
    });
    onBeforeUnmount(() => {
        disposed = true;
        document.removeEventListener('fullscreenchange', updateFullscreen);
        exitOwnedFullscreen();
    });

    return { fullscreenSupported, fullscreen, fullscreenBusy, anotherFullscreen, fullscreenError, toggleFullscreen };
}
