// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.domain.entity.LineageColumnEdgeEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.support.Digests;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.LineageRefs;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** 单次血缘读写或标签传播共用身份索引。每张表解析一次，列表查询不需要加载外部清单。 */
final class GovernanceAssetIndex {
    private final GovernanceSchemaService schemas;
    private final Map<String, Optional<TableEntity>> tables = new HashMap<>();
    private final Map<String, GovernanceSchemaService.Snapshot> snapshots = new HashMap<>();
    private final Map<String, String> ids = new LinkedHashMap<>();
    private final Map<String, String> fields = new LinkedHashMap<>();

    GovernanceAssetIndex(GovernanceSchemaService schemas) {
        this.schemas = schemas;
    }

    Map<String, String> ids() { return ids; }
    Map<String, String> fields() { return fields; }

    private Optional<TableEntity> table(String ref) {
        return tables.computeIfAbsent(ref, key -> LineageRefs.parse(key).flatMap(p ->
                schemas.find(p.catalog(), String.join(".", p.namespace()), p.table())));
    }

    String id(String ref) {
        return ids.computeIfAbsent(ref, key -> table(key).map(TableEntity::getId).orElse(""));
    }

    String field(String ref, String name) {
        return fields.computeIfAbsent(ref + '\u0000' + name, key -> {
            if (id(ref).isEmpty() || name.isEmpty()) return id(ref);
            var snapshot = snapshots.computeIfAbsent(ref, r -> schemas.snapshot(table(r).orElseThrow()));
            var column = snapshot.columns().get(name);
            return Digests.sha256Hex(id(ref), column == null ? "missing" : Json.write(column));
        });
    }

    String digest(LineageColumnEdgeEntity edge) {
        return Digests.sha256Hex(field(edge.getSourceRef(), edge.getSourceColumn()),
                field(edge.getTargetRef(), edge.getTargetColumn()));
    }

    boolean matches(LineageColumnEdgeEntity edge) {
        return edge.getFieldDigest() != null && edge.getFieldDigest().equals(digest(edge));
    }
}
