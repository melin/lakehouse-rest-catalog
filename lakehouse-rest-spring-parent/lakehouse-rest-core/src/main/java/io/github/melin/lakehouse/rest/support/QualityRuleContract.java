package io.github.melin.lakehouse.rest.support;

import java.util.ArrayList;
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

    public enum Outcome { PASS, FAIL, UNKNOWN }

    public record Rule(String id, Action action, Map<String, Object> predicate) {
        public Rule {
            if (id == null || id.isBlank() || action == null || predicate == null) {
                throw ApiException.badRequest("A quality rule requires an ID, action and validated predicate");
            }
        }
    }

    public record Finding(String ruleId, Outcome outcome) {
    }

    public record RowDecision(boolean drop, List<Finding> findings) {
    }

    /** 执行已经按表 schema 校验的规则，保留逐规则证据，再决定该行是否丢弃。 */
    public static RowDecision evaluateRow(List<Rule> rules, Map<String, Object> row) {
        List<Finding> findings = new ArrayList<>(rules.size());
        boolean drop = false;
        for (Rule rule : rules) {
            Object value = PolicyExpressionEvaluator.eval(rule.predicate(), row);
            if (value != null && !(value instanceof Boolean)) {
                throw ApiException.badRequest("Quality predicate did not produce a boolean result");
            }
            Outcome outcome = value == null ? Outcome.UNKNOWN
                    : Boolean.TRUE.equals(value) ? Outcome.PASS : Outcome.FAIL;
            findings.add(new Finding(rule.id(), outcome));
            drop |= rule.action() == Action.DROP && outcome != Outcome.PASS;
        }
        return new RowDecision(drop, List.copyOf(findings));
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
