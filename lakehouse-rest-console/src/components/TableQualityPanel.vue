<template>
  <section v-loading="loading" class="quality-panel">
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-form v-if="tableId" inline @submit.prevent="queue">
      <el-form-item label="输入版本">
        <el-input v-model="inputRef" placeholder="例如 snapshot:12" maxlength="255" />
      </el-form-item>
      <el-button native-type="submit" type="primary" :disabled="!inputRef.trim()" :loading="submitting">
        申请巡检
      </el-button>
      <el-button @click="load">刷新</el-button>
    </el-form>
    <div v-else>
      <p>此处展示已登记的质量运行。自动巡检目前仅支持 Paimon 固定快照。</p>
      <el-button size="small" @click="go(0)">刷新</el-button>
    </div>
    <el-alert v-if="handoff" title="Spark 执行器已接受巡检" type="info" :closable="false">
      <p>运行 ID {{ handoff.runId }}</p>
    </el-alert>

    <el-table :data="history.items" empty-text="暂无质量运行">
      <el-table-column prop="inputRef" label="输入版本" />
      <el-table-column label="执行状态"><template #default="{ row }">{{ status(row.status) }}</template></el-table-column>
      <el-table-column label="质量结论"><template #default="{ row }">{{ verdict(row.qualityVerdict) }}</template></el-table-column>
      <el-table-column label="评估时间"><template #default="{ row }">{{ formatDate(row.evaluatedAt) }}</template></el-table-column>
      <el-table-column label="操作" width="100" fixed="right"><template #default="{ row }">
        <el-button link type="primary" @click="open(row.runId)">详情</el-button>
      </template></el-table-column>
    </el-table>
    <el-button :disabled="page === 0" @click="go(page - 1)">上一页</el-button>
    <el-button :disabled="!history.hasMore" @click="go(page + 1)">下一页</el-button>

    <el-drawer v-model="showDetail" title="数据质量运行详情" size="min(840px, 100vw)">
      <template v-if="detail">
        <p>{{ status(detail.status) }} · {{ verdict(detail.qualityVerdict) }} · {{ detail.inputRef }}</p>
        <p v-if="detail.result?.batch">
          输入 {{ detail.result.batch.inputRows }} 行 · 违规 {{ detail.result.batch.violatedRows }} 行
          · 丢弃 {{ detail.result.batch.droppedRows }} 行
          · 分配至隔离表 {{ detail.result.batch.quarantinedRows ?? 0 }} 行
        </p>
        <p v-if="detail.result">主表 · {{ commitLabel(detail.result.commit) }} {{ detail.result.commitRef }}</p>
        <p v-if="detail.result?.quarantine">
          隔离表 · {{ commitLabel(detail.result.quarantine.commit) }} {{ detail.result.quarantine.commitRef }}
        </p>
        <p v-if="detail.result?.commit === 'UNKNOWN' || detail.result?.quarantine?.commit === 'UNKNOWN'">
          请先核对目标表的实际提交记录，避免重复写入。
        </p>
        <el-table :data="ruleRows" empty-text="没有适用的规则">
          <el-table-column prop="name" label="规则" />
          <el-table-column prop="action" label="处置" width="110" />
          <el-table-column prop="version" label="版本" width="75" />
          <el-table-column prop="passed" label="通过" width="85" />
          <el-table-column prop="failed" label="失败" width="85" />
          <el-table-column prop="unknown" label="未知" width="85" />
          <el-table-column prop="passRate" label="通过率" width="100" />
        </el-table>
      </template>
    </el-drawer>
  </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { describeError, get, post } from '@/api/client.js'

import { previewApi } from '@/api/preview.js'

const props = defineProps({
  catalog: { type: String, required: true },
  tableId: String,
  database: String,
  tableName: String,
})
const history = ref({ items: [], hasMore: false })
const page = ref(0)
const inputRef = ref('')
const loading = ref(false)
const submitting = ref(false)
const error = ref('')
const handoff = ref(null)
const pending = ref(null)
const detail = ref(null)
const showDetail = ref(false)

const status = value => ({ QUEUED: '等待执行', SUCCEEDED: '执行完成', ERROR: '执行错误' })[value] ?? value
const commitLabel = value => ({
  NOT_APPLICABLE: '只读巡检', NOT_STARTED: '未提交', UNKNOWN: '待核对',
  COMMITTED: '已提交', BLOCKED: '未达到通过率阈值，整批阻断',
})[value] ?? value
const verdict = value => ({ PASS: '通过', FAIL: '未达标', NO_DATA: '无数据', INDETERMINATE: '待判定' })[value] ?? value
const formatDate = value => new Date(value).toLocaleString()

const ruleRows = computed(() => {
  const results = new Map((detail.value?.result?.rules ?? []).map(row => [row.ruleId, row.counts]))
  return (detail.value?.rules ?? []).map(rule => {
    const counts = results.get(rule.ruleId)
    const evaluated = counts ? counts.passed + counts.failed + counts.unknown : 0
    return {
      name: rule.name, version: rule.version, action: rule.definition.action,
      passed: counts?.passed ?? '—', failed: counts?.failed ?? '—', unknown: counts?.unknown ?? '—',
      passRate: evaluated ? `${(100 * counts.passed / evaluated).toFixed(1)}%` : '—',
    }
  })
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    // Iceberg 和 Lance 的协议响应没有内部 ID。同名重建后刷新必须重新定位。
    const tableId = props.tableId || (await previewApi.lookupTable(props.catalog, props.database, props.tableName)).id
    history.value = await get('listQualityRuns', {
      params: { catalog: props.catalog, query: { tableId, page: page.value } },
    })
  } catch (cause) {
    history.value = { items: [], hasMore: false }
    error.value = describeError(cause)
  } finally {
    loading.value = false
  }
}

function go(next) {
  page.value = next
  return load()
}

async function queue() {
  if (!props.tableId || submitting.value || !inputRef.value.trim()) return
  submitting.value = true
  error.value = ''
  try {
    const input = inputRef.value.trim()
    if (pending.value?.inputRef !== input) {
      pending.value = { runId: crypto.randomUUID(), inputRef: input, token: crypto.randomUUID() }
    }
    const { runId, inputRef: fixedInput, token } = pending.value
    await post('requestQualityRun', {
      params: { catalog: props.catalog },
      body: { runId, inputRef: fixedInput, tableId: props.tableId, profile: true },
      runToken: token,
    })
    handoff.value = { runId }
    pending.value = null
    inputRef.value = ''
    await go(0)
  } catch (cause) {
    error.value = describeError(cause)
  } finally {
    submitting.value = false
  }
}

async function open(runId) {
  error.value = ''
  try {
    detail.value = await get('getQualityRun', { params: { catalog: props.catalog, runId } })
    showDetail.value = true
  } catch (cause) {
    error.value = describeError(cause)
  }
}

onMounted(load)
</script>

<style scoped>
.quality-panel { display: grid; gap: 12px; }
.quality-panel > .el-button { justify-self: start; margin-left: 0; }
</style>
