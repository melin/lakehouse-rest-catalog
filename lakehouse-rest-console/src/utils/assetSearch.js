export function assetRoute(hit) {
  if (hit.domain) return { name:'business', query:{ domain:hit.domain, key:hit.key } }
  const params = { prefix:hit.catalog, table:hit.table }
  if (hit.format === 'LANCE') return { name:'lanceTable', params:{ ...params, namespace:hit.database } }
  return { name:hit.format === 'ICEBERG' ? 'icebergTable' : 'table', params:{ ...params, database:hit.database } }
}

export function percent(numerator, denominator) {
  return denominator ? (100 * numerator / denominator).toFixed(1) + '%' : '—'
}
