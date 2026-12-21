// Run only against the disposable server started by test-business-console.sh.
const { chromium } = require('playwright-core')
const assert = require('node:assert/strict')

async function test(browser) {
  const button = (page, name) => page.getByRole('button', {name, exact: true}).first().click()
  const prompt = async (page, value) => {
    const field = page.locator('.el-message-box:visible input').last()
    await field.fill(value)
    await field.press('Enter')
  }
  const open = async token => {
    const page = await browser.newPage()
    page.setDefaultTimeout(9000)
    page.on('pageerror', err => console.error(err.message))
    page.on('response', async r => {
      if (r.status() >= 400) console.error(r.status(), new URL(r.url()).pathname)
    })
    await page.addInitScript(t => localStorage.setItem('lakehouse.console.token', t), token)
    await page.goto('http://127.0.0.1:' + process.env.PORT + '/console/business')
    return page
  }
  const review = async page => {
    await page.getByText('全部版本与评审').click()
  }
  const changed = page => page.waitForResponse(r => r.request().method() === 'GET'
      && r.url().includes('/business-domains/orders') && r.ok())
  const alice = await open(process.env.ADMIN_TOKEN)
  await button(alice,'新建业务域')
  await prompt(alice,'orders')
  await prompt(alice,'alice')
  await button(alice,'委派权限')
  await prompt(alice,'bob')
  await Promise.all([changed(alice), prompt(alice,'PUBLISH')])
  await button(alice,'新建定义')
  const dialog = alice.locator('.el-dialog:visible')
  const field = name => dialog.locator('.el-form-item').filter({hasText:name}).first().locator('input').first()
  await field('稳定标识').fill('order')
  await field('名称').fill('成交订单')
  await field('别名').fill('已付款')
  await alice.getByRole('option',{name:'已付款'}).click()
  await field('别名').press('Escape')
  await button(alice,'保存草稿')
  await Promise.all([changed(alice),button(alice,'送审')])
  const bob = await open(process.env.REVIEW_TOKEN)
  await review(bob)
  await button(bob,'退回')
  await Promise.all([changed(bob),prompt(bob,'补充依据')])
  await alice.reload()
  await review(alice)
  await button(alice,'修订')
  await field('依据').fill('支付成功')
  await button(alice,'保存草稿')
  await Promise.all([changed(alice),button(alice,'送审')])
  await bob.reload()
  await review(bob)
  await button(bob,'发布')
  await Promise.all([changed(bob),prompt(bob,'依据完整')])
  await alice.reload()
  await alice.getByText('成交订单 · v2').first().waitFor()
  await alice.getByPlaceholder('按业务名称或别名搜索').fill('已付款')
  await Promise.all([changed(alice),button(alice,'查询')])
  await alice.getByText('成交订单 · v2').first().waitFor()
  assert.equal(await alice.getByText('成交订单 · v1').count(),0)
  await review(alice)
  await alice.getByText('成交订单 · v1').first().waitFor()
  console.log('PASS create, delegate, submit, return, revise, publish, alias, history')
}
;(async () => {
  const browser = await chromium.launch({executablePath: process.env.CHROME_BIN})
  try { await test(browser) }
  catch (e) {
    for (const ctx of browser.contexts()) for (const page of ctx.pages())
      console.error((await page.locator('body').innerText()).slice(-450))
    throw e
  } finally { await browser.close() }
})().catch(e => { console.error(e); process.exitCode=1 })
