<!-- SPDX-License-Identifier: Apache-2.0 -->
<script setup>
import { computed, ref } from 'vue'
import { sparkConfTokens } from '@/utils/executionCluster.js'

const props = defineProps({
  label: { type: String, required: true },
  placeholder: { type: String, required: true },
})
const value = defineModel({ type: String, required: true })
const preview = ref(null)
const lines = computed(() => {
  const text = value.value || props.placeholder
  return text.split(/\r?\n/).map((line, index) =>
    !value.value && !index ? [{ type: 'comment', text: line }] : sparkConfTokens(line))
})

// 输入、选择、撤销和中文输入法由原生控件处理，底层仅显示经过 Vue 转义的文本。
function syncScroll({ target }) {
  preview.value.scrollTop = target.scrollTop
  preview.value.scrollLeft = target.scrollLeft
}
</script>

<template>
  <div class="spark-editor pc-mono">
    <div ref="preview" class="layer preview" :class="{ example: !value }" aria-hidden="true">
      <div v-for="(line, i) in lines" :key="i" class="line"><span
        v-for="token in line" :key="token.type" :class="token.type"
      >{{ token.text }}</span></div>
    </div>
    <textarea
      v-model="value"
      class="layer"
      :aria-label="label"
      :placeholder="placeholder"
      rows="6"
      wrap="off"
      spellcheck="false"
      autocapitalize="off"
      autocomplete="off"
      @scroll="syncScroll"
    />
  </div>
</template>

<style scoped>
.spark-editor {
  position: relative;
  background: var(--el-fill-color-lighter);
  border: 1px solid var(--el-border-color);
  border-radius: var(--el-border-radius-base);
  overflow: hidden;
}

.spark-editor:focus-within { border-color: var(--el-color-primary); }

.layer {
  box-sizing: border-box;
  display: block;
  width: 100%;
  margin: 0;
  border: 0;
  padding: 10px 14px;
  font: inherit;
  font-variant-ligatures: none;
  line-height: 23px;
  white-space: pre;
  tab-size: 2;
  text-align: left;
}

.preview {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
}

.line { min-height: 23px; }
.example { opacity: 0.78; }
.key { color: var(--el-color-primary-dark-2); }
.value { color: #117753; }
html.dark .value { color: #72d6ac; }
.operator, .comment { color: var(--el-text-color-secondary); }
.invalid { color: var(--el-color-danger); text-decoration: underline wavy; }

textarea.layer {
  position: relative;
  resize: vertical;
  min-height: 112px;
  background: transparent;
  color: transparent;
  caret-color: var(--el-text-color-primary);
  outline: none;
}

textarea::placeholder { color: transparent; }
textarea::selection { background: var(--el-color-primary-light-8); color: var(--el-text-color-primary); }

@media (forced-colors: active) {
  .preview { display: none; }
  textarea.layer, textarea::placeholder { color: CanvasText; }
}
</style>
