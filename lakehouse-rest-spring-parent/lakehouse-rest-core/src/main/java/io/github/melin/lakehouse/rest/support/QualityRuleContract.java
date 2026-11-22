package io.github.melin.lakehouse.rest.support;

import java.util.List;
import java.util.Map;

/** 一期质量规则的发布校验与逐规则统计契约。 */
public final class QualityRuleContract {

    public enum Dimension { COMPLETENESS, VALIDITY }
    public enum Action { FLAG, DROP }
    public enum Verdict { PASS, FAIL, NO_DATA }

    private QualityRuleContract() {
    }

    public static Map<String, Object> predicate(Dimension dimension, String column, Object expression,
                                                PolicyExpressions.SchemaView schema) {
        if (dimension == null) {
            throw ApiException.badRequest("Quality rule dimension is required");
        }
        if (dimension == Dimension.COMPLETENESS) {
            if (column == null || column.isBlank() || expression != null) {
                throw ApiException.badRequest("COMPLETENESS requires a column and accepts no expression");
            }
            return PolicyExpressions.parseBooleanPredicate(
                    Map.of("op", "is_not_null", "operand", Map.of("col", column)), schema);
        }
        Map<String, Object> validated = PolicyExpressions.parseBooleanPredicate(expression, schema);
        requireDeterministicNodes(validated);
        return validated;
    }

    private static void requireDeterministicNodes(Object value) {
        if (value instanceof Map<?, ?> node) {
            if (node.containsKey("fn") || node.containsKey("principal") || node.containsKey("principal_roles")) {
                throw ApiException.badRequest("Quality predicates accept columns, literals and boolean operators");
            }
            node.values().forEach(QualityRuleContract::requireDeterministicNodes);
        } else if (value instanceof List<?> items) {
            items.forEach(QualityRuleContract::requireDeterministicNodes);
        }
    }

    public record RuleCounts(long passed, long failed, long unknown, long notApplicable) {
        public RuleCounts {
            if (passed < 0 || failed < 0 || unknown < 0 || notApplicable < 0) {
                throw ApiException.badRequest("Quality counts must be non-negative");
            }
            if (passed > Long.MAX_VALUE - failed || passed + failed > Long.MAX_VALUE - unknown
                    || passed + failed + unknown > Long.MAX_VALUE - notApplicable) {
                throw ApiException.badRequest("Quality counts exceed the supported row limit");
            }
        }

        public long evaluatedRows() {
            return passed + failed + unknown;
        }

        public long inputRows() {
            return evaluatedRows() + notApplicable;
        }

        public Double passRate() {
            return evaluatedRows() == 0 ? null : (double) passed / evaluatedRows();
        }

        public Verdict verdict() {
            if (evaluatedRows() == 0) {
                return Verdict.NO_DATA;
            }
            return failed == 0 && unknown == 0 ? Verdict.PASS : Verdict.FAIL;
        }
    }
}
