package io.github.melin.lakehouse.rest.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 质量规则的发布校验与逐规则统计契约。 */
public final class QualityRuleContract {

    public enum Dimension { COMPLETENESS, VALIDITY, UNIQUENESS, TIMELINESS }
    public enum Action { FLAG, DROP, FAIL, QUARANTINE }
    public enum Verdict { PASS, FAIL, NO_DATA }

    private QualityRuleContract() {
    }

    public static Map<String, Object> predicate(Dimension dimension, String column, Object expression,
                                                PolicyExpressions.SchemaView schema) {
        if (dimension == null) {
            throw ApiException.badRequest("Quality rule dimension is required");
        }
        if (dimension == Dimension.UNIQUENESS || dimension == Dimension.TIMELINESS) {
            if (column == null || column.isBlank() || expression != null || !schema.columns().contains(column)
                    || PolicyExpressions.COMPLEX.equals(schema.types().get(column))) {
                throw ApiException.badRequest("A single existing scalar column and no expression are required");
            }
            if (dimension == Dimension.TIMELINESS && !PolicyExpressions.TIMESTAMP.equals(schema.types().get(column))) {
                throw ApiException.badRequest("TIMELINESS requires a timestamp column");
            }
            return Map.of("op", dimension == Dimension.UNIQUENESS ? "unique_in_batch" : "within_window",
                    "operand", Map.of("col", column));
        }
        if (dimension == Dimension.COMPLETENESS) {
            if (column == null || column.isBlank() || expression != null) {
                throw ApiException.badRequest("COMPLETENESS requires a column and accepts no expression");
            }
            return PolicyExpressions.parseBooleanPredicate(
                    Map.of("op", "is_not_null", "operand", Map.of("col", column)), schema);
        }
        Map<String, Object> validated = PolicyExpressions.parseBooleanPredicate(expression, schema);
        validateNode(validated, schema);
        return validated;
    }

    // 布尔根节点只说明返回类型。逐层检查操作数，避免依赖各引擎不同的隐式转换。
    private static void validateNode(Object value, PolicyExpressions.SchemaView schema) {
        if (!(value instanceof Map<?, ?> node)) return;
        if (node.containsKey("fn") || node.containsKey("principal") || node.containsKey("principal_roles")) {
            throw ApiException.badRequest("Quality predicates accept columns, literals and boolean operators");
        }
        if (!(node.get("op") instanceof String op)) return;
        for (String key : List.of("left", "right", "operand")) {
            validateNode(node.get(key), schema);
        }
        String left = PolicyExpressions.inferType(node.get("left"), schema);
        String right = PolicyExpressions.inferType(node.get("right"), schema);
        String operand = PolicyExpressions.inferType(node.get("operand"), schema);
        switch (op) {
            case "and", "or" -> {
                comparable(PolicyExpressions.BOOLEAN, left);
                comparable(PolicyExpressions.BOOLEAN, right);
            }
            case "not" -> comparable(PolicyExpressions.BOOLEAN, operand);
            case "like" -> {
                comparable(PolicyExpressions.STRING, left);
                if (!PolicyExpressions.STRING.equals(right)) {
                    throw ApiException.badRequest("LIKE requires a string pattern");
                }
            }
            case "in" -> {
                for (Object item : (List<?>) node.get("values")) {
                    comparable(operand, PolicyExpressions.inferType(item, schema));
                }
            }
            case "is_null", "is_not_null" -> { }
            default -> comparable(left, right);
        }
    }

    private static void comparable(String left, String right) {
        if (left != null && right != null && (left.equals(right) || PolicyExpressions.NULL_TYPE.equals(left)
                || PolicyExpressions.NULL_TYPE.equals(right) || (numeric(left) && numeric(right)))) {
            return;
        }
        throw ApiException.badRequest("Incompatible quality predicate types: " + left + " and " + right);
    }

    private static boolean numeric(String type) {
        return PolicyExpressions.INTEGER.equals(type) || PolicyExpressions.DECIMAL.equals(type)
                || PolicyExpressions.FLOAT.equals(type);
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
            if (rule.action() == Action.FAIL || rule.action() == Action.QUARANTINE
                    || "unique_in_batch".equals(rule.predicate().get("op"))
                    || "within_window".equals(rule.predicate().get("op"))) {
                throw ApiException.badRequest("This rule requires batch evaluation");
            }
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
