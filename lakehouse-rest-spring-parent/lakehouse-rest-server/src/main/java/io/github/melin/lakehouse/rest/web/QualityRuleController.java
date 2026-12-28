// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.QualityRuleVersionEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.domain.repo.DatabaseRepository;
import io.github.melin.lakehouse.rest.domain.repo.QualityRuleVersionRepository;
import io.github.melin.lakehouse.rest.domain.repo.TableRepository;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.ResourceType;
import io.github.melin.lakehouse.rest.service.AuthorizationService;
import io.github.melin.lakehouse.rest.service.GovernanceSchemaService;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.QualityRuleContract;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.Action;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.Dimension;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/management/v1/catalogs/{catalog}/quality/rules")
public class QualityRuleController {
    private final CatalogRepository catalogs;
    private final DatabaseRepository databases;
    private final TableRepository tables;
    private final QualityRuleVersionRepository versions;
    private final AuthorizationService authorization;
    private final Clock clock;
    private final GovernanceSchemaService schemas;

    public record Publication(String tableId, String name, Integer baseVersion, Dimension dimension,
                              Action action, String severity, String column, Map<String, Object> expression,
                              Boolean enabled, Long maxAgeSeconds, BigDecimal minPassRate) {
    }

    public record Definition(Dimension dimension, Action action, String severity, String column,
                             Map<String, Object> predicate, boolean enabled, Long maxAgeSeconds, BigDecimal minPassRate) {
    }

    public record Rule(String ruleId, String tableId, String name, int version, Definition definition,
                       String principal, long publishedAt) {
    }

    @GetMapping
    public List<Rule> list(@PathVariable String catalog, @RequestParam String tableId) {
        requireTable(catalog, tableId, Access.DESCRIBE);
        return versions.findCurrentByTableId(tableId).stream().map(QualityRuleController::view).toList();
    }

