package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.domain.repo.QualityRuleVersionRepository;
import io.github.melin.lakehouse.rest.domain.repo.QualityRunRepository;
import io.github.melin.lakehouse.rest.preview.PreviewTarget;
import io.github.melin.lakehouse.rest.support.Digests;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.RuleCounts;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 仅读取管理员发起的固定快照全量巡检，不能用写入批次、抽样或过期结论代替。 */
@Service
@RequiredArgsConstructor
public class MetricQualityGate {
    private final QualityRunRepository runs;
    private final QualityRuleVersionRepository rules;
    private final AuthorizationService authorization;
    private final Clock clock;

    // 与非抽样巡检申请的序列化契约一致。
    private record Profile(String runId, String tableId, String inputRef, boolean profile) {}

    String require(PreviewTarget target, TablePreviewService.MetricRows rows) {
        String table = target.table().getId();
        String input = "snapshot:" + rows.snapshot();
        var run = runs.findFirstByCatalogIdAndTableIdAndInputRefOrderByEvaluatedAtDescIdDesc(
                target.catalog().getId(),table,input).orElseThrow();
        long age = clock.millis() - run.getEvaluatedAt();
        if (age < 0 || age > Duration.ofHours(24).toMillis() || run.getResultJson()==null
                || !authorization.isServiceAdmin(run.getPrincipal())
                || !Digests.sha256Hex(Json.write(new Profile(run.getId(),table,input,true))).equals(run.getRequestDigest()))
            throw new IllegalStateException("Missing trusted profile");
        var result = Json.readTree(run.getResultJson());
        if (!"SUCCEEDED".equals(result.path("execution").asString())
                || !"NOT_APPLICABLE".equals(result.path("commit").asString())
                || result.hasNonNull("sample") || !result.path("rules").isArray())
            throw new IllegalStateException("Incomplete profile");
        var expected = new HashSet<String>();
        for (var rule : rules.findCurrentByTableId(table)) {
            if (Json.readTree(rule.getDefinitionJson()).path("enabled").asBoolean())
                expected.add(rule.getRuleId()+":"+rule.getRuleVersion());
        }
        if (expected.isEmpty()) throw new IllegalStateException("No active rules");
        for (var rule : result.path("rules")) {
            var counts = Json.read(rule.path("counts").toString(),RuleCounts.class);
            if (!expected.remove(rule.path("ruleId").asString()+":"+rule.path("ruleVersion").asInt())
                    || counts.inputRows()!=rows.scanned() || counts.passed()==0
                    || counts.failed()!=0 || counts.unknown()!=0)
                throw new IllegalStateException("Quality check failed");
        }
        if (!expected.isEmpty()) throw new IllegalStateException("Missing rule result");
        return run.getId();
    }
}
