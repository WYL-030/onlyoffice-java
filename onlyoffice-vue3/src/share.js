import { createApp } from 'vue';
import PublicDocumentShare from './views/document-shares/PublicDocumentShare.vue';

// 访客页面只启动阅读器，不请求文件库或登录数据。@author WangYunL
createApp(PublicDocumentShare).mount('#app');
