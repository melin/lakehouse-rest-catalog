// SPDX-License-Identifier: Apache-2.0
import { ICEBERG, LANCE } from '@/utils/catalogFormat.js'
import { icebergApi, collectPages, listAllNamespaces, namespaceLabel, namespaceLevels } from '@/api/iceberg.js'
import { collectLancePages } from '@/utils/lancePages.js'
import { lanceApi, lanceId, lanceNameOf } from '@/api/lance.js'
import { catalogApi } from '@/api/catalog.js'

export async function databaseNames(format, prefix) {
  if (format === ICEBERG) return (await listAllNamespaces(prefix, { pageSize: 100 })).map(namespaceLabel)
  if (format === LANCE) {
    const names = await collectLancePages(query => lanceApi.listNamespaces(prefix, query), 'namespaces')
    return names.map(lanceNameOf)
  }
  const payload = await catalogApi.listDatabases(prefix, { page: 1, pageSize: 2000 })
  return (payload.databases || []).map(item => typeof item === 'string' ? item : item.name)
}

export async function tableNames(format, prefix, database) {
  if (format === ICEBERG) {
    const levels = namespaceLevels(database)
    const page = await collectPages(query => icebergApi.listTables(prefix, levels, query), 'identifiers', { pageSize: 100 })
    return page.items.map(item => item.name)
  }
  if (format === LANCE) {
    const id = lanceId(prefix, database)
    const names = await collectLancePages(query => lanceApi.listTables(id, query), 'tables')
    return names.map(lanceNameOf)
  }
  const payload = await catalogApi.listTables(prefix, database, { page: 1, pageSize: 2000 })
  return (payload.tables || []).map(item => typeof item === 'string' ? item : item.name)
}

export async function columnFields(format, prefix, database, table) {
  if (format === ICEBERG) {
    const { metadata } = await icebergApi.loadTable(prefix, namespaceLevels(database), table)
    return metadata.schemas?.find(schema => schema['schema-id'] === metadata['current-schema-id'])?.fields
  }
  const detail = format === LANCE
    ? await lanceApi.describeTable(lanceId(prefix, database, table), { detailed: true })
    : await catalogApi.getTable(prefix, database, table)
  return detail?.schema?.fields
}
