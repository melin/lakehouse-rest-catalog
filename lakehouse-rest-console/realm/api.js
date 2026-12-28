// SPDX-License-Identifier: Apache-2.0
export const states = { PROVISIONING: '待激活', ACTIVE: '运行中', PAUSED: '已暂停', ARCHIVED: '已归档' }
export const actions = {
  PROVISIONING: { ACTIVE: '激活', ARCHIVED: '归档' },
  ACTIVE: { PAUSED: '暂停' },
  PAUSED: { ACTIVE: '恢复', ARCHIVED: '归档' },
  ARCHIVED: {},
}

export function validate({ realmKey, storeId, gatewayHost }) {
  if (realmKey === 'DEFAULT' || !/^[A-Z][A-Z0-9_]{0,62}$/.test(realmKey))
    return '标识应以大写字母开头，最多 63 位，仅允许大写字母、数字和下划线，DEFAULT 为保留字。'
  if (!/^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(storeId))
    return '请填写独立业务库的 Store UUID。'
  if (gatewayHost.length > 253 || !/^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(gatewayHost))
    return '请填写小写网关域名，不含协议、端口和路径。'
  return ''
}

export function session(token) {
  // 结果未知时，重试同一操作必须复用原始幂等键。
  const pending = new Map()
  return async function request(path = '', method = 'GET', data) {
    const headers = { Authorization: 'Bearer ' + token }
    const body = JSON.stringify(data)
    // 连接测试和初始化包含一次性密码，不能放进会话级重试缓存。
    const database = method === 'POST'
    const signature = database ? null : method + path + body
    if (body) {
      if (!database) {
        if (!pending.has(signature)) pending.set(signature, crypto.randomUUID())
        headers['Idempotency-Key'] = pending.get(signature)
      }
      headers['Content-Type'] = 'application/json'
    }
    const response = await fetch('/api/operations/v1/realms' + path, {
      method, headers, body, credentials: 'omit', redirect: 'error', cache: 'no-store',
      signal: AbortSignal.timeout(database ? 120000 : 15000),
    })
    if (!response.ok) throw Object.assign(new Error('Realm request failed'), { status: response.status, database })
    const result = await response.json()
    pending.delete(signature)
    return result
  }
}
