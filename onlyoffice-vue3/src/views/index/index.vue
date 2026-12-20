<!-- 复用 Art Design Pro 原生布局容器，支持全屏文档和工作台状态。@author WangYunL -->
<template>
  <div class="app-layout" :class="{ 'app-layout--immersive': immersive }">
    <aside v-if="!immersive" id="app-sidebar" aria-label="主导航">
      <ArtSidebarMenu />
    </aside>

    <main id="app-main">
      <div v-if="!immersive" id="app-header">
        <ArtHeaderBar />
      </div>
      <div id="app-content">
        <ArtPageContent :immersive="immersive" @refresh="$emit('refresh')">
          <template v-if="$slots.default" #default="content"><slot v-bind="content" /></template>
        </ArtPageContent>
      </div>
    </main>

    <div v-if="!immersive" id="app-global">
      <ArtGlobalComponent />
    </div>
  </div>
</template>

<script setup lang="ts">
  import { computed, watch } from 'vue'
  import { useRoute } from 'vue-router'
  import { workspaceMenuRoutes, workspaceRouteNames } from '@/router/routes/workspaceRoutes'
  import { useMenuStore } from '@/store/modules/menu'
  import { useUserStore, type WorkspaceIdentity } from '@/store/modules/user'
  import { useWorktabStore } from '@/store/modules/worktab'

  defineOptions({ name: 'AppLayout' })

  const props = defineProps<{
    session?: WorkspaceIdentity
    health?: string
    healthLabel?: string
    immersive?: boolean
  }>()
  defineEmits<{ refresh: [] }>()
  const route = useRoute()
  const userStore = useUserStore()
  const menuStore = useMenuStore()
  const worktabs = useWorktabStore()
  /**
   * 根据旧路由名称或路径识别已退出工作台的两个报告入口，保留其他已打开页面。
   * @param item 本地恢复的标签或菜单搜索记录。
   * @returns 当前工作台是否保留该记录。
   * @author WangYunL 2026-12-20
   */
  function keepWorkspaceEntry(item: { name?: unknown; path?: string }): boolean {
    const path = item.path?.split(/[?#]/, 1)[0].replace(/\/$/, '')
    return item.name !== workspaceRouteNames.reports && item.name !== workspaceRouteNames.printing
      && path !== '/reports' && path !== '/printing'
  }

  // 在侧栏、标签和全局搜索首次显示之前同步旧缓存。@author WangYunL 2026-12-20
  if (worktabs.opened.some(tab => !keepWorkspaceEntry(tab))) {
    worktabs.opened = worktabs.opened.filter(keepWorkspaceEntry)
  }
  if (!keepWorkspaceEntry(worktabs.current)) worktabs.current = {}
  if (userStore.searchHistory.some(item => !keepWorkspaceEntry(item))) {
    userStore.setSearchHistory(userStore.searchHistory.filter(keepWorkspaceEntry))
  }
  // 登录身份就绪后，维护系统设置的账号才显示该菜单。@author WangYunL
  const visibleMenus = computed(() => {
    const canManageSettings = props.session?.roles?.some((role) => role === 'ADMIN' || role === 'LOCAL')
    return workspaceMenuRoutes.filter((item) => canManageSettings || item.name !== workspaceRouteNames.systemSettings)
  })
  watch(visibleMenus, (menus) => menuStore.setMenuList(menus), { immediate: true })

  watch(
    () => [props.session, props.health, props.healthLabel] as const,
    ([session, health, healthLabel]) => userStore.setWorkspaceIdentity(session, health, healthLabel),
    { immediate: true }
  )

  // 先确认顶级菜单可见，再按当前叶子路由打开标签页。@author WangYunL
  watch(
    [() => route.path, visibleMenus],
    ([path, menus]) => {
      const root = route.matched[0]
      const page = route.matched.at(-1)
      if (!menus.some((item) => item.name === root?.name) || typeof page?.meta.title !== 'string') return
      worktabs.openTab({
        path,
        name: String(route.name ?? ''),
        title: page.meta.title,
        icon: typeof page.meta.icon === 'string' ? page.meta.icon : undefined,
        keepAlive: false,
        fixedTab: path === menuStore.getHomePath()
      })
    },
    { immediate: true }
  )
</script>

<style lang="scss" scoped>
  @use './style';
</style>
