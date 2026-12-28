// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.PolicyExpressions;
import io.github.melin.lakehouse.rest.support.QualityRuleContract;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.Dimension;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.RuleCounts;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.Verdict;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class QualityRuleContractTests {
    @Test void freezesReference() {
        var schema = new PolicyExpressions.SchemaView(Set.of("k", "v"),
                Map.of("k", PolicyExpressions.STRING, "v", PolicyExpressions.INTEGER), Set.of());
        var pair = new HashMap<String, Object>(Map.of("key", "a", "value", 10));
        var spec = new HashMap<String, Object>(Map.of("keyColumn", "k", "tolerance", 1, "entries", List.of(pair)));
        assertThrows(ApiException.class, () -> QualityRuleContract.predicate(Dimension.ACCURACY, "v", spec, schema));
        spec.put("version", "2026");
        var frozen = QualityRuleContract.predicate(Dimension.ACCURACY, "v", spec, schema);
        pair.put("value", 11);
        assertEquals(Map.of("a", 10L), frozen.get("dictionary"));
        spec.put("entries", List.of(pair, pair));
        assertThrows(ApiException.class, () -> QualityRuleContract.predicate(Dimension.ACCURACY, "v", spec, schema));
    }

    @Test
    void excludesSkippedRowsButCountsUnknownAgainstTheEvaluatedDenominator() {
        var mixed = new RuleCounts(2, 1, 1, 3);
        assertEquals(7, mixed.inputRows());
        assertEquals(4, mixed.evaluatedRows());
        assertEquals(0.5, mixed.passRate());
        assertEquals(Verdict.FAIL, mixed.verdict());
        var empty = new RuleCounts(0, 0, 0, 0);
        assertEquals(Verdict.NO_DATA, empty.verdict());
        assertNull(empty.passRate());
    }

    @Test
    void nestedValidityPredicatesCheckEveryOperand() {
        var schema = new PolicyExpressions.SchemaView(Set.of("id", "name"),
                Map.of("id", PolicyExpressions.INTEGER, "name", PolicyExpressions.STRING), Set.of());
        var id = Map.of("col", "id");
        var ok = Map.of("op", "gte", "left", id, "right", Map.of("lit", 1.5));
        assertEquals(ok, QualityRuleContract.predicate(Dimension.VALIDITY, null, ok, schema));
        for (var invalid : List.of(
                Map.of("op", "eq", "left", id, "right", Map.of("col", "name")),
                Map.of("op", "not", "operand", id),
                Map.of("op", "like", "left", id, "right", Map.of("lit", "%")),
                Map.of("op", "in", "operand", id, "values", List.of(Map.of("lit", 1), Map.of("lit", "x"))))) {
            assertThrows(ApiException.class, () -> QualityRuleContract.predicate(Dimension.VALIDITY, null,
                    Map.of("op", "and", "left", ok, "right", invalid), schema));
        }
    }

    @Test
    void batchDimensionsRequireMatchingColumns() {
        var schema = new PolicyExpressions.SchemaView(Set.of("amount", "ts"),
                Map.of("amount", PolicyExpressions.INTEGER, "ts", PolicyExpressions.TIMESTAMP), Set.of());
        assertEquals("unique_in_batch", QualityRuleContract.predicate(
                Dimension.UNIQUENESS, "amount", null, schema).get("op"));
        assertEquals("within_window", QualityRuleContract.predicate(
                Dimension.TIMELINESS, "ts", null, schema).get("op"));
        assertThrows(ApiException.class, () -> QualityRuleContract.predicate(
                Dimension.TIMELINESS, "amount", null, schema));
        assertThrows(ApiException.class, () -> QualityRuleContract.predicate(
                Dimension.UNIQUENESS, "unknown", null, schema));
    }

    @Test
    void preservesThePredicateWithoutCoalescingUnknown() {
        var schema = new PolicyExpressions.SchemaView(Set.of("amount"),
                Map.of("amount", PolicyExpressions.INTEGER), Set.of());
        var ast = Map.of("op", "gt", "left", Map.of("col", "amount"), "right", Map.of("lit", 0));
        assertEquals(ast, QualityRuleContract.predicate(Dimension.VALIDITY, null, ast, schema));
        assertEquals("is_not_null",
                QualityRuleContract.predicate(Dimension.COMPLETENESS, "amount", null, schema).get("op"));
        assertThrows(ApiException.class,
                () -> QualityRuleContract.predicate(Dimension.COMPLETENESS, "missing", null, schema));
        assertThrows(ApiException.class, () -> QualityRuleContract.predicate(Dimension.VALIDITY,
                null, Map.of("op", "eq", "left", Map.of("principal", true),
                        "right", Map.of("lit", "test")), schema));
    }

    @Test
    void routesOnlyRowsThatViolateDropRulesAndKeepsEachFinding() {
        var flag = new QualityRuleContract.Rule("flag", QualityRuleContract.Action.FLAG,
                Map.of("op", "gt", "left", Map.of("col", "amount"), "right", Map.of("lit", 10)));
        var drop = new QualityRuleContract.Rule("drop", QualityRuleContract.Action.DROP,
                Map.of("op", "gt", "left", Map.of("col", "amount"), "right", Map.of("lit", 0)));

        var flagged = QualityRuleContract.evaluateRow(List.of(flag, drop), Map.of("amount", 5));
        assertFalse(flagged.drop());
        assertEquals(List.of(QualityRuleContract.Outcome.FAIL, QualityRuleContract.Outcome.PASS),
                flagged.findings().stream().map(QualityRuleContract.Finding::outcome).toList());

        Map<String, Object> nullRow = new HashMap<>();
        nullRow.put("amount", null);
        var unknown = QualityRuleContract.evaluateRow(List.of(flag, drop), nullRow);
        assertTrue(unknown.drop());
        assertEquals(List.of(QualityRuleContract.Outcome.UNKNOWN, QualityRuleContract.Outcome.UNKNOWN),
                unknown.findings().stream().map(QualityRuleContract.Finding::outcome).toList());
    }

    @Test
    void countsUnknownAsViolationAndReportsNoData() {
        var counts = new RuleCounts(2, 1, 1, 3);
        assertEquals(7, counts.inputRows());
        assertEquals(4, counts.evaluatedRows());
        assertEquals(0.5, counts.passRate());
        assertEquals(Verdict.FAIL, counts.verdict());
        assertNull(new RuleCounts(0, 0, 0, 3).passRate());
        assertEquals(Verdict.NO_DATA, new RuleCounts(0, 0, 0, 3).verdict());
        assertThrows(ApiException.class, () -> new RuleCounts(Long.MAX_VALUE, 1, 0, 0));
    }
}
