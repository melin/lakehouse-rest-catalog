// SPDX-License-Identifier: Apache-2.0
// 仅连接 LancePreviewTests 启动的临时回环服务。
const { chromium } = require('playwright-core')
const assert = require('node:assert/strict')

async function main() {
  const port = process.argv[2]
  assert.match(port, /^\d+$/)
  const browser = await chromium.launch({ executablePath: process.env.CHROME_BIN })
  try {
    const page = await browser.newPage()
    page.setDefaultTimeout(15000)
    await page.addInitScript(() => localStorage.setItem('lakehouse.console.token', 'alice'))
    const preview = () => page.waitForResponse(r => r.url().endsWith('/tables/orders/preview'))
    const first = preview()
    await page.goto('http://127.0.0.1:' + port + '/console/lance-tables/orders/sales/orders?tab=preview')
    const latest = await first
    assert.equal(latest.status(), 200)
    assert.equal((await latest.json()).rows.length, 6)
    await page.getByText('13800000006', { exact: true }).first().waitFor()
    const input = page.getByPlaceholder('Lance 版本号（默认最新）')
    const second = preview()
    await input.fill('1')
    await input.press('Tab')
    const old = await second
    assert.equal(old.status(), 200)
    const body = await old.json()
    assert.equal(String(body.snapshotId), '1')
    assert.equal(body.rows.length, 3)
    await page.getByText('13800000006', { exact: true }).first().waitFor({ state: 'hidden' })
    await page.getByText('13800000001', { exact: true }).first().waitFor()
    console.log('PASS 原生 Lance 预览及历史版本切换')
  } finally {
    await browser.close()
  }
}
main().catch(error => { console.error(error); process.exitCode = 1 })
