// 在独立 H2 进程上验证官方客户端握手、五种工具及授权撤回。
const { Client } = require('@modelcontextprotocol/sdk/client/index.js')
const { StreamableHTTPClientTransport } = require('@modelcontextprotocol/sdk/client/streamableHttp.js')
const assert = require('node:assert/strict')
const { PORT, ADMIN_TOKEN, REVIEW_TOKEN, ONTOLOGY_MCP_SECRET } = process.env
const root = 'http://127.0.0.1:' + PORT
const client = new Client({ name: 'lakehouse-test', version: '1.0' })

async function change(body, token = ADMIN_TOKEN) {
  const res = await fetch(root + '/api/management/v1/business-domains' + (body.action ? '/orders' : ''), {
    method: 'POST', headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
    body: JSON.stringify(body)
  })
  assert.equal(res.status, 200)
  return (await res.json()).revision
}

async function call(name, args = {}) {
  const res = await client.callTool({ name: 'ontology_' + name, arguments: args })
  assert.ok(!res.isError)
  return JSON.parse(res.content[0].text)
}

async function test() {
  let revision = await change({ id: 'orders', owner: 'alice' })
  revision = await change({ revision, action: 'GRANT', principal: 'bob', rights: ['PUBLISH'] })
  revision = await change({ revision, action: 'GRANT', principal: 'agent', rights: ['CONTRIBUTE','FEEDBACK'] })
  await client.connect(new StreamableHTTPClientTransport(new URL(root + '/api/mcp/ontology'), {
    requestInit: { headers: { Authorization: 'Bearer ' + ADMIN_TOKEN, 'X-Ontology-Key': ONTOLOGY_MCP_SECRET } }
  }))
  assert.equal((await client.listTools()).tools.length, 5)
  assert.deepEqual(await call('list_domains'), [{ domain: 'orders', revision }])
  const target = { domain: 'orders', key: 'paid' }
  const draft = await call('create_page', { ...target, name: '已支付订单', revision })
  assert.equal(draft.state, 'DRAFT')
  revision = await change({ revision: draft.revision, action: 'SUBMIT', key: 'paid', number: 1 })
  revision = await change({ revision, action: 'PUBLISH', key: 'paid', number: 1, reason: '已核对' }, REVIEW_TOKEN)
  const page = await call('search', { domains: ['orders'], query: '已支付', limit: 10, offset: 0 })
  assert.equal(page.total, 1)
  assert.equal((await call('get_asset_info',target)).name, '已支付订单')
  const report = await call('submit_feedback', { ...target, requestId: page.requestId, number: 1, problem: '补充退款说明' })
  assert.ok(report.ticket)
  await change({ revision, action: 'GRANT', principal: 'agent', rights: [] })
  assert.deepEqual(await call('list_domains'), [])
  await assert.rejects(call('get_asset_info',target))
  console.log('PASS MCP initialize, five tools, revoke')
}

test().finally(() => client.close()).catch(err => { console.error(err.message); process.exitCode = 1 })
