<template>
<details class="art-card-sm report-utility">
    <summary class="report-utility__summary"><WorkspaceIcon name="settings" /><span>我的签名资料</span></summary>
    <form class="form-grid report-utility__form" @submit.prevent="saveDoctor">
        <label>医生姓名<input v-model.trim="doctorName" maxlength="80" name="name" required></label>
        <label>签名图片<input type="file" name="signature" accept="image/png,image/jpeg" required></label>
        <el-button class="report-utility__submit" type="primary" native-type="submit" :loading="doctorBusy">保存签名资料</el-button>
    </form>
</details>
</template>

<script>
import { onMounted, ref } from 'vue';
import { message, request } from '@/api/http.js';
import WorkspaceIcon from '@/components/layout/WorkspaceIcon.vue';

/** 维护当前登录医生的姓名和签名图片。@author WangYunL */
export default {
    name: "DoctorProfilePanel",
    components: { WorkspaceIcon },
    emits: ['notice'],
    setup(_, { emit }) {
        const doctorName = ref('');
        const doctorBusy = ref(false);

        async function saveDoctor(event) {
            if (doctorBusy.value) return;
            const form = event.currentTarget;
            const body = new FormData(form);
            doctorBusy.value = true;
            try {
                await request('report-doctor', { method: 'POST', body });
                form.elements.signature.value = '';
                emit('notice', '已保存签名资料。', 'success');
            } catch (error) {
                emit('notice', message(error, '无法保存签名资料。'), 'error');
            } finally {
                doctorBusy.value = false;
            }
        }

        onMounted(async () => {
            try {
                const doctor = await request('report-doctor');
                if (!doctorName.value) doctorName.value = doctor?.name || '';
            } catch {
                // 未维护签名的医生仍可从空表单开始登记。@author WangYunL
            }
        });

        return { doctorName, doctorBusy, saveDoctor };
    }
};
</script>
