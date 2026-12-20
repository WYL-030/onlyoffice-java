<template>
    <ElDropdown ref="menu" trigger="click" placement="bottom-end" @keydown.esc.capture="closeOnEscape">
        <slot />
        <template #dropdown>
            <ElDropdownMenu @keydown.esc.capture="closeOnEscape">
                <slot name="items" />
            </ElDropdownMenu>
        </template>
    </ElDropdown>
</template>

<script setup>
import { ref } from 'vue';
import { ElDropdown, ElDropdownMenu } from 'element-plus';

const menu = ref(null);

/** 菜单使用鼠标或键盘打开后，按 Esc 收起当前菜单并返回触发按钮。@author WangYunL */
function closeOnEscape(event) {
    const button = menu.value?.$el.querySelector('button[aria-haspopup="menu"][aria-expanded="true"]');
    if (!button) return;
    event.preventDefault();
    event.stopPropagation();
    menu.value.handleClose();
    button.focus({ preventScroll: true });
}
</script>
