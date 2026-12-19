package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.QualityRunEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.domain.repo.DatabaseRepository;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import io.github.melin.lakehouse.rest.domain.repo.QualityRuleVersionRepository;
import io.github.melin.lakehouse.rest.domain.repo.QualityRunRepository;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.service.AuthorizationService;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Digests;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.RuleCounts;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.Verdict;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import io.github.melin.lakehouse.rest.service.QualityVersionReader;
import io.github.melin.lakehouse.rest.service.CatalogMetrics;
import io.github.melin.lakehouse.rest.service.SideEffectOutbox;
import io.github.melin.lakehouse.rest.service.QualityWebhook;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import org.springframework.beans.factory.ObjectProvider;
import java.time.Clock;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/management/v1/catalogs/{catalog}/quality/runs")
public class QualityRunController {
    private final QualityRuleController rules;
    private final ObjectProvider<CatalogMetrics> metrics;
    private final QualityWebhook webhook;
    private final SideEffectOutbox outbox;
    private final QualityRuleVersionRepository versions;
    private final QualityRunRepository runs;
    private final CatalogRepository catalogs;
    private final AuthorizationService authorization;
    private final Clock clock;
    private final DatabaseRepository databases;
    private final QualityProfileDispatch dispatcher;
    private final ObjectProvider<QualityVersionReader> readers;

    static String prefix(String format) {
        return switch (format) {
            case "PAIMON", "ICEBERG" -> "snapshot:";
            case "LANCE" -> "version:";
            default -> throw ApiException.badRequest("Unsupported profiling format");
        };
    }

    static void validateInput(String format, String input) {
        String required = prefix(format);
        try {
            if (input.startsWith(required) && input.substring(required.length()).matches("[1-9][0-9]{0,18}")
                    && Long.parseLong(input.substring(required.length())) > 0) return;
        } catch (NumberFormatException overflow) {
            // 正则只约束位数，还要检查有符号长整数的上界。
        }
        throw ApiException.badRequest("Expected " + required + "<positive integer> for " + format);
    }

    String latestInput(TableEntity table) {
        var owner = catalogs.findById(table.getCatalogId()).orElseThrow();
        String format = owner.getCatalogFormat();
        Long version = "LANCE".equals(format)
                ? readers.stream().filter(reader -> format.equals(reader.format())).findFirst()
                    .orElseThrow(() -> ApiException.badRequest("Missing Lance reader")).latestVersion(owner, table)
                : table.getLatestSnapshotId();
        return version == null || version < 1 ? null : prefix(format) + version;
    }

    public record Request(String runId, String tableId, String inputRef, Boolean profile) {
    }

    public enum Execution { SUCCEEDED, ERROR }
    public enum Commit { NOT_APPLICABLE, NOT_STARTED, COMMITTED, UNKNOWN, BLOCKED }

    public record RuleResult(String ruleId, int ruleVersion, RuleCounts counts) {
    }

    public record BatchCounts(long inputRows, long violatedRows, long droppedRows, Long quarantinedRows) {
        public BatchCounts {
            if (quarantinedRows == null) quarantinedRows = 0L;
            if (inputRows < 0 || violatedRows < 0 || droppedRows < 0
                    || violatedRows > inputRows || droppedRows > violatedRows
                    || quarantinedRows < 0 || quarantinedRows > violatedRows - droppedRows) {
                throw ApiException.badRequest("Invalid quality batch counts");
            }
        }
    }

    public record Quarantine(Commit commit, String commitRef) {
    }

    public record Result(Execution execution, Commit commit, String commitRef, List<RuleResult> rules,
                         BatchCounts batch, Quarantine quarantine) {
    }

    public record Detail(String runId, String tableId, String inputRef, long evaluatedAt,
                         String status, String qualityVerdict, List<QualityRuleController.Rule> rules, Result result) {
    }

