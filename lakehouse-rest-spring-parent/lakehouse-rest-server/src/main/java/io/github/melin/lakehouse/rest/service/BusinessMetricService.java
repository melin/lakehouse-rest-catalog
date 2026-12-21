package io.github.melin.lakehouse.rest.service;

import static io.github.melin.lakehouse.rest.service.BusinessSemanticService.*;

import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.ResourceType;
import io.github.melin.lakehouse.rest.preview.PreviewTarget;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Digests;
import io.github.melin.lakehouse.rest.support.Json;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class BusinessMetricService {
    private final BusinessSemanticService business;
    private final TablePreviewService reader;
    private final AuthorizationService authorization;
    private final GovernanceSchemaService schemas;
    private final DataPolicyService policies;
    private final MetricQualityGate quality;
    private final Clock clock;

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    public record Input(String tableId, String format, String snapshot, String policy, String profile) {}
    public record Result(String executionId, Ref metric, Definition definition, String zone,
                         Instant start, Instant end, List<Input> inputs, String reason,
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                         Integer value) {}
    private record Scan(PreviewTarget target, List<String> columns,
                        Map<String,Integer> ids, DataPolicyService.PreviewPolicy policy) {
        String fingerprint() { return Digests.sha256Hex(Json.write(policy)); }
    }

    private Scan prepare(Binding key, String format, Integer... other) {
        var target = reader.resolve(key.tableId());
        var catalog = target.catalog();
        var table = target.table();
        check(catalog.getId().equals(key.catalogId()) && format.equals(catalog.getCatalogFormat()),"Unexpected format");
        authorization.require(catalog.getPrefix(),ResourceType.TABLE,List.of(target.database().split("\\.")),
                table.getName(),Access.SELECT,"compute business metric");
        var policy = policies.previewPolicyOf(catalog.getPrefix(),target.database(),table.getName());
        var names = new HashMap<Integer,String>();
        var ids = new HashMap<String,Integer>();
        for (var c : schemas.identifiedColumns(table)) {
            check(c.id()!=null && names.put(c.id(),c.name())==null && ids.put(c.name(),c.id())==null,"Ambiguous schema");
        }
        var fields = new ArrayList<Integer>();
        fields.add(key.fieldId());
        fields.addAll(List.of(other));
        var columns = fields.stream().map(names::get).toList();
        for (String column : columns) {
            check(column!=null && (policy==null || !policy.hiddenColumns().contains(column)
                    && !policy.masks().containsKey(column) && policy.conflicts().isEmpty()),"Restricted field");
        }
        return new Scan(target,columns,ids,policy);
    }

    private TablePreviewService.MetricRows read(Scan scan) {
        return reader.metricRows(scan.target(),scan.columns(),scan.ids(),scan.policy());
    }

    private Input proof(Scan scan, TablePreviewService.MetricRows rows) {
        return new Input(scan.target().table().getId(),scan.target().catalog().getCatalogFormat(),Long.toString(rows.snapshot()),
                scan.fingerprint(),quality.require(scan.target(),rows));
    }

    private static Instant paidAt(Object value) {
        if (value instanceof LocalDateTime local) return local.atZone(SHANGHAI).toInstant();
        if (value instanceof OffsetDateTime offset) return offset.toInstant();
        if (value instanceof Instant instant) return instant;
        throw new IllegalArgumentException("Invalid timestamp");
    }

    private Board current(String domain) {
        return business.board(domain,false,clock.millis(),null,null);
    }

    public Result execute(String domain, String key, int number) {
        var board = current(domain);
        var versions = new HashMap<String,Version>();
        board.items().forEach(i -> versions.put(i.version().key(),i.version()));
        var metric = versions.get(key);
        if (metric==null || metric.number()!=number || metric.definition().kind()!=Kind.METRIC)
            throw ApiException.forbidden("Metric unavailable");
        String execution = UUID.randomUUID().toString();
        var month = YearMonth.now(clock.withZone(SHANGHAI));
        Instant start = month.minusMonths(1).atDay(1).atStartOfDay(SHANGHAI).toInstant();
        Instant end = month.atDay(1).atStartOfDay(SHANGHAI).toInstant();
        List<Input> inputs = new ArrayList<>();
        String reason = "UNSUPPORTED_PLAN";
        Integer value = null;
        try {
            var plan = PaymentMetricPlan.compile(metric,versions);
            reason = "POLICY_OR_ENGINE_UNAVAILABLE";
            var orders = prepare(plan.orders(),"ICEBERG",plan.status(),metric.definition().timeField());
            var customers = prepare(plan.customers(),"PAIMON",plan.testFlag());
            var dimension = read(customers);
            var facts = read(orders);
            var seen = new HashSet<String>();
            var eligible = new HashSet<String>();
            for (var row : dimension.rows()) {
                String id = (String)row.get(0);
                if (id==null || id.isBlank()) continue;
                if (!seen.add(id)) {
                    reason = "DUPLICATE_CUSTOMER";
                    throw new IllegalStateException();
                }
                if (Boolean.FALSE.equals(row.get(1))) eligible.add(id);
            }
            reason = "QUALITY_UNAVAILABLE";
            inputs.add(proof(orders,facts));
            inputs.add(proof(customers,dimension));
            reason = "POLICY_OR_ENGINE_UNAVAILABLE";
            var paid = new HashSet<String>();
            for (var row : facts.rows()) {
                var id = (String)row.get(0);
                if (!eligible.contains(id) || !"SUCCESS".equals(row.get(1)) || row.get(2)==null) continue;
                var time = paidAt(row.get(2));
                if (!time.isBefore(start) && time.isBefore(end)) paid.add(id);
            }
            // 重新鉴权，执行期间撤权、修订或策略变化均不发布旧数字。
            var after = current(domain);
            check(after.domain().revision()==board.domain().revision()
                    && after.items().stream().anyMatch(i -> i.version().equals(metric))
                    && orders.fingerprint().equals(prepare(plan.orders(),"ICEBERG",plan.status(),metric.definition().timeField()).fingerprint())
                    && customers.fingerprint().equals(prepare(plan.customers(),"PAIMON",plan.testFlag()).fingerprint()),
                    "Changed during execution");
            value = paid.size();
            reason = null;
        } catch (RuntimeException blocked) {
            inputs.clear();
            log.debug("指标执行中止 execution={} reason={} exception={}",execution,reason,blocked.getClass().getSimpleName());
        }
        log.info("指标执行 execution={} actor={} domain={} metric={} version={} start={} end={} inputs={} reason={}",
                execution,io.github.melin.lakehouse.rest.config.RequestContext.auditPrincipal(),domain,key,number,start,end,inputs,reason);
        return new Result(execution,new Ref(key,number),metric.definition(),SHANGHAI.getId(),start,end,inputs,reason,value);
    }
}
