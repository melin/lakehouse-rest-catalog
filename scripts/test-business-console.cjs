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
  await button(alice,'检索与治理')
  await button(alice,'检索定义')
  await button(alice,'报告问题')
  await prompt(alice,'请核对成交口径')
  await alice.getByText('工单已登记').waitFor()
  await alice.getByText('已引用此定义').click()
  await button(alice,'回传引用结果')
  await alice.getByRole('button',{name:'已回传'}).waitFor()
  await alice.getByRole('tab',{name:'健康度'}).click()
  await alice.getByText('100.0%',{exact:false}).first().waitFor()
  await alice.getByRole('tab',{name:'反馈工单'}).click()
  await alice.getByText('请核对成交口径').first().waitFor()
  await button(alice,'指派')
  await prompt(alice,'alice')
  await prompt(alice,'核实定义')
  await alice.getByRole('button',{name:'关联修订'}).waitFor()
  const url='http://127.0.0.1:' + process.env.PORT + '/api/management/v1/business-domains/orders/sources/guide'
  const synced=await alice.request.put(url,{
    headers:{Authorization:'Bearer '+process.env.ADMIN_TOKEN},
    data:{expected:0,markdown:'private-source-text',readers:['bob'],
      initialPermits:{bob:{expires:Date.now()+60000,actions:['DRILL']}}}
  })
  assert.equal(synced.status(),200)
  const restricted={headers:{Authorization:'Bearer '+process.env.REVIEW_TOKEN}}
  assert.equal((await bob.request.get(url,restricted)).status(),403)
  const stats=await bob.request.post(url+'/inspect/DRILL',restricted)
  assert.equal(stats.status(),200)
  assert.match(stats.headers()['cache-control'],/no-store/)
  assert.deepEqual((await stats.json()).rows,[])
  await alice.getByRole('tab',{name:'来源运维'}).click()
  await alice.getByPlaceholder('来源标识').fill('guide')
  await button(alice,'检查来源')
  await alice.getByText('最近成功代次 1',{exact:false}).first().waitFor()
  assert.equal(await alice.getByText('private-source-text').count(),0)
  console.log('PASS restricted source, no-store, operations')
  console.log('PASS search, usage, health, feedback, assign')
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
