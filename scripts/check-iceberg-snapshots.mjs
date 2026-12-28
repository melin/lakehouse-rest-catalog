// SPDX-License-Identifier: Apache-2.0
// 复用控制台请求代码，验证超出 JS 安全整数范围的快照 ID 在切换版本时不失真。
import assert from 'node:assert/strict'
import { setBaseUrl, setToken } from '../lakehouse-rest-console/src/api/client.js'
import { icebergApi } from '../lakehouse-rest-console/src/api/iceberg.js'
import { previewApi } from '../lakehouse-rest-console/src/api/preview.js'

const [port, db] = process.argv.slice(2)
assert.match(port, /^\d+$/)
assert.match(db, /^frs_[a-z0-9_]+$/)
const storage = new Map()
Object.defineProperty(globalThis, 'localStorage', {
  value: { getItem: key => storage.get(key), setItem: (key, value) => storage.set(key, value) },
})
setBaseUrl('http://127.0.0.1:' + port)
setToken('root')
const catalog = 'iceberg_catalog'
const { metadata } = await icebergApi.loadTable(catalog, [db], 'daily')
const { id } = await previewApi.lookupTable(catalog, db, 'daily')
const snapshots = [...metadata.snapshots].sort((a, b) => a['sequence-number'] - b['sequence-number'])
assert.equal(snapshots.length, 2)
assert.equal(snapshots[1]['snapshot-id'], metadata['current-snapshot-id'])
for (const i of [0, 1, 0]) {
  const { 'snapshot-id': snapshot, summary } = snapshots[i]
  assert.ok(typeof snapshot === 'string' || Number.isSafeInteger(snapshot))
  const { items, meta } = await previewApi.snapshotFiles(id, snapshot, 1, 50)
  assert.equal(meta.total, i + 1)
  assert.equal(items.length, Number(summary['total-data-files']))
  assert.equal(items.reduce((n, file) => n + file.records, 0), Number(summary['total-records']))
  assert.equal(items.reduce((n, file) => n + file.bytes, 0), Number(summary['total-files-size']))
  console.log(db, snapshot, items.length)
}
