// 仅由 BusinessMetricTests 在回环地址上的一次性测试服务中调用。
const { chromium } = require('playwright-core')
const assert = require('node:assert/strict')
const [port, expected] = process.argv.slice(2)

async function main() {
  assert.match(port, /^\d+$/)
  const browser = await chromium.launch({executablePath: process.env.CHROME_BIN})
  try {
    const page = await browser.newPage()
    page.setDefaultTimeout(12000)
    await page.addInitScript(() => localStorage.setItem('lakehouse.console.token','A'))
    if (expected !== 'blocked') {
      await page.goto('http://127.0.0.1:'+port+'/console/search')
      const input = page.getByLabel('搜索关键词')
      await input.fill('没有此业务定义')
      await input.press('Enter')
      await page.getByText('找到 0 项资产').waitFor()
      await input.fill('支付客户数')
      await input.press('Enter')
      const click = page.waitForResponse(r => r.url().endsWith('/asset-search/click'))
      await page.locator('.asset-search .el-link').filter({hasText:'支付客户数'}).click()
      assert.ok((await click).ok())
      await page.waitForURL('**/business?domain=sales&key=paid')
      console.log('PASS 资产搜索、空结果与指标跳转')
    } else {
      await page.goto('http://127.0.0.1:'+port+'/console/business?domain=sales&key=paid')
    }
    const response = page.waitForResponse(r => r.url().endsWith('/sales/metrics/paid/versions/1/execute'))
    await page.getByRole('button',{name:'计算上月'}).first().click()
    const result = await (await response).json()
    const dialog = page.getByRole('dialog',{name:'上月支付客户数'})
    await dialog.waitFor()
    if (expected === 'blocked') {
      assert.equal(result.reason,'POLICY_OR_ENGINE_UNAVAILABLE')
      assert.ok(!Object.hasOwn(result,'value'))
      await dialog.getByText('仅展示定义',{exact:false}).waitFor()
      assert.equal(await dialog.locator('.el-statistic').count(),0)
    } else {
      assert.equal(result.value,Number(expected))
      assert.equal(await dialog.locator('.el-statistic__number').innerText(),expected)
      for (const input of result.inputs) {
        assert.equal(typeof input.snapshot,'string')
        assert.ok((await dialog.innerText()).includes(input.snapshot))
      }
    }
    console.log('PASS 业务语义控制台计算', expected)
  } finally {
    await browser.close()
  }
}
main().catch(err=>{console.error(err);process.exitCode=1})
