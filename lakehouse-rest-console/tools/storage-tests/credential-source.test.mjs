// SPDX-License-Identifier: Apache-2.0
import assert from 'node:assert/strict'
import test from 'node:test'
import { credentialSourceCell, credentialSourceInfo, indexCredentialSources } from '../../src/utils/credentialSource.js'

test('表单和列表使用同一套来源展示，按目录名隔离', () => {
  const expected = {
    STATIC: '转发长期密钥', VENDED: '短期签发', LOCAL: '本地文件系统',
    LEGACY_ENV: '依赖运行环境', INVALID: '配置有误', DISABLED: '已关闭下发',
  }
  const sources = Object.keys(expected).map(mode => ({ catalog: 'test-' + mode, mode, detail: '来自服务端' }))
  const entries = indexCredentialSources({ sources })
  for (const { mode, catalog } of sources) {
    const cell = credentialSourceCell(entries[catalog])
    assert.equal(cell.label, expected[mode])
    assert.equal(cell.label, credentialSourceInfo(mode).label)
    assert.equal(cell.detail, '来自服务端')
    assert.equal(cell.known, true)
  }
  assert.equal(credentialSourceCell(entries.unknown).known, false)
})
