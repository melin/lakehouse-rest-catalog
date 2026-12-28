<!-- SPDX-License-Identifier: Apache-2.0 -->
<template>
  <el-button link type="primary" @click="show">数据文件</el-button>
  <el-dialog v-model="open" :title="'快照 ' + snapshot + ' 的数据文件'" append-to-body destroy-on-close
    width="min(760px, 92vw)" @closed="reset">
    <el-alert v-if="error" type="error" :closable="false" :title="error" />
    <el-table v-else v-loading="loading" :data="rows" max-height="420" empty-text="快照未引用数据文件">
      <el-table-column prop="name" label="文件名" min-width="240" />
      <el-table-column prop="bytes" label="字节数" width="140" align="right" />
      <el-table-column prop="records" label="文件记录数" width="130" align="right" />
    </el-table>
    <TablePager :total="total" :page="page" :page-size="pageSize"
      @page-change="load" @size-change="resize" />
  </el-dialog>
</template>

<script setup>
import TablePager from '@/components/TablePager.vue'
import { ref, watch } from 'vue'
import { describeError } from '@/api/client.js'
import { previewApi } from '@/api/preview.js'

const props = defineProps({
  snapshot: { type: [Number, String], required: true },
  tableId: String, prefix: String, database: String, table: String,
})
const open = ref(false)
const loading = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(50)
function resize(size) {
  pageSize.value = size
  load(1)
}
const error = ref('')
let serial = 0

function reset() {
  serial++
  open.value = false
  total.value = 0
  rows.value = []
  error.value = ''
  loading.value = false
}
watch(() => [props.tableId, props.snapshot, props.prefix, props.database, props.table], reset)

function show() {
  open.value = true
  load(1)
}

async function load(next) {
  const request = ++serial
  loading.value = true
  error.value = ''
  try {
    if (typeof props.snapshot === 'number' && !Number.isSafeInteger(props.snapshot)) {
      throw new Error('当前浏览器无法精确读取快照 ID，请升级浏览器后重试')
    }
    const id = props.tableId || (await previewApi.lookupTable(props.prefix, props.database, props.table)).id
    if (request !== serial) return
    const result = await previewApi.snapshotFiles(id, props.snapshot, next, pageSize.value)
    if (request !== serial) return
    rows.value = result.items
    total.value = result.meta.total
    page.value = result.meta.page
  } catch (cause) {
    if (request === serial) error.value = describeError(cause)
  } finally {
    if (request === serial) loading.value = false
  }
}
</script>
