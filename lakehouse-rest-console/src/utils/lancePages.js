// SPDX-License-Identifier: Apache-2.0
/** 选择器需要完整列表。拒绝重复游标，避免服务端忽略分页参数时无限请求。 */
export async function collectLancePages(fetchPage, field) {
  const items = []
  const seen = new Set()
  let token
  do {
    const page = await fetchPage(token ? { limit: 1000, page_token: token } : { limit: 1000 })
    items.push(...(page[field] || []))
    token = page.page_token
    if (token && seen.has(token)) throw new Error('Lance 返回重复的分页游标')
    seen.add(token)
  } while (token)
  return items
}
