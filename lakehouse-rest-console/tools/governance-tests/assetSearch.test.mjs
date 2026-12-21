import test from 'node:test'
import assert from 'node:assert/strict'
import { assetRoute, percent } from '../../src/utils/assetSearch.js'

test('physical assets in all three formats route to the correct detail page', () => {
  const hit = { catalog:'sales', database:'dw', table:'orders' }
  assert.equal(assetRoute({ ...hit, format:'PAIMON' }).name,'table')
  assert.equal(assetRoute({ ...hit, format:'ICEBERG' }).name,'icebergTable')
  assert.deepEqual(assetRoute({ ...hit, format:'LANCE' }), {
    name:'lanceTable', params:{ prefix:'sales', namespace:'dw', table:'orders' }
  })
})

test('empty denominators are not treated as zero percent', () => {
  assert.equal(percent(0,0),'—')
  assert.equal(percent(0,1),'0.0%')
  assert.equal(percent(2,3),'66.7%')
})
