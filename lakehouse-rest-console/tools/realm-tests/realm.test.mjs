// SPDX-License-Identifier: Apache-2.0
import test from 'node:test'
import assert from 'node:assert/strict'
import { actions, session, validate } from '../../realm/api.js'

test('registration accepts dedicated store UUID and DNS names only', () => {
  const valid = { realmKey: 'TEAM_A', storeId: crypto.randomUUID(), gatewayHost: 'a.example.com' }
  assert.equal(validate(valid), '')
  for (const realmKey of ['DEFAULT', 'a', '1TEAM', 'A'.repeat(64), 'X/Y']) {
    assert.ok(validate({ ...valid, realmKey }))
  }
  for (const gatewayHost of ['A.example.com', 'a:80', 'https://a.test', 'a.-test', '127.0.0.1']) {
    assert.ok(validate({ ...valid, gatewayHost }))
  }
  assert.ok(validate({ ...valid, storeId: 'invalid' }))
})

test('archive is terminal and active realms require pause before archive', () => {
  assert.deepEqual(actions.ACTIVE, { PAUSED: '暂停' })
  assert.deepEqual(actions.ARCHIVED, {})
  assert.equal(actions.PROVISIONING.ACTIVE, '激活')
  assert.equal(actions.PAUSED.ACTIVE, '恢复')
})

test('unknown outcome reuses the key only for the same operation within a session', async t => {
  const calls = []
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, '/api/operations/v1/realms/A')
    assert.equal(options.credentials, 'omit')
    assert.equal(options.redirect, 'error')
    assert.equal(options.cache, 'no-store')
    assert.equal(options.headers.Authorization, 'Bearer test')
    calls.push(options.headers['Idempotency-Key'])
    if (calls.length === 1) throw new Error('timeout')
    return Response.json({})
  })
  const request = session('test')
  const pause = () => request('/A', 'PATCH', { state: 'PAUSED', expectedRevision: 2 })
  await assert.rejects(pause())
  await request('/A', 'PATCH', { state: 'PAUSED', expectedRevision: 4 })
  await pause()
  await pause()
  assert.ok(calls[0])
  assert.equal(calls[0], calls[2])
  assert.notEqual(calls[0], calls[1])
  assert.notEqual(calls[2], calls[3])
})

test('database credentials only travel in the request body and never enter directory retry headers', async t => {
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, '/api/operations/v1/realms')
    assert.equal(options.method, 'POST')
    assert.equal(options.headers['Idempotency-Key'], undefined)
    assert.equal(JSON.parse(options.body).password, 'temporary')
    assert.equal(options.credentials, 'omit')
    return new Response('driver details', { status: 422 })
  })
  const request = session('test')
  await assert.rejects(request('', 'POST', { action: 'TEST', password: 'temporary' }), {
    status: 422, database: true, message: 'Realm request failed',
  })
})
