<!-- SPDX-License-Identifier: Apache-2.0 -->
<template>
  <section v-loading="loading" class="quality-panel">
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-button size="small" :disabled="busy" @click="load">刷新</el-button>
    <template v-if="canManage">
      <el-alert v-if="!config.dispatchConfigured" title="未配置 Spark 执行器，暂时无法派发巡检" type="warning" :closable="false" />
      <el-form inline @submit.prevent="queue">
        <el-form-item label="固定版本" :error="inputRef.trim() && !validInput ? '请使用示例格式和正整数编号' : ''">
          <el-input v-model="inputRef" :placeholder="format === 'LANCE' ? 'version:12' : 'snapshot:12'" maxlength="255" />
        </el-form-item>
        <el-button native-type="submit" type="primary" :disabled="busy || !config.dispatchConfigured || !validInput" :loading="submitting">
          申请巡检
        </el-button>
      </el-form>
      <fieldset :disabled="busy">
        <legend>定时巡检</legend>
        <p v-if="!config.schedulerEnabled">服务端调度已关闭，保存的计划将在开启调度后生效。</p>
        <p v-if="config.schedule">
          {{ config.schedule.enabled ? '已启用' : '已暂停' }} · 每 {{ config.schedule.intervalMinutes }} 分钟 · 执行人 {{ config.schedule.principal }}
        </p>
        <p v-if="config.readOnly">该计划由部署配置管理。</p>
        <template v-else>
          <p>每个周期首次触发时锁定最新版本。保存后以当前管理员身份执行。</p>
          <el-form inline @submit.prevent="changeSchedule(false)">
            <el-form-item label="间隔（分钟）">
              <el-input-number v-model="minutes" :min="1" :max="525600" :precision="0" />
            </el-form-item>
            <el-form-item label="启用"><el-switch v-model="enabled" /></el-form-item>
            <el-button native-type="submit" :disabled="busy || !minutes" type="primary">{{ config.schedule ? '保存修改' : '创建计划' }}</el-button>
            <el-popconfirm v-if="config.schedule" title="删除此巡检计划？" @confirm="changeSchedule(true)">
              <template #reference><el-button type="danger" plain :disabled="busy">删除计划</el-button></template>
            </el-popconfirm>
          </el-form>
        </template>
      </fieldset>
    </template>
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
import { describeError, get, post, put, del } from '@/api/client.js'

import { validQualityInput } from './qualityInput.js'
import { previewApi } from '@/api/preview.js'

const props = defineProps({
  catalog: { type: String, required: true },
  format: { type: String, default: 'PAIMON' },
  tableId: String,
  database: String,
  tableName: String,
})
const history = ref({ items: [], hasMore: false })
const page = ref(0)
const inputRef = ref('')
const validInput = computed(() => validQualityInput(props.format, inputRef.value))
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

const resolvedId = ref('')
const config = ref(null)
const enabled = ref(false)
const minutes = ref(60)
const saving = ref(false)
const busy = computed(() => loading.value || saving.value || submitting.value)
const canManage = computed(() => resolvedId.value && config.value && (!config.value.readOnly || config.value.schedule))

async function changeSchedule(remove) {
  if (busy.value || !canManage.value || config.value.readOnly) return
  saving.value = true
  error.value = ''
  const params = { catalog: props.catalog, tableId: resolvedId.value }
  const etag = config.value.schedule?.etag
  try {
    if (remove) {
      await del('deleteQualitySchedule', { params: { ...params, query: { etag } } })
    } else {
      await put('saveQualitySchedule', { params, body: { etag, enabled: enabled.value, intervalMinutes: minutes.value } })
    }
    await load()
  } catch (cause) {
    if (cause.status === 409) {
      // 其他管理员可能已经暂停、删除或接管该计划。只重读，不自动重放旧修改。
      await load()
      if (!error.value) error.value = '巡检计划已变更，已刷新最新配置。请核对后再提交。'
    } else {
      error.value = describeError(cause)
    }
  } finally {
    saving.value = false
  }
}

async function load() {
  if (loading.value) return
  config.value = null
  loading.value = true
  error.value = ''
  try {
    // Iceberg 和 Lance 的协议响应没有内部 ID。同名重建后刷新必须重新定位。
    const tableId = props.tableId || (await previewApi.lookupTable(props.catalog, props.database, props.tableName)).id
    if (tableId !== resolvedId.value) {
      page.value = 0
      pending.value = handoff.value = detail.value = null
      showDetail.value = false
      inputRef.value = ''
      resolvedId.value = tableId
    }
    history.value = await get('listQualityRuns', {
      params: { catalog: props.catalog, query: { tableId, page: page.value } },
    })
    try {
      config.value = await get('getQualitySchedule', { params: { catalog: props.catalog, tableId } })
      enabled.value = config.value.schedule?.enabled ?? false
      minutes.value = config.value.schedule?.intervalMinutes ?? 60
    } catch (cause) {
      error.value = describeError(cause)
    }
  } catch (cause) {
    history.value = { items: [], hasMore: false }
    error.value = describeError(cause)
  } finally {
    loading.value = false
  }
}

function go(next) {
  if (loading.value) return
  page.value = next
  return load()
}

async function queue() {
  if (!canManage.value || busy.value || !validInput.value || !config.value.dispatchConfigured) return
  submitting.value = true
  handoff.value = null
  error.value = ''
  try {
    const input = inputRef.value.trim()
    if (pending.value?.inputRef !== input) {
      pending.value = { runId: crypto.randomUUID(), inputRef: input, token: crypto.randomUUID() }
    }
    const { runId, inputRef: fixedInput, token } = pending.value
    await post('requestQualityRun', {
      params: { catalog: props.catalog },
      body: { runId, inputRef: fixedInput, tableId: resolvedId.value, profile: true },
      runToken: token,
    })
    handoff.value = { runId }
    pending.value = null
    inputRef.value = ''
    await go(0)
  } catch (cause) {
    // 派发超时前服务端可能已经保存运行，保留同一运行 ID 和回写授权供重试。
    if (cause.status === 503) await go(0)
    if (!error.value) error.value = describeError(cause)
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
fieldset { min-width: 0; border: 1px solid var(--el-border-color); border-radius: 6px; }
.quality-panel { display: grid; gap: 12px; }
.quality-panel > .el-button { justify-self: start; margin-left: 0; }
</style>
