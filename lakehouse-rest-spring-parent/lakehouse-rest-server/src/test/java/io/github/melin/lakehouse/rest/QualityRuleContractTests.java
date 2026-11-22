package io.github.melin.lakehouse.rest;

import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.PolicyExpressions;
import io.github.melin.lakehouse.rest.support.QualityRuleContract;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.Dimension;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.RuleCounts;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.Verdict;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class QualityRuleContractTests {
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
