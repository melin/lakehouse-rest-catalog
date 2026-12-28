// SPDX-License-Identifier: Apache-2.0
import test from 'node:test'
import assert from 'node:assert/strict'
import { validQualityInput } from '../../src/components/qualityInput.js'

test('固定版本遵守目录格式，不丢失大整数精度', () => {
  assert.ok(validQualityInput('ICEBERG', ' snapshot:9223372036854775807 '))
  assert.ok(validQualityInput('PAIMON', 'snapshot:1'))
  assert.ok(validQualityInput('LANCE', 'version:123'))
  assert.equal(validQualityInput('ICEBERG', 'version:123'), false)
  assert.equal(validQualityInput('LANCE', 'snapshot:1'), false)
})

test('拒绝零、负数、小数、超长和溢出版本', () => {
  for (const id of ['0', '-1', '1.2', '01', '9223372036854775808', '10000000000000000000']) {
    assert.equal(validQualityInput('LANCE', 'version:' + id), false)
  }
})
