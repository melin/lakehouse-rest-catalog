<!-- SPDX-License-Identifier: Apache-2.0 -->
<script setup>
import { computed, reactive, ref, watch } from 'vue'

const props = defineProps({ busy: Boolean, request: Function, run: Function })
const storeId = defineModel({ type: String, required: true })
const connection = reactive({ engine: 'postgresql', host: '', port: 5432, database: '', username: '', password: '' })
const cutover = reactive({ legacy: '', admin: '', adminPassword: '', confirmation: '' })
const empty = ref(false)
const complete = computed(() => connection.host && connection.port && connection.database && connection.username && connection.password)
const confirmed = computed(() => empty.value && cutover.legacy && cutover.admin && cutover.adminPassword
  && cutover.confirmation === connection.database)

watch(connection, () => {
  empty.value = false
  cutover.adminPassword = cutover.confirmation = ''
}, { flush: 'sync' })

function prepare(initialize) {
  if (!complete.value || (initialize && !confirmed.value)) return
  props.run(async () => {
    const data = initialize ? { ...connection, ...cutover, action: 'INITIALIZE' } : { ...connection, action: 'TEST' }
    const result = await props.request('', 'POST', data)
    if (result.status === 'READY' && result.storeId) {
      connection.password = ''
      storeId.value = result.storeId
    } else if (result.status === 'EMPTY' && !initialize) {
      empty.value = true
    } else {
      throw new Error('Unexpected database response')
    }
  })
}
</script>

<template>
  <div v-if="storeId">
    <p role="status">MEMBER 已就绪。请核对 Store UUID 后确认创建。</p>
    <label>Store UUID<input readonly :value="storeId"></label>
    <button class="link" type="button" :disabled="busy" @click="storeId = ''">更换连接</button>
  </div>
  <fieldset v-else :disabled="busy">
    <small>仅可连接 CONTROL 已批准的专属数据库。测试连接不会执行迁移。</small>
    <div class="pair">
      <label>数据库类型
        <select v-model="connection.engine" @change="connection.port = connection.engine === 'mysql' ? 3306 : 5432">
          <option value="postgresql">PostgreSQL</option><option value="mysql">MySQL</option>
        </select>
      </label>
      <label>端口<input v-model.number="connection.port" type="number" min="1" max="65535"></label>
    </div>
    <div class="pair">
      <label>主机<input v-model.trim="connection.host" placeholder="db.example.com" maxlength="253"></label>
      <label>数据库名<input v-model.trim="connection.database" maxlength="63"></label>
      <label>业务账号<input v-model.trim="connection.username" autocomplete="off"></label>
      <label>业务密码<input v-model="connection.password" type="password" autocomplete="new-password"></label>
    </div>
    <button type="button" :disabled="!complete || busy" @click="prepare(false)">测试连接</button>
    <template v-if="empty">
      <p role="status">连接成功，目标为空库。初始化将写入 MEMBER 表结构，部分 DDL 无法自动撤销。</p>
      <div class="pair">
        <label>DBA 账号<input v-model.trim="cutover.admin" autocomplete="off"></label>
        <label>DBA 密码<input v-model="cutover.adminPassword" type="password" autocomplete="new-password"></label>
      </div>
      <label>已锁定的旧账号或初始化账号<input v-model.trim="cutover.legacy"></label>
      <label>输入 {{ connection.database }} 确认初始化<input v-model="cutover.confirmation" autocomplete="off"></label>
      <button type="button" class="primary" :disabled="!confirmed || busy" @click="prepare(true)">初始化 MEMBER</button>
    </template>
    <small v-if="busy" role="status">正在检查数据库，请稍候…</small>
  </fieldset>
</template>

<style scoped>
fieldset { border: 0; margin: 0; padding: 0; min-width: 0 }
.pair { display: grid; grid-template-columns: 1fr 1fr; gap: 0 12px }
select { display: block; width: 100%; margin-top: 6px }
button { margin-top: 12px }
@media (max-width: 380px) { .pair { grid-template-columns: 1fr } }
</style>
