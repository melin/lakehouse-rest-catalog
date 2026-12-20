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
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/** 策略和质量规则共用发布时的列视图。调用方先完成目标表授权。 */
@Service
@RequiredArgsConstructor
public class GovernanceSchemaService {
    private final CatalogRepository catalogs;
    // 协议面可能反向调用策略服务判定取票权限，读取外部元数据时才获取适配器。
    private final ObjectProvider<Reader> readers;

    public interface Reader {
        String format();
        List<SchemaView.Column> columns(CatalogEntity catalog, TableEntity table);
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

    private List<SchemaView.Column> externalColumns(TableEntity table) {
        var catalog = catalogs.findById(table.getCatalogId())
                .orElseThrow(() -> ApiException.tableNotExist(table.getName()));
        return readers.stream().filter(reader -> reader.format().equals(catalog.getCatalogFormat()))
                .findFirst().map(reader -> reader.columns(catalog, table))
                .orElseThrow(() -> ApiException.badRequest("Table schema is unavailable"));
    }
}
