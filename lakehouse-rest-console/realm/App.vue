<!-- SPDX-License-Identifier: Apache-2.0 -->
<script setup>
import { computed, ref } from 'vue'
import MemberDatabase from './MemberDatabase.vue'
import { actions, session, states, validate } from './api.js'

const secure = window.isSecureContext
const token = ref('')
const connected = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const query = ref('')
const state = ref('')
const page = ref({ items: [] })
const history = ref([0])
const dialog = ref()
const automatic = ref(false)
const current = ref(null)
const target = ref('')
const confirmation = ref('')
const form = ref({})
const action = computed(() => current.value ? actions[current.value.state][target.value] : '创建')
let request
let filters = {}

function cancel() {
  error.value = ''
  automatic.value = false
  dialog.value.close()
}
function logout() {
  automatic.value = false
  dialog.value.close()
  request = null
  connected.value = false
  token.value = query.value = state.value = notice.value = error.value = confirmation.value = ''
  page.value = { items: [] }
  history.value = [0]
  current.value = null
  target.value = ''
  form.value = {}
  filters = {}
}
window.addEventListener('pagehide', logout)

async function run(work) {
  if (busy.value) return
  busy.value = true
  error.value = notice.value = ''
  const active = request
  try {
    await work()
  } catch ({ status, database }) {
    if (status === 403 || status === 401 || !connected.value) logout()
    if (status === 412) dialog.value.close()
    error.value = (database && ({
      400: '请核对连接信息、账号分离和库名确认。',
      409: '目标库不符合初始化条件。请核对空库、迁移版本、旧账号锁定和连接排空状态。',
      422: '该数据库未获 CONTROL 批准，请核对类型、主机、端口和库名。',
      424: '连接或 SQL 检查失败，请核对网络、证书、账号及权限。',
      429: '已有初始化任务正在运行，请稍后重试。',
    })[status]) || ({
      400: '参数无效，请核对输入。',
      401: '请重新输入运维令牌。',
      403: '访问被拒绝，请检查 CONTROL 运维令牌。',
      409: '标识、业务库、域名或状态冲突，请核对目录。',
      412: '版本已变化，请刷新列表后重新确认。',
    })[status] || '请求未能确认，请检查连接并刷新列表，或重试原操作。'
  } finally {
    if (active !== request && connected.value) logout()
    busy.value = false
  }
}
function load(cursors = [0], search = { query: query.value, state: state.value }) {
  return run(async () => {
    const params = new URLSearchParams({ after: cursors.at(-1), query: search.query })
    if (search.state) params.set('state', search.state)
    page.value = await request('?' + params)
    history.value = cursors
    filters = search
    connected.value = true
  })
}
function login() {
  if (!secure || busy.value || !token.value.trim()) return
  request = session(token.value.trim())
  token.value = ''
  load()
}
function open(row = null, next = '') {
  current.value = row
  target.value = next
  confirmation.value = error.value = notice.value = ''
  form.value = { realmKey: '', gatewayHost: '', storeId: '' }
  dialog.value.showModal()
}
async function save() {
  if (busy.value) return
  const row = current.value
  const { realmKey, gatewayHost, storeId } = form.value
  if (!row && automatic.value && !storeId) return
  if (!row && (error.value = validate(form.value))) return
  if (target.value === 'ARCHIVED' && confirmation.value !== row.realmKey) return
  const key = row?.realmKey || realmKey
  let saved = false
  await run(async () => {
    if (row) await request('/' + key, 'PATCH', { state: target.value, expectedRevision: row.revision })
    else await request('/' + key, 'PUT', { storeId, gatewayHost })
    saved = true
    automatic.value = false
    dialog.value.close()
  })
  if (saved && connected.value) {
    query.value = key
    state.value = ''
    await load()
    if (connected.value) notice.value = key + ' 已完成' + action.value + '。'
  }
}
</script>

