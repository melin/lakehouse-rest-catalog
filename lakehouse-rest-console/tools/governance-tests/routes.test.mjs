// SPDX-License-Identifier: Apache-2.0
import { collectLancePages } from '../../src/utils/lancePages.js'
import test from 'node:test'
import assert from 'node:assert/strict'
import { governanceTableRoute } from '../../src/utils/catalogFormat.js'

for (const [format, name, key] of [
  ['PAIMON', 'table', 'database'],
  ['ICEBERG', 'icebergTable', 'database'],
  ['LANCE', 'lanceTable', 'namespace'],
]) {
  test(format + ' 治理详情路由保留库名和目标页签', () => {
    const catalog = { name: 'demo', catalogFormat: format }
    assert.deepEqual(governanceTableRoute(catalog, 'a.b', 'orders', 'policy'), {
      name, params: { prefix: 'demo', [key]: 'a.b', table: 'orders' }, query: { tab: 'policy' },
    })
  })
}
test('缺少目录时不产生错误的治理链接', () => {
  assert.equal(governanceTableRoute(null, 'src', 'orders', 'sensitivity'), null)
})

test('Lance 策略向导按响应游标继续列出表', async () => {
  const pages = [{ tables: ['a'], page_token: 'next' }, { tables: ['b'] }]
  const queries = []
  const rows = await collectLancePages(async query => {
    queries.push(query)
    return pages.shift()
  }, 'tables')
  assert.deepEqual(rows, ['a', 'b'])
  assert.deepEqual(queries, [{ limit: 1000 }, { limit: 1000, page_token: 'next' }])
})

test('Lance 重复游标终止请求并提示错误', async () => {
  await assert.rejects(collectLancePages(async () => ({ page_token: 'bad' }), 'namespaces'), /重复/)
})