    @GetMapping("/{id}")
    public Rule get(@PathVariable String catalog, @PathVariable String id) {
        var rule = current(id);
        requireTable(catalog, rule.getTableId(), Access.DESCRIBE);
        return view(rule);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Rule create(@PathVariable String catalog, @RequestBody Publication request) {
        TableEntity table = requireTable(catalog, request.tableId(), Access.ALTER);
        String name = request.name();
        if (name == null || name.isBlank() || name.length() > 128 || request.baseVersion() != null) {
            throw ApiException.badRequest("Creating a rule requires a name of up to 128 characters and no baseVersion");
        }
        return append(UUID.randomUUID().toString(), table.getId(), name.trim(), 1, definition(table, request));
    }

    @PutMapping("/{id}")
    public Rule update(@PathVariable String catalog, @PathVariable String id, @RequestBody Publication request) {
        var rule = current(id);
        TableEntity table = requireTable(catalog, rule.getTableId(), Access.ALTER);
        if (request.baseVersion() == null || request.baseVersion() != rule.getRuleVersion()) {
            throw ApiException.conflict("Quality rule version has changed");
        }
        if ((request.name() != null && !request.name().equals(rule.getRuleName()))
                || (request.tableId() != null && !request.tableId().equals(rule.getTableId()))) {
            throw ApiException.badRequest("Quality rule name and table ID are immutable");
        }
        return append(id, table.getId(), rule.getRuleName(), rule.getRuleVersion() + 1, definition(table, request));
    }

    @DeleteMapping("/{id}")
    public Rule archive(@PathVariable String catalog, @PathVariable String id, @RequestParam int baseVersion) {
        var rule = current(id);
        requireTable(catalog, rule.getTableId(), Access.ALTER);
        if (baseVersion != rule.getRuleVersion()) {
            throw ApiException.conflict("Quality rule version has changed");
        }
        Definition old = view(rule).definition();
        return append(id, rule.getTableId(), rule.getRuleName(), baseVersion + 1,
                new PublicationBinding(new Definition(old.dimension(), old.action(), old.severity(), old.column(), old.predicate(), false,
                        old.maxAgeSeconds(), old.minPassRate()), rule.getFieldBinding()));
    }

    private record PublicationBinding(Definition definition, String fields) {}

    private Rule append(String id, String tableId, String name, int version, PublicationBinding bound) {
        var row = new QualityRuleVersionEntity();
        row.setRuleId(id);
        row.setTableId(tableId);
        row.setRuleName(name);
        row.setRuleVersion(version);
        row.setDefinitionJson(Json.write(bound.definition()));
        row.setFieldBinding(bound.fields());
        row.setPrincipal(RequestContext.auditPrincipal());
        row.setPublishedAt(clock.millis());
        try {
            return view(versions.saveAndFlush(row));
        } catch (DataIntegrityViolationException conflict) {
            throw ApiException.conflict("A quality rule with this name or version already exists");
        }
    }

    private PublicationBinding definition(TableEntity table, Publication request) {
        if (request.action() == null || request.severity() == null
                || !List.of("ERROR", "WARN", "INFO").contains(request.severity())) {
            throw ApiException.badRequest("Quality rule action and severity are required");
        }
        Long age = request.maxAgeSeconds();
        if ((request.dimension() == Dimension.CONSISTENCY || request.dimension() == Dimension.ACCURACY)
                && request.action() != Action.FLAG) {
            throw ApiException.badRequest("Reference comparisons support FLAG only");
        }
        if (request.dimension() == Dimension.TIMELINESS
                ? age == null || age <= 0 || age > 315360000L : age != null) {
            throw ApiException.badRequest("Only TIMELINESS requires maxAgeSeconds between 1 and 315360000");
        }
        BigDecimal rate = request.minPassRate();
        if (rate != null && (request.action() != Action.FAIL || rate.signum() < 0
                || rate.compareTo(BigDecimal.ONE) > 0 || rate.scale() > 9 || rate.scale() < -9)) {
            throw ApiException.badRequest("Only FAIL accepts minPassRate in [0,1] with up to nine decimal places");
        }
        var current = schemas.snapshot(table);
        var definition = new Definition(request.dimension(), request.action(), request.severity(), request.column(),
                QualityRuleContract.predicate(request.dimension(), request.column(), request.expression(), current.view()),
                !Boolean.FALSE.equals(request.enabled()), age, rate);
        return new PublicationBinding(definition, current.bind(
                request.column() == null ? List.of() : List.of(request.column()), definition.predicate()));
    }

    private QualityRuleVersionEntity current(String id) {
        return versions.findFirstByRuleIdOrderByRuleVersionDesc(id)
                .orElseThrow(() -> new ApiException(404, null, id, "Quality rule does not exist"));
    }

    TableEntity requireTable(String catalog, String id, Access access) {
        if (id == null || id.isBlank()) {
            throw ApiException.badRequest("tableId is required");
        }
        var owner = catalogs.findByPrefix(catalog).orElseThrow(() -> ApiException.tableNotExist(id));
        TableEntity table = tables.findById(id).filter(row -> owner.getId().equals(row.getCatalogId()))
                .orElseThrow(() -> ApiException.tableNotExist(id));
        var db = databases.findById(table.getDatabaseId()).orElseThrow(() -> ApiException.tableNotExist(id));
        if (access == Access.ALTER) {
            authorization.requireServiceAdmin("publish data quality rules");
        }
        authorization.require(catalog, ResourceType.TABLE, List.of(db.getName().split("[.]")),
                table.getName(), access, "manage data quality rules");
        return table;
    }

    static Rule view(QualityRuleVersionEntity row) {
        return new Rule(row.getRuleId(), row.getTableId(), row.getRuleName(), row.getRuleVersion(),
                Json.read(row.getDefinitionJson(), Definition.class), row.getPrincipal(), row.getPublishedAt());
    }
}
