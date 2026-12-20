// 计数与列表只消费服务端已经裁剪的结果。表名变化不影响去重。
export function summarize(items) {
  return {
    pending: items.filter(item => item.version.state === 'REVIEW').length,
    broken: items.filter(item => !item.valid).length,
    tables: new Set(items.map(item => item.version.definition.binding?.tableId).filter(Boolean)).size,
  }
}

export function selectItems(items, pending, broken) {
  return items.filter(item => (!pending || item.version.state === 'REVIEW') && (!broken || !item.valid))
}

export function reviewDiff(items, version) {
  const previous = items.find(item => item.version.key === version.key && item.version.number === version.number - 1)
  if (!previous) return {}
  return previous.version.definition
}
