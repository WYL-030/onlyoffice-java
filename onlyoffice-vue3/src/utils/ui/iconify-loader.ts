/**
 * 使用 Art Design Pro 的离线注册方式加载菜单及业务图标。
 * @author Art Design Pro Team
 * @author WangYunL
 */
import { addCollection, getIcon } from '@iconify/vue';
import remixIcons from '@/assets/icons/remix-icons.json';

addCollection(remixIcons);

export function resolveLocalIcon(name?: string) {
  return name ? getIcon(name) : null;
}
