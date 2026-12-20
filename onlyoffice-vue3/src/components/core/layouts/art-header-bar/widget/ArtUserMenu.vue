<!-- Art Design Pro 顶部用户位置显示实际工作台身份与文档服务。@author WangYunL -->
<template>
  <div class="workspace-identity">
    <span class="workspace-service" :data-state="documentHealth" role="status" :title="documentHealthLabel">
      <span class="workspace-service__signal" aria-hidden="true"></span>
      <span class="workspace-service__label">{{ documentHealthLabel }}</span>
    </span>
    <div class="workspace-user" :title="role || identity">
      <ArtSvgIcon icon="ri:user-3-line" aria-hidden="true" class="workspace-user__icon" />
      <span class="workspace-user__name">{{ identity }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { computed } from 'vue'
  import { storeToRefs } from 'pinia'
  import { useUserStore } from '@/store/modules/user'

  defineOptions({ name: 'ArtUserMenu' })

  const { workspaceIdentity, documentHealth, documentHealthLabel } = storeToRefs(useUserStore())
  const isLocal = computed(() => workspaceIdentity.value?.accessMode === 'local')
  const identity = computed(() => isLocal.value ? '本地工作区' : workspaceIdentity.value?.username || '工作区')
  const role = computed(() => {
    const roles = workspaceIdentity.value?.roles ?? []
    if (isLocal.value) return '免登录访问'
    if (roles.includes('ADMIN')) return '管理员'
    if (roles.includes('REVIEWER')) return '复核者'
    if (roles.includes('WRITER')) return '书写者'
    return ''
  })
</script>

<style scoped>
  .workspace-identity,
  .workspace-service,
  .workspace-user {
    display: flex;
    align-items: center;
  }

  .workspace-identity {
    gap: 16px;
    padding-right: 16px;
    color: var(--art-gray-700);
    font-size: 13px;
    line-height: 1.4;
  }

  .workspace-service,
  .workspace-user {
    gap: 7px;
    white-space: nowrap;
  }

  .workspace-service__signal {
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: var(--art-gray-500);
  }

  .workspace-service[data-state='available'] .workspace-service__signal {
    background: var(--art-success);
  }

  .workspace-service[data-state='unavailable'] .workspace-service__signal {
    background: var(--art-danger);
  }

  .workspace-user__icon {
    width: 17px;
    height: 17px;
  }

  @media (width <= 550px) {
    .workspace-identity { gap: 8px; padding-right: 8px; }
    .workspace-service__label { max-width: 75px; overflow: hidden; text-overflow: ellipsis; }
    .workspace-user__name { display: none; }
  }
</style>
