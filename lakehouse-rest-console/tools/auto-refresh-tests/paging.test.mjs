// SPDX-License-Identifier: Apache-2.0
import test from 'node:test'
import assert from 'node:assert/strict'
import { fileURLToPath } from 'node:url'
import { createRenderer } from 'vue'
import { createServer } from 'vite'

test('旧页和静默刷新晚到时不覆盖新筛选，卸载后停止刷新', async t => {
  const vite = await createServer({
    root: fileURLToPath(new URL('../../', import.meta.url)),
    server: { middlewareMode: true, hmr: false, watch: null },
    optimizeDeps: { noDiscovery: true },
  })
  t.after(() => vite.close())
  const { useRemotePaging, useAutoRefresh } = await vite.ssrLoadModule('/src/composables/index.js')
  const intervals = new Set()
  const events = new EventTarget()
  globalThis.window = {
    setInterval(fn, delay) {
      assert.equal(delay, 5000)
      intervals.add(fn)
      return fn
    },
    clearInterval: fn => intervals.delete(fn),
  }
  globalThis.document = events
  t.after(() => {
    delete globalThis.window
    delete globalThis.document
  })
  const requests = []
  let filter = 'old'
  let paging
  const renderer = createRenderer({ createComment: () => ({}), insert() {}, remove() {} })
  const app = renderer.createApp({
    setup() {
      paging = useRemotePaging(({ page }) => new Promise(resolve => {
        requests.push({ page, filter, reply: value => resolve({ items: [value], total: 50 }) })
      }))
      useAutoRefresh(paging.silentLoad, { page: 'events-test' })
      return () => null
    },
  })
  app.mount({})
  const tick = () => Promise.all([...intervals].map(fn => fn()))
  requests[0].reply('initial')
  await new Promise(resolve => setImmediate(resolve))
  const slow = tick()
  paging.onPageChange(2)
  filter = 'new'
  const current = paging.reload()
  assert.deepEqual(requests.map(r => [r.page, r.filter]), [[1, 'old'], [1, 'old'], [2, 'old'], [1, 'new']])
  requests[3].reply('latest')
  await current
  requests[2].reply('old page')
  requests[1].reply('old refresh')
  await slow
  assert.deepEqual(paging.rows.value, ['latest'])
  assert.equal(paging.page.value, 1)
  app.unmount()
  assert.equal(intervals.size, 0)
  await tick()
  assert.equal(requests.length, 4)
})