<template>
  <header><strong><i>P</i> LakeHouse Catalog</strong><span>CONTROL</span>
    <button v-if="connected" :disabled="busy" @click="logout">退出</button>
  </header>
  <main v-if="!connected" class="login">
    <h1>Realm 管理</h1>
    <p>使用 CONTROL 运维令牌访问独立的 Realm 目录。</p>
    <form v-if="secure" @submit.prevent="login">
      <label>运维令牌<input v-model="token" type="password" required autocomplete="off" /></label>
      <p role="alert" v-if="error">{{ error }}</p>
      <button class="primary" :disabled="busy">进入控制台</button>
      <small>令牌仅在当前页面有效，刷新后需要重新输入。</small>
    </form>
    <p v-else role="alert">请通过 HTTPS 或本机端口转发访问。</p>
  </main>
  <main v-else>
    <div class="bar"><h1>Realm 管理</h1><button class="primary" :disabled="busy" @click="open()">创建 Realm</button></div>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error && !dialog?.open" role="alert">{{ error }}</p>
    <section>
      <form class="bar" @submit.prevent="load()">
        <input type="search" placeholder="搜索标识或网关域名" aria-label="搜索" maxlength="253" v-model.trim="query" />
        <select v-model="state" aria-label="状态" @change="load()" :disabled="busy">
          <option value="">全部状态</option>
          <option v-for="(label, code) in states" :key="code" :value="code">{{ label }}</option>
        </select>
        <button :disabled="busy">查询</button>
        <button type="button" :disabled="busy" @click="query = state = ''; load()">重置</button>
        <button type="button" :disabled="busy" @click="load(history, filters)">刷新</button>
      </form>
      <div class="scroll">
        <table>
          <thead><tr><th>Realm 标识</th><th>状态</th><th>网关域名 / Store UUID</th><th>版本</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="item in page.items" :key="item.realmKey">
              <td><b>{{ item.realmKey }}</b><small>OWNER</small><small>{{ item.instanceId }}-{{ item.realmId }}</small></td>
              <td><span :class="item.state">{{ states[item.state] }}</span></td>
              <td>{{ item.gatewayHost }}<small>{{ item.storeId }}</small></td>
              <td>v{{ item.revision }}</td>
              <td>
                <button v-for="(name, code) in actions[item.state]" :key="code" :disabled="busy"
                        :class="['link', code]" @click="open(item, code)">{{ name }}</button>
                <small v-if="item.state === 'ARCHIVED'">只读</small>
              </td>
            </tr>
            <tr v-if="!page.items.length"><td colspan="5" class="empty">{{ busy ? '加载中…' : '暂无匹配的 Realm' }}</td></tr>
          </tbody>
        </table>
      </div>
      <footer class="bar">
        第 {{ history.length }} 页 · 本页 {{ page.items.length }} 条
        <button :disabled="busy || history.length === 1" @click="load(history.slice(0,-1), filters)">上一页</button>
        <button :disabled="busy || !page.nextAfter" @click="load([...history, page.nextAfter], filters)">下一页</button>
      </footer>
    </section>
  </main>
  <dialog ref="dialog" aria-labelledby="title" @cancel.prevent="!busy && cancel()">
    <form @submit.prevent="save">
      <h2 id="title">{{ action }} Realm</h2>
      <template v-if="!current">
        <p>每个 Realm 使用独立业务库。登记后需部署并激活 MEMBER。</p>
        <label>Realm 标识<input v-model.trim="form.realmKey" required maxlength="63" placeholder="TEAM_A" /></label>
        <label>网关域名<input v-model.trim="form.gatewayHost" required maxlength="253" placeholder="team-a.catalog.example.com" /></label>
        <div class="mode" role="group" aria-label="业务库配置">
          <button v-for="auto in [false, true]" :key="String(auto)" type="button" :disabled="busy"
                  :aria-pressed="automatic === auto"
                  @click="automatic !== auto && (form.storeId = error = '', automatic = auto)">
            {{ auto ? '连接数据库' : '已有 Store UUID' }}
          </button>
        </div>
        <MemberDatabase v-if="automatic" v-model="form.storeId" :request="request" :run="run" :busy="busy" />
        <template v-else>
          <label>Store UUID
            <input v-model.trim="form.storeId" required aria-describedby="store-hint" placeholder="粘贴 MEMBER 业务库的 Store UUID" />
          </label>
          <small id="store-hint">选择「连接数据库」可自动回填。已有 MEMBER 库测试连接即可，空库需先确认初始化。</small>
          <details class="store-help">
            <summary>如何手动获取 Store UUID？</summary>
            <p>复制初始化脚本返回的 <code>storeId</code>，或在该 Realm 的 MEMBER 业务库执行以下查询，复制返回的 UUID。</p>
            <pre><code>SELECT instance_id AS store_uuid
FROM lakehouse_realm
WHERE realm_id = 1
  AND realm_key = 'DEFAULT'
  AND state_value = 'MEMBER_V2';</code></pre>
            <p>查询无结果时，请核对目标库和初始化状态。请勿使用 CONTROL 注册库的 UUID 或自行生成 UUID。</p>
          </details>
        </template>
      </template>
      <template v-else>
        <b>{{ current.realmKey }} · v{{ current.revision }}</b>
        <p>{{ current.gatewayHost }}</p>
        <template v-if="target === 'ARCHIVED'">
          <p>归档后无法恢复，业务库和存储数据将保留。</p>
          <label>输入 {{ current.realmKey }} 确认归档<input v-model="confirmation" required /></label>
        </template>
        <p v-else-if="target === 'PAUSED'">暂停将阻止新的业务访问，已签发的临时存储凭据可能仍然有效。</p>
        <p v-else>请确认专属业务库与网关域名无误，操作后将允许业务访问。</p>
      </template>
      <p v-if="error && dialog?.open" role="alert">{{ error }}</p>
      <div class="bar">
        <button type="button" :disabled="busy" @click="cancel()">取消</button>
        <button :class="target === 'ARCHIVED' ? 'danger' : 'primary'"
                :disabled="busy || (automatic && !form.storeId) || (target === 'ARCHIVED' && confirmation !== current.realmKey)">确认{{ action }}</button>
      </div>
    </form>
  </dialog>
</template>
