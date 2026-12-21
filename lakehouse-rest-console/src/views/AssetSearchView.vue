<template>
  <section class="asset-search">
    <h2>资产搜索</h2>
    <form @submit.prevent="search(1, true)">
      <div class="query">
        <el-input v-model="filters.query" clearable maxlength="128" size="large"
          placeholder="搜索表、字段、标签或业务定义，多个关键词用空格分隔" aria-label="搜索关键词" />
        <el-button type="primary" size="large" native-type="submit" :loading="loading"
          :disabled="!filters.query.trim()">搜索</el-button>
      </div>
      <div class="filters">
        <el-select v-model="filters.kind" clearable placeholder="全部类型" aria-label="资产类型">
          <el-option v-for="(label,key) in kinds" :key="key" :label="label" :value="key" />
        </el-select>
        <el-select v-model="filters.format" clearable placeholder="全部格式" aria-label="表格式">
          <el-option v-for="name in ['PAIMON','ICEBERG','LANCE']" :key="name" :value="name" />
        </el-select>
        <el-input v-model="filters.catalog" placeholder="目录" clearable aria-label="目录" />
        <el-input v-model="filters.domain" placeholder="业务域（仅业务定义）" clearable aria-label="业务域" />
        <el-input v-model="filters.owner" placeholder="负责人" clearable aria-label="负责人" />
      </div>
    </form>
    <el-alert v-if="error" type="error" :title="error" :closable="false" />
    <div v-if="page" v-loading="loading">
      <header>
        <strong>找到 {{ page.total }} 项资产</strong>
        <small v-if="page.stats">本实例启动以来 · 搜索 {{ page.stats.searches }} 次 · 无结果 {{ page.stats.misses }} 次
          · 命中率 {{ percent(page.stats.hits,page.stats.searches) }}
          · 点击率 {{ percent(page.stats.clicks,page.stats.hits) }}</small>
      </header>
      <el-table :data="page.hits" empty-text="未找到可见资产，请调整关键词或筛选条件">
        <el-table-column label="名称" min-width="180">
          <template #default="{row}">
            <el-link type="primary" @click="open(row)">{{ row.name }}</el-link>
          </template>
        </el-table-column>
        <el-table-column label="类型" width="100">
          <template #default="{row}">{{ kinds[row.kind] }}</template>
        </el-table-column>
        <el-table-column label="位置 / 版本" min-width="220" show-overflow-tooltip>
          <template #default="{row}">
            {{ row.domain ? row.domain + ' / ' + row.key + ' · v' + row.version :
              [row.catalog,row.database,row.table,row.column].filter(Boolean).join('.') + ' · ' + row.format }}
          </template>
        </el-table-column>
        <el-table-column prop="description" label="说明 / 标签值" min-width="180" show-overflow-tooltip />
        <el-table-column prop="owner" label="负责人" width="120" show-overflow-tooltip />
      </el-table>
      <TablePager :page="current" :page-size="size" :total="page.total"
        @page-change="search" @size-change="resize" />
    </div>
  </section>
</template>

<script setup>
import { reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { post, describeError } from '@/api/client.js'
import TablePager from '@/components/TablePager.vue'
import { assetRoute, percent } from '@/utils/assetSearch.js'

const kinds = { TABLE:'表', COLUMN:'字段', TAG:'标签', TERM:'术语', METRIC:'指标', ENTITY:'实体', DIMENSION:'维度', RELATION:'关系' }
const router = useRouter()
const filters = reactive({ query:'', kind:'', catalog:'', format:'', domain:'', owner:'' })
const size = ref(20)
const current = ref(1)
const page = ref(null)
const loading = ref(false)
const error = ref('')
let generation = 0
watch(filters, () => {
  generation++
  page.value = null
  loading.value = false
  error.value = ''
})

async function search(number, fresh = false) {
  if (!filters.query.trim()) return
  const request = ++generation
  loading.value = true
  error.value = ''
  try {
    const body = { ...filters, kind:filters.kind || null, offset:(number - 1) * size.value, limit:size.value }
    const ticket = fresh ? null : page.value?.ticket
    const result = await post('assetSearch', { body, params:{query:{ticket}} })
    if (request !== generation) return
    page.value = result
    current.value = number
  } catch (e) {
    if (request === generation) {
      page.value = null
      error.value = describeError(e)
    }
  } finally {
    if (request === generation) loading.value = false
  }
}

function resize(value) {
  size.value = value
  search(1)
}

function open(row) {
  if (page.value?.ticket) post('assetSearchClick', {body:{ticket:page.value.ticket}}).catch(() => {})
  router.push(assetRoute(row))
}
</script>

<style scoped>
.asset-search { display:grid; gap:18px; min-width:0 }
h2 { margin:0 }
.query, .filters, header { display:flex; gap:12px }
.filters { display:grid; grid-template-columns:repeat(auto-fit,minmax(150px,1fr)); margin-top:12px }
header { justify-content:space-between; flex-wrap:wrap; align-items:baseline; margin-bottom:12px }
small { color:var(--el-text-color-secondary) }
</style>
