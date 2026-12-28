// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.service.AuthorizationService;
import io.github.melin.lakehouse.rest.service.QualityScheduleService;
import io.github.melin.lakehouse.rest.support.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@EnableConfigurationProperties(QualityProfileScheduler.Settings.class)
@RequestMapping("/api/management/v1/catalogs/{catalog}/quality/schedules/{tableId}")
public class QualityScheduleController {
    private final QualityRuleController rules;
    private final AuthorizationService authorization;
    private final QualityProfileScheduler.Settings settings;
    private final QualityScheduleService schedules;
    private final QualityProfileDispatch dispatcher;
    @Value("${lakehouse.rest.quality.scheduler-enabled:false}")
    private boolean schedulerEnabled;

    public record Change(String etag, Integer intervalMinutes, Boolean enabled) {}
    public record Plan(String etag, int intervalMinutes, boolean enabled, String principal) {}
    public record View(boolean schedulerEnabled, boolean dispatchConfigured, boolean readOnly, Plan schedule) {}

    @GetMapping
    public View get(@PathVariable String catalog, @PathVariable String tableId) {
        rules.requireTable(catalog, tableId, Access.DESCRIBE);
        if (!authorization.isServiceAdmin(RequestContext.principal())) return new View(false, false, true, null);
        rules.requireTable(catalog, tableId, Access.SELECT);
        var job = settings.configured(tableId);
        Plan plan = null;
        if (job != null) {
            plan = new Plan(null, job.intervalMinutes(), true, job.principal());
        } else {
            var row = schedules.get(tableId);
            if (row != null) plan = new Plan(row.getEtag(), row.getIntervalMinutes(), row.isEnabled(), row.getPrincipal());
        }
        return new View(schedulerEnabled, dispatcher.configured(), job != null, plan);
    }

    @PutMapping
    public void save(@PathVariable String catalog, @PathVariable String tableId, @RequestBody Change change) {
        check(catalog, tableId);
        schedules.change(catalog, tableId, change.etag(), change.intervalMinutes(), change.enabled(), false);
    }

    @DeleteMapping
    public void delete(@PathVariable String catalog, @PathVariable String tableId, @RequestParam String etag) {
        check(catalog, tableId);
        schedules.change(catalog, tableId, etag, null, null, true);
    }

    private void check(String catalog, String tableId) {
        authorization.requireServiceAdmin("manage quality schedules");
        rules.requireTable(catalog, tableId, Access.SELECT);
        if (settings.configured(tableId) != null) throw ApiException.conflict("Schedule managed by deployment");
    }
}