    /** 由数据库时间确定触发窗口。稳定 ID 同时防止易主和重启后重复创建运行。 */
    @Transactional
    public boolean schedule(String catalog, String tableId, String id) {
        var existing = runs.findById(id).orElse(null);
        String input;
        if (existing == null) {
            var table = rules.requireTable(catalog, tableId, Access.SELECT);
            authorization.requireServiceAdmin("schedule a data quality run");
            input = latestInput(table);
            if (input == null) return false;
        } else {
            input = existing.getInputRef();
        }
        request(catalog, new Request(id, tableId, input, true), dispatcher.scheduledToken(id));
        return true;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    public Detail request(@PathVariable String catalog, @RequestBody Request request,
                          @RequestHeader("X-Quality-Run-Token") String secret) {
        var table = rules.requireTable(catalog, request.tableId(), Access.SELECT);
        authorization.requireServiceAdmin("start a data quality run");
        validateId(request.runId());
        if (request.inputRef() == null || request.inputRef().isBlank() || request.inputRef().length() > 255
                || secret.length() < 32 || secret.length() > 256) {
            throw ApiException.badRequest("A fixed input reference and a run token of 32 to 256 characters are required");
        }
        boolean profile = Boolean.TRUE.equals(request.profile());
        String format = null;
        if (profile) {
            format = catalogs.findById(table.getCatalogId()).orElseThrow().getCatalogFormat();
            validateInput(format, request.inputRef());
            dispatcher.requireConfigured();
        }
        String digest = Digests.sha256Hex(Json.write(request));
        String principal = RequestContext.auditPrincipal();
        var existing = runs.findById(request.runId()).orElse(null);
        if (existing != null) {
            checkCatalog(catalog, existing);
            if (!existing.getPrincipal().equals(principal) || !existing.getRequestDigest().equals(digest)
                    || !tokenMatches(existing, secret)) {
                throw ApiException.conflict("Quality run ID is already in use");
            }
            if (profile && existing.getResultJson() == null) {
                dispatchAfterCommit(catalog, format, table, view(existing), secret);
            }
            return view(existing);
        }
        var snapshot = versions.findCurrentByTableId(table.getId()).stream()
                .map(QualityRuleController::view).filter(rule -> rule.definition().enabled())
                .sorted(Comparator.comparing(QualityRuleController.Rule::ruleId)).toList();
        var run = new QualityRunEntity();
        run.setId(request.runId());
        run.setCatalogId(table.getCatalogId());
        run.setTableId(table.getId());
        run.setPrincipal(principal);
        run.setRequestDigest(digest);
        run.setCallbackDigest(Digests.sha256Hex(secret));
        run.setEvaluatedAt(clock.millis());
        run.setInputRef(request.inputRef());
        run.setSnapshotJson(Json.write(snapshot));
        try {
            Detail detail = view(runs.saveAndFlush(run));
            if (profile) {
                dispatchAfterCommit(catalog, format, table, detail, secret);
            }
            return detail;
        } catch (DataIntegrityViolationException concurrent) {
            throw ApiException.conflict("Quality run was submitted concurrently; retry the request");
        }
    }

    private void dispatchAfterCommit(String catalog, String format, TableEntity table,
                                     Detail run, String token) {
        String database = databases.findById(table.getDatabaseId()).orElseThrow().getName();
        var submission = new QualityProfileDispatch.Submission(catalog, format, database, table.getName(), run);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                dispatcher.submit(submission, token);
            }
        });
    }

    public record Summary(String runId, String inputRef, long evaluatedAt, String status, String qualityVerdict) {
    }

    public record History(List<Summary> items, boolean hasMore) {
    }

    @GetMapping
    @Transactional(readOnly = true)
    public History list(@PathVariable String catalog, @RequestParam String tableId,
                        @RequestParam(defaultValue = "0") int page) {
        var table = rules.requireTable(catalog, tableId, Access.SELECT);
        if (page < 0 || page > 10000) {
            throw ApiException.badRequest("Invalid quality run page");
        }
        var slice = runs.findByCatalogIdAndTableIdOrderByEvaluatedAtDescIdDesc(table.getCatalogId(), tableId,
                org.springframework.data.domain.PageRequest.of(page, 20));
        return new History(slice.stream().map(run -> {
            Result result = run.getResultJson() == null ? null : Json.read(run.getResultJson(), Result.class);
            return new Summary(run.getId(), run.getInputRef(), run.getEvaluatedAt(),
                    result == null ? "QUEUED" : result.execution().name(), verdict(result));
        }).toList(), slice.hasNext());
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public Detail get(@PathVariable String catalog, @PathVariable String id) {
        var run = runs.findById(id).orElseThrow(QualityRunController::notFound);
        checkCatalog(catalog, run);
        rules.requireTable(catalog, run.getTableId(), Access.SELECT);
        return view(run);
    }

    @PutMapping("/{id}/result")
    @Transactional
    public Detail finish(@PathVariable String catalog, @PathVariable String id, @RequestBody Result result,
                         @RequestHeader("X-Quality-Run-Token") String secret) {
        var run = runs.lockById(id).orElseThrow(QualityRunController::notFound);
        checkCatalog(catalog, run);
        if (!tokenMatches(run, secret)) {
            throw ApiException.forbidden("Invalid quality run token");
        }
        var snapshot = snapshot(run);
        if (result.execution() == null || result.commit() == null || result.rules() == null
                || (result.commit() == Commit.COMMITTED
                    ? result.commitRef() == null || result.commitRef().isBlank() || result.commitRef().length() > 255
                    : result.commitRef() != null)) {
            throw ApiException.badRequest("Invalid quality execution or commit result");
        }
        Set<String> expected = new HashSet<>();
        snapshot.forEach(rule -> expected.add(rule.ruleId() + ":" + rule.version()));
        for (RuleResult rule : result.rules()) {
            if (rule == null || rule.counts() == null || !expected.remove(rule.ruleId() + ":" + rule.ruleVersion())) {
                throw ApiException.badRequest("Result refers to a duplicate or unknown rule version");
            }
        }
        if (result.execution() == Execution.SUCCEEDED && !expected.isEmpty()) {
            throw ApiException.badRequest("Successful results must include every rule in the snapshot");
        }
        List<RuleResult> ordered = result.rules().stream().sorted(Comparator.comparing(RuleResult::ruleId)).toList();
        if (ordered.stream().map(rule -> rule.counts().inputRows()).distinct().count() > 1) {
            throw ApiException.badRequest("All rule results must cover the same input row count");
        }
        if (result.batch() != null &&
                (ordered.stream().anyMatch(rule -> rule.counts().inputRows() != result.batch().inputRows()
                        || rule.counts().failed() + rule.counts().unknown() > result.batch().violatedRows())
                        || (result.commit() == Commit.NOT_APPLICABLE && result.batch().droppedRows() != 0))) {
            throw ApiException.badRequest("Batch counts do not match the rule results or the run mode");
        }
        if (result.commit() != Commit.NOT_APPLICABLE && run.getRequestDigest().equals(Digests.sha256Hex(
                Json.write(new Request(id, run.getTableId(), run.getInputRef(), true))))) {
            throw ApiException.badRequest("A scheduled or manual profile cannot commit data");
        }
        QualityResultChecks.validate(snapshot, result, ordered);
        Result canonical = new Result(result.execution(), result.commit(), result.commitRef(), ordered,
                result.batch(), result.quarantine());
        String normalized = Json.write(canonical);
        if (run.getResultJson() != null && !run.getResultJson().equals(normalized)) {
            Result previous = Json.read(run.getResultJson(), Result.class);
            // 旧结果缺少新增的可选字段，按反序列化后的语义比较。
            if (!previous.equals(canonical) && !QualityResultChecks.reconciles(previous, canonical)) {
                throw ApiException.conflict("Quality run already has a different final result");
            }
        }
        if (!normalized.equals(run.getResultJson())) {
            recordOutcome(run, canonical);
        }
        run.setResultJson(normalized);
        return view(run);
    }

    private void recordOutcome(QualityRunEntity run, Result result) {
        var outcome = result.execution() == Execution.ERROR ? CatalogMetrics.Outcome.ERROR
                : CatalogMetrics.Outcome.valueOf(verdict(result));
        metrics.ifAvailable(registry -> TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        registry.quality(outcome);
                    }
                }));
        if (!webhook.enabled() || (outcome != CatalogMetrics.Outcome.ERROR && outcome != CatalogMetrics.Outcome.FAIL)) {
            return;
        }
        // 同一表不同运行可能同时结束，先串行化登记。投递始终由提交后的独立节拍完成。
        if (outcome == CatalogMetrics.Outcome.ERROR) {
            outbox.enqueueAlert(webhook.alert(run.getCatalogId(), run.getTableId(), null,
                    "EXECUTION_ERROR", run.getEvaluatedAt()));
            return;
        }
        for (var rule : result.rules()) {
            if (rule.counts().verdict() == Verdict.FAIL) {
                outbox.enqueueAlert(webhook.alert(run.getCatalogId(), run.getTableId(), rule.ruleId(),
                        "RULE_FAILED", run.getEvaluatedAt()));
            }
        }
    }

    private void checkCatalog(String catalog, QualityRunEntity run) {
        if (catalogs.findByPrefix(catalog).filter(owner -> owner.getId().equals(run.getCatalogId())).isEmpty()) {
            throw notFound();
        }
    }

    private static boolean tokenMatches(QualityRunEntity run, String secret) {
        return secret.length() <= 256 && MessageDigest.isEqual(
                run.getCallbackDigest().getBytes(StandardCharsets.US_ASCII),
                Digests.sha256Hex(secret).getBytes(StandardCharsets.US_ASCII));
    }

    private static void validateId(String id) {
        try {
            if (id == null || !UUID.fromString(id).toString().equals(id)) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException invalid) {
            throw ApiException.badRequest("runId must be a canonical UUID");
        }
    }

    private static ApiException notFound() {
        return new ApiException(404, null, null, "Quality run does not exist");
    }

    private static List<QualityRuleController.Rule> snapshot(QualityRunEntity run) {
        return Arrays.asList(Json.read(run.getSnapshotJson(), QualityRuleController.Rule[].class));
    }

    private static Detail view(QualityRunEntity run) {
        Result result = run.getResultJson() == null ? null : Json.read(run.getResultJson(), Result.class);
        return new Detail(run.getId(), run.getTableId(), run.getInputRef(), run.getEvaluatedAt(),
                result == null ? "QUEUED" : result.execution().name(), verdict(result), snapshot(run), result);
    }

    private static String verdict(Result result) {
        if (result == null || result.execution() == Execution.ERROR) {
            return "INDETERMINATE";
        }
        if (result.rules().stream().anyMatch(rule -> rule.counts().verdict()
                == Verdict.FAIL)) {
            return "FAIL";
        }
        return result.rules().stream().anyMatch(rule -> rule.counts().evaluatedRows() > 0) ? "PASS" : "NO_DATA";
    }
}
