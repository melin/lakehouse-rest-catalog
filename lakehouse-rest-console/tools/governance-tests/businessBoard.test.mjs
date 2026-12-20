import test from 'node:test'
import assert from 'node:assert/strict'
import { summarize, selectItems, reviewDiff } from '../../src/utils/businessBoard.js'

const items = ['PUBLISHED', 'REVIEW', 'RETURNED'].map((state, i) => ({
  valid: i === 0,
  version: {
    state, key: 'sales', number: i + 1,
    definition: { binding: { tableId: 'original' }, filter: i === 0 ? 'IS_NULL' : 'IS_NOT_NULL' },
  },
}))

test('待办和断链按可见版本计数，绑定按稳定表 ID 去重', () => {
  assert.deepEqual(summarize(items), { pending: 1, broken: 2, tables: 1 })
  assert.equal(selectItems(items, true, false).length, 1)
  assert.equal(selectItems(items, false, true).length, 2)
  assert.deepEqual(selectItems(items, true, true), [items[1]])
  assert.deepEqual(summarize([]), { pending: 0, broken: 0, tables: 0 })
})

test('评审仅比较同一标识且可见的前一版本', () => {
  assert.equal(reviewDiff(items, items[1].version).filter, 'IS_NULL')
  assert.deepEqual(reviewDiff(items.slice(1), items[1].version), {})
  assert.deepEqual(reviewDiff(items, { key: 'other', number: 2 }), {})
})
