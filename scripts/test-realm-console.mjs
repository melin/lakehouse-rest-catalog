// SPDX-License-Identifier: Apache-2.0
// Only called against the ephemeral CONTROL created by test-realm-deployment.py.
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

const { chromium } = await import(process.env.PLAYWRIGHT_MODULE || 'playwright-core')
const token = process.env.REALM_OPERATOR_TOKEN
const password = process.env.TEST_DB_PASSWORD
const adminPassword = process.env.TEST_DB_ADMIN_PASSWORD
delete process.env.TEST_DB_PASSWORD
delete process.env.TEST_DB_ADMIN_PASSWORD
delete process.env.REALM_OPERATOR_TOKEN
const base = 'http://127.0.0.1:' + Number(process.argv[2])
const browser = await chromium.launch({ executablePath: process.env.CHROME_BIN })
try {
  const page = await browser.newPage()
  page.setDefaultTimeout(15000)
  const errors = []
  page.on('pageerror', e => errors.push(e.name))
  const click = name => page.getByRole('button', { name, exact: true }).click()
  const login = async value => {
    await page.getByLabel('运维令牌').fill(value)
    await click('进入控制台')
  }
  await page.goto(base + '/console/')
  await login('invalid')
  await page.getByText(/访问被拒绝/).waitFor()
  await login(token)
  await click('创建 Realm')
  await page.getByLabel('Realm 标识').fill('WEB_TEST')
  await page.getByText(/已有 MEMBER 库测试连接即可/).waitFor()
  await page.getByText('如何手动获取 Store UUID？').click()
  const query = page.locator('dialog pre')
  await query.waitFor()
  assert.match(await query.innerText(), /SELECT instance_id AS store_uuid[\s\S]+state_value = 'MEMBER_V2'/)
  await page.getByLabel('Store UUID').fill(randomUUID())
  await page.getByLabel('网关域名').fill('web-test.catalog.example.com')
  await click('连接数据库')
  assert.equal(await query.count(), 0)
  assert.ok(await page.getByRole('button', { name: '确认创建' }).isDisabled())
  const fill = (name, value) => page.getByLabel(name, { exact: true }).fill(value)
  await fill('主机', '127.0.0.1')
  await fill('端口', process.env.TEST_DB_PORT)
  await fill('数据库名', 'webqa')
  await fill('业务账号', 'webqa')
  await fill('业务密码', password)
  await click('测试连接')
  await page.getByText(/目标为空库/).waitFor()
  await fill('数据库名', 'other')
  assert.equal(await page.getByLabel('DBA 密码').count(), 0)
  await fill('数据库名', 'webqa')
  await click('测试连接')
  await fill('DBA 账号', 'postgres')
  await fill('DBA 密码', adminPassword)
  await fill('已锁定的旧账号或初始化账号', 'legacy')
  assert.ok(await page.getByRole('button', { name: '初始化 MEMBER' }).isDisabled())
  await page.getByLabel(/输入 webqa/).fill('webqa')
  await click('初始化 MEMBER')
  await page.getByText(/MEMBER 已就绪/).waitFor({ timeout: 60000 })
  const uuid = await page.getByLabel('Store UUID').inputValue()
  assert.match(uuid, /^[0-9a-f-]{36}$/)
  await click('更换连接')
  assert.equal(await page.getByLabel('业务密码').inputValue(), '')
  await fill('业务密码', password)
  await click('测试连接')
  await page.getByText(/MEMBER 已就绪/).waitFor()
  assert.equal(await page.getByLabel('Store UUID').inputValue(), uuid)
  await click('确认创建')
  await page.locator('td span.PROVISIONING').waitFor()
  assert.match(await page.locator("td:first-child small").last().innerText(), /^[0-9a-f-]{36}-[0-9]+$/)
  const change = async (name, state) => {
    await click(name)
    if (name === '归档') {
      assert.ok(await page.getByText('确认归档', { exact: true }).isDisabled())
      await page.getByLabel(/输入 WEB_TEST/).fill('WEB_TEST')
    }
    await click('确认' + name)
    await page.locator('td span.' + state).waitFor()
  }
  await change('激活', 'ACTIVE')
  await click('暂停')
  const concurrent = await page.request.patch(base + '/api/operations/v1/realms/WEB_TEST', {
    headers: { Authorization: 'Bearer ' + token, 'Idempotency-Key': randomUUID() },
    data: { expectedRevision: 2, state: 'PAUSED' },
  })
  assert.equal(concurrent.status(), 200)
  await click('确认暂停')
  await page.getByText(/版本已变化/).waitFor()
  await click('刷新')
  await page.locator('td span.PAUSED').waitFor()
  await change('恢复', 'ACTIVE')
  await change('暂停', 'PAUSED')
  await change('归档', 'ARCHIVED')
  await page.getByText('只读').waitFor()
  await page.getByLabel('状态').selectOption('ACTIVE')
  await page.getByText('暂无匹配的 Realm').waitFor()
  await page.getByLabel('搜索').fill('web-test.catalog')
  await page.getByLabel('状态').selectOption('ARCHIVED')
  await page.getByText('WEB_TEST', { exact: true }).waitFor()
  assert.equal(await page.evaluate(() => localStorage.length + sessionStorage.length), 0)
  assert.equal((await page.context().cookies()).length, 0)
  await click('退出')
  await page.getByLabel('运维令牌').waitFor()
  await login(token)
  await page.getByText('只读').waitFor()
  await page.reload()
  await page.getByLabel('运维令牌').waitFor()
  assert.deepEqual(errors, [])
  console.log('PASS CONTROL browser lifecycle, stale revision, filters and logout')
} finally {
  await browser.close()
}
