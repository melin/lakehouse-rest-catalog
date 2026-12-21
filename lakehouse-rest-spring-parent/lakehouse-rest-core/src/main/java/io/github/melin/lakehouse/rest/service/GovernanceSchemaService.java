package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.scan.ScanColumn;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.PolicyExpressions.SchemaView;
import io.github.melin.lakehouse.rest.support.SchemaColumns;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Collection;
import io.github.melin.lakehouse.rest.domain.repo.DatabaseRepository;
import io.github.melin.lakehouse.rest.domain.repo.TableRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/** 策略和质量规则共用发布时的列视图。调用方先完成目标表授权。 */
@Service
@RequiredArgsConstructor
public class GovernanceSchemaService {
    private final CatalogRepository catalogs;
    private final DatabaseRepository databases;
    private final TableRepository tables;

    public TableEntity table(String catalog, String database, String table) {
        return find(catalog, database, table).orElseThrow(() -> ApiException.tableNotExist(table));
    }

    java.util.Optional<TableEntity> find(String catalog, String database, String table) {
        return catalogs.findByPrefix(catalog)
                .flatMap(c -> databases.findByCatalogIdAndName(c.getId(), database)
                        .flatMap(d -> tables.findByCatalogIdAndDatabaseIdAndName(c.getId(), d.getId(), table)));
    }

    public Snapshot snapshot(TableEntity table) {
        return snapshot(table, identifiedColumns(table));
    }

    private Snapshot snapshot(TableEntity table, List<SchemaView.Column> columns) {
        var view = SchemaView.fromColumns(columns);
        Map<String, SchemaView.Column> indexed = new LinkedHashMap<>();
        for (var column : columns) indexed.put(column.name(), column);
        return new Snapshot(table.getId(), view, Map.copyOf(indexed));
    }

    private record Binding(String tableId, Map<String, String> fields) {}

    /** 只固定引用列，追加列、调整顺序、表改名均不改变绑定。字段改名需要重新审核表达式。 */
    public record Snapshot(String tableId, SchemaView view, Map<String, SchemaView.Column> columns) {
        public String bind(Collection<String> names, Object expression) {
            var refs = new java.util.LinkedHashSet<>(names);
            collect(expression, refs);
            Map<String, String> fields = new LinkedHashMap<>();
            for (String name : refs) {
                var column = columns.get(name);
                if (column == null || column.id() == null) throw stale();
                fields.put(name, Json.write(column));
            }
            return Json.write(new Binding(tableId, fields));
        }

        static void collect(Object value, Collection<String> refs) {
            if (value instanceof Map<?, ?> node) {
                for (var key : List.of("col", "otherColumn", "keyColumn")) {
                    if (node.get(key) instanceof String name) refs.add(name);
                }
                node.forEach((key, child) -> {
                    if (!"dictionary".equals(key) && !"lit".equals(key)) collect(child, refs);
                });
            } else if (value instanceof List<?> items) {
                items.forEach(item -> collect(item, refs));
            }
        }

        public void verify(String raw) {
            if (!matches(raw)) throw stale();
        }

        public boolean matches(String raw) {
            if (raw == null) return false;
            var binding = Json.read(raw, Binding.class);
            if (!tableId.equals(binding.tableId())) return false;
            return binding.fields().entrySet().stream().allMatch(entry -> {
                var column = columns.get(entry.getKey());
                return column != null && Json.write(column).equals(entry.getValue());
            });
        }

        private static ApiException stale() {
            return ApiException.conflict("Governance field identity changed or unavailable; review and republish");
        }
    }
    // 协议面可能反向调用策略服务判定取票权限，读取外部元数据时才获取适配器。
    private final ObjectProvider<Reader> readers;

    public interface Reader {
        String format();
        Long latestVersion(CatalogEntity catalog, TableEntity table);
        List<SchemaView.Column> columns(CatalogEntity catalog, TableEntity table);
    }

    /** 目录内提交读取同一行上的快照号，外部提交委托协议适配器定位。 */
    public Long latestVersion(CatalogEntity catalog, TableEntity table) {
        if (!"LANCE".equals(catalog.getCatalogFormat())) return table.getLatestSnapshotId();
        return readers.stream().filter(reader -> reader.format().equals(catalog.getCatalogFormat()))
                .findFirst().orElseThrow(() -> ApiException.badRequest("Missing Lance reader"))
                .latestVersion(catalog, table);
    }

    private record Document(List<SchemaView.Column> fields) {}

    public List<SchemaView.Column> identifiedColumns(TableEntity table) {
        if (table.getSchemaDoc() == null || table.getSchemaDoc().isBlank()) return externalColumns(table);
        return Json.read(table.getSchemaDoc(), Document.class).fields();
    }

    public SchemaView resolve(TableEntity table) {
        if (table.getSchemaDoc() != null && !table.getSchemaDoc().isBlank()) {
            Document doc = Json.read(table.getSchemaDoc(), Document.class);
            if (doc != null) {
                return SchemaView.fromColumns(doc.fields());
            }
        }
        return SchemaView.fromColumns(externalColumns(table));
    }

    /** 存量格式保留注释与原始类型。外部列只在真正扫描或发布规则时按需读取。 */
    public List<ScanColumn> scanColumns(TableEntity table) {
        if (table.getSchemaDoc() != null && !table.getSchemaDoc().isBlank()) {
            return SchemaColumns.parse(table.getSchemaDoc());
        }
        var columns = externalColumns(table);
        SchemaView.fromColumns(columns);
        return columns.stream().map(c -> new ScanColumn(c.name(), String.valueOf(c.type()), null)).toList();
    }

    /** 一张表的一次搜索共享同一份外部清单，避免校验字段和展示列之间发生版本漂移。 */
    public SearchSchema searchSchema(TableEntity table) {
        return new SearchSchema(table);
    }

    public final class SearchSchema {
        private final TableEntity table;
        private Snapshot checked;
        private List<SchemaView.Column> external;

        private SearchSchema(TableEntity table) { this.table = table; }

        public Snapshot snapshot() {
            if (checked == null) {
                var fields = identifiedColumns(table);
                checked = GovernanceSchemaService.this.snapshot(table, fields);
                if (table.getSchemaDoc() == null || table.getSchemaDoc().isBlank()) external = fields;
            }
            return checked;
        }

        public List<ScanColumn> columns() {
            if (table.getSchemaDoc() != null && !table.getSchemaDoc().isBlank()) return scanColumns(table);
            snapshot();
            return external.stream().map(c -> new ScanColumn(c.name(), String.valueOf(c.type()), null)).toList();
        }
    }

    private List<SchemaView.Column> externalColumns(TableEntity table) {
        var catalog = catalogs.findById(table.getCatalogId())
                .orElseThrow(() -> ApiException.tableNotExist(table.getName()));
        return readers.stream().filter(reader -> reader.format().equals(catalog.getCatalogFormat()))
                .findFirst().map(reader -> reader.columns(catalog, table))
                .orElseThrow(() -> ApiException.badRequest("Table schema is unavailable"));
    }
}
