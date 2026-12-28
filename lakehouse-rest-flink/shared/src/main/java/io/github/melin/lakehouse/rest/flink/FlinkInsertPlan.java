// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.flink;

import org.apache.flink.table.catalog.ContextResolvedTable;
import org.apache.flink.table.operations.SinkModifyOperation;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Flink planner-loader 隔离 Calcite。只读解析后的关系树，不跨加载器强转 Calcite 类型。 */
record FlinkInsertPlan(String target, List<String> sources, List<Edge> edges, boolean overwrite) {
    record Edge(String targetColumn, String source, String column) {}

    static FlinkInsertPlan resolve(SinkModifyOperation insert) {
        if (insert.isDelete() || insert.isUpdate() || !insert.getStaticPartitions().isEmpty()
                || insert.getTargetColumns() != null) {
            throw new IllegalArgumentException("Only full INSERT projections are supported");
        }
        var target = insert.getContextResolvedTable();
        var names = target.getResolvedSchema().getColumns().stream()
                .filter(c -> c.isPhysical()).map(c -> c.getName()).toList();
        Set<String> sources = new LinkedHashSet<>();
        try {
            var fields = visit(call(insert.getChild(), "getCalciteTree"), sources);
            if (sources.isEmpty()) {
                throw new IllegalArgumentException("No persistent source");
            }
            List<Edge> edges = new ArrayList<>();
            if (fields.size() == names.size()) {
                for (int i = 0; i < names.size(); i++) {
                    var field = fields.get(i);
                    edges.add(new Edge(names.get(i), field.source(), field.column()));
                }
            }
            return new FlinkInsertPlan(ref(target), List.copyOf(sources), List.copyOf(edges), insert.isOverwrite());
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException("Unsupported Flink planner", e);
        }
    }

    private static String ref(ContextResolvedTable table) {
        var id = table.getIdentifier();
        var parts = List.of(id.getCatalogName(), id.getDatabaseName(), id.getObjectName());
        if (!table.isPermanent() || parts.stream().anyMatch(p -> !p.matches("[a-zA-Z0-9_-]+"))) {
            throw new IllegalArgumentException("Expected a permanent catalog table with a three-part name");
        }
        return String.join(".", parts);
    }

    // 空列表代表整张表降级。别名只影响显示，RexInputRef 的位置才是输入字段。
    private static List<Edge> visit(Object node, Set<String> sources) throws ReflectiveOperationException {
        var inputs = (List<?>) call(node, "getInputs");
        String kind = node.getClass().getSimpleName();
        if (kind.equals("LogicalTableScan")) {
            var table = (ContextResolvedTable) call(call(node, "getTable"), "contextResolvedTable");
            String source = ref(table);
            sources.add(source);
            var names = (List<?>) call(call(node, "getRowType"), "getFieldNames");
            if (!names.equals(table.getResolvedSchema().getColumnNames())) return List.of();
            return names.stream().map(n -> new Edge(null, source, n.toString())).toList();
        }
        if (inputs.size() != 1) {
            for (var input : inputs) visit(input, sources);
            return List.of();
        }
        var fields = visit(inputs.get(0), sources);
        if (kind.equals("LogicalFilter") || kind.equals("LogicalSort")) return fields;
        if (!kind.equals("LogicalProject")) return List.of();
        List<Edge> projected = new ArrayList<>();
        for (Object expr : (List<?>) call(node, "getProjects")) {
            if (!expr.getClass().getSimpleName().equals("RexInputRef")) return List.of();
            int index = (int) call(expr, "getIndex");
            if (index >= fields.size()) return List.of();
            projected.add(fields.get(index));
        }
        return projected;
    }

    private static Object call(Object receiver, String method) throws ReflectiveOperationException {
        return receiver.getClass().getMethod(method).invoke(receiver);
    }
}
