// SPDX-License-Identifier: Apache-2.0
import test from 'node:test'
import assert from 'node:assert/strict'
import { fileURLToPath } from 'node:url'
import { createServer } from 'vite'
import { createRenderer, ssrContextKey } from 'vue'

// 挂载真实面板的 setup 和生命周期，替换网络与渲染宿主，不依赖浏览器或外部服务。
test('巡检面板刷新冲突、保留派发重试身份、按真实状态展示详情', async t => {
  const vite = await createServer({
    root: fileURLToPath(new URL('../../', import.meta.url)),
    server: { middlewareMode: true, hmr: false, watch: null },
    optimizeDeps: { noDiscovery: true },
  })
  t.after(() => vite.close())
  const { default: panel } = await vite.ssrLoadModule('/src/components/TableQualityPanel.vue')
  const renderer = createRenderer({ createComment: () => ({}), insert() {}, remove() {} })
  const config = { dispatchConfigured: false, schedulerEnabled: true, readOnly: false, schedule: null }
  const submissions = []
  let writes = 0
  let completed = false
  const response = (body, status = 200) => Response.json(body, { status })
  const previous = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: { getItem: () => null } })
  t.after(() => previous ? Object.defineProperty(globalThis, 'localStorage', previous) : delete globalThis.localStorage)
  t.mock.method(globalThis, 'fetch', async (url, init) => {
    if (url.endsWith('/schedules/t')) {
      if (init.method === 'GET') return response(config)
      writes++
      const change = JSON.parse(init.body)
      if (change.etag !== config.schedule?.etag) return response({ message: 'conflict' }, 409)
      config.schedule = { ...change, etag: String(writes) }
      return response({})
    }
    if (init.method === 'POST') {
      submissions.push([JSON.parse(init.body), init.headers['X-Quality-Run-Token']])
      return submissions.length === 1 ? response({ message: 'timeout' }, 503) : response({}, 202)
    }
    const run = { runId: submissions[0]?.[0].runId, status: completed ? 'SUCCEEDED' : 'QUEUED',
      qualityVerdict: completed ? 'FAIL' : 'INDETERMINATE', inputRef: 'snapshot:7' }
    if (url.includes('/runs?')) return response({ items: submissions.length ? [run] : [] })
    const rules = ['mixed', 'empty'].map(ruleId => ({ ruleId, definition: { action: 'FLAG' } }))
    return response({ ...run, rules, result: completed ? {
      commit: 'UNKNOWN', quarantine: { commit: 'COMMITTED', commitRef: 'snapshot:4' },
      rules: [
        { ruleId: 'mixed', counts: { passed: 2, failed: 1, unknown: 1, notApplicable: 3 } },
        { ruleId: 'empty', counts: { passed: 0, failed: 0, unknown: 0, notApplicable: 0 } },
      ],
    } : null })
  })
  const app = renderer.createApp({ ...panel, render: () => null }, { catalog: 'cat', tableId: 't' })
  app.provide(ssrContextKey, {})
  const state = app.mount({}).$.setupState
  t.after(() => app.unmount())
  await new Promise(resolve => setImmediate(resolve))
  state.inputRef = 'snapshot:7'
  await state.queue()
  assert.equal(submissions.length, 0)
  state.enabled = true
  await state.changeSchedule(false)
  assert.equal(state.config.schedule.enabled, true)
  state.enabled = false
  await state.changeSchedule(false)
  assert.equal(state.config.schedule.enabled, false)
  config.schedule = { etag: 'other', intervalMinutes: 17, enabled: true }
  config.dispatchConfigured = true
  await state.changeSchedule(false)
  assert.match(state.error, /已刷新/)
  assert.equal(state.minutes, 17)
  assert.equal(state.enabled, true)
  config.readOnly = true
  await state.load()
  await state.changeSchedule(true)
  assert.equal(writes, 3)
  await state.queue()
  assert.match(state.error, /timeout/)
  assert.equal(state.status(state.history.items[0].status), '等待执行')
  assert.equal(state.handoff, null)
  await state.queue()
  assert.equal(submissions.length, 2)
  assert.ok(submissions[0][1])
  assert.deepEqual(submissions[0], submissions[1])
  await state.open(state.handoff.runId)
  assert.equal(state.verdict(state.detail.qualityVerdict), '待判定')
  completed = true
  await state.open(state.handoff.runId)
  assert.equal(state.verdict(state.detail.qualityVerdict), '未达标')
  assert.equal(state.commitLabel(state.detail.result.commit), '待核对')
  assert.equal(state.commitLabel(state.detail.result.quarantine.commit), '已提交')
  assert.deepEqual(state.ruleRows.map(row => row.passRate), ['50.0%', '—'])
})
