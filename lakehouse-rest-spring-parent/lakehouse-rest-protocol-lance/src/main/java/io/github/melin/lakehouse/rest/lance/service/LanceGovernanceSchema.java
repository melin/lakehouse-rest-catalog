// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.lance.service;

import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.lance.support.LanceJsonArrow;
import io.github.melin.lakehouse.rest.lance.support.LanceManifest;
import io.github.melin.lakehouse.rest.service.GovernanceSchemaService;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.service.QualityVersionReader;
import io.github.melin.lakehouse.rest.support.PolicyExpressions.SchemaView.Column;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 使用与详细 describe 相同的顶层字段。外部写入不会通知目录，发布时必须重新定位最新版本。 */
@Component
@RequiredArgsConstructor
public class LanceGovernanceSchema implements GovernanceSchemaService.Reader, QualityVersionReader {
    private final LanceCatalogSupport support;

    @Override
    public String format() {
        return "LANCE";
    }

    @Override
    public Long latestVersion(CatalogEntity catalog, TableEntity table) {
        support.requireAllowedLocation(catalog, table.getPath());
        var latest = support.latestVersion(catalog, table.getPath());
        return latest == null ? null : latest.version();
    }

    @Override
    public List<Column> columns(CatalogEntity catalog, TableEntity table) {
        support.requireAllowedLocation(catalog, table.getPath());
        var latest = support.latestVersion(catalog, table.getPath());
        if (latest == null) {
            throw ApiException.badRequest("Lance table has no manifest yet");
        }
        try {
            var manifest = support.manifest(catalog, latest);
            if (manifest.version() != latest.version()) {
                throw ApiException.conflict("Lance manifest version does not match its location");
            }
            return LanceJsonArrow.roots(manifest).stream()
                    .map(field -> new Column(field.name(), type(field), !field.nullable(), field.id(), field.logicalType()))
                    .toList();
        } catch (LanceManifest.Unreadable invalid) {
            throw ApiException.badRequest("Cannot read Lance schema from the latest manifest");
        }
    }

    private static String type(LanceManifest.Field field) {
        if (field.parent() || field.repeated() || field.logicalType() == null) return "COMPLEX";
        return switch (field.logicalType().split(":", 2)[0]) {
            case "string", "large_string", "utf8", "large_utf8" -> "STRING";
            case "int8", "int16", "int32", "int64", "uint8", "uint16", "uint32" -> "BIGINT";
            case "halffloat", "float", "double" -> "DOUBLE";
            case "bool" -> "BOOLEAN";
            case "date32", "date64" -> "DATE";
            case "time" -> "TIME";
            case "timestamp" -> "TIMESTAMP";
            case "decimal" -> "DECIMAL";
            default -> "COMPLEX";
        };
    }
}
