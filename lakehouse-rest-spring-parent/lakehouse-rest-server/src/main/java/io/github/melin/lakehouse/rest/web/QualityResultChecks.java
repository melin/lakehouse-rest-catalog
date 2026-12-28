// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.Action;
import io.github.melin.lakehouse.rest.web.QualityRunController.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/** 从冻结规则和回写计数重算阻断条件，拒绝互相矛盾的双目标提交状态。 */
final class QualityResultChecks {
    private QualityResultChecks() {}

    static void validate(List<QualityRuleController.Rule> snapshot, Result result, List<RuleResult> ordered) {
        BatchCounts batch = result.batch();
        Quarantine isolation = result.quarantine();
        boolean profile = result.commit() == Commit.NOT_APPLICABLE;
        boolean blocked = false;
        long minIsolation = 0;
        long maxIsolation = 0;
        long minDrop = 0;
        long maxDrop = 0;
        long maxViolations = 0;
        if (result.execution() == Execution.SUCCEEDED) {
            for (int i = 0; i < snapshot.size(); i++) {
                var definition = snapshot.get(i).definition();
                var counts = ordered.get(i).counts();
                long violations = counts.failed() + counts.unknown();
                maxViolations += Math.min(Long.MAX_VALUE - maxViolations, violations);
                if (definition.action() == Action.FAIL) {
                    BigDecimal threshold = Objects.requireNonNullElse(definition.minPassRate(), BigDecimal.ONE);
                    blocked |= BigDecimal.valueOf(counts.passed()).compareTo(
                            threshold.multiply(BigDecimal.valueOf(counts.evaluatedRows()))) < 0;
                } else if (definition.action() == Action.QUARANTINE) {
                    minIsolation = Math.max(minIsolation, violations);
                    maxIsolation += Math.min(Long.MAX_VALUE - maxIsolation, violations);
                } else if (definition.action() == Action.DROP) {
                    minDrop = Math.max(minDrop, violations);
                    maxDrop += Math.min(Long.MAX_VALUE - maxDrop, violations);
                }
            }
        }
        if ((result.commit() == Commit.BLOCKED) != (blocked && !profile)) {
            throw ApiException.badRequest("Commit does not match the FAIL threshold");
        }
        boolean writing = !profile && !blocked && result.execution() == Execution.SUCCEEDED;
        long isolated = batch == null ? 0 : batch.quarantinedRows();
        if (writing && minIsolation > 0 && batch == null) {
            throw ApiException.badRequest("Quarantine requires batch counts");
        }
        if (batch != null && result.execution() == Execution.SUCCEEDED
                && (batch.violatedRows() > maxViolations || (writing && batch.droppedRows() + isolated < minDrop))) {
            throw ApiException.badRequest("Batch totals are inconsistent with the rule violations");
        }
        if (isolated < (writing ? minIsolation : 0) || isolated > (writing ? maxIsolation : 0)
                || (batch != null && batch.droppedRows() > (writing ? maxDrop : 0))
                || (isolated > 0) != (isolation != null)) {
            throw ApiException.badRequest("Disposition counts do not match the quality rules");
        }
        if (isolation == null) return;
        if (isolation.commit() == Commit.COMMITTED) {
            if (isolation.commitRef() == null || isolation.commitRef().isBlank() || isolation.commitRef().length() > 255) {
                throw ApiException.badRequest("Quarantine commit reference is required");
            }
        } else if ((isolation.commit() != Commit.UNKNOWN && isolation.commit() != Commit.NOT_STARTED)
                || isolation.commitRef() != null || result.commit() != Commit.NOT_STARTED) {
            throw ApiException.badRequest("Confirm quarantine before committing the primary table");
        }
    }

    static boolean reconciles(Result before, Result after) {
        if (before.execution() != after.execution() || !before.rules().equals(after.rules())
                || !Objects.equals(before.batch(), after.batch())) return false;
        if (before.commit() == Commit.UNKNOWN) {
            return Objects.equals(before.quarantine(), after.quarantine())
                    && (after.commit() == Commit.COMMITTED || after.commit() == Commit.NOT_STARTED);
        }
        if (before.commit() != Commit.NOT_STARTED || before.quarantine() == null || after.quarantine() == null) {
            return false;
        }
        if (before.quarantine().commit() == Commit.COMMITTED) {
            return before.quarantine().equals(after.quarantine())
                    && (after.commit() == Commit.COMMITTED || after.commit() == Commit.UNKNOWN);
        }
        if (before.quarantine().commit() == Commit.NOT_STARTED) {
            return after.quarantine().commit() == Commit.COMMITTED || after.quarantine().commit() == Commit.UNKNOWN;
        }
        return before.quarantine().commit() == Commit.UNKNOWN
                && after.quarantine().commit() != Commit.UNKNOWN && after.commit() == Commit.NOT_STARTED;
    }
}
