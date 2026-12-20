<template>
    <div class="workbook-print-layout-fields">
        <label v-if="!titlesOnly">纸型
            <select :value="model.paper || ''" :disabled="disabled" :aria-label="label('纸型')"
                @change="update('paper', $event.target.value)">
                <option value="">使用保存设置</option>
                <option>A3</option><option>A4</option><option>A5</option><option>Letter</option>
            </select>
        </label>
        <label v-if="!titlesOnly">方向
            <select :value="model.orientation || ''" :disabled="disabled" :aria-label="label('方向')"
                @change="update('orientation', $event.target.value)">
                <option value="">使用保存设置</option>
                <option value="portrait">纵向</option><option value="landscape">横向</option>
            </select>
        </label>
        <label v-if="!titlesOnly">缩放
            <select :value="model.scaling || ''" :disabled="disabled" :aria-label="label('缩放')"
                @change="update('scaling', $event.target.value)">
                <option value="">使用保存设置</option>
                <option value="onePageWide">一页宽，高度自动</option><option value="actualSize">实际大小 100%</option>
            </select>
        </label>
        <label v-for="axis in titleAxes" :key="axis.key">{{ axis.label }}
            <select :value="model[axis.key] || ''" :disabled="disabled" :aria-label="label(axis.label)"
                @change="update(axis.key, $event.target.value)">
                <option value="">使用保存设置</option>
                <option value="none">不重复</option>
                <option value="first">{{ axis.first }}</option>
                <option value="frozen">{{ axis.frozen }}</option>
            </select>
        </label>
    </div>
</template>

<script setup>
/** 单表和合并打印共用临时版式选项，空值沿用工作簿设置。@author WangYunL */
const props = defineProps({ disabled: Boolean, titlesOnly: Boolean, sheet: { type: String, default: '' } });
const model = defineModel({ type: Object, required: true });
// 两轴分别应用，用户只改一个方向时另一轴继续使用保存的设置。@author WangYunL
const titleAxes = [
    { key: 'repeatRows', label: '重复标题行', first: '重复首行', frozen: '重复冻结行' },
    { key: 'repeatColumns', label: '重复标题列', first: '重复首列', frozen: '重复冻结列' }
];

function label(field) {
    return props.sheet ? `${props.sheet} 临时打印${field}` : `临时打印${field}`;
}

function update(key, value) {
    const result = { ...model.value };
    if (value) result[key] = value;
    else delete result[key];
    model.value = result;
}
</script>

<style scoped>
.workbook-print-layout-fields { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; }
.workbook-print-layout-fields select { max-width: 56vw; }
</style>
