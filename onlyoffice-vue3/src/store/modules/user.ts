/**
 * Art Design Pro 用户状态适配独立文档工作台，身份来自后端当前会话。
 * @author Art Design Pro Team
 * @author WangYunL
 */
import { defineStore } from 'pinia'
import { ref } from 'vue'
import { LanguageEnum } from '@/enums/appEnum'
import type { AppRouteRecord } from '@/types/router'

export interface WorkspaceIdentity {
  username?: string
  roles?: string[]
  accessMode?: string
}

export const useUserStore = defineStore(
  'userStore',
  () => {
    const language = ref(LanguageEnum.ZH)
    const searchHistory = ref<AppRouteRecord[]>([])
    const workspaceIdentity = ref<WorkspaceIdentity>()
    const documentHealth = ref('checking')
    const documentHealthLabel = ref('正在检查文档服务')

    const setLanguage = (value: LanguageEnum) => { language.value = value }
    const setSearchHistory = (history: AppRouteRecord[]) => { searchHistory.value = history }

    /** 同步当前免登录或真实认证的身份与文档服务状态。@author WangYunL */
    const setWorkspaceIdentity = (identity?: WorkspaceIdentity, health?: string, label?: string) => {
      workspaceIdentity.value = identity
      documentHealth.value = health ?? 'checking'
      documentHealthLabel.value = label ?? '正在检查文档服务'
    }

    return {
      language, searchHistory, workspaceIdentity, documentHealth, documentHealthLabel,
      setLanguage, setSearchHistory, setWorkspaceIdentity
    }
  },
  { persist: { pick: ['language', 'searchHistory'] } }
)
