import { onBeforeUnmount, ref, watch } from 'vue';

/** 手形拖动垂直移动公共阅读区，水平移动起拖侧或叠加画布。@author WangYunL */
export function usePdfComparisonHandPan(reading, enabled, overlay) {
    const dragging = ref(false);
    let gesture;

    function stop() {
        const active = gesture;
        gesture = null;
        dragging.value = false;
        if (active?.viewer.hasPointerCapture(active.id)) active.viewer.releasePointerCapture(active.id);
    }

    function start(event) {
        if (!enabled.value || gesture || !event.isPrimary || event.button !== 0 || event.pointerType === 'touch') return;
        const viewer = reading.value;
        const canvas = event.target instanceof Element ? event.target.closest('.pdf-compare__canvas') : null;
        const horizontal = overlay.value ? viewer : canvas?.closest('.pdf-compare__paper-zone');
        if (!viewer || !canvas || !horizontal) return;
        try {
            viewer.setPointerCapture(event.pointerId);
        } catch {
            return;
        }
        event.preventDefault();
        viewer.focus({ preventScroll: true });
        gesture = { id: event.pointerId, viewer, horizontal, x: event.clientX, y: event.clientY,
            left: horizontal.scrollLeft, top: viewer.scrollTop };
        dragging.value = true;
    }

    function move(event) {
        const active = gesture;
        if (!active || active.id !== event.pointerId) return;
        event.preventDefault();
        active.viewer.scrollTop = active.top - (event.clientY - active.y);
        active.horizontal.scrollLeft = active.left - (event.clientX - active.x);
    }

    function end(event) {
        if (gesture?.id === event.pointerId) stop();
    }

    watch([reading, enabled, overlay], stop);
    onBeforeUnmount(stop);
    return { dragging, start, move, end, stop };
}
