<!-- 图标组件 -->
<template>
  <Icon v-if="localIcon" :icon="localIcon" v-bind="attrs" class="art-svg-icon inline" />
</template>

<script setup lang="ts">
  import { computed, useAttrs } from 'vue'
  import { Icon } from '@iconify/vue'
  import { resolveLocalIcon } from '@/utils/ui/iconify-loader'

  defineOptions({ name: 'ArtSvgIcon', inheritAttrs: false })

  interface Props {
    /** Iconify icon name */
    icon?: string
  }

  const props = defineProps<Props>()
  // 工作台在内网运行，按图标对象渲染，避免请求外部图标服务。@author WangYunL
  const localIcon = computed(() => resolveLocalIcon(props.icon))

  const attrs = useAttrs()

</script>
