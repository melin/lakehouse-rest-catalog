// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.paimon.service;

import io.github.melin.lakehouse.rest.domain.entity.PartitionEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Values;
import java.io.IOException;
import org.apache.paimon.CoreOptions;
import org.apache.paimon.predicate.CompoundPredicate;
import org.apache.paimon.predicate.FieldRef;
import org.apache.paimon.predicate.LeafBinaryFunction;
import org.apache.paimon.predicate.LeafNAryFunction;
import org.apache.paimon.predicate.LeafPredicate;
import org.apache.paimon.predicate.LeafTernaryFunction;
import org.apache.paimon.predicate.LeafUnaryFunction;
import org.apache.paimon.predicate.Predicate;
import org.apache.paimon.schema.Schema;
import org.apache.paimon.shade.jackson2.com.fasterxml.jackson.databind.DeserializationFeature;
import org.apache.paimon.types.RowType;
import org.apache.paimon.utils.InternalRowPartitionComputer;
import org.apache.paimon.utils.JsonSerdeUtil;

/** Paimon RESTCatalog 用 JsonSerdeUtil.toFlatJson 序列化分区谓词。按分区键顺序绑定一次。 */
final class PartitionFilter {
    private PartitionFilter() {
    }

    static java.util.function.Predicate<PartitionEntity> compile(TableEntity table, String filter) {
        if (filter == null || filter.isBlank()) {
            return partition -> true;
        }
        Schema schema = JsonSerdeUtil.fromJson(table.getSchemaDoc(), Schema.class);
        RowType keys = schema.rowType().project(schema.partitionKeys());
        String nullName = new CoreOptions(schema.options()).partitionDefaultName();
        Predicate predicate;
        try {
            predicate = JsonSerdeUtil.OBJECT_MAPPER_INSTANCE.readerFor(Predicate.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(filter);
            validate(predicate, keys);
        } catch (IOException | RuntimeException invalid) {
            throw ApiException.badRequest("invalid or unsupported Paimon partition filter");
        }
        return partition -> {
            try {
                return predicate.test(InternalRowPartitionComputer.convertSpecToInternalRow(
                        Values.stringMap(partition.getSpec()), keys, nullName));
            } catch (RuntimeException invalid) {
                throw ApiException.badRequest("cannot evaluate partition filter against partition spec");
            }
        };
    }

    // 空表也必须拒绝非法谓词。不能用请求中的任意列序号读取其他分区键。
    private static void validate(Predicate predicate, RowType keys) {
        if (predicate instanceof CompoundPredicate group && !group.children().isEmpty()) {
            group.children().forEach(child -> validate(child, keys));
            return;
        }
        if (!(predicate instanceof LeafPredicate leaf)) {
            throw new IllegalArgumentException();
        }
        FieldRef field = leaf.fieldRefOptional().orElseThrow();
        int index = field.index();
        if (index < 0 || index >= keys.getFieldCount() || !keys.getFields().get(index).name().equals(field.name())
                || !keys.getTypeAt(index).equalsIgnoreNullable(field.type())) {
            throw new IllegalArgumentException();
        }
        int size = leaf.literals().size();
        if (!(leaf.function() instanceof LeafUnaryFunction && size == 0
                || leaf.function() instanceof LeafBinaryFunction && size == 1
                || leaf.function() instanceof LeafTernaryFunction && size == 2
                || leaf.function() instanceof LeafNAryFunction && size > 0)) {
            throw new IllegalArgumentException();
        }
    }
}
